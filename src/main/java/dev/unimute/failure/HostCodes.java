package dev.unimute.failure;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * 宿主侧诊断码的登记表：产出点已经在产品里长出来了，但码表里没有它们。
 *
 * <p>为什么单独一张表，而不是塞进 {@link Refusals} 或 {@link CapabilityGapCodes}：
 * 这几个码<b>不是加载判决</b>——它们不进「拒绝 / 通过」的分母，也不会让某件制品被判 REFUSED。
 * 它们是<b>运行期告诉自己「这一步没做成」</b>的诊断事件：
 * 客户端钩子挂不上、注册标识不合法、按钮尺寸算不出、崩溃页接不上。
 * 混进拒绝码表会把通过率的分母判死（同一个错在 {@link EventCodes} 上已经踩过一次）。
 *
 * <p><b>两张表的分工写死在这里</b>：
 *
 * <ul>
 *   <li>{@link Refusals}：拒绝码，进 scorecard，必须能指条款；</li>
 *   <li>{@link CapabilityGapCodes}：能力缺口，算我们的债，不进分子；</li>
 *   <li>{@link EventCodes}：加载过程中的记账事件；</li>
 *   <li>{@code HostCodes}（本表）：宿主在运行期自报「这一步降级了」，只进启动日志与报告。</li>
 * </ul>
 *
 * <p>每个码登记时必须写出<b>产出点</b>与<b>玩家会看到什么</b>，否则它只是注释。
 * 码的字符串只在本类定义一次，产出点一律引用这里的常量（{@code HostCodes.CLIENT_HOOK_UNSUPPORTED} 这类），
 * 各宿主类不再自己持一份同名常量——两份定义迟早会分出两个字面值；规约是「登记一个码就要有产出点」的反向一半——
 * <b>长出产出点就要登记</b>，否则按码聚合的报表会把它们算成「未登记码」，一条真实降级凭空消失。
 */
public final class HostCodes {

    /**
     * 客户端钩子目标存在、但我们不支持它的签名形态。玩家看到的是：这条钩子没挂上。
     *
     * <p>归我们（能力缺口），不是模组写错——上游允许的形态我们没实现。
     */
    public static final String CLIENT_HOOK_UNSUPPORTED = "CLIENT_HOOK_UNSUPPORTED";

    /** 客户端钩子挂载时抛了。详情必须带原始异常首行：吞掉它等于把「钩子没生效」藏起来。 */
    public static final String CLIENT_HOOK_FAILED = "CLIENT_HOOK_FAILED";

    /** 注册标识不合法（空、含非法字符、重复到无法区分来源）。玩家看到的是：这个注册项没进去。 */
    public static final String REGISTRY_IDENTIFIER_INVALID = "REGISTRY_IDENTIFIER_INVALID";

    /** 按钮对象建不出来。玩家看到的是：标题屏上没有我们的入口。 */
    public static final String UI_BUTTON_BUILD_FAILED = "UI_BUTTON_BUILD_FAILED";

    /** 按钮尺寸解析不出来（文字宽度、屏幕缩放）。与上一条分开：能建但画不对，是两种形态。 */
    public static final String UI_BUTTON_DIMENSIONS_UNRESOLVED = "UI_BUTTON_DIMENSIONS_UNRESOLVED";

    /** 游戏崩了，但我们没能把崩溃页接上。玩家看到的是：原版崩溃屏，不是我们的。 */
    public static final String CRASH_PAGE_UNAVAILABLE = "CRASH_PAGE_UNAVAILABLE";

    /** 模组屏这一档屏幕解析不到（建屏时找不到可用的父类/构造）。玩家看到的是：没进模组屏。 */
    public static final String UI_MODS_SCREEN_UNRESOLVED = "UI_MODS_SCREEN_UNRESOLVED";

    /**
     * 报告里没携带身份三栏（id / 版本 / 作者），屏幕照实写「报告未携带」。
     *
     * <p>它记的是「报表缺一栏」而不是「模组没有 id」——两者在屏幕上长得一样，在数据里必须分开。
     */
    public static final String UI_MODS_FIELD_UNKNOWN = "UI_MODS_FIELD_UNKNOWN";

    /** 模组屏的搜索在我们这一版没实现。玩家看到的是：搜索框打了字没反应。 */
    public static final String UI_MODS_SEARCH_UNSUPPORTED = "UI_MODS_SEARCH_UNSUPPORTED";

    /** 详情文字超过可用行数，被截断。玩家看到的是：理由没写完。 */
    public static final String UI_MODS_DETAIL_OVERFLOW = "UI_MODS_DETAIL_OVERFLOW";

    /**
     * 左列（模组名那一栏）显示不下，有行被挤出可视区。玩家看到的是：装了的模组在列表里不见了。
     *
     * <p>与 {@link #UI_MODS_DETAIL_OVERFLOW} 分开记：那个是「这一件模组的理由没写完」，这个是「整行都没显示」。
     * 两件事的补救动作不同（前者放宽详情行数，后者要滚动或分页），合成一个码就看不出该修哪一边。
     */
    public static final String UI_MODS_LIST_OVERFLOW = "UI_MODS_LIST_OVERFLOW";

    /**
     * 模组屏上「打开文件夹」按钮按下了却没有可用的打开路径（无桌面环境，或系统打开器没装上）。
     *
     * <p>归环境还是归我们，看证据：无桌面环境是环境（玩家自己启动成无头），打开器没装上是我方债。
     * 两句话都写进 detail，不合并——合并后那一行读起来是一句无法行动的道歉。
     */
    public static final String UI_MODS_OPEN_FOLDER_UNAVAILABLE = "UI_MODS_OPEN_FOLDER_UNAVAILABLE";

    /** 模组声明了配置界面（{@code IConfigScreenFactory} 一类），我们这一版不建那扇屏。玩家看到的是：点了没反应。 */
    public static final String UI_MODS_CONFIG_UNAVAILABLE = "UI_MODS_CONFIG_UNAVAILABLE";

    // ───────────────────────── 接口注入（Forge interface injection） ─────────────────────────
    //
    // 这一族全部归**内部缺陷通道**：触发条件都是「我们自己的表或构建坏了」，不是模组的问题。
    // 所以它们不进拒绝码表、不进 gaps 台账、不进通过率分母，而是 [INTERNAL_DEFECT]、exit 3。
    // 判据：一个码在「模组完全正常」的输入上也会产出，它就不是拒绝码（UNIM-67 2026-12-01 定）。

    /** 接口注入表找不到、或表还没装就被查询。玩家看到的是：加载器自己报错退出。 */
    public static final String INTERFACE_INJECTION_ABSENT = "INTERFACE_INJECTION_ABSENT";

    /** 表的指纹与仓里登记的不一致：我们读到的是另一版表。 */
    public static final String INTERFACE_INJECTION_PROVENANCE_MISMATCH = "INTERFACE_INJECTION_PROVENANCE_MISMATCH";

    /** 表要换的超类在宿主加载器里取不到：换上去会在实例化时炸，所以在定义期带码失败。 */
    public static final String INTERFACE_INJECTION_SUPER_UNRESOLVED = "INTERFACE_INJECTION_SUPER_UNRESOLVED";

    /** 表装了，但自证目标类上没看到被补的接口——定义期那一手没走到。 */
    public static final String INTERFACE_INJECTION_SELF_PROOF_FAILED = "INTERFACE_INJECTION_SELF_PROOF_FAILED";

    /** 同一个内部名被补了两次接口：第二份实现会让第一次的结论失效。 */
    public static final String INTERFACE_INJECTION_APPLIED_TWICE = "INTERFACE_INJECTION_APPLIED_TWICE";

    /** 表里有一行没写被补的接口（空行）。 */
    public static final String INTERFACE_INJECTION_TABLE_EMPTY_ROW = "INTERFACE_INJECTION_TABLE_EMPTY_ROW";

    /** 表有一行列数不对（不足三列），解析不了。 */
    public static final String INTERFACE_INJECTION_TABLE_MALFORMED = "INTERFACE_INJECTION_TABLE_MALFORMED";

    /** 本次启动已经装过一次表，又装第二次。 */
    public static final String INTERFACE_INJECTION_TABLE_TWICE = "INTERFACE_INJECTION_TABLE_TWICE";

    // ───────────────────────── D7 锚点判据（跨版本） ─────────────────────────
    //
    // 这几枚不是「这一步没做成」的运行期事件，是**跨版本判据**的结论：我们把某个行为锚在原版某个方法的某个
    // 相位上，两版一比就有了结论（规格 reports/UNIM-71-d7-anchor-spec.md §4）。它们仍然登记在这里而不是
    // 缺口码表，理由与 DATAGEN_PROVIDERS_UNSUPPORTED 同一条：缺口码在预检期对**制品**下判决，而这些码讲的是
    // 「我们的锚点在新版还在不在」这件加载器自己的事——制品已经照常加载，只是某个功能点我们没挂上。

    /**
     * 锚点方法在目标版本不存在。归属看 {@code source}：{@code DECLARED_BY_US} 是我方债（我们挂错了地方，
     * 重选锚点）；{@code DECLARED_BY_UPSTREAM} 只报警，相位语义是上游定的，我们改不了。
     */
    public static final String ANCHOR_ABSENT = "ANCHOR_ABSENT";

    /**
     * 锚点签名（名字+描述符）变了。**不归因**：转 D2 判模组声明是否还成立——锚点表只负责把这件事记下来，
     * 在这里判「模组坏了」会把我们的版本升级记成模组的错。
     */
    public static final String ANCHOR_RESHAPED = "ANCHOR_RESHAPED";

    /**
     * 我们依赖的那一次调用在目标版本没有了（selector 解析不到）。**我方债**，且必须进启动摘要
     * 「本次加载我们放弃了什么」——相位没了就是功能没了，只写日志等于让玩家少一个功能却查不到原因。
     */
    public static final String ANCHOR_PHASE_DRIFT = "ANCHOR_PHASE_DRIFT";

    /** 锚点未漂：记录行，含位次从 k 变到 m（0 变化也要输出一行，「0 命中也要 reason」）。不算缺陷。 */
    public static final String ANCHOR_STABLE = "ANCHOR_STABLE";

    /**
     * 注册窗口的关闭点相对原版 {@code MappedRegistry#freeze} 的位次变了。
     *
     * <p>后果不是「索引错了」，是「我们在冻结之后还在收注册」——那类模组会以为注册成功，游戏里却没有。
     */
    public static final String REGISTRY_WINDOW_DRIFT = "REGISTRY_WINDOW_DRIFT";

    /** 窗口关闭后仍有注册到来：按声明 REJECT（显式拒绝，冲突类口径）或 WARN（只报警并进摘要）。 */
    public static final String REGISTRY_WINDOW_LATE_REGISTER = "REGISTRY_WINDOW_LATE_REGISTER";

    /**
     * 模组字节码里的符号样字符串（{@code method_…}/{@code field_…} LDC 常量）在目标版本已不存在。
     *
     * <p>intermediary 里成员名全局唯一，所以「这个名字不存在」是可判定的，不是猜的。
     */
    public static final String REFLECTIVE_SYMBOL_GONE = "REFLECTIVE_SYMBOL_GONE";

    /**
     * 符号样字符串在两版里都不存在：不是跨版本项，是模组自己写错了符号。
     *
     * <p>与 {@link #REFLECTIVE_SYMBOL_GONE} 分开：那一条是我们的版本面变了，这一条是模组的缺陷；
     * 混成一枚会把模组的错记在我们的账上，反过来也会把我们该做的兼容面藏进模组缺陷。
     */
    public static final String REFLECTIVE_SYMBOL_UNRESOLVED = "REFLECTIVE_SYMBOL_UNRESOLVED";

    /** 符号样字符串两版都在：记录行，写明扫了几条。不算缺陷。 */
    public static final String REFLECTIVE_SYMBOL_STABLE = "REFLECTIVE_SYMBOL_STABLE";

    /**
     * 启动时读 {@code <gameDir>/unimute-arbitration.txt}（裁决摘要）失败。
     *
     * <p>归**环境**：文件不在、没权限、盘上损坏——都不是我们算错了判据。与 {@link #UI_LOAD_REPORT_UNREADABLE}
     * 同档但分开统计：那份是本次加载的报告，这份是裁决摘要，两者的排查路径不同（一个看加载，一个看冲突）。
     */
    public static final String UI_ARBITRATION_SUMMARY_UNREADABLE = "UI_ARBITRATION_SUMMARY_UNREADABLE";

    /**
     * 裁决摘要文件写出来了、但是空的：**写方缺陷**，归我方。
     *
     * <p>不许并进「本次没有发现冲突」——「什么都没写」与「写了零条」在屏幕上是同一句，在数据里必须分开；
     * 合并之后一次写坏的摘要会永久读成「这次很干净」。
     */
    public static final String UI_ARBITRATION_SUMMARY_EMPTY = "UI_ARBITRATION_SUMMARY_EMPTY";

    /**
     * 数据生成（datagen）世代器本期没有实现：模组调用 {@code DataGenerator} / {@code *Provider} 这条链路时，
     * 我们在调用点抛出并带这个码，而不是交出一个空生成器假装写完了。
     *
     * <p>为什么是宿主码而不是 {@link CapabilityGapCodes}：缺口码在预检期对制品下判决，而这个码是<b>运行期</b>
     * 在模组字节码调用到垫片时才产生的事件——那件制品已经进运行期了，只是这一步没做成。把它登记成缺口，
     * 会把这件制品在统计里判成「没进运行期」，与事实相反。
     */
    public static final String DATAGEN_PROVIDERS_UNSUPPORTED = "DATAGEN_PROVIDERS_UNSUPPORTED";

    /**
     * 本次加载的报告对象还没发布，界面与日志只能写 UNKNOWN。玩家看到的是：模组那一格没有数字，只有「未知」。
     *
     * <p>归我们（能力缺口）：报告是我们自己在游戏起之前登记的，没登记上说明我们这一步没走到，
     * 不是模组做了什么。
     */
    public static final String UI_LOAD_REPORT_UNAVAILABLE = "UI_LOAD_REPORT_UNAVAILABLE";

    /**
     * 盘上那份报告存在，但读不出来（半截 JSON、权限、文件被人手改过）。
     * 玩家看到的是：模组那一格写「报告不可用」，不给旧数据也不给空白。
     *
     * <p><b>归环境，不归能力缺口</b>：写方已经改成「写临时文件再原子移动」，所以读不出来不再是
     * 「另一个进程正在写」，只可能是磁盘、权限或文件被外部改动——这三样都不是我们少实现了什么，
     * 记成我们的债会让「磁盘坏了」看起来像「加载器功能没做完」。写方一旦退回非原子写，
     * 这条归因就不成立了，要同时回来改 {@code boot/ui/SplashMods} 的 UNREADABLE 一档。
     */
    public static final String UI_LOAD_REPORT_UNREADABLE = "UI_LOAD_REPORT_UNREADABLE";

    /**
     * 早期启动画面要上屏的文字里混进了非 ASCII（中文等），这一版还画不出来。
     * 玩家看到的是：那几行字变成方块（烤进纹理的那种还是永久的）。
     *
     * <p>归我们（能力缺口）：我们还没给自己捆一份带中文字形的早期字体，所以只能先拦住不让它上屏。
     */
    public static final String UI_EARLY_TEXT_NOT_ASCII = "UI_EARLY_TEXT_NOT_ASCII";

    /**
     * 启动画面上我们那几行状态字这次没画出来。玩家看到的是：原版加载画面照常在，但少了我们的字。
     *
     * <p>归我们（能力缺口）：画它们要靠反射拿到原版加载屏的成员，拿不到就是我们的映射或索引没对上。
     */
    public static final String UI_SPLASH_STATUS_FAILED = "UI_SPLASH_STATUS_FAILED";

    /**
     * 契约里的目标游戏版本读不到，启动画面的版本那一行只能写 UNKNOWN。
     * 玩家看到的是：版本那一格写着「未知」。
     *
     * <p>归我们（能力缺口）：版本号由我们自己答，读不到说明版本表那一步没接上，不许在这里写死一个数。
     */
    public static final String UI_SPLASH_VERSION_UNKNOWN = "UI_SPLASH_VERSION_UNKNOWN";

    /**
     * 玩家选择界面问不出选择（无窗口环境，或我们的窗口建不起来），于是这次装载没有选项可用。
     * 玩家看到的是：起动停在选择这一步，报一行码，装进去的那几件模组一个都没跑。
     *
     * <p><b>不许给默认选择</b>：替他选一个等于我们替他决定了玩哪一组模组，而日志里看不出来。
     * 这一档归环境（无窗口）或我方（建窗失败）两种成因，表里都写出来，不折成一档。
     */
    public static final String UI_LAUNCH_CHOICE_UNAVAILABLE = "UI_LAUNCH_CHOICE_UNAVAILABLE";

    /**
     * 我们自己的某个类，字节在两次解析之间从类路径上消失了。
     *
     * <p>归**环境**：不归模组，也不归我们的代码缺陷。UNIM-82 把 Steam_Rails 那次 {@code EXIT=3} 查到
     * {@code NoClassDefFoundError} 时推翻了两个候选（「模组把类写坏」「我们漏了某个类」）——真实形态是
     * 构建目录在两次解析之间被重建：同一份字节第一次能读到、第二次读不到，内外层 codeSource 逐字相同而
     * {@code resource=null}。证据行必须带缺失类名、加载器、codeSource 与 {@code resource=null}：
     * 缺一项就分不清「类不存在」与「我们没取到」，而这两种一个归别人、一个归我们。
     *
     * <p>玩家会看到：这次启动停住，日志点名是哪个类不见了，以及它是从哪份字节里找不到的。
     */
    public static final String LOADER_SELF_CLASS_UNREACHABLE = "LOADER_SELF_CLASS_UNREACHABLE";

    /**
     * 装载报告在装配完成前就被取走了：本次一件制品都没有装配出来。
     *
     * <p>为什么需要一个码，而不是写一行空数组：空制品表在报表里与「这次一件模组都没装」长得一样，
     * 而两种结局的责任完全不同。这一条只说明「报告取早了」这个事实，真正的原因在触发它的那个码
     * （同一轮日志里的退出码与错误码），我们不在这里猜。
     *
     * <p>玩家会看到：模组屏里没有制品行，而是一句「本次没有装配出模组，原因见日志」。
     */
    public static final String LOAD_REPORT_NOTHING_ASSEMBLED = "LOAD_REPORT_NOTHING_ASSEMBLED";

    /**
     * 事件派发时某个监听器自己抛了：加载器记一条带根因链的失败，然后继续派发下一个监听器。
     *
     * <p>为什么它是宿主码而不是拒绝码：抛出的是**已经进运行期**的那件制品的监听器，别的监听器与别的模组
     * 不受影响，判决也不该被它改写。把它算成一次拒绝，等于一个监听器的异常替整批制品判死；而把它吞掉，
     * 玩家看到的就是「订阅了却没反应」且日志里什么都没有——两种都不许，于是它进记账表、只进启动日志与报告。
     *
     * <p>{@code --strict} 下口径相反：第一个失败就带这个码拒绝并停止，宽严双档是本项目既定口径。
     * 记录内容固定为「监听器 + 事件类型 + 根因链最内层 + 前 3 帧」，同族（同一监听器 + 同一根因）后续只写
     * 「（同 #N）」，否则一次刷屏会把启动摘要冲成一片。
     *
     * <p>玩家会看到：日志里一行「listener failed code=LISTENER_FAILED …」，列出是哪个监听器、哪个事件、
     * 根因是什么；其余模组照常加载派发。{@code --strict} 下则是一条拒绝并附同一行证据。
     */
    public static final String LISTENER_FAILED = "LISTENER_FAILED";

    private static final Map<String, String[]> REGISTRY = registry();

    private HostCodes() {}

    private static Map<String, String[]> registry() {
        Map<String, String[]> table = new LinkedHashMap<>();
        table.put(CLIENT_HOOK_UNSUPPORTED, new String[] {"客户端钩子签名形态不受支持", "能力缺口（我方债）"});
        table.put(CLIENT_HOOK_FAILED, new String[] {"客户端钩子挂载抛异常", "我方缺陷（带原始异常首行）"});
        table.put(REGISTRY_IDENTIFIER_INVALID, new String[] {"注册标识不合法", "能力缺口（我方债）"});
        table.put(UI_BUTTON_BUILD_FAILED, new String[] {"标题屏按钮建不出来", "能力缺口（我方债）"});
        table.put(UI_BUTTON_DIMENSIONS_UNRESOLVED, new String[] {"按钮尺寸解析不出", "能力缺口（我方债）"});
        table.put(CRASH_PAGE_UNAVAILABLE, new String[] {"崩溃页接不上", "能力缺口（我方债）"});
        table.put(UI_MODS_SCREEN_UNRESOLVED, new String[] {"模组屏没建成", "能力缺口（我方债）"});
        table.put(UI_MODS_FIELD_UNKNOWN, new String[] {"报告未携带身份三栏", "报表缺口（我方债）"});
        table.put(UI_MODS_SEARCH_UNSUPPORTED, new String[] {"搜索框里的字有不支持的字符，这一版过滤不了",
                "能力缺口（我方债）"});
        table.put(UI_MODS_DETAIL_OVERFLOW, new String[] {"详情被截断", "显示限制（我方债）"});
        table.put(UI_MODS_LIST_OVERFLOW, new String[] {"模组列表显示不下，有行被挤出可视区", "显示限制（我方债）"});
        table.put(DATAGEN_PROVIDERS_UNSUPPORTED, new String[] {"模组要生成数据文件（datagen），这一版我们没有生成链路",
                "能力缺口（我方债）"});
        table.put(UI_ARBITRATION_SUMMARY_UNREADABLE, new String[] {"启动时那份冲突裁决摘要读不出来（文件不在或读不动）",
                "环境（与加载报告读不出分开统计）"});
        table.put(UI_ARBITRATION_SUMMARY_EMPTY, new String[] {"冲突裁决摘要是空的：这次没有任何一条结论被写下来",
                "我方缺陷（写方没写）"});
        table.put(UI_MODS_OPEN_FOLDER_UNAVAILABLE, new String[] {"打不开模组所在的文件夹", "环境或我方债（按证据分）"});
        table.put(UI_MODS_CONFIG_UNAVAILABLE, new String[] {"这个模组的配置界面我们还没建", "能力缺口（我方债）"});
        table.put(INTERFACE_INJECTION_ABSENT, new String[] {"接口注入表不在或还没装好", "我方缺陷（INTERNAL_DEFECT，exit 3）"});
        table.put(INTERFACE_INJECTION_SUPER_UNRESOLVED, new String[] {"要换的超类在宿主加载器里取不到，只能不换", "我方缺陷（INTERNAL_DEFECT，exit 3）"});
        table.put(INTERFACE_INJECTION_PROVENANCE_MISMATCH, new String[] {"接口注入表的指纹对不上，读到的是另一版", "我方缺陷（INTERNAL_DEFECT，exit 3）"});
        table.put(INTERFACE_INJECTION_SELF_PROOF_FAILED, new String[] {"接口注入没生效：自证目标类上没有补的接口", "我方缺陷（INTERNAL_DEFECT，exit 3）"});
        table.put(INTERFACE_INJECTION_APPLIED_TWICE, new String[] {"同一个类被补了两次接口", "我方缺陷（INTERNAL_DEFECT，exit 3）"});
        table.put(INTERFACE_INJECTION_TABLE_EMPTY_ROW, new String[] {"接口注入表里有空行", "我方缺陷（INTERNAL_DEFECT，exit 3）"});
        table.put(INTERFACE_INJECTION_TABLE_MALFORMED, new String[] {"接口注入表有一行列数不够", "我方缺陷（INTERNAL_DEFECT，exit 3）"});
        table.put(INTERFACE_INJECTION_TABLE_TWICE, new String[] {"本次启动装了两遍接口注入表", "我方缺陷（INTERNAL_DEFECT，exit 3）"});
        table.put(ANCHOR_ABSENT, new String[] {"这个钩子对应的游戏入口在新版没有了，相关功能不会生效",
                "归属看 source：DECLARED_BY_US=我方债；DECLARED_BY_UPSTREAM=只报警"});
        table.put(ANCHOR_RESHAPED, new String[] {"这个钩子的游戏入口签名变了，常用它做注入的模组会失效",
                "不归因，转 D2 判模组声明"});
        table.put(ANCHOR_PHASE_DRIFT, new String[] {"这个功能点在新版被挪走或删掉，我们暂时无法在上面生效",
                "我方债（进启动摘要）"});
        table.put(ANCHOR_STABLE, new String[] {"钩子位置没变（位次若有变化一并记录）", "记录行，不算缺陷"});
        table.put(REGISTRY_WINDOW_DRIFT, new String[] {"注册窗口的关闭点相对新版原版的冻结位置变了",
                "我方债（可能收下冻结之后的注册）"});
        table.put(REGISTRY_WINDOW_LATE_REGISTER, new String[] {"有模组在注册关闭之后才来注册",
                "冲突类：显式拒绝；声明为 WARN 时只报警"});
        table.put(REFLECTIVE_SYMBOL_GONE, new String[] {"这个模组通过名字反射调用的某个游戏成员在新版没有了",
                "我方债（兼容面）"});
        table.put(REFLECTIVE_SYMBOL_UNRESOLVED, new String[] {"这个模组反射引用的名字在我们支持的两个版本里都不存在",
                "模组缺陷"});
        table.put(REFLECTIVE_SYMBOL_STABLE, new String[] {"模组反射引用的名字两版都在", "记录行，不算缺陷"});

        table.put(UI_LOAD_REPORT_UNAVAILABLE, new String[] {"本次加载的报告还没生成，只能显示未知", "能力缺口（我方债）"});
        table.put(UI_LOAD_REPORT_UNREADABLE, new String[] {"盘上那份加载报告读不出来，这一格只好写不可用",
                "环境问题（磁盘、权限或文件被外部改动；写方原子化后不再来自并发写）"});
        table.put(UI_EARLY_TEXT_NOT_ASCII, new String[] {"启动画面要显示的文字里有中文等非英文字符，这一版画不出来",
                "能力缺口（我方债）"});
        table.put(UI_SPLASH_STATUS_FAILED, new String[] {"启动画面上那几行状态字这次没画出来，原版加载画面不受影响",
                "能力缺口（我方债）"});
        table.put(UI_SPLASH_VERSION_UNKNOWN, new String[] {"读不到目标游戏版本，版本那一行显示未知",
                "能力缺口（我方债）"});
        table.put(UI_LAUNCH_CHOICE_UNAVAILABLE, new String[] {"问不出启动选项，这次装载停在选择这一步",
                "环境（无窗口）或能力缺口（我方建窗失败），不给默认选择"});
        table.put(LOADER_SELF_CLASS_UNREACHABLE, new String[] {"我们自己的类在两次解析之间从类路径消失",
                "环境（构建目录被重建：不归模组，也不归我们的代码缺陷）"});
        table.put(LOAD_REPORT_NOTHING_ASSEMBLED, new String[] {"报告在装配完成前被取走，本次一件制品都没装配出来",
                "我方记账（真实原因由触发它的那个码说明）"});
        table.put(LISTENER_FAILED, new String[] {"某个监听器抛出，加载器记下一条失败并继续派发",
                "记账事件（监听器自己抛出；默认隔离，--strict 下拒绝）"});
        return Map.copyOf(table);
    }

    /** 是否登记在册——报表按码聚合时用它把「未登记码」与「已知降级」分开。 */
    public static boolean isRegistered(String code) {
        return code != null && REGISTRY.containsKey(code);
    }

    /** 玩家能读懂的一句话；未登记的码返回空，**不猜**。 */
    public static Optional<String> describe(String code) {
        String[] entry = code == null ? null : REGISTRY.get(code);
        return entry == null ? Optional.empty() : Optional.of(entry[0]);
    }

    /** 归因档位（人话）；未登记返回空。 */
    public static Optional<String> attribution(String code) {
        String[] entry = code == null ? null : REGISTRY.get(code);
        return entry == null ? Optional.empty() : Optional.of(entry[1]);
    }

    /** 全部已登记码，按登记顺序——报告与用例比对用。 */
    public static java.util.Set<String> all() {
        return REGISTRY.keySet();
    }
}
