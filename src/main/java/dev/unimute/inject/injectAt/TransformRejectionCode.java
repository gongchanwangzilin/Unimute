package dev.unimute.inject.injectAt;

/**
 * 变换层拒绝码：一条本来成立的 {@link dev.unimute.inject.InjectionPlan 注入计划} 为什么没有被写进字节码。
 *
 * <p>与 {@link dev.unimute.inject.InjectionRejectionCode} 分开：那一层回答"注解能不能读成计划"，
 * 这一层回答"计划能不能落到字节码"。两层的修复动作不同——前者改模组侧注解，后者改宿主方法形状、
 * 处理器形状或补变换能力——所以拒绝码不合并。
 *
 * <p>断言口径：<b>每条</b>计划要么完整写进类，要么给出这里的某个码。粒度是逐条计划而不是逐类：
 * 同类里一条计划被拒，不影响其它计划照常落地，也不会出现"计划认得、字节码不认却照样返回成功"的路径。
 */
public enum TransformRejectionCode {

    /** 宿主 class 字节码本身无法解析。 */
    HOST_UNREADABLE,

    /** 计划的 {@code targetClass} 与正在变换的类不是同一个类。 */
    TARGET_CLASS_MISMATCH,

    /** 宿主类里没有声明计划指向的方法（名称与描述符逐字段核对）。 */
    TARGET_METHOD_ABSENT_IN_CLASS,

    /** 计划种类不由本变换器承担（例如把 {@code @Redirect} 计划交给 {@code InjectTransform}）。 */
    KIND_UNSUPPORTED,

    /** {@code @Inject} 计划没有注入点，变换层同样不推断 HEAD 默认值。 */
    AT_MISSING,

    /** 注入点种类不在本变换器的能力内（例如 {@code TAIL}）。 */
    AT_KIND_UNSUPPORTED,

    /** 需要 {@code at.target} 的注入点没有给出 target。 */
    AT_TARGET_MISSING,

    /** {@code at.target} 不是 {@code L<owner>;<name><descriptor>} 形态。 */
    AT_TARGET_MALFORMED,

    /** 目标方法里没有匹配的指令（没有这个调用、没有 return 或方法体为空）。 */
    AT_TARGET_ABSENT_IN_METHOD,

    /** {@code @Slice} 的端点在这条方法里匹配不到指令：端点必须收敛到一条，不退化成全方法。 */
    SLICE_ENDPOINT_UNMATCHED,

    /**
     * {@code <init>} 的 {@code HEAD} 之前 {@code this} 还没初始化（{@code super()/this()} 尚未调用），
     * 实例处理器拿不到合法的接收者；要求静态处理器，或者把注入点挪到 {@code RETURN}。
     */
    INJECT_HEAD_IN_CONSTRUCTOR_UNSUPPORTED,

    /**
     * {@code @Slice} 的形态我们不支持：端点种类不能当区间边界（{@code STORE}/{@code LOAD} 之类）。
     * 与解析期同一条码，具体端点与缺失能力写在理由里。
     *
     * <p>按处置这一档已是 {@link #MIXIN_SLICE_FORM_UNIMPLEMENTED}（形态合法、我们没实现 = 我们的债）。
     * 名字留着只为既有按码聚合不断代，产出点已不再写它。
     */
    MIXIN_SLICE_UNSUPPORTED,

    /**
     * {@code @Slice} 的形态合法、我们读得懂，只是那种端点形态我们没实现——缺口，照常加载。
     *
     * <p>与 {@link #MIXIN_SLICE_UNSUPPORTED} 的分界：能不能把端点解析到一条确定指令。解析不到是因为我们的
     * 求解器不认那种端点（而不是端点点名的不是指令），归我方债；端点本身不是指令、或区间反向，才是模组写坏。
     */
    MIXIN_SLICE_FORM_UNIMPLEMENTED,

    /** {@code @Slice} 的端点匹配到多条指令而没有收敛：不知道是哪一段就不注入。 */
    SLICE_ENDPOINT_NOT_UNIQUE,

    /** {@code @Slice} 的区间下界落在上界之后（区间大小为负）。 */
    SLICE_REVERSED,

    /**
     * 改写后的字节码没过 ASM 的分析式校验器：栈形状、局部变量槽或帧与改写后的指令不符。
     *
     * <p>这是<b>能力缺口</b>而不是模组的问题：模组的注解读懂了、注入点也找到了，是我们写出的字节码不对。
     * 这类错误若交给 JVM，报的是 {@code VerifyError}，而首帧指向模组的处理器或我们合成的成员，看日志的人
     * 分不清是谁的错；带码拒绝之后玩家知道自己少了一个功能、也知道是谁的债。
     */
    INJECT_OUTPUT_BYTECODE_INVALID,

    /** 处理器的形参捕获与目标方法形参对不上：Mixin 要求捕获时形参逐位相等。 */
    INJECT_HANDLER_PARAMETERS_MISMATCH,

    /** 形参捕获的槽在注入点之前被别的指令覆盖过：那一刻槽里已经不是形参了，读出来是错值。 */
    INJECT_CAPTURE_SLOT_REWRITTEN,

    /**
     * {@code @Inject(locals = …)} 要捕获局部变量，但目标方法没有局部变量表。
     *
     * <p>生产 jar 常常没有 {@code -g}，LVT 整段缺失。这是<b>我们读不到调试信息</b>，不是模组写错——
     * 归因在我方，理由行必须说清这一点，不许记成「模组的声明不存在」。
     */
    INJECT_LOCALS_WITHOUT_LVT,

    /**
     * 处理器形参对不上落点处的局部变量帧：形参比帧多，或某一位的类型不同。
     *
     * <p>三档结局分开（{@code CallbackInjector.java:470-500}）：{@code CAPTURE_FAILSOFT} 打印警告并跳过该注入点，
     * {@code CAPTURE_FAILHARD} 硬失败，{@code CAPTURE_FAILEXCEPTION} 生成必抛桩。本码用于后两档；
     * {@code FAILSOFT} 的那一条也带本码，但台账状态是「跳过」而不是「拒绝」——跳过不是静默：
     * 它同样是台账上的一行，只是不把整件制品判死。
     */
    INJECT_LOCALS_SIGNATURE_UNMATCHED,

    /**
     * {@code locals = CAPTURE_FAILEXCEPTION} 而帧与处理器形参对不上。
     *
     * <p>上游对这一档的处理与其余两档都不同（{@code CallbackInjector.java:470-500}）：它生成一个
     * <b>必抛 {@code InjectionError} 的桩</b>，把失败推迟到调用那一刻。我们不在变换期造桩——那会让崩溃
     * 堆栈落在运行期、看起来像游戏崩了；改用这一枚专属码，在变换期停下并点名，三档因此各有各的结局。
     */
    INJECT_LOCALS_FAIL_EXCEPTION,

    /** 声明的 {@code CAPTURE_*} 要捕获局部变量，而落点处第一个非形参槽之后没有任何活着的变量。 */
    INJECT_LOCALS_EMPTY_FRAME,

    /**
     * {@code locals = LocalCapture.PRINT}：上游只把局部变量表打印出来、<b>不注入</b>
     * （{@code CallbackInjector.java:456-460}）。我们照同一语义不注入，并把表内容写进理由行。
     */
    INJECT_LOCALS_PRINT_ONLY,

    /** 处理器表里没有这个 Mixin 类，或它的字节码读不了。 */
    HANDLER_OWNER_UNAVAILABLE,

    /** Mixin 类里没有计划声明的处理器方法（{@code name+descriptor}）。 */
    HANDLER_ABSENT,

    /**
     * 实例处理器没有合入宿主：宿主里没有这个成员，也就没有 {@code this} 可以当接收者。
     *
     * <p>码名里的 STATIC 说的是"处理器不是 static"，但它<b>只在没有合入时</b>才是问题：合入后的实例
     * 处理器由 {@code ALOAD 0} 取接收者，照样能用。把码名改成 {@code HANDLER_NOT_MERGED} 直说这一件事，
     * 得同时改两条冻结断言（{@code InjectTransformTest:233}、{@code InjectionEngineTest:59}），
     * 那是 {@code 主} 的批量动作，本层不许动冻结测试。
     */
    HANDLER_NOT_STATIC,

    /** 处理器对宿主类不可见（private，或包可见但不同包）。 */
    HANDLER_NOT_ACCESSIBLE,

    /** {@code @Inject} 的处理器形状不是本变换器能承载的那种（无参 {@code ()V}，或 {@code cancellable} 的 {@code (CallbackInfo)V}）。 */
    INJECT_HANDLER_SHAPE_UNSUPPORTED,

    /** 重算栈帧时需要公共父类，但这批类型里有解析不到的（不在本 JVM 的类路径上）：宁可拒绝也不编一个父类。 */
    FRAME_HIERARCHY_UNRESOLVED,

    /** {@code cancellable} 用在了有返回值的方法上：短路要返回 {@code CallbackInfoReturnable} 的默认值，本变换器还没做。 */
    CANCELLABLE_RETURN_VALUE_UNSUPPORTED,

    /** {@code @Redirect} 的注入点不是 {@code INVOKE}；字段访问与对象构造的改写本变换器不实现。 */
    REDIRECT_AT_KIND_UNSUPPORTED,

    /** 实例处理器落在静态目标方法上：槽 0 不是 {@code this}，没有接收者可以压进栈。 */
    INSTANCE_HANDLER_IN_STATIC_TARGET,

    /** {@code @ModifyConstant} 的处理器形状与常量不匹配（形参/返回类型不是那个常量类型）。 */
    CONSTANT_HANDLER_SHAPE_UNSUPPORTED,

    /** {@code @ModifyConstant} 处理器多出的形参不是目标方法形参的前缀。 */
    CONSTANT_HANDLER_CAPTURE_MISMATCH,

    /**
     * {@code @ModifyConstant} 打的是 {@code INSTANCEOF} 指令，而处理器返回类型不是 {@code boolean}。
     *
     * <p>上游 {@code RedirectInjector.injectAtInstanceOf} 支持 {@code Z} 与 {@code Ljava/lang/Class;}
     * 两种；后者要额外发一个 null 检查与 {@code isAssignableFrom}，本层不实现，带码拒绝而不是退回成
     * 静态布尔形态——那会改变 {@code instanceof} 的语义。
     */
    CONSTANT_INSTANCEOF_HANDLER_UNSUPPORTED,

    /** {@code @ModifyConstant} 的判别式与命中到的指令形态不符（例如 classValue 命中了 CHECKCAST）。 */
    CONSTANT_POINT_UNSUPPORTED,

    /** {@code @Redirect} 指向构造器（{@code <init>}/{@code <clinit>}）：改写需要工厂式语义，本变换器不实现。 */
    REDIRECT_INIT_UNSUPPORTED,

    /** 处理器描述符与被替换的调用不等价，替换后会改变栈上形状。 */
    REDIRECT_HANDLER_DESCRIPTOR_MISMATCH,

    /**
     * 处理器标了 {@code @Coerce}、处心声明了一个比目标更宽的返回类型，而这一档宽度我们判不了：
     * 上游用类层级表（{@code Injector#canCoerce} 的 {@code hasSuperClass}）就能放行，我们没有那张表。
     *
     * <p><b>归我方债，不是模组缺陷</b>：模组没写错，上游在那个位置是能工作的。所以这一档必须与
     * {@link #REDIRECT_HANDLER_DESCRIPTOR_MISMATCH}（没标 {@code @Coerce} 的签名错误，归模组）分开记——
     * 文案可以共用，性质只能有一个。目前只放行 {@code java/lang/Object} 父档（不查表就成立）。
     */
    HANDLER_COERCION_UNSUPPORTED,

    /** 注解写了 {@code require = N}，但目标方法里只匹配到更少的注入点：上游语义是硬失败，不降级。 */
    REDIRECT_REQUIRE_UNMET,

    /** 注解写了 {@code expect = N}（作者对「这里应该有几处」的断言），实测匹配数与之不符。 */
    REDIRECT_EXPECT_MISMATCH,


    /**
     * {@code @Redirect} 处理器多出的形参与目标方法形参对不上：上游约定是「多出的形参按顺序逐个接收目标方法的
     * 形参」，所以数量超出、类型不符、需要类型转换（{@code @Coerce}）都属于这一类。
     *
     * <p>与 {@link #REDIRECT_HANDLER_DESCRIPTOR_MISMATCH} 分开的理由是「下一步该改谁」不同：描述符不符说的是
     * 被替换调用那几位，捕获位不符说的是目标方法的形参全表，拒绝理由必须写清是第几位、期望什么、实际什么。
     */
    REDIRECT_HANDLER_CAPTURE_MISMATCH,

    /** {@code @ModifyArg}/{@code @ModifyVariable} 已定位到的注入点里，有指令在写入时对不上（序号越界或种类不符）。 */
    ARG_POINT_UNMATCHED,

    /** 实参族处理器不是 {@code static}：被改的那一格在栈上，没有位置放接收者。 */
    ARG_HANDLER_NOT_STATIC,

    /**
     * 实参族注解的处理器是<b>实例方法</b>，而我们把它的调用直接写进宿主的静态路径。
     *
     * <p><b>这是我们的债，不是模组写错</b>：上游 {@code @ModifyArg}/{@code @Redirect} 的实例处理器是合法形态，
     * 它靠 Mixin 自己的 {@code MixinMerge} 拿到 this（混合类实例）再压栈。我们没有这一层，只能拒。
     *
     * <p>此前这一类与 {@link #ARG_HANDLER_NOT_STATIC} 共用一枚码，而那个码名读起来像「模组处理器畸形」——
     * 等于把我们没做到的事挂到模组头上（CREW §6.2）。分成两枚之后，报表里「我们没实现实例处理器」
     * 与「实例处理器打在 static 目标上（真的不成立）」才分得开。
     */
    ARG_INSTANCE_HANDLER_UNIMPLEMENTED,

    /** 实参族处理器的形状与被改写的那一格类型不符（要求 {@code (T)T}）。 */
    ARG_HANDLER_DESCRIPTOR_MISMATCH,

    /** 合入前查继承链时，类表里读不到某个祖先（缺条目或字节码坏了）：查不下去就拒绝，不当作「没有」。 */
    MERGE_CLASS_TABLE_UNREADABLE,

    /** {@code @Overwrite} 的处理器与目标方法的描述符或 static 性不一致。 */
    OVERWRITE_HANDLER_SIGNATURE_MISMATCH,

    /** {@code @Overwrite} 的处理器体引用了 Mixin 自己的成员，而宿主里没有它（{@code @Shadow} 未合入）。 */
    OVERWRITE_SHADOW_MEMBER_ABSENT,

    /** {@code @Overwrite} 的处理器体里有 {@code super.foo()}：换类后要指向宿主父类成员，本层没有成员级映射。 */
    OVERWRITE_SUPER_CALL_UNSUPPORTED,

    /** Mixin 类字节码读不了，合入无从谈起。 */
    MERGE_MIXIN_UNREADABLE,

    /** {@code @Shadow} 声明的成员在宿主里不存在：合入后这条引用会指向不存在的成员。 */
    MERGE_SHADOW_MEMBER_ABSENT,

    /** 处理器引用了一个 Mixin 类自己都没声明的本类成员，合入时无从搬起。 */
    MERGE_MEMBER_ABSENT,

    /** 处理器把 Mixin 类自己当类型用（NEW / checkcast / 类常量），合入后没有对应物。 */
    MERGE_SELF_TYPE_REFERENCE,

    /** 实例处理器要注入的目标方法是 {@code static}，没有 {@code this} 可传给处理器。 */
    MERGE_INSTANCE_HANDLER_IN_STATIC_METHOD
}
