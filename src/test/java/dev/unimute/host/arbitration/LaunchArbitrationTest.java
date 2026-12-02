package dev.unimute.host.arbitration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.host.arbitration.LaunchChoiceModel;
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
 * 一次完整的启动前流程：第一次问、选完移文件、下次自动应用。
 *
 * <p>这是 L5/L6 真正调的那条路，所以用例必须走 {@link LaunchArbitration#prepare} 与
 * {@link LaunchArbitration#decide}，不许自己拼内部步骤去「证明」它能行。
 */
class LaunchArbitrationTest {

    @TempDir
    Path temp;

    private static final Instant T1 = Instant.parse("2026-12-01T05:06:07Z");
    private static final Instant T2 = Instant.parse("2026-12-01T05:06:08Z");

    /** 一件「已经在盘上」的制品，形状与产品路一致（产品路用 fromIr 造同一个记录，这里省掉一次真实转换）。 */
    private static ArbitrationArtifact artifactOnDisk(String fileName, Path path, String modId, String version) {
        return new ArbitrationArtifact(fileName, DisabledMods.sha256Of(path), false, Optional.of(path),
                List.of(new ArbitrationArtifact.Member(modId, version, List.of())));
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

    @Test
    void firstLaunchAsksThenNextLaunchAppliesTheStoredChoice() throws IOException {
        Path modsRoot = temp.resolve("mods");
        Files.createDirectories(modsRoot);
        Path sodium = modsRoot.resolve("sodium.jar");
        Path embeddium = modsRoot.resolve("embeddium.jar");
        Files.writeString(sodium, "sodium-bytes", StandardCharsets.UTF_8);
        Files.writeString(embeddium, "embeddium-bytes", StandardCharsets.UTF_8);

        List<ArbitrationArtifact> artifacts = List.of(
                artifactOnDisk("sodium.jar", sodium, "sodium", "0.5.13"),
                artifactOnDisk("embeddium.jar", embeddium, "embeddium", "0.3.31"));
        LaunchArbitration.Inputs inputs = inputs(modsRoot);

        LaunchArbitration.Prepared first = LaunchArbitration.prepare(inputs, artifacts, List.of(), T1);

        assertTrue(first.blocked(), "没选之前一律不装载");
        assertEquals(1, first.toAsk().size());
        assertTrue(first.result().observations().stream().anyMatch(row -> row.contains("domain-ledger-absent")),
                "缺账本要留痕（观测行）：" + first.result().observations());
        assertTrue(first.notes().stream().anyMatch(note -> note.startsWith("injection-surface-absent")),
                "缺注入面要留痕（数据行）：" + first.notes());
        assertTrue(LaunchArbitration.reportLines(first).stream().anyMatch(line -> line.startsWith("arbitration ask=1")));

        ArbitrationFinding finding = first.toAsk().get(0);
        LaunchChoiceModel screen = new LaunchChoiceModel(finding);
        int keepSodium = -1;
        for (int index = 0; index < screen.options().size(); index++) {
            if (screen.options().get(index).label().equals("Keep sodium")) {
                keepSodium = index;
            }
        }
        assertTrue(keepSodium >= 0, "选项里必须有「Keep sodium」：" + screen.options());
        screen.selectOption(keepSodium);
        ArbitrationDecision decision = screen.confirm();

        LaunchArbitration.Applied applied = LaunchArbitration.decide(
                inputs, finding, decision, "fp0", artifacts, T1);

        assertEquals(1, applied.outcome().movedCount());
        assertFalse(Files.exists(embeddium), "选 sodium 之后 embeddium 必须被移出 mods 根");
        assertTrue(Files.isRegularFile(sodium), "留下的那一件不许动");
        assertTrue(Files.isRegularFile(inputs.choicesFile()), "选择必须落盘");

        LaunchArbitration.Prepared second = LaunchArbitration.prepare(inputs, artifacts, List.of(), T2);

        assertFalse(second.blocked(), "命中已存选择就不再问");
        assertEquals(0, second.toAsk().size());
        assertEquals(1, second.applied().size());
        assertTrue(LaunchArbitration.reportLines(second).stream()
                        .anyMatch(line -> line.startsWith("note conflict-choice applied")),
                "自动应用必须打一行，玩家才知道这次少装了什么：" + LaunchArbitration.reportLines(second));
    }

    @Test
    void changedRulesAskAgainInsteadOfReusingTheOldChoice() throws IOException {
        Path modsRoot = temp.resolve("mods2");
        Files.createDirectories(modsRoot);
        Path sodium = modsRoot.resolve("sodium.jar");
        Path embeddium = modsRoot.resolve("embeddium.jar");
        Files.writeString(sodium, "s", StandardCharsets.UTF_8);
        Files.writeString(embeddium, "e", StandardCharsets.UTF_8);
        List<ArbitrationArtifact> artifacts = List.of(
                artifactOnDisk("sodium.jar", sodium, "sodium", "0.5.13"),
                artifactOnDisk("embeddium.jar", embeddium, "embeddium", "0.3.31"));
        LaunchArbitration.Inputs inputs = inputs(modsRoot);

        LaunchArbitration.Prepared first = LaunchArbitration.prepare(inputs, artifacts, List.of(), T1);
        LaunchChoiceModel screen = new LaunchChoiceModel(first.toAsk().get(0));
        screen.selectOption(screen.options().size() - 1);
        LaunchArbitration.decide(inputs, first.toAsk().get(0), screen.confirm(), "fp0", artifacts, T1);

        // 规则表变了：成员增删即指纹变
        Files.writeString(inputs.rules(), """
                {"families":[
                  {"family":"render-backend","kind":"conflict","exclusive":true,"severity":"CRITICAL","why":"w",
                   "members":[{"mod_id":"sodium"},{"mod_id":"embeddium"},{"mod_id":"magnesium"}]}
                ], "globalImpact":{"threshold":5,"severity":"CRITICAL"}}
                """, StandardCharsets.UTF_8);

        LaunchArbitration.Prepared second = LaunchArbitration.prepare(inputs, artifacts, List.of(), T2);

        assertEquals(1, second.toAsk().size(), "规则集变了就要重新问，否则旧选择会套到新成员上");
        assertEquals(0, second.applied().size());
    }

    @Test
    void restorePutsTheMovedJarBack() throws IOException {
        Path modsRoot = temp.resolve("mods3");
        Files.createDirectories(modsRoot);
        Path jar = modsRoot.resolve("embeddium.jar");
        Files.writeString(jar, "e", StandardCharsets.UTF_8);
        String sha = DisabledMods.sha256Of(jar);
        DisabledMods.disable(modsRoot, List.of(new DisabledMods.Request("embeddium.jar", sha, "test")), T1);

        int restored = LaunchArbitration.restore(modsRoot);

        assertEquals(1, restored);
        assertTrue(Files.isRegularFile(jar));
        assertEquals(sha, DisabledMods.sha256Of(jar));
        assertEquals(0, LaunchArbitration.restore(modsRoot), "没有可恢复的东西时返回 0，不抛也不假装");
    }
}
