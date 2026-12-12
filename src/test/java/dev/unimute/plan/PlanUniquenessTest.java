package dev.unimute.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.Attribution;
import dev.unimute.failure.CodeLabels;
import dev.unimute.failure.RefusalTally;
import dev.unimute.failure.Refusals;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * 计划期唯一性：字节相同只留一份、同注册 id 两份声明按计划期缺陷拒绝。
 *
 * <p>两档各自正反两面都在这里：该合的合了、该拒的拒了；另有一条钉住「拒绝记录真的落在
 * {@code LOADER_DEFECT} 桶里」——那正是这两个码登记时唯一的理由，桶错了等于码白登记。
 */
class PlanUniquenessTest {

    private static final String ARTIFACT = "dual.jar";

    @Test
    void byteIdenticalCodeKeepsOneOwnerAndSaysWhoSharesIt() {
        PlanUniqueness.Applied applied = assertInstanceOf(
                PlanUniqueness.Applied.class,
                PlanUniqueness.apply(
                        ARTIFACT,
                        List.of(unit("fabric", Map.of("com/example/Common", digestOf("same-bytes"))),
                                unit("forge", Map.of("com/example/Common", digestOf("same-bytes")))),
                        List.of()));

        assertEquals(List.of("fabric"), applied.survivors(), "一份字节只留一个主人，主人取单元标识字典序最小的");
        assertEquals(List.of("com/example/Common"), applied.owners().get("fabric"));
        assertTrue(
                applied.ledger().stream().anyMatch(line -> line.startsWith(PlanUniqueness.LEDGER_SAME_BYTES)
                        && line.contains("as=forge") && line.contains("owner=fabric")),
                () -> "台账必须说清「与哪一份同字节」: " + applied.ledger());
        assertTrue(
                applied.ledger().stream().anyMatch(line -> line.contains("unit=forge") && line.contains("as=fabric")),
                () -> "逐单元也要有一句整份同字节的话: " + applied.ledger());
    }

    /**
     * 三份描述符同一个 jar（yacl 的真实形态）：A2 展开 3 个单元，A3 的字节归一之后**代码只剩 1 份**。
     *
     * <p>这是可复算对照里「代码份数」那一半：{@code survivors} 只有一个，另外两个单元的整份代码各自有一行
     * {@code SAME_BYTES unit=… as=…}。API 份数不在本类（注入等价那一档由 A4 产出），所以本类不编那个数。
     */
    @Test
    void threeDeclarationsOfOneJarCollapseToOneCodeCopy() {
        Map<String, String> shared = Map.of(
                "com/example/Common", digestOf("common"),
                "com/example/Platform", digestOf("platform"));
        PlanUniqueness.Applied applied = assertInstanceOf(
                PlanUniqueness.Applied.class,
                PlanUniqueness.apply(
                        ARTIFACT,
                        List.of(unit("FABRIC#fabric.mod.json#/", shared),
                                unit("FORGE#META-INF/mods.toml#/mods/0", shared),
                                unit("NEOFORGE#META-INF/neoforge.mods.toml#/mods/0", shared)),
                        List.of()));

        assertEquals(1, applied.survivors().size(), () -> "三份声明同一批字节，代码只留一份: " + applied.survivors());
        assertEquals("FABRIC#fabric.mod.json#/", applied.survivors().get(0), "主人取单元标识字典序最小的");
        long unitLines = applied.ledger().stream()
                .filter(line -> line.startsWith(PlanUniqueness.LEDGER_SAME_BYTES) && line.contains("unit="))
                .count();
        assertEquals(2, unitLines, () -> "另外两个单元各一行「与谁同字节」: " + applied.ledger());
    }

    /**
     * 证伪用例（项目经理点名必须有）：**人为扰动其中一个单元的类字节，`SAME_BYTES` 必须不出现**。
     *
     * <p>扰动的是 forge 那个单元点名的同一个类（`com/example/Common`）的字节——类名相同、内容差一个字符，
     * 摘要就不同。没有这条，归一可能只是同源自比（同一个事实拿去比它自己），那样永远「相等」。
     */
    @Test
    void perturbingOneUnitsBytesPreventsTheMerge() {
        Map<String, String> fabricSide = Map.of("com/example/Common", digestOf("class bytes A"));
        Map<String, String> perturbed = Map.of("com/example/Common", digestOf("class bytes A "));
        PlanUniqueness.Applied applied = assertInstanceOf(
                PlanUniqueness.Applied.class,
                PlanUniqueness.apply(
                        ARTIFACT,
                        List.of(unit("fabric", fabricSide), unit("forge", perturbed)),
                        List.of()));

        assertEquals(List.of("fabric", "forge"), applied.survivors(), "字节不同就必须都留下");
        assertTrue(
                applied.ledger().stream().noneMatch(line -> line.startsWith(PlanUniqueness.LEDGER_SAME_BYTES)),
                () -> "扰动过字节之后不许再写「同字节」: " + applied.ledger());
    }

    /** 一份声明一个类都没点名（纯资源/桩）：没有可比的代码事实，不许拿空摘要去和别人「相等」。 */
    @Test
    void aDeclarationWithoutNamedClassesIsNotTreatedAsEqualToAnother() {
        PlanUniqueness.Applied applied = assertInstanceOf(
                PlanUniqueness.Applied.class,
                PlanUniqueness.apply(
                        ARTIFACT,
                        List.of(unit("fabric", Map.of()), unit("forge", Map.of())),
                        List.of()));

        assertEquals(List.of("fabric", "forge"), applied.survivors(), "空事实表的两份声明不许互相合并");
        assertTrue(
                applied.ledger().stream().noneMatch(line -> line.startsWith(PlanUniqueness.LEDGER_SAME_BYTES)),
                () -> "没比过的事不许写成同字节: " + applied.ledger());
        assertEquals(
                2,
                applied.ledger().stream().filter(line -> line.startsWith(PlanUniqueness.LEDGER_NO_UNIT_CODE)).count(),
                () -> "两份都要留一行「没有可比的代码事实」: " + applied.ledger());
    }

    @Test
    void differentBytesKeepBothOwners() {
        PlanUniqueness.Applied applied = assertInstanceOf(
                PlanUniqueness.Applied.class,
                PlanUniqueness.apply(
                        ARTIFACT,
                        List.of(unit("fabric", Map.of("com/example/Common", digestOf("fabric-bytes"))),
                                unit("forge", Map.of("com/example/Common", digestOf("forge-bytes")))),
                        List.of()));

        assertEquals(List.of("fabric", "forge"), applied.survivors(), "字节不同的两个单元都留下");
        assertTrue(
                applied.ledger().stream().noneMatch(line -> line.startsWith(PlanUniqueness.LEDGER_SAME_BYTES)),
                () -> "没有同字节就不许打同字节的行: " + applied.ledger());
    }

    @Test
    void sameRegistrationIdFromTwoUnitsIsRefusedAsLoaderDefect() {
        PlanUniqueness.Refused refused = assertInstanceOf(
                PlanUniqueness.Refused.class,
                PlanUniqueness.apply(
                        ARTIFACT,
                        List.of(unit("fabric", Map.of("com/example/Common", digestOf("same-bytes"))),
                                unit("forge", Map.of("com/example/Common", digestOf("same-bytes")))),
                        List.of(fact("fabric", "minecraft:block", "example:ruby", "fabric.mod.json#/entrypoints"),
                                fact("forge", "minecraft:block", "example:ruby", "mods.toml#/mods/0"))));

        assertEquals(Refusals.PLAN_REGISTRATION_ID_TWICE, refused.refusal().code());
        String detail = refused.refusal().detail();
        assertTrue(detail.contains("example:ruby"), detail);
        assertTrue(detail.contains("fabric") && detail.contains("forge"), () -> "两份来源都要点名: " + detail);
        assertInstanceOf(Attribution.LoaderInternal.class, refused.refusal().attribution(),
                "这条拒绝的归因必须是加载器自身，不是模组");
        assertEquals(RefusalTally.Bucket.LOADER_DEFECT, RefusalTally.bucketOf(refused.refusal()),
                "桶必须是 LOADER_DEFECT：码登记时唯一的理由就是它，落默认桶等于没登记");
        assertEquals(CodeLabels.Owner.LOADER_DEFECT, CodeLabels.require(Refusals.PLAN_REGISTRATION_ID_TWICE).owner(),
                "玩家文案的归属也必须是加载器一侧");
    }

    @Test
    void differentRegistrationIdsCoexist() {
        PlanUniqueness.Applied applied = assertInstanceOf(
                PlanUniqueness.Applied.class,
                PlanUniqueness.apply(
                        ARTIFACT,
                        List.of(unit("fabric", Map.of("com/example/Common", digestOf("same-bytes"))),
                                unit("forge", Map.of("com/example/Common", digestOf("same-bytes")))),
                        List.of(fact("fabric", "minecraft:block", "example:ruby", "fabric.mod.json#/entrypoints"),
                                fact("forge", "minecraft:item", "example:gear", "mods.toml#/mods/0"))));

        assertEquals(
                new TreeSet<>(List.of("minecraft:block#example:ruby", "minecraft:item#example:gear")),
                new TreeSet<>(applied.idOwners().keySet()));
        assertEquals("fabric", applied.idOwners().get("minecraft:block#example:ruby"));
        assertEquals("forge", applied.idOwners().get("minecraft:item#example:gear"));
        assertFalse(applied.ledger().isEmpty(), "每个注册项都要有一行台账");
    }

    @Test
    void ledgerIsIndependentOfInputOrder() {
        List<UnitCode> units = List.of(
                unit("forge", Map.of("com/example/Common", digestOf("same-bytes"), "com/example/ForgeOnly", digestOf("f"))),
                unit("fabric", Map.of("com/example/Common", digestOf("same-bytes"), "com/example/FabricOnly", digestOf("a"))));
        List<RegistrationFact> facts = List.of(
                fact("fabric", "minecraft:item", "example:a", "fabric#x"),
                fact("forge", "minecraft:block", "example:b", "forge#y"));

        PlanUniqueness.Applied first = assertInstanceOf(
                PlanUniqueness.Applied.class, PlanUniqueness.apply(ARTIFACT, units, facts));
        List<UnitCode> reversed = new ArrayList<>(units);
        java.util.Collections.reverse(reversed);
        List<RegistrationFact> reversedFacts = new ArrayList<>(facts);
        java.util.Collections.reverse(reversedFacts);
        PlanUniqueness.Applied second = assertInstanceOf(
                PlanUniqueness.Applied.class, PlanUniqueness.apply(ARTIFACT, reversed, reversedFacts));

        assertEquals(first.ledger(), second.ledger(), "台账与输入顺序无关");
        assertEquals(first.owners(), second.owners());
        assertEquals(first.idOwners(), second.idOwners());
    }

    // ---- 夹具 ----

    private static UnitCode unit(String unitId, Map<String, String> classes) {
        return new UnitCode(unitId, classes);
    }

    private static RegistrationFact fact(String unitId, String registry, String id, String source) {
        return new RegistrationFact(unitId, registry, id, source);
    }

    private static String digestOf(String text) {
        return UnitCode.digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}
