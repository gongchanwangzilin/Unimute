package dev.unimute.host.arbitration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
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
 * 选择的持久化：指纹绑什么、坏文件怎么处理、下次能不能自动应用。
 *
 * <p>自动应用的代价是玩家不再看见界面，所以只允许「完全相同」的现场自动应用——
 * 指纹里必须同时有身份、规则集与重叠面三样。
 */
class ArbitrationChoicesTest {

    @TempDir
    Path temp;

    private static ArbitrationFinding finding(String fingerprint) {
        return new ArbitrationFinding(
                ArbitrationFinding.Kind.FAMILY_EXCLUSIVE,
                CompatFamilies.Severity.CRITICAL,
                "render-backend",
                "what",
                "why",
                List.of("evidence"),
                "remedy",
                dev.unimute.failure.AttributionTable.Debt.MOD_CONFLICT,
                List.of(
                        new ArbitrationFinding.Side("a", "sodium", List.of("sodium"), List.of("sodium.jar"),
                                DependencyClosure.dependents(List.of("sodium"), List.of())),
                        new ArbitrationFinding.Side("b", "embeddium", List.of("embeddium"), List.of("embeddium.jar"),
                                DependencyClosure.dependents(List.of("embeddium"), List.of()))),
                ArbitrationFinding.Options.CHOOSE_ONE,
                fingerprint);
    }

    @Test
    void missingFileIsAnEmptyChoiceSetNotAnError() {
        ArbitrationChoices.Loaded loaded = ArbitrationChoices.load(temp.resolve("nope.json"));

        assertTrue(loaded.choices().isEmpty());
        assertTrue(loaded.problems().isEmpty(), "文件不在是正常形态，不是问题");
    }

    @Test
    void recordThenReloadFindsTheChoice() throws IOException {
        Path file = temp.resolve("config").resolve("unimute").resolve(ArbitrationChoices.class.getSimpleName() + ".json");
        ArbitrationChoices.Choice choice = new ArbitrationChoices.Choice(
                "abc123", "FAMILY_EXCLUSIVE", "render-backend", "a", "Keep sodium", "fp0",
                Instant.parse("2026-12-01T00:00:00Z").toString(), List.of("embeddium.jar"));

        ArbitrationChoices.record(file, choice);
        ArbitrationChoices.Loaded loaded = ArbitrationChoices.load(file);

        assertTrue(loaded.problems().isEmpty(), loaded.problems().toString());
        assertEquals(1, loaded.choices().size());
        assertEquals(Optional.of(choice.fingerprint()), loaded.find("abc123").map(ArbitrationChoices.Choice::fingerprint));
        assertTrue(loaded.find("other").isEmpty());
        assertTrue(Files.isRegularFile(file));
        assertFalse(Files.exists(file.resolveSibling(file.getFileName() + ".tmp")), "临时文件不许留下");
    }

    @Test
    void recordingTheSameFingerprintReplacesInsteadOfAppending() throws IOException {
        Path file = temp.resolve("choices.json");
        ArbitrationChoices.Choice first = new ArbitrationChoices.Choice(
                "abc123", "FAMILY_EXCLUSIVE", "render-backend", "a", "Keep sodium", "fp0", "t1", List.of("embeddium.jar"));
        ArbitrationChoices.Choice second = new ArbitrationChoices.Choice(
                "abc123", "FAMILY_EXCLUSIVE", "render-backend", "b", "Keep embeddium", "fp0", "t2", List.of("sodium.jar"));

        ArbitrationChoices.record(file, first);
        ArbitrationChoices.record(file, second);

        ArbitrationChoices.Loaded loaded = ArbitrationChoices.load(file);
        assertEquals(1, loaded.choices().size(), "同指纹只保留一条，否则文件会无限长");
        assertEquals("b", loaded.choices().get(0).chose());
    }

    @Test
    void corruptFileThrowsWithARepairInstruction() throws IOException {
        Path file = temp.resolve("choices.json");
        Files.writeString(file, "{ this is not json", StandardCharsets.UTF_8);

        IllegalStateException rejected =
                org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                        () -> ArbitrationChoices.load(file));

        assertTrue(rejected.getMessage().contains(file.toString()), "要说清是哪个文件：" + rejected.getMessage());
        assertTrue(rejected.getMessage().contains("删掉"), "要给玩家一条能执行的修法：" + rejected.getMessage());
    }

    @Test
    void unknownVersionIsReportedAndIgnored() throws IOException {
        Path file = temp.resolve("choices.json");
        Files.writeString(file, "{\"version\": 99, \"choices\": []}", StandardCharsets.UTF_8);

        ArbitrationChoices.Loaded loaded = ArbitrationChoices.load(file);

        assertTrue(loaded.choices().isEmpty());
        assertTrue(loaded.problems().stream().anyMatch(problem -> problem.startsWith("choices-unknown-version")),
                loaded.problems().toString());
    }

    @Test
    void fingerprintSensitivity() {
        String base = ArbitrationChoices.fingerprintOf(
                ArbitrationFinding.Kind.FAMILY_EXCLUSIVE, "render-backend", "fp0", List.of("sodium@1#aaaa", "embeddium@1#bbbb"), "");
        String reordered = ArbitrationChoices.fingerprintOf(
                ArbitrationFinding.Kind.FAMILY_EXCLUSIVE, "render-backend", "fp0", List.of("embeddium@1#bbbb", "sodium@1#aaaa"), "");
        String newRules = ArbitrationChoices.fingerprintOf(
                ArbitrationFinding.Kind.FAMILY_EXCLUSIVE, "render-backend", "fp1", List.of("sodium@1#aaaa", "embeddium@1#bbbb"), "");
        String newOverlap = ArbitrationChoices.fingerprintOf(
                ArbitrationFinding.Kind.FAMILY_EXCLUSIVE, "render-backend", "fp0", List.of("sodium@1#aaaa", "embeddium@1#bbbb"), "cc");

        assertEquals(base, reordered, "身份集合与顺序无关");
        assertNotEquals(base, newRules, "规则集变了就不能沿用旧选择");
        assertNotEquals(base, newOverlap, "重叠面变了就不能沿用旧选择");
        assertEquals(16, base.length());
        assertEquals("", ArbitrationChoices.overlapFingerprint(List.of()), "没有重叠面时是空串，不是空集的哈希");
    }

    @Test
    void decideCapturesTheChosenSideAndDisabledSet() {
        ArbitrationFinding finding = finding("fp123");
        ArbitrationChoices.Choice choice = ArbitrationChoices.decide(
                finding, "a", "Keep sodium", finding.disabledIfKeeping("a"), Instant.parse("2026-12-01T01:02:03Z"));

        assertEquals("fp123", choice.fingerprint());
        assertEquals("FAMILY_EXCLUSIVE", choice.kind());
        assertEquals("render-backend", choice.subject());
        assertEquals("a", choice.chose());
        assertEquals(List.of("embeddium.jar"), choice.disabledArtifacts());
        assertEquals("2026-12-01T01:02:03Z", choice.decidedAt());
    }
}
