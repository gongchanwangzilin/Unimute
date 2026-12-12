package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.LoadReport;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 「往原版类里补静态成员」这条没接的路，必须出现在启动摘要里，带码、带后果、带归因。
 *
 * <p><b>为什么这条非有不可。</b>{@code StaticMemberPatch.install(...)} 在产品里零调用点、全仓零实现，
 * 于是上游补在原版类上的成员（{@code class_4696#getRenderLayers} 这类）一个都不会长出来。此前这件事
 * 一个字都不打：需要它们的模组在链接期撞 {@code NoSuchMethodError}，而栈顶指向模组自己——玩家拿着日志
 * 去找模组作者，作者会说不是他的问题。能力缺口可以带着走，**但不许静默**。
 */
class StaticMemberPatchUnavailableEvidenceTest {

    @Test
    void theMissingRouteIsRecordedAndReachesTheAbandonedSummary() {
        HostBridge.reset();
        HostClassLoader.reportStaticMemberPatchUnavailable();

        List<String> out = new ArrayList<>();
        HostLauncher.reportAbandoned(LoadReport.empty(), out::add);

        String line = out.stream()
                .filter(item -> item.startsWith("abandoned-host "))
                .filter(item -> item.contains(HostLauncher.STATIC_MEMBER_PATCH_UNAVAILABLE))
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                        "静态成员补丁这条路没接，必须在「本次加载我们放弃了什么」里逐条出现: " + out));
        assertTrue(line.contains("subject=static-member-patch"), "主体必须写清是哪条路: " + line);
        assertTrue(line.contains("NoSuchMethodError"),
                "后果必须写成玩家/开发者能对上的形态，不能只说「未实现」: " + line);
        assertTrue(line.contains("attribution=" + HostBridge.ATTRIBUTION_OURS),
                "归因必须是我们没做到——这条缺口不是模组的问题: " + line);
    }

}
