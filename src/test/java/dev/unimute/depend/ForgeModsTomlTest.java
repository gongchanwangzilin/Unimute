package dev.unimute.depend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.FailureKind;
import dev.unimute.ir.UmIr;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Forge 1.20.1 {@code mods.toml} 的依赖子集：{@code mandatory} 布尔到 UMIR 依赖强弱的映射、
 * 值特定白名单（{@code ordering="NONE"} / {@code side="BOTH"}），以及每一条拒绝路径的归因。
 *
 * <p>这一层只认依赖块。{@code [[mods]]}、{@code [[mixins]]} 与顶层键属于转换器，本类对它们既不映射也不定责——
 * 否则同一份文本会被两处分别判一次，统计口径立刻失真。
 */
class ForgeModsTomlTest {

    private static final String HEADER = """
            modLoader="javafml"
            loaderVersion="[47,)"
            license="MIT"

            [[mods]]
            modId="exampleforge"
            version="1.0.0"
            """;

    private final ForgeModsToml mapper = new ForgeModsToml();

    @Test
    void mandatoryTrueMapsToRequiredAndKeepsTheVersionRangeVerbatim() {
        DependencyMappingResult result = mapper.parse(HEADER + """
                [[dependencies.exampleforge]]
                modId = "forge"
                mandatory = true
                versionRange = "[47.1.3,)"
                ordering = "NONE"
                side = "BOTH"
                """);

        assertTrue(result.complete(), () -> "不该有未映射声明: " + result.unmapped());
        assertEquals(1, result.dependencies().size());
        UmIr.Dependency dependency = result.dependencies().get(0);
        assertEquals("forge", dependency.modId());
        assertEquals(UmIr.DependencyKind.REQUIRED, dependency.kind());
        assertEquals("[47.1.3,)", dependency.versionRange(), "版本范围逐字符保留，不做区间求解");
        assertEquals("FORGE", dependency.origin().loader());
        assertEquals(ForgeModsToml.PATH, dependency.origin().path());
        assertTrue(dependency.origin().pointer().contains("[[dependencies.exampleforge]]"));
    }

    @Test
    void mandatoryFalseMapsToRecommends() {
        DependencyMappingResult result = mapper.parse(HEADER + """
                [[dependencies.exampleforge]]
                modId = "jei"
                mandatory = false
                versionRange = "[15,)"
                """);

        assertTrue(result.complete());
        assertEquals(UmIr.DependencyKind.RECOMMENDS, result.dependencies().get(0).kind());
    }

    @Test
    void missingMandatoryIsAMetadataDefect() {
        DependencyMappingResult result = mapper.parse(HEADER + """
                [[dependencies.exampleforge]]
                modId = "forge"
                versionRange = "[47,)"
                """);

        assertFalse(result.complete());
        DependencyMappingResult.Unmapped item = result.unmapped().get(0);
        assertEquals(FailureKind.MOD_DEFECT, item.kind(), "缺 Forge 要求的字段是制品格式问题");
        assertTrue(item.reason().contains("mandatory"), item.reason());
    }

    @Test
    void mandatoryWrittenAsAStringIsAMetadataDefect() {
        DependencyMappingResult result = mapper.parse(HEADER + """
                [[dependencies.exampleforge]]
                modId = "forge"
                mandatory = "true"
                versionRange = "[47,)"
                """);

        assertFalse(result.complete());
        assertEquals(FailureKind.MOD_DEFECT, result.unmapped().get(0).kind());
        assertTrue(result.unmapped().get(0).reason().contains("布尔字面量"), result.unmapped().get(0).reason());
    }

    /**
     * {@code type} 是 NeoForge 的枚举，但多加载器同源模组把同一份 {@code mods.toml} 同时交给两家用
     * （ForgeConfigAPIPort 的依赖块里 {@code mandatory=true} 与 {@code type="required"} 并存），Forge 侧读到
     * 未知键并不报错。因此按语义表承接，而不是判成「两种方言不能互译」。
     */
    @Test
    void neoForgeTypeFieldMapsToTheSameDependencyKinds() {
        DependencyMappingResult result = mapper.parse(HEADER + """
                [[dependencies.exampleforge]]
                modId = "forge"
                type = "required"
                mandatory = true
                versionRange = "[47,)"
                """);

        assertTrue(result.complete(), () -> "mandatory 与 type 一致时不该有未映射: " + result.unmapped());
        assertEquals(1, result.dependencies().size());
        assertEquals(UmIr.DependencyKind.REQUIRED, result.dependencies().get(0).kind());
    }

    @Test
    void typeAloneSuppliesTheKindWhenMandatoryIsAbsent() {
        String[][] cases = {
            {"required", "REQUIRED"},
            {"optional", "RECOMMENDS"},
            {"incompatible", "BREAKS"},
            {"discouraged", "SUGGESTS"},
        };
        for (String[] value : cases) {
            DependencyMappingResult result = mapper.parse(HEADER + """
                    [[dependencies.exampleforge]]
                    modId = "forge"
                    type = "%s"
                    """.formatted(value[0]));
            assertTrue(result.complete(), () -> "type=" + value[0] + " 应可映射: " + result.unmapped());
            assertEquals(
                    UmIr.DependencyKind.valueOf(value[1]),
                    result.dependencies().get(0).kind(),
                    "type=" + value[0] + " 的 UMIR 对应必须固定");
        }
    }

    @Test
    void mandatoryAndTypeThatDisagreeAreAMetadataDefect() {
        DependencyMappingResult result = mapper.parse(HEADER + """
                [[dependencies.exampleforge]]
                modId = "forge"
                type = "optional"
                mandatory = true
                """);

        assertEquals(1, result.unmapped().size());
        assertEquals(FailureKind.MOD_DEFECT, result.unmapped().get(0).kind());
        assertTrue(result.unmapped().get(0).reason().contains("互相矛盾"), result.unmapped().get(0).reason());
    }

    @Test
    void typeValueOutsideTheEnumIsAMetadataDefect() {
        DependencyMappingResult result = mapper.parse(HEADER + """
                [[dependencies.exampleforge]]
                modId = "forge"
                type = "REQUIRED"
                """);

        assertTrue(
                result.unmapped().stream().anyMatch(item ->
                        item.declaration().equals("[[dependencies.exampleforge]].type")
                                && item.kind() == FailureKind.MOD_DEFECT
                                && item.reason().contains("required/optional")),
                () -> "type 取值非法必须指到该字段: " + result.unmapped());
    }

    @Test
    void orderingNoneAndSideBothAreInertAndDoNotProduceUnmappedDeclarations() {
        DependencyMappingResult result = mapper.parse(HEADER + """
                [[dependencies.exampleforge]]
                modId = "minecraft"
                mandatory = true
                versionRange = "[1.20.1]"
                ordering = "NONE"
                side = "BOTH"
                referralUrl = "https://example.invalid/dep"
                """);

        assertTrue(result.complete(), () -> "NONE/BOTH/提示链接与缺省同义: " + result.unmapped());
        assertEquals(1, result.dependencies().size());
    }

    /**
     * {@code ordering} 只决定 mod 文件被装上类路径的先后（Forge 的 {@code ModSorter.addDependency} 用它给
     * 模组文件图加边），不改变「加载哪些类、注入哪里、依赖谁」；本宿主的装配顺序与声明顺序无关。
     * 因此它进入留痕栏，而不是未映射栏——但不能静默消失。
     */
    @Test
    void orderingAfterIsRecordedAsIgnoredInsteadOfBeingDropped() {
        DependencyMappingResult result = mapper.parse(HEADER + """
                [[dependencies.exampleforge]]
                modId = "hexcasting"
                mandatory = false
                versionRange = "*"
                ordering = "AFTER"
                """);

        assertTrue(result.complete(), () -> "ordering=AFTER 不该再让依赖映射失败: " + result.unmapped());
        assertEquals(1, result.ignored().size());
        assertEquals("[[dependencies.exampleforge]].ordering", result.ignored().get(0).declaration());
        assertTrue(result.ignored().get(0).reason().contains("类路径"), result.ignored().get(0).reason());
        assertEquals(1, result.dependencies().size(), "留痕不等于丢依赖");
        assertEquals(UmIr.DependencyKind.RECOMMENDS, result.dependencies().get(0).kind());
    }

    @Test
    void orderingValueOutsideForgeEnumIsAMetadataDefect() {
        DependencyMappingResult result = mapper.parse(HEADER + """
                [[dependencies.exampleforge]]
                modId = "hexcasting"
                mandatory = true
                ordering = "LATER"
                """);

        assertTrue(
                result.unmapped().stream().anyMatch(item ->
                        item.declaration().equals("[[dependencies.exampleforge]].ordering")
                                && item.kind() == FailureKind.MOD_DEFECT
                                && item.reason().contains("BY_DEPENDENCY_ORDERING")),
                () -> "ordering 取值非法必须指到该字段: " + result.unmapped());
    }

    /**
     * 依赖块的 {@code side} 是「这条依赖在哪一侧才检查」（Forge 的 {@code verifyDependencyVersions} 按
     * {@code IModInfo$DependencySide.isCorrectSide()} 过滤），不是模组侧别。UMIR 的 dependency 没有 side
     * 字段，但转换器要用它决定模组侧别，因此这里按声明结构化交出，并把逐条声明计入留痕。
     */
    @Test
    void singleSidedDependencyIsRecordedForSideResolutionInsteadOfRefused() {
        DependencyMappingResult result = mapper.parse(HEADER + """
                [[dependencies.exampleforge]]
                modId = "jei"
                mandatory = false
                versionRange = "[15,)"
                side = "CLIENT"
                """);

        assertTrue(result.complete(), () -> "单侧依赖不该再被拒绝: " + result.unmapped());
        assertEquals(1, result.sideDeclarations().size());
        DependencyMappingResult.SideDeclaration side = result.sideDeclarations().get(0);
        assertEquals("exampleforge", side.owner());
        assertEquals("CLIENT", side.side());
        assertEquals(1, result.dependencies().size());
        assertEquals(UmIr.DependencyKind.RECOMMENDS, result.dependencies().get(0).kind());
    }

    /** BOTH 与没有该字段同义，但它必须被记录下来，否则「全部一致」的判定会把 BOTH+CLIENT 混排误判成单侧。 */
    @Test
    void sideBothIsRecordedSoUnanimityIsNotFaked() {
        DependencyMappingResult result = mapper.parse(HEADER + """
                [[dependencies.exampleforge]]
                modId = "jei"
                mandatory = false
                side = "BOTH"
                """);

        assertTrue(result.complete());
        assertEquals(1, result.sideDeclarations().size(), "BOTH 也要记下来，供一致性判定");
        assertEquals("BOTH", result.sideDeclarations().get(0).side());
        assertTrue(result.ignored().isEmpty(), "BOTH 与缺省同义，不产生留痕");
    }

    @Test
    void sideValueOutsideForgeEnumIsAMetadataDefect() {
        DependencyMappingResult result = mapper.parse(HEADER + """
                [[dependencies.exampleforge]]
                modId = "jei"
                mandatory = false
                side = "CLIENT_ONLY"
                """);

        assertTrue(
                result.unmapped().stream().anyMatch(item ->
                        item.declaration().equals("[[dependencies.exampleforge]].side")
                                && item.kind() == FailureKind.MOD_DEFECT
                                && item.reason().contains("BOTH/CLIENT/SERVER")),
                () -> "side 取值非法必须指到该字段: " + result.unmapped());
    }

    @Test
    void modsAndMixinsBlocksBelongToTheConverterAndAreNotJudgedHere() {
        DependencyMappingResult result = mapper.parse(HEADER + """
                [[mixins]]
                config = "examplemod.mixins.json"

                [[dependencies.exampleforge]]
                modId = "forge"
                mandatory = true
                versionRange = "[47,)"
                """);

        assertTrue(result.complete(), () -> "转换器的领域不该由依赖映射器定责: " + result.unmapped());
        assertEquals(1, result.dependencies().size());
    }

    @Test
    void singleTableBlocksAreUnmapped() {
        DependencyMappingResult result = mapper.parse(HEADER + """
                [modproperties.exampleforge]
                catalogueImageIcon = "icon.png"
                """);

        assertEquals(1, result.unmapped().size());
        assertEquals("[modproperties.exampleforge]", result.unmapped().get(0).declaration());
        assertEquals(FailureKind.LOADER_DEFECT, result.unmapped().get(0).kind());
    }

    @Test
    void duplicateKeyInOneBlockIsAMetadataDefect() {
        DependencyMappingResult result = mapper.parse(HEADER + """
                [[dependencies.exampleforge]]
                modId = "forge"
                modId = "minecraft"
                mandatory = true
                """);

        assertFalse(result.complete());
        assertEquals(FailureKind.MOD_DEFECT, result.unmapped().get(0).kind());
        assertTrue(result.unmapped().get(0).reason().contains("重复"), result.unmapped().get(0).reason());
    }

    @Test
    void eachDependencyBlockIsMappedIndependently() {
        DependencyMappingResult result = mapper.parse(HEADER + """
                [[dependencies.exampleforge]]
                modId = "forge"
                mandatory = true
                versionRange = "[47,)"
                ordering = "NONE"
                side = "BOTH"

                [[dependencies.exampleforge]]
                modId = "minecraft"
                mandatory = true
                versionRange = "[1.20.1]"
                ordering = "NONE"
                side = "BOTH"
                """);

        assertTrue(result.complete());
        assertEquals(
                List.of("forge", "minecraft"),
                result.dependencies().stream().map(UmIr.Dependency::modId).toList(),
                "依赖按 modId 排序（UMIR 排序键），与声明顺序无关");
    }
}
