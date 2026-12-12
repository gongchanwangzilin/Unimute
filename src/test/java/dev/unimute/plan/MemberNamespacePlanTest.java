package dev.unimute.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * P5 的裁定：**默认不改名**；只有两个单元往同一个 owner 的同一个新成员上撞时才改一方。
 *
 * <p>每条判据都配「扰动后必须不成立」的对照——「比较/归一」类实现缺这一半，就等于从来没触发过。
 */
class MemberNamespacePlanTest {

    private static final String OWNER = "net/minecraft/class_310";

    private static MemberAddition addition(String unitId, int rank, String name, String descriptor) {
        return new MemberAddition(unitId, unitId + ".jar", unitId + "@1.0.0#aaaa", rank,
                new MemberKey(OWNER, name, descriptor, MemberKey.Kind.METHOD), "mixin#" + name, true);
    }

    @Test
    void noConflictRenamesNothing() {
        MemberNamespacePlan.Decision decision = MemberNamespacePlan.decide("rules",
                List.of(addition("a", 0, "helper", "()V"), addition("b", 1, "other", "()V")), null);

        assertEquals(0, decision.renamed(), "不同成员不构成冲突：一个名字都不许改");
        assertTrue(decision.ledger().isEmpty(), "没有改名就不该有改名台账：" + decision.ledger());
    }

    @Test
    void conflictRenamesTheLaterUnitOnly() {
        MemberNamespacePlan.Decision decision = MemberNamespacePlan.decide("rules",
                List.of(addition("a", 0, "foo", "()V"), addition("b", 1, "foo", "()V")), null);

        assertEquals(1, decision.renamed(), "同一 owner 同 name+desc：只改排序靠后的那一方");
        MemberKey key = new MemberKey(OWNER, "foo", "()V", MemberKey.Kind.METHOD);
        assertEquals("b$foo", decision.renames().get(key), "被改的是 rank 大的 b，新名带它自己的 modid 前缀");
        assertTrue(decision.ledger().get(0).contains("keep=a"),
                "台账必须写明谁保留了原名：" + decision.ledger());
    }

    @Test
    void swappingTheRankSwapsWhoIsRenamed() {
        MemberNamespacePlan.Decision forward = MemberNamespacePlan.decide("rules",
                List.of(addition("a", 0, "foo", "()V"), addition("b", 1, "foo", "()V")), null);
        MemberNamespacePlan.Decision reversed = MemberNamespacePlan.decide("rules",
                List.of(addition("a", 1, "foo", "()V"), addition("b", 0, "foo", "()V")), null);

        MemberKey key = new MemberKey(OWNER, "foo", "()V", MemberKey.Kind.METHOD);
        assertEquals("b$foo", forward.renames().get(key));
        assertEquals("a$foo", reversed.renames().get(key),
                "交换排名后必须换成另一方被改——否则判据吃的是入参顺序而不是排名");
    }

    @Test
    void differentDescriptorIsNotAConflict() {
        MemberNamespacePlan.Decision decision = MemberNamespacePlan.decide("rules",
                List.of(addition("a", 0, "foo", "()V"), addition("b", 1, "foo", "(I)V")), null);

        assertEquals(0, decision.renamed(), "重载不是冲突：只比名字会误杀正常模组");
    }

    @Test
    void decisionIsReusedAcrossRunsEvenWhenTheRankFlips(@TempDir Path gameDir) {
        MemberKey key = new MemberKey(OWNER, "foo", "()V", MemberKey.Kind.METHOD);
        MemberNamespacePlan.Decision first = MemberNamespacePlan.decide("rules",
                List.of(addition("a", 0, "foo", "()V"), addition("b", 1, "foo", "()V")), gameDir);
        assertEquals("b$foo", first.renames().get(key));
        assertTrue(Files.isRegularFile(gameDir.resolve(MemberNamespacePlan.STORE_RELATIVE)),
                "第一次裁定必须落盘：" + gameDir);

        // 第二次：排名反过来（玩家换了文件名/装了别的模组），但同一次冲突必须还改 b。
        MemberNamespacePlan.Decision second = MemberNamespacePlan.decide("rules",
                List.of(addition("a", 1, "foo", "()V"), addition("b", 0, "foo", "()V")), gameDir);

        assertEquals("b$foo", second.renames().get(key),
                "跨运行必须改同一个人：否则玩家会在两次启动里看到两种行为");
        assertTrue(second.ledger().stream().anyMatch(line -> line.contains("MEMBER_NAMESPACE_REUSED")),
                "沿用上次裁定必须留一行：" + second.ledger());
    }

    @Test
    void unimutePrefixIsDoubledSoAModCannotImpersonateUs() {
        // 名叫 unimute 的那一方是**后装载**的，所以它才是被改的一方。
        MemberNamespacePlan.Decision decision = MemberNamespacePlan.decide("rules",
                List.of(addition("other", 0, "foo", "()V"), addition("unimute", 1, "foo", "()V")), null);

        MemberKey key = new MemberKey(OWNER, "foo", "()V", MemberKey.Kind.METHOD);
        assertEquals("unimute$unimute$foo", decision.renames().get(key),
                "名叫 unimute 的模组不许把成员塞进我们的保留前缀下");
    }

    @Test
    void unrenamableParticipantBecomesARiskNotARename() {
        MemberAddition overridable = addition("a", 0, "foo", "()V");
        MemberAddition overriding = new MemberAddition("b", "b.jar", "b@1.0.0#bbbb", 1,
                new MemberKey(OWNER, "foo", "()V", MemberKey.Kind.METHOD), "mixin#foo（覆写父类型）", false);

        MemberNamespacePlan.Decision decision = MemberNamespacePlan.decide("rules",
                List.of(overridable, overriding), null);

        assertEquals(0, decision.renamed(), "覆写不许改名：改了就不再覆写了");
        assertTrue(decision.risks().stream().anyMatch(line -> line.contains(PlanCodes.MEMBER_NAMESPACE_UNRESOLVABLE)),
                "必须出不可解风险行，而不是静默放过：" + decision.risks());
    }

    @Test
    void threeWayCollisionKeepsExactlyOneOriginalName() {
        MemberNamespacePlan.Decision decision = MemberNamespacePlan.decide("rules",
                List.of(addition("a", 0, "foo", "()V"), addition("b", 1, "foo", "()V"),
                        addition("c", 2, "foo", "()V")), null);

        assertEquals(1, decision.renamed(),
                "同一 key 只有一条改名记录（按 key 去重），台账里要能看到两方被改");
        assertTrue(decision.ledger().size() >= 2, "三方相撞时后两方各一行：" + decision.ledger());
        assertFalse(decision.renames().containsValue("a$foo"), "保留原名的是 rank 最小的 a");
    }
}
