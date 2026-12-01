package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.unimute.contract.ClauseRegistry;
import dev.unimute.failure.FailureKind;
import dev.unimute.ir.UmIr;
import dev.unimute.schema.JsonSchemaLite;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Mixin 侧别的两条声明通道：{@code fabric.mod.json#/mixins} 的对象形式（Fabric Loader 0.15+）与
 * Mixin 配置里的 {@code client} / {@code server} 两个类清单。
 *
 * <p>两条通道都必须落到 {@link UmIr.MixinClass#side()}，而不是被当成“无影响的声明”放行：前者以前直接报
 * {@code MOD_METADATA_INVALID}（误报），后者以前把客户端 mixin 合并进同一份清单，服务端宿主上照旧应用。
 * 无法判定的取值/键仍是拒绝，但归因是加载器缺口（{@link FailureKind#LOADER_DEFECT}），不是模组缺陷。
 */
class MixinSideDeclarationTest {

    private static final String MOD_JSON_ENTRY = "fabric.mod.json";
    private static final String MIXIN_CONFIG_ENTRY = "examplemod.mixins.json";

    private static final String THREE_LISTS = """
            {
              "package": "com.example.mixin",
              "mixins": ["ExampleMixin"],
              "client": ["InjectMixin"],
              "server": ["NullableAnnotatedMixin"]
            }
            """;

    private static final String COMMON_ONLY = """
            {
              "package": "com.example.mixin",
              "mixins": ["ExampleMixin"]
            }
            """;

    private final ObjectMapper mapper = new ObjectMapper();

    // ------------------------------------------------------------ 对象形式

    @Test
    void objectFormWithClientEnvironmentNarrowsEveryClassOfThatConfig(@TempDir Path directory) throws IOException {
        Path jar = fabricMod(
                directory,
                "object-form-client.jar",
                """
                [{"config": "examplemod.mixins.json", "environment": "client"}]
                """,
                COMMON_ONLY);

        UmIr.Mod ir = converted(jar);

        assertEquals(UmIr.Side.BOTH, ir.side(), "对象形式的 environment 只收窄类级侧别，不改模组级声明");
        assertEquals(UmIr.Side.CLIENT, ir.mixins().get(0).mixins().get(0).side());
        assertTrue(ir.unmappedDeclarations().isEmpty(), "对象形式是 Fabric 官方写法，不得再记为未映射");
    }

    @Test
    void objectFormAsteriskAndAbsentEnvironmentBothMeanBothSides(@TempDir Path directory) throws IOException {
        Path asterisk = fabricMod(
                directory,
                "object-form-asterisk.jar",
                """
                [{"config": "examplemod.mixins.json", "environment": "*"}]
                """,
                COMMON_ONLY);
        Path absent = fabricMod(
                directory,
                "object-form-absent.jar",
                """
                [{"config": "examplemod.mixins.json"}]
                """,
                COMMON_ONLY);

        assertEquals(
                UmIr.Side.BOTH,
                converted(asterisk).mixins().get(0).mixins().get(0).side(),
                "\"*\" 是 Fabric 的缺省侧别");
        assertEquals(
                UmIr.Side.BOTH,
                converted(absent).mixins().get(0).mixins().get(0).side(),
                "对象形式不写 environment 时等价于 \"*\"");
    }

    @Test
    void stringFormStillMeansBothSides(@TempDir Path directory) throws IOException {
        Path jar = fabricMod(directory, "string-form.jar", """
                ["examplemod.mixins.json"]
                """, COMMON_ONLY);

        UmIr.Mod ir = converted(jar);

        assertEquals(UmIr.Side.BOTH, ir.mixins().get(0).mixins().get(0).side());
        assertTrue(ir.unmappedDeclarations().isEmpty());
    }

    @Test
    void repeatedDeclarationsOfOneConfigMergeTheirEnvironments(@TempDir Path directory) throws IOException {
        Path jar = fabricMod(
                directory,
                "object-form-merged.jar",
                """
                [
                  {"config": "examplemod.mixins.json", "environment": "client"},
                  {"config": "examplemod.mixins.json", "environment": "server"}
                ]
                """,
                THREE_LISTS);

        UmIr.Mod ir = converted(jar);

        assertEquals(1, ir.mixins().size(), "同一份配置被两条声明指向时只转换一次");
        Map<String, UmIr.Side> sides = classSides(ir);
        assertEquals(UmIr.Side.BOTH, sides.get("com.example.mixin.ExampleMixin"), "客户端 + 服务端 = 两侧");
        assertEquals(UmIr.Side.CLIENT, sides.get("com.example.mixin.InjectMixin"), "清单自带的单侧可见性不被环境合并抹平");
        assertEquals(UmIr.Side.SERVER, sides.get("com.example.mixin.NullableAnnotatedMixin"));
    }

    // ------------------------------------------------------------ client / server 类清单

    @Test
    void clientAndServerClassListsCarryTheirOwnSide(@TempDir Path directory) throws IOException {
        Path jar = fabricMod(directory, "three-lists.jar", """
                ["examplemod.mixins.json"]
                """, THREE_LISTS);

        UmIr.Mod ir = converted(jar);

        Map<String, UmIr.Side> sides = classSides(ir);
        assertEquals(UmIr.Side.BOTH, sides.get("com.example.mixin.ExampleMixin"));
        assertEquals(UmIr.Side.CLIENT, sides.get("com.example.mixin.InjectMixin"));
        assertEquals(UmIr.Side.SERVER, sides.get("com.example.mixin.NullableAnnotatedMixin"));
        assertTrue(ir.unmappedDeclarations().isEmpty());
    }

    @Test
    void neoForgeClientAndServerListsCarryTheirOwnSide(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.neoForge("neoforge-three-lists.jar", ModJarBuilder.NEOFORGE_METADATA)
                .entry(ModJarBuilder.NEOFORGE_MIXIN_CONFIG_ENTRY, THREE_LISTS)
                .classEntry("com.example.mixin.ExampleMixin")
                .classEntry("com.example.mixin.InjectMixin")
                .classEntry("com.example.mixin.NullableAnnotatedMixin")
                .modClass(
                        "com.example.neoforge.NeoExampleMod",
                        "neomod",
                        List.of(new ModJarBuilder.ConstructorSpec(true, "()V")))
                .write(directory);

        NeoForgeConverter.Outcome.Converted converted = assertInstanceOf(
                NeoForgeConverter.Outcome.Converted.class, new NeoForgeConverter().convert(jar));
        Map<String, UmIr.Side> sides = classSides(converted.ir());

        assertEquals(UmIr.Side.BOTH, sides.get("com.example.mixin.ExampleMixin"));
        assertEquals(UmIr.Side.CLIENT, sides.get("com.example.mixin.InjectMixin"));
        assertEquals(UmIr.Side.SERVER, sides.get("com.example.mixin.NullableAnnotatedMixin"));
    }

    @Test
    void environmentThatContradictsTheClassListIsACapabilityGap(@TempDir Path directory) throws IOException {
        Path jar = fabricMod(
                directory,
                "object-form-contradiction.jar",
                """
                [{"config": "examplemod.mixins.json", "environment": "client"}]
                """,
                THREE_LISTS);

        FabricConverter.Outcome.Refused refused =
                assertInstanceOf(FabricConverter.Outcome.Refused.class, new FabricConverter().convert(jar));

        assertEquals("UNMAPPED_DECLARATIONS", refused.refusal().code());
        assertEquals(
                FailureKind.LOADER_DEFECT,
                refused.refusal().kind(),
                "“配置只在客户端、清单只在服务端”的类在任何宿主上都不生效，v1 的 side 表达不了它是我们的缺口");
        assertTrue(
                refused.refusal().detail().contains("server"),
                "拒绝理由必须点名互斥的是哪一份清单: " + refused.refusal().detail());
    }

    // ------------------------------------------------------------ 归因

    @Test
    void unknownEnvironmentValueIsALoaderGapNotAModDefect(@TempDir Path directory) throws IOException {
        Path jar = fabricMod(
                directory,
                "object-form-bad-environment.jar",
                """
                [{"config": "examplemod.mixins.json", "environment": "both"}]
                """,
                COMMON_ONLY);

        FabricConverter.Outcome.Refused refused =
                assertInstanceOf(FabricConverter.Outcome.Refused.class, new FabricConverter().convert(jar));

        assertEquals("UNMAPPED_DECLARATIONS", refused.refusal().code());
        assertEquals(FailureKind.LOADER_DEFECT, refused.refusal().kind());
        assertTrue(
                refused.refusal().detail().contains("environment=\"both\""),
                "拒绝理由必须点名那个无法判定的取值: " + refused.refusal().detail());
    }

    @Test
    void unknownObjectKeyIsALoaderGapNotAModDefect(@TempDir Path directory) throws IOException {
        Path jar = fabricMod(
                directory,
                "object-form-extra-key.jar",
                """
                [{"config": "examplemod.mixins.json", "environment": "client", "weave": "nope"}]
                """,
                COMMON_ONLY);

        // 用例名说的事与断言此前不一致：名字写「是加载器的缺口」，断言却钉「整件拒绝」。
        // 按既定口径（缺口是债、不硬拒）走后者，制品继续转换、键落进缺口台账并点名。
        FabricConverter.Outcome.Converted converted = assertInstanceOf(
                FabricConverter.Outcome.Converted.class,
                new FabricConverter().convert(jar),
                "没有映射的对象键是能力缺口，不是制品缺陷：不许整件拒绝");

        assertTrue(
                converted.gaps().stream()
                        .anyMatch(gap -> gap.declaration().equals("mixins[0].weave")
                                && gap.code().equals("METADATA_KEY_UNSUPPORTED")),
                "缺口要挂在那个没有映射的键上：「" + "weave" + "」没有被点名：" + converted.gaps());
        assertEquals(1, converted.ir().mixins().size(), "配置本身照旧被承载");
    }

    @Test
    void objectFormWithoutConfigIsAModDefectPinnedToTheMissingField(@TempDir Path directory) throws IOException {
        Path jar = fabricMod(
                directory,
                "object-form-no-config.jar",
                """
                [{"environment": "client"}]
                """,
                COMMON_ONLY);

        FabricConverter.Outcome.Refused refused =
                assertInstanceOf(FabricConverter.Outcome.Refused.class, new FabricConverter().convert(jar));

        assertEquals("MOD_METADATA_INVALID", refused.refusal().code());
        assertEquals(FailureKind.MOD_DEFECT, refused.refusal().kind(), "对象形式缺 config 是真的写坏了，仍然归模组缺陷");
        assertTrue(refused.refusal().detail().contains("config"));
    }

    // ------------------------------------------------------------ schema

    @Test
    void classSideIsSerializedAndValidatesAgainstTheSchema(@TempDir Path directory) throws IOException {
        Path jar = fabricMod(directory, "schema-side.jar", """
                [{"config": "examplemod.mixins.json", "environment": "client"}]
                """, COMMON_ONLY);

        JsonNode json = mapper.valueToTree(converted(jar));

        assertEquals("CLIENT", json.get("mixins").get(0).get("mixins").get(0).get("side").asText());
        List<String> problems = JsonSchemaLite.validate(
                ClauseRegistry.resolveRepositoryRoot().resolve("schema/umir-v1.schema.json"), json);
        assertTrue(problems.isEmpty(), () -> "中间表示不符合 schema: " + problems);
        assertFalse(json.toString().contains(directory.toString()));
    }

    // ------------------------------------------------------------ 样本构造

    private static Path fabricMod(
            Path directory, String fileName, String mixinsDeclaration, String mixinConfig) throws IOException {
        String metadata = """
                {
                  "schemaVersion": 1,
                  "id": "examplemod",
                  "version": "1.0.0",
                  "mixins": %s
                }
                """.formatted(mixinsDeclaration);
        return FabricFixtures.mod(fileName, metadata)
                .json(MIXIN_CONFIG_ENTRY, mixinConfig)
                .classEntry("com.example.mixin.ExampleMixin")
                .classEntry("com.example.mixin.InjectMixin")
                .classEntry("com.example.mixin.NullableAnnotatedMixin")
                .write(directory);
    }

    private static UmIr.Mod converted(Path jar) throws IOException {
        FabricConverter.Outcome.Converted converted = assertInstanceOf(
                FabricConverter.Outcome.Converted.class, new FabricConverter().convert(jar));
        return converted.ir();
    }

    private static Map<String, UmIr.Side> classSides(UmIr.Mod ir) {
        Map<String, UmIr.Side> sides = new LinkedHashMap<>();
        for (UmIr.MixinConfig config : ir.mixins()) {
            for (UmIr.MixinClass mixinClass : config.mixins()) {
                sides.put(mixinClass.className(), mixinClass.side());
            }
        }
        return sides;
    }
}
