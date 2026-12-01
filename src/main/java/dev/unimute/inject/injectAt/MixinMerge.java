package dev.unimute.inject.injectAt;

import dev.unimute.inject.InjectionPlan;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * Mixin 类合入宿主：把处理器（以及它顺手要用到的成员）搬进宿主类，让注入能以 {@code this.handler()}
 * 或 {@code INVOKESTATIC host.handler()} 的形态落地。
 *
 * <p>为什么必须合入而不是"直接调 Mixin 类的成员"：Mixin 语义里处理器就是目标类的成员，
 * {@code this} 是宿主实例、{@code @Shadow} 成员就是宿主成员。跨类调用要求 Mixin 类自己可加载、要求把宿主实例
 * 硬塞成参数，一旦处理器的字段引用指着 Mixin 类而不是宿主类，跑起来读到的是另一份状态。
 *
 * <p>合入的范围沿<b>继承链闭合</b>：真实模组会把混入状态拆到父 Mixin 类里（例如 Sodium 的
 * {@code MinecraftClientMixin} 用的 {@code @Shadow} 字段声明在它的父类上），所以这里从计划指向的 Mixin 类出发，
 * 沿着父类与接口把它们一并纳入成员索引，再从处理器出发把用到的成员一起搬走。{@code @Shadow} 成员不搬——
 * 它们本来就属于宿主，只核对宿主里真有。
 *
 * <p>撞名不拒而改名：要合入的成员与宿主已有成员同名同描述符时，按上游那套「一律加前缀」改名——前缀由
 * Mixin 类名推出（{@code unimute$<简单名>$<哈希>$<原名>}），只改我们合进去的成员，每次改名留一行
 * {@code merged member renamed …} 台账。所以「同名同描述符」在这里不是失败形态，没有对应的拒绝码。
 *
 * <p>不猜的地方：{@code @Shadow} 成员宿主里没有、或引用到的成员在整条 Mixin 继承链上都没有声明时拒绝；
 * 方法体里出现把 Mixin 类自己当类型用（NEW/checkcast/类常量）时拒绝。
 */
public final class MixinMerge {

    private static final String MIXIN_ANNOTATION_PREFIX = "Lorg/spongepowered/asm/mixin/";
    private static final String SHADOW = MIXIN_ANNOTATION_PREFIX + "Shadow;";
    private static final String UNIQUE = MIXIN_ANNOTATION_PREFIX + "Unique;";
    private static final String COERCE = MIXIN_ANNOTATION_PREFIX + "injection/Coerce;";
    private static final String MERGED_PREFIX = "unimute$";

    /** 合入结果：宿主字节码 + 处理器成员到宿主成员的对应表（键是 {@code mixinClass#member}）。 */
    public sealed interface Result permits Applied, Refused {}

    /** 合入成功。{@code handlers} 的键是 {@code Mixin 点分类名#成员}。 */
    public record Applied(byte[] hostBytes, Map<String, HandlerMethod> handlers) implements Result {

        public Applied {
            if (hostBytes == null) {
                throw new IllegalArgumentException("applied.hostBytes 不得为空");
            }
            handlers = Map.copyOf(handlers);
        }

        @Override
        public byte[] hostBytes() {
            return hostBytes.clone();
        }
    }

    /** 合入失败：这批计划的处理器一条也落不下去，理由带码。 */
    public record Refused(TransformRejectionCode code, String reason) implements Result {

        public Refused {
            if (code == null) {
                throw new IllegalArgumentException("refused.code 不得为空");
            }
            reason = reason == null ? "" : reason;
        }
    }

    private MixinMerge() {}

    /**
     * 把 {@code mixinBytes} 声明的处理器合入 {@code hostBytes}。
     *
     * @param hostBytes    宿主类字节码（可能是已被前面的注入改过的版本）
     * @param hostInternal 宿主类内部名
     * @param mixinBytes   Mixin 类字节码
     * @param plans        指向这个 Mixin 类的注入计划
     * @param relatives    同批输入的其它类字节码（内部名 → 字节），用来沿着 Mixin 自己的继承链解析成员
     */
    public static Result merge(
            byte[] hostBytes,
            String hostInternal,
            byte[] mixinBytes,
            List<InjectionPlan> plans,
            Map<String, byte[]> relatives) {
        return mergeHandlers(hostBytes, hostInternal, mixinBytes, handlerNames(plans), intrinsicMembers(plans),
                relatives, Set.of(), Map.of(),
                java.util.function.UnaryOperator.identity(), unused -> { });
    }

    public static Result merge(
            byte[] hostBytes,
            String hostInternal,
            byte[] mixinBytes,
            List<InjectionPlan> plans,
            Map<String, byte[]> relatives,
            Set<String> keptOut) {
        return mergeHandlers(hostBytes, hostInternal, mixinBytes, handlerNames(plans), intrinsicMembers(plans),
                relatives, keptOut, Map.of(),
                java.util.function.UnaryOperator.identity(), unused -> { });
    }

    /**
     * 合入时<b>不</b>写出某些处理器，但仍然合入它们引用的成员。
     *
     * <p>{@code @Overwrite} 要的就是这个：它的处理器体与方法体同名同描述符，写进宿主会和目标方法撞车
     * （那不是冲突，是它本来的语义），可是处理器体引用的 {@code @Shadow} 字段、私有助手方法必须先存在于宿主，
     * 否则换完体以后这些引用指向空气。所以"处理器自己不合入"与"它依赖的成员要合入"必须分开说。
     *
     * @param keptOut 处理器键（{@code name+descriptor}）：只合依赖，不写自己
     * @param classTable 宿主类表（内部名 → 字节）：{@code @Shadow} 声明的成员可能声明在父类上，
     *                   只看宿主自己声明的成员会把真实存在的继承成员判成"不存在"
     */
    public static Result merge(
            byte[] hostBytes,
            String hostInternal,
            byte[] mixinBytes,
            List<InjectionPlan> plans,
            Map<String, byte[]> relatives,
            Set<String> keptOut,
            Map<String, byte[]> classTable) {
        return mergeHandlers(hostBytes, hostInternal, mixinBytes, handlerNames(plans), intrinsicMembers(plans),
                relatives, keptOut, classTable,
                java.util.function.UnaryOperator.identity(), unused -> { });
    }

    /**
     * 同上，并把每一处改名交给 {@code renameSink}。
     *
     * <p>改名的理由是上游语义：两个不同 Mixin 往同一个宿主类各合一个同名处理器不是冲突，是两个私有
     * 实现恰好同名，Mixin 自己也是靠给合并成员加前缀来消除歧义。但**改名是我们做的选择**，按项目口径
     * 必须落在台账上，所以每一处都报出来，不许静默。
     */
    public static Result merge(
            byte[] hostBytes,
            String hostInternal,
            byte[] mixinBytes,
            List<InjectionPlan> plans,
            Map<String, byte[]> relatives,
            Set<String> keptOut,
            Map<String, byte[]> classTable,
            java.util.function.Consumer<String> renameSink) {
        return mergeHandlers(hostBytes, hostInternal, mixinBytes, handlerNames(plans), intrinsicMembers(plans),
                relatives, keptOut, classTable,
                java.util.function.UnaryOperator.identity(), renameSink);
    }

    /**
     * 同上，并先把成员键换到宿主命名空间再比对与改名。
     *
     * <p>为什么必须有这一维：Forge 制品的 {@code @Shadow} 写的是 SRG 名（{@code f_118468_}），而宿主索引用的是
     * 另一套名字（{@code byPath}）。不做投影时，这里会报「@Shadow 声明的 f_118468_ 在宿主里不存在」——
     * 那是把我们的命名空间问题记成模组的声明错误（假缺口）。投影同时用在<b>存在性核对</b>与
     * <b>引用改名</b>上：只做前一半会放过核对，却把处理器字节里对 {@code f_118468_} 的引用留给一个不存在的字段，
     * 那是「核过了、写出来是坏的」，比直接拒更贵。
     *
     * @param memberProjection 成员键 → 宿主命名空间的键；翻不了时原样返回，{@code null} 退回原键
     */
    /**
     * 计划 → 处理器成员名。合入只关心「哪些成员要搬」，与注解种类无关：实参族（{@code @ModifyArg} 一族）
     * 的实例处理器要落地，同样得先把它搬进宿主，否则调用点压进去的 {@code this} 是个不存在的接收者。
     */
    public static java.util.List<String> handlerNames(List<InjectionPlan> plans) {
        return plans.stream().map(InjectionPlan::handler).toList();
    }

    /**
     * 计划里「落点是本混入类 {@code @Intrinsic} 自合并成员」的那些成员键。
     *
     * <p>这份判据在解析期由 {@link dev.unimute.inject.IntrinsicMembers} 算过一次（{@code @Intrinsic}
     * 且 {@code displace=false} 且目标类当前没有），计划上的标记就是那次判定的结果。合入这一步只**消费**
     * 它，不重算：两份判据迟早会分叉，而分叉之后正是「解析期放行、改写期找不到方法」这个形状。
     */
    public static java.util.List<String> intrinsicMembers(List<InjectionPlan> plans) {
        return plans.stream()
                .filter(InjectionPlan::selfMergedMember)
                .map(InjectionPlan::targetSelector)
                .distinct()
                .toList();
    }

    /** 不带自合并成员的合入：行为与引入 {@code @Intrinsic} 支持之前逐字相同。 */
    public static Result mergeHandlers(
            byte[] hostBytes,
            String hostInternal,
            byte[] mixinBytes,
            java.util.Collection<String> handlerMembers,
            Map<String, byte[]> relatives,
            Set<String> keptOut,
            Map<String, byte[]> classTable,
            java.util.function.UnaryOperator<String> memberProjection,
            java.util.function.Consumer<String> renameSink) {
        return mergeHandlers(hostBytes, hostInternal, mixinBytes, handlerMembers, List.of(), relatives, keptOut,
                classTable, memberProjection, renameSink);
    }

    /**
     * 合入处理器，并把 {@code intrinsicMembers} 一起写进宿主。
     *
     * <p>{@code @Intrinsic} 成员在上游是 MAIN 阶段合并的（{@code MixinApplicatorStandard.java:96} 的
     * {@code ApplicatorPass}、{@code :291} {@code applyMixin} 的 switch，{@code :509}
     * {@code mergeMethod} 的 {@code targetClass.methods.add(method)}），注入点扫描在它之后。我们的注入计划
     * 已经把这类成员当成落点（目标类原本没有它），所以这里必须真的把它搬进宿主字节——否则改写期在
     * {@code HostScan.method(...)} 处报 {@code TARGET_METHOD_ABSENT_IN_CLASS}，拒绝只是从解析期挪到了改写期，
     * {@code APPLIED} 一行都不会涨。
     *
     * @param intrinsicMembers 解析期判定为「会真的合并进这个目标类」的成员键（{@code name+descriptor}）；
     *                         宿主此刻已有同签名成员时跳过（上游 {@code mergeIntrinsic} 在 {@code displace=false}
     *                         时就是保留宿主那一份）
     */
    public static Result mergeHandlers(
            byte[] hostBytes,
            String hostInternal,
            byte[] mixinBytes,
            java.util.Collection<String> handlerMembers,
            java.util.Collection<String> intrinsicMembers,
            Map<String, byte[]> relatives,
            Set<String> keptOut,
            Map<String, byte[]> classTable,
            java.util.function.UnaryOperator<String> memberProjection,
            java.util.function.Consumer<String> renameSink) {
        MemberScan host;
        MemberScan mixin;
        try {
            host = scan(hostBytes);
        } catch (RuntimeException malformed) {
            return refuseHostUnreadable(malformed);
        }
        try {
            mixin = scan(mixinBytes);
        } catch (RuntimeException malformed) {
            return refuseMixinUnreadable(malformed);
        }
        if (!host.name().equals(hostInternal)) {
            return new Refused(TransformRejectionCode.TARGET_CLASS_MISMATCH,
                    "要合入的宿主是 " + hostInternal + "，字节码里却是 " + host.name());
        }

        Tree tree;
        try {
            tree = Tree.of(mixin, mixinBytes, relatives);
        } catch (RuntimeException malformed) {
            return refuseMixinUnreadable(malformed);
        }

        Set<String> needed = new LinkedHashSet<>(handlerMembers);
        // @Intrinsic 自合并成员：解析期已判定「目标类当前没有它、会被 MAIN 阶段合并」，注入计划就落在它上面。
        // 这里把它连同它引用的成员一起搬进宿主，改写期才找得到那个方法体。判据不在这里重算
        // （见 intrinsicMembers(plans)），此处只按"宿主此刻有没有"做出与上游 mergeIntrinsic 一致的取舍。
        Set<String> intrinsic = new TreeSet<>();
        for (String intrinsicMember : intrinsicMembers) {
            if (host.members().containsKey(intrinsicMember)) {
                // 宿主已经有了同签名成员（另一个 Mixin 先合过，或者本来就是目标的）：保留宿主那一份。
                continue;
            }
            if (tree.member(intrinsicMember) == null) {
                return new Refused(TransformRejectionCode.MERGE_MEMBER_ABSENT,
                        "@Intrinsic 自合并成员 " + intrinsicMember + " 不在 Mixin 类 " + mixin.name()
                                + " 及其父类型的成员表里：解析期判定它是本混入类送出的成员，字节里却找不到");
            }
            intrinsic.add(intrinsicMember);
            needed.add(intrinsicMember);
        }
        Closure closure = closure(tree, needed);
        if (closure.problem().isPresent()) {
            return new Refused(closure.problemCode().orElse(TransformRejectionCode.MERGE_MEMBER_ABSENT),
                    closure.problem().get());
        }
        if (closure.methods().isEmpty()) {
            return new Refused(TransformRejectionCode.HANDLER_ABSENT,
                    "Mixin 类 " + mixin.name() + " 及其父类型里没有计划用到的处理器 " + needed);
        }

        Set<String> emittedMethods = new TreeSet<>(closure.methods());
        emittedMethods.removeAll(keptOut);
        if (emittedMethods.isEmpty() && closure.fields().isEmpty()) {
            return new Applied(hostBytes, Map.of());
        }
        Map<String, String> methodNames = new TreeMap<>();
        Map<String, String> fieldNames = new TreeMap<>();
        // 成员键换到宿主命名空间：翻不了（或翻回自己）就用原键，绝不把 null 传下去。
        java.util.function.UnaryOperator<String> projectKey = key -> {
            String projected = memberProjection.apply(key);
            return projected == null || projected.isBlank() ? key : projected;
        };
        for (String key : emittedMethods) {
            String projectedKey = projectKey.apply(key);
            // 自合并成员必须<b>原名</b>写进宿主：注入计划的选择器就是这个名字+描述符，改名等于换了一格。
            String emitted = intrinsic.contains(key)
                    ? tree.member(key).name()
                    : host.members().containsKey(projectedKey) ? projectedKey : emittedName(host, tree, key);
            if (!emitted.equals(tree.member(key).name())) {
                renameSink.accept("merged member renamed " + key + " -> " + emitted + " (declaredBy="
                        + tree.declarerOf(key) + ")");
            }
            methodNames.put(key, emitted);
        }
        for (String key : closure.fields()) {
            String projectedKey = projectKey.apply(key);
            String emitted = host.members().containsKey(projectedKey) ? projectedKey : emittedName(host, tree, key);
            if (!emitted.equals(tree.member(key).name())) {
                renameSink.accept("merged member renamed " + key + " -> " + emitted + " (declaredBy="
                        + tree.declarerOf(key) + ")");
            }
            fieldNames.put(key, emitted);
        }
        // 核对的是**该 Mixin 声明的每一条 @Shadow**，不只是处理器链路里引用到的那几条。
        // 上游在预处理阶段就逐条核对声明，缺了就抛 InvalidMixinException；我们此前只查被引用到的，
        // 于是「声明了但没人用」的 @Shadow 被静默接受，然后模组在别处炸成 NoSuchFieldError——
        // 那时候归因会指向我们。宽在这一处不是宽容，是制造后置崩溃。
        Set<String> declaredShadows = new TreeSet<>(closure.shadows());
        for (MemberScan source : tree.scans()) {
            for (Map.Entry<String, Member> declared : source.members().entrySet()) {
                if (declared.getValue().shadow()) {
                    declaredShadows.add(declared.getKey());
                }
            }
        }
        for (String declared : declaredShadows) {
            String key = projectKey.apply(declared);
            if (host.members().containsKey(key)) {
                continue;
            }
            ChainLookup lookup = inheritanceDeclarer(hostInternal, key, classTable);
            if (lookup instanceof ChainLookup.Found) {
                // 继承来的成员对宿主直接用（字段/方法解析都会沿父类链走），不需要复制一份。
                continue;
            }
            if (lookup instanceof ChainLookup.Unreadable unreadable) {
                return new Refused(TransformRejectionCode.MERGE_CLASS_TABLE_UNREADABLE,
                        "@Shadow 声明的 " + key + " 要沿宿主 " + hostInternal + " 的父链核对，但查不下去："
                                + unreadable.reason() + "；不当作「祖先没有这个成员」");
            }
            if (key.indexOf('(') < 0 && isInterface(hostBytes)) {
                return new Refused(TransformRejectionCode.MERGE_SHADOW_MEMBER_ABSENT,
                        "我方归位无处落脚：注入点按成员声明者归位到接口 " + hostInternal
                                + "（PUBLIC|INTERFACE|ABSTRACT），接口只有 static final 常量字段，"
                                + "@Shadow 的实例字段 " + key + "（声明于 " + tree.declarerOf(key) + "，"
                                + "合入方 " + mixin.name() + "）没有位置。"
                                + "这不是模组把 @Shadow 挂错了地方——@Shadow 属于 @Mixin 指定的类，"
                                + "是我们把注入连同成员一起挪到了只声明了方法的接口上。"
                                + "要修的是把「成员的家」与「方法改写落点」分开：前者永远是 @Mixin 指定的类，"
                                + "后者才是声明该方法的类型。分开之前这类注入不落地");
            }
            return new Refused(TransformRejectionCode.MERGE_SHADOW_MEMBER_ABSENT,
                    "@Shadow 声明的 " + key + "（" + tree.declarerOf(key) + "）在宿主 " + hostInternal
                            + " 及其继承链里都不存在；合入后这条引用会指向空气");
        }

        ClassWriter writer = new ClassWriter(0);
        Remap remap = new Remap(hostInternal, methodNames, fieldNames, closure.shadows(), tree.owners());
        try {
            new ClassReader(hostBytes).accept(new ClassVisitor(Opcodes.ASM9, writer) {
                @Override
                public void visitEnd() {
                    for (MemberScan source : tree.scans()) {
                        Set<String> localMethods = subset(emittedMethods, source.members());
                        Set<String> localFields = subset(closure.fields(), source.members());
                        if (localMethods.isEmpty() && localFields.isEmpty()) {
                            continue;
                        }
                        new ClassReader(source.bytes())
                                .accept(new Copier(writer, remap, localMethods, localFields), 0);
                    }
                    super.visitEnd();
                }
            }, 0);
        } catch (RuntimeException malformed) {
            return refuseMergeWriteFailure(malformed);
        }

        Map<String, HandlerMethod> handlers = new TreeMap<>();
        for (String key : handlerMembers) {
            if (keptOut.contains(key)) {
                continue;
            }
            Member member = tree.member(key);
            if (member == null) {
                return refuseMissingHandler(key, tree.root());
            }
            // 描述符必须跟 Copier 写出去的那份一致：合入后成员签名里凡是「混响类自身」的类型都会被换成宿主类，
            // 而发调用处压进第一个形参位的是宿主的 this。登记原样描述符会让两句话对不上——宿主类地址被塞进
            // 一个仍写着混响类的形参，校验器判 Argument 1: expected Lmixin; but found Lhost;。
            handlers.put(mixin.name().replace('/', '.') + "#" + key, new HandlerMethod(
                    hostInternal, methodNames.get(key), remap.descriptor(member.descriptor()),
                    member.access(), false, member.coerced(), member.returnCoerced()));
        }
        return new Applied(writer.toByteArray(), handlers);
    }

    /**
     * 成员是不是声明在宿主的某位祖先上：是的话返回那个祖先的内部名。
     *
     * <p>为什么不能"宿主自己没有就判不存在"：{@code @Shadow} 常用来引用父类声明的字段（例如
     * {@code ServerPlayerEntity} 上的 {@code field_3699} 被声明在更上层的 {@code Player} 里），
     * 而字段/方法解析本来就会沿父类链走，宿主直接用是合法的。
     *
     * <p>为什么只认<b>同签名</b>的祖先成员：同名不同类型的成员在 JVM 里是两个不同的成员，
     * "找到了同名的就认"会让引用静默指向另一格——那比拒绝难查得多。链上有环或类表缺条目时一律返回空。
     */
    private static ChainLookup inheritanceDeclarer(
            String hostInternal, String key, Map<String, byte[]> classTable) {
        Set<String> seen = new LinkedHashSet<>();
        String current = hostInternal;
        while (current != null && !"java/lang/Object".equals(current) && seen.add(current)) {
            ChainLookup step = chainStep(current, key, classTable);
            if (step instanceof ChainLookup.Found found) {
                return new ChainLookup.Found(found.declarer());
            }
            if (step instanceof ChainLookup.Unreadable unreadable) {
                return unreadable;
            }
            current = ((ChainLookup.Next) step).next();
        }
        return new ChainLookup.Absent();
    }

    /** 沿链走一步：这个类自己声明了就是 Found，否则给下一环，读不出来就是 Unreadable。 */
    private static ChainLookup chainStep(String internalName, String key, Map<String, byte[]> classTable) {
        byte[] bytes = classTable.get(internalName);
        if (bytes == null) {
            return refuseChainEntry("类表里没有 " + internalName + "，父链查不下去");
        }
        MemberScan scan;
        try {
            scan = MemberScan.of(bytes);
        } catch (RuntimeException malformed) {
            return refuseChainEntry("类表里的 " + internalName + " 读不出结构: " + Failures.messageOf(malformed));
        }
        if (scan.members().containsKey(key)) {
            return new ChainLookup.Found(internalName);
        }
        return new ChainLookup.Next(scan.superName());
    }

    /** 拒绝汇总口：查不下去要带原因回去，不能当作"祖先没有这个成员"。 */
    private static ChainLookup refuseChainEntry(String reason) {
        return new ChainLookup.Unreadable(reason);
    }

    /** 继承链查询的三种结局：找到了声明者 / 链上都没有 / 查不下去。三种不能并成两种。 */
    private sealed interface ChainLookup {
        record Found(String declarer) implements ChainLookup {}

        record Next(String next) implements ChainLookup {}

        record Absent() implements ChainLookup {}

        record Unreadable(String reason) implements ChainLookup {}
    }

    private static Set<String> subset(Set<String> keys, Map<String, Member> declared) {
        Set<String> local = new TreeSet<>();
        for (String key : keys) {
            if (declared.containsKey(key)) {
                local.add(key);
            }
        }
        return local;
    }

    /**
     * 合入宿主时这个成员叫什么。
     *
     * <p>宿主没有同名成员：原样搬。宿主已经有同名同描述符成员：<b>加前缀</b>，不再判冲突——
     * 那通常是另一个 Mixin 刚合进来的同名私有助手（sodium 的 {@code onReload} 就是两个 Mixin 各有一份），
     * 上游 Mixin 用给合并成员加前缀的方式消除这种歧义，我们跟着上游走。真正该拒的是同一份制品里
     * 同一个 Mixin 自己声明两遍同名成员，那条在收集阶段就拦下了，与这里不是同一条路。
     *
     * <p>前缀完全由 Mixin 类名推出（简单名 + 全名哈希前 8 位），没有任何随机量或递增序号：
     * 同一份输入两次必须得到同一套字节码，否则「同树可比」这件事就没了。
     */
    private static String emittedName(MemberScan host, Tree tree, String key) {
        if (!host.members().containsKey(key)) {
            return tree.member(key).name();
        }
        String declarer = tree.declarerOf(key);
        return MERGED_PREFIX + simpleName(declarer) + "$" + nameHash(declarer) + "$" + tree.member(key).name();
    }

    /** Mixin 类全名的稳定短哈希：只用来区分「不同包里同简单名」的 Mixin。 */
    private static String nameHash(String internalName) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(internalName.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder text = new StringBuilder();
            for (int index = 0; index < 4; index++) {
                text.append(String.format("%02x", digest[index]));
            }
            return text.toString();
        } catch (java.security.NoSuchAlgorithmException missing) {
            throw new IllegalStateException("JVM 必须提供 SHA-256；没有它就无法给合入成员算稳定前缀", missing);
        }
    }

    private static String simpleName(String internalName) {
        int slash = internalName.lastIndexOf('/');
        return slash < 0 ? internalName : internalName.substring(slash + 1);
    }

    /** 要搬的成员：方法、字段、以及被引用但留在宿主的 {@code @Shadow} 成员。 */
    private record Closure(Set<String> methods, Set<String> fields, Set<String> shadows,
            Optional<TransformRejectionCode> problemCode, Optional<String> problem) {

        private Closure {
            methods = Set.copyOf(methods);
            fields = Set.copyOf(fields);
            shadows = Set.copyOf(shadows);
        }
    }

    private static Closure refuseClosure(TransformRejectionCode code, String reason) {
        return new Closure(Set.of(), Set.of(), Set.of(), Optional.of(code), Optional.of(reason));
    }

    /** 从处理器出发做闭合：处理器调用的本族方法继续展开，本族字段登记（{@code @Shadow} 的单独记）。 */
    private static Closure closure(Tree tree, Set<String> needed) {
        Set<String> methods = new TreeSet<>();
        Set<String> fields = new TreeSet<>();
        Set<String> shadows = new TreeSet<>();
        Deque<String> work = new ArrayDeque<>();
        for (String member : needed) {
            if (tree.member(member) == null) {
                return refuseClosure(TransformRejectionCode.MERGE_MEMBER_ABSENT,
                        "计划声明的处理器 " + member + " 不在 " + tree.root() + " 的成员表里");
            }
            work.add(member);
        }
        while (!work.isEmpty()) {
            String member = work.removeFirst();
            if (methods.contains(member)) {
                continue;
            }
            Member declared = tree.member(member);
            if (declared == null) {
                return refuseClosure(TransformRejectionCode.MERGE_MEMBER_ABSENT,
                        "处理器链上的 " + member + " 在 " + tree.root() + " 及其父类型里都没有声明"
                                + probed(tree));
            }
            if (declared.kind() != Member.Kind.METHOD) {
                return refuseClosure(TransformRejectionCode.MERGE_MEMBER_ABSENT,
                        "处理器链上的 " + member + " 被当成方法用，但它是一条字段");
            }
            methods.add(member);
            for (Reference reference : tree.references(member)) {
                if (reference.kind() == Reference.Kind.SELF_TYPE) {
                    return refuseClosure(TransformRejectionCode.MERGE_SELF_TYPE_REFERENCE,
                            "处理器 " + member + " 把 Mixin 类自己当类型用（" + reference.detail()
                                    + "）；合入后这份类型引用没有对应物");
                }
                Member target = tree.member(reference.member());
                if (target == null) {
                    return refuseClosure(TransformRejectionCode.MERGE_MEMBER_ABSENT,
                            "成员 " + member + " 引用了 " + reference.member() + "，而 " + tree.root()
                                    + " 及其父类型都没有声明它" + probed(tree));
                }
                if (target.shadow()) {
                    shadows.add(reference.member());
                    continue;
                }
                if (reference.kind() == Reference.Kind.METHOD) {
                    work.add(reference.member());
                } else {
                    fields.add(reference.member());
                }
            }
        }
        return new Closure(methods, fields, shadows, Optional.empty(), Optional.empty());
    }

    /**
     * 一个 Mixin 类的成员索引：本族（自己 + 父类型）的成员，最近的声明优先。
     *
     * <p>父类型只沿本批输入里给出的字节走；链条断了就只认走得到的部分，不足的成员在闭合期报缺，
     * 不做"按名字猜一个"。
     */
    private static final class Tree {

        private final MemberScan root;
        private final List<MemberScan> scans;
        private final Set<String> missing = new TreeSet<>();
        private final Map<String, MemberScan> declarers = new TreeMap<>();
        private final Map<String, List<Reference>> references = new TreeMap<>();

        private Tree(MemberScan root, List<MemberScan> scans, Set<String> missing) {
            this.root = root;
            this.scans = List.copyOf(scans);
            this.missing.addAll(missing);
            for (MemberScan scan : scans) {
                for (Map.Entry<String, Member> entry : scan.members().entrySet()) {
                    declarers.putIfAbsent(entry.getKey(), scan);
                }
                references.putAll(scan.references());
            }
        }

        private static Tree of(MemberScan root, byte[] rootBytes, Map<String, byte[]> relatives) {
            List<MemberScan> scans = new ArrayList<>();
            Set<String> absent = new TreeSet<>();
            Deque<String> queue = new ArrayDeque<>();
            Set<String> seen = new TreeSet<>();
            root.withBytes(rootBytes);
            scans.add(root);
            seen.add(root.name());
            if (root.superName() != null) {
                queue.add(root.superName());
            }
            queue.addAll(root.interfaces());
            while (!queue.isEmpty()) {
                String current = queue.poll();
                if (!seen.add(current)) {
                    continue;
                }
                byte[] bytes = relatives.get(current);
                if (bytes == null) {
                    absent.add(current);
                    continue;
                }
                MemberScan scan = MemberScan.of(bytes).withBytes(bytes);
                scans.add(scan);
                if (scan.superName() != null) {
                    queue.add(scan.superName());
                }
                queue.addAll(scan.interfaces());
            }
            return new Tree(root, scans, absent);
        }

        private String root() {
            return root.name();
        }

        /** 继承链上本批没有给出字节的类：拒绝理由里要点名，读者才知道我们探到哪儿为止。 */
        private Set<String> missing() {
            return Set.copyOf(missing);
        }

        private List<MemberScan> scans() {
            return scans;
        }

        private Set<String> owners() {
            Set<String> owners = new TreeSet<>();
            for (MemberScan scan : scans) {
                owners.add(scan.name());
            }
            return owners;
        }

        private Member member(String key) {
            MemberScan declarer = declarers.get(key);
            return declarer == null ? null : declarer.members().get(key);
        }

        private String declarerOf(String key) {
            MemberScan declarer = declarers.get(key);
            return declarer == null ? "<unknown>" : declarer.name();
        }

        private List<Reference> references(String member) {
            return references.getOrDefault(member, List.of());
        }
    }

    /** 一个类的成员与成员引用。 */
    private static final class MemberScan extends ClassVisitor {

        private String name = "";
        private String superName;
        private final List<String> interfaces = new ArrayList<>();
        private final Map<String, Member> members = new TreeMap<>();
        private final Map<String, List<Reference>> references = new TreeMap<>();
        private byte[] bytes = new byte[0];

        private MemberScan() {
            super(Opcodes.ASM9);
        }

        private MemberScan withBytes(byte[] source) {
            this.bytes = source;
            return this;
        }

        private byte[] bytes() {
            return bytes;
        }

        private String name() {
            return name;
        }

        private String superName() {
            return superName;
        }

        private List<String> interfaces() {
            return interfaces;
        }

        private Map<String, Member> members() {
            return members;
        }

        private Map<String, List<Reference>> references() {
            return references;
        }

        @Override
        public void visit(int version, int access, String className, String signature, String parent,
                String[] implemented) {
            name = className;
            superName = parent;
            if (implemented != null) {
                interfaces.addAll(List.of(implemented));
            }
        }

        @Override
        public FieldVisitor visitField(
                int access, String fieldName, String descriptor, String signature, Object value) {
            Set<String> annotations = new LinkedHashSet<>();
            return new FieldVisitor(Opcodes.ASM9) {
                @Override
                public org.objectweb.asm.AnnotationVisitor visitAnnotation(String annotationDescriptor,
                        boolean visible) {
                    annotations.add(annotationDescriptor);
                    return null;
                }

                @Override
                public void visitEnd() {
                    members.put(fieldName + descriptor, Member.field(access, fieldName, descriptor, signature,
                            annotations.contains(SHADOW), annotations.contains(UNIQUE)));
                }
            };
        }

        @Override
        public MethodVisitor visitMethod(
                int access, String methodName, String descriptor, String signature, String[] exceptions) {
            String key = methodName + descriptor;
            List<Reference> found = new ArrayList<>();
            references.put(key, found);
            Set<String> annotations = new LinkedHashSet<>();
            Set<Integer> coerced = new LinkedHashSet<>();
            return new MethodVisitor(Opcodes.ASM9) {
                @Override
                public org.objectweb.asm.AnnotationVisitor visitAnnotation(String annotationDescriptor,
                        boolean visible) {
                    annotations.add(annotationDescriptor);
                    return null;
                }

                @Override
                public org.objectweb.asm.AnnotationVisitor visitParameterAnnotation(
                        int parameter, String annotationDescriptor, boolean visible) {
                    if (COERCE.equals(annotationDescriptor)) {
                        coerced.add(parameter);
                    }
                    return null;
                }

                @Override
                public void visitFieldInsn(int opcode, String owner, String fieldName, String fieldDescriptor) {
                    if (owner.equals(name)) {
                        found.add(Reference.field(fieldName + fieldDescriptor));
                    }
                }

                @Override
                public void visitMethodInsn(int opcode, String owner, String invoked, String invokedDescriptor,
                        boolean isInterface) {
                    if (owner.equals(name)) {
                        found.add(Reference.method(invoked + invokedDescriptor));
                    }
                }

                @Override
                public void visitInvokeDynamicInsn(
                        String dynName, String descriptor, org.objectweb.asm.Handle bsm, Object... bsmArgs) {
                    for (Object argument : bsmArgs) {
                        if (argument instanceof org.objectweb.asm.Handle handle && handle.getOwner().equals(name)) {
                            found.add(Reference.method(handle.getName() + handle.getDesc()));
                        }
                    }
                }

                @Override
                public void visitTypeInsn(int opcode, String type) {
                    if (type.equals(name)) {
                        found.add(Reference.selfType("type instruction opcode " + opcode));
                    }
                }

                @Override
                public void visitLdcInsn(Object value) {
                    if (value instanceof Type constant && name.equals(constant.getInternalName())) {
                        found.add(Reference.selfType("class constant"));
                    }
                }

                @Override
                public void visitEnd() {
                    members.put(key, Member.method(access, methodName, descriptor, signature,
                            annotations.contains(SHADOW), annotations.contains(UNIQUE), coerced,
                            annotations.contains(COERCE)));
                }
            };
        }

        private static MemberScan of(byte[] bytes) {
            MemberScan scan = new MemberScan();
            new ClassReader(bytes).accept(scan, 0);
            return scan;
        }
    }

    /** 这个类的字节里带不带 ACC_INTERFACE。接口的 super_class 一律是 {@code java/lang/Object}、字段数为 0，只看那两项会把接口读成残废类。 */
    private static boolean isInterface(byte[] bytes) {
        boolean[] flag = {false};
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public void visit(int version, int access, String name, String signature, String parent,
                    String[] implemented) {
                flag[0] = (access & Opcodes.ACC_INTERFACE) != 0;
            }
        }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return flag[0];
    }

    private static MemberScan scan(byte[] bytes) {
        return MemberScan.of(bytes).withBytes(bytes);
    }

    /** 一条成员声明。{@code coerced} 是标了 {@code @Coerce} 的形参下标，只有方法用得上。 */
    private record Member(Kind kind, int access, String name, String descriptor, String signature,
            boolean shadow, boolean unique, Set<Integer> coerced, boolean returnCoerced) {

        private enum Kind { METHOD, FIELD }

        private static Member method(int access, String name, String descriptor, String signature,
                boolean shadow, boolean unique, Set<Integer> coerced, boolean returnCoerced) {
            return new Member(Kind.METHOD, access, name, descriptor, signature, shadow, unique, coerced,
                    returnCoerced);
        }

        private static Member field(int access, String name, String descriptor, String signature,
                boolean shadow, boolean unique) {
            return new Member(Kind.FIELD, access, name, descriptor, signature, shadow, unique, Set.of(), false);
        }
    }

    /** 成员体里指向本族类的一处引用。 */
    private record Reference(Kind kind, String member, String detail) {

        private enum Kind { METHOD, FIELD, SELF_TYPE }

        private static Reference method(String member) {
            return new Reference(Kind.METHOD, member, "");
        }

        private static Reference field(String member) {
            return new Reference(Kind.FIELD, member, "");
        }

        private static Reference selfType(String detail) {
            return new Reference(Kind.SELF_TYPE, "", detail);
        }
    }

    /** 把 Mixin 族的成员引用改写成宿主类的成员引用。 */
    private record Remap(String hostInternal, Map<String, String> methodNames, Map<String, String> fieldNames,
            Set<String> shadows, Set<String> owners) {

        private String owner(String owner) {
            return owner != null && owners.contains(owner) ? hostInternal : owner;
        }

        private String methodName(String key, String fallback) {
            return methodNames.getOrDefault(key, fallback);
        }

        private String fieldName(String key, String fallback) {
            return fieldNames.getOrDefault(key, fallback);
        }

        private String signature(String value) {
            return value == null ? null : descriptor(value);
        }

        private String descriptor(String descriptor) {
            String rewritten = descriptor;
            for (String owner : owners) {
                rewritten = rewritten.replace("L" + owner + ";", "L" + hostInternal + ";");
            }
            return rewritten;
        }

        /**
         * 引导方法句柄：owner 是本族的换成宿主，被指向的成员名字按合并后的名字走。
         *
         * <p>lambda 的实现方法在本族里是 {@code private static} 合成方法，合入宿主时可能被改名（撞名加前缀），
         * 所以句柄里的名字必须查同一张 {@code methodNames}，否则运行期会去找一个宿主上不存在的成员。
         */
        private org.objectweb.asm.Handle handle(org.objectweb.asm.Handle handle) {
            String key = handle.getName() + handle.getDesc();
            boolean own = owners.contains(handle.getOwner());
            return new org.objectweb.asm.Handle(handle.getTag(),
                    own ? hostInternal : handle.getOwner(),
                    own && methodNames.containsKey(key) ? methodNames.get(key) : handle.getName(),
                    descriptor(handle.getDesc()),
                    handle.isInterface());
        }

        /** 引导实参里的类型也要跟着改：捕获位类型、{@code instantiatedMethodType} 都可能写着 Mixin 自己。 */
        private Object bootstrapArgument(Object argument) {
            if (argument instanceof org.objectweb.asm.Handle handle) {
                return handle(handle);
            }
            if (argument instanceof Type type) {
                String text = descriptor(type.getDescriptor());
                return type.getSort() == Type.METHOD ? Type.getMethodType(text) : Type.getType(text);
            }
            return argument;
        }

        private Object frameEntry(Object entry) {
            return entry instanceof String name && owners.contains(name) ? hostInternal : entry;
        }
    }

    /** 只搬指定的字段与方法，其余（类头、源码、内部类、属性）一律不搬。 */
    private static final class Copier extends ClassVisitor {

        private final Remap remap;
        private final Set<String> methods;
        private final Set<String> fields;

        private Copier(ClassVisitor out, Remap remap, Set<String> methods, Set<String> fields) {
            super(Opcodes.ASM9, out);
            this.remap = remap;
            this.methods = methods;
            this.fields = fields;
        }

        @Override
        public void visit(int version, int access, String name, String signature, String superName,
                String[] interfaces) {}

        @Override
        public void visitSource(String source, String debug) {}

        @Override
        public void visitOuterClass(String owner, String name, String descriptor) {}

        @Override
        public void visitInnerClass(String name, String outerName, String innerName, int access) {}

        @Override
        public FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
            if (!fields.contains(name + descriptor)) {
                return null;
            }
            return new DroppingFieldVisitor(cv.visitField(access, remap.fieldName(name + descriptor, name),
                    remap.descriptor(descriptor), remap.signature(signature), value));
        }

        @Override
        public MethodVisitor visitMethod(
                int access, String name, String descriptor, String signature, String[] exceptions) {
            if (!methods.contains(name + descriptor)) {
                return null;
            }
            MethodVisitor plain = cv.visitMethod(access, remap.methodName(name + descriptor, name),
                    remap.descriptor(descriptor), remap.signature(signature), exceptions);
            return new RemappingMethodVisitor(plain, remap);
        }
    }

    /** 丢掉 Mixin 自带注解：合入的是成员本身，{@code @Inject} 之类不该跟着搬进宿主。 */
    private static final class DroppingFieldVisitor extends FieldVisitor {

        private DroppingFieldVisitor(FieldVisitor delegate) {
            super(Opcodes.ASM9, delegate);
        }

        @Override
        public org.objectweb.asm.AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
            if (descriptor.startsWith(MIXIN_ANNOTATION_PREFIX)) {
                return null;
            }
            return super.visitAnnotation(descriptor, visible);
        }
    }

    /** 按 {@link Remap} 改 owner / 成员名 / 描述符 / 栈帧类型。 */
    private static final class RemappingMethodVisitor extends MethodVisitor {

        private final Remap remap;

        private RemappingMethodVisitor(MethodVisitor delegate, Remap remap) {
            super(Opcodes.ASM9, delegate);
            this.remap = remap;
        }

        @Override
        public org.objectweb.asm.AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
            if (descriptor.startsWith(MIXIN_ANNOTATION_PREFIX)) {
                return null;
            }
            return super.visitAnnotation(descriptor, visible);
        }

        @Override
        public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
            String key = name + descriptor;
            boolean own = remap.owners().contains(owner);
            super.visitFieldInsn(opcode, remap.owner(owner), own ? remap.fieldName(key, name) : name,
                    remap.descriptor(descriptor));
        }

        @Override
        public void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean isInterface) {
            String key = name + descriptor;
            boolean own = remap.owners().contains(owner);
            if (own && remap.methodNames().containsKey(key)) {
                super.visitMethodInsn(opcode, remap.hostInternal(), remap.methodName(key, name),
                        remap.descriptor(descriptor), false);
                return;
            }
            if (own && remap.shadows().contains(key)) {
                super.visitMethodInsn(opcode, remap.hostInternal(), name, remap.descriptor(descriptor), isInterface);
                return;
            }
            super.visitMethodInsn(opcode, owner, name, remap.descriptor(descriptor), isInterface);
        }

        /**
         * {@code INVOKEDYNAMIC}：调用点描述符里携带着捕获位类型，引导句柄指向同一族里的合成 lambda，
         * 引导实参里还有 {@code instantiatedMethodType}。这三处任意一处漏改，合入后的方法就会拿宿主 {@code this}
         * 去满足「形参要求 Mixin 自己」的签名——校验器直接判不通过，而台账上那条还写着 APPLIED。
         */
        @Override
        public void visitInvokeDynamicInsn(
                String name, String descriptor, org.objectweb.asm.Handle bsm, Object... bsmArgs) {
            Object[] rewritten = new Object[bsmArgs.length];
            for (int i = 0; i < bsmArgs.length; i++) {
                rewritten[i] = remap.bootstrapArgument(bsmArgs[i]);
            }
            super.visitInvokeDynamicInsn(name, remap.descriptor(descriptor), remap.handle(bsm), rewritten);
        }

        @Override
        public void visitTypeInsn(int opcode, String type) {
            super.visitTypeInsn(opcode, remap.owner(type));
        }

        @Override
        public void visitLdcInsn(Object value) {
            if (value instanceof Type constant && remap.owners().contains(constant.getInternalName())) {
                super.visitLdcInsn(Type.getObjectType(remap.hostInternal()));
                return;
            }
            super.visitLdcInsn(value);
        }

        @Override
        public void visitMultiANewArrayInsn(String descriptor, int numDimensions) {
            super.visitMultiANewArrayInsn(remap.descriptor(descriptor), numDimensions);
        }

        @Override
        public void visitTryCatchBlock(Label start, Label end, Label handler, String type) {
            super.visitTryCatchBlock(start, end, handler, remap.owner(type));
        }

        @Override
        public void visitFrame(int type, int numLocal, Object[] local, int numStack, Object[] stack) {
            if (local == null) {
                super.visitFrame(type, numLocal, null, numStack, stack);
                return;
            }
            Object[] mappedLocal = new Object[numLocal];
            for (int index = 0; index < numLocal; index++) {
                mappedLocal[index] = remap.frameEntry(local[index]);
            }
            super.visitFrame(type, numLocal, mappedLocal, numStack, stack);
        }
    }

    private static String probed(Tree tree) {
        Set<String> missing = tree.missing();
        return missing.isEmpty() ? "" : "（链上这些类本批没有字节，探到为止：" + missing + "）";
    }

    private static Refused refuseMissingHandler(String key, String root) {
        return new Refused(TransformRejectionCode.MERGE_MEMBER_ABSENT,
                "计划声明的处理器 " + key + " 不在 " + root + " 的成员表里");
    }

    private static Refused refuseHostUnreadable(RuntimeException malformed) {
        return new Refused(TransformRejectionCode.HOST_UNREADABLE,
                "宿主类字节码无法解析: " + Failures.messageOf(malformed));
    }

    private static Refused refuseMixinUnreadable(RuntimeException malformed) {
        return new Refused(TransformRejectionCode.MERGE_MIXIN_UNREADABLE,
                "Mixin 类字节码无法解析: " + Failures.messageOf(malformed));
    }

    private static Refused refuseMergeWriteFailure(RuntimeException malformed) {
        StackTraceElement[] trace = malformed.getStackTrace();
        StringBuilder where = new StringBuilder();
        for (StackTraceElement frame : trace) {
            String text = frame.toString();
            if (text.contains("unimute") || text.contains("objectweb")) {
                where.append(" @ ").append(text);
            }
        }
        return new Refused(TransformRejectionCode.MERGE_MIXIN_UNREADABLE,
                "合入期读写字节码失败: " + malformed + where);
    }
}
