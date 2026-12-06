package dev.unimute.inject;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.OptionalInt;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * {@code at = @At(...)} 的读取器：把一个 {@code @At} 翻成 {@link InjectionPoint}，翻不了就落一条拒绝。
 *
 * <p>解释六类元素：{@code value}、{@code target}、{@code ordinal}、{@code remap}、{@code shift}/{@code by}、
 * {@code opcode}。{@code remap} 允许出现但被忽略——UMIR 按字面量解析目标名，重映射表对计划无意义（与既有
 * {@code docs/neo-forge-capabilities.md} 对 refmap 的处置一致）。
 *
 * <p>{@code shift}/{@code by} 与 {@code opcode} 会改变"落在哪条指令上"，所以它们必须被<b>解释</b>而不是忽略：
 * 忽略 {@code shift = AFTER} 会把注入放在调用之前，模组行为随之改变而日志里一切正常。解释不了的元素
 * （{@code id} 之类）照样拒绝，理由写清是哪个元素。
 *
 * <p>{@code args} 只有 {@code @At("CONSTANT")} 有语义（判别式，见 {@link ConstantArgs}）。写在别的注入点上
 * 上游会忽略它，但那等于「作者写了筛选条件、我们当没看见」，所以这里带码拒绝而不是默默丢掉。
 */
final class AtReader {

    /**
     * 注入点族解释的元素：{@link AtElements#COMMON} 加上本族额外承载的 {@code by}/{@code opcode}/
     * {@code id} 与作为元素的 {@code slice}。共同那一份读的是同一个常量，不许在这里再抄一遍。
     */
    private static final Set<String> AT_ELEMENTS = union(AtElements.COMMON,
            Set.of("by", "opcode", "id", "slice"));

    private static Set<String> union(Set<String> left, Set<String> right) {
        java.util.Set<String> both = new java.util.LinkedHashSet<>(left);
        both.addAll(right);
        return java.util.Collections.unmodifiableSet(both);
    }

    private AtReader() {}

    static Optional<InjectionPoint> read(
            ParseContext context,
            String annotationName,
            AnnotationElements annotation,
            Set<AtKind> supportedKinds,
            List<InjectionRejection> sink,
            List<SelectorGap> gaps) {
        String origin = "@" + annotationName + " 的 at";
        Optional<AnnotationElements> nested = annotation.nested("at");
        if (nested.isEmpty()) {
            sink.add(refuse(context, InjectionRejectionCode.AT_MISSING,
                    origin + " 缺失，且该注解没有声明默认注入点；只有 @Inject 的 HEAD 缺省可以推断"));
            return Optional.empty();
        }
        AnnotationElements at = nested.get();
        Optional<AnnotationElements> desc = at.nested("desc");
        if (desc.isPresent() && carriesDescriptor(desc.get())) {
            // 上游 0.8.5 的 @At.desc 是正式元素（org.spongepowered.asm.mixin.injection.Desc，At.java:48
            // 声明 Desc desc() default @Desc("")）。它把注入点收窄到某个具体成员；我们没实现这一维，
            // 丢掉这个约束会把落点放大到同族全部指令上——字节码被改在没人要求的位置，而日志里一切正常。
            // 所以这条声明不注入（缺口），同一类的其余声明照常加载。
            // 每个目标类一行：台账的 owner 是从目标类算出来的，拼成 "A,B" 会让这一行谁也归不上。
            for (String target : context.targetClasses()) {
                gaps.add(new SelectorGap(LedgerCodes.AT_ELEMENT_UNSUPPORTED, context.mixinClass(),
                        context.handlerMember(), target, describeDesc(desc.get()),
                        origin + " 的 at.desc（上游 0.8.5 元素）本骨架未实现，该声明不注入："
                                + "Desc 带 owner/value/ret/args/min/max，它把注入点收窄到某个具体成员；"
                                + "丢掉这个约束会把落点放大到同族全部指令上，字节码会被改在没人要求的位置，"
                                + "而日志里一切正常。这是我们没实现这一维，不是模组写错了键；"
                                + "同一类的其余声明照常加载"));
            }
            return Optional.empty();
        }
        for (String name : at.names()) {
            if ("desc".equals(name)) {
                // 走到这里说明 desc 写的是缺省值（@Desc("")），与不写等价：它不构成筛选条件，
                // 也不是我们没解释的元素。
                continue;
            }
            if ("id".equals(name)) {
                // 上游：未知 id 静默退化成「整个方法」（MethodSlices:81-83 + InjectorTarget:147-160）。
                // 我们不这么做：范围放大 = 静默错做，见 InjectionRejectionCode#AT_SLICE_ID_UNKNOWN。
                sink.add(refuse(context, InjectionRejectionCode.AT_SLICE_ID_UNKNOWN,
                        origin + " 写了 id=\"" + at.atom("id").orElse("") + "\"，这个 slice 我们没有解析；"
                                + "上游在这里会退化成「整个方法」，我们不这么做——"
                                + "范围被放大到整方法会让注入「看起来成功」却打错位置"));
                continue;
            }
            if (!AT_ELEMENTS.contains(name)) {
                sink.add(refuse(context, InjectionRejectionCode.AT_ELEMENT_UNSUPPORTED,
                        origin + " 的元素 " + name + " 未被解释，忽略会改变注入位置"));
            }
        }
        Optional<String> literal = at.atom("value");
        if (literal.isEmpty()) {
            sink.add(refuse(context, InjectionRejectionCode.AT_MISSING,
                    origin + " 缺少 value，无法确定注入点种类"));
            return Optional.empty();
        }
        Optional<AtKind> kind = AtKind.byName(literal.get());
        if (kind.isEmpty()) {
            sink.add(refuseUnreadable(context, customKindCode(literal.get()),
                    origin + " 的 value=\"" + literal.get() + "\" 不在内置注入点词表里，也不是类名形态："
                            + "上游 @At 只认内置种类、Mixin 配置 plugin 里注册的注入点 id、或 InjectionPoint 实现的"
                            + "全限定类名；这一串对不上任何一类，上游同样会硬失败（InvalidInjectionPointException）。"
                            + "我们不替它猜一个落点——猜出来的位置会看起来注入成功、实际打在没人要求的地方。"
                            + "内置的注入点是 " + joinNames(java.util.EnumSet.allOf(AtKind.class)) + " 这些；"
                            + "若只想注入普通调用点，把 value 改成 INVOKE/FIELD/NEW 并给 target"));
            return Optional.empty();
        }
        if (!supportedKinds.contains(kind.get())) {
            sink.add(refuse(context, InjectionRejectionCode.AT_KIND_UNSUPPORTED,
                    origin + "=" + kind.get() + " 不被该注解支持，骨架支持 " + joinNames(supportedKinds)));
            return Optional.empty();
        }
        Optional<String> target = at.text("target");
        if (AtKind.TARGET_BEARING.contains(kind.get()) && target.isEmpty()) {
            sink.add(refuse(context, InjectionRejectionCode.AT_TARGET_MISSING,
                    origin + "=" + kind.get() + " 必须给出 target，否则无法确定注入到哪个调用/字段"));
            return Optional.empty();
        }
        if (!AtKind.TARGET_BEARING.contains(kind.get()) && target.isPresent()) {
            sink.add(refuse(context, InjectionRejectionCode.AT_TARGET_UNEXPECTED,
                    origin + "=" + kind.get() + " 不接受 target=\"" + target.get() + "\""));
            return Optional.empty();
        }
        OptionalInt ordinal = at.number("ordinal").stream().mapToInt(Math::toIntExact).findFirst();
        Optional<AtShift> shift = Optional.empty();
        OptionalInt shiftAmount = OptionalInt.empty();
        Optional<String> shiftName = at.atom("shift");
        if (shiftName.isPresent() && !"NONE".equals(shiftName.get())) {
            Optional<AtShift> parsed = AtShift.byName(shiftName.get());
            if (parsed.isEmpty()) {
                sink.add(refuseUnreadable(context, InjectionRejectionCode.AT_ELEMENT_UNSUPPORTED,
                        origin + " 的 shift=\"" + shiftName.get() + "\" 不在 BEFORE/AFTER/BY/NONE 之内："
                                + "读不出落点位置，按「没写 shift」处理会把注入放在调用之前"));
                return Optional.empty();
            }
            if ("Redirect".equals(annotationName) && parsed.get() != AtShift.BY) {
                sink.add(refuse(context, InjectionRejectionCode.AT_ELEMENT_UNSUPPORTED,
                        origin + " 的 shift=" + parsed.get() + " 落在 @Redirect 上：就地替换只换那条调用，"
                                + "把注入点挪到相邻指令就不是替换那条调用了"));
                return Optional.empty();
            }
            shift = parsed;
            shiftAmount = at.number("by").stream().mapToInt(Math::toIntExact).findFirst();
        } else if (at.names().contains("by") && !at.number("by").isEmpty()) {
            sink.add(refuse(context, InjectionRejectionCode.AT_ELEMENT_UNSUPPORTED,
                    origin + " 写了 by 却没写 shift：步长没有宿主，忽略它会改变注入位置"));
            return Optional.empty();
        }
        OptionalInt opcode = OptionalInt.empty();
        OptionalLong rawOpcode = at.number("opcode");
        if (!rawOpcode.isEmpty()) {
            long value = rawOpcode.getAsLong();
            boolean jumpOpcode = kind.get() != AtKind.JUMP || JUMP_OPCODES.contains((int) value);
            if (!OPCODE_KINDS.contains(kind.get()) || !jumpOpcode || value <= 0 || value > 255) {
                sink.add(refuse(context, InjectionRejectionCode.AT_ELEMENT_UNSUPPORTED,
                        origin + " 的 opcode=" + value + " 不能用在 " + kind.get()
                                + " 上：它只用来在同族注入点里按操作码收窄（INVOKE/FIELD/LOAD/STORE），"
                                + "取值须是 1..255"));
                return Optional.empty();
            }
            opcode = OptionalInt.of((int) value);
        }
        Optional<ConstantArgs> constant = Optional.empty();
        Optional<Map<String, String>> args = ConstantArgs.argsOf(at);
        if (args.isPresent() && kind.get() == AtKind.INVOKE_STRING) {
            // 判别式读不出来时 ldcDiscriminator 已经把拒绝记进 sink；这里用 map 直接表达
            // 「读到了就产出注入点，读不到就不产出」，不留一个静默退出分支。
            Optional<ConstantArgs> ldc = ldcDiscriminator(context, origin, args.get(), target, sink);
            Optional<AtShift> finalShift = shift;
            OptionalInt finalShiftAmount = shiftAmount;
            OptionalInt finalOpcode = opcode;
            return ldc.map(seen -> new InjectionPoint(kind.get(), target, ordinal, finalShift, finalShiftAmount,
                    finalOpcode, Optional.of(seen)));
        }
        if (args.isPresent() && kind.get() != AtKind.CONSTANT) {
            sink.add(refuse(context, InjectionRejectionCode.AT_ELEMENT_UNSUPPORTED,
                    origin + " 写了 args=" + args.get() + "，但只有 CONSTANT 注入点解释 args（常量判别式）；"
                            + kind.get() + " 上没有它要筛的东西，忽略等于悄悄丢了作者的筛选条件"));
            return Optional.empty();
        }
        if (args.isPresent()) {
            ConstantArgs.Parse parsed = ConstantArgs.parse(args.get());
            if (parsed.failed()) {
                sink.add(refuse(context, codeOf(parsed.reason().orElseThrow()), origin + "=" + kind.get()
                        + " 的 args 无法成为判别式：" + parsed.detail()));
                return Optional.empty();
            }
            constant = parsed.args();
        } else if (kind.get() == AtKind.CONSTANT) {
            // 上游 BeforeConstant(InjectionPointData)：count == 0 时 matchByType 留在 "V" 并直接抛
            // "No constant discriminator could be parsed in @At(\"CONSTANT\") args"。
            sink.add(refuse(context, InjectionRejectionCode.AT_CONSTANT_DISCRIMINATOR_MISSING,
                    origin + "=CONSTANT 没有 args 判别式：它必须指明落在哪一种常量上，"
                            + "不像 @Constant 可以按方法返回类型匹配"));
            return Optional.empty();
        }
        Optional<String> sliceName = at.text("slice");
        if (sliceName.isPresent()) {
            Optional<String> carried = annotation.nested("slice").flatMap(elements -> elements.text("id"));
            if (carried.isEmpty() || !carried.get().equals(sliceName.get())) {
                sink.add(refuse(context, InjectionRejectionCode.AT_SLICE_SELECTION_UNSUPPORTED,
                        origin + " 的 slice=\"" + sliceName.get() + "\" 要在多条 @Slice 里按 id 挑一条，"
                                + "而这条注解在当前形态下只有 "
                                + (carried.isEmpty() ? "一条没有 id 的 slice" : "id 为 \"" + carried.get() + "\" 的那一条")
                                + "：挑不中就只能拒绝——按现有那一条算会把注入封到另一段代码里，"
                                + "这是我们的能力边界（单 slice 承载），不是模组写错"));
                return Optional.empty();
            }
        }
        return Optional.of(new InjectionPoint(kind.get(), target, ordinal, shift, shiftAmount, opcode, constant));
    }

    /**
     * {@code INVOKE_STRING} 的判别式：上游 {@code BeforeStringInvoke} 必读命名参数 {@code ldc}
     * （{@code points/BeforeStringInvoke.java:108-116}），并要求目标签名恰为 {@code (Ljava/lang/String;)V}
     * （同文件 {@code :117-120}）。两件缺一件它就抛，我们也一样，只是换成带码的拒绝。
     */
    private static Optional<ConstantArgs> ldcDiscriminator(ParseContext context, String origin,
            Map<String, String> args, Optional<String> target, List<InjectionRejection> sink) {
        Optional<String> ldc = Optional.ofNullable(args.get("ldc"));
        if (ldc.isEmpty() || ldc.get().isEmpty()) {
            sink.add(refuse(context, InjectionRejectionCode.AT_ELEMENT_UNSUPPORTED,
                    origin + "=INVOKE_STRING 必须写 args = {\"ldc=<字符串>\"}：它匹配的是「先用 LDC 压了那个"
                            + "字符串、紧接着调用目标方法」这一对指令，没有 ldc 判别式就无从区分"
                            + "（上游在这里抛 requires named argument \"ldc\"）；args 里现在有 " + args.keySet()));
            return Optional.empty();
        }
        if (args.size() > 1) {
            sink.add(refuse(context, InjectionRejectionCode.AT_ELEMENT_UNSUPPORTED,
                    origin + "=INVOKE_STRING 的 args 只解释 ldc，多出来的 " + args.keySet()
                            + " 上游也不读，忽略它们等于丢掉作者写的筛选条件"));
            return Optional.empty();
        }
        Optional<dev.unimute.inject.injectAt.AtTarget> parsed =
                target.flatMap(dev.unimute.inject.injectAt.AtTarget::parse);
        if (parsed.isPresent() && !STRING_VOID_SIG.equals(parsed.get().descriptor())) {
            sink.add(refuse(context, InjectionRejectionCode.AT_ELEMENT_UNSUPPORTED,
                    origin + "=INVOKE_STRING 的目标签名必须是 " + STRING_VOID_SIG + "，而写的是 "
                            + parsed.get().descriptor()
                            + "：上游 BeforeStringInvoke 构造时就要求目标收一个 String、返回 void"));
            return Optional.empty();
        }
        return Optional.of(new ConstantArgs(ConstantMatch.Kind.STRING, Optional.of(ldc.get())));
    }

    /**
     * 自定义 {@code at.value} 的两档归因，分成两个码是因为修复动作不同：
     * 类名形态是「上游允许写注入点实现的全限定类名」，裸 id 形态是「配置 plugin 注册的 id」。
     */
    private static InjectionRejectionCode customKindCode(String literal) {
        return literal.indexOf('.') >= 0 || literal.indexOf('/') >= 0
                ? InjectionRejectionCode.AT_CUSTOM_INJECTION_POINT_UNSUPPORTED
                : InjectionRejectionCode.AT_KIND_UNKNOWN;
    }

    /** 判别式读不出来的原因对应哪个拒绝码：四种修复动作不同，不许并成一条。 */
    private static InjectionRejectionCode codeOf(ConstantArgs.Reason reason) {
        return switch (reason) {
            case DISCRIMINATOR_MISSING -> InjectionRejectionCode.AT_CONSTANT_DISCRIMINATOR_MISSING;
            case DISCRIMINATOR_CONFLICT -> InjectionRejectionCode.CONSTANT_DISCRIMINATOR_CONFLICT;
            case VALUE_UNREADABLE, ELEMENT_UNKNOWN -> InjectionRejectionCode.AT_ELEMENT_UNSUPPORTED;
            case ZERO_CONDITION_UNSUPPORTED -> InjectionRejectionCode.CONSTANT_ZERO_CONDITION_UNSUPPORTED;
        };
    }

    /** {@code opcode} 只对这几类注入点有意义：它们天然的匹配键会命中多个操作码。 */
    private static final Set<AtKind> OPCODE_KINDS =
            Set.of(AtKind.INVOKE, AtKind.FIELD, AtKind.LOAD, AtKind.STORE, AtKind.JUMP);

    /** 上游 {@code JumpInsnPoint} 接受的跳转操作码（{@code points/JumpInsnPoint.java:47-51}）。 */
    private static final java.util.Set<Integer> JUMP_OPCODES = java.util.Set.of(
            org.objectweb.asm.Opcodes.IFEQ, org.objectweb.asm.Opcodes.IFNE, org.objectweb.asm.Opcodes.IFLT,
            org.objectweb.asm.Opcodes.IFGE, org.objectweb.asm.Opcodes.IFGT, org.objectweb.asm.Opcodes.IFLE,
            org.objectweb.asm.Opcodes.IF_ICMPEQ, org.objectweb.asm.Opcodes.IF_ICMPNE,
            org.objectweb.asm.Opcodes.IF_ICMPLT, org.objectweb.asm.Opcodes.IF_ICMPGE,
            org.objectweb.asm.Opcodes.IF_ICMPGT, org.objectweb.asm.Opcodes.IF_ICMPLE,
            org.objectweb.asm.Opcodes.IF_ACMPEQ, org.objectweb.asm.Opcodes.IF_ACMPNE,
            org.objectweb.asm.Opcodes.GOTO, org.objectweb.asm.Opcodes.JSR,
            org.objectweb.asm.Opcodes.IFNULL, org.objectweb.asm.Opcodes.IFNONNULL);

    /** 上游 {@code BeforeStringInvoke} 只认「一个 String 实参、返回 void」的目标签名。 */
    private static final String STRING_VOID_SIG = "(Ljava/lang/String;)V";

    /** 供拒绝理由使用的种类清单，升序，保证同一输入给出同一段文本。 */
    private static String joinNames(Set<AtKind> kinds) {
        return kinds.stream().map(Enum::name).sorted().collect(Collectors.joining("/"));
    }

    private static InjectionRejection refuse(
            ParseContext context, InjectionRejectionCode code, String reason) {
        return new InjectionRejection(code, context.mixinClass(), context.handlerMember(), reason,
                context.soleTargetOrEmpty());
    }

    /** 原文读不懂（词表外的字面量）：整类不成立，见 {@link InjectionRejection#asUnreadable()}。 */
    private static InjectionRejection refuseUnreadable(
            ParseContext context, InjectionRejectionCode code, String reason) {
        return refuse(context, code, reason).asUnreadable();
    }

    /** {@code desc} 是否真的写了筛选条件：缺省 {@code @Desc("")} 与不写等价。 */
    private static boolean carriesDescriptor(AnnotationElements desc) {
        for (String name : desc.names()) {
            if (!"value".equals(name) || !desc.atom("value").orElse("").isBlank()) {
                return true;
            }
        }
        return false;
    }

    /** {@code desc} 的原文（写了哪些成员就列哪些），进台账的选择器一栏。 */
    private static String describeDesc(AnnotationElements desc) {
        List<String> parts = new ArrayList<>();
        for (String name : desc.names()) {
            parts.add(name + "=" + desc.atom(name).orElse(""));
        }
        return "@Desc(" + String.join(", ", parts) + ")";
    }
}
