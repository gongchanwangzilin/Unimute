package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.HostCodes;
import dev.unimute.failure.LoadReport;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * {@code HostBridge.recordGap(...)} 记下的门面缺口必须**出现在启动摘要里**，0 条时也必须打一句 `none`。
 *
 * <p><b>为什么要这条。</b>{@code HostBridge.gaps()} 此前全仓没有读者：AT 的成员定位不到、界面建不起来、
 * 事件永不派发这些带码事实全落进这个列表再没人看——「定义了却没人消费」就是藏账，玩家的功能少了，
 * 日志里一个字都没有。现在的读者是 {@code HostLauncher.reportAbandoned}（接缝那一侧的「本次加载我们
 * 放弃了什么」）与 {@code LoaderMain.printGaveUp}（命令行那一侧的同一节），两处印的是同一个
 * {@link HostBridge.FacadeGap#line()}。
 *
 * <p><b>为什么 0 条也要有一行。</b>「静默什么都不打」与「没有缺口」在日志里长得一模一样，而这两件事
 * 下一步要做的事完全不同：前者是接线断了（出去查为什么一条都没记），后者是这次真的干净。
 */
class FacadeGapReachesAbandonedSummaryTest {

    @BeforeEach
    @AfterEach
    void clearLedger() {
        HostBridge.reset();
    }

    @Test
    void recordedFacadeGapIsPrintedWithItsCodeSubjectAndAttribution() {
        HostBridge.recordGap(HostCodes.UI_BUTTON_BUILD_FAILED, "TitleScreen mods 按钮",
                "按钮没建起来：method_2932 不在宿主类表里", HostBridge.ATTRIBUTION_OURS);

        List<String> out = summary();

        String line = out.stream()
                .filter(item -> item.startsWith("abandoned-host "))
                .filter(item -> item.contains(HostCodes.UI_BUTTON_BUILD_FAILED))
                .findFirst()
                .orElseThrow(() -> new AssertionError("缺口必须逐条进摘要，实际输出: " + out));
        assertTrue(line.contains("subject=TitleScreen mods 按钮"),
                "行里必须带主体（哪个界面/哪个类），只给码等于让人自己去猜: " + line);
        assertTrue(line.contains("attribution=" + HostBridge.ATTRIBUTION_OURS),
                "行里必须带归因（我们没做到 / 未归因），否则读的人会把它读成模组的问题: " + line);
        assertTrue(line.contains("method_2932"),
                "人话必须原样带上（哪个成员没找到），摘要不是给码做索引的: " + line);
        assertTrue(out.contains("abandoned-host gaps=1"),
                "条数必须与逐条行一致，两个数不许分开算: " + out);
    }

    @Test
    void noGapStillPrintsAnExplicitNone() {
        List<String> out = summary();

        assertTrue(out.contains("abandoned-host gaps=0"), "0 条也要报 0: " + out);
        assertTrue(out.stream().anyMatch(line -> line.contains("abandoned-host none")),
                "0 条时必须明说 none——静默与「没有缺口」在日志里分不开: " + out);
    }

    @Test
    void unattributedGapSaysUnattributedInsteadOfGuessing() {
        HostBridge.recordGap(HostCodes.UI_SPLASH_STATUS_FAILED, "启动画面状态字", "画不出来，原因见上一行");

        String line = summary().stream()
                .filter(item -> item.startsWith("abandoned-host "))
                .filter(item -> item.contains(HostCodes.UI_SPLASH_STATUS_FAILED))
                .findFirst()
                .orElseThrow(() -> new AssertionError("缺口必须进摘要"));
        assertTrue(line.contains("attribution=" + HostBridge.ATTRIBUTION_UNATTRIBUTED),
                "没给归因就写「未归因」，不许猜一个更顺耳的: " + line);
    }

    private static List<String> summary() {
        List<String> lines = new ArrayList<>();
        HostLauncher.reportAbandoned(LoadReport.empty(), lines::add);
        return List.copyOf(lines);
    }
}
