package dev.unimute.boot.ui;

import dev.unimute.failure.HostCodes;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 界面文案表：早期界面**只走英文表**（{@link #EARLY}），中文表留待确有 CJK 字形时再用。
 *
 * <p>文案集中在这里，是为了「缺字形就整份换英文」这条能被一个函数做到——
 * 散在界面代码里的中文字面量没法在运行期整体回退，结果是用户看到一排方块字（tofu）。
 *
 * <p><b>为什么早期一律英文（用户 2026-11-30 实测定）</b>：MC 的字体与语言资源比我们的界面加载得晚，
 * 资源就绪之前渲染 CJK 必然是豆腐块，临近加载完成才会变回正常文字——「能变回来」说明字库没问题，
 * 是时序。既然早期这一刻字库不保证有 CJK，就不许在这时要求它；等真要在早期显示中文，
 * 唯一合法路径是我们自己捆一份带 CJK 的字体（需先核许可与体积），依赖 MC 尚未加载的字库不算。
 *
 * <p>注意判据的**读者**：{@code java.awt.Font#canDisplayUpTo} 回答的是「AWT 这个字体能不能画」，
 * 而屏幕上那几行可能由 MC 的 {@code class_327} 画——两个读者，两个答案。所以这条探测结果只进自检
 * （{@code UNIMUTE_UI_TEXT … cjk=…}），**不用它决定早期用哪张表**：早期永远是英文。
 */
public final class SplashText {

    /**
     * 中文表：**今天没有生产调用者**（早期一律 {@link #EARLY}，中文只等「我们自己捆一份带 CJK 的字体」那一天）。
     *
     * <p>留着它是因为它是本地化资产，不是逻辑：删掉等于将来重写一遍，而重写的内容与今天这份逐字相同。
     * 审计器会把它记成「只有测试在用」——这不是缺陷，是**登记在案的债**，启用条件写在
     * {@link #forGlyphs(boolean)} 的说明里：那一天必须同时做到「早期也能拿到 CJK 字形」。
     */
    private static final Map<String, String> ZH = new LinkedHashMap<>();
    private static final Map<String, String> EN = new LinkedHashMap<>();

    static {
        ZH.put("title", "Unimute");
        ZH.put("subtitle", "统一模组宿主");
        ZH.put("phase", "阶段");
        ZH.put("handled", "已处理");
        ZH.put("total", "共");
        ZH.put("mod", "模组");
        ZH.put("waiting", "等待主循环");
        ZH.put("overlay", "加载中：界面置顶，资源读完就交棒给标题屏");
        ZH.put("ready", "标题屏已就绪，交棒");
        ZH.put("observed", "已确认");
        ZH.put("noMods", "无模组（仅原版）");
        ZH.put("refused", "启动被拒绝");
        ZH.put("crashed", "加载器崩溃");
        ZH.put("loaded", "已加载");
        ZH.put("partial", "部分");
        ZH.put("refusedMods", "已拒绝");
        ZH.put("unknown", "未知");
        ZH.put("moreMods", "还有");
        ZH.put("reportUnavailable", "报告不可用");
        ZH.put("failureTitle", "启动失败");
        ZH.put("crashFile", "崩溃文件");
        ZH.put("reportFile", "报告");
        ZH.put("firstFrame", "首帧");
        ZH.put("code", "码");
        ZH.put("reason", "理由（读不完可滚，完整内容见崩溃文件）");
        ZH.put("copy", "复制");
        ZH.put("copied", "已复制");
        ZH.put("close", "关闭");
        ZH.put("unwritten", "未写出");
        ZH.put("notYet", "（尚未生成，加载未到落盘阶段）");
        ZH.put("notes", "本次启动说明");
        ZH.put("notesNone", "加载器没有写入状态");
        ZH.put("notesEmpty", "说明是空的（写方缺陷）");
        ZH.put("notesUnreadable", "说明读不出来");
        ZH.put("notesFile", "文件");
        ZH.put("noteLines", "条");

        EN.put("title", "Unimute");
        EN.put("subtitle", "unified mod host");
        EN.put("phase", "phase");
        EN.put("handled", "handled");
        EN.put("total", "of");
        EN.put("mod", "mod");
        EN.put("waiting", "waiting for the client");
        EN.put("overlay", "loading: the loader panel stays on top until resources finish");
        EN.put("ready", "title screen ready, handing over");
        EN.put("observed", "confirmed");
        EN.put("noMods", "no mods (vanilla only)");
        EN.put("refused", "launch refused");
        EN.put("crashed", "loader crashed");
        EN.put("loaded", "loaded");
        EN.put("partial", "partial");
        EN.put("refusedMods", "refused");
        EN.put("unknown", "unknown");
        EN.put("moreMods", "and");
        EN.put("reportUnavailable", "report unavailable");
        EN.put("failureTitle", "launch failed");
        EN.put("crashFile", "crash file");
        EN.put("reportFile", "report");
        EN.put("firstFrame", "first frame");
        EN.put("code", "code");
        EN.put("reason", "reason (scrolls; full text is in the crash file)");
        EN.put("copy", "copy");
        EN.put("copied", "copied");
        EN.put("close", "close");
        EN.put("unwritten", "not written");
        EN.put("notYet", " (not generated yet: loading never reached the point that writes it)");
        EN.put("notes", "startup notes");
        EN.put("notesNone", "loader wrote no status");
        EN.put("notesEmpty", "empty (writer defect)");
        EN.put("notesUnreadable", "unreadable");
        EN.put("notesFile", "file");
        EN.put("noteLines", "item(s)");
    }

    private final boolean chinese;

    private SplashText(boolean chinese) {
        this.chinese = chinese;
    }

    /** 早期界面唯一的文案表：纯英文（ASCII）。启动期一切自绘都用它，不用「探测到 CJK 就中文」。 */
    public static final SplashText EARLY = new SplashText(false);

    /** 有中文字形就用中文，否则整份表换成英文——绝不中英混排。 */
    public static SplashText forGlyphs(boolean chineseGlyphsAvailable) {
        return new SplashText(chineseGlyphsAvailable);
    }

    /**
     * 早期文案的 ASCII 自证，一行：{@code labels=N non_ascii=M}。
     *
     * <p>要报的数就得带分母：只说「都是 ASCII」而不说查了几条，和没查一样——加一条中文进去仍然会显示通过。
     */
    public static String asciiAudit() {
        int nonAscii = 0;
        for (String value : EN.values()) {
            if (!isAscii(value)) {
                nonAscii++;
            }
        }
        return "labels=" + EN.size() + " non_ascii=" + nonAscii;
    }

    /**
     * 早期表里出现非 ASCII 就是缺陷，当场抛：它会在没有 CJK 字形的字体上变成豆腐块，
     * 而那正是用户报上来的形态。宁可启动就报错，也不要屏幕上出现方框而日志里一个字都没有。
     */
    public static void requireAsciiEarly() {
        int nonAscii = 0;
        String first = "";
        for (Map.Entry<String, String> entry : EN.entrySet()) {
            if (!isAscii(entry.getValue())) {
                nonAscii++;
                if (first.isEmpty()) {
                    first = entry.getKey();
                }
            }
        }
        if (nonAscii > 0) {
            throw new IllegalStateException(HostCodes.UI_EARLY_TEXT_NOT_ASCII + ": 早期文案表里有 " + nonAscii
                    + " 条非 ASCII（首条键 " + first + "）；早期界面只许 ASCII，中文要走捆带 CJK 的字体这条路");
        }
    }

    /**
     * 对任意一条**早期要上屏**的字符串做同样的闸门。
     *
     * <p>为什么不止一张表：文案还会以「烤进纹理」的形式上屏（{@code BrandPack} 把副标题画成像素）。
     * 那种形态一旦混进中文，字库缺失时就是**永久**的方块——图片已经落盘，后面字库到位也变不回来。
     *
     * @param what  这一条在屏幕上的位置（写进报错，好定位）
     * @param value 即将上屏的字符串
     */
    public static void requireAscii(String what, String value) {
        if (!isAscii(value)) {
            throw new IllegalStateException(HostCodes.UI_EARLY_TEXT_NOT_ASCII + ": 早期上屏文案出现非 ASCII（" + what
                    + "）：「" + value + "」；早期界面只许 ASCII，中文要走捆带 CJK 的字体这条路");
        }
    }

    /** 一条字符串是不是纯 ASCII（早期界面能画出来的条件）。 */
    private static boolean isAscii(String value) {
        for (int index = 0; index < value.length(); index++) {
            if (value.charAt(index) > 0x7F) {
                return false;
            }
        }
        return true;
    }

    /** 取一条文案；未知键直接暴露成 {@code <key>}，不做「悄悄用默认值」的降级。 */
    public String get(String key) {
        Map<String, String> table = chinese ? ZH : EN;
        String value = table.get(key);
        if (value == null) {
            throw new IllegalArgumentException("未知的界面文案键: " + key);
        }
        return value;
    }

    /** 当前用的是不是中文表。 */
    public boolean chinese() {
        return chinese;
    }
}
