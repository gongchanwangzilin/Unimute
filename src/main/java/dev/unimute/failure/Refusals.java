package dev.unimute.failure;

/**
 * 拒绝记录的唯一构造入口。静态检查规则 SC002 认定的合法“拒绝汇”就是这里的 {@code refuse} 系列方法：
 * catch 块要么抛出，要么调用本类的汇聚方法，不允许第三种出路。
 */
public final class Refusals {

    /**
     * 两个制品声明了同一个模组标识：**拒绝并停止**，不做「先到者胜」也不做降级。
     *
     * <p>理由：主流加载器在同一个加载器里遇到重名同样会死，替用户挑一个等于把可预见的崩溃
     * 推迟到运行期。detail 必须给出两个制品文件名、各自的来源格式与各自的版本，让人一眼能看出
     * 是谁和谁撞了。同一个 jar 被放两次（标识与 sha 都相同）不是冲突，那是同一件东西，跳过即可。
     */
    public static final String MOD_ID_DUPLICATE = "MOD_ID_DUPLICATE";


    /**
     * 同一个制品把同一个 {@code (registryId, identifier)} 声明了两遍：不是撞车，是自己写重了，
     * 归 {@code MOD_DEFECT}（模组的事）。
     *
     * <p>与「两个模组抢同一个注册项」那一档（模组冲突）只差「来源是否同一个制品」，但这个差别决定归因：
     * 同一个制品重复注册在主流加载器上是模组的 bug，报成冲突会让报表把模组的错算成两个模组打架。
     * detail 给出注册表、完整 id、以及该制品里两处声明的位置。
     */
    public static final String REGISTRY_IDENTIFIER_REDECLARED = "REGISTRY_IDENTIFIER_REDECLARED";

    /**
     * 同一个制品把同一个模组标识声明了两遍（外层与内嵌 jar，或同一描述符里两处）：不是撞车，是自己写重了，
     * 归 {@code MOD_DEFECT}。
     *
     * <p>与 {@link #MOD_ID_DUPLICATE} 只差「来源是否同一个制品」，但这个差别决定归因。按冲突报会让报表
     * 把模组的错算成两个模组打架，而且冲突类的举证要求（≥2 个**互不相同**的成员、各自单独存在时通过）
     * 在这件事实上永远凑不齐：{@code List.of(a.jar, a.jar)} 去重后只剩一个成员，见证不成立，
     * {@code FailureClassifier} 于是把它降级成 {@code ATTRIBUTION_UNPROVEN}——把模组写重记成加载器的错。
     * detail 给出模组 id 与该制品里两处声明的位置。
     */
    public static final String MOD_ID_DECLARED_TWICE = "MOD_ID_DECLARED_TWICE";

    /**
     * 有声明我们没承载（转换期或预检期）。**归我方债**：模组写了合法声明，我们没接住。
     *
     * <p>它此前不带码表而直接参与拒绝构造，于是归因表第一次见到它时抛「没有登记归因」——
     * 那条抛正是机制在起作用：未登记的码不许被静默归进某个桶。登记在这里，与缺口桶一致。
     */
    public static final String UNMAPPED_DECLARATIONS = "UNMAPPED_DECLARATIONS";


    /**
     * 两份加载器元数据同时存在（{@code fabric.mod.json} 与 {@code mods.toml}/{@code neoforge.mods.toml}）：
     * 两条转换路径都会把对方的声明当成不存在，按哪一条都会丢掉另一半声明，所以不猜。
     *
     * <p>登记在这里的理由不是好看：按码聚合的报表只认码表里的名字，裸字符串会被算成「未登记码」，
     * 于是这条真实拒绝在统计里既不在 {@code MOD_DEFECT} 也不算缺口，凭空消失一栏。
     */
    public static final String MOD_METADATA_AMBIGUOUS = "MOD_METADATA_AMBIGUOUS";

    /**
     * 一份可判定的加载器元数据都没有（三份描述符都找过、都没有）：没有任何可判定的来源加载器。
     *
     * <p>零描述符的 Forge 胖包（{@code kotlinforforge-4.3.0-all.jar}）走的就是这条。
     * detail 必须写明找过哪三份、扫了多少条目——「没找到元数据」本身不是证据，找过才是。
     */
    public static final String MOD_METADATA_MISSING = "MOD_METADATA_MISSING";

    /**
     * 描述符文件在制品里，但读不出来（半截 JSON / TOML 语法坏 / 编码错）。
     *
     * <p>与 {@link #MOD_METADATA_MISSING} 分开：「没声明」是模组没写，「写了但读不了」是文件坏了，
     * 玩家要做的事也不同（前者补文件，后者重新下载）。归模组侧。
     */
    public static final String MOD_METADATA_UNREADABLE = "MOD_METADATA_UNREADABLE";

    /** 制品自称按 Forge 装载（有 mods.toml 之外的 Forge 痕迹），但找不到可判定的 Forge 描述。 */
    public static final String NOT_A_FORGE_MOD_ARTIFACT = "NOT_A_FORGE_MOD_ARTIFACT";

    /** 同上，NeoForge 一侧。两个码分开：玩家看到的「这是什么格式的包」不同。 */
    public static final String NOT_A_NEOFORGE_MOD_ARTIFACT = "NOT_A_NEOFORGE_MOD_ARTIFACT";

    /**
     * 阶段机走完一圈却没给出可判定的结局（既没有计划也没有拒绝记录）。
     *
     * <p><b>归我方</b>：阶段机的每一种出口都该写出一个值，写出「不知道」说明我们自己漏了一档。
     */
    public static final String STAGE_OUTCOME_UNKNOWN = "STAGE_OUTCOME_UNKNOWN";

    /**
     * 入口点写了方法引用（{@code Class::method}）形态，而 v1 只有无参入口点这一种调用形态。
     *
     * <p>这不是模组写错：Fabric 的 {@code entrypoints} 允许方法引用，是我们没实现它的调用形态，
     * 所以 detail 要说清「本加载器接受的形态」，别只报一个码。
     */
    public static final String ENTRYPOINT_METHOD_REFERENCE_UNSUPPORTED = "ENTRYPOINT_METHOD_REFERENCE_UNSUPPORTED";

    /**
     * 制品 jar 打不开（zip 结构坏、中央目录损坏、截断包）：**这是制品的形态，不是我们的缺口**。
     *
     * <p>归 {@code MOD_DEFECT}：威胁模型第一条要求这种情况「显式拒绝 + 有码 + 不崩溃」。两条歧路都被否过——
     * 吞掉它按降级继续跑（等于把一件根本读不了的制品当成「零声明」放行），或者让它抛
     * （JVM 未捕获异常会让退出码与 {@code EXIT_REFUSED} 撞在一起，把「模组坏了」记成「我们崩了」）。
     *
     * <p>detail 必须写制品名 + **打不开的原因原文首行**（{@code ZipException: invalid CEN header} 这类），
     * 只写「IOException」不算证据：玩家要能据此判断是不是下载坏了。
     */
    public static final String MOD_ARCHIVE_UNREADABLE = "MOD_ARCHIVE_UNREADABLE";

    /**
     * 制品内有条目的路径穿越出制品根（{@code ../}、绝对路径、盘符、UNC）——恶意或畸形输入。
     *
     * <p>归 {@code MOD_DEFECT}，且**必须拒绝**：这不是我们没实现的能力，是制品要往我们的输出目录外写东西。
     * 与能力缺口的处置正相反（那一类默认继续加载并记账），所以它必须是**拒绝码**而不是缺口码——
     * 两类混一个数，会让「模组的错」与「我们的债」在报表里无法分开。
     *
     * <p>detail 必须写制品名 + **违规条目名原文**（{@code ../../etc/passwd} 这类），只写「非法路径」不算证据。
     */
    public static final String MOD_ARCHIVE_PATH_TRAVERSAL = "MOD_ARCHIVE_PATH_TRAVERSAL";


    /**
     * 一次事件派发抛出异常，没能走完。
     *
     * <p>归 {@code MOD_DEFECT}：监听器是模组写的，它抛了就是它的错。宿主不许把监听器的异常吞掉
     * （那会让「订阅了但没跑」与「跑了但炸了」在报表里变成同一件事），也不许让它冒到主循环外。
     *
     * <p>证据：模组 id + 事件类型 + 首帧。
     */
    public static final String EVENT_DISPATCH_FAILED = "EVENT_DISPATCH_FAILED";

    /**
     * 同一件制品把同一个注册项 id 声明了两遍。
     *
     * <p>归 {@code MOD_CONFLICT}：这是「撞车」，只不过撞车双方在同一个 jar 里。与 {@code MOD_ID_DECLARED_TWICE}
     * 分属两条而不是合并：那个讲的是模组 id，这个讲的是注册表里的条目 id，玩家要改的东西不一样。
     */
    public static final String REGISTRY_DUPLICATE = "REGISTRY_DUPLICATE";

    /** 同一个监听器在同一事件类型上被重复订阅。归 {@code MOD_CONFLICT}：重复派发会让副作用跑两遍。 */
    public static final String EVENT_DUPLICATE_SUBSCRIPTION = "EVENT_DUPLICATE_SUBSCRIPTION";

    /** 同一个客户端钩子点被同一件制品挂了两次。归 {@code MOD_CONFLICT}：与上面同形，撞在钩子表上。 */
    public static final String CLIENT_DUPLICATE_HOOK = "CLIENT_DUPLICATE_HOOK";

    /**
     * 制品往注册表的保留命名空间里注册（{@code minecraft:} 这类）。
     *
     * <p>归 {@code MOD_CONFLICT}：它占的 id 属于别人（原版），不是我们没实现。
     */
    public static final String REGISTRY_NAMESPACE_RESERVED = "REGISTRY_NAMESPACE_RESERVED";

    /** 注入点 / slice 端点用了我们不解释的 {@code @At} 形态（{@code @At("STORE")} 这类）。 */
    public static final String MIXIN_SLICE_MALFORMED = "MIXIN_SLICE_MALFORMED";

    /**
     * 旧名，只为 {@code convert/**} 那三处产出点编译不断而保留；它印出来的码是 {@link #MIXIN_SLICE_MALFORMED}。
     *
     * <p>缺口码 {@code MIXIN_SLICE_UNSUPPORTED}（我们不会这种注入范围形态）在 {@link CapabilityGapCodes.Code} 里，
     * 是另一个名字：同一个字符串不许同时当拒绝码和缺口码，否则报表按码聚合时「我们不肯装的制品」与
     * 「装了但少了东西」会被算进同一个键。产出点迁到新名之后这个别名由 L2 删掉。
     */
    public static final String MIXIN_SLICE_UNSUPPORTED = MIXIN_SLICE_MALFORMED;

    /**
     * 版本声明表（{@code contracts/version-identity.json}）读不到，或表里没有要问的那个身份。
     *
     * <p>为什么归加载器缺陷：这张表是我们的契约，模组只是问「你是什么版本」。表缺、表坏、表里没这一行，
     * 都是我们自己没准备好，不是模组写错。产出点见 {@code dev.unimute.host.LoaderIdentity}：
     * {@code versionOf(String)}（表里没有该 id）与 {@code readContract()}（表根本没找到）。
     */
    public static final String VERSION_IDENTITY_ABSENT = "VERSION_IDENTITY_ABSENT";

    /**
     * 同一个宿主插槽被多个模组以排他策略（{@code OVERWRITE}）占用。
     *
     * <p>归 {@code MOD_CONFLICT}：每个模组单独存在时预检都通过，组合之后不可能同时生效——这是两件制品之间
     * 的撞车，不是哪一件写错了。证据是最小冲突集，且其中每个单元素子集都能独立重算通过（见
     * {@link FailureClassifier} 的见证判据）。
     *
     * <p>此前这个码只在产出点是一枚裸串：报表按码聚合时会被算成「未登记码」，一条真实冲突就此消失，
     * 而归因表里也查不到它该记在谁头上。
     */
    public static final String MIXIN_SLOT_EXCLUSIVE_CONFLICT = "MIXIN_SLOT_EXCLUSIVE_CONFLICT";

    /**
     * 模组写了 {@code @At(id = X)}，而目标方法上不存在 id 为 X 的 slice。
     *
     * <p><b>这是我们有意比上游严的一条</b>：上游 {@code MethodSlices.java:81-83} 返回 null、不抛，
     * {@code InjectorTarget.java:147-160} 的原注释是 {@code // No slice exists so just wrap the method insns}
     * ——也就是**静默退化成整方法范围**。我们不这么做：范围一旦放大，注入点会落到模组从没打算碰的地方，
     * 那种错在运行期表现为「功能乱掉」，比一次带码拒绝贵得多。
     *
     * <p>所以这一条不是「上游如此我们也如此」，而是「上游如此，我们拒绝」；detail 必须写出那个 id 与
     * 目标方法上真实存在的 slice id 清单，否则读的人无法判断是模组写错还是我们没读到。
     */
    public static final String AT_SLICE_ID_UNKNOWN = "AT_SLICE_ID_UNKNOWN";



    /**
     * 必需依赖构成环（自依赖是长度为 1 的环）。
     *
     * <p>归 {@code MOD_DEFECT}：环是模组自己写出来的依赖形态，环上的 id 序列必须写进 detail，
     * 否则玩家看到的是「加载卡住」，而不是「这两个模组互相依赖」。
     */
    /**
     * 依赖范围解析不了（第 6 档）：写法合法但我们的求值器给不出结论，或依赖根本不可解析。
     *
     * <p>与 {@code DEPENDENCY_MISSING}（依赖没装）分开：这条说的是「我们看不懂/查不到」，
     * 拒绝时必须把原文与「本加载器无法解析该范围」一起说出来，不许静默当满足。
     */
    public static final String DEPENDENCY_UNRESOLVABLE = "DEPENDENCY_UNRESOLVABLE";

    /**
     * 制品声明的目标版本与我们要加载的版本不符（三个转换器共用这一枚，此前是三处裸串）。
     *
     * <p>归 {@code MOD_DEFECT}：制品自己写了要哪个版本，我们按它写的内容判，不替它猜。
     * detail 必须同时给「制品要求什么」与「我们是什么」——只给一边，玩家会以为是加载器不兼容。
     */
    public static final String TARGET_VERSION_MISMATCH = "TARGET_VERSION_MISMATCH";

    /**
     * 制品只声明了加载器版本，而那条编号指向一条我们编号表里没有、且比表里最新一代还新的版本线。
     *
     * <p>与 {@link #TARGET_VERSION_MISMATCH} 分开的理由：那条能说出「制品要 X、我们是 Y」，归 {@code MOD_DEFECT}；
     * 这一条只能说「它要的那一代我们不认识」，缺的是我们的表，归 {@code LOADER_DEFECT}。
     * 两条都拒绝，但玩家要做的动作不同：前者换制品，后者交报告等我们补编号线。
     * 也正因为归责不同，混成一个码会让「按码聚合」把我们的表缺口算成模组写了坏版本。
     */
    public static final String TARGET_VERSION_UNKNOWN_LINE = "TARGET_VERSION_UNKNOWN_LINE";

    /**
     * 目标 Minecraft 版本没有版本档案：我们根本不知道那一版用哪套命名空间、用哪张映射表。
     *
     * <p>与 {@link #TARGET_VERSION_UNKNOWN_LINE} 分开：那条是制品声明的编号线我们不认识，这条是我们自己
     * 连目标版本都不支持。两者都归 {@code LOADER_DEFECT}，但读者不同——前者写在制品拒绝行里给玩家看，
     * 后者是装配点自述「这次跑的版本我们没有档案」。
     */
    public static final String MAPPING_PROFILE_ABSENT = "MAPPING_PROFILE_ABSENT";

    /**
     * {@code --version} 要答的五项版本身份文件（{@code contracts/compat.json}）读不到。
     *
     * <p>为什么不退化成「只答加载器版本」：那份文件同时承载 UMIR 版本、CLI 契约版本、退出码语义版本、
     * TSV 列版本与各自 sha256。只答一项会让调用方把「不知道」读成「没变」——契约版本恰恰是不能猜的那一格。
     */
    public static final String COMPAT_MANIFEST_ABSENT = "COMPAT_MANIFEST_ABSENT";

    /**
     * 同一制品在**同一个资源领域**里同时用了两族 API，且我们证不出它的运行期分支是互斥的。
     *
     * <p><b>什么情况才算命中</b>（判据写死，不许靠猜）：扫制品字节码的类型引用，
     * 同一领域（能量 / 流体 / 物品 / 网络）上同时出现两个家族的类（例如
     * {@code team/reborn/energy/**} 与 {@code net/minecraftforge/energy/**}），并且**不能**证明
     * 这两族引用落在互斥的加载器身份判定分支里。证不出来就按命中处理——安全优先：
     * 宁可拒一件跨平台制品，也不让它把两份账本同时写起来（那种形态不崩、只是静默刷电/吞电）。
     *
     * <p>取证时**必须**同时给：制品名、领域名、两族的代表类名（各一个即可）、以及「我们查了什么」——
     * 只说「冲突」的拒绝行在报表里等于没写。只引用一族、或两族引用可分证明互斥分支的，
     * 一律放行并记一行佐证（跨平台模组的正常形态，不许一刀切拒绝）。
     */
    public static final String CROSS_PLATFORM_API_CONFLICT = "CROSS_PLATFORM_API_CONFLICT";

    /**
     * 两个制品各持一套同领域的权威实现，而我们的隔离能力不足以让它们安全共存。
     *
     * <p><b>什么情况才算命中</b>：领域账本判定的结果是「两套实现都要求自己是唯一权威」，
     * 且我们没有该领域的 {@code BRIDGED} 视图能把两边落到同一份账本上。此时拒绝并点名**两个制品**、
     * 领域名、以及「本加载器无法安全隔离」这句玩家能懂的话。
     *
     * <p>与 {@link #CROSS_PLATFORM_API_CONFLICT} 的分界：前者在**一件制品内部**双开，后者在**两件制品之间**
     * 各持一套。两者玩家话术不同（「请移除其中一个」对「此模组包含无法调和的跨平台底层调用」），
     * 所以不能合成一个码。
     */
    public static final String CRITICAL_DEPENDENCY_CONFLICT = "CRITICAL_DEPENDENCY_CONFLICT";

    public static final String DEPENDENCY_CYCLE = "DEPENDENCY_CYCLE";

    /**
     * 一件制品的 {@code provides} 声明了另一件制品的真实 modId。
     *
     * <p>归 {@code MOD_CONFLICT}：证据是两件制品（声明者与真名持有者），两边 id 与制品名都要进 detail。
     * 这是「模组重名」那一类，不是我们的缺口——provides 是兼容声明，不是身份声明。
     */
    public static final String PROVIDES_IMPERSONATES = "PROVIDES_IMPERSONATES";

    /**
     * 制品声明了入口点，本次启动却没跑到它。
     *
     * <p><b>这条码只陈述事实，不猜原因。</b>「入口点没跑」的真实原因可能有很多（类链接失败、投影缺表、
     * 异常被吞、我们自己的调度漏了），把它们压进一个码里就是替读者下结论。所以这条的 detail 只写
     * 「声明了哪个入口点、本次没跑到」，原因由同一制品上更具体的那条明细（如果存在）去说。
     */
    public static final String ENTRYPOINT_NOT_REACHED = "ENTRYPOINT_NOT_REACHED";


    /**
     * {@code require = N} 声明了 N 处注入点，实测匹配到 M（M ≠ N）。
     *
     * <p><b>两枚的分界（这一批里最容易写反的一处）</b>：
     *
     * <ul>
     *   <li>{@code MIXIN_REQUIRE_COUNT_UNSUPPORTED}：<b>能力缺口（我方债）</b>——一条注入的注解级
     *       {@code require} 与配置级 {@code defaultRequire} <b>不一致</b>时，三处转换器各写一条
     *       {@code mixinRequire.override (<config>)} 未承载声明，由 {@code GapLedger} 映射到这一枚。
     *       IR 只有<b>配置级</b> {@code requiredCount} 一个槽位，逐注解覆盖确实做不到——所以它是活的债，
     *       不是历史态：继续加载并逐条列出（2026-12-05 更正，此前注释写「已退役」只对一半）；</li>
     *   <li>{@code MIXIN_REQUIRE_COUNT_UNMET}：<b>计数要求没被满足</b>——配置级 {@code requiredCount >= 1}
     *       而实测匹配数不足（含零匹配），硬拒，归 {@code MOD_DEFECT}。把这一枚写成我方债，
     *       等于替模组背它的债。</li>
     * </ul>
     *
     * <p>detail 必须同时写出两个数：{@code require=N} 与实测匹配数 {@code M}，缺一个就等于没说差多少。
     */
    public static final String MIXIN_REQUIRE_COUNT_UNMET = "MIXIN_REQUIRE_COUNT_UNMET";

    /**
     * 同一个注入落点上两条注入的**代码比不出来**：拒绝加载。
     *
     * <p>归 {@code LOADER_DEFECT}（我们的判据这边坏了），<b>不是缺口、不是冲突、更不是模组写坏</b>：
     * 判据是 {@code inject/LandingPayload} 的归一化比较，它拿不到载荷（字节读不出、方法体缺失、
     * 载荷里有 {@code invokedynamic} 之类真正代码在引导方法里）时就答不出来。
     * 一条算不出等价的判据，等于这个位置从来没有检查过——按「不确定时默认拒绝」停下，不许继续加载。
     *
     * <p>detail 必须写出三样：落点键、哪一侧取不到、我们试过什么。少一样，读报告的人只能猜。
     */
    public static final String INJECT_LANDING_COMPARISON_FAILED = "INJECT_LANDING_COMPARISON_FAILED";

    /**
     * 注入落点的选择文件读不出来（坏 JSON、版本不认识、坏行）：拒绝加载。
     *
     * <p>归 {@code LOADER_DEFECT} 的读盘一侧（文件是我们写的、格式是我们定的）：读不出选择就等于替玩家
     * 猜他上次选了什么，而 {@code ArbitrationChoices.record} 会先读再整份重写——带着坏行继续问会把旧选择
     * 永久丢掉。所以硬停，不写回。
     */
    public static final String LAUNCH_CHOICES_UNREADABLE = "LAUNCH_CHOICES_UNREADABLE";

    /**
     * 映射表的内容与发行清单里声明的 sha256 不符：**拒绝加载**。
     *
     * <p>归 {@code MOD_DEFECT}：清单是发行包的一部分，按表算出来的名字与包里那份不一致，只可能是表被替换或被改坏。
     * 继续加载的后果比停下糟得多——映射错一处，注入会静默落到同描述符的另一个方法上，看起来「成功」。
     * detail 必须给出表名、清单声明的 sha256 与实测 sha256 两个值。
     */
    public static final String MAPPING_TABLE_SHA_MISMATCH = "MAPPING_TABLE_SHA_MISMATCH";

    /**
     * 发行包里带了映射表，但发行清单里没有该表的登记行：**拒绝加载**。
     *
     * <p>归 {@code MOD_DEFECT}：无法校验的表等于无法追责的输入——我们既证明不了它是对的，也证明不了它没被换过。
     * 与 {@link #MAPPING_TABLE_SHA_MISMATCH} 分开：那条是「核过了、不符」，这条是「根本没有可核的声明」。
     * detail 必须给出表名与清单里已登记的键。
     */
    public static final String MAPPING_TABLE_UNPINNED = "MAPPING_TABLE_UNPINNED";

    /**
     * 本次安装里根本找不到某张必需的映射表（按内容寻址的前缀一张都没命中）：**拒绝加载**。
     *
     * <p>归 {@code LOADER_DEFECT}：表是加载器自带的数据，缺了它只能说明这次安装不完整，
     * 不是模组写错。与 {@link #MAPPING_TABLE_SHA_MISMATCH} / {@link #MAPPING_TABLE_UNPINNED} 分开：
     * 那两条是「拿到了但不对/没登记」，这条是「一张都没有」。三者合成一个码，读报表的人分不清该重下发行包、
     * 还是该补清单、还是该查自己的安装。
     *
     * <p>detail 必须给出查过的位置（jar 与目录两张表）与要找的前缀。
     */
    public static final String MAPPING_TABLE_ABSENT = "MAPPING_TABLE_ABSENT";

    /**
     * 描述文件里有字段的类型或格式写错了，或者同一个名字声明了两遍。
     *
     * <p><b>什么情况才算命中</b>：字段类型不对 / 同一 modId 在同一制品里出现两遍。
     *
     * <p>归 {@code MOD_DEFECT}：声明是模组写的，我们只是把它读成这个形态。
     * detail 必须给出出错字段的原文类型、期望类型与该字段在文件里的位置——只写「不合格」不算证据。
     */
    public static final String MOD_METADATA_INVALID = "MOD_METADATA_INVALID";

    /**
     * 描述文件在、但里面缺了某个必需字段（键不存在，或读出来是空串）。
     *
     * <p><b>什么情况才算命中</b>：读取必需键时该键缺席或为空。
     *
     * <p>必须与 {@link #MOD_METADATA_MISSING} 分开：那个说的是「整份描述文件没写」，
     * 这个是「文件在、里面少一项」。两者混用时报表分不出「模组没声明」与「模组声明残缺」，
     * 而修正动作对读者是不同的。归 {@code MOD_DEFECT}：缺字段是模组写的，不是我们的视野问题。
     * detail 要给出缺的字段名、它在文件里的位置，以及我们读到的实际内容。
     */
    public static final String MOD_METADATA_MISSING_FIELD = "MOD_METADATA_MISSING_FIELD";

    /**
     * 描述文件的根节点不是一个 JSON 对象（写成了数组、裸字符串或标量）。
     *
     * <p>归 {@code MOD_DEFECT}：判的是<b>语法形态</b>，不是我们读不懂某个取值。
     * detail 要给出根节点的实际类型与我们期望的类型。
     */
    public static final String MOD_METADATA_ROOT_NOT_OBJECT = "MOD_METADATA_ROOT_NOT_OBJECT";

    /**
     * 注入配置文件读出来不成形（结构或取值不合法）。
     *
     * <p><b>什么情况才算命中</b>：required 不是布尔、injectors 不是对象这类形态错误。
     *
     * <p>归 {@code MOD_DEFECT}：声明是模组写的，我们只是把它读成这个形态。
     * detail 必须给出坏掉的那一项的键路径与原文取值——只写「不合格」不算证据。
     */
    public static final String MIXIN_CONFIG_INVALID = "MIXIN_CONFIG_INVALID";

    /**
     * 注入配置文件打不开或读不出内容（半截 JSON / 编码坏）。
     *
     * <p><b>什么情况才算命中</b>：文件在包里，但解析器读不出结构。
     *
     * <p>归 {@code MOD_DEFECT}：声明是模组写的，我们只是把它读成这个形态。
     * detail 必须给出配置文件条目名与读不出来的原因原文首行——只写「不合格」不算证据。
     */
    public static final String MIXIN_CONFIG_UNREADABLE = "MIXIN_CONFIG_UNREADABLE";

    /**
     * 注入配置缺了必填的一项。
     *
     * <p><b>什么情况才算命中</b>：配置读成对象了，但缺 package / mixins 这类必填键。
     *
     * <p>归 {@code MOD_DEFECT}：声明是模组写的，我们只是把它读成这个形态。
     * detail 必须给出缺的键名与它所在的那张表——只写「不合格」不算证据。
     */
    public static final String MIXIN_CONFIG_MISSING_FIELD = "MIXIN_CONFIG_MISSING_FIELD";

    /**
     * 声明里点了一份注入配置，包里没有那个文件。
     *
     * <p><b>什么情况才算命中</b>：描述符的 mixins 列表指向一个不存在的条目。
     *
     * <p>归 {@code MOD_DEFECT}：声明是模组写的，我们只是把它读成这个形态。
     * detail 必须给出声明它的位置指针与被点名的条目名——只写「不合格」不算证据。
     */
    public static final String MIXIN_CONFIG_ABSENT = "MIXIN_CONFIG_ABSENT";

    /**
     * 注入配置最外层不是对象（数组或标量根）。
     *
     * <p><b>什么情况才算命中</b>：JSON 根节点类型不是 object，没有 package / mixins 可读。
     *
     * <p>归 {@code MOD_DEFECT}：声明是模组写的，我们只是把它读成这个形态。
     * detail 必须给出配置文件条目名与实际的根节点类型——只写「不合格」不算证据。
     */
    public static final String MIXIN_CONFIG_ROOT_NOT_OBJECT = "MIXIN_CONFIG_ROOT_NOT_OBJECT";

    /**
     * 访问放宽文件本身写坏了。
     *
     * <p><b>什么情况才算命中</b>：放宽文件的行不成形、命名空间或目标不合法。
     *
     * <p>归 {@code MOD_DEFECT}：声明是模组写的，我们只是把它读成这个形态。
     * detail 必须给出出错的文件条目名与那一行原文——只写「不合格」不算证据。
     */
    public static final String ACCESS_WIDENER_INVALID = "ACCESS_WIDENER_INVALID";

    /**
     * Forge 描述符里有字段写坏，或同一身份声明了两遍。
     *
     * <p><b>什么情况才算命中</b>：必填字段读不出、同一 modId 在同一制品里出现两遍。
     *
     * <p>归 {@code MOD_DEFECT}：声明是模组写的，我们只是把它读成这个形态。
     * detail 必须给出出错字段或两处声明的行号——只写「不合格」不算证据。
     */
    public static final String FORGE_MOD_METADATA_INVALID = "FORGE_MOD_METADATA_INVALID";

    /**
     * Forge 描述符缺了必填的一项。
     *
     * <p><b>什么情况才算命中</b>：[[mods]] 缺 modId / version 这类必填键。
     *
     * <p>归 {@code MOD_DEFECT}：声明是模组写的，我们只是把它读成这个形态。
     * detail 必须给出缺的键名与它所在的表——只写「不合格」不算证据。
     */
    public static final String FORGE_MOD_METADATA_MISSING_FIELD = "FORGE_MOD_METADATA_MISSING_FIELD";

    /**
     * 版本号里的占位符在制品里找不到可代入的值。
     *
     * <p><b>什么情况才算命中</b>：version 含 ${file.jarVersion}，而清单缺实现版本或主节没有该属性。
     *
     * <p>归 {@code MOD_DEFECT}：声明是模组写的，我们只是把它读成这个形态。
     * detail 必须给出声明的版本原文、占位符、以及清单里实测到的属性名——只写「不合格」不算证据。
     */
    public static final String FORGE_MOD_VERSION_PLACEHOLDER_UNRESOLVED = "FORGE_MOD_VERSION_PLACEHOLDER_UNRESOLVED";

    /**
     * 版本号里用了 Forge 没定义的占位符。
     *
     * <p><b>什么情况才算命中</b>：占位符不在 Forge 定义的那一个之内，没有可判定的取值来源。
     *
     * <p>归 {@code MOD_DEFECT}：声明是模组写的，我们只是把它读成这个形态。
     * detail 必须给出声明的版本原文与那组未定义的占位符——只写「不合格」不算证据。
     */
    public static final String FORGE_MOD_VERSION_PLACEHOLDER_UNSUPPORTED = "FORGE_MOD_VERSION_PLACEHOLDER_UNSUPPORTED";

    /**
     * 描述里点名的主类字节读不出来。
     *
     * <p><b>什么情况才算命中</b>：主类条目在包里，但解析失败。
     *
     * <p>归 {@code MOD_DEFECT}：声明是模组写的，我们只是把它读成这个形态。
     * detail 必须给出条目名与解析失败的原因原文首行——只写「不合格」不算证据。
     */
    public static final String FORGE_MOD_CLASS_UNREADABLE = "FORGE_MOD_CLASS_UNREADABLE";

    /**
     * 清单文件字节坏了，属性的归属判不出来。
     *
     * <p><b>什么情况才算命中</b>：续行前面没有属性行、分隔符缺失这类形态。
     *
     * <p>归 {@code MOD_DEFECT}：声明是模组写的，我们只是把它读成这个形态。
     * detail 必须给出坏在第几行，以及那一行的原文——只写「不合格」不算证据。
     */
    public static final String FORGE_MANIFEST_MALFORMED = "FORGE_MANIFEST_MALFORMED";

    /**
     * 清单里的注入配置列表写坏了。
     *
     * <p><b>什么情况才算命中</b>：MixinConfigs 属性的取值不成形。
     *
     * <p>归 {@code MOD_DEFECT}：声明是模组写的，我们只是把它读成这个形态。
     * detail 必须给出清单行号与那一行的原文——只写「不合格」不算证据。
     */
    public static final String FORGE_MANIFEST_MIXIN_CONFIGS_INVALID = "FORGE_MANIFEST_MIXIN_CONFIGS_INVALID";

    /**
     * 包里有不止一个可能的主类，定不了用哪个。
     *
     * <p><b>什么情况才算命中</b>：两个以上的类都带主类标记。
     *
     * <p>归 {@code MOD_DEFECT}：声明是模组写的，我们只是把它读成这个形态。
     * detail 必须给出候选类的完整名清单——只写「不合格」不算证据。
     */
    public static final String FORGE_ENTRYPOINT_AMBIGUOUS = "FORGE_ENTRYPOINT_AMBIGUOUS";

    /**
     * 主类声明的名字与描述文件里的名字对不上。
     *
     * <p><b>什么情况才算命中</b>：主类注解里的名字 ≠ 描述符里的 modId。
     *
     * <p>归 {@code MOD_DEFECT}：声明是模组写的，我们只是把它读成这个形态。
     * detail 必须给出两个名字各自的值与来源位置——只写「不合格」不算证据。
     */
    public static final String FORGE_ENTRYPOINT_MOD_ID_MISMATCH = "FORGE_ENTRYPOINT_MOD_ID_MISMATCH";

    /**
     * 主类有不止一个可用构造器，定不了调哪个。
     *
     * <p><b>什么情况才算命中</b>：主类有多个 public 构造器。
     *
     * <p>归 {@code MOD_DEFECT}：声明是模组写的，我们只是把它读成这个形态。
     * detail 必须给出实测到的构造器清单——只写「不合格」不算证据。
     */
    public static final String FORGE_ENTRYPOINT_CONSTRUCTOR_NOT_UNIQUE = "FORGE_ENTRYPOINT_CONSTRUCTOR_NOT_UNIQUE";

    /**
     * NeoForge 描述符里有字段写坏，或同一身份声明了两遍。
     *
     * <p><b>什么情况才算命中</b>：必填字段读不出、同一 modId 在同一制品里出现两遍。
     *
     * <p>归 {@code MOD_DEFECT}：声明是模组写的，我们只是把它读成这个形态。
     * detail 必须给出出错字段或两处声明的行号——只写「不合格」不算证据。
     */
    public static final String NEOFORGE_MOD_METADATA_INVALID = "NEOFORGE_MOD_METADATA_INVALID";

    /**
     * NeoForge 描述符缺了必填的一项。
     *
     * <p><b>什么情况才算命中</b>：[[mods]] 缺 modId / version 这类必填键。
     *
     * <p>归 {@code MOD_DEFECT}：声明是模组写的，我们只是把它读成这个形态。
     * detail 必须给出缺的键名与它所在的表——只写「不合格」不算证据。
     */
    public static final String NEOFORGE_MOD_METADATA_MISSING_FIELD = "NEOFORGE_MOD_METADATA_MISSING_FIELD";

    /**
     * 版本号里的占位符在制品里找不到可代入的值。
     *
     * <p><b>什么情况才算命中</b>：version 含 ${file.jarVersion}，而清单缺实现版本或主节没有该属性。
     *
     * <p>归 {@code MOD_DEFECT}：声明是模组写的，我们只是把它读成这个形态。
     * detail 必须给出声明的版本原文、占位符、以及清单里实测到的属性名——只写「不合格」不算证据。
     */
    public static final String NEOFORGE_MOD_VERSION_PLACEHOLDER_UNRESOLVED = "NEOFORGE_MOD_VERSION_PLACEHOLDER_UNRESOLVED";

    /**
     * 版本号里用了 NeoForge 没定义的占位符。
     *
     * <p><b>什么情况才算命中</b>：占位符不在 NeoForge 定义的那一个之内，没有可判定的取值来源。
     *
     * <p>归 {@code MOD_DEFECT}：声明是模组写的，我们只是把它读成这个形态。
     * detail 必须给出声明的版本原文与那组未定义的占位符——只写「不合格」不算证据。
     */
    public static final String NEOFORGE_MOD_VERSION_PLACEHOLDER_UNSUPPORTED = "NEOFORGE_MOD_VERSION_PLACEHOLDER_UNSUPPORTED";

    /**
     * NeoForge 的清单字节坏了，属性的归属判不出来。
     *
     * <p><b>什么情况才算命中</b>：续行前面没有属性行、分隔符缺失这类形态。
     *
     * <p>归 {@code MOD_DEFECT}：声明是模组写的，我们只是把它读成这个形态。
     * detail 必须给出解析器给出的原因与清单里的位置——只写「不合格」不算证据。
     */
    public static final String NEOFORGE_MANIFEST_INVALID = "NEOFORGE_MANIFEST_INVALID";

    /**
     * 包里不止一个可能的主类，定不了用哪个。
     *
     * <p><b>什么情况才算命中</b>：两个以上的类都带主类标记。
     *
     * <p>归 {@code MOD_DEFECT}：声明是模组写的，我们只是把它读成这个形态。
     * detail 必须给出候选类的完整名清单——只写「不合格」不算证据。
     */
    public static final String NEOFORGE_ENTRYPOINT_AMBIGUOUS = "NEOFORGE_ENTRYPOINT_AMBIGUOUS";

    /**
     * 主类声明的名字与描述文件里的名字对不上。
     *
     * <p><b>什么情况才算命中</b>：主类注解里的名字 ≠ 描述符里的 modId。
     *
     * <p>归 {@code MOD_DEFECT}：声明是模组写的，我们只是把它读成这个形态。
     * detail 必须给出两个名字各自的值与来源位置——只写「不合格」不算证据。
     */
    public static final String NEOFORGE_ENTRYPOINT_MOD_ID_MISMATCH = "NEOFORGE_ENTRYPOINT_MOD_ID_MISMATCH";

    /**
     * 主类有不止一个可用构造器，定不了调哪个。
     *
     * <p><b>什么情况才算命中</b>：主类有多个 public 构造器。
     *
     * <p>归 {@code MOD_DEFECT}：声明是模组写的，我们只是把它读成这个形态。
     * detail 必须给出实测到的构造器清单——只写「不合格」不算证据。
     */
    public static final String NEOFORGE_ENTRYPOINT_CONSTRUCTOR_NOT_UNIQUE = "NEOFORGE_ENTRYPOINT_CONSTRUCTOR_NOT_UNIQUE";

    /**
     * 中央目录条目数超过本加载器的展开限额。
     *
     * <p><b>什么情况才算命中</b>：中央目录声明的条目数大于 MAX_ENTRY_COUNT（40000）。
     *
     * <p>归 {@code LOADER_DEFECT}：限额是本加载器设的，模组本身没有违反 JAR 规范。
     * 与路径穿越（{@link #MOD_ARCHIVE_PATH_TRAVERSAL}，归 {@code MOD_DEFECT}）分属两种债：
     * 那个是制品要往我们目录外写，这个是我们不收这么大的包——不许并成一个码。
     * detail 必须给出实测条目数与限额值。
     */
    public static final String ARTIFACT_ENTRY_COUNT_EXCEEDED = "ARTIFACT_ENTRY_COUNT_EXCEEDED";

    /**
     * 单个条目解压后超过本加载器的展开限额。
     *
     * <p><b>什么情况才算命中</b>：任一非目录条目声明解压后大于 MAX_ENTRY_UNCOMPRESSED_BYTES（32 MiB）。
     *
     * <p>归 {@code LOADER_DEFECT}：限额是本加载器设的，模组本身没有违反 JAR 规范。
     * 与路径穿越（{@link #MOD_ARCHIVE_PATH_TRAVERSAL}，归 {@code MOD_DEFECT}）分属两种债：
     * 那个是制品要往我们目录外写，这个是我们不收这么大的包——不许并成一个码。
     * detail 必须给出条目名、声明的解压字节数与限额值。
     */
    public static final String ARTIFACT_ENTRY_TOO_LARGE = "ARTIFACT_ENTRY_TOO_LARGE";

    /**
     * 整包声明解压总量超过本加载器的展开限额。
     *
     * <p><b>什么情况才算命中</b>：中央目录累计声明解压量大于 MAX_ARCHIVE_UNCOMPRESSED_BYTES（256 MiB）。
     *
     * <p>归 {@code LOADER_DEFECT}：限额是本加载器设的，模组本身没有违反 JAR 规范。
     * 与路径穿越（{@link #MOD_ARCHIVE_PATH_TRAVERSAL}，归 {@code MOD_DEFECT}）分属两种债：
     * 那个是制品要往我们目录外写，这个是我们不收这么大的包——不许并成一个码。
     * detail 必须给出累计到第几个条目时的总量与限额值。
     */
    public static final String ARTIFACT_ARCHIVE_LIMIT_EXCEEDED = "ARTIFACT_ARCHIVE_LIMIT_EXCEEDED";

    /**
     * 条目压缩比超过本加载器的展开限额（压缩炸弹形态）。
     *
     * <p><b>什么情况才算命中</b>：解压后 ≥ 8 MiB 的条目，解压比大于 MAX_COMPRESSION_RATIO（200）。
     *
     * <p>归 {@code LOADER_DEFECT}：限额是本加载器设的，模组本身没有违反 JAR 规范。
     * 与路径穿越（{@link #MOD_ARCHIVE_PATH_TRAVERSAL}，归 {@code MOD_DEFECT}）分属两种债：
     * 那个是制品要往我们目录外写，这个是我们不收这么大的包——不许并成一个码。
     * detail 必须给出条目名、解压与压缩字节数、生效的地板值。
     */
    public static final String ARTIFACT_COMPRESSION_RATIO_EXCEEDED = "ARTIFACT_COMPRESSION_RATIO_EXCEEDED";

    /**
     * 装载过程中堆内存不够用（{@code OutOfMemoryError}）。
     *
     * <p><b>什么情况才算命中</b>：进程在装载（含建宿主索引）过程中抛 {@code OutOfMemoryError: Java heap space}。
     *
     * <p><b>归 {@code LOADER_DEFECT}，不许归模组</b>：它是本加载器对内存的需求与当前堆上限不匹配，
     * 不是制品违反任何规范——同一件模组在 {@code -Xmx512m} 下能过（实测，见下），在 {@code -Xmx64m} 下过不去。
     * 此前这一形态被贴成 {@code [INTERNAL_DEFECT]}「加载器自身崩溃」（健壮性场景 {@code env-heap-64m} /
     * {@code env-heap-16m}），玩家读到的是加载器坏了，实际要做的是把 {@code -Xmx} 调大。
     * detail 必须给出「本次需要约 X」与「当前堆上限 Y」两个数字，数字来源要能说出来。
     */
    public static final String LOADER_OUT_OF_MEMORY = "LOADER_OUT_OF_MEMORY";

    /**
     * 内嵌 jar 的展开层数超过本加载器的限额。
     *
     * <p><b>什么情况才算命中</b>：嵌套展开深度大于 MAX_NESTED_DEPTH（5 层）。
     *
     * <p>归 {@code LOADER_DEFECT}：限额是本加载器设的，模组本身没有违反 JAR 规范。
     * 与路径穿越（{@link #MOD_ARCHIVE_PATH_TRAVERSAL}，归 {@code MOD_DEFECT}）分属两种债：
     * 那个是制品要往我们目录外写，这个是我们不收这么大的包——不许并成一个码。
     * detail 必须给出已展开到第几层、内嵌条目名与限额值。
     */
    public static final String ARTIFACT_NESTED_TOO_DEEP = "ARTIFACT_NESTED_TOO_DEEP";

    /**
     * 我们自己写出来的字节（重映射产物 / 注入产物）在 {@code defineClass} 之前没过数据流校验。
     *
     * <p><b>归 {@code LOADER_DEFECT}，不是模组缺陷</b>：字节是我们写的，模组在这一步没有参与。
     * 这条码原先只活在 {@code host/HostFailure} 的自有常量表里，于是它产出的拒绝没有玩家文案——
     * {@code report/Buckets.place} 只能把它落进「未归类」。登记在这里之后 {@code HostFailure} 那个常量
     * 改成了指向本常量的别名，值只有一个来源。
     *
     * <p>detail 必须给出 {@code 类#方法} 与第一处失败的行（{@code 块@偏移}），只写「字节不合法」不算证据。
     */
    public static final String WRITTEN_BYTECODE_INVALID = "WRITTEN_BYTECODE_INVALID";

    /**
     * 两条依赖声明同时生效会让加载结果不确定（最小冲突集可重算）。
     *
     * <p>归 MOD_CONFLICT：撞车发生在两件制品之间，证据是能重算的最小集。
     * detail 必须给出两个制品、各自的声明原文与最小冲突集。
     */
    public static final String DEPENDENCY_CONFLICT = "DEPENDENCY_CONFLICT";

    /**
     * 模组声明为必需的依赖不在本次加载里。
     *
     * <p>归 MOD_DEFECT：依赖是模组写的，缺的是它自己要求的东西。
     * detail 必须给出缺失的 modId、它的声明原文与本次加载里同 id 的版本。
     */
    public static final String DEPENDENCY_MISSING = "DEPENDENCY_MISSING";

    /**
     * 描述里点名的入口类在制品里不存在。
     *
     * <p>归 MOD_DEFECT：类名是模组自己写的。
     * detail 必须给出类名、它在包里的期望条目路径与声明位置。
     */
    public static final String ENTRYPOINT_CLASS_ABSENT = "ENTRYPOINT_CLASS_ABSENT";

    /**
     * 注入配置点名的 mixin 类在制品里不存在。
     *
     * <p>归 MOD_DEFECT：类名是模组配置里写的。
     * detail 必须给出类名、期望条目路径与配置文件里的位置。
     */
    public static final String MIXIN_CLASS_ABSENT = "MIXIN_CLASS_ABSENT";

    /**
     * 模组声明的主类里没有可用的构造器（无参/指定参数都不在）。
     *
     * <p>归 {@code MOD_DEFECT}：入口点类与它的构造形态都是模组自己写的。
     * detail 必须给出类名、声明的描述符与两处位置（类条目 + 声明指针）。
     */
    public static final String ENTRYPOINT_CONSTRUCTOR_ABSENT = "ENTRYPOINT_CONSTRUCTOR_ABSENT";

    /**
     * 构造器或入口方法存在，但**不可访问**（private / 包私有，或被模块系统挡住），我们没能拿到访问权。
     *
     * <p>归 {@code LOADER_DEFECT}：主流加载器在这里做 {@code setAccessible}，我们没做到——这是我们的债，
     * 不是模组写错。此前它与 {@code ENTRYPOINT_CONSTRUCTOR_ABSENT} 都按 {@code MOD_DEFECT} 产出，
     * 等于把自己的限制记在模组头上；两码从此按「不存在 / 不可访问」分开，互不兜底。
     */
    public static final String ENTRYPOINT_INACCESSIBLE = "ENTRYPOINT_INACCESSIBLE";

    /**
     * 计划期同一个注册项 id 存活了两次。
     *
     * <p><b>什么情况才算命中</b>：计划期的唯一性合并之后，同一个 {@code namespace:path} 仍然有两份来源各自声称
     * 要注册它——也就是说合并这一层没把它合并掉。计划期唯一性是加载器自己的产出（A3），不是制品声明面的事实；
     * 它出错说明加载器的计划阶段有缺陷，所以归 {@code LOADER_DEFECT}，不是模组缺陷。
     *
     * <p><b>为什么不用模组冲突那一档（两个模组抢同一个注册项）</b>：那个归因是模组一侧
     * （两个模组要抢同一个注册项），用它会把「加载器计划期漏了去重」记成模组的错，归因方向正好相反。
     * {@code TRACE_INVALID} 也不行——那个码的语义是我们自己生成的 trace 不自洽，借用属于语义挪用。
     *
     * <p>detail 必须给出那个 id、两份声明各自的来源与单元标识，以及合并层对它们的判定（为什么没合并）。
     */
    public static final String PLAN_REGISTRATION_ID_TWICE = "PLAN_REGISTRATION_ID_TWICE";

    /**
     * 成员改名之后，还有字节按**原名**引用被改的成员。
     *
     * <p><b>什么情况才算命中</b>：计划期决定把 {@code owner#name+desc} 改成新名，而某一份改写后的字节里
     * 仍有指令/句柄按原名引用它。这不是模组写错：引用重定向是我们该做的那一步，漏一条是我们没做完。
     *
     * <p><b>为什么必须拒而不是记缺口</b>：留着它运行期就是 {@code NoSuchFieldError}/{@code NoSuchMethodError}，
     * 报错指向模组，而我们本来就知道是哪一个成员没改——知道却不拒，等于把可定位的错误推迟成不可定位的错误。
     *
     * <p>detail 必须给出类名、成员、应改成的名字与第一处残留位置。
     *
     * <p>产出点：{@code host/MemberNamespace#rewrite}（唯一）。
     */
    public static final String MEMBER_NAMESPACE_REFERENCE_STALE = "MEMBER_NAMESPACE_REFERENCE_STALE";

    /**
     * 计划说要改的成员声明，在改写后的 owner 字节里**找不到新名**。
     *
     * <p><b>什么情况才算命中</b>：改名集合里有 {@code owner} 的这一条，而改写后的 {@code owner} 类里没有
     * 新名声明。说明我们改的不是同一份字节（计划与执行错位），继续下去就是「一半改了、一半没改」。
     *
     * <p><b>为什么归加载器缺陷</b>：owner、新名、改写链都是我们的产出；模组只提供它自己的混合类。
     *
     * <p>产出点：{@code host/MemberNamespace#rewrite}（同一次遍历的第二条判据，不拆两处）。
     */
    public static final String MEMBER_NAMESPACE_DECLARATION_ABSENT = "MEMBER_NAMESPACE_DECLARATION_ABSENT";

    /**
     * 两处注入落点的等价比较算不出来。
     *
     * <p><b>什么情况才算命中</b>：两份注入落在同一个插槽上，而比较器拿不到可比数据（注入方法的指令序列读不出来、
     * 归一化后无法形成可比较的键）——这是比较能力的边界，不是制品的问题。按既定口径「算不出来＝
     * {@code LOADER_DEFECT}」，没有第三种结局：既不许当成等价合并，也不许当成冲突转给玩家。
     *
     * <p><b>为什么不用现成的 {@code TRACE_INVALID}</b>：那个码说的是「我们自己生成的 trace 不自洽」，
     * 用在这里属于语义挪用；两个码将来的读取方也不同（一个是 trace 校验，一个是计划期合并）。
     *
     * <p>detail 必须给出插槽键、两份声明各自的单元与声明者，以及比较器具体缺了哪一样可比数据。
     */
    public static final String PLAN_INJECTION_INCOMPARABLE = "PLAN_INJECTION_INCOMPARABLE";

    /*
     * 宿主执行面与原生包的失败码（2026-12-17 登记）。
     *
     * <p>这 12 个码此前只在自己那一层里以字面量存在（{@code host/HostFailure}、
     * {@code convert/nativepackage/NativeCodes}），产品一直在抛，码表里却查不到——报表按码聚合时它们
     * 一律落进「其它」，一条真实拒绝就此消失。每一条后面写的是它现在的产出点，改引用常量由各自泳道做。
     */

    /** 实参来源为入口点返回的对象个数与描述符要求不一致，或宿主执行器根本没装该类型的实参来源。产出点：{@code host/EntrypointInvoker.java:245,264}。 */
    public static final String ENTRYPOINT_ARGUMENT_SOURCE_MISSING = "ENTRYPOINT_ARGUMENT_SOURCE_MISSING";

    /** 入口点描述符不是合法方法描述符，或把 {@code <clinit>} 当入口点。产出点：{@code host/EntrypointInvoker.java:588}、{@code preflight/EntrypointArgumentPreflight.java:48}。 */
    public static final String ENTRYPOINT_DESCRIPTOR_MALFORMED = "ENTRYPOINT_DESCRIPTOR_MALFORMED";

    /**
     * 入口点的**实参与形参对不上**：描述符与实参个数都核过，仍然在 {@code Method.invoke} 处被反射拒绝。
     *
     * <p>与 {@link #ENTRYPOINT_DESCRIPTOR_MALFORMED} 是两件事，不许合成一个码：那个说的是「描述符本身不合法」
     * 或「声明的成员跟制品对不上」（模组的债）；这个说的是**我们供的对象类型与形参不符**——实参来自宿主
     * （{@code EntrypointArgumentProvider} / 各加载器族的实参映射），供错了是我们的债，归 {@code LOADER_DEFECT}。
     * 归成模组缺陷会让玩家去删一个正确的模组，而问题在我们这一侧的实参构造。
     *
     * <p>detail 必须带下标：{@code k} 是**第一个不匹配的实参下标（0 基）**，另写清实参个数 N、实参实际类型与形参期望类型。
     * 只写「类型不匹配」的话，读的人还得再猜一次是哪一格。
     *
     * <p>产出点：{@code host/EntrypointInvoker.java} 的 {@code call(...)} 里那处 {@code IllegalArgumentException} 分支。
     */
    public static final String ENTRYPOINT_ARGUMENT_SHAPE_MISMATCH = "ENTRYPOINT_ARGUMENT_SHAPE_MISMATCH";

    /** 入口点自身抛了异常。产出点：{@code host/EntrypointInvoker.java:578}。 */
    public static final String ENTRYPOINT_INVOCATION_FAILED = "ENTRYPOINT_INVOCATION_FAILED";

    /** 入口点方法在声明类及其父类、已实现接口里都不存在。产出点：{@code host/EntrypointInvoker.java:119}。 */
    public static final String ENTRYPOINT_METHOD_ABSENT = "ENTRYPOINT_METHOD_ABSENT";

    /** 入口点执行器里逃出一条没被分类的异常：既不是已知失败形态，也不是模组自己抛的。产出点：{@code host/PendingEntrypoints.java:175}。 */
    public static final String ENTRYPOINT_UNEXPECTED_FAILURE = "ENTRYPOINT_UNEXPECTED_FAILURE";

    /** 注入处理器要调的成员不是 public：处理器被合进原版类，跨包访问非 public 成员会得到 {@code IllegalAccessError}。产出点：{@code host/InjectionWiring.java:360}。 */
    public static final String HOOK_MEMBER_NOT_PUBLIC = "HOOK_MEMBER_NOT_PUBLIC";

    /** 类集合里有这个名字，却顺着登记它的容器读不出字节（两份视图对不上，不是模组的事）。产出点：{@code host/ModClassLoader.java:580}。 */
    public static final String MOD_CLASS_BYTES_UNREADABLE = "MOD_CLASS_BYTES_UNREADABLE";

    /** 模组类的静态初始化器抛了异常。产出点：{@code host/EntrypointInvoker.java:561}。 */
    public static final String MOD_CLASS_INIT_FAILED = "MOD_CLASS_INIT_FAILED";

    /**
     * 模组的配置文件语法坏掉（TOML 解析失败）：**带码拒绝**，点名字段、行号与那一行原文，绝不回落到默认值。
     *
     * <p><b>归因是过渡处置</b>：坏掉的这份文本**不是模组提供的**——改它的是玩家或整合包。`Owner` 目前没有
     * 「玩家/整合包手改坏」这一档，所以暂记 {@code MOD_DEFECT}，并在 {@code CodeLabels} 的人话里写死这层事实；
     * 新增第七档 {@code PLAYER_CONFIG} 是单独一笔（`Owner` 的引用面是 94+70+26 处，不能与码归位混一笔）。
     *
     * <p>产出点：{@code host/ModConfigLoading.java:115}（`REFUSED MOD_CONFIG_PARSE_BROKEN file=… mod=…`）。
     */
    public static final String MOD_CONFIG_PARSE_BROKEN = "MOD_CONFIG_PARSE_BROKEN";

    /**
     * 模组的配置文件读不动（权限、编码、监听挂不上）：**带码拒绝**并带原始异常，不回落到默认值。
     *
     * <p>归因与 {@link #MOD_CONFIG_PARSE_BROKEN} 同（过渡记 {@code MOD_DEFECT} + 人话写明「玩家或整合包」）。
     * 产出点：{@code host/ModConfigLoading.java:117}。
     */
    public static final String MOD_CONFIG_LOAD_FAILED = "MOD_CONFIG_LOAD_FAILED";

    /** 模组字节码在装载/链接阶段被 JVM 拒绝（校验失败、缺父类成员等）。产出点：{@code host/ModClassLoader.java:296}。 */
    public static final String MOD_CLASS_LINK_FAILED = "MOD_CLASS_LINK_FAILED";

    /** 入口点执行时原版注册表还没 {@code Bootstrap.bootStrap()}：前提条件是我们自己的运行时状态。产出点：{@code host/EntrypointInvoker.java:549}。 */
    public static final String REGISTRY_NOT_BOOTSTRAPPED = "REGISTRY_NOT_BOOTSTRAPPED";

    /** 原生包的 lock 自证链不符（lock 缺失、declare/content/payload 摘要不符、sidecar 不符或缺失）。产出点：{@code convert/nativepackage/NativePackage.java:92,96,112,120,124,133,140,148,157,163,169}。 */
    public static final String PACKAGE_LOCK_MISMATCH = "PACKAGE_LOCK_MISMATCH";

    /**
     * 原生包 declare 的 {@code umirVersion} 我们不认识（只认 1.0.0）。产出点：{@code convert/nativepackage/NativePackage.java:129}。
     *
     * <p><b>provisional</b>：它的对象是我们自己出的包格式（{@code META-INF/unimute/*.json} 的 {@code declare.umirVersion}），
     * 第三方制品不带这个前缀 ⇒ 在任何真实制品上不可达；它是内部契约的代际差，不是缺口。
     * 表态见 {@code failure/CodeTableReconciliation#PROVISIONAL}（要求写满 {@code reason} 与 {@code reachableWhen}，两者为空即违规）。
     */
    public static final String DECLARE_SCHEMA_UNSUPPORTED = "DECLARE_SCHEMA_UNSUPPORTED";

    /**
     * 本类里声明的全部拒绝码。
     *
     * <p>存在的理由是一处重复了两次的漂移：归因表的键必须「有声明处」，而那条判据原先由用例<b>手抄</b>一份
     * 常量清单来比对——每加一个码就要人记得去改那份清单，忘了就红（`AT_SLICE_ID_UNKNOWN` 与
     * `MIXIN_WILDCARD_NOT_EXPANDED` 各撞过一次）。现在清单由常量本身生成，用例只认这一个来源：
     * **同一个事实只许有一份声明**。
     */

    // ---------------------------------------------------------------- 第六批：模组冲突 / 模组用法错（H11 / UNIM-228）
    //
    // 这一批是 `net/minecraftforge/**` 垫片在登记期撞到的冲突与用法错。按「冲突类一律不降级」的口径：
    // 显式拒绝 + 停 + 显示，不替玩家挑一个。归因：11 条 MOD_CONFLICT、3 条 MOD_DEFECT。

    /** 同一个 KeyMapping 实例被登记两次：两处互相顶掉，所以我们停下而不是替玩家选一个。 归因 {@code MOD_CONFLICT}。 */
    public static final String CLIENT_KEYMAPPING_DUPLICATE = "CLIENT_KEYMAPPING_DUPLICATE";

    /** 同一个模型层 id 出现两份定义：后到的不覆盖先到的，停下让玩家看见冲突。 归因 {@code MOD_CONFLICT}。 */
    public static final String CLIENT_LAYER_DEFINITION_DUPLICATE = "CLIENT_LAYER_DEFINITION_DUPLICATE";

    /** 同名 HUD 叠加层登记两次：界面上只会留下一个，我们停下而不是静默丢一个。 归因 {@code MOD_CONFLICT}。 */
    public static final String CLIENT_OVERLAY_DUPLICATE = "CLIENT_OVERLAY_DUPLICATE";

    /** 同一种粒子类型两个提供者：谁生效取决于顺序，所以我们停下。 归因 {@code MOD_CONFLICT}。 */
    public static final String CLIENT_PARTICLE_PROVIDER_DUPLICATE = "CLIENT_PARTICLE_PROVIDER_DUPLICATE";

    /** 同一实体类型两个渲染器：原版只会用一个，我们停下而不是替玩家挑。 归因 {@code MOD_CONFLICT}。 */
    public static final String CLIENT_RENDERER_DUPLICATE = "CLIENT_RENDERER_DUPLICATE";

    /** 同一提示框组件类型两个工厂：两处互相顶掉，停下让冲突显形。 归因 {@code MOD_CONFLICT}。 */
    public static final String CLIENT_TOOLTIP_FACTORY_DUPLICATE = "CLIENT_TOOLTIP_FACTORY_DUPLICATE";

    /** 同一个配置文件名被两处登记：谁生效取决于顺序，且能改坏对方的配置，所以必须停下。 归因 {@code MOD_CONFLICT}。 */
    public static final String CONFIG_FILE_CONFLICT = "CONFIG_FILE_CONFLICT";

    /** 命令根节点重复登记：两处都想拥有同一个名字的子树。 归因 {@code MOD_CONFLICT}。 */
    public static final String FORGE_COMMAND_ALREADY_REGISTERED = "FORGE_COMMAND_ALREADY_REGISTERED";

    /** 同名网络通道重复登记：两个模组的包会走同一条通道，谁都不知道对面是谁。 归因 {@code MOD_CONFLICT}。 */
    public static final String NETWORK_CHANNEL_DUPLICATE = "NETWORK_CHANNEL_DUPLICATE";

    /** 同一通道同一编号两条消息：反序列化必然把一条解成另一条。 归因 {@code MOD_CONFLICT}。 */
    public static final String NETWORK_MESSAGE_INDEX_DUPLICATE = "NETWORK_MESSAGE_INDEX_DUPLICATE";

    /** 同一消息类型两个编号：两处声明互相覆盖，收包侧对不上。 归因 {@code MOD_CONFLICT}。 */
    public static final String NETWORK_MESSAGE_TYPE_DUPLICATE = "NETWORK_MESSAGE_TYPE_DUPLICATE";

    /** ChannelBuilder 链没走完就调了构建：模组把必填步骤漏了。 归因 {@code MOD_DEFECT}。 */
    public static final String NETWORK_BUILDER_INCOMPLETE = "NETWORK_BUILDER_INCOMPLETE";

    /** 消息编号为负：上游也拒，属模组用法错。 归因 {@code MOD_DEFECT}。 */
    public static final String NETWORK_MESSAGE_INDEX_INVALID = "NETWORK_MESSAGE_INDEX_INVALID";

    /** 注册完成前使用刷怪蛋：类型 Supplier 此刻还返回空。 归因 {@code MOD_DEFECT}。 */
    public static final String SPAWN_EGG_TYPE_UNAVAILABLE = "SPAWN_EGG_TYPE_UNAVAILABLE";

    public static java.util.Set<String> declaredCodes() {
        return DECLARED_CODES;
    }

    private static final java.util.Set<String> DECLARED_CODES = java.util.Set.of(
            CLIENT_KEYMAPPING_DUPLICATE,
            CLIENT_LAYER_DEFINITION_DUPLICATE,
            CLIENT_OVERLAY_DUPLICATE,
            CLIENT_PARTICLE_PROVIDER_DUPLICATE,
            CLIENT_RENDERER_DUPLICATE,
            CLIENT_TOOLTIP_FACTORY_DUPLICATE,
            CONFIG_FILE_CONFLICT,
            FORGE_COMMAND_ALREADY_REGISTERED,
            NETWORK_CHANNEL_DUPLICATE,
            NETWORK_MESSAGE_INDEX_DUPLICATE,
            NETWORK_MESSAGE_TYPE_DUPLICATE,
            NETWORK_BUILDER_INCOMPLETE,
            NETWORK_MESSAGE_INDEX_INVALID,
            SPAWN_EGG_TYPE_UNAVAILABLE,
            VERSION_IDENTITY_ABSENT,
            MEMBER_NAMESPACE_DECLARATION_ABSENT,
            MEMBER_NAMESPACE_REFERENCE_STALE,
            PLAN_REGISTRATION_ID_TWICE,
            PLAN_INJECTION_INCOMPARABLE,
            MOD_ID_DUPLICATE,
            MOD_ID_DECLARED_TWICE,
            REGISTRY_IDENTIFIER_REDECLARED,
            UNMAPPED_DECLARATIONS,
            MAPPING_TABLE_SHA_MISMATCH,
            MAPPING_TABLE_UNPINNED,
            MAPPING_TABLE_ABSENT,
            MOD_METADATA_AMBIGUOUS,
            MOD_METADATA_MISSING,
            MOD_METADATA_UNREADABLE,
            MOD_METADATA_MISSING_FIELD,
            MOD_METADATA_ROOT_NOT_OBJECT,
            NOT_A_FORGE_MOD_ARTIFACT,
            NOT_A_NEOFORGE_MOD_ARTIFACT,
            STAGE_OUTCOME_UNKNOWN,
            ENTRYPOINT_METHOD_REFERENCE_UNSUPPORTED,
            MOD_ARCHIVE_UNREADABLE,
            MOD_ARCHIVE_PATH_TRAVERSAL,
            EVENT_DISPATCH_FAILED,
            REGISTRY_DUPLICATE,
            EVENT_DUPLICATE_SUBSCRIPTION,
            CLIENT_DUPLICATE_HOOK,
            REGISTRY_NAMESPACE_RESERVED,
            MIXIN_SLICE_MALFORMED,
            MIXIN_SLOT_EXCLUSIVE_CONFLICT,
            AT_SLICE_ID_UNKNOWN,
            DEPENDENCY_CYCLE,
            CROSS_PLATFORM_API_CONFLICT,
            CRITICAL_DEPENDENCY_CONFLICT,
            DEPENDENCY_UNRESOLVABLE,
            PROVIDES_IMPERSONATES,
            MIXIN_REQUIRE_COUNT_UNMET,
            INJECT_LANDING_COMPARISON_FAILED,
            LAUNCH_CHOICES_UNREADABLE,
            DEPENDENCY_CONFLICT,
            DEPENDENCY_MISSING,
            ENTRYPOINT_CLASS_ABSENT,
            MIXIN_CLASS_ABSENT,
            ENTRYPOINT_CONSTRUCTOR_ABSENT,
            ENTRYPOINT_INACCESSIBLE,
            ENTRYPOINT_NOT_REACHED,
            TARGET_VERSION_MISMATCH,
            ARTIFACT_ENTRY_COUNT_EXCEEDED,
            LOADER_OUT_OF_MEMORY,
            ARTIFACT_ENTRY_TOO_LARGE,
            ARTIFACT_ARCHIVE_LIMIT_EXCEEDED,
            ARTIFACT_COMPRESSION_RATIO_EXCEEDED,
            ARTIFACT_NESTED_TOO_DEEP,
            WRITTEN_BYTECODE_INVALID,
            MOD_METADATA_INVALID,
            MIXIN_CONFIG_INVALID,
            MIXIN_CONFIG_UNREADABLE,
            MIXIN_CONFIG_MISSING_FIELD,
            MIXIN_CONFIG_ABSENT,
            MIXIN_CONFIG_ROOT_NOT_OBJECT,
            ACCESS_WIDENER_INVALID,
            FORGE_MOD_METADATA_INVALID,
            FORGE_MOD_METADATA_MISSING_FIELD,
            FORGE_MOD_VERSION_PLACEHOLDER_UNRESOLVED,
            FORGE_MOD_VERSION_PLACEHOLDER_UNSUPPORTED,
            FORGE_MOD_CLASS_UNREADABLE,
            FORGE_MANIFEST_MALFORMED,
            FORGE_MANIFEST_MIXIN_CONFIGS_INVALID,
            FORGE_ENTRYPOINT_AMBIGUOUS,
            FORGE_ENTRYPOINT_MOD_ID_MISMATCH,
            FORGE_ENTRYPOINT_CONSTRUCTOR_NOT_UNIQUE,
            NEOFORGE_MOD_METADATA_INVALID,
            NEOFORGE_MOD_METADATA_MISSING_FIELD,
            NEOFORGE_MOD_VERSION_PLACEHOLDER_UNRESOLVED,
            NEOFORGE_MOD_VERSION_PLACEHOLDER_UNSUPPORTED,
            NEOFORGE_MANIFEST_INVALID,
            NEOFORGE_ENTRYPOINT_AMBIGUOUS,
            NEOFORGE_ENTRYPOINT_MOD_ID_MISMATCH,
            NEOFORGE_ENTRYPOINT_CONSTRUCTOR_NOT_UNIQUE,
            TARGET_VERSION_UNKNOWN_LINE,
            MAPPING_PROFILE_ABSENT,
            COMPAT_MANIFEST_ABSENT,
            ENTRYPOINT_ARGUMENT_SOURCE_MISSING,
            ENTRYPOINT_DESCRIPTOR_MALFORMED,
            ENTRYPOINT_ARGUMENT_SHAPE_MISMATCH,
            ENTRYPOINT_INVOCATION_FAILED,
            ENTRYPOINT_METHOD_ABSENT,
            ENTRYPOINT_UNEXPECTED_FAILURE,
            HOOK_MEMBER_NOT_PUBLIC,
            MOD_CLASS_BYTES_UNREADABLE,
            MOD_CLASS_INIT_FAILED,
            MOD_CLASS_LINK_FAILED,
            MOD_CONFIG_PARSE_BROKEN,
            MOD_CONFIG_LOAD_FAILED,
            REGISTRY_NOT_BOOTSTRAPPED,
            PACKAGE_LOCK_MISMATCH,
            DECLARE_SCHEMA_UNSUPPORTED);

    private Refusals() {}

    public static LoadRefusal refuse(FailureClassifier.Draft draft) {
        return FailureClassifier.classify(draft);
    }

    /** 加载器能力缺口：与具体模组无关的不变量被破坏。 */
    /**
     * 产一条拒绝，归因由 {@link AttributionTable} 决定——这是「同一个码只有一个答案」的落实点。
     *
     * <p>此前这里<b>写死</b> {@code LoaderInternal(..., true)}：既然名字叫 capabilityGap，就当它一定是我们的债。
     * 上面那张表把「是不是缺口」和「算谁的债」拆开之后，这个假设不再成立——
     * {@code MIXIN_TARGET_MEMBER_MALFORMED} 仍在枚举里、仍从这条路径产出，但它讲的是模组写坏了。
     *
     * <p>冲突档不许从这里产出：冲突必须带可重算的最小见证（{@link Attribution.ConflictWitness}），
     * 从缺陷入口挤进去的「冲突」在报表上只是一个普通的模组缺陷。
     *
     * @param subject 受影响对象：模组标识、{@code 类#成员} 或加载器组件名
     * @throws IllegalStateException 该码归因为冲突，需要走 {@link #refuse(FailureClassifier.Draft)} 带见证
     */
    public static LoadRefusal capabilityGap(
            String component, String invariant, String clause, String code, String subject, String detail) {
        return capabilityGap(component, invariant, clause, code, subject, detail, ViewEvidence.unknown());
    }

    /**
     * 带上视野证据的缺口产出：**视野不全时不许把「宿主里没有某物」判成模组有罪**。
     *
     * <p>降级不是悄悄换桶，而是换一个码（见 {@link AttributionTable#counterpartOf}），并在 detail 末尾留下
     * {@code degraded-from=<原码>} 与视野自述——否则闸一上线，{@code MOD_DEFECT} 的条数会凭空少一截、
     * 我们的债凭空多一截，两份报表对不上，而读的人只会以为问题解决了。
     */
    public static LoadRefusal capabilityGap(
            String component,
            String invariant,
            String clause,
            String code,
            String subject,
            String detail,
            ViewEvidence view) {
        java.util.Objects.requireNonNull(view, "view");
        if (!view.complete()) {
            java.util.Optional<String> counterpart = AttributionTable.counterpartOf(code);
            if (counterpart.isPresent()) {
                String degraded = detail + "；degraded-from=" + code + " " + view.describe()
                        + "（视野不全时这一条只能记加载器没证，不许记模组有罪）";
                return capabilityGapUngated(
                        component, invariant, clause, counterpart.get(), subject, degraded, false);
            }
        }
        return capabilityGapUngated(component, invariant, clause, code, subject, detail, view.complete());
    }

    /**
     * 归因分派。{@code coverageComplete} 必须由产出点带进来，不许在这里自行假设：
     * 「视野完整」是「把责任记到模组头上」的唯一凭据，缺了它
     * {@code MIXIN_TARGET_MEMBER_UNRESOLVED} / {@code MIXIN_TARGET_CLASS_UNRESOLVED} 会被答成我们自己的债，
     * 于是我们替模组背债、模组写错这件事也从报表里消失（通读率因此虚低，而读者看不出是谁的错）。
     */
    private static LoadRefusal capabilityGapUngated(
            String component,
            String invariant,
            String clause,
            String code,
            String subject,
            String detail,
            boolean coverageComplete) {
        return switch (AttributionTable.of(code, coverageComplete)) {
            case OUR_DEBT -> refuse(new FailureClassifier.Draft(
                    code, subject, clause, detail, new Attribution.LoaderInternal(component, invariant, true)));
            case MOD_DEFECT -> refuse(new FailureClassifier.Draft(
                    code, subject, clause, detail,
                    new Attribution.SingleModArtifact(subject, invariant, java.util.List.of(subject + " " + detail))));
            case LOADER_DEFECT -> refuse(new FailureClassifier.Draft(
                    code, subject, clause, detail, new Attribution.LoaderInternal(component, invariant, true)));
            case MOD_CONFLICT -> throw new IllegalStateException(
                    "码 " + code + " 的归因是冲突：冲突必须带可重算的最小见证，不许从缺陷入口产出");
        };
    }
}
