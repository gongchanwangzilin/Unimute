package dev.unimute.inject.arg;

import dev.unimute.inject.AtKind;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import org.objectweb.asm.Type;

/**
 * 把一条 {@link ArgPlan} 落到宿主字节码上：先按 {@code @Slice} 求出可搜索的指令区间，再在区间内按
 * {@code @At} 找出匹配指令，最后把 {@code @ModifyArg} 的实参序号或 {@code @ModifyVariable} 的槽位解出来。
 *
 * <p>这一步是"Slice 承载"的兑现处：没有它，计划里的 slice 只是一段文本；有了它，同一个
 * {@code @At(INVOKE, push, ordinal=0)} 在"方法开头"与"getBuffer 之后"会落到不同的调用上，
 * 测试可以直接断言指令序号。
 *
 * <p>定位纪律：
 *
 * <ol>
 *   <li><b>区间端点是闭区间</b>（Mixin {@code MethodSlice} 的语义）：{@code from}/{@code to} 匹配到的
 *       指令本身可以成为注入点；端点匹配不到是 {@link ArgRefusalCode#SLICE_ENDPOINT_UNMATCHED}，
 *       不是"退化成全方法"。</li>
 *   <li><b>序号在区间内计数</b>：{@code at.ordinal} 统计的是区间内的第几条同类匹配，
 *       与 Mixin 的 slice 语义一致；越界是 {@link ArgRefusalCode#POINT_ORDINAL_OUT_OF_RANGE}。</li>
 *   <li><b>实参序号不猜</b>：显式 index 核对形参个数与类型；{@code index=-1} 按处理器返回类型找唯一
 *       同类型形参，找不到或不唯一都拒绝。</li>
 *   <li><b>局部变量判别器按 Mixin 优先级</b>：{@code ordinal > index > name > 隐式}；没有
 *       LocalVariableTable 时只接受"槽位是方法形参"的 {@code index}，其余情形给出专用码，
 *       而不是挑一个默认槽位。</li>
 * </ol>
 */
public final class ArgPointResolver {

    private static final String ARGS_CARRIER =
            "Lorg/spongepowered/asm/mixin/injection/invoke/arg/Args;";

    /**
     * 定位一条计划。
     *
     * @throws IllegalArgumentException 计划与宿主类不匹配到无法归类（正常失败全部走拒绝记录）
     */
    public ArgResolveResult resolve(ArgPlan plan, byte[] hostClassBytes) {
        MethodCode.ClassScan scan;
        try {
            scan = MethodCode.scan(hostClassBytes, plan.targetMethod(), plan.targetDescriptor());
        } catch (RuntimeException malformed) {
            return refused(plan, refuseUnreadable(malformed, plan));
        }

        if (!normalize(scan.className()).equals(normalize(plan.targetClass()))) {
            return refused(plan, new ArgRefusal(
                    ArgRefusalCode.TARGET_CLASS_ABSENT,
                    plan.targetClass(),
                    plan.targetSelector(),
                    "宿主字节码里的类名是 " + scan.className() + "，与计划目标 " + plan.targetClass()
                            + " 不一致；@Mixin 目标与宿主代数对不上"));
        }
        Optional<MethodCode.Method> found = scan.method();
        if (found.isEmpty()) {
            return refused(plan, new ArgRefusal(
                    ArgRefusalCode.TARGET_METHOD_ABSENT,
                    plan.targetClass(),
                    plan.targetSelector(),
                    "宿主类存在，但没有声明方法 " + plan.targetSelector()
                            + "；选择器或宿主代数与目标不一致"));
        }
        MethodCode.Method method = found.get();

        List<ArgRefusal> refusals = new ArrayList<>();
        Optional<Variable> variable = Optional.empty();
        if (plan.kind() == ArgKind.MODIFY_VARIABLE) {
            variable = resolveVariable(plan, method, refusals);
            if (variable.isEmpty()) {
                return refused(plan, refusals);
            }
        }

        Optional<Range> range = resolveSlice(plan, method, refusals);
        if (range.isEmpty()) {
            return refused(plan, refusals);
        }

        Optional<List<Integer>> matched = matchQuery(plan, method, range.get(), variable, refusals);
        if (matched.isEmpty()) {
            return refused(plan, refusals);
        }

        if (!countsAgree(plan, matched.get().size(), refusals)) {
            return refused(plan, refusals);
        }
        List<ArgPoint> points =
                buildPoints(plan, method, matched.get(), variable, refusals, range.get().selection());
        if (!refusals.isEmpty()) {
            return refused(plan, refusals);
        }
        if (points.isEmpty()) {
            return refused(plan, new ArgRefusal(
                    ArgRefusalCode.POINT_UNMATCHED,
                    plan.targetClass(),
                    declaration(plan),
                    "@" + plan.annotation() + " 的 at=" + plan.at().describe() + " 在 " + plan.slice().describe()
                            + " 区间内没有匹配到任何指令"));
        }
        return new ArgResolveResult.Resolved(plan, points);
    }

    /** 解析期不知道 mixin 配置，配置级下界按上游缺省 0 处理：它由落地闸按整份配置再核一次。 */
    private static final int NO_CONFIG_BOUND = 0;

    /**
     * 计数核对：判据取自 {@link CountRequirement#bounds}，<b>不在这里自己算</b>。
     *
     * <p>此前这里自算一份（{@code matches < require} 拒、{@code expect > 0 && matches != expect} 拒），并写明
     * 「{@code expect = 0} 当作许可」——那句话是错的：上游 {@code expect} 的缺省值是 {@code -1}（含义「没写」），
     * 所以 {@code 0} 是一个真实取值，语义是「恰好 0 处」，即「此处不该有匹配」。两份判据在同一条声明上给出相反
     * 结论的形态已经出现过，结局取决于哪一份先跑；判据只许一份，解析期与落地期都取 {@link CountRequirement}。
     *
     * <p>{@code allow} 的上限不在这里判：{@code ArgRefusalCode} 里没有「超出上限」这一档，而落地闸
     * （{@code InjectionEngine#countViolation}）本来就会按同一份 bounds 判到它——两处都挂码等于一个越界数两遍。
     */

    private boolean countsAgree(ArgPlan plan, int matches, List<ArgRefusal> sink) {
        int[] bounds = CountRequirement.bounds(
                plan.require(), plan.expect(), java.util.OptionalInt.empty(), NO_CONFIG_BOUND);
        int least = bounds[0];
        int most = bounds[1];
        if (matches < least) {
            sink.add(refuse(plan, ArgRefusalCode.POINT_REQUIRE_UNMET,
                    "@" + plan.annotation() + " 的 at=" + plan.at().describe() + " 只匹配到 " + matches
                            + " 处，声明要求至少 " + least
                            + " 处；不足即失败是上游语义（InjectionInfo.java:466-471），不降级"));
            return false;
        }
        if (most >= 0 && matches > most) {
            sink.add(refuse(plan, ArgRefusalCode.POINT_EXPECT_MISMATCH,
                    "@" + plan.annotation() + " 的 at=" + plan.at().describe() + " 实际匹配 " + matches
                            + " 处，而 expect 是精确断言（要求恰好 " + most + " 处）；"
                            + "落点与作者预期不符时不改写"));
            return false;
        }
        return true;
    }

    private Optional<Range> resolveSlice(ArgPlan plan, MethodCode.Method method, List<ArgRefusal> sink) {
        int before = sink.size();
        int last = method.instructions().size() - 1;
        StringBuilder selection = new StringBuilder();
        OptionalInt from = endpoint(plan, method, plan.slice().from(), "slice.from", 0, last, sink, selection);
        OptionalInt to = endpoint(plan, method, plan.slice().to(), "slice.to", 0, last, sink, selection);
        if (sink.size() != before) {
            return Optional.empty();
        }
        if (from.getAsInt() > to.getAsInt()) {
            sink.add(refuse(plan, ArgRefusalCode.SLICE_REVERSED,
                    plan.slice().describe() + " 的 to 端点在第 " + to.getAsInt() + " 条指令，早于 from 端点的第 "
                            + from.getAsInt() + " 条；区间大小为负，Mixin 的 MethodSlice 会直接报错"));
            return Optional.empty();
        }
        return Optional.of(new Range(from.getAsInt(), to.getAsInt(), selection.toString()));
    }

    private OptionalInt endpoint(
            ArgPlan plan,
            MethodCode.Method method,
            ArgAt at,
            String where,
            int from,
            int to,
            List<ArgRefusal> sink,
            StringBuilder selection) {
        List<Integer> candidates = candidates(method, at, from, to, OptionalInt.empty());
        if (candidates.isEmpty()) {
            sink.add(refuse(plan, ArgRefusalCode.SLICE_ENDPOINT_UNMATCHED,
                    "slice 的 " + where + "=" + at.describe() + " 在方法 " + plan.targetSelector()
                            + " 里一条指令都没有匹配到；端点必须收敛到一条指令，不能退化成全方法"));
            return OptionalInt.empty();
        }
        if (at.ordinal().isPresent()) {
            int ordinal = at.ordinal().getAsInt();
            if (ordinal >= candidates.size()) {
                sink.add(refuse(plan, ArgRefusalCode.SLICE_ENDPOINT_UNMATCHED,
                        "slice 的 " + where + "=" + at.describe() + " 只有 " + candidates.size()
                                + " 条匹配，无法取 ordinal=" + ordinal + "；端点必须收敛到一条指令"));
                return OptionalInt.empty();
            }
            noteSelection(selection, where, at, candidates, candidates.get(ordinal));
            return OptionalInt.of(candidates.get(ordinal));
        }
        Optional<List<Integer>> selected = applySpecifier(candidates, at.specifier(), true);
        if (selected.isEmpty() || selected.get().size() != 1) {
            sink.add(refuse(plan, ArgRefusalCode.SLICE_ENDPOINT_NOT_UNIQUE,
                    "slice 的 " + where + "=" + at.describe() + " 匹配到 " + candidates.size()
                            + " 条指令，说明符 " + at.specifier() + " 未能收敛到一条"));
            return OptionalInt.empty();
        }
        noteSelection(selection, where, at, candidates, selected.get().get(0));
        return OptionalInt.of(selected.get().get(0));
    }

    /**
     * 端点有多条候选时，写下「匹配到几条、用了第几条（指令序号）」。
     *
     * <p>上游 {@code @Slice} 的端点缺省取第一条，但**选了就有代价**：区间边界挪一条，注入点就换了地方。
     * inject 族走 {@code InstructionRange} 时一直有这条说明，arg 族此前选了第一条什么也不说——两条路
     * 服务不同注解族，判据相同而记录不同，玩家看到的差别就是「有的注入能追到为什么选了这一段，有的不能」。
     */
    private static void noteSelection(
            StringBuilder note, String where, ArgAt at, List<Integer> candidates, int chosen) {
        if (candidates.size() <= 1) {
            return;
        }
        if (note.length() > 0) {
            note.append("；");
        }
        note.append(where).append('=').append(at.describe()).append(" 匹配到 ").append(candidates.size())
                .append(" 条，选用第 ").append(candidates.indexOf(chosen)).append(" 条（序号 ").append(chosen)
                .append('）');
    }

    private Optional<List<Integer>> matchQuery(
            ArgPlan plan,
            MethodCode.Method method,
            Range range,
            Optional<Variable> variable,
            List<ArgRefusal> sink) {
        OptionalInt slot = variable.map(value -> OptionalInt.of(value.slot())).orElseGet(OptionalInt::empty);
        if (plan.kind() != ArgKind.MODIFY_VARIABLE && (plan.at().kind() == AtKind.STORE
                || plan.at().kind() == AtKind.LOAD)) {
            sink.add(refuse(plan, ArgRefusalCode.AT_KIND_UNSUPPORTED,
                    "@" + plan.annotation() + " 的 at=" + plan.at().kind()
                            + " 是 @ModifyVariable 专用的上下文注入点，实参注解不能使用"));
            return Optional.empty();
        }
        List<Integer> candidates = candidates(method, plan.at(), range.from(), range.to(), slot);
        if (candidates.isEmpty()) {
            sink.add(refuse(plan, ArgRefusalCode.POINT_UNMATCHED,
                    "@" + plan.annotation() + " 的 at=" + plan.at().describe() + " 在 " + plan.slice().describe()
                            + "（第 " + range.from() + ".." + range.to() + " 条指令）内没有匹配到任何指令"));
            return Optional.empty();
        }
        if (plan.at().ordinal().isPresent()) {
            int ordinal = plan.at().ordinal().getAsInt();
            if (ordinal >= candidates.size()) {
                sink.add(refuse(plan, ArgRefusalCode.POINT_ORDINAL_OUT_OF_RANGE,
                        "@" + plan.annotation() + " 的 at.ordinal=" + ordinal + " 超出区间内的匹配条数 "
                                + candidates.size() + "（at=" + plan.at().describe() + "）"));
                return Optional.empty();
            }
            candidates = List.of(candidates.get(ordinal));
        }
        Optional<List<Integer>> specifier = applySpecifier(candidates, plan.at().specifier(), false);
        if (specifier.isEmpty()) {
            sink.add(refuse(plan, ArgRefusalCode.POINT_NOT_UNIQUE,
                    "@" + plan.annotation() + " 的 at=" + plan.at().describe() + " 使用 :ONE 说明符，但区间内匹配到 "
                            + candidates.size() + " 条指令"));
        }
        return specifier;
    }

    /**
     * 按 {@code @At} 选出候选指令序号，不做 ordinal 过滤（由调用方区分"无匹配"与"序号越界"）。
     */
    private List<Integer> candidates(
            MethodCode.Method method, ArgAt at, int from, int to, OptionalInt variableSlot) {
        List<Integer> matched = new ArrayList<>();
        if (from > to) {
            return matched;
        }
        if (at.kind() == AtKind.HEAD) {
            matched.add(from);
            return matched;
        }
        for (int index = from; index <= to; index++) {
            MethodCode.Instruction instruction = method.instructions().get(index);
            if (!matches(instruction, at, variableSlot)) {
                continue;
            }
            if (at.kind() == AtKind.INVOKE_ASSIGN) {
                // 上游 AfterInvoke 的落点：调用之后，紧跟的 store 再往后一条。
                int landing = assignmentLanding(method.instructions(), index);
                if (landing >= 0) {
                    matched.add(landing);
                }
                continue;
            }
            matched.add(index);
        }
        if (at.kind() == AtKind.TAIL && !matched.isEmpty()) {
            return List.of(matched.get(matched.size() - 1));
        }
        return matched;
    }

    private boolean matches(MethodCode.Instruction instruction, ArgAt at, OptionalInt variableSlot) {
        return switch (at.kind()) {
            case HEAD -> false;
            case TAIL, RETURN -> instruction.isReturn();
            case INVOKE -> instruction.isMethodCall()
                    && at.target().map(target -> matchesMember(target, instruction.owner(), instruction.name(),
                            instruction.descriptor())).orElse(false);
            case FIELD -> instruction.isFieldAccess()
                    && at.target().map(target -> matchesMember(target, instruction.owner(), instruction.name(),
                            instruction.descriptor())).orElse(false);
            case NEW -> instruction.isNew()
                    && at.target().map(target -> target.descriptor().equals(instruction.descriptor())).orElse(false);
            case CONSTANT -> at.constant()
                    .flatMap(probe -> instruction.constant().filter(probe::matches))
                    .isPresent();
            case STORE -> instruction.isStore() && variableSlot.isPresent()
                    && instruction.varIndex() == variableSlot.getAsInt();
            case LOAD -> instruction.isLoad() && variableSlot.isPresent()
                    && instruction.varIndex() == variableSlot.getAsInt();
            // ArgAt 不承载 opcode 元素（实参族的 @At 白名单没有它，写了会在解析层被拒），所以这里只按跳转匹配。
            case JUMP -> isJump(instruction.opcode());
            case INVOKE_ASSIGN -> instruction.isMethodCall()
                    && returnsValue(instruction.descriptor())
                    && at.target().map(target -> matchesMember(target, instruction.owner(), instruction.name(),
                            instruction.descriptor())).orElse(false);
            // INVOKE_STRING 需要「前一条是同一个字符串的 LDC」，实参族还没有这条判据。
            case INVOKE_STRING -> false;
        };
    }

    /** 上游 AfterInvoke 的落点：那次调用之后；紧跟的 store 再往后一条。无后续指令时给 -1。 */
    private static int assignmentLanding(List<MethodCode.Instruction> instructions, int callIndex) {
        int landing = callIndex + 1;
        if (landing >= instructions.size()) {
            return -1;
        }
        int opcode = instructions.get(landing).opcode();
        boolean store = opcode >= org.objectweb.asm.Opcodes.ISTORE
                && opcode <= org.objectweb.asm.Opcodes.ASTORE;
        return store ? landing + 1 : landing;
    }

    /** 返回类型非 void 的调用才可能被赋值：上游 AfterInvoke 直接丢掉 void 调用。 */
    private static boolean returnsValue(String descriptor) {
        int paren = descriptor.lastIndexOf(')');
        return paren >= 0 && paren + 1 < descriptor.length() && descriptor.charAt(paren + 1) != 'V';
    }

    /** 跳转指令（{@code JumpInsnNode} 那一族，不含 switch）。 */
    private static boolean isJump(int opcode) {
        return (opcode >= org.objectweb.asm.Opcodes.IFEQ && opcode <= org.objectweb.asm.Opcodes.JSR)
                || opcode == org.objectweb.asm.Opcodes.IFNULL
                || opcode == org.objectweb.asm.Opcodes.IFNONNULL;
    }

    private boolean matchesMember(MemberRef target, String owner, String name, String descriptor) {
        if (!target.descriptor().equals(descriptor)) {
            return false;
        }
        if (target.name().isPresent() && !target.name().get().equals(name)) {
            return false;
        }
        return target.owner().map(value -> value.equals(owner)).orElse(true);
    }

    private OptionalInt applyOrdinal(List<Integer> candidates, OptionalInt ordinal) {
        if (ordinal.isEmpty()) {
            if (candidates.isEmpty()) {
                return OptionalInt.empty();
            }
            return OptionalInt.of(candidates.get(0));
        }
        int index = ordinal.getAsInt();
        if (index >= candidates.size()) {
            return OptionalInt.empty();
        }
        return OptionalInt.of(candidates.get(index));
    }

    private Optional<List<Integer>> applySpecifier(
            List<Integer> candidates, ArgAt.Specifier specifier, boolean sliceEndpoint) {
        if (candidates.isEmpty()) {
            return Optional.empty();
        }
        return switch (specifier) {
            case DEFAULT -> Optional.of(sliceEndpoint ? List.of(candidates.get(0)) : List.copyOf(candidates));
            case ALL -> sliceEndpoint ? Optional.empty() : Optional.of(List.copyOf(candidates));
            case FIRST -> Optional.of(List.of(candidates.get(0)));
            case LAST -> Optional.of(List.of(candidates.get(candidates.size() - 1)));
            case ONE -> candidates.size() == 1 ? Optional.of(List.of(candidates.get(0))) : Optional.empty();
        };
    }

    private List<ArgPoint> buildPoints(
            ArgPlan plan,
            MethodCode.Method method,
            List<Integer> matched,
            Optional<Variable> variable,
            List<ArgRefusal> sink,
            String selection) {
        List<ArgPoint> points = new ArrayList<>();
        for (int index : matched) {
            int shifted = shift(plan, index, method.instructions().size(), sink);
            if (shifted < 0) {
                continue;
            }
            MethodCode.Instruction instruction = method.instructions().get(shifted);
            if (plan.kind() == ArgKind.MODIFY_ARG) {
                OptionalInt argumentIndex = argumentIndex(plan, instruction, sink);
                if (argumentIndex.isPresent()) {
                    points.add(new ArgPoint(shifted, instruction.opcode(),
                            "arg@" + instruction.describe(), argumentIndex, OptionalInt.empty(), selection));
                }
                continue;
            }
            if (plan.kind() == ArgKind.MODIFY_ARGS) {
                if (!argsHandlerShape(plan)) {
                    sink.add(refuse(plan, ArgRefusalCode.HANDLER_SHAPE_UNSUPPORTED,
                            "条款侧判据：CLS-004（不确定时默认拒绝）。证据形态：注解 @" + plan.annotation()
                                    + " 声明在 " + plan.mixinClass() + "，处理器 " + plan.handler().member()
                                    + " 的第 1 个形参类型 = "
                                    + firstParameter(plan.handler())
                                    + "，返回值 = " + plan.handler().returnType().getDescriptor()
                                    + "，而 @" + plan.annotation() + " 只接受 void(" + ARGS_CARRIER
                                    + ")Args)。探过：宿主 " + plan.targetClass() + "#" + plan.targetSelector()
                                    + " 的 " + method.instructions().size() + " 条指令里的第 " + index
                                    + " 条（" + method.instructions().get(index).describe()
                                    + "）；参数位置只核了第 1 个形参，因为 Args 载体必须整表进"));
                    continue;
                }
                points.add(new ArgPoint(shifted, instruction.opcode(),
                        "args@" + instruction.describe(), OptionalInt.empty(), OptionalInt.empty(), selection));
                continue;
            }
            Variable selected = variable.orElseThrow();
            if (selected.local().isPresent() && !selected.local().get().covers(shifted)) {
                sink.add(refuse(plan, ArgRefusalCode.VARIABLE_OUT_OF_SCOPE,
                        "@ModifyVariable 捕获的槽位 " + selected.slot() + "（" + selected.descriptor() + "）第 "
                                + shifted + " 条指令处不在 LocalVariableTable 的作用域 ["
                                + selected.local().get().startIndex() + ", " + selected.local().get().endIndex()
                                + ") 内；该处槽位属于另一个变量"));
                continue;
            }
            points.add(new ArgPoint(shifted, instruction.opcode(), instruction.describe(),
                    OptionalInt.empty(), OptionalInt.of(selected.slot()), selection));
        }
        points.sort(Comparator.comparingInt(ArgPoint::instructionIndex));
        return points;
    }

    private int shift(ArgPlan plan, int index, int instructionCount, List<ArgRefusal> sink) {
        int shifted = index;
        if (plan.at().shift() == ArgAt.Shift.BEFORE) {
            shifted = index - 1;
        }
        if (plan.at().shift() == ArgAt.Shift.AFTER) {
            shifted = index + 1;
        }
        if (shifted < 0 || shifted >= instructionCount) {
            sink.add(refuse(plan, ArgRefusalCode.POINT_SHIFT_OUT_OF_RANGE,
                    "@" + plan.annotation() + " 的 at.shift=" + plan.at().shift() + " 把第 " + index
                            + " 条指令平移到 " + shifted + "，越出方法指令边界 [0, " + instructionCount + ")"));
            return -1;
        }
        return shifted;
    }

    private OptionalInt argumentIndex(ArgPlan plan, MethodCode.Instruction invocation, List<ArgRefusal> sink) {
        if (!invocation.isMethodCall()) {
            sink.add(refuse(plan, ArgRefusalCode.POINT_UNMATCHED,
                    "@ModifyArg 的第 " + invocation.index() + " 条指令不是方法调用（" + invocation.describe()
                            + "），无法改写实参"));
            return OptionalInt.empty();
        }
        Type[] arguments = Type.getArgumentTypes(invocation.descriptor());
        Type returnType = plan.handler().returnType();
        Type[] handlerParameters = plan.handler().parameters();
        if (handlerParameters.length == 1) {
            if (!handlerParameters[0].equals(returnType)) {
                sink.add(refuse(plan, ArgRefusalCode.HANDLER_SHAPE_UNSUPPORTED,
                        "@ModifyArg 的单实参处理器 " + plan.handler().member() + " 要求参数类型与返回类型相同，实际 "
                                + handlerParameters[0].getDescriptor() + " -> " + returnType.getDescriptor()
                                + "；Mixin 在 sanityCheck 里直接拒绝这个形状"));
                return OptionalInt.empty();
            }
        } else if (!Arrays.equals(handlerParameters, arguments)) {
            sink.add(refuse(plan, ArgRefusalCode.HANDLER_SHAPE_UNSUPPORTED,
                    "@ModifyArg 的处理器 " + plan.handler().member() + " 有 " + handlerParameters.length
                            + " 个参数，但不等于被调用方法 " + invocation.describe() + " 的形参表 "
                            + Type.getMethodDescriptor(Type.VOID_TYPE, arguments)
                            + "；多实参形态必须逐个对齐"));
            return OptionalInt.empty();
        }
        if (arguments.length == 0) {
            sink.add(refuse(plan, ArgRefusalCode.INVOCATION_HAS_NO_ARGUMENTS,
                    "被注入的调用 " + invocation.describe() + " 没有实参，@ModifyArg 无实参可改"));
            return OptionalInt.empty();
        }
        if (plan.argumentIndex().isPresent()) {
            int index = plan.argumentIndex().getAsInt();
            if (index >= arguments.length) {
                sink.add(refuse(plan, ArgRefusalCode.ARG_INDEX_OUT_OF_RANGE,
                        "@ModifyArg 的 index=" + index + " 超出 " + invocation.describe() + " 的形参个数 "
                                + arguments.length));
                return OptionalInt.empty();
            }
            if (!arguments[index].equals(returnType)) {
                sink.add(refuse(plan, ArgRefusalCode.ARG_INDEX_TYPE_MISMATCH,
                        "@ModifyArg 的 index=" + index + " 指向 " + arguments[index].getDescriptor()
                                + "，但处理器返回 " + returnType.getDescriptor()
                                + "；改写前后类型必须相同"));
                return OptionalInt.empty();
            }
            return OptionalInt.of(index);
        }
        int unique = -1;
        for (int index = 0; index < arguments.length; index++) {
            if (!arguments[index].equals(returnType)) {
                continue;
            }
            if (unique >= 0) {
                sink.add(refuse(plan, ArgRefusalCode.ARG_INDEX_AMBIGUOUS,
                        "@ModifyArg 的 index 缺省（Mixin 的 -1 自动模式）时要求同类型实参唯一，但 "
                                + invocation.describe() + " 的第 " + unique + " 与 " + index + " 个实参都是 "
                                + returnType.getDescriptor() + "；必须显式给 index"));
                return OptionalInt.empty();
            }
            unique = index;
        }
        if (unique < 0) {
            sink.add(refuse(plan, ArgRefusalCode.ARG_INDEX_NOT_FOUND,
                    "@ModifyArg 的 index 缺省（Mixin 的 -1 自动模式）时按处理器返回类型 "
                            + returnType.getDescriptor() + " 找实参，但 " + invocation.describe()
                            + " 没有同类型实参"));
            return OptionalInt.empty();
        }
        return OptionalInt.of(unique);
    }

    private static String firstParameter(HandlerRef handler) {
        Type[] parameters = handler.parameters();
        return parameters.length == 0 ? "<无参数>" : parameters[0].getDescriptor();
    }

    private boolean argsHandlerShape(ArgPlan plan) {
        Type[] parameters = plan.handler().parameters();
        return parameters.length == 1
                && parameters[0].getDescriptor().equals(ARGS_CARRIER)
                && plan.handler().returnType().equals(Type.VOID_TYPE);
    }

    private Optional<Variable> resolveVariable(ArgPlan plan, MethodCode.Method method, List<ArgRefusal> sink) {
        Type[] parameters = plan.handler().parameters();
        Type returnType = plan.handler().returnType();
        if (parameters.length == 0 || returnType.equals(Type.VOID_TYPE) || !parameters[0].equals(returnType)) {
            sink.add(refuse(plan, ArgRefusalCode.HANDLER_SHAPE_UNSUPPORTED,
                    "@ModifyVariable 的处理器 " + plan.handler().member()
                            + " 形状必须是 (T)T：第一个参数是捕获类型、返回值与它相同（可追加目标方法形参）；实际参数表 "
                            + describeParameters(plan.handler()) + "，返回值 " + returnType.getDescriptor()));
            return Optional.empty();
        }
        String capture = parameters[0].getDescriptor();
        List<MethodCode.Local> locals = method.locals();
        if (plan.variableOrdinal().isPresent()) {
            return byOrdinal(plan, method, capture, sink);
        }
        if (plan.variableIndex().isPresent()) {
            return byIndex(plan, method, capture, sink);
        }
        if (!plan.variableNames().isEmpty()) {
            return byName(plan, method, capture, sink);
        }
        return implicit(plan, method, capture, sink);
    }

    private Optional<Variable> byOrdinal(ArgPlan plan, MethodCode.Method method, String capture,
            List<ArgRefusal> sink) {
        int ordinal = plan.variableOrdinal().getAsInt();
        if (method.locals().isEmpty()) {
            sink.add(refuse(plan, ArgRefusalCode.VARIABLE_ORDINAL_WITHOUT_LVT,
                    "@ModifyVariable 的 ordinal=" + ordinal + " 需要 LocalVariableTable 才能数同类变量，但 "
                            + plan.targetSelector() + " 没有局部变量表（映射过的宿主 jar 通常被剥掉调试信息）；"
                            + "改用 index 且槽位是方法形参才能落地"));
            return Optional.empty();
        }
        List<MethodCode.Local> candidates = method.locals().stream()
                .filter(local -> local.descriptor().equals(capture))
                .filter(local -> !plan.argsOnly() || local.slot() < method.argumentSlots())
                .sorted(Comparator.comparingInt(MethodCode.Local::slot).thenComparingInt(MethodCode.Local::startIndex))
                .toList();
        if (ordinal >= candidates.size()) {
            sink.add(refuse(plan, ArgRefusalCode.VARIABLE_ORDINAL_NOT_FOUND,
                    "@ModifyVariable 的 ordinal=" + ordinal + " 超出同类型（" + capture + "）变量条数 "
                            + candidates.size()));
            return Optional.empty();
        }
        return Optional.of(variable(candidates.get(ordinal)));
    }

    private Optional<Variable> byIndex(ArgPlan plan, MethodCode.Method method, String capture,
            List<ArgRefusal> sink) {
        int slot = plan.variableIndex().getAsInt();
        if (slot == 0 && !method.isStatic()) {
            sink.add(refuse(plan, ArgRefusalCode.VARIABLE_INDEX_THIS,
                    "@ModifyVariable 的 index=0 在非静态方法上是 this，不是可捕获的局部变量；Mixin 也直接拒绝"));
            return Optional.empty();
        }
        if (!method.locals().isEmpty()) {
            Optional<MethodCode.Local> entry = method.locals().stream()
                    .filter(local -> local.slot() == slot)
                    .findFirst();
            if (entry.isEmpty()) {
                sink.add(refuse(plan, ArgRefusalCode.VARIABLE_INDEX_NOT_FOUND,
                        "@ModifyVariable 的 index=" + slot + " 在 " + plan.targetSelector()
                                + " 的 LocalVariableTable 里没有条目"));
                return Optional.empty();
            }
            if (!entry.get().descriptor().equals(capture)) {
                sink.add(refuse(plan, ArgRefusalCode.VARIABLE_INDEX_TYPE_MISMATCH,
                        "@ModifyVariable 的 index=" + slot + " 槽位类型是 " + entry.get().descriptor()
                                + "，与处理器捕获类型 " + capture + " 不一致"));
                return Optional.empty();
            }
            return Optional.of(variable(entry.get()));
        }
        String argumentDescriptor = argumentDescriptorAt(method, slot);
        if (argumentDescriptor == null) {
            sink.add(refuse(plan, ArgRefusalCode.VARIABLE_INDEX_WITHOUT_LVT,
                    "@ModifyVariable 的 index=" + slot + " 不是方法形参槽位，且 " + plan.targetSelector()
                            + " 没有 LocalVariableTable，无法核对槽位类型；非形参变量在没有局部变量表时无法落地"));
            return Optional.empty();
        }
        if (!argumentDescriptor.equals(capture)) {
            sink.add(refuse(plan, ArgRefusalCode.VARIABLE_INDEX_TYPE_MISMATCH,
                    "@ModifyVariable 的 index=" + slot + " 是形参槽位，类型 " + argumentDescriptor
                            + "，与处理器捕获类型 " + capture + " 不一致"));
            return Optional.empty();
        }
        return Optional.of(new Variable(slot, capture, Optional.empty()));
    }

    private Optional<Variable> byName(ArgPlan plan, MethodCode.Method method, String capture,
            List<ArgRefusal> sink) {
        if (method.locals().isEmpty()) {
            sink.add(refuse(plan, ArgRefusalCode.VARIABLE_NAME_WITHOUT_LVT,
                    "@ModifyVariable 的 name=" + plan.variableNames()
                            + " 需要 LocalVariableTable 才能按调试名匹配，但 " + plan.targetSelector()
                            + " 没有局部变量表；调试名在映射/混淆后会丢失，不能按名字猜槽位"));
            return Optional.empty();
        }
        List<MethodCode.Local> candidates = method.locals().stream()
                .filter(local -> plan.variableNames().contains(local.name()))
                .filter(local -> local.descriptor().equals(capture))
                .filter(local -> !plan.argsOnly() || local.slot() < method.argumentSlots())
                .toList();
        if (candidates.isEmpty()) {
            sink.add(refuse(plan, ArgRefusalCode.VARIABLE_NAME_NOT_FOUND,
                    "@ModifyVariable 的 name=" + plan.variableNames() + " 在 LocalVariableTable 里没有类型为 "
                            + capture + " 的匹配变量"));
            return Optional.empty();
        }
        List<Integer> slots = candidates.stream().map(MethodCode.Local::slot).distinct().toList();
        if (slots.size() > 1) {
            sink.add(refuse(plan, ArgRefusalCode.VARIABLE_NAME_AMBIGUOUS,
                    "@ModifyVariable 的 name=" + plan.variableNames() + " 命中 " + slots.size()
                            + " 个同类型变量（槽位 " + slots + "），无法确定捕获哪一个"));
            return Optional.empty();
        }
        return Optional.of(variable(candidates.get(0)));
    }

    private Optional<Variable> implicit(ArgPlan plan, MethodCode.Method method, String capture,
            List<ArgRefusal> sink) {
        if (method.locals().isEmpty()) {
            sink.add(refuse(plan, ArgRefusalCode.VARIABLE_IMPLICIT_WITHOUT_LVT,
                    "@ModifyVariable 没有 ordinal/index/name 判别器时，必须在 LocalVariableTable 里证明"
                            + "同类型变量唯一，但 " + plan.targetSelector() + " 没有局部变量表"));
            return Optional.empty();
        }
        List<MethodCode.Local> candidates = method.locals().stream()
                .filter(local -> local.descriptor().equals(capture))
                .filter(local -> !plan.argsOnly() || local.slot() < method.argumentSlots())
                .toList();
        List<Integer> slots = candidates.stream().map(MethodCode.Local::slot).distinct().toList();
        if (slots.isEmpty()) {
            sink.add(refuse(plan, ArgRefusalCode.VARIABLE_IMPLICIT_NOT_FOUND,
                    "@ModifyVariable 没有判别器，且 LocalVariableTable 里没有类型为 " + capture + " 的变量"));
            return Optional.empty();
        }
        if (slots.size() > 1) {
            sink.add(refuse(plan, ArgRefusalCode.VARIABLE_IMPLICIT_AMBIGUOUS,
                    "@ModifyVariable 没有判别器，但 LocalVariableTable 里有 " + slots.size()
                            + " 个类型为 " + capture + " 的变量（槽位 " + slots + "）；Mixin 的隐式模式要求唯一"));
            return Optional.empty();
        }
        return Optional.of(variable(candidates.get(0)));
    }

    private Variable variable(MethodCode.Local local) {
        return new Variable(local.slot(), local.descriptor(), Optional.of(local));
    }

    /** 槽位是形参时返回它的描述符；落在 long/double 的第二格或越界时返回空。 */
    private String argumentDescriptorAt(MethodCode.Method method, int slot) {
        int current = method.isStatic() ? 0 : 1;
        for (Type argument : method.argumentTypes()) {
            if (current == slot) {
                return argument.getDescriptor();
            }
            current += argument.getSize();
        }
        return null;
    }

    private String describeParameters(HandlerRef handler) {
        StringBuilder text = new StringBuilder("(");
        Type[] parameters = handler.parameters();
        for (int index = 0; index < parameters.length; index++) {
            if (index > 0) {
                text.append(", ");
            }
            text.append(parameters[index].getDescriptor());
        }
        return text.append(')').toString();
    }

    private ArgResolveResult refused(ArgPlan plan, List<ArgRefusal> refusals) {
        return new ArgResolveResult.Refused(plan, refusals);
    }

    private ArgResolveResult refused(ArgPlan plan, ArgRefusal refusal) {
        return new ArgResolveResult.Refused(plan, List.of(refusal));
    }

    private ArgRefusal refuseUnreadable(RuntimeException malformed, ArgPlan plan) {
        return new ArgRefusal(
                ArgRefusalCode.UNREADABLE_CLASS,
                plan.targetClass(),
                plan.targetSelector(),
                "宿主 class 字节码无法解析: " + malformed.getMessage());
    }

    private ArgRefusal refuse(ArgPlan plan, ArgRefusalCode code, String reason) {
        return new ArgRefusal(code, plan.targetClass(), declaration(plan), reason);
    }

    private String declaration(ArgPlan plan) {
        return plan.targetSelector() + " @" + plan.annotation();
    }

    private static String normalize(String className) {
        return className.replace('/', '.');
    }

    /** 指令区间，闭区间两端。 */
    private record Range(int from, int to, String selection) {

        private Range {
            selection = selection == null ? "" : selection;
        }
    }

    /** 捕获到的局部变量：槽位、描述符，以及可能的 LocalVariableTable 条目（用于作用域核对）。 */
    private record Variable(int slot, String descriptor, Optional<MethodCode.Local> local) {}
}
