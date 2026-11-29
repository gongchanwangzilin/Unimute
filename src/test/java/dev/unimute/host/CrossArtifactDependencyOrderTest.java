package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.preflight.InjectionTargetRegistry;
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
 * 跨制品依赖必须按**整个集合**判，不能按单件判：A 依赖 B、B 就在同一集合里只是排在后面。
 *
 * <p>为什么这条必须有：单件隔离会产生「A 缺 B」的假拒——A 自己的依赖在它自己身上当然找不到。
 * 这正是 {@code --each} 单装产生假缺的同一个机理，也是预检逐件化**不能**做成「每件单独判」的原因：
 * 先把全部制品的 modIds 与依赖声明收齐，再一次判，然后按 modId 归因。
 */
class CrossArtifactDependencyOrderTest {

    @Test
    void aModDependingOnALaterModInTheSameSetIsNotRefused(@TempDir Path directory) throws IOException {
        Path depending = fabricMod(directory, "a-depending.jar", "adep", """
                {"schemaVersion":1,"id":"adep","version":"1.0.0",
                 "entrypoints":{"main":["com.example.adep.Entry"]},
                 "depends":{"java":">=17","minecraft":"1.20.1","blib":">=1.0.0"}}
                """);
        Path depended = fabricMod(directory, "b-depended.jar", "blib", """
                {"schemaVersion":1,"id":"blib","version":"1.0.0",
                 "entrypoints":{"main":["com.example.blib.Entry"]},
                 "depends":{"java":">=17","minecraft":"1.20.1"}}
                """);

        LoaderPipeline pipeline = new LoaderPipeline();
        LoaderPipeline.Verdict verdict = pipeline.load(
                LoaderPipeline.ordered(List.of(depending, depended)),
                (targetClass, member) -> new InjectionTargetRegistry.Resolution.Resolved(
                        targetClass, member, targetClass));

        LoaderPipeline.Verdict planned = assertInstanceOf(LoaderPipeline.Verdict.Planned.class, verdict,
                "依赖方排在依赖前面也必须放行——依赖按整个集合判: " + verdict);
        assertTrue(((LoaderPipeline.Verdict.Planned) planned).modIds().contains("adep"),
                "依赖方必须在放行集合里: " + ((LoaderPipeline.Verdict.Planned) planned).modIds());
        for (LoaderPipeline.ArtifactOutcome outcome : pipeline.artifactOutcomes()) {
            assertTrue(!outcome.refused(), "这件制品不该被拒: " + outcome);
        }
    }

    private static Path fabricMod(Path directory, String fileName, String modId, String metadata) throws IOException {
        String entryClass = "com/example/" + modId + "/Entry.class";
        return ModJarBuilder.write(directory, fileName, Map.of(
                "fabric.mod.json", metadata.getBytes(StandardCharsets.UTF_8),
                entryClass, ModJarBuilder.classBytes("com.example." + modId + ".Entry")));
    }
}
