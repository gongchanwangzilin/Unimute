package dev.unimute.host.arbitration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 选择文件里的两个清单：{@code disabledArtifacts}（文件名，给玩家去目录里找）与
 * {@code disabledModIds}（这些文件在仲裁那一刻声明过的 modId，给计划阶段判「Y 的必需依赖被禁了」）。
 *
 * <p>为什么两个都要：被禁的件已经不在装载集合里，计划阶段没有「文件名 → modId」的映射，
 * 只记文件名的话那份判据只能永远吃空集。对应关系只在写盘那一刻手里有，所以写入方要么写全、要么抛。
 */
class ArbitrationChoicesDisabledModIdsTest {

    @TempDir
    Path temp;

    private static final Instant T1 = Instant.parse("2026-12-01T05:06:07Z");

    @Test
    void newFormatRoundTripsBothLists() throws IOException {
        Path file = temp.resolve("config").resolve("unimute").resolve("conflict-choices.json");
        ArbitrationChoices.Choice choice = new ArbitrationChoices.Choice(
                "abc123", "FAMILY_EXCLUSIVE", "render-backend", "a", "Keep sodium", "fp0",
                "2026-12-01T00:00:00Z", List.of("embeddium.jar"), List.of("embeddium"));

        ArbitrationChoices.record(file, choice);
        ArbitrationChoices.Loaded loaded = ArbitrationChoices.load(file);

        assertTrue(loaded.problems().isEmpty(), "新格式不该有任何问题行：" + loaded.problems());
        assertEquals(1, loaded.choices().size());
        ArbitrationChoices.Choice readBack = loaded.choices().get(0);
        assertEquals(List.of("embeddium.jar"), readBack.disabledArtifacts());
        assertEquals(List.of("embeddium"), readBack.disabledModIds(), "modId 一栏必须原样往返");
        assertEquals(choice, readBack);
    }

    @Test
    void legacyRowWithoutDisabledModIdsReadsAsEmptySetWithANote() throws IOException {
        Path file = temp.resolve("choices.json");
        // 本版本之前写的那份形态：只有 disabled（文件名），没有 disabledModIds。
        Files.writeString(file, """
                {"version": 1, "choices": [
                  {"fingerprint": "abc123", "kind": "FAMILY_EXCLUSIVE", "subject": "render-backend",
                   "chose": "a", "label": "Keep sodium", "rulesFingerprint": "fp0",
                   "decidedAt": "2026-12-01T00:00:00Z", "disabled": ["embeddium.jar"]}
                ]}
                """, StandardCharsets.UTF_8);

        ArbitrationChoices.Loaded loaded = ArbitrationChoices.load(file);

        assertEquals(1, loaded.choices().size(), "旧格式照样读得出来，不许整份丢掉");
        ArbitrationChoices.Choice readBack = loaded.choices().get(0);
        assertEquals(List.of("embeddium.jar"), readBack.disabledArtifacts());
        assertTrue(readBack.disabledModIds().isEmpty(), "缺这一栏按空集，不猜、不编");
        assertTrue(loaded.problems().stream()
                        .anyMatch(problem -> problem.startsWith("choices note disabledModIds 缺（本版本新增），本次按空集")),
                "缺席要留痕，而且要能对上「这是旧文件」：" + loaded.problems());
        assertTrue(loaded.problems().stream().anyMatch(problem -> problem.contains(file.toString())),
                "留痕要能指回是哪个文件：" + loaded.problems());
    }

    @Test
    void recordedChoiceCarriesTheDisabledArtifactsDeclaredModIds() throws IOException {
        Path modsRoot = temp.resolve("mods");
        Files.createDirectories(modsRoot);
        Path sodium = modsRoot.resolve("sodium.jar");
        Path embeddium = modsRoot.resolve("embeddium.jar");
        Files.writeString(sodium, "sodium-bytes", StandardCharsets.UTF_8);
        Files.writeString(embeddium, "embeddium-bytes", StandardCharsets.UTF_8);
        List<ArbitrationArtifact> artifacts = List.of(
                ArbitrationArtifact.ofFile("sodium.jar", DisabledMods.sha256Of(sodium), Optional.of(sodium),
                        List.of("sodium"), "0.5.13"),
                ArbitrationArtifact.ofFile("embeddium.jar", DisabledMods.sha256Of(embeddium), Optional.of(embeddium),
                        List.of("embeddium"), "0.3.31"));
        LaunchArbitration.Inputs inputs = inputs(modsRoot);

        LaunchArbitration.Prepared prepared = LaunchArbitration.prepare(inputs, artifacts, List.of(), T1);
        assertTrue(prepared.blocked(), "没选之前一律不装载");
        ArbitrationFinding finding = prepared.toAsk().get(0);
        ArbitrationDecision decision = keepSodium(finding);

        LaunchArbitration.decide(inputs, finding, decision, "fp0", artifacts, T1);

        ArbitrationChoices.Loaded stored = ArbitrationChoices.load(inputs.choicesFile());
        ArbitrationChoices.Choice recorded = stored.find(decision.fingerprint()).orElseThrow();
        assertEquals(List.of("embeddium.jar"), recorded.disabledArtifacts());
        assertEquals(List.of("embeddium"), recorded.disabledModIds(),
                "写盘那一刻手里有 members()，被禁那件声明的 modId 必须一起落盘：" + stored.problems());
    }

    @Test
    void decideThrowsInsteadOfRecordingADisabledArtifactWithNoModId() throws IOException {
        Path modsRoot = temp.resolve("mods");
        Files.createDirectories(modsRoot);
        Path sodium = modsRoot.resolve("sodium.jar");
        Path embeddium = modsRoot.resolve("embeddium.jar");
        Files.writeString(sodium, "sodium-bytes", StandardCharsets.UTF_8);
        Files.writeString(embeddium, "embeddium-bytes", StandardCharsets.UTF_8);
        ArbitrationArtifact sodiumOnly = ArbitrationArtifact.ofFile(
                "sodium.jar", DisabledMods.sha256Of(sodium), Optional.of(sodium), List.of("sodium"), "0.5.13");
        ArbitrationArtifact both = ArbitrationArtifact.ofFile(
                "embeddium.jar", DisabledMods.sha256Of(embeddium), Optional.of(embeddium), List.of("embeddium"), "0.3.31");
        LaunchArbitration.Inputs inputs = inputs(modsRoot);

        LaunchArbitration.Prepared prepared = LaunchArbitration.prepare(
                inputs, List.of(sodiumOnly, both), List.of(), T1);
        ArbitrationFinding finding = prepared.toAsk().get(0);
        ArbitrationDecision decision = keepSodium(finding);

        // 仲裁这一发的制品表里没有被禁的那件：对应关系取不到，只可能是我们自己的归属逻辑算错。
        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> LaunchArbitration.decide(inputs, finding, decision, "fp0", List.of(sodiumOnly), T1));

        assertTrue(thrown.getMessage().contains("embeddium.jar"), "要点名是哪一件：" + thrown.getMessage());
        assertTrue(thrown.getMessage().contains("modId"), "要说清缺的是什么：" + thrown.getMessage());
        assertFalse(Files.exists(inputs.choicesFile()), "抛在写盘之前：不许留下一份缺这一栏的记录");
    }

    private static ArbitrationDecision keepSodium(ArbitrationFinding finding) {
        LaunchChoiceModel screen = new LaunchChoiceModel(finding);
        int keepSodium = -1;
        for (int index = 0; index < screen.options().size(); index++) {
            if (screen.options().get(index).label().equals("Keep sodium")) {
                keepSodium = index;
            }
        }
        assertTrue(keepSodium >= 0, "选项里必须有「Keep sodium」：" + screen.options());
        screen.selectOption(keepSodium);
        return screen.confirm();
    }

    private LaunchArbitration.Inputs inputs(Path modsRoot) throws IOException {
        Path rules = temp.resolve("rules/compat-families.json");
        Files.createDirectories(rules.getParent());
        Files.writeString(rules, """
                {"families":[
                  {"family":"render-backend","kind":"conflict","exclusive":true,"severity":"CRITICAL","why":"w",
                   "members":[{"mod_id":"sodium"},{"mod_id":"embeddium"}]}
                ], "globalImpact":{"threshold":5,"severity":"CRITICAL"}}
                """, StandardCharsets.UTF_8);
        Path scope = temp.resolve("rules/overlap-scope.json");
        Files.writeString(scope, "{\"excluded_package_prefixes\":[\"org/spongepowered/asm/\"]}", StandardCharsets.UTF_8);
        return new LaunchArbitration.Inputs(
                modsRoot,
                rules,
                scope,
                temp.resolve("no-such-surface-dir"),
                temp.resolve("contracts/domain-ledgers.json"),
                temp.resolve("config/unimute").resolve(LaunchArbitration.CHOICES_FILE));
    }
}
