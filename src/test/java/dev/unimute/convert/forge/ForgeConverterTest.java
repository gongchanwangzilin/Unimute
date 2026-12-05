package dev.unimute.convert.forge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.unimute.contract.ClauseRegistry;
import dev.unimute.convert.GapLedger;
import dev.unimute.failure.CapabilityGap;
import dev.unimute.failure.FailureKind;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.LoadReport;
import dev.unimute.failure.RefusalTally;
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
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Forge 转换器的输入输出契约：{@code META-INF/mods.toml} 的身份、{@code @Mod} 入口点、{@code [[mixins]]}
 * 与依赖映射、{@code clientSideOnly} 侧别，以及每一条拒绝路径的具体失败码。
 *
 * <p>正例每类一条（身份 / 入口点 / Mixin / 依赖 / 侧别 / 版本占位符），反例同样每类一条：
 * 每一类都有「能映射成什么」与「映射不了时拒绝成什么样」两半，缺一半就等于没钉住。
 */
class ForgeConverterTest {

    private static final Path SCHEMA = ClauseRegistry.resolveRepositoryRoot().resolve("schema/umir-v1.schema.json");
    private static final String MODS_TOML = ForgeTomlFixtures.MODS_TOML_PATH;

    private final ObjectMapper mapper = new ObjectMapper();
    private final ForgeConverter converter = new ForgeConverter();

    // ---------------------------------------------------------------- 身份

    @Test
    void convertsForgeModIntoCompleteIr(@TempDir Path directory) throws IOException {
        Path jar = ForgeTomlFixtures.minimal("exampleforge-1.0.0.jar").write(directory);

        UmIr.Mod ir = converted(jar);

        assertEquals(UmIr.VERSION, ir.umirVersion());
        assertEquals("FORGE", ir.sourceLoader());
        assertEquals("exampleforge", ir.mod().id());
        assertEquals("1.0.0", ir.mod().version());
        assertEquals("Forge Example Mod", ir.mod().name());
        assertEquals("exampleforge-1.0.0.jar", ir.artifact().fileName());
        assertEquals(Files.size(jar), ir.artifact().sizeBytes());
        assertEquals(UmIr.Side.BOTH, ir.side(), "没有 clientSideOnly 的 Forge 模组两侧都存在");

        assertEquals(1, ir.entrypoints().size());
        UmIr.Entrypoint entrypoint = ir.entrypoints().get(0);
        assertEquals(UmIr.Slot.INIT, entrypoint.slot());
        assertEquals(ForgeTomlFixtures.MOD_CLASS, entrypoint.className());
        assertEquals("<init>", entrypoint.methodName());
        assertEquals("()V", entrypoint.descriptor());
        assertEquals("net.minecraftforge.fml.common.Mod", entrypoint.sourceInterface());
        assertEquals("com/example/forge/ForgeExampleMod.class", entrypoint.classEntry());
        assertEquals("FORGE", entrypoint.origin().loader());
        assertTrue(entrypoint.origin().pointer().contains("@Mod"), "入口点必须能指回 @Mod 注解的位置");

        assertEquals(1, ir.mixins().size());
        UmIr.MixinConfig mixinConfig = ir.mixins().get(0);
        assertEquals(ForgeTomlFixtures.MIXIN_CONFIG_PATH, mixinConfig.configId());
        assertEquals("com.example.mixin", mixinConfig.packageName());
        assertTrue(mixinConfig.origin().pointer().startsWith(MODS_TOML + "#line "), "指针必须指回 [[mixins]] 的声明行");
        assertEquals(1, mixinConfig.mixins().size());
        assertEquals("com.example.mixin.ExampleMixin", mixinConfig.mixins().get(0).className());
        assertEquals(
                "net.minecraft.client.MinecraftClient",
                mixinConfig.mixins().get(0).injectionTargets().get(0).targetClass());

        assertEquals(
                List.of("forge"),
                ir.dependencies().stream().map(UmIr.Dependency::modId).toList(),
                "依赖声明必须来自 Forge 依赖子集的映射结果");
        UmIr.Dependency dependency = ir.dependencies().get(0);
        assertEquals(UmIr.DependencyKind.REQUIRED, dependency.kind(), "mandatory=true 就是硬依赖");
        assertEquals("[47,)", dependency.versionRange(), "版本范围逐字符保留，不做区间求解");
        assertEquals("FORGE", dependency.origin().loader());
        assertTrue(dependency.origin().pointer().contains("[[dependencies.exampleforge]]"));

        assertTrue(ir.unmappedDeclarations().isEmpty(), "完整转换不应产生未映射声明");

        JsonNode json = mapper.valueToTree(ir);
        List<String> problems = JsonSchemaLite.validate(SCHEMA, json);
        assertTrue(problems.isEmpty(), () -> "中间表示不符合 schema: " + problems);
    }

    @Test
    void outputIsIdenticalAcrossRuns(@TempDir Path directory) throws IOException {
        Path jar = ForgeTomlFixtures.minimal("exampleforge-1.0.0.jar").write(directory);

        assertEquals(converted(jar), converted(jar), "同一输入两次转换必须得到相等的中间表示");
        assertEquals(
                mapper.writeValueAsString(converted(jar)), mapper.writeValueAsString(converted(jar)));
    }

    // ---------------------------------------------------------------- 反例：身份

    @Test
    void refusesArtifactWithoutForgeMetadata(@TempDir Path directory) throws IOException {
        Path withoutToml = ModJarBuilder.write(
                directory,
                "no-metadata.jar",
                Map.of(
                        "com/example/mixin/ExampleMixin.class",
                        ForgeTomlFixtures.classBytes("com.example.mixin.ExampleMixin")));

        LoadRefusal refusal = assertInstanceOf(
                        ForgeConverter.Outcome.Refused.class, converter.convert(withoutToml))
                .refusal();

        assertEquals("NOT_A_FORGE_MOD_ARTIFACT", refusal.code());
        assertEquals(FailureKind.MOD_DEFECT, refusal.kind());
    }

    @Test
    void refusesWhenModsTableIsAbsent(@TempDir Path directory) throws IOException {
        Path jar = ForgeTomlFixtures.withToml("exampleforge-1.0.0.jar", """
                        modLoader="javafml"
                        loaderVersion="[47,)"
                        """)
                .modClass(ForgeTomlFixtures.MOD_CLASS, "exampleforge", List.of(new ForgeTomlFixtures.ConstructorSpec(true, "()V")))
                .write(directory);

        LoadRefusal refusal = refusal(jar);

        assertEquals("FORGE_MOD_METADATA_MISSING_FIELD", refusal.code());
        assertEquals(FailureKind.MOD_DEFECT, refusal.kind());
    }

    @Test
    void aJarDeclaringTwoModsYieldsOneIrPerModId(@TempDir Path directory) throws IOException {
        // 一份 jar 声明两个 [[mods]] 是**合法元数据**：以前我们整件拒（MULTI_MOD_ARTIFACT_UNSUPPORTED），
        // 现在按 modId 各出一份 IR。这条用例钉三件事：份数、顺序与身份、以及两份 IR 指向同一个制品。
        Path jar = ForgeTomlFixtures.withToml("multi-1.0.0.jar", """
                        modLoader="javafml"
                        loaderVersion="[47,)"

                        [[mods]]
                        modId="exampleforge"
                        version="1.0.0"

                        [[mods]]
                        modId="examplestub"
                        version="0.1.0"
                        """)
                .modClass(ForgeTomlFixtures.MOD_CLASS, "exampleforge", List.of(new ForgeTomlFixtures.ConstructorSpec(true, "()V")))
                .write(directory);

        List<UmIr.Mod> irs = assertInstanceOf(ForgeConverter.Outcome.Converted.class, converter.convert(jar))
                .irs();

        assertEquals(2, irs.size(), () -> "两个 [[mods]] 必须出两份 IR: " + irs);
        assertEquals(List.of("exampleforge", "examplestub"),
                irs.stream().map(ir -> ir.mod().id()).toList(), "身份按声明顺序，不重排");
        assertEquals(irs.get(0).artifact(), irs.get(1).artifact(), "同一个 jar 的两份 IR 必须指向同一个制品");
        assertTrue(irs.get(1).entrypoints().isEmpty(), "第二个 modId 没声明 @Mod 类，它的入口点必须是空的——"
                + "不许把第一个模组的入口点复制过去");
    }

    // ---------------------------------------------------------------- 入口点

    @Test
    void refusesWhenModClassIsAbsent(@TempDir Path directory) throws IOException {
        Path jar = ForgeTomlFixtures.withToml(
                        "exampleforge-1.0.0.jar",
                        ForgeTomlFixtures.MINIMAL_TOML.replace("[[mixins]]\nconfig=\"examplemod.forge.mixins.json\"\n", ""))
                .classEntry("com.example.mixin.ExampleMixin")
                .write(directory);

        LoadRefusal refusal = refusal(jar);

        assertEquals("FORGE_ENTRYPOINT_ABSENT", refusal.code());
        assertTrue(refusal.detail().contains("net.minecraftforge.fml.common.Mod"), refusal.detail());
    }

    @Test
    void refusesTwoModClasses(@TempDir Path directory) throws IOException {
        Path jar = ForgeTomlFixtures.withToml("exampleforge-1.0.0.jar", """
                        modLoader="javafml"
                        [[mods]]
                        modId="exampleforge"
                        version="1.0.0"
                        """)
                .modClass(ForgeTomlFixtures.MOD_CLASS, "exampleforge", List.of(new ForgeTomlFixtures.ConstructorSpec(true, "()V")))
                .modClass("com.example.forge.SecondMod", "exampleforge", List.of(new ForgeTomlFixtures.ConstructorSpec(true, "()V")))
                .write(directory);

        assertEquals("FORGE_ENTRYPOINT_AMBIGUOUS", refusal(jar).code());
    }

    @Test
    void refusesConstructorNotUnique(@TempDir Path directory) throws IOException {
        Path jar = ForgeTomlFixtures.withToml("exampleforge-1.0.0.jar", """
                        modLoader="javafml"
                        [[mods]]
                        modId="exampleforge"
                        version="1.0.0"
                        """)
                .modClass(ForgeTomlFixtures.MOD_CLASS, "exampleforge", List.of(
                        new ForgeTomlFixtures.ConstructorSpec(true, "()V"),
                        new ForgeTomlFixtures.ConstructorSpec(true, "(Ljava/lang/String;)V")))
                .write(directory);

        LoadRefusal refusal = refusal(jar);

        assertEquals("FORGE_ENTRYPOINT_CONSTRUCTOR_NOT_UNIQUE", refusal.code());
        assertTrue(refusal.detail().contains("public <init>(Ljava/lang/String;)V"), "detail 必须写出实测构造器");
    }

    /**
     * Forge 的常规写法：无参构造器 + 收 {@code FMLJavaModLoadingContext} 的构造器并存。
     *
     * <p>Forge 1.20.1 的 {@code FMLModContainer.constructMod()} 先取
     * {@code getDeclaredConstructor(FMLJavaModLoadingContext.class)}，取不到才退回无参构造器，
     * 因此入口点记录带上下文的那个，无参构造器不会被调用——这是制品语义，不是我们的偏好。
     */
    @Test
    void loadingContextConstructorWinsOverTheNoArgOne(@TempDir Path directory) throws IOException {
        Path jar = ForgeTomlFixtures.withToml("exampleforge-1.0.0.jar", """
                        modLoader="javafml"
                        [[mods]]
                        modId="exampleforge"
                        version="1.0.0"
                        """)
                .modClass(ForgeTomlFixtures.MOD_CLASS, "exampleforge", List.of(
                        new ForgeTomlFixtures.ConstructorSpec(true, "()V"),
                        new ForgeTomlFixtures.ConstructorSpec(
                                true, "(Lnet/minecraftforge/fml/javafmlmod/FMLJavaModLoadingContext;)V")))
                .write(directory);

        ForgeConverter.Outcome.Converted outcome =
                assertInstanceOf(ForgeConverter.Outcome.Converted.class, converter.convert(jar));

        assertEquals(
                "(Lnet/minecraftforge/fml/javafmlmod/FMLJavaModLoadingContext;)V",
                outcome.ir().entrypoints().get(0).descriptor(),
                "Forge 优先调用收 FMLJavaModLoadingContext 的构造器");
        assertTrue(
                outcome.ignoredDeclarations().stream()
                        .anyMatch(item -> item.declaration().endsWith("#()V")),
                () -> "被 Forge 跳过的无参构造器必须留痕: " + outcome.ignoredDeclarations());
    }

    /** 两个 public 构造器但都不是 Forge 的那一组合：Forge 自己也没有确定优先级，我们不猜。 */
    @Test
    void constructorPairOutsideForgesRuleIsStillRefused(@TempDir Path directory) throws IOException {
        Path jar = ForgeTomlFixtures.withToml("exampleforge-1.0.0.jar", """
                        modLoader="javafml"
                        [[mods]]
                        modId="exampleforge"
                        version="1.0.0"
                        """)
                .modClass(ForgeTomlFixtures.MOD_CLASS, "exampleforge", List.of(
                        new ForgeTomlFixtures.ConstructorSpec(
                                true, "(Lnet/minecraftforge/fml/javafmlmod/FMLJavaModLoadingContext;)V"),
                        new ForgeTomlFixtures.ConstructorSpec(true, "(Ljava/lang/String;)V")))
                .write(directory);

        assertEquals("FORGE_ENTRYPOINT_CONSTRUCTOR_NOT_UNIQUE", refused(jar).refusal().code());
    }

    @Test
    void refusesModIdMismatchBetweenAnnotationAndMetadata(@TempDir Path directory) throws IOException {
        Path jar = ForgeTomlFixtures.withToml("exampleforge-1.0.0.jar", """
                        modLoader="javafml"
                        [[mods]]
                        modId="exampleforge"
                        version="1.0.0"
                        """)
                .modClass(ForgeTomlFixtures.MOD_CLASS, "otherid", List.of(new ForgeTomlFixtures.ConstructorSpec(true, "()V")))
                .write(directory);

        assertEquals("FORGE_ENTRYPOINT_MOD_ID_MISMATCH", refusal(jar).code());
    }

    @Test
    void keepsTheConstructorDescriptorFoundInBytecode(@TempDir Path directory) throws IOException {
        Path jar = ForgeTomlFixtures.withToml("exampleforge-1.0.0.jar", """
                        modLoader="javafml"
                        [[mods]]
                        modId="exampleforge"
                        version="1.0.0"
                        """)
                .modClass(ForgeTomlFixtures.MOD_CLASS, "exampleforge", List.of(
                        new ForgeTomlFixtures.ConstructorSpec(true, "(Lnet/minecraftforge/eventbus/api/IEventBus;)V")))
                .write(directory);

        UmIr.Mod ir = converted(jar);

        assertEquals(
                "(Lnet/minecraftforge/eventbus/api/IEventBus;)V",
                ir.entrypoints().get(0).descriptor(),
                "真实 Forge 模组的构造器普遍带参数，IR 必须记录实测描述符而不是编一个 ()V");
    }

    @Test
    void refusesUnreadableClassEntry(@TempDir Path directory) throws IOException {
        Path jar = ForgeTomlFixtures.withToml("exampleforge-1.0.0.jar", """
                        modLoader="javafml"
                        [[mods]]
                        modId="exampleforge"
                        version="1.0.0"
                        """)
                .write(directory);
        Path broken = directory.resolve("broken-class.jar");
        try (var zip = new java.util.zip.ZipOutputStream(Files.newOutputStream(broken))) {
            zip.putNextEntry(new java.util.zip.ZipEntry(MODS_TOML));
            zip.write(ForgeTomlFixtures.utf8("""
                    modLoader="javafml"
                    [[mods]]
                    modId="exampleforge"
                    version="1.0.0"
                    """));
            zip.closeEntry();
            zip.putNextEntry(new java.util.zip.ZipEntry("com/example/forge/Broken.class"));
            zip.write(new byte[] {(byte) 0xCA, (byte) 0xFE, (byte) 0xBA, (byte) 0xBE});
            zip.closeEntry();
        }

        LoadRefusal refusal = refusal(broken);

        assertEquals("FORGE_MOD_CLASS_UNREADABLE", refusal.code());
        assertEquals(FailureKind.MOD_DEFECT, refusal.kind());
        assertTrue(jar.toFile().exists(), "前置样本本身必须存在（失败只来自坏类文件）");
    }

    // ---------------------------------------------------------------- Mixin

    @Test
    void refusesMixinConfigThatDoesNotExist(@TempDir Path directory) throws IOException {
        Path jar = ForgeTomlFixtures.withToml("exampleforge-1.0.0.jar", """
                        modLoader="javafml"
                        [[mods]]
                        modId="exampleforge"
                        version="1.0.0"
                        [[mixins]]
                        config="missing.mixins.json"
                        """)
                .modClass(ForgeTomlFixtures.MOD_CLASS, "exampleforge", List.of(new ForgeTomlFixtures.ConstructorSpec(true, "()V")))
                .write(directory);

        assertEquals("MIXIN_CONFIG_ABSENT", refusal(jar).code());
    }

    @Test
    void mixinConfigWithoutPackageIsRefused(@TempDir Path directory) throws IOException {
        Path jar = ForgeTomlFixtures.withToml("exampleforge-1.0.0.jar", """
                        modLoader="javafml"
                        [[mods]]
                        modId="exampleforge"
                        version="1.0.0"
                        [[mixins]]
                        config="nopkg.mixins.json"
                        """)
                .entry("nopkg.mixins.json", "{\"mixins\": [\"ExampleMixin\"]}")
                .modClass(ForgeTomlFixtures.MOD_CLASS, "exampleforge", List.of(new ForgeTomlFixtures.ConstructorSpec(true, "()V")))
                .write(directory);

        assertEquals("MIXIN_CONFIG_MISSING_FIELD", refusal(jar).code());
    }

    // ---------------------------------------------------------------- 依赖

    @Test
    void optionalDependencyMapsToRecommends(@TempDir Path directory) throws IOException {
        Path jar = ForgeTomlFixtures.withToml("exampleforge-1.0.0.jar", """
                        modLoader="javafml"
                        [[mods]]
                        modId="exampleforge"
                        version="1.0.0"
                        [[dependencies.exampleforge]]
                        modId="jei"
                        mandatory=false
                        versionRange="[15,)"
                        ordering="NONE"
                        side="BOTH"
                        """)
                .modClass(ForgeTomlFixtures.MOD_CLASS, "exampleforge", List.of(new ForgeTomlFixtures.ConstructorSpec(true, "()V")))
                .write(directory);

        UmIr.Mod ir = converted(jar);

        assertEquals(1, ir.dependencies().size());
        assertEquals(UmIr.DependencyKind.RECOMMENDS, ir.dependencies().get(0).kind(), "mandatory=false 是软依赖");
        assertEquals("[15,)", ir.dependencies().get(0).versionRange());
    }

    /**
     * {@code ordering="AFTER"} 只给 mod 文件图加边，不改变「加载哪些类、注入哪里、依赖谁」；
     * 本宿主的装配顺序与声明顺序无关，因此它既不承载也不拒绝——但必须留痕（CLS-006 不允许静默丢弃）。
     */
    @Test
    void dependencyOrderingAfterIsKeptAsAnIgnoredDeclaration(@TempDir Path directory) throws IOException {
        Path jar = ForgeTomlFixtures.withToml("exampleforge-1.0.0.jar", """
                        modLoader="javafml"
                        [[mods]]
                        modId="exampleforge"
                        version="1.0.0"
                        [[dependencies.exampleforge]]
                        modId="flywheel"
                        mandatory=true
                        versionRange="[1.0,2.0)"
                        ordering="AFTER"
                        side="BOTH"
                        """)
                .modClass(ForgeTomlFixtures.MOD_CLASS, "exampleforge", List.of(new ForgeTomlFixtures.ConstructorSpec(true, "()V")))
                .write(directory);

        UmIr.Mod ir = converted(jar);

        assertEquals(1, ir.dependencies().size(), "留痕不等于丢依赖");
        ForgeConverter.Outcome.Converted outcome =
                assertInstanceOf(ForgeConverter.Outcome.Converted.class, converter.convert(jar));
        assertTrue(
                outcome.ignoredDeclarations().stream()
                        .anyMatch(item -> item.declaration().equals("[[dependencies.exampleforge]].ordering")
                                && item.reason().contains("类路径")),
                () -> "ordering=AFTER 必须留痕: " + outcome.ignoredDeclarations());
    }

    /** 比 {@code AFTER} 更可疑的形态（取值不在 Forge 的枚举内）仍然是制品格式违规。 */
    @Test
    void dependencyOrderingOutsideTheEnumIsAMetadataDefect(@TempDir Path directory) throws IOException {
        Path jar = ForgeTomlFixtures.withToml("exampleforge-1.0.0.jar", """
                        modLoader="javafml"
                        [[mods]]
                        modId="exampleforge"
                        version="1.0.0"
                        [[dependencies.exampleforge]]
                        modId="flywheel"
                        mandatory=true
                        ordering="LATER"
                        """)
                .modClass(ForgeTomlFixtures.MOD_CLASS, "exampleforge", List.of(new ForgeTomlFixtures.ConstructorSpec(true, "()V")))
                .write(directory);

        assertEquals("DEPENDENCY_METADATA_INVALID", refused(jar).refusal().code());
    }

    /**
     * 依赖块 {@code side="CLIENT"} 全表一致时，作为「这个模组只在客户端需要」的旁证落到模组侧别；
     * 逐条声明仍然留痕（UMIR 的 dependency 没有 side 字段）。
     */
    @Test
    void singleSidedDependenciesDriveModSideAndAreRecorded(@TempDir Path directory) throws IOException {
        Path jar = ForgeTomlFixtures.withToml("exampleforge-1.0.0.jar", """
                        modLoader="javafml"
                        [[mods]]
                        modId="exampleforge"
                        version="1.0.0"
                        [[dependencies.exampleforge]]
                        modId="jei"
                        mandatory=false
                        versionRange="[15,)"
                        ordering="NONE"
                        side="CLIENT"
                        """)
                .modClass(ForgeTomlFixtures.MOD_CLASS, "exampleforge", List.of(new ForgeTomlFixtures.ConstructorSpec(true, "()V")))
                .write(directory);

        ForgeConverter.Outcome.Converted outcome =
                assertInstanceOf(ForgeConverter.Outcome.Converted.class, converter.convert(jar));

        assertEquals(UmIr.Side.CLIENT, outcome.ir().side(), "单侧依赖一致时模组侧别落到该侧");
        assertTrue(
                outcome.ignoredDeclarations().stream()
                        .anyMatch(item -> item.declaration().equals("[[dependencies.exampleforge]].side")),
                () -> "逐条 side 声明必须留痕: " + outcome.ignoredDeclarations());
    }

    /** 侧别声明混排时不推定模组侧别：jei 就有 BOTH 与 CLIENT 混在一起。 */
    @Test
    void mixedDependencySidesDoNotFabricateAModSide(@TempDir Path directory) throws IOException {
        Path jar = ForgeTomlFixtures.withToml("exampleforge-1.0.0.jar", """
                        modLoader="javafml"
                        [[mods]]
                        modId="exampleforge"
                        version="1.0.0"
                        [[dependencies.exampleforge]]
                        modId="jei"
                        mandatory=true
                        side="BOTH"
                        [[dependencies.exampleforge]]
                        modId="configlib"
                        mandatory=false
                        side="CLIENT"
                        """)
                .modClass(ForgeTomlFixtures.MOD_CLASS, "exampleforge", List.of(new ForgeTomlFixtures.ConstructorSpec(true, "()V")))
                .write(directory);

        assertEquals(UmIr.Side.BOTH, converted(jar).side(), "混排的单侧声明不能把模组判成单侧");
    }

    /** 依赖块表头声明的是别的模组时，条目按声明原样承载，归属差异留痕，不做存在性假设。 */
    @Test
    void dependencyBlockOwnedByAnotherModIsCarriedAndRecorded(@TempDir Path directory) throws IOException {
        Path jar = ForgeTomlFixtures.withToml("exampleforge-1.0.0.jar", """
                        modLoader="javafml"
                        [[mods]]
                        modId="exampleforge"
                        version="1.0.0"
                        [[dependencies.exampleforge]]
                        modId="forge"
                        mandatory=true
                        versionRange="[47,)"
                        [[dependencies.virtualmod]]
                        modId="xaerolib"
                        mandatory=true
                        versionRange="[1.0,)"
                        """)
                .modClass(ForgeTomlFixtures.MOD_CLASS, "exampleforge", List.of(new ForgeTomlFixtures.ConstructorSpec(true, "()V")))
                .write(directory);

        ForgeConverter.Outcome.Converted outcome =
                assertInstanceOf(ForgeConverter.Outcome.Converted.class, converter.convert(jar));

        assertEquals(
                List.of("forge", "xaerolib"),
                outcome.ir().dependencies().stream().map(UmIr.Dependency::modId).toList(),
                "虚拟 mod id 下的依赖按声明原样承载");
        assertTrue(
                outcome.ignoredDeclarations().stream()
                        .anyMatch(item -> item.declaration().equals("[[dependencies.virtualmod]]")
                                && item.reason().contains("virtualmod")),
                () -> "归属差异必须留痕: " + outcome.ignoredDeclarations());
    }

    @Test
    void missingMandatoryIsAMetadataDefect(@TempDir Path directory) throws IOException {
        Path jar = ForgeTomlFixtures.withToml("exampleforge-1.0.0.jar", """
                        modLoader="javafml"
                        [[mods]]
                        modId="exampleforge"
                        version="1.0.0"
                        [[dependencies.exampleforge]]
                        modId="forge"
                        versionRange="[47,)"
                        """)
                .modClass(ForgeTomlFixtures.MOD_CLASS, "exampleforge", List.of(new ForgeTomlFixtures.ConstructorSpec(true, "()V")))
                .write(directory);

        LoadRefusal refusal = refusal(jar);

        assertEquals("DEPENDENCY_METADATA_INVALID", refusal.code(), "缺 mandatory 违反 Forge 的依赖块格式");
        assertEquals(FailureKind.MOD_DEFECT, refusal.kind());
    }

    // ---------------------------------------------------------------- 侧别与版本

    @Test
    void clientSideOnlyTrueMapsToClientSide(@TempDir Path directory) throws IOException {
        Path jar = ForgeTomlFixtures.withToml("exampleforge-1.0.0.jar", """
                        modLoader="javafml"
                        clientSideOnly=true
                        [[mods]]
                        modId="exampleforge"
                        version="1.0.0"
                        """)
                .modClass(ForgeTomlFixtures.MOD_CLASS, "exampleforge", List.of(new ForgeTomlFixtures.ConstructorSpec(true, "()V")))
                .write(directory);

        assertEquals(UmIr.Side.CLIENT, converted(jar).side(), "clientSideOnly=true 是 Forge 的侧别声明");
    }

    @Test
    void clientSideOnlyFalseKeepsBothSides(@TempDir Path directory) throws IOException {
        Path jar = ForgeTomlFixtures.withToml("exampleforge-1.0.0.jar", """
                        modLoader="javafml"
                        clientSideOnly=false
                        [[mods]]
                        modId="exampleforge"
                        version="1.0.0"
                        """)
                .modClass(ForgeTomlFixtures.MOD_CLASS, "exampleforge", List.of(new ForgeTomlFixtures.ConstructorSpec(true, "()V")))
                .write(directory);

        assertEquals(UmIr.Side.BOTH, converted(jar).side());
    }

    @Test
    void clientSideOnlyMustBeBoolean(@TempDir Path directory) throws IOException {
        Path jar = ForgeTomlFixtures.withToml("exampleforge-1.0.0.jar", """
                        modLoader="javafml"
                        clientSideOnly="yes"
                        [[mods]]
                        modId="exampleforge"
                        version="1.0.0"
                        """)
                .modClass(ForgeTomlFixtures.MOD_CLASS, "exampleforge", List.of(new ForgeTomlFixtures.ConstructorSpec(true, "()V")))
                .write(directory);

        LoadRefusal refusal = refusal(jar);

        assertEquals("FORGE_MOD_METADATA_INVALID", refusal.code());
        assertTrue(refusal.detail().contains("clientSideOnly"), refusal.detail());
    }

    @Test
    void versionPlaceholderResolvesFromManifest(@TempDir Path directory) throws IOException {
        Path jar = ForgeTomlFixtures.withToml("exampleforge-1.0.0.jar", """
                        modLoader="javafml"
                        [[mods]]
                        modId="exampleforge"
                        version="${file.jarVersion}"
                        """)
                .manifest("4.2.0")
                .modClass(ForgeTomlFixtures.MOD_CLASS, "exampleforge", List.of(new ForgeTomlFixtures.ConstructorSpec(true, "()V")))
                .write(directory);

        assertEquals("4.2.0", converted(jar).mod().version());
    }

    @Test
    void versionPlaceholderWithoutManifestVersionIsRefused(@TempDir Path directory) throws IOException {
        Path jar = ForgeTomlFixtures.withToml("exampleforge-1.0.0.jar", """
                        modLoader="javafml"
                        [[mods]]
                        modId="exampleforge"
                        version="${file.jarVersion}"
                        """)
                .modClass(ForgeTomlFixtures.MOD_CLASS, "exampleforge", List.of(new ForgeTomlFixtures.ConstructorSpec(true, "()V")))
                .write(directory);

        assertEquals("FORGE_MOD_VERSION_PLACEHOLDER_UNRESOLVED", refusal(jar).code());
    }

    // ---------------------------------------------------------------- 能力白名单

    @Test
    void unknownModsKeyIsUnmappedWithReason(@TempDir Path directory) throws IOException {
        Path jar = ForgeTomlFixtures.withToml("exampleforge-1.0.0.jar", """
                        modLoader="javafml"
                        [[mods]]
                        modId="exampleforge"
                        version="1.0.0"
                        license="MIT"
                        mysteryKey="whatever"
                        """)
                .modClass(ForgeTomlFixtures.MOD_CLASS, "exampleforge", List.of(new ForgeTomlFixtures.ConstructorSpec(true, "()V")))
                .write(directory);

        ForgeConverter.Outcome.Converted outcome = convertedOutcome(jar);

        assertTrue(
                outcome.irs().get(0).unmappedDeclarations().isEmpty(),
                "可加载的中间表示里 unmappedDeclarations 必须为空（schema umir-v1：非空即不许加载）");
        CapabilityGap gap = onlyGapFor(outcome, "[[mods]].mysteryKey");
        assertEquals("METADATA_KEY_UNSUPPORTED", gap.code(), "陌生元数据键挂的必须是已登记的那一枚码，不许临时编一个");
        assertTrue(gap.location().startsWith(MODS_TOML + "#line "), "缺口必须能定位回原文行号");
        assertFalse(gap.reason().isBlank(), "缺口必须带具体理由（CLS-006）");

        LoadReport.Detail line = onlyDetailFor(outcome, "[[mods]].mysteryKey");
        assertEquals("METADATA_KEY_UNSUPPORTED", line.code());
        assertEquals(
                LoadReport.Verdict.PARTIALLY_EFFECTIVE,
                LoadReport.Artifact.deriveDelivered(List.of(line)),
                "进了运行期但带债：判决是 PARTIALLY_EFFECTIVE（通过率口径里记 REFUSED 我方债），既不是完全生效也不是没进去");
    }

    @Test
    void accessTransformersTableIsUnmapped(@TempDir Path directory) throws IOException {
        Path jar = ForgeTomlFixtures.withToml("exampleforge-1.0.0.jar", """
                        modLoader="javafml"
                        [[mods]]
                        modId="exampleforge"
                        version="1.0.0"
                        [[accessTransformers]]
                        file="META-INF/accesstransformer.cfg"
                        """)
                .modClass(ForgeTomlFixtures.MOD_CLASS, "exampleforge", List.of(new ForgeTomlFixtures.ConstructorSpec(true, "()V")))
                .write(directory);

        ForgeConverter.Outcome.Converted outcome = convertedOutcome(jar);

        assertTrue(
                outcome.irs().get(0).unmappedDeclarations().isEmpty(),
                "可加载的中间表示里 unmappedDeclarations 必须为空（schema umir-v1：非空即不许加载）");
        CapabilityGap gap = onlyGapFor(outcome, "[[accessTransformers]]");
        assertEquals("ACCESS_TRANSFORMER_UNSUPPORTED", gap.code(), "访问放宽表挂的必须是已登记的那一枚码");
        assertFalse(gap.reason().isBlank(), "缺口必须带具体理由（CLS-006）");

        LoadReport.Detail line = onlyDetailFor(outcome, "[[accessTransformers]]");
        assertEquals("ACCESS_TRANSFORMER_UNSUPPORTED", line.code());
        assertEquals(
                LoadReport.Verdict.PARTIALLY_EFFECTIVE,
                LoadReport.Artifact.deriveDelivered(List.of(line)),
                "进了运行期但带债：判决是 PARTIALLY_EFFECTIVE（通过率口径里记 REFUSED 我方债），既不是完全生效也不是没进去");
    }

    /** {@code [modproperties.<modid>]} 是模组私有数据，加载器不按它判定：逐键留痕、不拒绝。 */
    @Test
    void modPropertiesTableIsRecordedKeyByKeyInsteadOfRefused(@TempDir Path directory) throws IOException {
        Path jar = ForgeTomlFixtures.withToml("exampleforge-1.0.0.jar", """
                        modLoader="javafml"
                        [[mods]]
                        modId="exampleforge"
                        version="1.0.0"
                        [modproperties.exampleforge]
                        catalogueImageIcon="icon.png"
                        """)
                .modClass(ForgeTomlFixtures.MOD_CLASS, "exampleforge", List.of(new ForgeTomlFixtures.ConstructorSpec(true, "()V")))
                .write(directory);

        ForgeConverter.Outcome.Converted outcome =
                assertInstanceOf(ForgeConverter.Outcome.Converted.class, converter.convert(jar));

        assertTrue(outcome.ir().unmappedDeclarations().isEmpty());
        assertTrue(
                outcome.ignoredDeclarations().stream()
                        .anyMatch(item -> item.declaration().equals("[modproperties.exampleforge].catalogueImageIcon")
                                && item.pointer().startsWith(MODS_TOML + "#line ")),
                () -> "modproperties 的每个键都要留痕并带行号: " + outcome.ignoredDeclarations());
    }

    /** 展示性键（含 modUrl / namespace / bannerFile / iconFile / showAsResourcePack）只留痕，不拒绝。 */
    @Test
    void presentationOnlyKeysAreRecordedButNeverRefused(@TempDir Path directory) throws IOException {
        Path jar = ForgeTomlFixtures.withToml("exampleforge-1.0.0.jar", """
                        modLoader="javafml"
                        showAsResourcePack=false
                        [[mods]]
                        modId="exampleforge"
                        version="1.0.0"
                        modUrl="https://example.invalid/mods"
                        namespace="net.example"
                        bannerFile="banner.png"
                        iconFile="icon.png"
                        provides=["examplealias"]
                        """)
                .modClass(ForgeTomlFixtures.MOD_CLASS, "exampleforge", List.of(new ForgeTomlFixtures.ConstructorSpec(true, "()V")))
                .write(directory);

        ForgeConverter.Outcome.Converted outcome =
                assertInstanceOf(ForgeConverter.Outcome.Converted.class, converter.convert(jar));

        assertTrue(outcome.ir().unmappedDeclarations().isEmpty());
        List<String> traced = outcome.ignoredDeclarations().stream()
                .map(ForgeConverter.IgnoredDeclaration::declaration)
                .toList();
        assertEquals(
                List.of(
                        "[[mods]].bannerFile",
                        "[[mods]].iconFile",
                        "[[mods]].modUrl",
                        "[[mods]].namespace",
                        "[[mods]].provides",
                        "showAsResourcePack"),
                traced,
                "每个展示性键/别名都必须留痕，且顺序固定");
    }

    /**
     * Access Transformer 两种写法都保持拒绝，但声明名稳定、理由写清「我们没实现」。
     */
    @Test
    void accessTransformersInModsTableIsACapabilityGapNotAMalformedValue(@TempDir Path directory) throws IOException {
        Path jar = ForgeTomlFixtures.withToml("exampleforge-1.0.0.jar", """
                        modLoader="javafml"
                        [[mods]]
                        modId="exampleforge"
                        version="1.0.0"
                        accessTransformers=["META-INF/accesstransformer.cfg"]
                        """)
                .modClass(ForgeTomlFixtures.MOD_CLASS, "exampleforge", List.of(new ForgeTomlFixtures.ConstructorSpec(true, "()V")))
                .write(directory);

        ForgeConverter.Outcome.Refused refused = refused(jar);

        assertEquals("UNMAPPED_DECLARATIONS", refused.refusal().code());
        UmIr.Mod audit = assertInstanceOf(UmIr.Mod.class, refused.auditIr().orElseThrow());
        assertEquals("[[mods]].accessTransformers", audit.unmappedDeclarations().get(0).declaration());
        assertTrue(
                audit.unmappedDeclarations().get(0).reason().contains("我们的能力缺口"),
                audit.unmappedDeclarations().get(0).reason());
    }

    @Test
    void presentationalKeysAreNeitherMappedNorReported(@TempDir Path directory) throws IOException {
        Path jar = ForgeTomlFixtures.withToml("exampleforge-1.0.0.jar", """
                        modLoader="javafml"
                        loaderVersion="[47,)"
                        license="MIT"
                        issueTrackerURL="https://example.invalid/issues"
                        logoFile="logo.png"
                        logoBlur=false
                        [[mods]]
                        modId="exampleforge"
                        version="1.0.0"
                        displayName="Forge Example Mod"
                        description='''
                        Multi-line description with # inside.
                        '''
                        authors="someone"
                        credits="someone else"
                        displayTest="MATCH_VERSION"
                        """)
                .modClass(ForgeTomlFixtures.MOD_CLASS, "exampleforge", List.of(new ForgeTomlFixtures.ConstructorSpec(true, "()V")))
                .write(directory);

        UmIr.Mod ir = converted(jar);

        assertTrue(ir.unmappedDeclarations().isEmpty(), "展示性键不改变加载判定，不得造成拒绝");
        assertEquals("Forge Example Mod", ir.mod().name());
    }

    @Test
    void mixinMemberAnnotationsAreCarriedAndDescriptorlessSelectorsAreStillRefused(@TempDir Path directory)
            throws IOException {
        Path jar = new ForgeTomlFixtures.Spec("memberforge-1.0.0.jar", ForgeTomlFixtures.MINIMAL_TOML)
                .entry(ForgeTomlFixtures.MIXIN_CONFIG_PATH, ForgeTomlFixtures.MIXIN_CONFIG)
                .classBytes("com.example.mixin.ExampleMixin", memberAnnotatedMixin())
                .modClass(
                        ForgeTomlFixtures.MOD_CLASS,
                        "exampleforge",
                        List.of(new ForgeTomlFixtures.ConstructorSpec(true, "()V")))
                .write(directory);

        ForgeConverter.Outcome.Refused refused = refused(jar);

        assertEquals("UNMAPPED_DECLARATIONS", refused.refusal().code());
        UmIr.Mod audit = assertInstanceOf(UmIr.Mod.class, refused.auditIr().orElseThrow());
        List<String> declarations = audit.unmappedDeclarations().stream()
                .map(UmIr.UnmappedDeclaration::declaration)
                .toList();
        assertTrue(
                declarations.contains("injection-selector-without-descriptor"),
                () -> "裸名选择器必须仍记成未映射并拒绝: " + audit.unmappedDeclarations());
        // 同族判据：@Shadow/@Final 的事实已由承载层落进 shadowMembers / finalMembers 并被三家转换器消费，
        // 它们出现在未映射清单里就是重复记账（清单非空即 CLS-006）。这里断言的是「只剩真实缺口」，
        // 不是「清单里出现了哪两个字符串」——名字会在理由被改写时漂移。
        assertFalse(
                declarations.contains("Shadow") || declarations.contains("Final"),
                () -> "@Shadow/@Final 是已承载的成员事实，不许再进未映射清单: " + audit.unmappedDeclarations());
        assertEquals(
                List.of("injection-selector-without-descriptor"),
                declarations,
                () -> "Forge 路径剩下的未映射声明只能是那条真实缺口（裸名选择器）: "
                        + audit.unmappedDeclarations());
        String selectorReason = audit.unmappedDeclarations().stream()
                .filter(item -> item.declaration().equals("injection-selector-without-descriptor"))
                .map(UmIr.UnmappedDeclaration::reason)
                .findFirst()
                .orElseThrow(() -> new AssertionError("缺少裸名选择器的拒绝条目: " + audit.unmappedDeclarations()));
        assertTrue(
                selectorReason.contains("\"tick\""),
                () -> "拒绝理由必须原样引用被拒的选择器: " + selectorReason);
    }

    /** 成员级注解 + 一条裸名选择器：Forge 路径必须与 Fabric / NeoForge 走同一套承载。 */
    private static byte[] memberAnnotatedMixin() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(
                Opcodes.V17,
                Opcodes.ACC_PUBLIC,
                "com/example/mixin/ExampleMixin",
                null,
                "java/lang/Object",
                null);
        AnnotationVisitor mixin = writer.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", true);
        AnnotationVisitor targets = mixin.visitArray("targets");
        targets.visit(null, "net.minecraft.client.MinecraftClient");
        targets.visitEnd();
        mixin.visitEnd();
        FieldVisitor name = writer.visitField(Opcodes.ACC_PRIVATE, "name", "Ljava/lang/String;", null, null);
        name.visitAnnotation("Lorg/spongepowered/asm/mixin/Shadow;", true).visitEnd();
        name.visitEnd();
        FieldVisitor count = writer.visitField(Opcodes.ACC_PRIVATE, "count", "I", null, null);
        count.visitAnnotation("Lorg/spongepowered/asm/mixin/Shadow;", true).visitEnd();
        count.visitAnnotation("Lorg/spongepowered/asm/mixin/Final;", true).visitEnd();
        count.visitEnd();
        MethodVisitor accessor = writer.visitMethod(Opcodes.ACC_PUBLIC, "getName", "()Ljava/lang/String;", null, null);
        AnnotationVisitor accessorAnnotation =
                accessor.visitAnnotation("Lorg/spongepowered/asm/mixin/gen/Accessor;", true);
        accessorAnnotation.visit("value", "name");
        accessorAnnotation.visitEnd();
        accessor.visitCode();
        accessor.visitInsn(Opcodes.ACONST_NULL);
        accessor.visitInsn(Opcodes.ARETURN);
        accessor.visitMaxs(1, 1);
        accessor.visitEnd();
        MethodVisitor inject = writer.visitMethod(Opcodes.ACC_PUBLIC, "onUpdate", "()V", null, null);
        AnnotationVisitor injectAnnotation =
                inject.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Inject;", true);
        injectAnnotation.visit("method", "tick");
        injectAnnotation.visitEnd();
        inject.visitCode();
        inject.visitInsn(Opcodes.RETURN);
        inject.visitMaxs(0, 1);
        inject.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static CapabilityGap onlyGapFor(ForgeConverter.Outcome.Converted outcome, String declarationPrefix) {
        List<CapabilityGap> matched = outcome.gaps().stream()
                .filter(gap -> gap.declaration().startsWith(declarationPrefix))
                .toList();
        assertEquals(1, matched.size(), () -> "这一条声明必须恰好记一条缺口: " + outcome.gaps());
        return matched.get(0);
    }

    private static LoadReport.Detail onlyDetailFor(ForgeConverter.Outcome.Converted outcome, String declarationPrefix) {
        List<LoadReport.Detail> matched = GapLedger.reportDetails(outcome.gaps()).stream()
                .filter(detail -> detail.subject().contains(declarationPrefix))
                .toList();
        assertEquals(1, matched.size(), () -> "启动摘要里这一条必须逐条列出: " + matched);
        return matched.get(0);
    }

    private ForgeConverter.Outcome.Converted convertedOutcome(Path jar) throws IOException {
        return assertInstanceOf(ForgeConverter.Outcome.Converted.class, converter.convert(jar));
    }

    private UmIr.Mod converted(Path jar) throws IOException {
        return assertInstanceOf(ForgeConverter.Outcome.Converted.class, converter.convert(jar))
                .ir();
    }

    private LoadRefusal refusal(Path jar) throws IOException {
        return refused(jar).refusal();
    }

    private ForgeConverter.Outcome.Refused refused(Path jar) throws IOException {
        return assertInstanceOf(ForgeConverter.Outcome.Refused.class, converter.convert(jar));
    }
}
