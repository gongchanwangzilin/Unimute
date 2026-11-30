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
        table.put(UI_MODS_SEARCH_UNSUPPORTED, new String[] {"模组屏搜索未实现", "能力缺口（我方债）"});
        table.put(UI_MODS_DETAIL_OVERFLOW, new String[] {"详情被截断", "显示限制（我方债）"});
        table.put(UI_MODS_LIST_OVERFLOW, new String[] {"模组列表显示不下，有行被挤出可视区", "显示限制（我方债）"});
        table.put(DATAGEN_PROVIDERS_UNSUPPORTED, new String[] {"模组要生成数据文件（datagen），这一版我们没有生成链路",
                "能力缺口（我方债）"});
        table.put(UI_MODS_OPEN_FOLDER_UNAVAILABLE, new String[] {"打不开模组所在的文件夹", "环境或我方债（按证据分）"});
        table.put(UI_MODS_CONFIG_UNAVAILABLE, new String[] {"这个模组的配置界面我们还没建", "能力缺口（我方债）"});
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
