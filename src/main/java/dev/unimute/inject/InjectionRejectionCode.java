package dev.unimute.inject;

/**
 * 拒绝码：一条注入注解为什么没有被映射成 {@link InjectionPlan}。
 *
 * <p>粒度按"修复动作"切分，而不是压成一枚 {@code UNSUPPORTED}：选择器缺描述符要改模组侧注解，
 * 目标方法不存在要改宿主插槽代数或模组选择器，at 形态不支持要扩骨架能力，归宿完全不同。
 */
public enum InjectionRejectionCode {

    /** 传入的 class 字节码本身无法解析。 */
    UNREADABLE_CLASS,

    /** 类上没有 {@code @Mixin}，无法确定注入目标类。 */
    MIXIN_ANNOTATION_MISSING,

    /** {@code @Mixin} 没有声明 {@code value}/{@code targets}。 */
    MIXIN_TARGETS_MISSING,

    /** 出现本骨架没有解析器的注解（类级 / 字段级 / 方法级都归此类）。 */
    UNMAPPED_ANNOTATION,

    /** 选择器驱动型注解没有给出 {@code method}。 */
    SELECTOR_MISSING,

    /** 选择器不含方法描述符，例如 {@code tick}。 */
    SELECTOR_WITHOUT_DESCRIPTOR,

    /** 选择器含括号但描述符语法不合法，例如 {@code tick(} 或 {@code tick()}. */
    SELECTOR_MALFORMED,

    /** 选择器驱动型注解没有给出 {@code at}。 */
    AT_MISSING,

    /**
     * {@code at.value} 既不在 {@link AtKind} 词表内，也不像类名：它只可能是模组自己在 Mixin 配置
     * 的 {@code plugin} 里注册的注入点 id（也可能就是拼写错了）。
     *
     * <p>理由行必须把两种可能都写出来（拼写错误 / 插件注入点），不许只记成「模组写了个不存在的注入点」——
     * 但也**不许**因此按缺口放行：这一串读不出落点，按缺口放行等于把「我们没解释的注入点」写成
     * 「少一处功能」，作者会照着在错误的方向找。见 {@link InjectionRejection#asUnreadable()}。
     */
    AT_KIND_UNKNOWN,

    /**
     * {@code at.value} 是一个类名形态的自定义 {@code InjectionPoint}（上游 {@code At.value} 允许直接写
     * 注入点实现的全限定类名，见 {@code At.java} 的 {@code value()} javadoc）。
     *
     * <p>要跑它得上游那样把那个类实例化、交给它做 {@code find}，我们不执行模组的注入点实现：
     * 这是我们的缺口，模组本身合法。
     */
    AT_CUSTOM_INJECTION_POINT_UNSUPPORTED,

    /**
     * {@code at.slice="name"} 指向的命名 slice 我们给不出来（只承载了一条 slice，或者 id 对不上）。
     *
     * <p>上游 {@code At.slice()} 是按 id 从多条 {@code @Slice} 里选一条（{@code At.java:124}）；
     * 我们只承载单条，选不中就得拒绝——按第一条算会把注入点悄悄挪到另一段代码里。
     */
    AT_SLICE_SELECTION_UNSUPPORTED,

    /**
     * 注解上的 {@code slice} 写成了数组（{@code @Inject.slice()} 在上游是 {@code Slice[]}，
     * {@code Inject.java:141}）。我们只承载一条，多条就分不清按哪段搜索。
     */
    SLICE_ARRAY_UNSUPPORTED,

    /** {@code at.value} 是已知种类，但该注解不接受这个注入点。 */
    AT_KIND_UNSUPPORTED,

    /** {@code at} 的种类需要 {@code target}，但没给。 */
    AT_TARGET_MISSING,

    /** {@code at.target} 不是该注入点种类接受的字面量形态。 */
    AT_TARGET_MALFORMED,

    /** {@code at} 的种类不需要 {@code target}，却给了。 */
    AT_TARGET_UNEXPECTED,

    /** {@code at} 上出现未解释的元素（例如 {@code shift}、{@code by}、{@code args}、{@code slice}）。 */
    AT_ELEMENT_UNSUPPORTED,

    /**
     * {@code @At(id = "...")} 指名的 slice 不存在。
     *
     * <p><b>有意与上游不一致</b>：上游遇到未知 id 是静默退化——{@code MethodSlices.java:81-83} 查不到返回
     * {@code null} 而不抛，{@code InjectorTarget.java:147-160} 在 {@code sliceInfo == null} 处的原注释是
     * {@code // No slice exists so just wrap the method insns}，即**包住整个方法**。
     * 那条路在我们这里是「静默错做」：落点还在、注入还在、日志全绿，只是范围被放大到整个方法。
     * 所以上游退化、我们拒绝——**范围放大比失败更贵**。
     */
    AT_SLICE_ID_UNKNOWN,

    /** 注解上出现未解释的元素（例如 {@code @Inject.require}、{@code @ModifyVariable.index}）。 */
    ELEMENT_UNSUPPORTED,


    /** {@code @Accessor} 没有给出显式字段名。 */
    ACCESSOR_FIELD_MISSING,

    /** {@code @Accessor} 的方法形状既不是 getter 也不是 setter。 */
    ACCESSOR_SHAPE_UNSUPPORTED,

    /**
     * {@code @At("CONSTANT")} 没有给出常量判别式（{@code args} 里一个都没写）。
     *
     * <p>与 {@code @Constant} 宽容的那一侧相反：{@code @Constant} 缺席时按处理器返回类型匹配，
     * 而 {@code @At("CONSTANT")} 路径上游 {@code validateDiscriminator(..., "V", ...)} 传的是
     * {@code "V"}，{@code count == 0} 时保留 {@code "V"} 并直接抛
     * {@code No constant discriminator could be parsed in @At("CONSTANT") args}（{@code BeforeConstant.java:190-194}）。
     */
    AT_CONSTANT_DISCRIMINATOR_MISSING,

    /** {@code @Constant} 同时写了多个判别式：上游 {@code validateDiscriminator} 对此是硬失败。 */
    CONSTANT_DISCRIMINATOR_CONFLICT,

    /** {@code @Constant.expandZeroConditions} 要求把隐式零比较当常量改写，本层不实现。 */
    CONSTANT_ZERO_CONDITION_UNSUPPORTED,

    /** {@code @Invoker} 既没写目标名，方法名也推不出目标名。 */
    INVOKER_TARGET_NAME_MISSING,

    /** {@code @Invoker} 指向构造器（对象工厂），但处理器的形状不是上游要求的那一种。 */
    INVOKER_FACTORY_SHAPE_UNSUPPORTED,

    /**
     * {@code @Group} 的 {@code min}/{@code max} 写了 0 或别的负值。
     *
     * <p>上游 {@code InjectorGroupInfo.setMinRequired}/{@code setMaxAllowed} 对 {@code < 1} 直接抛
     * {@code IllegalArgumentException}（{@code "Cannot set zero or negative value"}），只把 {@code -1}
     * 当作「没声明」；本层把这条在解析期变成带码拒绝，而不是留到计数核对时按「没有要求」处理。
     */
    GROUP_CONSTRAINT_INVALID,

    /** 注解上的 {@code slice} 出现未解释的元素。 */
    SLICE_ELEMENT_UNSUPPORTED,

    /**
     * {@code slice} 的形态我们不支持：端点种类不能当区间边界（例如 {@code STORE}）、端点带 {@code shift}、
     * 或者区间端点本身是我们没解释的说明符。**一条码**——具体是哪个端点、什么形态、我们缺什么，
     * 全写在 detail 里；同一语义拆成两条码会让按码聚合的报表对不上。
     *
     * <p>这一档按处置是 {@link #MIXIN_SLICE_FORM_UNIMPLEMENTED}：形态合法、我们没实现，属于我们的债。
     * 名字留在枚举里是为了不让既有的按码聚合断代——产出点已经不再往这里写了。
     */
    MIXIN_SLICE_UNSUPPORTED,

    /**
     * {@code slice} 的写法合法、我们读得懂，**只是那一种形态我们没实现**。
     *
     * <p>与 {@link #MIXIN_SLICE_UNSUPPORTED} 的分界就是主导者定的那条：**能不能把端点解析到一条确定指令**。
     * 解析不到是因为我们不认识那种端点种类（{@code STORE}/{@code LOAD} 当边界、端点带 {@code shift}）——
     * 那是我们的债，照常加载、在启动摘要里吵一行；端点点名的根本不是一条指令、或者 {@code from} 落在
     * {@code to} 之后，那是模组自己的声明不自洽，谁都读不懂，整件拒绝。
     */
    MIXIN_SLICE_FORM_UNIMPLEMENTED,

    /** 目标清单里没有这个宿主类。 */
    TARGET_CLASS_ABSENT,

    /**
     * 目标类名翻译之后确认：<b>该命名空间的索引完整，而这个类在本版本里确实不存在</b>。
     *
     * <p>与 {@link #TARGET_CLASS_ABSENT} 分开：后者只说明「我们这张表里没有」，可能是模组写错，
     * 也可能是我们的索引没覆盖；这一条带的是「查过了，本版本没有」——归模组缺陷。
     */
    TARGET_CLASS_NOT_IN_VERSION,

    /**
     * 目标类名所在的命名空间<b>我方索引没覆盖</b>，无法判断它到底存不存在。
     *
     * <p>这一条必须单独存在：把「我们没看清」并进 {@code TARGET_CLASS_ABSENT} 或
     * {@code TARGET_CLASS_NOT_IN_VERSION}，都会把我们的账记到模组头上。
     */
    TARGET_CLASS_NOT_INDEXED,

    /** 宿主类存在，但没有这个成员。 */
    TARGET_METHOD_ABSENT
}
