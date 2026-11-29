package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.CapabilityGap;
import dev.unimute.failure.CapabilityGapCodes;
import dev.unimute.ir.UmIr;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Mixin 配置的 {@code parent}：同制品真继承，跨制品记缺口。
 *
 * <p>两个方向都来自真实制品 c2me 0.2.0+alpha.11.18：它的 14 个嵌套模块都写
 * {@code "parent": "c2me.mixins.json"}，而那份父配置在<b>外层制品</b>里——Mixin 的配置 id 是整场加载
 * 全局的。按单个制品转换看不到它，于是只能记缺口、按子配置自己的设置继续；
 * 强行拒绝会把一件正常模组判成缺陷（那是误杀，比缺口贵）。
 *
 * <p>同制品的那一半必须真的继承：父配置的 {@code package} 就是子配置类名的前缀，
 * 不继承会让子配置找不到自己的类。
 */
class MixinParentInheritanceTest {

    private static final String MOD_JSON_ENTRY = "fabric.mod.json";
    private static final String CHILD_CONFIG = "child.mixins.json";
    private static final String PARENT_CONFIG = "parent.mixins.json";

    /** 父配置在同一制品里：{@code package} 从父配置继承，子配置自己的清单照旧生效。 */
    @Test
    void parentInTheSameArtifactSuppliesMissingSettings(@TempDir Path directory) throws IOException {
        Path jar = FabricFixtures.mod("parent-local.jar", metadata(CHILD_CONFIG))
                .json(CHILD_CONFIG, """
                        {
                          "parent": "parent.mixins.json",
                          "mixins": ["ExampleMixin"]
                        }
                        """)
                .json(PARENT_CONFIG, """
                        {
                          "package": "com.example.mixin"
                        }
                        """)
                .classEntry("com.example.mixin.ExampleMixin")
                .write(directory);

        UmIr.Mod ir = converted(jar);

        assertEquals(1, ir.mixins().size());
        assertEquals("com.example.mixin", ir.mixins().get(0).packageName(), "package 必须从父配置继承");
        assertEquals(
                "com.example.mixin.ExampleMixin",
                ir.mixins().get(0).mixins().get(0).className(),
                "继承来的 package 参与类名解析");
    }

    /** 父配置在别的制品里：记一条 {@code mixinConfig.parent} 缺口，转换继续，不拒绝。 */
    @Test
    void parentOutsideTheArtifactIsAGapNotARefusal(@TempDir Path directory) throws IOException {
        Path jar = FabricFixtures.mod("parent-external.jar", metadata(CHILD_CONFIG))
                .json(CHILD_CONFIG, """
                        {
                          "parent": "c2me.mixins.json",
                          "package": "com.example.mixin",
                          "mixins": ["ExampleMixin"]
                        }
                        """)
                .classEntry("com.example.mixin.ExampleMixin")
                .write(directory);

        FabricConverter.Outcome.Converted converted = assertInstanceOf(
                FabricConverter.Outcome.Converted.class, new FabricConverter().convert(jar),
                "跨制品的 parent 是我们的视野边界，不是制品缺陷：不许因此拒绝");

        List<CapabilityGap> parentGaps = converted.gaps().stream()
                .filter(gap -> gap.declaration().startsWith("mixinConfig.parent"))
                .toList();
        assertEquals(1, parentGaps.size(), "必须留一条缺口痕迹，不许静默忽略");
        assertEquals(
                CapabilityGapCodes.Code.MIXIN_CONFIG_PARENT_UNSUPPORTED.code(),
                parentGaps.get(0).code(),
                "父配置解析不到有专用码，不能并进通用的元数据键缺口——两者消解条件不同");
        String reason = parentGaps.get(0).reason();
        assertTrue(reason.contains("c2me.mixins.json"), "理由要点名引用的父配置 id: " + reason);
        assertTrue(reason.contains("child.mixins.json"), "理由要点名是哪个配置引用的: " + reason);
        assertTrue(reason.contains("parent-external.jar"), "理由要点名父配置属于哪个制品（哪个文件里的哪个模块）: " + reason);
        assertEquals("com.example.mixin", converted.ir().mixins().get(0).packageName(),
                "父配置看不到时按子配置自己写的设置判定");
    }

    /** 没有 {@code parent} 的配置照旧：不产生任何 parent 相关缺口。 */
    @Test
    void absentParentLeavesNoTrace(@TempDir Path directory) throws IOException {
        Path jar = FabricFixtures.mod("no-parent.jar", metadata(CHILD_CONFIG))
                .json(CHILD_CONFIG, """
                        {
                          "package": "com.example.mixin",
                          "mixins": ["ExampleMixin"]
                        }
                        """)
                .classEntry("com.example.mixin.ExampleMixin")
                .write(directory);

        FabricConverter.Outcome.Converted converted = assertInstanceOf(
                FabricConverter.Outcome.Converted.class, new FabricConverter().convert(jar));

        assertTrue(
                converted.gaps().stream().noneMatch(gap -> gap.declaration().startsWith("mixinConfig.parent")),
                "没写 parent 时不该凭空多一条缺口");
    }

    private static String metadata(String configEntry) {
        return """
                {
                  "schemaVersion": 1,
                  "id": "examplemod",
                  "version": "1.0.0",
                  "mixins": ["%s"]
                }
                """.formatted(configEntry);
    }

    private static UmIr.Mod converted(Path jar) throws IOException {
        return assertInstanceOf(FabricConverter.Outcome.Converted.class, new FabricConverter().convert(jar)).ir();
    }
}
