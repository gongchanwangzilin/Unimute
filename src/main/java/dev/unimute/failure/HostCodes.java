package dev.unimute.failure;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * 宿主侧诊断码的登记表：产出点已经在产品里长出来了，但码表里没有它们。
 *
 * <p>为什么单独一张表，而不是塞进 {@link Refusals} 或 {@link CapabilityGapCodes}：
 * 这六个码<b>不是加载判决</b>——它们不进「拒绝 / 通过」的分母，也不会让某件制品被判 REFUSED。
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
 * 产出点目前由各宿主类自己持常量（{@code ModsButton.BUILD_FAILED} 这类），
 * 字符串与这里逐字一致；规约是「登记一个码就要有产出点」的反向一半——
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

    /** 一次性通知页显示出来了（正面事件，登记是为了让报表能数「通知过几次」）。 */
    public static final String UI_NOTICE_SHOWN = "UI_NOTICE_SHOWN";

    /** 通知页该出没出（前置条件不满足或宿主拒绝）。 */
    public static final String UI_NOTICE_SKIPPED = "UI_NOTICE_SKIPPED";

    /** 递交通知页时失败（建屏抛了）。 */
    public static final String UI_NOTICE_OFFER_FAILED = "UI_NOTICE_OFFER_FAILED";

    /** 玩家确认了通知页（正面事件）。 */
    public static final String UI_NOTICE_ACKNOWLEDGED = "UI_NOTICE_ACKNOWLEDGED";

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
        table.put(UI_NOTICE_SHOWN, new String[] {"通知页已显示", "记账事件（正面）"});
        table.put(UI_NOTICE_SKIPPED, new String[] {"通知页没出", "我方降级"});
        table.put(UI_NOTICE_OFFER_FAILED, new String[] {"递交通知页失败", "我方缺陷"});
        table.put(UI_NOTICE_ACKNOWLEDGED, new String[] {"玩家确认了通知页", "记账事件（正面）"});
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
