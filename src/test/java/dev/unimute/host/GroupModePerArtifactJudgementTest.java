package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 组模式下一件制品的拒绝不许停整组：每件都要有判决行，被拒的只记它自己。
 *
 * <p>为什么这条必须有：45 件真实语料整组装载那次结果是 {@code 0/45}，状态分布 {@code NO-LINE: 44 / REFUSED: 1}
 * ——**44 件从来没被评估过**。唯一那条是某件制品的一个我们没实现的声明键，在第一件就到，聚合处直接整批结束。
 * 没有逐件判决就没有通过率，而通过率是最终口径。
 */
class GroupModePerArtifactJudgementTest {

    @Test
    void oneRefusedArtifactDoesNotStopTheOtherTwo(@TempDir Path directory) throws IOException {
        Path first = Files.copy(
                ModJarBuilder.minimalFabricMod(Files.createDirectories(directory.resolve("first"))),
                directory.resolve("a-first.jar"));
        Path broken = unreadableMetadataJar(directory.resolve("b-broken.jar"));
        Path third = Files.copy(
                ModJarBuilder.otherMod(Files.createDirectories(directory.resolve("third"))),
                directory.resolve("c-third.jar"));

        LoaderPipeline pipeline = new LoaderPipeline();
        LoaderPipeline.Stage stage = pipeline.convert(LoaderPipeline.ordered(List.of(first, broken, third)));

        assertInstanceOf(LoaderPipeline.Stage.Refused.class, stage,
                "中间那件被拒，整组判决仍是拒绝（退出码语义不变）: " + stage);

        List<LoaderPipeline.ArtifactOutcome> outcomes = pipeline.artifactOutcomes();
        assertEquals(3, outcomes.size(),
                "每件制品都要有一行判决，实际: " + outcomes.stream().map(LoaderPipeline.ArtifactOutcome::artifact).toList());

        assertEquals("a-first.jar", outcomes.get(0).artifact());
        assertFalse(outcomes.get(0).refused(), "第一件必须被评估且放行: " + outcomes.get(0));
        assertEquals("b-broken.jar", outcomes.get(1).artifact());
        assertTrue(outcomes.get(1).refused(), "中间那件必须被拒: " + outcomes.get(1));
        assertEquals("c-third.jar", outcomes.get(2).artifact());
        assertFalse(outcomes.get(2).refused(),
                "被拒制品之后的那件仍要被评估——整组停掉正是这条要防的形态: " + outcomes.get(2));
    }

    /** 没有任何加载器描述符的制品：转换阶段必拒，且拒的是它自己。 */
    private static Path unreadableMetadataJar(Path target) throws IOException {
        Files.createDirectories(target.getParent());
        return ModJarBuilder.write(
                target.getParent(), target.getFileName().toString(),
                Map.of("notes.txt", "没有 fabric.mod.json、没有 mods.toml".getBytes(StandardCharsets.UTF_8)));
    }
}
