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

    @Test
    void neoForgeTypeFieldIsUnmappedInsteadOfBeingTranslated() {
        DependencyMappingResult result = mapper.parse(HEADER + """
                [[dependencies.exampleforge]]
                modId = "forge"
                type = "required"
                mandatory = true
                versionRange = "[47,)"
                """);

        List<DependencyMappingResult.Unmapped> unmapped = result.unmapped();
        assertEquals(1, unmapped.size());
        assertEquals("[[dependencies.exampleforge]].type", unmapped.get(0).declaration());
        assertEquals(FailureKind.LOADER_DEFECT, unmapped.get(0).kind(), "两种方言的枚举不能互相翻译");
        assertTrue(unmapped.get(0).reason().contains("NeoForge"), unmapped.get(0).reason());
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

    @Test
    void orderingAfterIsUnmappedBecauseV1HasNoLoadOrderSlot() {
        DependencyMappingResult result = mapper.parse(HEADER + """
                [[dependencies.exampleforge]]
                modId = "hexcasting"
                mandatory = false
                versionRange = "*"
                ordering = "AFTER"
                """);

        assertEquals(1, result.unmapped().size());
        assertEquals("[[dependencies.exampleforge]].ordering", result.unmapped().get(0).declaration());
        assertTrue(result.unmapped().get(0).reason().contains("加载顺序"), result.unmapped().get(0).reason());
    }

    @Test
    void singleSidedDependencyIsUnmappedBecauseV1DependencyHasNoSideField() {
        DependencyMappingResult result = mapper.parse(HEADER + """
                [[dependencies.exampleforge]]
                modId = "jei"
                mandatory = false
                versionRange = "[15,)"
                side = "CLIENT"
                """);

        assertEquals(1, result.unmapped().size());
        assertEquals("[[dependencies.exampleforge]].side", result.unmapped().get(0).declaration());
        assertTrue(result.unmapped().get(0).reason().contains("单侧"), result.unmapped().get(0).reason());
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
