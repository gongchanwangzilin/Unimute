package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.FailureKind;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.preflight.InjectionTargetRegistry;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 零制品的那次运行必须**计划零模组并继续**，不是拒绝自己；全部制品被拒时必须**带着记录**拒绝。
 *
 * <p>真实事故：云沙箱在 Linux 上跑空 mods 目录时，`LoaderPipeline#load` 因为 `survivors.isEmpty()`
 * 无条件返回 `Refused([], [])`，`HostLauncher` 把它读成「预检拒绝但没有给出拒绝记录」并判
 * `INTERNAL_DEFECT`——加载器把自己拒了，客户端根本没起。
 *
 * <p>判据只有一条：空制品集合**没有可拒的东西**，所以它不是拒绝。拒绝必须带码带证据，
 * 这条规则反过来同样成立——没有记录就不是拒绝。两个方向各有用例，两边唯一的变量都是**制品集合**。
 */
class LoaderPipelineZeroModsTest {

    /** 零模组不该解析任何注入目标：解析器被调用本身就说明空装载集合走错了路。 */
    private static final InjectionTargetRegistry NEVER_USED = (targetClass, member) -> {
        throw new IllegalStateException("这批制品不该走到注入目标解析: " + targetClass + "#" + member);
    };

    @Test
    void zeroArtifactsPlanZeroModsAndProceed() throws IOException {
        LoaderPipeline.Verdict verdict = new LoaderPipeline().load(List.of(), NEVER_USED);

        LoaderPipeline.Verdict.Planned planned = assertInstanceOf(
                LoaderPipeline.Verdict.Planned.class, verdict,
                () -> "空制品集合必须计划零模组并继续，实际 " + verdict);
        assertTrue(planned.modIds().isEmpty(), () -> "空装载集合的计划里不该有模组 id: " + planned.modIds());
        assertTrue(planned.mods().isEmpty(), () -> "空装载集合的计划里不该有模组: " + planned.mods());
    }

    /**
     * 全部制品被拒：与零制品唯一的差别是制品集合，结论必须从「计划零模组」翻成「带记录的拒绝」。
     *
     * <p>制品是 {@code fabric.mod.json} 缺必填的 {@code version}——描述符本身畸形，转换期就失败，
     * 轮不到预检，所以和上一条共用同一个「谁都不该调用」的注册器：唯一变量是制品集合。
     *
     * <p>这一条钉住的是反向判据：把 {@link LoaderPipeline.Verdict.Refused} 构造器里「空记录不可表示」
     * 那条不变量当成放行理由，坏模组就会变成「游戏照常启动、日志里什么都没有」——那正是「静默少算」。
     */
    @Test
    void allArtifactsRefusedStillRefuseWithTheirRecords(@TempDir Path directory) throws IOException {
        Path malformed = ModJarBuilder.fabricModMissingVersion(directory.resolve("mods"));

        LoaderPipeline.Verdict verdict = new LoaderPipeline().load(List.of(malformed), NEVER_USED);

        LoaderPipeline.Verdict.Refused refused = assertInstanceOf(
                LoaderPipeline.Verdict.Refused.class, verdict,
                () -> "全部制品被拒必须是带记录的拒绝，实际 " + verdict);
        assertTrue(!refused.refusals().isEmpty(),
                () -> "拒绝必须带码带证据：没有记录的拒绝说不出口，也不许存在: " + refused.refusals());
        LoadRefusal only = refused.refusals().get(0);
        assertEquals(FailureKind.MOD_DEFECT, only.kind(), () -> "畸形描述符是模组自身缺陷: " + only);
        // 码取自这条路径当前产出的原文（尚未收进 Refusals 常量表），不在这里发明新名字；
        // 判据是「记录点了名」，所以断言码本身，不许退化成「只要拒绝就行」。
        assertEquals("MOD_METADATA_MISSING_FIELD", only.code(), () -> "记录必须点名具体的码: " + only);
        assertTrue(only.detail().contains("version"), () -> "理由必须写出缺的是哪个字段: " + only);
    }
}
