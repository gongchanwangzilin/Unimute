package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.unimute.contract.ClauseRegistry;
import dev.unimute.failure.FailureKind;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.ir.UmIr;
import dev.unimute.schema.JsonSchemaLite;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * NeoForge 转换器的输入输出契约：{@code META-INF/neoforge.mods.toml} 的身份、{@code @Mod} 入口点、
 * {@code [[mixins]]} 配置与 M3 依赖映射，以及每一条拒绝路径的具体失败码。
 */
class NeoForgeConverterTest {

    private static final Path SCHEMA = ClauseRegistry.resolveRepositoryRoot().resolve("schema/umir-v1.schema.json");
    private static final String MOD_CLASS = "com.example.neoforge.NeoExampleMod";
    private static final String MODS_TOML = "META-INF/neoforge.mods.toml";

    private final ObjectMapper mapper = new ObjectMapper();
    private final NeoForgeConverter converter = new NeoForgeConverter();

    @Test
    void convertsNeoForgeModIntoCompleteIr(@TempDir Path directory) throws IOException {
        Path jar = neoForgeJar(directory, ModJarBuilder.NEOFORGE_METADATA);

        UmIr.Mod ir = converted(jar);

        assertEquals(UmIr.VERSION, ir.umirVersion());
        assertEquals("NEOFORGE", ir.sourceLoader());
        assertEquals("neomod", ir.mod().id());
        assertEquals("1.2.3", ir.mod().version());
        assertEquals("Neo Example Mod", ir.mod().name());
        assertEquals("neomod-1.2.3.jar", ir.artifact().fileName());
        assertEquals(Files.size(jar), ir.artifact().sizeBytes());

        assertEquals(1, ir.entrypoints().size());
        UmIr.Entrypoint entrypoint = ir.entrypoints().get(0);
        assertEquals(UmIr.Slot.INIT, entrypoint.slot());
        assertEquals(MOD_CLASS, entrypoint.className());
        assertEquals("<init>", entrypoint.methodName());
        assertEquals("()V", entrypoint.descriptor());
        assertEquals("net.neoforged.fml.common.Mod", entrypoint.sourceInterface());
        assertEquals("com/example/neoforge/NeoExampleMod.class", entrypoint.classEntry());
        assertEquals("com/example/neoforge/NeoExampleMod.class", entrypoint.origin().path());
        assertEquals("NEOFORGE", entrypoint.origin().loader());
        assertTrue(entrypoint.origin().pointer().contains("@Mod"), "入口点必须能指回 @Mod 注解的位置");

        assertEquals(1, ir.mixins().size());
        UmIr.MixinConfig mixinConfig = ir.mixins().get(0);
        assertEquals("neomod.mixins.json", mixinConfig.configId());
        assertEquals("com.example.mixin", mixinConfig.packageName());
        assertEquals("neomod.mixins.json", mixinConfig.origin().path(), "Mixin 声明派生自配置本身");
        assertTrue(mixinConfig.origin().pointer().startsWith(MODS_TOML + "#line "), "指针必须指回 [[mixins]] 的声明行");
        assertEquals(1, mixinConfig.mixins().size());
        UmIr.MixinClass mixinClass = mixinConfig.mixins().get(0);
        assertEquals("com.example.mixin.ExampleMixin", mixinClass.className());
        assertEquals(1, mixinClass.injectionTargets().size());
        assertEquals("net.minecraft.client.MinecraftClient", mixinClass.injectionTargets().get(0).targetClass());
        assertEquals("tick()V", mixinClass.injectionTargets().get(0).member());
        assertEquals(UmIr.InjectionStrategy.OVERWRITE, mixinClass.injectionTargets().get(0).strategy());

        assertEquals(
                List.of("neoforge"),
                ir.dependencies().stream().map(UmIr.Dependency::modId).toList(),
                "依赖声明必须来自 M3 的映射结果");
        UmIr.Dependency dependency = ir.dependencies().get(0);
        assertEquals(UmIr.DependencyKind.REQUIRED, dependency.kind());
        assertEquals("[21.1,22)", dependency.versionRange(), "版本范围逐字符保留，不做区间求解");
        assertEquals("NEOFORGE", dependency.origin().loader());
        assertEquals(MODS_TOML, dependency.origin().path());
        assertTrue(dependency.origin().pointer().contains("[[dependencies.neomod]]"));

        assertTrue(ir.unmappedDeclarations().isEmpty(), "完整转换不应产生未映射声明");

        JsonNode json = mapper.valueToTree(ir);
        List<String> problems = JsonSchemaLite.validate(SCHEMA, json);
        assertTrue(problems.isEmpty(), () -> "中间表示不符合 schema: " + problems);
    }

    @Test
    void outputIsIdenticalAcrossRuns(@TempDir Path directory) throws IOException {
        Path jar = neoForgeJar(directory, ModJarBuilder.NEOFORGE_METADATA);

        UmIr.Mod first = converted(jar);
        UmIr.Mod second = converted(jar);

        assertEquals(first, second, "同一输入两次转换必须得到相等的中间表示");
        assertEquals(mapper.writeValueAsString(first), mapper.writeValueAsString(second));
    }

    @Test
    void refusesArtifactWithoutModsToml(@TempDir Path directory) throws IOException {
        Path plain = ModJarBuilder.write(
                directory,
                "plain.jar",
                Map.of("com/example/mixin/ExampleMixin.class", ModJarBuilder.classBytes("com.example.mixin.ExampleMixin")));

        LoadRefusal refusal = refusal(plain);

        assertEquals("NOT_A_NEOFORGE_MOD_ARTIFACT", refusal.code());
        assertEquals(FailureKind.MOD_DEFECT, refusal.kind());
    }

    @Test
    void refusesWhenModsTableIsAbsent(@TempDir Path directory) throws IOException {
        LoadRefusal refusal = refusal(neoForgeJar(
                directory,
                """
                modLoader="javafml"
                loaderVersion="[4,)"

                [[mixins]]
                config="neomod.mixins.json"
                """));

        assertEquals("NEOFORGE_MOD_METADATA_MISSING_FIELD", refusal.code());
        assertEquals(FailureKind.MOD_DEFECT, refusal.kind());
        assertTrue(refusal.detail().contains("[[mods]]"));
    }

    @Test
    void refusesWhenModsTableLacksVersion(@TempDir Path directory) throws IOException {
        LoadRefusal refusal = refusal(neoForgeJar(
                directory,
                """
                modLoader="javafml"

                [[mods]]
                modId="neomod"
                """));

        assertEquals("NEOFORGE_MOD_METADATA_MISSING_FIELD", refusal.code());
        assertTrue(refusal.detail().contains("version"), "拒绝理由必须点名缺失的字段");
    }

    @Test
    void refusesWhenModIdViolatesThePlatformPattern(@TempDir Path directory) throws IOException {
        LoadRefusal refusal = refusal(neoForgeJar(directory, ModJarBuilder.NEOFORGE_METADATA.replace("modId=\"neomod\"", "modId=\"Neo Mod\"")));

        assertEquals("NEOFORGE_MOD_METADATA_INVALID", refusal.code());
        assertTrue(refusal.detail().contains("Neo Mod"));
    }

    @Test
    void refusesWhenMoreThanOneModsTable(@TempDir Path directory) throws IOException {
        LoadRefusal refusal = refusal(neoForgeJar(
                directory,
                """
                modLoader="javafml"

                [[mods]]
                modId="neomod"
                version="1.2.3"

                [[mods]]
                modId="neomod_extra"
                version="1.0.0"
                """));

        assertEquals("NEOFORGE_MOD_METADATA_INVALID", refusal.code());
        assertTrue(refusal.detail().contains("[[mods]]"));
    }

    @Test
    void refusesWhenNoClassCarriesTheModAnnotation(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.neoForge("neomod-1.2.3.jar", ModJarBuilder.NEOFORGE_METADATA).write(directory);

        LoadRefusal refusal = refusal(jar);

        assertEquals("NEOFORGE_ENTRYPOINT_ABSENT", refusal.code());
        assertEquals(FailureKind.MOD_DEFECT, refusal.kind());
    }

    @Test
    void refusesWhenTwoClassesCarryTheModAnnotation(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.neoForge("neomod-1.2.3.jar", ModJarBuilder.NEOFORGE_METADATA)
                .modClass(MOD_CLASS, "neomod", true)
                .modClass("com.example.neoforge.SecondNeoMod", "neomod", true)
                .write(directory);

        LoadRefusal refusal = refusal(jar);

        assertEquals("NEOFORGE_ENTRYPOINT_AMBIGUOUS", refusal.code());
        assertTrue(refusal.detail().contains(MOD_CLASS));
        assertTrue(refusal.detail().contains("com.example.neoforge.SecondNeoMod"));
    }

    @Test
    void refusesWhenTheModClassHasNoPublicNoArgConstructor(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.neoForge("neomod-1.2.3.jar", ModJarBuilder.NEOFORGE_METADATA)
                .modClass(MOD_CLASS, "neomod", false)
                .write(directory);

        LoadRefusal refusal = refusal(jar);

        assertEquals("NEOFORGE_ENTRYPOINT_NO_DEFAULT_CONSTRUCTOR", refusal.code());
        assertTrue(refusal.detail().contains("<init>(Ljava/lang/String;)V"), "拒绝理由必须写出实测构造器");
    }

    @Test
    void refusesWhenTheModAnnotationDisagreesWithTheTomlIdentity(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.neoForge("neomod-1.2.3.jar", ModJarBuilder.NEOFORGE_METADATA)
                .modClass(MOD_CLASS, "othermod", true)
                .write(directory);

        LoadRefusal refusal = refusal(jar);

        assertEquals("NEOFORGE_ENTRYPOINT_MOD_ID_MISMATCH", refusal.code());
        assertTrue(refusal.detail().contains("othermod"));
        assertTrue(refusal.detail().contains("neomod"));
    }

    @Test
    void refusesWhenTheMixinConfigIsAbsentFromTheArtifact(@TempDir Path directory) throws IOException {
        LoadRefusal refusal = refusal(neoForgeJar(
                directory, ModJarBuilder.NEOFORGE_METADATA.replace("\"neomod.mixins.json\"", "\"absent.mixins.json\"")));

        assertEquals("MIXIN_CONFIG_ABSENT", refusal.code());
        assertTrue(refusal.detail().contains("absent.mixins.json"));
    }

    @Test
    void refusesWhenTheMixinConfigIsNotJson(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.neoForge("neomod-1.2.3.jar", ModJarBuilder.NEOFORGE_METADATA)
                .entry(ModJarBuilder.NEOFORGE_MIXIN_CONFIG_ENTRY, "{ this is not json")
                .modClass(MOD_CLASS, "neomod", true)
                .write(directory);

        LoadRefusal refusal = refusal(jar);

        assertEquals("MIXIN_CONFIG_UNREADABLE", refusal.code());
    }

    @Test
    void refusesWhenTheMixinConfigLacksAPackage(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.neoForge("neomod-1.2.3.jar", ModJarBuilder.NEOFORGE_METADATA)
                .entry(ModJarBuilder.NEOFORGE_MIXIN_CONFIG_ENTRY, """
                        {"required": true, "mixins": ["ExampleMixin"]}
                        """)
                .modClass(MOD_CLASS, "neomod", true)
                .write(directory);

        LoadRefusal refusal = refusal(jar);

        assertEquals("MIXIN_CONFIG_MISSING_FIELD", refusal.code());
        assertTrue(refusal.detail().contains("package"));
    }

    @Test
    void refusesWhenATomlTableBlockHasNoUmIrMapping(@TempDir Path directory) throws IOException {
        NeoForgeConverter.Outcome.Refused refused = refused(neoForgeJar(directory, ModJarBuilder.NEOFORGE_METADATA + """

                [[accessTransformers]]
                file="neomod.at"
                """));

        assertEquals("UNMAPPED_DECLARATIONS", refused.refusal().code());
        assertEquals(FailureKind.LOADER_DEFECT, refused.refusal().kind());
        assertEquals("CLS-006", refused.refusal().clause());
        assertTrue(refused.refusal().detail().contains("[[accessTransformers]]"));
        UmIr.Mod audit = refused.auditIr().orElseThrow();
        assertEquals(1, audit.unmappedDeclarations().size());
        assertEquals("[[accessTransformers]]", audit.unmappedDeclarations().get(0).declaration());
        assertTrue(audit.unmappedDeclarations().get(0).pointer().startsWith(MODS_TOML + "#lines "));
    }

    @Test
    void refusesWhenAModsKeyHasNoUmIrMapping(@TempDir Path directory) throws IOException {
        LoadRefusal refusal = refusal(neoForgeJar(
                directory,
                ModJarBuilder.NEOFORGE_METADATA.replace("displayName=\"Neo Example Mod\"", "clientSideOnly=\"true\"")));

        assertEquals("UNMAPPED_DECLARATIONS", refusal.code());
        assertTrue(refusal.detail().contains("[[mods]].clientSideOnly"));
    }

    @Test
    void carriesTheDependencyMapperUnmappedDeclarationsVerbatim(@TempDir Path directory) throws IOException {
        NeoForgeConverter.Outcome.Refused refused = refused(neoForgeJar(
                directory,
                ModJarBuilder.NEOFORGE_METADATA.replace(
                        "versionRange=\"[21.1,22)\"", "versionRange=\"[21.1,22)\"\nside=\"CLIENT\"")));

        assertEquals("UNMAPPED_DECLARATIONS", refused.refusal().code());
        assertTrue(refused.refusal().detail().contains("side"));

        UmIr.Mod audit = refused.auditIr().orElseThrow();
        List<String> declarations = audit.unmappedDeclarations().stream()
                .map(UmIr.UnmappedDeclaration::declaration)
                .toList();
        assertEquals(List.of("[[dependencies.neomod]].side"), declarations, "M3 的未映射项必须原样进入 IR");
        assertEquals(
                List.of("neoforge"),
                audit.dependencies().stream().map(UmIr.Dependency::modId).toList(),
                "已映射的声明必须保留在审计 IR 里，不得因为同块有未映射字段而丢弃");
    }

    @Test
    void refusesWhenADependencyBlockBelongsToAnotherModId(@TempDir Path directory) throws IOException {
        LoadRefusal refusal = refusal(neoForgeJar(
                directory,
                ModJarBuilder.NEOFORGE_METADATA.replace("[[dependencies.neomod]]", "[[dependencies.othermod]]")));

        assertEquals("UNMAPPED_DECLARATIONS", refusal.code());
        assertTrue(refusal.detail().contains("[[dependencies.othermod]]"));
    }

    @Test
    void refusesWhenTheLoaderIsNotJavaFml(@TempDir Path directory) throws IOException {
        LoadRefusal refusal = refusal(neoForgeJar(
                directory, ModJarBuilder.NEOFORGE_METADATA.replace("modLoader=\"javafml\"", "modLoader=\"lowcodefml\"")));

        assertEquals("UNMAPPED_DECLARATIONS", refusal.code());
        assertTrue(refusal.detail().contains("modLoader=lowcodefml"));
    }

    @Test
    void keepsNullDisplayNameWhenTheModsTableHasNoDisplayName(@TempDir Path directory) throws IOException {
        Path jar = neoForgeJar(
                directory,
                ModJarBuilder.NEOFORGE_METADATA.replace("displayName=\"Neo Example Mod\"\n", ""));

        UmIr.Mod ir = converted(jar);

        assertNull(ir.mod().name(), "没有 displayName 时 name 必须为 null，而不是空字符串或缺省填值");
        assertTrue(ir.unmappedDeclarations().isEmpty());
    }

    private Path neoForgeJar(Path directory, String toml) throws IOException {
        return ModJarBuilder.neoForge("neomod-1.2.3.jar", toml)
                .modClass(MOD_CLASS, "neomod", true)
                .write(directory);
    }

    private UmIr.Mod converted(Path jar) throws IOException {
        NeoForgeConverter.Outcome.Converted converted = assertInstanceOf(
                NeoForgeConverter.Outcome.Converted.class, converter.convert(jar));
        return converted.ir();
    }

    private LoadRefusal refusal(Path jar) throws IOException {
        return assertInstanceOf(NeoForgeConverter.Outcome.Refused.class, converter.convert(jar))
                .refusal();
    }

    private NeoForgeConverter.Outcome.Refused refused(Path jar) throws IOException {
        return assertInstanceOf(NeoForgeConverter.Outcome.Refused.class, converter.convert(jar));
    }
}
