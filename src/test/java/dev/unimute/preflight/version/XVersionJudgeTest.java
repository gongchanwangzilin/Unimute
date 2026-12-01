package dev.unimute.preflight.version;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.preflight.version.CompatibilityJudge.Judgement;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 判定流水线的用例：三个结局各一条正向用例，外加「唯一变量是制品」那一对与「版本是数据」那一条。
 *
 * <p>每一条的断言都落在**结论码**上，而不是落在日志文本上：码是可聚合的，文本不是。
 *
 * <p>三条口径（与 {@code handoffs/version-table-consumer-contract.md} 对齐）：
 *
 * <ol>
 *   <li>「只调新增 API」与「修改既有 API」这一对，用的表、版本、命名空间完全相同——唯一的变量是制品。
 *       如果判据是常量，这两条会给出同一个结论，这条用例就会红；</li>
 *   <li>「版本是数据」由同一件制品打两张表证明：1.20.1 表里存在的成员，在 1.21.1 表里被删掉，
 *       结论于是从「只调存在的」翻成「调了不存在的」，而代码一行没变；</li>
 *   <li>视野不足不许出否定结论：包前缀没覆盖 → 未证；类只收了名字 → 未证。两种都要与「不存在」分开。</li>
 * </ol>
 */
class XVersionJudgeTest {

    private static final String HOST = "net/minecraft/class_310";
    private static final String PRESENT_METHOD = "method_1550";
    private static final String PRESENT_FIELD = "field_1724";
    private static final Path STUB = Path.of("src/test/resources/version-tables/stub");

    @TempDir
    Path temp;

    private Judgement judge(Path jar, String version, String judgementId) throws IOException {
        SymbolTable table = VersionTables.load(STUB).table(version, "intermediary").table();
        List<Judgement> judgements = new CompatibilityJudge(table).judge(ArtifactScan.scan(jar));
        return judgements.stream()
                .filter(judgement -> judgement.id().equals(judgementId))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("判定 " + judgementId + " 不存在"));
    }

    private Path jarOf(String fileName, FixtureJars.Spec spec) throws IOException {
        return FixtureJars.jar(temp.resolve("jars"), fileName, Map.of(spec.name(), spec.bytes()));
    }

    private Path callsOnlyJar(String className) throws IOException {
        return jarOf("calls-only.jar", FixtureJars.spec(className)
                .call("run", new FixtureJars.Call(HOST, PRESENT_METHOD, "()V")));
    }

    @Test
    void callsOnlyExistingApiIsExistingOnly() throws IOException {
        Judgement calls = judge(callsOnlyJar("com/example/Calls"), "1.20.1", CompatibilityJudge.JUDGEMENT_CALLS);
        assertEquals(XVersionCodes.CALLS_EXISTING_ONLY, calls.verdict());
        assertEquals(List.of(), calls.findings());
        assertTrue(calls.view().checked() > 0, "至少核过一条引用，否则结论只是「没看」");
        assertEquals(0, calls.view().uncovered());
    }

    @Test
    void absentMemberIsReportedWithEvidence() throws IOException {
        Path jar = jarOf("absent-member.jar", FixtureJars.spec("com/example/Calls")
                .call("run", new FixtureJars.Call(HOST, "method_7777", "()V")));
        Judgement calls = judge(jar, "1.20.1", CompatibilityJudge.JUDGEMENT_CALLS);
        assertEquals(XVersionCodes.CALLS_ABSENT_SYMBOL, calls.verdict());
        assertEquals(XVersionCodes.CALL_MEMBER_ABSENT, calls.findings().get(0).code());
        assertTrue(calls.findings().get(0).evidence().contains("class_310"),
                "证据行要点名哪个类哪个成员：" + calls.findings().get(0).evidence());
    }

    @Test
    void absentClassIsReportedAsClassNotMember() throws IOException {
        Path jar = jarOf("absent-class.jar", FixtureJars.spec("com/example/Calls")
                .superName("net/minecraft/class_DEAD"));
        Judgement calls = judge(jar, "1.20.1", CompatibilityJudge.JUDGEMENT_CALLS);
        assertEquals(XVersionCodes.CALLS_ABSENT_SYMBOL, calls.verdict());
        assertEquals(XVersionCodes.CALL_CLASS_ABSENT, calls.findings().get(0).code());
    }

    @Test
    void arrayOperandIsRecordedAsItsElementClassNotAsADescriptor() throws IOException {
        Path jar = jarOf("multi-array.jar", FixtureJars.spec("com/example/Calls")
                .multiArray("allocate", "net/minecraft/class_DEAD"));

        Judgement calls = judge(jar, "1.20.1", CompatibilityJudge.JUDGEMENT_CALLS);

        assertEquals(XVersionCodes.CALLS_ABSENT_SYMBOL, calls.verdict());
        assertEquals(1, calls.findings().size());
        assertEquals(XVersionCodes.CALL_CLASS_ABSENT, calls.findings().get(0).code());
        assertEquals("net/minecraft/class_DEAD", calls.findings().get(0).symbol());
        for (CompatibilityJudge.Finding finding : calls.findings()) {
            assertFalse(finding.symbol().startsWith("["),
                    "数组描述符进了符号栏：" + finding.symbol());
        }
    }

    @Test
    void modificationTurnsOnlyOnTheArtifact() throws IOException {
        Path plain = callsOnlyJar("com/example/Plain");
        Path overrider = jarOf("overrider.jar", FixtureJars.spec("com/example/Plain")
                .superName(HOST)
                .override(PRESENT_METHOD, "()V")
                .call("run", new FixtureJars.Call(HOST, PRESENT_METHOD, "()V")));

        Judgement plainCalls = judge(plain, "1.20.1", CompatibilityJudge.JUDGEMENT_CALLS);
        Judgement overriderCalls = judge(overrider, "1.20.1", CompatibilityJudge.JUDGEMENT_CALLS);
        Judgement plainModifies = judge(plain, "1.20.1", CompatibilityJudge.JUDGEMENT_MODIFIES);
        Judgement overriderModifies = judge(overrider, "1.20.1", CompatibilityJudge.JUDGEMENT_MODIFIES);

        assertEquals(XVersionCodes.CALLS_EXISTING_ONLY, plainCalls.verdict());
        assertEquals(plainCalls.verdict(), overriderCalls.verdict(), "调用面在两个制品上完全相同");
        assertEquals(XVersionCodes.NO_HOST_MODIFICATION, plainModifies.verdict());
        assertEquals(XVersionCodes.MODIFIES_HOST_API, overriderModifies.verdict());
        assertEquals(XVersionCodes.OVERRIDES_HOST_METHOD, overriderModifies.findings().get(0).code());
        assertNotEquals(plainModifies.verdict(), overriderModifies.verdict(),
                "判据若与制品无关，这两条会给出同一个结论");
    }

    @Test
    void mixinInjectionIsHostModification() throws IOException {
        Path jar = jarOf("mixin.jar", FixtureJars.spec("com/example/Mixin")
                .mixins(HOST)
                .inject("hook", PRESENT_METHOD + "()V"));
        Judgement modifies = judge(jar, "1.20.1", CompatibilityJudge.JUDGEMENT_MODIFIES);
        assertEquals(XVersionCodes.MODIFIES_HOST_API, modifies.verdict());
        assertEquals(XVersionCodes.MIXIN_MODIFIES_HOST, modifies.findings().get(0).code());
        Judgement targets = judge(jar, "1.20.1", CompatibilityJudge.JUDGEMENT_TARGETS);
        assertEquals(XVersionCodes.NO_ABSENT_TARGET, targets.verdict());
    }

    @Test
    void mixinTargetClassAbsentIsTouchingSomethingNotThere() throws IOException {
        Path jar = jarOf("ghost.jar", FixtureJars.spec("com/example/Ghost")
                .mixins("net/minecraft/class_DEAD")
                .inject("hook", PRESENT_METHOD + "()V"));
        Judgement targets = judge(jar, "1.20.1", CompatibilityJudge.JUDGEMENT_TARGETS);
        assertEquals(XVersionCodes.TOUCHES_ABSENT_TARGET, targets.verdict());
        assertEquals(XVersionCodes.TARGET_CLASS_ABSENT, targets.findings().get(0).code());
        Judgement modifies = judge(jar, "1.20.1", CompatibilityJudge.JUDGEMENT_MODIFIES);
        assertEquals(XVersionCodes.NO_HOST_MODIFICATION, modifies.verdict(),
                "目标类不存在时不算「修改了既有 API」——它什么也没改到");
    }

    @Test
    void shadowMemberAbsentIsReported() throws IOException {
        Path jar = jarOf("shadow.jar", FixtureJars.spec("com/example/Shadowed")
                .mixins(HOST)
                .shadowField("field_9999", "I"));
        Judgement targets = judge(jar, "1.20.1", CompatibilityJudge.JUDGEMENT_TARGETS);
        assertEquals(XVersionCodes.TOUCHES_ABSENT_TARGET, targets.verdict());
        assertEquals(XVersionCodes.TARGET_MEMBER_ABSENT, targets.findings().get(0).code());
    }

    @Test
    void sameArtifactTwoVersionsIsDecidedByData() throws IOException {
        Path jar = callsOnlyJar("com/example/Calls");
        Judgement onOld = judge(jar, "1.20.1", CompatibilityJudge.JUDGEMENT_CALLS);
        Judgement onNew = judge(jar, "1.21.1", CompatibilityJudge.JUDGEMENT_CALLS);
        assertEquals(XVersionCodes.CALLS_EXISTING_ONLY, onOld.verdict());
        assertEquals(XVersionCodes.CALLS_ABSENT_SYMBOL, onNew.verdict(),
                "1.21.1 的表里没有这个方法；同一件制品、同一段代码，结论由表决定");
        assertEquals(XVersionCodes.CALL_MEMBER_ABSENT, onNew.findings().get(0).code());
    }

    @Test
    void uncoveredPrefixNeverBlamesTheArtifact() throws IOException {
        Path tables = temp.resolve("tables-uncovered");
        TestTables.single(tables, "1.20.1", List.of(TestTables.Row.type(HOST)), "net/minecraft/");
        Path jar = jarOf("uncovered.jar", FixtureJars.spec("com/example/Calls")
                .call("run", new FixtureJars.Call("com/other/Thing", "doIt", "()V")));
        SymbolTable table = VersionTables.load(tables).table("1.20.1", "intermediary").table();
        Judgement calls = new CompatibilityJudge(table).judge(ArtifactScan.scan(jar)).get(0);
        assertEquals(XVersionCodes.UNPROVEN, calls.verdict());
        assertEquals(List.of(), calls.findings());
        assertTrue(calls.view().uncovered() > 0);
        assertEquals(ViewCoverage.Completeness.INCOMPLETE, calls.view().completeness());
    }

    @Test
    void namesOnlyClassIsUncheckedNotAbsent() throws IOException {
        Path jar = jarOf("names-only.jar", FixtureJars.spec("com/example/Calls")
                .call("run", new FixtureJars.Call("com/example/lib/Named", "doIt", "()V")));
        Judgement calls = judge(jar, "1.20.1", CompatibilityJudge.JUDGEMENT_CALLS);
        assertEquals(XVersionCodes.UNPROVEN, calls.verdict());
        assertEquals(List.of(), calls.findings(), "只收了类名的类不许产出「成员不存在」");
        assertTrue(calls.view().unchecked() > 0);
        assertTrue(calls.view().reasons().stream().anyMatch(reason -> reason.contains("只收了类名")),
                "原因要写出为什么未核：" + calls.view().reasons());
    }

    /**
     * 半肯定：核过的都在，但还有引用没核到——这时不许印「它调用的东西都在」。
     *
     * <p>这一对的唯一变量是**多了一条没覆盖的引用**：上面 {@link #callsOnlyExistingApiIsExistingOnly}
     * 的全部引用都在表里（{@code view=COMPLETE}），这里多调一个只收了类名的库类（{@code view=INCOMPLETE}）。
     * 若判据只看「有没有找到不存在的引用」，两条会给同一个结论，这条用例就红。
     */
    @Test
    void halfCheckedCallsIsNotAnAffirmativeClaim() throws IOException {
        Path jar = jarOf("half-checked.jar", FixtureJars.spec("com/example/Half")
                .call("run", new FixtureJars.Call(HOST, PRESENT_METHOD, "()V"))
                .call("alsoRun", new FixtureJars.Call("com/example/lib/Named", "doIt", "()V")));
        Judgement calls = judge(jar, "1.20.1", CompatibilityJudge.JUDGEMENT_CALLS);
        assertEquals(XVersionCodes.CALLS_NO_ABSENT_UNPROVEN, calls.verdict());
        assertEquals(List.of(), calls.findings(), "没有否定证据：未证不等于不存在");
        assertTrue(calls.view().checked() > 0, "确实核过东西，所以不是空判");
        assertTrue(calls.view().unchecked() > 0, "至少要有一条没核到的引用");
        assertFalse(calls.decisive(), "未证的结论不能当结论用");
    }

    @Test
    void namesOnlyHierarchyLeavesModificationUnproven() throws IOException {
        Path jar = FixtureJars.jar(temp.resolve("jars"), "half-modifies.jar", Map.of(
                "com/example/Plain", FixtureJars.spec("com/example/Plain")
                        .superName(HOST).override("custom", "()V").bytes(),
                "com/example/OnNamed", FixtureJars.spec("com/example/OnNamed")
                        .superName("com/example/lib/Named").override("doIt", "()V").bytes()));
        Judgement modifies = judge(jar, "1.20.1", CompatibilityJudge.JUDGEMENT_MODIFIES);
        assertEquals(XVersionCodes.NO_MODIFICATION_UNPROVEN, modifies.verdict(),
                "继承链上有没索引的类，「没改」就只是没看见");
        assertEquals(List.of(), modifies.findings());
        assertTrue(modifies.view().unchecked() > 0);
        assertEquals(ViewCoverage.Completeness.INCOMPLETE, modifies.view().completeness());
    }

    @Test
    void targetMembersThatWereNotIndexedLeaveTheTargetsVerdictUnproven() throws IOException {
        Path jar = jarOf("half-targets.jar", FixtureJars.spec("com/example/NamedMixin")
                .mixins(HOST)
                .inject("hook", PRESENT_METHOD + "()V")
                .inject("alsoHook", "Lcom/example/lib/Named;doIt()V"));
        Judgement targets = judge(jar, "1.20.1", CompatibilityJudge.JUDGEMENT_TARGETS);
        assertEquals(XVersionCodes.TARGETS_NO_ABSENT_UNPROVEN, targets.verdict());
        assertEquals(List.of(), targets.findings());
        assertTrue(targets.view().checked() > 0, "目标类核过");
        assertTrue(targets.view().unchecked() > 0, "目标成员没核到");
    }

    /**
     * 台账不许把「看过一部分」记成肯定结论：这条断言是「半肯定永远不会被通过率读成干净通过」的落地点。
     *
     * <p>正反两件一起测：同一个不完整视野，挂 `XV_CALLS_EXISTING_ONLY` 必须抛，挂
     * `XV_CALLS_NO_ABSENT_UNPROVEN` 必须写得进去——只测抛，分不清「判据在拦」还是「构造器在拦一切」。
     */
    @Test
    void aLedgerCannotRecordAnAffirmativeVerdictOnPartialView() throws IOException {
        SymbolTable table = VersionTables.load(STUB).table("1.20.1", "intermediary").table();
        ViewCoverage partial = new ViewCoverage(909, 0, 637, List.of("包前缀不在表的覆盖范围内: it/unimi/dsi/fastutil/"));
        CompatibilityJudge.Judgement lying = new CompatibilityJudge.Judgement(
                CompatibilityJudge.JUDGEMENT_CALLS, XVersionCodes.CALLS_EXISTING_ONLY, partial, List.of(), Map.of());
        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> new XVersionReport("artifact.jar", "0000000000000000000000000000000000000000000000000000000000000000",
                        "1.20.1", "intermediary", table.identity(), table.coverage(), Map.of(), List.of(lying), 0));
        assertTrue(thrown.getMessage().contains("没核完"), thrown.getMessage());

        CompatibilityJudge.Judgement honest = new CompatibilityJudge.Judgement(
                CompatibilityJudge.JUDGEMENT_CALLS, XVersionCodes.CALLS_NO_ABSENT_UNPROVEN, partial, List.of(), Map.of());
        XVersionReport accepted = new XVersionReport(
                "artifact.jar", "0000000000000000000000000000000000000000000000000000000000000000",
                "1.20.1", "intermediary", table.identity(), table.coverage(), Map.of(), List.of(honest), 0);
        assertEquals(XVersionCodes.CALLS_NO_ABSENT_UNPROVEN, accepted.judgements().get(0).verdict());
        assertFalse(accepted.judgements().get(0).decisive());
    }

    /**
     * 没有父子链的表：继承来的成员查不到，只能记「未核」，不许记「模组引用了一个不存在的成员」。
     *
     * <p>正反两件一起测，唯一变量是表的 {@code hierarchy}：同一件制品（调用 {@code class_310} 上
     * 由父类继承的 {@code method_1551}）、同一份行集合，有链时必须报缺席（证明判据真的会查），
     * 没链时必须记未证（证明它不会把「我们看不见」算到模组头上）。
     */
    @Test
    void aTableWithoutHierarchyCannotAccuseTheArtifactOfAMissingInheritedMember() throws IOException {
        Path artifact = jarOf("inherited-call.jar", FixtureJars.spec("com/example/Calls")
                .call("run", new FixtureJars.Call(HOST, "method_1551", "()Lnet/minecraft/class_310;")));

        Path withHierarchy = temp.resolve("tables-hierarchy");
        TestTables.single(withHierarchy, "1.20.1",
                List.of(TestTables.Row.classWith(HOST, "net/minecraft/class_4370", "-"),
                        TestTables.Row.method("net/minecraft/class_4370", "method_1551",
                                "()Lnet/minecraft/class_310;", 1)),
                "net/minecraft/");
        SymbolTable chained = VersionTables.load(withHierarchy).table("1.20.1", "intermediary").table();
        Judgement accused = new CompatibilityJudge(chained).judge(ArtifactScan.scan(artifact)).get(0);
        assertEquals(XVersionCodes.CALLS_ABSENT_SYMBOL, accused.verdict(),
                "有父子链时沿 super 找不到就该报缺席——不然这条用例证明不了判据走的是同一条路");
        assertEquals(XVersionCodes.CALL_MEMBER_ABSENT, accused.findings().get(0).code());

        Path noHierarchy = temp.resolve("tables-no-hierarchy");
        TestTables.singleWithoutHierarchy(noHierarchy, "1.20.1",
                List.of(TestTables.Row.classWith(HOST, "net/minecraft/class_4370", "-")),
                "net/minecraft/");
        SymbolTable flat = VersionTables.load(noHierarchy).table("1.20.1", "intermediary").table();
        Judgement quiet = new CompatibilityJudge(flat).judge(ArtifactScan.scan(artifact)).get(0);
        assertEquals(List.of(), quiet.findings(), "没有父子链就不许有「成员不存在」这条结论");
        assertEquals(XVersionCodes.CALLS_NO_ABSENT_UNPROVEN, quiet.verdict(),
                "核过的那部分都在，继承来的那一条没核到——这就是半肯定，不是空判也不是通过");
        assertTrue(quiet.view().reasons().stream().anyMatch(reason -> reason.contains("父子关系")),
                "原因要写明为什么未核：" + quiet.view().reasons());
    }

    /**
     * 基本类型数组不是版本的事：{@code [B}/{@code [I} 不许把结论压成「未证」，类数组按元素类型判。
     *
     * <p>真语料上这一层漏掉时，sodium 自己那张 1.20.1 表的 uncovered 里 661 条有一大半是 {@code [B}；
     * 结果每件制品都「未证」——**全表未证与不报表一样没用，而且看上去很谨慎**。
     */
    @Test
    void primitiveArraysAreNotAVersionQuestion() throws IOException {
        Path jar = jarOf("arrays.jar", FixtureJars.spec("com/example/Arrays")
                .call("run", new FixtureJars.Call("[I", "clone", "()Ljava/lang/Object;"))
                .call("alsoRun", new FixtureJars.Call("[Lnet/minecraft/class_310;", "clone", "()Ljava/lang/Object;")));
        Judgement calls = judge(jar, "1.20.1", CompatibilityJudge.JUDGEMENT_CALLS);
        assertEquals(1, calls.skipped().get("primitive-array"), "基本类型数组记「跳过」，并写明理由：" + calls.skipped());
        assertEquals(0, calls.view().uncovered(), "基本类型数组不许算成「我们没看过这个包」");
        assertEquals(1, calls.view().checked(), "类数组 {@code [Lnet/minecraft/class_310;} 按元素类型 checked");
    }

    /**
     * 带对象参数的选择器不许被切坏：{@code method_1550(Lnet/minecraft/class_2561;)V} 是一条，不是两条。
     *
     * <p>描述符自己带 {@code ;}，按 {@code ;} 切会把一条选择器切成「只有方法名」与 {@code )V} 两段，
     * 前者记成未证、后者又造出一条打在目标类上的假目标。真语料上 iris 一行 244 条未证理由全是这个形状。
     */
    @Test
    void aDescriptorWithObjectTypesStaysOneSelector() throws IOException {
        Path jar = jarOf("object-descriptor.jar", FixtureJars.spec("com/example/ObjMixin")
                .mixins(HOST)
                .inject("hook", "method_1550(Lnet/minecraft/class_2561;)V"));
        Judgement targets = judge(jar, "1.20.1", CompatibilityJudge.JUDGEMENT_TARGETS);
        assertEquals(1, targets.findings().size(),
                "一条选择器只该产生一条结论：view=" + targets.view().describe());
        assertEquals("method_1550(Lnet/minecraft/class_2561;)V", targets.findings().get(0).symbol()
                .substring(targets.findings().get(0).symbol().indexOf('#') + 1),
                "结论里的描述符必须是原样那一条，不是被切成两半的「只有方法名」");
        assertEquals(1, targets.view().checked() + targets.view().unchecked(),
                "一条选择器只该产生一个目标：view=" + targets.view().describe());
        assertTrue(targets.view().reasons().stream().noneMatch(reason -> reason.contains("只有方法名")),
                "描述符里带 ; 不许被读成「只有方法名」：" + targets.view().reasons());
    }

    /**
     * 覆盖到的类里确实没有的成员，必须报缺席——**哪怕它的超类型链走到 {@code java/lang/Object}**。
     *
     * <p>这条曾经是「成员缺席永远判不出来」的根因：走链到 JDK 的类时被记成 uncovered，于是
     * 「类存在、成员不存在」也返回未证。三档要分开：缺席（表覆盖且查过）/ 只收类名（未核）/ 前缀没覆盖（没看）。
     */
    @Test
    void aMemberMissingFromACoveredClassIsAbsentEvenWhenTheChainReachesTheJdk() throws IOException {
        Path jar = jarOf("jdk-chain.jar", FixtureJars.spec("com/example/Calls")
                .call("run", new FixtureJars.Call(HOST, "method_7777", "()V")));
        Judgement calls = judge(jar, "1.20.1", CompatibilityJudge.JUDGEMENT_CALLS);
        assertEquals(XVersionCodes.CALLS_ABSENT_SYMBOL, calls.verdict(),
                "表覆盖 net/minecraft/ 且查过这条链，走不到 JDK 就不该翻案：" + calls.view().describe());
        assertEquals(XVersionCodes.CALL_MEMBER_ABSENT, calls.findings().get(0).code());
        assertEquals(0, calls.view().uncovered(), "JDK 不在表里不算「我们没看过」");
    }

    /**
     * 继承自 JDK 的成员不许判成缺席：枚举的 {@code ordinal()} 由 {@code java/lang/Enum} 提供。
     *
     * <p>真语料上 sodium 打自己那张 1.20.1 表报出的 6 条「成员不存在」，全是 {@code class_2350#ordinal()I}
     * 这类继承自 JDK 的成员。它们在表里永远查不到（JDK 不在表里），所以要么问运行这次判定的 JVM，
     * 要么记未核——绝不能报成缺席，那是拿我们的视野缺口指控模组。
     */
    @Test
    void aMemberInheritedFromTheJdkIsUnprovenNotAbsent() throws IOException {
        Path tables = temp.resolve("tables-enum");
        TestTables.single(tables, "1.20.1", List.of(
                TestTables.Row.classWith("net/minecraft/class_2350", "java/lang/Enum", "-"),
                TestTables.Row.method("net/minecraft/class_2350", "values",
                        "()[Lnet/minecraft/class_2350;", 9)),
                "net/minecraft/");
        Path jar = jarOf("enum-derived.jar", FixtureJars.spec("com/example/Vanilla")
                .call("run", new FixtureJars.Call("net/minecraft/class_2350", "ordinal", "()I")));
        SymbolTable table = VersionTables.load(tables).table("1.20.1", "intermediary").table();
        Judgement calls = new CompatibilityJudge(table).judge(ArtifactScan.scan(jar)).get(0);
        assertEquals(List.of(), calls.findings(), "JDK 提供的成员不许被报成「不存在」");
        assertEquals(XVersionCodes.UNPROVEN, calls.verdict(),
                "Enum 那一格我们不枚举，只能记未核：" + calls.view().describe());
        assertTrue(calls.view().reasons().stream().anyMatch(reason -> reason.contains("JDK")),
                "原因要写明是 JDK 那一格：" + calls.view().reasons());
    }

    @Test
    void fingerprintMismatchAbortsInsteadOfGuessing() throws IOException {
        Path tables = temp.resolve("tables-corrupt");
        TestTables.single(tables, "1.20.1", List.of(TestTables.Row.type(HOST)), "net/minecraft/");
        TestTables.corruptFirstSha(tables);
        TableRejected rejected = assertThrows(TableRejected.class, () -> VersionTables.load(tables));
        assertEquals(XVersionCodes.TABLE_FINGERPRINT_MISMATCH, rejected.code());
    }

    @Test
    void unknownVersionAbortsAndNeverFallsBack() throws IOException {
        VersionTables tables = VersionTables.load(STUB);
        TableRejected rejected =
                assertThrows(TableRejected.class, () -> tables.table("1.21.9", "intermediary"));
        assertEquals(XVersionCodes.VERSION_UNSUPPORTED, rejected.code());
        assertTrue(tables.hasVersion("1.20.1"));
        assertFalse(tables.hasVersion("1.21.9"));
    }
}
