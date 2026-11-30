package dev.unimute.depend;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.unimute.depend.DependencyMappingResult.Unmapped;
import dev.unimute.failure.Attribution;
import dev.unimute.failure.FailureKind;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.ir.UmIr;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * M3 依赖声明转换契约：Fabric 五段与 NeoForge {@code [[dependencies.<modid>]]} 子集的无损映射，
 * 以及“无法无损搬运即拒绝”的两类归因（MOD_DEFECT / LOADER_DEFECT，均引用 CLS-006）。
 */
class DependencyMappingTest {

    private static final String FABRIC = "fabric.mod.json";
    private static final String NEOFORGE = "META-INF/neoforge.mods.toml";

    private final ObjectMapper mapper = new ObjectMapper();

    private static final String FABRIC_FIVE_SECTIONS = """
            {
              "depends": {"minecraft": ">=1.21 <1.22", "fabricloader": ">=0.15.0"},
              "recommends": {"modmenu": "*"},
              "suggests": {"jei": ">=15"},
              "breaks": {"oldmod": "<=1.0", "modmenu": "<1.0"},
              "conflicts": {"otherloader": "*"}
            }
            """;

    private static final String NEOFORGE_FOUR_TYPES = """
            modLoader="javafml"
            loaderVersion="[1,)"

            [[dependencies.examplemod]]
            modId="neoforge"
            type="required"
            versionRange="[21.1,22)"

            [[dependencies.examplemod]]
            modId="otherapi"
            type="optional"
            versionRange="[1.0,2.0)"

            [[dependencies.examplemod]]
            modId="brokenmod"
            type="incompatible"
            versionRange="[3.0,)"

            [[dependencies.examplemod]]
            modId="softmod"
            type="discouraged"
            versionRange="[0.9,1.0)"
            """;

    @Test
    void fabricSectionsMapToKindsAndKeepVersionRangesVerbatim() throws Exception {
        DependencyMappingResult result = new FabricDependencyMapper().map(json(FABRIC_FIVE_SECTIONS));

        assertTrue(result.complete(), () -> "五段全部可映射时不应有未映射声明: " + result.unmapped());
        assertEquals(
                List.of(
                        "fabricloader|REQUIRED|>=0.15.0",
                        "jei|SUGGESTS|>=15",
                        "minecraft|REQUIRED|>=1.21 <1.22",
                        "modmenu|BREAKS|<1.0",
                        "modmenu|RECOMMENDS|*",
                        "oldmod|BREAKS|<=1.0",
                        "otherloader|CONFLICTS|*"),
                summary(result),
                "kind 由段名决定，版本范围逐字符保留；同一 modId 出现在多段时按 kind 次序排列");

        UmIr.Dependency modmenuRecommends = result.dependencies().stream()
                .filter(dependency -> dependency.modId().equals("modmenu"))
                .filter(dependency -> dependency.kind() == UmIr.DependencyKind.RECOMMENDS)
                .findFirst()
                .orElseThrow();
        assertEquals(FABRIC, modmenuRecommends.origin().path());
        assertEquals("/recommends/modmenu", modmenuRecommends.origin().pointer());
        assertEquals("FABRIC", modmenuRecommends.origin().loader());
        assertEquals(
                java.util.Optional.empty(),
                result.refusal("examplemod.jar"),
                "完整映射时不得产出拒绝记录");
    }

    @Test
    void dependenciesAreSortedByModIdThenKindWhateverTheSectionOrder() throws Exception {
        String ascending = """
                {"depends": {"zzz": "*", "aaa": "*"}, "suggests": {"aaa": ">=2"}}
                """;
        String reversed = """
                {"suggests": {"aaa": ">=2"}, "depends": {"zzz": "*", "aaa": "*"}}
                """;

        DependencyMappingResult first = new FabricDependencyMapper().map(json(ascending));
        DependencyMappingResult second = new FabricDependencyMapper().map(json(reversed));

        assertEquals(List.of("aaa|REQUIRED|*", "aaa|SUGGESTS|>=2", "zzz|REQUIRED|*"), summary(first));
        assertEquals(first.dependencies(), second.dependencies(), "声明顺序必须与输入键序无关（CLS-008）");
    }

    @Test
    void neoForgeTypeValuesMapToOneKindEach() {
        DependencyMappingResult result = new NeoForgeModsToml().parse(NEOFORGE_FOUR_TYPES);

        assertTrue(result.complete(), () -> "四个合法 type 都应映射成功: " + result.unmapped());
        assertEquals(
                List.of(
                        "brokenmod|BREAKS|[3.0,)",
                        "neoforge|REQUIRED|[21.1,22)",
                        "otherapi|RECOMMENDS|[1.0,2.0)",
                        "softmod|SUGGESTS|[0.9,1.0)"),
                summary(result));
        UmIr.Dependency neoforge = result.dependencies().stream()
                .filter(dependency -> dependency.modId().equals("neoforge"))
                .findFirst()
                .orElseThrow();
        assertEquals("NEOFORGE", neoforge.origin().loader());
        assertEquals(NEOFORGE, neoforge.origin().path());
        assertEquals("#[[dependencies.examplemod]] line 4", neoforge.origin().pointer());
    }

    @Test
    void neoForgeSideFieldRefusesAsLoaderDefect() {
        String toml = """
                modLoader="javafml"

                [[dependencies.examplemod]]
                modId="neoforge"
                type="required"
                versionRange="[21.1,22)"
                side="CLIENT"
                """;

        DependencyMappingResult result = new NeoForgeModsToml().parse(toml);

        assertFalse(result.complete(), "side 携带单侧语义，v1 无等价表达，必须判为不完整");
        assertEquals(1, result.mapped().size(), "已映射的声明必须保留，不得因为存在未映射项而丢弃");
        Unmapped side = result.unmapped().get(0);
        assertEquals("[[dependencies.examplemod]].side", side.declaration());
        assertEquals(NEOFORGE + "#line 7", side.pointer());
        assertEquals(FailureKind.LOADER_DEFECT, side.kind());

        LoadRefusal refusal = result.refusal("examplemod.jar").orElseThrow();
        assertEquals(FailureKind.LOADER_DEFECT, refusal.kind());
        assertEquals("UNMAPPED_DECLARATIONS", refusal.code());
        assertEquals("CLS-006", refusal.clause());
        assertTrue(refusal.detail().contains("side"), () -> "拒绝理由必须指向具体声明: " + refusal.detail());
    }

    @Test
    void neoForgeMissingModIdIsModDefectPointingAtBlockLines() {
        String toml = """
                modLoader="javafml"

                [[dependencies.examplemod]]
                type="required"
                versionRange="[21.1,22)"

                [[dependencies.examplemod]]
                modId="neoforge"
                type="required"
                versionRange="[21.1,22)"
                """;

        DependencyMappingResult result = new NeoForgeModsToml().parse(toml);

        assertEquals(1, result.unmapped().size());
        Unmapped block = result.unmapped().get(0);
        assertEquals("[[dependencies.examplemod]] #1", block.declaration());
        assertEquals(NEOFORGE + "#lines 3-5", block.pointer(), "定位必须指向该块的起止行");
        assertEquals(FailureKind.MOD_DEFECT, block.kind());
        assertTrue(block.reason().contains("modId"), block.reason());
        assertEquals(1, result.mapped().size(), "第二个块合法，仍然被映射而不是被整体丢弃");

        LoadRefusal refusal = result.refusal("examplemod.jar").orElseThrow();
        assertEquals(FailureKind.MOD_DEFECT, refusal.kind());
        assertEquals("DEPENDENCY_METADATA_INVALID", refusal.code());
        Attribution.SingleModArtifact attribution =
                assertInstanceOf(Attribution.SingleModArtifact.class, refusal.attribution());
        assertEquals(List.of(NEOFORGE + "#lines 3-5"), attribution.locationsInModArtifact());
        assertEquals("examplemod.jar", attribution.modId());
    }

    @Test
    void versionRangeIsCarriedCharacterForCharacter() {
        String toml = """
                [[dependencies.examplemod]]
                modId="minecraft"
                type="required"
                versionRange="[1.20,1.21)"
                """;

        DependencyMappingResult result = new NeoForgeModsToml().parse(toml);

        String range = result.mapped().get(0).versionRange();
        assertArrayEquals(
                "[1.20,1.21)".toCharArray(), range.toCharArray(), "版本范围必须逐字符原样保留：不得规范化、加空格或改写端点");
    }

    @Test
    void mappingIsDeterministicForBothLoaders() throws Exception {
        NeoForgeModsToml toml = new NeoForgeModsToml();
        DependencyMappingResult first = toml.parse(NEOFORGE_FOUR_TYPES);
        DependencyMappingResult second = toml.parse(NEOFORGE_FOUR_TYPES);
        assertEquals(first.mapped(), second.mapped());
        assertEquals(first.unmapped(), second.unmapped());
        assertEquals(
                mapper.writeValueAsString(first.dependencies()),
                mapper.writeValueAsString(second.dependencies()),
                "同一输入的两次映射必须逐字节一致");

        String withGaps = """
                [[dependencies.examplemod]]
                modId="neoforge"
                type="required"
                versionRange="[21.1,22)"
                ordering="AFTER"
                side="SERVER"
                """;
        assertEquals(toml.parse(withGaps).unmapped(), toml.parse(withGaps).unmapped());
        assertEquals(toml.parse(withGaps).mapped(), toml.parse(withGaps).mapped());
    }

    @Test
    void nonDependencyBlockRefusesInsteadOfBeingIgnored() {
        String consumedTable = """
                modLoader="javafml"

                [[dependencies.examplemod]]
                modId="neoforge"
                type="required"
                versionRange="[21.1,22)"

                [[mixins]]
                config="examplemod.mixins.json"
                """;

        DependencyMappingResult carried = new NeoForgeModsToml().parse(consumedTable);

        // [[mixins]] 由转换器自己消费（NeoForgeModsToml.CONVERTER_TABLES），不再是「本子集没有语义」。
        // 把它记成未映射会把一件正常制品判成加载器缺陷。
        assertEquals(List.of(), carried.unmapped(), "[[mixins]] 有消费方，不该进未映射栏");
        assertEquals(1, carried.mapped().size(), "依赖块照旧映射");
        assertTrue(carried.refusal("examplemod.jar").isEmpty(), "没有未映射声明就不该产出拒绝");

        String unconsumedTable = """
                modLoader="javafml"

                [[dependencies.examplemod]]
                modId="neoforge"
                type="required"
                versionRange="[21.1,22)"

                [[accessTransformers]]
                file="META-INF/accesstransformer.cfg"
                """;

        DependencyMappingResult result = new NeoForgeModsToml().parse(unconsumedTable);

        assertEquals(1, result.unmapped().size(), "没有消费方的块必须记一条未映射，不得静默丢弃");
        Unmapped block = result.unmapped().get(0);
        assertEquals("accessTransformers", block.declaration());
        assertEquals(NEOFORGE + "#line 8", block.pointer());
        assertEquals(FailureKind.LOADER_DEFECT, block.kind());
        assertEquals(1, result.mapped().size());

        LoadRefusal refusal = result.refusal("examplemod.jar").orElseThrow();
        assertEquals("UNMAPPED_DECLARATIONS", refusal.code());
        assertTrue(refusal.detail().contains("accessTransformers"), refusal.detail());
    }

    @Test
    void fabricArrayRangeIsALoaderGapAndNonStringRangeIsAModDefect() throws Exception {
        // 数组形式的版本范围已不是能力缺口：数组语义是「任一子句成立」，与 || 同义，
        // 拼成一条可求值的析取即可，语义无损。这条断言原先要求它是 LOADER_DEFECT，
        // 那是在我们还不会求值析取时的行为，不再是我们要的行为。
        DependencyMappingResult arrayRange =
                new FabricDependencyMapper().map(json("{\"depends\": {\"minecraft\": [\">=1.20\", \"<1.21\"]}}"));
        assertEquals(List.of(), arrayRange.unmapped(), "字符串数组是可求值的析取，不该进未映射栏");
        assertEquals(
                ">=1.20 || <1.21",
                arrayRange.mapped().stream()
                        .filter(declaration -> declaration.modId().equals("minecraft"))
                        .findFirst()
                        .orElseThrow()
                        .versionRange(),
                "数组按 || 拼成一条可求值的范围，语义与「任一子句成立」一致");
        assertTrue(arrayRange.refusal("m.jar").isEmpty(), "能求值的声明不许拒绝");

        DependencyMappingResult numericRange =
                new FabricDependencyMapper().map(json("{\"depends\": {\"minecraft\": 42}}"));
        assertEquals(FailureKind.MOD_DEFECT, numericRange.unmapped().get(0).kind());
        LoadRefusal refusal = numericRange.refusal("m.jar").orElseThrow();
        assertEquals("DEPENDENCY_METADATA_INVALID", refusal.code());
        assertEquals(FailureKind.MOD_DEFECT, refusal.kind());

        DependencyMappingResult mixedArray =
                new FabricDependencyMapper().map(json("{\"depends\": {\"minecraft\": [\">=1.21\", 1.22]}}"));
        assertEquals(1, mixedArray.unmapped().size());
        assertEquals(FailureKind.MOD_DEFECT, mixedArray.unmapped().get(0).kind());
        assertTrue(
                mixedArray.unmapped().get(0).reason().contains("第 2 项"),
                () -> "拒绝理由必须指向数组里那个非字符串元素: " + mixedArray.unmapped().get(0).reason());
        assertEquals("DEPENDENCY_METADATA_INVALID", mixedArray.refusal("m.jar").orElseThrow().code());
    }

    /**
     * {@code mandatory} 写成字符串是格式违规；写成布尔则是多加载器同源 toml 的旧写法，
     * NeoForge 侧读不到 {@code type} 时按它解释（{@code true} → REQUIRED）。
     */
    @Test
    void neoForgeMandatoryAsStringIsADefectAndBooleanIsTheLegacySpelling() {
        String asString = """
                [[dependencies.examplemod]]
                modId="neoforge"
                type="required"
                mandatory="true"
                """;
        DependencyMappingResult stringResult = new NeoForgeModsToml().parse(asString);
        assertEquals(1, stringResult.unmapped().size());
        assertEquals(FailureKind.MOD_DEFECT, stringResult.unmapped().get(0).kind());
        assertEquals("[[dependencies.examplemod]].mandatory", stringResult.unmapped().get(0).declaration());
        assertEquals("DEPENDENCY_METADATA_INVALID", stringResult.refusal("m.jar").orElseThrow().code());

        String asBoolean = """
                [[dependencies.examplemod]]
                modId="neoforge"
                type="required"
                mandatory=true
                """;
        DependencyMappingResult booleanResult = new NeoForgeModsToml().parse(asBoolean);
        assertTrue(booleanResult.complete(), () -> "type 与 mandatory 一致时不该有未映射: " + booleanResult.unmapped());
        assertEquals(UmIr.DependencyKind.REQUIRED, booleanResult.dependencies().get(0).kind());
    }

    /** 只在 {@code mandatory} 里写强弱（NeoForge 侧没有 type）也必须能转换。 */
    @Test
    void neoForgeMandatoryWithoutTypeSuppliesTheKind() {
        String toml = """
                [[dependencies.examplemod]]
                modId="neoforge"
                mandatory=false
                versionRange="[21.1,22)"
                """;

        DependencyMappingResult result = new NeoForgeModsToml().parse(toml);

        assertTrue(result.complete(), () -> "缺 type 但有 mandatory 时不该判缺陷: " + result.unmapped());
        assertEquals(UmIr.DependencyKind.RECOMMENDS, result.dependencies().get(0).kind());
    }

    /** 两个字段都在且结论相反：同一份元数据自相矛盾，按格式缺陷拒绝。 */
    @Test
    void neoForgeMandatoryContradictingTypeIsAMetadataDefect() {
        String toml = """
                [[dependencies.examplemod]]
                modId="neoforge"
                type="required"
                mandatory=false
                """;

        DependencyMappingResult result = new NeoForgeModsToml().parse(toml);

        assertEquals(1, result.unmapped().size());
        assertEquals(FailureKind.MOD_DEFECT, result.unmapped().get(0).kind());
        assertTrue(result.unmapped().get(0).reason().contains("互相矛盾"), result.unmapped().get(0).reason());
    }

    @Test
    void neoForgeIllegalTypeValueIsModDefect() {
        String toml = """
                [[dependencies.examplemod]]
                modId="neoforge"
                type="REQUIRED"
                versionRange="[21.1,22)"
                """;

        DependencyMappingResult result = new NeoForgeModsToml().parse(toml);

        assertTrue(result.mapped().isEmpty(), "type 取值非法时不得凭大小写猜测 kind");
        Unmapped block = result.unmapped().get(0);
        assertEquals(FailureKind.MOD_DEFECT, block.kind());
        assertTrue(block.reason().contains("REQUIRED"), block.reason());
        assertEquals(NEOFORGE + "#lines 1-4", block.pointer());
    }

    @Test
    void missingVersionRangeIsCarriedAsAbsentInsteadOfInvented() {
        String toml = """
                [[dependencies.examplemod]]
                modId="neoforge"
                type="required"
                """;

        DependencyMappingResult result = new NeoForgeModsToml().parse(toml);

        assertTrue(result.complete());
        assertEquals(1, result.mapped().size());
        assertEquals(null, result.mapped().get(0).versionRange(), "来源没给版本范围就记 null，不编造默认值");
        assertEquals(UmIr.DependencyKind.REQUIRED, result.mapped().get(0).kind());
    }

    @Test
    void documentsWithoutDependencySectionsProduceNothingAndRefuseNothing() throws Exception {
        DependencyMappingResult fabric = new FabricDependencyMapper().map(json("{\"id\": \"examplemod\"}"));
        assertTrue(fabric.complete());
        assertTrue(fabric.mapped().isEmpty());
        assertTrue(fabric.unmappedDeclarations().isEmpty());
        assertEquals(java.util.Optional.empty(), fabric.refusal("m.jar"));

        DependencyMappingResult neoForge = new NeoForgeModsToml().parse("modLoader=\"javafml\"\n");
        assertTrue(neoForge.complete());
        assertTrue(neoForge.mapped().isEmpty());
    }

    @Test
    void malformedTomlShapesAreReportedInsteadOfGuessed() {
        String duplicateField = """
                [[dependencies.examplemod]]
                modId="neoforge"
                modId="minecraft"
                type="required"
                """;
        DependencyMappingResult duplicate = new NeoForgeModsToml().parse(duplicateField);
        assertEquals(1, duplicate.unmapped().size());
        assertEquals(FailureKind.MOD_DEFECT, duplicate.unmapped().get(0).kind());
        assertTrue(duplicate.unmapped().get(0).reason().contains("重复"), duplicate.unmapped().get(0).reason());

        String brokenLine = """
                [[dependencies.examplemod]]
                modId="neoforge"
                type required
                """;
        DependencyMappingResult broken = new NeoForgeModsToml().parse(brokenLine);
        assertEquals(2, broken.unmapped().size(), "坏行本身与“因此缺少 type”的块缺陷都必须被记录，不得只报一处");
        assertTrue(
                broken.unmapped().stream()
                        .anyMatch(item -> item.pointer().equals(NEOFORGE + "#line 3")),
                "坏行必须定位到行号");
        assertTrue(broken.unmapped().stream().allMatch(item -> item.kind() == FailureKind.MOD_DEFECT));
        assertEquals("DEPENDENCY_METADATA_INVALID", broken.refusal("m.jar").orElseThrow().code());

        DependencyMappingResult singleTable = new NeoForgeModsToml().parse("""
                [properties]
                example=true
                """);
        assertEquals(1, singleTable.unmapped().size(), "单表形式不在子集内，必须拒绝而不是忽略");
        assertEquals(FailureKind.LOADER_DEFECT, singleTable.unmapped().get(0).kind());

        DependencyMappingResult inline = new NeoForgeModsToml().parse("""
                dependencies.examplemod=[{modId="neoforge",type="required"}]
                """);
        assertEquals(1, inline.unmapped().size());
        assertEquals("dependencies.examplemod", inline.unmapped().get(0).declaration());
        assertEquals(FailureKind.LOADER_DEFECT, inline.unmapped().get(0).kind());
    }

    @Test
    void illegalEscapeIsRefusedWithTheCharacterAndItsPosition() {
        String toml = """
                [[dependencies.examplemod]]
                modId="neoforge"
                type="required"
                versionRange="\\q"
                """;

        DependencyMappingResult result = new NeoForgeModsToml().parse(toml);

        assertFalse(result.complete(), "非法转义无法无损解码，必须判为不完整而不是丢掉反斜杠");
        assertTrue(result.mapped().isEmpty(), "取值读不出来时不得产出半截声明");
        assertEquals(2, result.unmapped().size(), "既要有字段级定位（行号），也要有块级缺陷（整块不可映射）");
        Unmapped escape = result.unmapped().stream()
                .filter(item -> item.declaration().equals("[[dependencies.examplemod]].versionRange"))
                .findFirst()
                .orElseThrow();
        assertEquals("[[dependencies.examplemod]].versionRange", escape.declaration());
        assertEquals(NEOFORGE + "#line 4", escape.pointer());
        assertEquals(FailureKind.MOD_DEFECT, escape.kind());
        assertTrue(escape.reason().contains("\\q"), () -> "拒绝理由必须写出非法转义本身: " + escape.reason());
        assertTrue(escape.reason().contains("第 1 个字符"), () -> "拒绝理由必须写出转义出现的位置: " + escape.reason());

        LoadRefusal refusal = result.refusal("examplemod.jar").orElseThrow();
        assertEquals("DEPENDENCY_METADATA_INVALID", refusal.code());
        assertEquals(FailureKind.MOD_DEFECT, refusal.kind());
        assertTrue(refusal.detail().contains("\\q"), refusal.detail());
    }

    @Test
    void supportedEscapesDecodeAndAreCarriedVerbatim() {
        String toml = """
                [[dependencies.examplemod]]
                modId="neoforge"
                type="required"
                versionRange="[1.0,2.0)\\t\\"x"
                """;

        DependencyMappingResult result = new NeoForgeModsToml().parse(toml);

        assertTrue(result.complete(), () -> "v1 支持的转义应被解码而不是拒绝: " + result.unmapped());
        assertEquals("[1.0,2.0)	\"x", result.mapped().get(0).versionRange());
    }

    @Test
    void inlineCommentIsStrippedButHashInsideQuotesIsNot() {
        String toml = """
                [[dependencies.examplemod]]   # 依赖块
                modId="neoforge"              # 被依赖方
                type="required"
                versionRange=">=1.0#build"
                """;

        DependencyMappingResult result = new NeoForgeModsToml().parse(toml);

        assertTrue(result.complete(), () -> "行尾注释应被去掉，引号内的 # 必须保留: " + result.unmapped());
        assertEquals(">=1.0#build", result.mapped().get(0).versionRange());
    }

    private JsonNode json(String text) throws Exception {
        return mapper.readTree(text);
    }

    private static List<String> summary(DependencyMappingResult result) {
        return result.mapped().stream()
                .map(declaration ->
                        declaration.modId() + "|" + declaration.kind() + "|" + declaration.versionRange())
                .toList();
    }
}
