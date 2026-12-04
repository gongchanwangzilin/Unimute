package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 「凭什么算实质化」必须到得了摘要：等级是字段，不是散文。
 *
 * <p>防的是一个已经发生过的 bug：`notes.decisions` 在 `chosen()` 的单候选分支被整批丢掉，
 * 而最常见的形态恰好就是单候选（只有一份描述符被实质化）——于是证据等级（E1/E3）从这条链上线那天起
 * 就没到过摘要，「为什么这件被当成桩」只能靠人回头读代码。
 *
 * <p>夹具就是真实形态：Fabric 描述符实质化 + 一份带占位标记的 NeoForge toml（包装渠道），
 * 于是「实质化候选」恰好一个，走的就是那条单候选分支。
 */
class LoaderClaimsEvidenceLineTest {

    private static final String MOD_CLASS = "com.example.probe.ExampleMod";

    @Test
    void singleSubstantiatedCandidateStillEmitsTheStructuredEvidenceLine(@TempDir Path directory) throws IOException {
        List<String> notes = chosenNotes(directory);
        String line = notes.stream()
                .filter(note -> note.startsWith("CLASSIFY_EVIDENCE"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("单候选也必须有这一行：" + notes));
        assertTrue(line.contains("Level=E"), "等级必须是字段，且不许为空：" + line);
        assertTrue(line.contains("format=fabric"), "要写明胜出的格式（描述符原文的标签）：" + line);
        assertTrue(line.contains("decisive=SUBSTANTIATED"), "胜出的判定要明说是实质化：" + line);
        assertTrue(line.contains("losers="), "输家那一栏必须在，没有也要写 <none>：" + line);
    }

    @Test
    void loserIsNamedNotJustCounted(@TempDir Path directory) throws IOException {
        List<String> notes = chosenNotes(directory);
        String line = notes.stream()
                .filter(note -> note.startsWith("CLASSIFY_EVIDENCE"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("必须有这一行：" + notes));
        assertTrue(
                line.contains("losers=") && line.contains("neoforge"),
                "输家要带名字与描述符，只说「赢了」答不出「谁输了」：" + line);
    }

    private static List<String> chosenNotes(Path directory) throws IOException {
        Path jar = ModJarBuilder.neoForge("probe-1.0.0.jar", PLACEHOLDER_TOML)
                .entry(FABRIC_DESCRIPTOR, FABRIC_METADATA)
                .modClass(MOD_CLASS, "probe", true)
                .write(directory);
        LoaderClaims.Selection selection = LoaderClaims.select(SourceJar.open(jar));
        return assertInstanceOf(LoaderClaims.Chosen.class, selection, selection.toString()).notes();
    }

    private static final String FABRIC_DESCRIPTOR = "fabric.mod.json";

    private static final String FABRIC_METADATA = """
            {
              "schemaVersion": 1,
              "id": "probe",
              "version": "1.0.0",
              "entrypoints": {"main": ["com.example.probe.ExampleMod"]}
            }
            """;

    private static final String PLACEHOLDER_TOML = """
            modLoader="javafml"
            loaderVersion="[47.1,48)"
            license="MIT"

            [[mods]]
            modId="probe"
            version="1.0.0"
            displayName="probe"
            description="probe"

            [properties]
            connector:placeholder = true
            """;
}
