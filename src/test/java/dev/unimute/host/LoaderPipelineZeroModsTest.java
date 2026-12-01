package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.preflight.InjectionTargetRegistry;
import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 零制品的那次运行必须**计划零模组并继续**，不是拒绝自己。
 *
 * <p>真实事故：云沙箱在 Linux 上跑空 mods 目录时，`LoaderPipeline#load` 因为 `survivors.isEmpty()`
 * 无条件返回 `Refused([], [])`，`HostLauncher` 把它读成「预检拒绝但没有给出拒绝记录」并判
 * `INTERNAL_DEFECT`——加载器把自己拒了，客户端根本没起。
 *
 * <p>判据只有一条：空制品集合**没有可拒的东西**，所以它不是拒绝。拒绝必须带码带证据，
 * 这条规则反过来同样成立——没有记录就不是拒绝。
 */
class LoaderPipelineZeroModsTest {

    @Test
    void zeroArtifactsPlanZeroModsAndProceed() throws IOException {
        // 零模组不该解析任何注入目标：解析器被调用本身就说明空装载集合走错了路。
        InjectionTargetRegistry neverUsed = (targetClass, member) -> {
            throw new IllegalStateException("零模组不该解析注入目标: " + targetClass + "#" + member);
        };

        LoaderPipeline.Verdict verdict = new LoaderPipeline().load(List.of(), neverUsed);

        LoaderPipeline.Verdict.Planned planned = assertInstanceOf(
                LoaderPipeline.Verdict.Planned.class, verdict,
                () -> "空制品集合必须计划零模组并继续，实际 " + verdict);
        assertTrue(planned.modIds().isEmpty(), () -> "空装载集合的计划里不该有模组 id: " + planned.modIds());
        assertTrue(planned.mods().isEmpty(), () -> "空装载集合的计划里不该有模组: " + planned.mods());
    }
}
