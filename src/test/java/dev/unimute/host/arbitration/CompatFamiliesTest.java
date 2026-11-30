package dev.unimute.host.arbitration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 规则表：schema 按普查线程那份（{@code family/kind/exclusive/severity/members[{mod_id}]}）。
 *
 * <p>重点在 {@code kind} 是判据分界：{@code conflict} 才拦，{@code coexist-hint} 只提示，
 * {@code dependency} 一个结论都不出。把它读成 {@code exclusive} 的别名，
 * 就会把「iris 硬依赖 sodium」判成互斥——玩家会看到一句完全不成立的错。
 */
class CompatFamiliesTest {

    /** 仓库里那份真实规则表（普查线程产出的初始版本）。 */
    private static final Path REPO_RULES = Path.of("rules", "compat-families.json");

    @Test
    void realRulesTableSplitsThreeKinds() throws IOException {
        assertTrue(Files.isRegularFile(REPO_RULES), "规则表必须在仓库里：" + REPO_RULES.toAbsolutePath());
        CompatFamilies.Rules rules = CompatFamilies.load(REPO_RULES);

        assertEquals(List.of("globalImpact 段不在规则表里：按阈值 5 判（用户建议值），要改请改数据"), rules.problems(),
                "普查表没带 globalImpact 段，这一行必须显式出现——默认值不是我编的，是他给的建议值");
        assertEquals(9, rules.families().size(), "普查表是 9 族，少一族就是有人改了数据没改这里");

        CompatFamilies.Rule renderer = rules.families().stream()
                .filter(rule -> rule.family().equals("render-backend"))
                .findFirst()
                .orElseThrow();
        assertEquals(CompatFamilies.Kind.CONFLICT, renderer.kind());
        assertEquals(CompatFamilies.Severity.CRITICAL, renderer.severity());
        assertTrue(renderer.members().contains("sodium"));
        assertEquals(CompatFamilies.Action.ASK_ONE, renderer.action());

        CompatFamilies.Rule pairing = rules.families().stream()
                .filter(rule -> rule.family().equals("shader-backend-pairing"))
                .findFirst()
                .orElseThrow();
        assertEquals(CompatFamilies.Kind.DEPENDENCY, pairing.kind(),
                "iris→sodium 是依赖不是互斥：kind 读错就会出假的「二选一」");
        assertFalse(pairing.exclusive());

        CompatFamilies.Rule viewer = rules.families().stream()
                .filter(rule -> rule.family().equals("recipe-viewer"))
                .findFirst()
                .orElseThrow();
        assertEquals(CompatFamilies.Kind.COEXIST_HINT, viewer.kind());
        assertEquals(CompatFamilies.Action.WARN_ONLY, viewer.action());
    }

    @Test
    void fingerprintChangesWhenMembersChange() throws IOException {
        String twoMembers = """
                {"globalImpact":{"threshold":5,"severity":"CRITICAL"},"families":[
                  {"family":"render-backend","kind":"conflict","exclusive":true,"severity":"CRITICAL","why":"w",
                   "members":[{"mod_id":"sodium"},{"mod_id":"embeddium"}]}]}
                """;
        String threeMembers = """
                {"globalImpact":{"threshold":5,"severity":"CRITICAL"},"families":[
                  {"family":"render-backend","kind":"conflict","exclusive":true,"severity":"CRITICAL","why":"w",
                   "members":[{"mod_id":"sodium"},{"mod_id":"embeddium"},{"mod_id":"magnesium"}]}]}
                """;
        Path first = Files.createTempFile("families-a", ".json");
        Path second = Files.createTempFile("families-b", ".json");
        try {
            Files.writeString(first, twoMembers, StandardCharsets.UTF_8);
            Files.writeString(second, threeMembers, StandardCharsets.UTF_8);
            CompatFamilies.Rules before = CompatFamilies.load(first);
            CompatFamilies.Rules after = CompatFamilies.load(second);
            CompatFamilies.Rules again = CompatFamilies.load(first);

            assertEquals(before.fingerprint(), again.fingerprint(), "同一份表两次必须给同一指纹");
            assertNotEquals(before.fingerprint(), after.fingerprint(),
                    "成员变了指纹必须变，否则玩家上次的选择会套到不相干的人身上");
        } finally {
            Files.deleteIfExists(first);
            Files.deleteIfExists(second);
        }
    }

    @Test
    void missingTableIsAnObservationNotEmptyRules() {
        Path absent = Path.of("rules", "does-not-exist.json");
        CompatFamilies.Rules rules = CompatFamilies.load(absent);

        assertTrue(rules.families().isEmpty());
        assertTrue(rules.problems().stream().anyMatch(problem -> problem.startsWith("rules-absent")),
                "缺表必须留一行：没有判据不等于没有冲突");
        assertEquals("", rules.fingerprint());
    }

    @Test
    void conflictWithoutExclusiveIsRejected() throws IOException {
        String broken = """
                {"families":[{"family":"x","kind":"conflict","exclusive":false,
                  "severity":"CRITICAL","why":"w","members":[{"mod_id":"a"},{"mod_id":"b"}]}]}
                """;
        Path temp = Files.createTempFile("families-broken", ".json");
        try {
            Files.writeString(temp, broken, StandardCharsets.UTF_8);
            CompatFamilies.Rules rules = CompatFamilies.load(temp);
            assertTrue(rules.families().isEmpty(), "自相矛盾的族要被拒而不是被猜");
            assertTrue(rules.problems().stream().anyMatch(problem -> problem.contains("kind=conflict")),
                    "问题行要说清是哪一族、哪条自相矛盾：" + rules.problems());
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    @Test
    void ruleNeedsAtLeastOneMember() {
        assertThrows(IllegalArgumentException.class, () -> new CompatFamilies.Rule(
                "empty",
                CompatFamilies.Kind.COEXIST_HINT,
                "",
                false,
                CompatFamilies.Severity.WARNING,
                List.of(),
                "why",
                List.of(),
                List.of()));
    }
}
