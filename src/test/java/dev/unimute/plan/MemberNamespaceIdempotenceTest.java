package dev.unimute.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * P5 的三处误改名/失效回归：同单元重复事实、已带前缀的名字、存盘整份清理、裁定重复调用。
 *
 * <p>四条都来自主验收的一次真实跑（45 件单跑共用一份 store）：`from=krypton to=krypton$field_11651`
 * 是两侧同一个单元；`unimute$lithium$18d82641$…` 是前缀一层层套出来的；末次 store `entries: []`
 * 是后一件把前一件的裁定当陈旧删掉了。每条判据都配了「扰动后必须不成立」的对照。
 */
class MemberNamespaceIdempotenceTest {

    private static final String OWNER = "net/minecraft/class_2769";

    private static MemberAddition addition(String unitId, int rank, String name, String descriptor) {
        return new MemberAddition(unitId, unitId + ".jar", unitId + "@1.0.0#abcd", rank,
                new MemberKey(OWNER, name, descriptor, MemberKey.Kind.FIELD), "mixin#" + name, true);
    }

    @Test
    void twoFactsFromTheSameUnitAreNotAConflict() {
        MemberNamespacePlan.Decision decision = MemberNamespacePlan.decide("rules",
                List.of(addition("krypton", 0, "field_11651", "Ljava/util/Set;"),
                        addition("krypton", 0, "field_11651", "Ljava/util/Set;")), null);

        assertEquals(0, decision.renamed(),
                "两侧都是 krypton 时不算冲突：改成 krypton$field_11651 就是误改名");
        assertTrue(decision.ledger().isEmpty(), "没有改名就不该有改名台账：" + decision.ledger());
    }

    @Test
    void anAlreadyPrefixedNameIsNeverPrefixedAgain() {
        MemberNamespacePlan.Decision decision = MemberNamespacePlan.decide("rules",
                List.of(addition("lithium", 0, "lithium$foo", "()V"),
                        addition("sodium", 1, "lithium$foo", "()V")), null);

        assertEquals(0, decision.renamed(), "原名已带 `$`：再套一层不会更唯一，只会把字节逐层改坏");
        assertTrue(decision.risks().stream()
                        .anyMatch(line -> line.contains(PlanCodes.MEMBER_NAMESPACE_UNRESOLVABLE)),
                "不许静默放过：必须出不可解风险行交给人：" + decision.risks());
    }

    @Test
    void decidingTwiceOnTheSameFactsGivesTheSameRenames(@TempDir Path gameDir) {
        List<MemberAddition> facts = List.of(
                addition("a", 0, "foo", "()V"), addition("b", 1, "foo", "()V"));
        MemberKey key = new MemberKey(OWNER, "foo", "()V", MemberKey.Kind.FIELD);

        String first = MemberNamespacePlan.decide("rules", facts, gameDir).renames().get(key);
        String second = MemberNamespacePlan.decide("rules", facts, gameDir).renames().get(key);

        assertEquals("b$foo", first, "第一次裁定按排名改 b");
        assertEquals(first, second, "同一批事实重算必须给出同一个新名：缺口轮次会重复调裁定");
        assertTrue(Files.isRegularFile(gameDir.resolve(MemberNamespacePlan.STORE_RELATIVE)));
    }

    /**
     * 存盘写入路径的有效性证明：**一对真冲突必须落一条**。
     *
     * <p>没有这一条，真实跑里的 {@code entries: []} 就分不清是「本次无需改名」还是「写不进去」——
     * 上一次主验收最后只剩空表，正是这两个意思被混成了一个。
     */
    @Test
    void aRealConflictWritesExactlyOneStoredEntry(@TempDir Path gameDir) throws IOException {
        MemberNamespacePlan.decide("rules",
                List.of(addition("a", 0, "foo", "()V"), addition("b", 1, "foo", "()V")), gameDir);

        JsonNode root = new ObjectMapper().readTree(
                Files.readString(gameDir.resolve(MemberNamespacePlan.STORE_RELATIVE), StandardCharsets.UTF_8));

        assertEquals(MemberNamespacePlan.VERSION, root.path("version").asInt(), "版本行必须在");
        assertEquals(1, root.path("entries").size(),
                "一对真冲突必须落一条：空表只能是「本次无需改名」，不许是「写不进去」");
        JsonNode entry = root.path("entries").get(0);
        assertEquals(MemberNamespacePlan.KIND, entry.path("kind").asText(), "kind 要写明这是哪一类裁定");
        assertEquals("a", entry.path("chosen").asText(), "存的是保留原名的那一方");
        assertEquals("b$foo", entry.path("renamedTo").asText(), "以及给对方的新名");
    }

    @Test
    void aLaterRunDoesNotDeleteAnEarlierRunsDecision(@TempDir Path gameDir) {
        MemberNamespacePlan.decide("rules",
                List.of(addition("a", 0, "foo", "()V"), addition("b", 1, "foo", "()V")), gameDir);
        // 第二件制品自己跑一次：不同槽位、没有冲突。旧实现会在这一步把上一件的裁定当「陈旧」删掉。
        MemberNamespacePlan.decide("rules", List.of(addition("c", 0, "bar", "()V")), gameDir);

        MemberNamespacePlan.Decision again = MemberNamespacePlan.decide("rules",
                List.of(addition("a", 1, "foo", "()V"), addition("b", 0, "foo", "()V")), gameDir);

        assertTrue(again.ledger().stream().anyMatch(line -> line.contains("MEMBER_NAMESPACE_REUSED")),
                "上一件的裁定必须还在存盘里，否则玩家每次启动看到的行为都不一样：" + again.ledger());
        assertEquals("b$foo", again.renames().get(new MemberKey(OWNER, "foo", "()V", MemberKey.Kind.FIELD)),
                "沿用上次裁定：排名翻转也要改同一个人");
    }
}
