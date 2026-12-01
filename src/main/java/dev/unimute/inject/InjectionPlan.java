package dev.unimute.inject;

import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * 一条静态注入计划：往哪个宿主的哪个方法里注入、注入到哪个位置、由 Mixin 侧的哪个方法承担。
 *
 * <p>字段是 {@code targetClass / targetMethod / targetDescriptor / kind / handler / at / sourceRef}，
 * 其中 {@code at} 是骨架相对既有 {@code UmIr.InjectionTarget} 多出来的那一维：UMIR v1 只有
 * {@code (targetClass, member, strategy)}，注入点位置在转换时被静默丢掉（见
 * {@code docs/neo-forge-capabilities.md} G5）。本类型只描述计划，不做字节码变换。
 *
 * <p>目标方法名与描述符分开存：选择器字符串 {@code tick()V} 在计划里必须可以被逐字段核对，
 * 合成回一个字符串会让"成员缺失"与"描述符不一致"两种失败再次混成一种。
 *
 * @param targetClass      宿主侧目标类（点分二进制名）
 * @param targetMethod     目标方法名（不含描述符）
 * @param targetDescriptor 目标方法描述符，形如 {@code (F)V}；{@code @Accessor} 时是字段描述符
 * @param kind             注入注解的种类
 * @param handler          Mixin 侧承担注入的方法，{@code name+descriptor}
 * @param at               注入点；{@code @Overwrite} 与 {@code @Accessor} 没有注入点，为空
 * @param slice            搜索区间；注解没写 {@code slice} 时为空，表示整个方法
 * @param sourceRef        溯源自哪个 Mixin 类的哪个注解
 * @param cancellable      注解是否声明了 {@code cancellable = true}：处理完要按 {@code CallbackInfo.isCancelled()}
 *                         短路掉剩余原逻辑
 * @param selector         制品里写的那份选择器原文（例如 {@code b()V}）。它与"解析后的宿主成员名"是两件事：
 *                         成员名要靠声明者类型投影，重映射后可能完全变样，混成一个字符串会让人看不出
 *                         "落点到底是哪个成员"
 * @param declaredBy       解析后这个成员真正由哪个类声明（内部名）；没走声明者收敛时为空
 * @param require          注解的 {@code require}：匹配数少于它按上游语义是硬失败
 * @param expect           注解的 {@code expect}：作者断言"这里应该有几处匹配"
 * @param constant         {@code @ModifyConstant} 的 {@code @Constant} 判别式；其余注解为空
 * @param allow            注解的 {@code allow}：匹配数多于它就是硬失败（上游 {@code require} 覆盖 {@code allow}）
 * @param group            处理器方法上的 {@code @Group}：这些注入共同承担的计数要求；生成式成员没有这一维
 * @param locals           {@code @Inject(locals = …)} 的捕获模式；其余注解只有 {@link LocalsCapture#NO_CAPTURE}
 * @param selfMergedMember 落点是本混入类自己 {@code @Intrinsic} 合并进目标类的成员：宿主成员表里本来没有它，
 *                         归位时不许再按宿主查找（见 {@code InjectionEngine#relocate}）
 */
public record InjectionPlan(
        String targetClass,
        String targetMethod,
        Optional<String> declaredDescriptor,
        InjectionKind kind,
        String handler,
        Optional<InjectionPoint> at,
        Optional<dev.unimute.inject.arg.Slice> slice,
        SourceRef sourceRef,
        boolean cancellable,
        String selector,
        Optional<String> declaredBy,
        OptionalInt require,
        OptionalInt expect,
        Optional<ConstantMatch> constant,
        OptionalInt allow,
        Optional<InjectionGroup> group,
        LocalsCapture locals,
        boolean selfMergedMember) {

    /**
     * 兼容构造：不带 {@code @Inject(locals)} 的那一维（其余注解都没有它，本来就没有值可丢）。
     *
     * <p>{@code @Inject} 的计划一律走带 {@code locals} 的规范构造——它才是这条维度唯一的载体。
     */
    public InjectionPlan(
            String targetClass,
            String targetMethod,
            Optional<String> declaredDescriptor,
            InjectionKind kind,
            String handler,
            Optional<InjectionPoint> at,
            Optional<dev.unimute.inject.arg.Slice> slice,
            SourceRef sourceRef,
            boolean cancellable,
            String selector,
            Optional<String> declaredBy,
            OptionalInt require,
            OptionalInt expect,
            Optional<ConstantMatch> constant,
            OptionalInt allow,
            Optional<InjectionGroup> group) {
        this(targetClass, targetMethod, declaredDescriptor, kind, handler, at, slice, sourceRef, cancellable,
                selector, declaredBy, require, expect, constant, allow, group, LocalsCapture.NO_CAPTURE, false);
    }

    /**
     * 换目标类与声明者，其余每一维原样保留（含 {@code locals} 与三个计数）。
     *
     * <p>装配层把计划挪到成员的真实声明者身上时走这里：只换「打哪儿」，不许把作者写在注解上的
     * 捕获模式丢掉——丢一次，处理器就会少收一组局部变量，而字节码照样能生成。
     */
    public InjectionPlan withDeclaring(String declaringInternal) {
        String dotted = declaringInternal.replace('/', '.');
        return new InjectionPlan(
                targetClass.equals(dotted) ? targetClass : dotted,
                targetMethod, declaredDescriptor, kind, handler, at, slice, sourceRef, cancellable, selector,
                Optional.of(declaringInternal), require, expect, constant, allow, group, locals, selfMergedMember);
    }

    public InjectionPlan {
        targetClass = Texts.require(targetClass, "injectionPlan.targetClass");
        targetMethod = Texts.require(targetMethod, "injectionPlan.targetMethod");
        Objects.requireNonNull(declaredDescriptor, "injectionPlan.declaredDescriptor");
        declaredDescriptor.ifPresent(d -> Texts.require(d, "injectionPlan.declaredDescriptor"));
        Objects.requireNonNull(kind, "injectionPlan.kind");
        handler = Texts.require(handler, "injectionPlan.handler");
        Objects.requireNonNull(at, "injectionPlan.at");
        Objects.requireNonNull(slice, "injectionPlan.slice");
        Objects.requireNonNull(sourceRef, "injectionPlan.sourceRef");
        Objects.requireNonNull(require, "injectionPlan.require");
        Objects.requireNonNull(expect, "injectionPlan.expect");
        Objects.requireNonNull(constant, "injectionPlan.constant");
        Objects.requireNonNull(allow, "injectionPlan.allow");
        Objects.requireNonNull(group, "injectionPlan.group");
        if (group.isPresent() && !kind.isInjector()) {
            throw new IllegalArgumentException(
                    "只有注入器种类带 @Group 计数要求，生成式成员（" + kind + "）没有这一维");
        }
        if (constant.isPresent() && kind != InjectionKind.MODIFY_CONSTANT) {
            throw new IllegalArgumentException("只有 @ModifyConstant 计划带 @Constant 判别式: " + kind);
        }
        if (constant.isEmpty() && kind == InjectionKind.MODIFY_CONSTANT) {
            throw new IllegalArgumentException("@ModifyConstant 计划必须带 @Constant 判别式");
        }
        Objects.requireNonNull(locals, "injectionPlan.locals");
        if (locals != LocalsCapture.NO_CAPTURE && kind != InjectionKind.INJECT) {
            throw new IllegalArgumentException("只有 @Inject 带 locals 捕获维度: " + kind);
        }
    }

    /**
     * 便捷构造：没有 {@code cancellable}、也没解析过声明者的注解（{@code @Redirect}/{@code @Overwrite}）走这里。
     *
     * <p>选择器默认记成 {@code name+descriptor}：这就是制品里写的那一份，没有额外信息可补。
     */
    public InjectionPlan(
            String targetClass,
            String targetMethod,
            String targetDescriptor,
            InjectionKind kind,
            String handler,
            Optional<InjectionPoint> at,
            Optional<dev.unimute.inject.arg.Slice> slice,
            SourceRef sourceRef) {
        this(targetClass, targetMethod, Optional.of(targetDescriptor), kind, handler, at, slice, sourceRef, false,
                targetMethod + targetDescriptor, Optional.empty(), OptionalInt.empty(), OptionalInt.empty(),
                Optional.empty(), OptionalInt.empty(), Optional.empty());
    }

    /** 带 {@code cancellable} 的便捷构造：选择器仍记成 {@code name+descriptor}。 */
    public InjectionPlan(
            String targetClass,
            String targetMethod,
            String targetDescriptor,
            InjectionKind kind,
            String handler,
            Optional<InjectionPoint> at,
            Optional<dev.unimute.inject.arg.Slice> slice,
            SourceRef sourceRef,
            boolean cancellable) {
        this(targetClass, targetMethod, Optional.of(targetDescriptor), kind, handler, at, slice, sourceRef, cancellable,
                targetMethod + targetDescriptor, Optional.empty(), OptionalInt.empty(), OptionalInt.empty(),
                Optional.empty(), OptionalInt.empty(), Optional.empty());
    }

    /**
     * 换上 {@code @Group} 计数要求。
     *
     * <p>{@code @Group} 写在处理器方法上，一条处理器可以同时声明几份注入，所以它属于「处理器 × 目标类」这一维，
     * 而计划的其余字段在解析时才确定：解析器产出计划之后由 {@link InjectionPlanParser} 补上这一维。
     */
    public InjectionPlan withGroup(Optional<InjectionGroup> group) {
        return new InjectionPlan(targetClass, targetMethod, declaredDescriptor, kind, handler, at, slice, sourceRef,
                cancellable, selector, declaredBy, require, expect, constant, allow, group, locals,
                selfMergedMember);
    }

    /**
     * 目标成员，{@code name+descriptor}，与 {@code InjectionTargetRegistry} 的成员格式一致。
     *
     * <p>{@code @Accessor} 的目标是<b>字段</b>，按 {@code HostMembers} 的字段键写成 {@code name:descriptor}：
     * 字段没有括号，把它也拼成 {@code nameD} 会让「名字 + 描述符」在台账上退化成不可分辨的一串。
     */
    /**
     * 已解析描述符的全参构造重载：供「描述符必然存在」的既有调用点（生成式成员、覆写、既有用例）使用。
     *
     * <p>参数顺序与 record 的规范构造一致，只把第三个参数写成 {@code String}。存在这个重载，是因为
     * 「制品声明了什么」与「已解析成什么」分开之后，绝大多数调用点拿到的本来就是已解析值——
     * 让它们各写一次 {@code Optional.of} 只会把「已解析」这个事实冲淡成包装噪音。
     */
    public InjectionPlan(
            String targetClass,
            String targetMethod,
            String targetDescriptor,
            InjectionKind kind,
            String handler,
            Optional<InjectionPoint> at,
            Optional<dev.unimute.inject.arg.Slice> slice,
            SourceRef sourceRef,
            boolean cancellable,
            String selector,
            Optional<String> declaredBy,
            OptionalInt require,
            OptionalInt expect,
            Optional<ConstantMatch> constant,
            OptionalInt allow,
            Optional<InjectionGroup> group) {
        this(targetClass, targetMethod, Optional.of(targetDescriptor), kind, handler, at, slice, sourceRef,
                cancellable, selector, declaredBy, require, expect, constant, allow, group, LocalsCapture.NO_CAPTURE,
                false);
    }

    public String targetDescriptor() {
        return declaredDescriptor.orElseThrow(() -> new UnresolvedDescriptorException(
                targetClass, targetMethod, handler, at));
    }

    public String targetSelector() {
        return kind == InjectionKind.ACCESSOR ? targetMethod + ":" + targetDescriptor() : targetMethod + targetDescriptor();
    }

    /** 插槽键，{@code targetClass#member}。 */
    public String slotKey() {
        return targetClass + "#" + targetSelector();
    }
}
