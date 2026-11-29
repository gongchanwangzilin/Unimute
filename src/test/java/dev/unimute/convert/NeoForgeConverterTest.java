package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.unimute.contract.ClauseRegistry;
import dev.unimute.depend.NeoForgeModsToml;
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

    /** 合法 TOML 的行内表写法：{@code mods = [{...}]} 必须按 mods 表解析，不得判缺字段。 */
    @Test
    void inlineModsTableIsParsedAsAModsTable(@TempDir Path directory) throws IOException {
        String toml = """
                modLoader = "javafml"
                loaderVersion = "[1,)"
                license = "MIT"
                mods = [{ modId = "neomod", version = "1.2.3" }]
                """;
        Path jar = neoForgeJar(directory, toml);

        UmIr.Mod mod = converted(jar);

        assertEquals("neomod", mod.mod().id());
        assertEquals("1.2.3", mod.mod().version());
    }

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
        assertEquals("[47.1,48)", dependency.versionRange(), "版本范围逐字符保留，不做区间求解");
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
    void refusesWhenTheModClassHasNoPublicConstructor(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.neoForge("neomod-1.2.3.jar", ModJarBuilder.NEOFORGE_METADATA)
                .modClass(MOD_CLASS, "neomod", List.of(new ModJarBuilder.ConstructorSpec(false, "()V")))
                .write(directory);

        LoadRefusal refusal = refusal(jar);

        assertEquals("NEOFORGE_ENTRYPOINT_CONSTRUCTOR_NOT_UNIQUE", refusal.code());
        assertTrue(refusal.detail().contains("private <init>()V"), "拒绝理由必须写出实测构造器");
    }

    @Test
    void refusesWhenTheModClassHasMoreThanOnePublicConstructor(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.neoForge("neomod-1.2.3.jar", ModJarBuilder.NEOFORGE_METADATA)
                .modClass(
                        MOD_CLASS,
                        "neomod",
                        List.of(
                                new ModJarBuilder.ConstructorSpec(true, "()V"),
                                new ModJarBuilder.ConstructorSpec(
                                        true, "(Lnet/neoforged/bus/api/IEventBus;)V")))
                .write(directory);

        LoadRefusal refusal = refusal(jar);

        assertEquals("NEOFORGE_ENTRYPOINT_CONSTRUCTOR_NOT_UNIQUE", refusal.code());
        assertTrue(refusal.detail().contains("()V"), refusal.detail());
        assertTrue(refusal.detail().contains("(Lnet/neoforged/bus/api/IEventBus;)V"), refusal.detail());
    }

    /**
     * 零个 public 构造器、但不止一个 private 构造器：detail 必须把**实测到的每一个**构造器都列出来
     * （可见性 + 描述符），且列表顺序确定。
     *
     * <p>复核项 22 要求「零个 / 多个 public 构造器必须拒绝」这件事始终有用例；本条补的是上一轮只测了
     * 单个 private 构造器的情形——拒绝理由必须能让人看出宿主到底看见了什么，而不是只报一个计数。
     */
    @Test
    void refusesWhenEveryConstructorIsPrivateAndListsEachMeasuredOne(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.neoForge("neomod-1.2.3.jar", ModJarBuilder.NEOFORGE_METADATA)
                .modClass(
                        MOD_CLASS,
                        "neomod",
                        List.of(
                                new ModJarBuilder.ConstructorSpec(false, "(Ljava/lang/String;)V"),
                                new ModJarBuilder.ConstructorSpec(false, "()V")))
                .write(directory);

        LoadRefusal refusal = refusal(jar);

        assertEquals("NEOFORGE_ENTRYPOINT_CONSTRUCTOR_NOT_UNIQUE", refusal.code());
        assertEquals(FailureKind.MOD_DEFECT, refusal.kind());
        assertTrue(refusal.detail().contains("有 0 个 public 构造器"), refusal.detail());
        assertTrue(refusal.detail().contains("private <init>()V"), "detail 必须列出实测构造器: " + refusal.detail());
        assertTrue(
                refusal.detail().contains("private <init>(Ljava/lang/String;)V"),
                "detail 必须列出每一个实测构造器，而不只是计数: " + refusal.detail());
        assertEquals(refusal.detail(), refusal(jar).detail(), "构造器列表顺序必须与调用顺序无关");
    }

    @Test
    void mapsTheMeasuredConstructorDescriptorInsteadOfAssumingNoArgsConstructor(@TempDir Path directory)
            throws IOException {
        Path jar = ModJarBuilder.neoForge("neomod-1.2.3.jar", ModJarBuilder.NEOFORGE_METADATA)
                .modClass(
                        MOD_CLASS,
                        "neomod",
                        List.of(new ModJarBuilder.ConstructorSpec(
                                true, "(Lnet/neoforged/bus/api/IEventBus;Lnet/neoforged/fml/ModContainer;)V")))
                .write(directory);

        UmIr.Mod ir = converted(jar);

        UmIr.Entrypoint entrypoint = ir.entrypoints().get(0);
        assertEquals("<init>", entrypoint.methodName());
        assertEquals(
                "(Lnet/neoforged/bus/api/IEventBus;Lnet/neoforged/fml/ModContainer;)V",
                entrypoint.descriptor(),
                "入口点描述符必须是字节码里实测的那个，而不是我们编的 ()V");
        assertTrue(ir.unmappedDeclarations().isEmpty());
    }

    @Test
    void resolvesFileJarVersionFromTheManifest(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.neoForge(
                        "neomod-1.2.3.jar",
                        ModJarBuilder.NEOFORGE_METADATA.replace("version=\"1.2.3\"", "version=\"${file.jarVersion}\""))
                .modClass(MOD_CLASS, "neomod", true)
                .manifest("1.2.3+build.9")
                .write(directory);

        UmIr.Mod ir = converted(jar);

        assertEquals("1.2.3+build.9", ir.mod().version(), "版本号必须来自 MANIFEST 的 Implementation-Version");
    }

    @Test
    void refusesFileJarVersionWithoutAManifest(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.neoForge(
                        "neomod-1.2.3.jar",
                        ModJarBuilder.NEOFORGE_METADATA.replace("version=\"1.2.3\"", "version=\"${file.jarVersion}\""))
                .modClass(MOD_CLASS, "neomod", true)
                .write(directory);

        LoadRefusal refusal = refusal(jar);

        assertEquals("NEOFORGE_MOD_VERSION_PLACEHOLDER_UNRESOLVED", refusal.code());
        assertTrue(refusal.detail().contains("${file.jarVersion}"), refusal.detail());
        assertTrue(refusal.detail().contains(ModJarBuilder.MANIFEST_ENTRY), refusal.detail());
    }

    @Test
    void refusesFileJarVersionWhenTheManifestLacksImplementationVersion(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.neoForge(
                        "neomod-1.2.3.jar",
                        ModJarBuilder.NEOFORGE_METADATA.replace("version=\"1.2.3\"", "version=\"${file.jarVersion}\""))
                .modClass(MOD_CLASS, "neomod", true)
                .entry(ModJarBuilder.MANIFEST_ENTRY, "Manifest-Version: 1.0\r\nImplementation-Title: neomod\r\n\r\n")
                .write(directory);

        LoadRefusal refusal = refusal(jar);

        assertEquals("NEOFORGE_MOD_VERSION_PLACEHOLDER_UNRESOLVED", refusal.code());
        assertTrue(refusal.detail().contains("Implementation-Version"), refusal.detail());
    }

    @Test
    void refusesAnUndefinedVersionPlaceholder(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.neoForge(
                        "neomod-1.2.3.jar",
                        ModJarBuilder.NEOFORGE_METADATA.replace("version=\"1.2.3\"", "version=\"${gradle.version}\""))
                .modClass(MOD_CLASS, "neomod", true)
                .manifest("1.2.3")
                .write(directory);

        LoadRefusal refusal = refusal(jar);

        assertEquals("NEOFORGE_MOD_VERSION_PLACEHOLDER_UNSUPPORTED", refusal.code());
        assertTrue(refusal.detail().contains("${gradle.version}"), refusal.detail());
    }

    @Test
    void stripsInlineCommentsAndAcceptsMultilineLiteralDescriptions(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.neoForge(
                        "neomod-1.2.3.jar",
                        """
                        modLoader="javafml" #mandatory
                        loaderVersion="[4,)" #mandatory

                        [[mods]] #mandatory
                        modId="neomod" #mandatory
                        version="1.2.3" #mandatory
                        displayName="Neo Example Mod"
                        description='''
                        first line # not a comment
                        second line
                        '''

                        [[mixins]]
                        config="neomod.mixins.json" #mandatory

                        [[dependencies.neomod]]
                        modId="neoforge"
                        type="required" #mandatory
                        versionRange="[21.1,22)" #mandatory
                        ordering="NONE"
                        side="BOTH"
                        """)
                .modClass(MOD_CLASS, "neomod", true)
                .write(directory);

        UmIr.Mod ir = converted(jar);

        assertEquals("1.2.3", ir.mod().version());
        assertEquals("Neo Example Mod", ir.mod().name());
        assertEquals(List.of("neoforge"), ir.dependencies().stream().map(UmIr.Dependency::modId).toList());
        assertTrue(ir.unmappedDeclarations().isEmpty());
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

    @Test
    void mapsClientAndServerMixinListsLikeTheMainList(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.neoForge("neomod-1.2.3.jar", ModJarBuilder.NEOFORGE_METADATA)
                .entry(ModJarBuilder.NEOFORGE_MIXIN_CONFIG_ENTRY, """
                        {
                          "required": true,
                          "package": "com.example.mixin",
                          "compatibilityLevel": "JAVA_21",
                          "refmap": "neomod.refmap.json",
                          "minVersion": "0.8",
                          "mixins": [],
                          "client": ["ExampleMixin"],
                          "server": []
                        }
                        """)
                .modClass(MOD_CLASS, "neomod", true)
                .write(directory);

        UmIr.Mod ir = converted(jar);

        assertTrue(ir.unmappedDeclarations().isEmpty(), () -> "无行为语义的配置键不应产生未映射声明: "
                + ir.unmappedDeclarations());
        UmIr.MixinConfig config = ir.mixins().get(0);
        assertEquals(1, config.mixins().size(), "client 清单里的 Mixin 类必须真正映射进来");
        UmIr.MixinClass mixinClass = config.mixins().get(0);
        assertEquals("com.example.mixin.ExampleMixin", mixinClass.className());
        assertEquals(1, mixinClass.injectionTargets().size());
        assertEquals("net.minecraft.client.MinecraftClient", mixinClass.injectionTargets().get(0).targetClass());
        assertEquals("tick()V", mixinClass.injectionTargets().get(0).member());
    }

    @Test
    void carriesInjectorsDefaultRequireAsTheConfigRequiredFlag(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.neoForge("neomod-1.2.3.jar", ModJarBuilder.NEOFORGE_METADATA)
                .entry(ModJarBuilder.NEOFORGE_MIXIN_CONFIG_ENTRY, """
                        {
                          "package": "com.example.mixin",
                          "mixins": ["ExampleMixin"],
                          "injectors": {"defaultRequire": 0}
                        }
                        """)
                .modClass(MOD_CLASS, "neomod", true)
                .write(directory);

        UmIr.Mod ir = converted(jar);

        assertTrue(ir.unmappedDeclarations().isEmpty(), () -> "injectors.defaultRequire 必须被承载而不是拒绝: "
                + ir.unmappedDeclarations());
        UmIr.MixinConfig config = ir.mixins().get(0);
        assertFalse(config.required(), "defaultRequire=0 表示该配置允许目标缺失时跳过");
        assertTrue(config.ignoredKeys().isEmpty(), "没有兼容级别/运行时下限/refmap 时不产生留痕项");
    }

    @Test
    void carriesExplicitRequiredAndLeavesATraceForIgnoredKeys(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.neoForge("neomod-1.2.3.jar", ModJarBuilder.NEOFORGE_METADATA)
                .entry(ModJarBuilder.NEOFORGE_MIXIN_CONFIG_ENTRY, """
                        {
                          "required": false,
                          "package": "com.example.mixin",
                          "mixins": ["ExampleMixin"],
                          "injectors": {"defaultRequire": 1},
                          "minVersion": "0.8",
                          "compatibilityLevel": "JAVA_21",
                          "refmap": "neomod.refmap.json"
                        }
                        """)
                .modClass(MOD_CLASS, "neomod", true)
                .write(directory);

        UmIr.Mod ir = converted(jar);

        assertTrue(ir.unmappedDeclarations().isEmpty(), () -> "无行为语义的键必须已识别并留痕: "
                + ir.unmappedDeclarations());
        UmIr.MixinConfig config = ir.mixins().get(0);
        assertFalse(config.required(), "配置自身的 required 优先于 injectors.defaultRequire");
        assertEquals(List.of("compatibilityLevel", "minVersion", "refmap"), config.ignoredKeys());
    }

    @Test
    void singleSideModClassIsNotTreatedAsAMissingOrAmbiguousEntrypoint(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.neoForge("neomod-1.2.3.jar", ModJarBuilder.NEOFORGE_METADATA)
                .modClass(
                        "com.example.neoforge.NeoExampleMod",
                        "neomod",
                        List.of(new ModJarBuilder.ConstructorSpec(true, "()V")))
                .modClass(
                        "com.example.neoforge.client.NeoExampleClient",
                        "neomod",
                        List.of(new ModJarBuilder.ConstructorSpec(true, "()V")),
                        List.of("CLIENT"))
                .write(directory);

        UmIr.Mod ir = converted(jar);

        assertEquals("com.example.neoforge.NeoExampleMod", ir.entrypoints().get(0).className(),
                "双侧声明的 @Mod 类是整合宿主上的入口点，单侧声明按单侧处理");
    }

    @Test
    void refusesAMixinClassListedInTwoLists(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.neoForge("neomod-1.2.3.jar", ModJarBuilder.NEOFORGE_METADATA)
                .entry(ModJarBuilder.NEOFORGE_MIXIN_CONFIG_ENTRY, """
                        {
                          "required": true,
                          "package": "com.example.mixin",
                          "mixins": ["ExampleMixin"],
                          "client": ["ExampleMixin"]
                        }
                        """)
                .modClass(MOD_CLASS, "neomod", true)
                .write(directory);

        LoadRefusal refusal = refusal(jar);

        assertEquals("MIXIN_CONFIG_INVALID", refusal.code());
        assertTrue(refusal.detail().contains("ExampleMixin"), refusal.detail());
    }

    @Test
    void multilineLiteralKeepsHashCharactersAndTrimsOnlyTheLeadingNewline() {
        List<NeoForgeModsToml.Statement> statements =
                NeoForgeModsToml.scan("description='''\na # b\nc\n'''\nversion=\"1.2.3\" #mandatory\n");

        assertTrue(statements.get(0) instanceof NeoForgeModsToml.Statement.Field, statements.toString());
        NeoForgeModsToml.Assignment.Values description = assertInstanceOf(
                NeoForgeModsToml.Assignment.Values.class,
                ((NeoForgeModsToml.Statement.Field) statements.get(0)).assignment());
        assertEquals("a # b\nc\n", description.value(), "多行 literal 里的 # 必须保留，紧跟分隔符的那一个换行被吞掉");

        NeoForgeModsToml.Assignment.Values version = assertInstanceOf(
                NeoForgeModsToml.Assignment.Values.class,
                ((NeoForgeModsToml.Statement.Field) statements.get(1)).assignment());
        assertEquals("1.2.3", version.value(), "值后面的行尾注释必须被去掉，不能进取值");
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
