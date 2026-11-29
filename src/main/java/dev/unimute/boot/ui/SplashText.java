package dev.unimute.boot.ui;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 界面文案表：{@code zh_CN} 为主、{@code en_US} 兜底。
 *
 * <p>文案集中在这里，是为了「中文缺字形就自动换英文」这条能被一个函数做到——
 * 散在界面代码里的中文字面量没法在运行期整体回退，结果是用户看到一排方块字（tofu）。
 */
public final class SplashText {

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
        ZH.put("modsPending", "本次统计还没写完");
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

        EN.put("title", "Unimute");
        EN.put("subtitle", "unified mod host");
        EN.put("phase", "phase");
        EN.put("handled", "handled");
        EN.put("total", "of");
        EN.put("mod", "mod");
        EN.put("waiting", "waiting for the client");
        EN.put("overlay", "loading: our panel stays on top until resources finish");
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
        EN.put("modsPending", "this run's tally is not written yet");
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
    }

    private final boolean chinese;

    private SplashText(boolean chinese) {
        this.chinese = chinese;
    }

    /** 有中文字形就用中文，否则整份表换成英文——绝不中英混排。 */
    public static SplashText forGlyphs(boolean chineseGlyphsAvailable) {
        return new SplashText(chineseGlyphsAvailable);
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
