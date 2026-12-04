package dev.unimute.failure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.report.Buckets;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * 归属只有一个来源：**产出点算出的 {@link Attribution}**；文案表里那一栏只做交叉校验。
 *
 * <p>这条用例钉三件事，每件都配一条正例——只写「会抛」的用例分不清「判据在起作用」与「什么都没做」：
 *
 * <ol>
 *   <li>{@link CodeLabels#require(String, Attribution)} 在产出点漏传 attribution 时抛；
 *       null 不是「没有归属」，是「我们漏了一处接线」；</li>
 *   <li>表值与产出点值不一致时抛，正文带两边的值与两边的分区——一个码两个答案时，
 *       读报表的人会按错的那一套去修；</li>
 *   <li>{@code owner} 为空的码不校验，但**空集合必须恰好等于白名单**：白名单是「按定义算不出归属」
 *       的登记处，多一条就是把「懒得填」写成「算不出」。</li>
 * </ol>
 *
 * <p>另加两条守卫：{@code zoneOf} 在六档 owner 上必须单射（两个 owner 落到同一个分区，等于报表把两件事
 * 记成一件事），{@link RefusalDetails#summarise} 在 items 为空时必须抛（空列表会让拒绝理由变成空话）。
 */
class CodeLabelRequireTest {

    private static final String HEADLINE =
            "存在 3 条既没有已登记的缺口码、也无法承载的声明，按 CLS-006 拒绝加载";

    /** 产出点算得出归属的那一档：完整证据（冲突见证带最小冲突集，两个来源互不相同）。 */
    private static final Attribution CONFLICT = new Attribution.ConflictWitness(
            List.of("moda.jar", "modb.jar"), Map.of("moda.jar", true, "modb.jar", true));

    /** 产出点算出来的归属与表里那一栏不同：这条讲的是加载器自身的不变量。 */
    private static final Attribution LOADER_INTERNAL =
            new Attribution.LoaderInternal("host", "宿主不变量被破坏", true);

    /** 一条完整的单制品归因。 */
    private static final Attribution SINGLE_MOD = new Attribution.SingleModArtifact(
            "examplemod.jar", "必需依赖不存在", List.of("fabric.mod.json#/depends/othermod"));

    @Test
    void missingAttributionIsRefusedInsteadOfGuessed() {
        IllegalArgumentException thrown = assertThrows(
                IllegalArgumentException.class,
                () -> CodeLabels.require(Refusals.REGISTRY_DUPLICATE, null),
                "产出点漏传 attribution 时不许猜归属");
        assertTrue(
                thrown.getMessage().contains(Refusals.REGISTRY_DUPLICATE)
                        && thrown.getMessage().contains("attribution"),
                "抛点要说清是哪个码、缺的是 attribution: " + thrown.getMessage());
    }

    @Test
    void mismatchedAttributionIsRefusedWithBothValues() {
        IllegalArgumentException thrown = assertThrows(
                IllegalArgumentException.class,
                () -> CodeLabels.require(Refusals.REGISTRY_DUPLICATE, LOADER_INTERNAL),
                "表里写 MOD_CONFLICT、产出点算出 LOADER_DEBT 时必须抛，不许以调用方为准静默通过");
        String message = thrown.getMessage();
        assertTrue(
                message.contains("MOD_CONFLICT") && message.contains("LOADER_DEFECT"),
                "正文要写出两个值（表值 + 产出点值）: " + message);
        assertTrue(
                message.contains(Buckets.Zone.CONFLICT.name()) && message.contains(Buckets.Zone.OUR_DEFECT.name()),
                "正文还要写出两边各自落哪个分区，否则读的人不知道该按哪一套修: " + message);
    }

    @Test
    void consistentAttributionPasses() {
        CodeLabels.Label label = CodeLabels.require(Refusals.REGISTRY_DUPLICATE, CONFLICT);
        assertEquals(
                Optional.of(CodeLabels.Owner.MOD_CONFLICT),
                label.owner(),
                "唯一变量是分类条件：同一码换成一致的 attribution，必须不抛并返回同一条标签");
    }

    /** 空 owner 的集合恰等于白名单——用集合相等断言，不用条数（条数相等会放过换一批）。 */
    @Test
    void emptyOwnerSetIsExactlyTheAllowlist() {
        Set<String> emptyOwners = new LinkedHashSet<>();
        for (String code : CodeLabels.all()) {
            if (CodeLabels.require(code).owner().isEmpty()) {
                emptyOwners.add(code);
            }
        }
        assertEquals(
                Set.of(Refusals.DEPENDENCY_UNRESOLVABLE),
                emptyOwners,
                "owner 为空只允许「按定义在两档之间落」的那一条；多一条就是把算不出的归属洗成空");
    }

    @Test
    void emptyOwnerIsNotCrossCheckedButStillSpeaksBothTiers() {
        CodeLabels.Label label = CodeLabels.require(Refusals.DEPENDENCY_UNRESOLVABLE, SINGLE_MOD);
        assertTrue(label.owner().isEmpty(), "这一档按定义算不出归属");
        assertTrue(
                label.fix().contains("算我们这边") && label.fix().contains("算模组那边"),
                "空 owner 不校验，但文案必须自己把两档写出来，否则玩家不知道这一条算谁的: " + label.fix());
        assertTrue(
                label.fix().contains("DependencyGraph.java:626") && label.fix().contains("DependencyGraph.java:651"),
                "两档必须各带一个真实路径，读者才能自己复核: " + label.fix());
        // 这个码三档都可能量产（OUR_DEFECT / OUR_DEBT / MOD_DEFECT），所以指路必须三种形状都合规：
        // 我方两类要「debt= + 无需改动」（债）或「无需改动 + 报告」（缺陷），模组侧要有一个具体动作。
        for (String token : List.of("debt=", "无需改动", "报告", "换成")) {
            assertTrue(
                    label.fix().contains(token),
                    "指路缺「" + token + "」——这个码会落到三档之一，缺哪个形状那一档的拒绝行就不合规: " + label.fix());
        }
        assertThrows(
                IllegalArgumentException.class,
                () -> CodeLabels.require(Refusals.DEPENDENCY_UNRESOLVABLE, null),
                "空 owner 不等于可以不传 attribution：漏传永远是接线错");
    }

    /**
     * {@code ownerOf} 对非 null 的 attribution 是全函数：三条证据形态各有归属，残余原因归我方债。
     *
     * <p>这条钉的是 {@link CodeLabels#require(String, Attribution)} 里「算不出归属就抛」那一支的性质：
     * 它在今天**是守卫而不是判决路径**——{@code ownerOf} 不会返回空，所以那一支不可达。
     * 留着它是为了 ownerOf 将来放宽成三态时不会静默通过；但这不是一条「分过类」的判据，
     * 报告里按守卫记，不按能力记。
     */
    @Test
    void ownerOfIsTotalForEveryAttributionShape() {
        for (Attribution attribution : List.of(CONFLICT, LOADER_INTERNAL, SINGLE_MOD)) {
            assertTrue(
                    FailureClassifier.ownerOf(attribution).isPresent(),
                    "非 null 的 attribution 必须算得出归属: " + attribution.kind());
        }
        assertEquals(Optional.of(CodeLabels.Owner.MOD_CONFLICT), FailureClassifier.ownerOf(CONFLICT));
        assertEquals(Optional.of(CodeLabels.Owner.LOADER_DEFECT), FailureClassifier.ownerOf(LOADER_INTERNAL));
        assertEquals(Optional.of(CodeLabels.Owner.MOD_DEFECT), FailureClassifier.ownerOf(SINGLE_MOD));
    }

    /** 六档 owner 到分区的映射必须单射：两个 owner 落同一分区，报表就把两件事记成一件事。 */
    @Test
    void zoneOfIsInjectiveOverEveryOwner() {
        Set<Buckets.Zone> zones = new LinkedHashSet<>();
        for (CodeLabels.Owner owner : CodeLabels.Owner.values()) {
            Buckets.Zone zone = Buckets.zoneOf(owner);
            assertTrue(zones.add(zone), "两档 owner 落到了同一个分区: " + owner + " → " + zone + "，已有 " + zones);
            assertTrue(
                    zone != Buckets.Zone.UNCLASSIFIED,
                    "已登记的 owner 不许落 UNCLASSIFIED——那一档是「我们还没归类」的出口: " + owner);
        }
        assertEquals(
                CodeLabels.Owner.values().length,
                zones.size(),
                "六档 owner 必须落到六个互异分区（单射）；少一档说明有 owner 没表态");
    }

    /** 码串入口保留：崩溃页手里只有码，不许二次崩，owner 为空时落 UNCLASSIFIED 但 registered 仍是 true。 */
    @Test
    void codeStringEntryStaysUsableWhenOwnerIsEmpty() {
        Buckets.Placement placement = Buckets.place(Refusals.DEPENDENCY_UNRESOLVABLE);
        assertEquals(Buckets.Zone.UNCLASSIFIED, placement.zone(), "只有码时算不出归属，只能落未归类");
        assertTrue(placement.registered(), "有登记·有文案·有指路这件事不因算不出归属而抹掉");
        CodeLabels.Label label = CodeLabels.require(Refusals.DEPENDENCY_UNRESOLVABLE);
        assertEquals(label.player(), placement.sentence(), "人话必须仍是本表那一句");
        assertTrue(
                placement.fix().endsWith("两档：素材不全=我方债、六档真落空=模组"),
                "指路末尾必须把两档原样写给读者: " + placement.fix());
        assertEquals(label.clause(), placement.clause());

        Buckets.Placement unknown = Buckets.place("SOMETHING_ELSE");
        assertEquals(Buckets.Zone.UNCLASSIFIED, unknown.zone(), "两张表都没有时不许猜成我们的或模组的");
        assertTrue(!unknown.registered(), "没有登记就是没有登记，不许报成有文案");
    }

    /**
     * 归属入口：同一个码**按产出点的证据形态**落三档——这是空 owner 那一条存在的理由。
     *
     * <p>三档都在同一条码上，唯一变量是 attribution：
     *
     * <ul>
     *   <li>{@code LoaderInternal(reproducible=true)}：我们的判据前提不成立 → {@code LOADER_DEFECT}；</li>
     *   <li>{@code LoaderInternal(reproducible=false)}：连复现都证不出 → 残余原因 → {@code LOADER_DEBT}；</li>
     *   <li>{@code SingleModArtifact}（证据完整）：缺陷在制品内部 → {@code MOD_DEFECT}。</li>
     * </ul>
     *
     * <p>三种结论共用一条玩家文案——文案讲的是「可能我们没看清，也可能包里真的缺」，不替产出点下结论。
     */
    @Test
    void refusalEntryLandsInItsZoneFromTheProductionPointEvidence() {
        LoadRefusal invisible = new LoadRefusal(
                Refusals.DEPENDENCY_UNRESOLVABLE,
                "examplemod -> othermod",
                "CLS-006",
                "这次交上来的素材被判成不全：夹带清单按外层制品记键、嵌套载荷自己不在键里，所以「找不到」不能当作「它没带」",
                new Attribution.LoaderInternal(
                        "depend/DependencyGraph", "依赖求值必须看全六档：同加载器、制品自带、跨加载器、垫片", true),
                false);
        LoadRefusal unproven = new LoadRefusal(
                Refusals.DEPENDENCY_UNRESOLVABLE,
                "examplemod -> othermod",
                "CLS-006",
                "这一次连「任何一件制品都能复现」都还没证出来，所以按我方债记，不按模组缺陷记",
                new Attribution.LoaderInternal(
                        "depend/DependencyGraph", "依赖求值必须看全六档：同加载器、制品自带、跨加载器、垫片", false),
                false);
        LoadRefusal unresolvable = new LoadRefusal(
                Refusals.DEPENDENCY_UNRESOLVABLE,
                "examplemod -> othermod",
                "CLS-006",
                "六档来源全部查过，都没有 othermod；依赖确实缺失，属于制品声明与实际打包不符",
                SINGLE_MOD,
                false);

        Buckets.Placement ourDefectSide = Buckets.place(invisible);
        Buckets.Placement debtSide = Buckets.place(unproven);
        Buckets.Placement modSide = Buckets.place(unresolvable);
        assertEquals(Buckets.Zone.OUR_DEFECT, ourDefectSide.zone(), "判据前提不成立 = 我们这边（缺陷，不是债）");
        assertEquals(Buckets.Zone.OUR_DEBT, debtSide.zone(), "复现都证不出 = 我们的债");
        assertEquals(Buckets.Zone.MOD_DEFECT, modSide.zone(), "六档真落空 = 模组缺陷");
        assertEquals(debtSide.sentence(), modSide.sentence(), "同一个码的玩家文案只有一句，两档不各写一份");
        assertEquals(ourDefectSide.sentence(), modSide.sentence(), "三档共用同一条文案：文案不替产出点下结论");
    }

    /**
     * 空 owner 的码在三种归属下都必须能渲染出四段齐全的一行。
     *
     * <p>这是这条码存在两档的直接后果：指路要同时满足「我方债 / 我方缺陷 / 模组缺陷」三种形状，
     * 少一种，那一档的拒绝行就会在我们真去渲染时抛。
     */
    @Test
    void emptyOwnerRendersUnderEveryTier() {
        List<Attribution> shapes = List.of(
                LOADER_INTERNAL,
                new Attribution.LoaderInternal("depend/DependencyGraph", "六档没看全时找不到不等于不带", false),
                SINGLE_MOD);
        String fix = CodeLabels.require(Refusals.DEPENDENCY_UNRESOLVABLE).fix();
        for (Attribution attribution : shapes) {
            String text = RefusalLine.format(
                    new RefusalLine.Record(
                            "REFUSED examplemod.jar",
                            Refusals.DEPENDENCY_UNRESOLVABLE,
                            "CLS-006",
                            "examplemod -> othermod",
                            "六档来源（同加载器 / 制品自带 / 跨加载器 / 垫片）逐条查过，条目数 0；索引 sha=abc123",
                            fix),
                    attribution);
            assertTrue(
                    text.contains("玩家: ") && text.contains("证据: ") && text.contains("指路: "),
                    "四段缺一段: " + attribution.kind() + " → " + text);
            assertTrue(
                    text.contains(Refusals.DEPENDENCY_UNRESOLVABLE),
                    "行头要带码: " + text);
        }
    }

    /** 空 items 不许排版：空列表会让拒绝理由变成一句空话，而那在报表里与「没有拒绝」长得一样。 */
    @Test
    void summariseRefusesEmptyItems() {
        IllegalArgumentException thrown = assertThrows(
                IllegalArgumentException.class,
                () -> RefusalDetails.summarise(HEADLINE, List.of()),
                "没有明细就不该走多重拒绝排版");
        assertTrue(thrown.getMessage().contains("明细"), "抛点要说清缺的是明细: " + thrown.getMessage());
        LoadRefusal item = new LoadRefusal(
                Refusals.UNMAPPED_DECLARATIONS,
                "examplemod",
                "CLS-006",
                "这个模组有一些声明我们还没能承接；游戏可以继续，那几项声明不会生效。",
                new Attribution.SingleModArtifact(
                        "examplemod.jar", "声明未承载", List.of("fabric.mod.json#/mixins")),
                false);
        String text = RefusalDetails.summarise(
                HEADLINE,
                List.of(new RefusalDetails.Item(
                        item.code(), "mixins", "fabric.mod.json#/mixins", "混入了对象形式与字符串形式")));
        assertTrue(text.contains(Refusals.UNMAPPED_DECLARATIONS), "正例：一条明细要能排版出来: " + text);
        assertTrue(text.contains("fabric.json") || text.contains("fabric.mod.json"), text);
    }
}
