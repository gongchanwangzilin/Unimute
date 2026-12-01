package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import dev.unimute.failure.CapabilityGapCodes;
import dev.unimute.failure.FailureKind;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.RefusalTally;
import dev.unimute.host.LoaderPipeline;
import dev.unimute.ir.UmIr;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 真实 NeoForge 制品端到端：真正的 Modrinth 下载件走 {@link LoaderPipeline#loadAgainstHostJar}（生产入口）。
 *
 * <p><b>本用例面向 1.21.1 语料</b>（`~/.capy/work/round4/mods` 整批是 1.21.1 NeoForge 件），
 * 而产品当前只服务 1.20.1，所以它现在记在整合分支的「已知红清单」里，归属「1.21 阶段重写验收规格」。
 * <b>1.20.1 的闸是 {@link Corpus1201ProductionPathTest}</b>（45 件台账逐件基线）。
 * 不许为了让它变绿去换语料或放宽断言——那 8 件是逐件钉死期望的（连 sha256 都对表），
 * 换路径只会换出一个「看着绿」的版本，等于把错的钉成规格。
 *
 * <h2>为什么走生产入口而不是直接调用转换器</h2>
 *
 * <p>转换器单测只能证明「我的解析器同意我的样本」；监测项 M7 要看的是真实制品在装配层（转换 → 预检 → 静态计划）
 * 上到底落到「通过」还是「带具体码的拒绝」。因此这里只给制品与宿主 jar，不碰任何私有路径。
 *
 * <h2>宿主 jar</h2>
 *
 * <p>真实 Minecraft jar 不在本机，也没有任何合规途径在本轮取得，因此宿主由本测试<b>显式</b>构造：一条
 * {@code net/minecraft/client/MinecraftClient.class}（仓库里现有的测试桩，带 {@code tick()V}）。
 * 构造过程写在下文的 {@link #hostJar(Path)} 里，不来自任何外部文件。
 *
 * <h2>语料与校验和</h2>
 *
 * <p>见 {@link #ARTIFACTS}：六个 Modrinth 官方 CDN（{@code https://cdn.modrinth.com/...}）下载的 1.21.1 NeoForge
 * 制品，逐个核对 sha256。目录里出现别家的 jar（同一台机器上别的任务也在写这个目录）不影响本测试：
 * 只认这张表里的文件名。
 *
 * <p>目录或制品缺失时用 JUnit {@code assumeTrue} 跳过，跳过消息写出目录路径与完整的下载/校验配方——
 * 静默跳过会让「没跑」看起来像「跑过了」。
 */
class RealArtifactTest {

    private static final Path MODS_DIR = Path.of(System.getProperty("user.home"), ".capy", "work", "round4", "mods");

    private static final String SOURCE = "Modrinth 官方 CDN (https://cdn.modrinth.com/...), game_version 1.21.1, loader neoforge";

    /** 真实制品 → 下载件 sha256（本轮验收用的固定语料）。 */
    private static final Map<String, String> ARTIFACTS = orderedArtifacts();

    private static final String CLOTH_CONFIG = "cloth-config-15.0.140-neoforge.jar";
    private static final String APPLESKIN = "appleskin-neoforge-mc1.21-3.0.9.jar";
    private static final String JADE = "Jade-1.21.1-NeoForge-15.10.6.jar";
    private static final String BALM = "balm-neoforge-1.21.1-21.0.67.jar";
    private static final String JEI = "jei-1.21.1-neoforge-19.76.1.483.jar";
    private static final String CURIOS = "curios-neoforge-9.6.1%2B1.21.1.jar";
    private static final String FERRITE_CORE = "ferritecore-7.0.3-fabric.jar";
    private static final String FORGE_CONFIG_API_PORT = "ForgeConfigAPIPort-v21.1.6-1.21.1-Forge.jar";

    private static final String HOST_ENTRY = "net/minecraft/client/MinecraftClient.class";
    private static final String MOD_CLASS = "com.example.neoforge.NeoExampleMod";
    private static final String BUS = "Lnet/neoforged/bus/api/IEventBus;";
    private static final String CONTAINER = "Lnet/neoforged/fml/ModContainer;";

    @Test
    void everyRealArtifactEndsInAPlanOrASpecificRefusal(@TempDir Path directory) throws IOException {
        Map<String, Path> jars = realArtifacts();
        Path host = hostJar(directory.resolve("host"));

        Map<String, LoaderPipeline.Verdict> verdicts = new TreeMap<>();
        for (Map.Entry<String, Path> artifact : jars.entrySet()) {
            verdicts.put(artifact.getKey(), LoaderPipeline.loadAgainstHostJar(List.of(artifact.getValue()), host));
        }
        verdicts.forEach((name, verdict) -> System.out.println(describe(name, verdict)));

        LoaderPipeline.Verdict.Planned planned = assertInstanceOf(
                LoaderPipeline.Verdict.Planned.class,
                verdicts.get(CLOTH_CONFIG),
                () -> "cloth-config 没有任何 Mixin 配置，应当走完整条生产路径: " + describeAll(verdicts));
        assertEquals(List.of("cloth_config"), planned.modIds(), "模组标识必须来自真实 neoforge.mods.toml 的 [[mods]]");
        assertTrue(planned.plan().bySlot().isEmpty(), "没有 [[mixins]] 的制品不该产生插槽");

        for (LoadRefusal refusal : allRefusals(verdicts)) {
            assertNotEquals(
                    "MIXIN_TARGET_UNRESOLVED",
                    refusal.code(),
                    () -> "笼统码已从代码移除，出现即回归: " + describeAll(verdicts));
            if (refusal.code().startsWith("MIXIN_TARGET_")) {
                assertTrue(
                        CapabilityGapCodes.isCapabilityGap(refusal.code()),
                        () -> "MIXIN_TARGET_* 码必须登记在 CapabilityGapCodes: " + refusal.code());
            }
            assertFalse(refusal.detail().isBlank(), () -> "拒绝记录必须带具体理由: " + refusal.code());
        }

        LoaderPipeline.Verdict.Refused balm = assertInstanceOf(
                LoaderPipeline.Verdict.Refused.class,
                verdicts.get(BALM),
                () -> "balm 仍会因真实语义缺口被拒，但不得再判入口点歧义: " + describeAll(verdicts));
        assertEquals("UNMAPPED_DECLARATIONS", balm.refusals().get(0).code());
        assertFalse(
                balm.refusals().get(0).detail().contains("NEOFORGE_ENTRYPOINT_AMBIGUOUS"),
                "client 专用 @Mod 类必须按单侧处理，不能被判成入口点歧义: " + balm.refusals().get(0).detail());
        assertDetailContains(verdicts, APPLESKIN, "side");
        assertDetailContains(verdicts, JEI, "ordering");
        assertRefusalCode(verdicts, CURIOS, "UNMAPPED_DECLARATIONS");
        assertRefusalCode(verdicts, JADE, "UNMAPPED_DECLARATIONS");
    }

    // ------------------------------------------------------------------ 不依赖真实 jar 的固定样本

    /**
     * 真实制品的 {@code @Mod} 类构造器都带参数；固定样本必须复现这个形态，CI 才能在拿不到真实 jar 时覆盖该逻辑。
     */
    @Test
    void plansAFixedSampleWhoseModClassTakesInjectedConstructorArguments(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path mod = ModJarBuilder.neoForge("neomod-1.2.3.jar", ModJarBuilder.NEOFORGE_METADATA)
                .modClass(MOD_CLASS, "neomod", List.of(new ModJarBuilder.ConstructorSpec(true, "(" + BUS + CONTAINER + ")V")))
                .write(directory.resolve("mods"));

        LoaderPipeline.Verdict verdict = LoaderPipeline.loadAgainstHostJar(List.of(mod), host);

        LoaderPipeline.Verdict.Planned planned = assertInstanceOf(LoaderPipeline.Verdict.Planned.class, verdict);
        assertEquals(List.of("neomod"), planned.modIds());
        assertEquals(
                "(" + BUS + CONTAINER + ")V",
                entrypointOf(mod).descriptor(),
                "入口点描述符必须是字节码里实测的那个");
    }

    @Test
    void refusesAFixedSampleWithoutAnyPublicConstructor(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path mod = ModJarBuilder.neoForge("neomod-1.2.3.jar", ModJarBuilder.NEOFORGE_METADATA)
                .modClass(MOD_CLASS, "neomod", List.of(new ModJarBuilder.ConstructorSpec(false, "()V")))
                .write(directory.resolve("mods"));

        LoaderPipeline.Verdict.Refused refused = assertInstanceOf(
                LoaderPipeline.Verdict.Refused.class, LoaderPipeline.loadAgainstHostJar(List.of(mod), host));

        assertEquals("NEOFORGE_ENTRYPOINT_CONSTRUCTOR_NOT_UNIQUE", refused.refusals().get(0).code());
        assertTrue(refused.refusals().get(0).detail().contains("private <init>()V"), refused.refusals().get(0).detail());
    }

    @Test
    void refusesAFixedSampleWithTwoPublicConstructors(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path mod = ModJarBuilder.neoForge("neomod-1.2.3.jar", ModJarBuilder.NEOFORGE_METADATA)
                .modClass(
                        MOD_CLASS,
                        "neomod",
                        List.of(
                                new ModJarBuilder.ConstructorSpec(true, "()V"),
                                new ModJarBuilder.ConstructorSpec(true, "(" + BUS + ")V")))
                .write(directory.resolve("mods"));

        LoaderPipeline.Verdict.Refused refused = assertInstanceOf(
                LoaderPipeline.Verdict.Refused.class, LoaderPipeline.loadAgainstHostJar(List.of(mod), host));

        assertEquals("NEOFORGE_ENTRYPOINT_CONSTRUCTOR_NOT_UNIQUE", refused.refusals().get(0).code());
        assertTrue(refused.refusals().get(0).detail().contains("2 个 public 构造器"), refused.refusals().get(0).detail());
    }

    @Test
    void resolvesTheFileJarVersionPlaceholderFromTheManifest(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path mod = ModJarBuilder.neoForge(
                        "neomod-1.2.3.jar",
                        ModJarBuilder.NEOFORGE_METADATA.replace("version=\"1.2.3\"", "version=\"${file.jarVersion}\""))
                .modClass(MOD_CLASS, "neomod", true)
                .manifest("1.2.3+mc1.21")
                .write(directory.resolve("mods"));

        assertInstanceOf(LoaderPipeline.Verdict.Planned.class, LoaderPipeline.loadAgainstHostJar(List.of(mod), host));
        assertEquals("1.2.3+mc1.21", converted(mod).mod().version(), "版本号必须来自 MANIFEST 的 Implementation-Version");
    }

    @Test
    void refusesTheFileJarVersionPlaceholderWithoutAManifest(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path mod = ModJarBuilder.neoForge(
                        "neomod-1.2.3.jar",
                        ModJarBuilder.NEOFORGE_METADATA.replace("version=\"1.2.3\"", "version=\"${file.jarVersion}\""))
                .modClass(MOD_CLASS, "neomod", true)
                .write(directory.resolve("mods"));

        LoaderPipeline.Verdict.Refused refused = assertInstanceOf(
                LoaderPipeline.Verdict.Refused.class, LoaderPipeline.loadAgainstHostJar(List.of(mod), host));

        assertEquals("NEOFORGE_MOD_VERSION_PLACEHOLDER_UNRESOLVED", refused.refusals().get(0).code());
        assertTrue(
                refused.refusals().get(0).detail().contains(ModJarBuilder.MANIFEST_ENTRY),
                "拒绝理由必须写清缺的是哪个 MANIFEST 属性");
    }

    @Test
    void acceptsInlineCommentsAndMultilineLiteralDescriptions(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path mod = ModJarBuilder.neoForge(
                        "neomod-1.2.3.jar",
                        """
                        # 行尾注释与多行字面量都是真实制品里最常见的形态（jei / balm / curios / cloth-config 实测）
                        modLoader="javafml" #mandatory
                        loaderVersion="[4,)" #mandatory

                        [[mods]] #mandatory
                        modId="neomod" #mandatory
                        version="1.2.3" #mandatory
                        displayName="Neo Example Mod"
                        description='''
                        first line # stays inside the literal
                        second line
                        '''

                        [[mixins]]
                        config="neomod.mixins.json" #mandatory

                        [[dependencies.neomod]]
                        modId="neoforge"
                        type="required" #mandatory
                        versionRange="[47.1,48)" #mandatory
                        ordering="NONE"
                        side="BOTH"
                        """)
                .modClass(MOD_CLASS, "neomod", true)
                .write(directory.resolve("mods"));

        LoaderPipeline.Verdict verdict = LoaderPipeline.loadAgainstHostJar(List.of(mod), host);

        assertInstanceOf(LoaderPipeline.Verdict.Planned.class, verdict);
        UmIr.Mod ir = converted(mod);
        assertEquals("1.2.3", ir.mod().version());
        assertEquals("Neo Example Mod", ir.mod().name());
        assertTrue(ir.unmappedDeclarations().isEmpty(), () -> "行内注释与多行字面量不该产生未映射声明: "
                + ir.unmappedDeclarations());
    }

    /** curios / Jade / balm 的 mixin 配置键形态：无行为语义的元数据 + client 类清单。 */
    @Test
    void mapsCuriosShapedMixinConfigKeysThroughThePipeline(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path mod = ModJarBuilder.neoForge("neomod-1.2.3.jar", ModJarBuilder.NEOFORGE_METADATA)
                .entry(ModJarBuilder.NEOFORGE_MIXIN_CONFIG_ENTRY, """
                        {
                          "required": true,
                          "package": "com.example.mixin",
                          "compatibilityLevel": "JAVA_21",
                          "refmap": "neomod.refmap.json",
                          "mixins": ["ExampleMixin"],
                          "client": [],
                          "minVersion": "0.8"
                        }
                        """)
                .modClass(MOD_CLASS, "neomod", true)
                .write(directory.resolve("mods"));

        LoaderPipeline.Verdict.Planned planned = assertInstanceOf(
                LoaderPipeline.Verdict.Planned.class, LoaderPipeline.loadAgainstHostJar(List.of(mod), host));

        assertEquals(
                List.of("neomod"),
                planned.plan().bySlot().get("net.minecraft.client.MinecraftClient#tick()V").stream()
                        .map(claim -> claim.modId())
                        .toList());
    }

    /** injectors.defaultRequire 是注入要求，不是“未知配置键”：承载成 required 后必须能通过生产入口。 */
    @Test
    void mapsInjectorsDefaultRequireThroughThePipeline(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path mod = ModJarBuilder.neoForge("neomod-1.2.3.jar", ModJarBuilder.NEOFORGE_METADATA)
                .entry(ModJarBuilder.NEOFORGE_MIXIN_CONFIG_ENTRY, """
                        {
                          "package": "com.example.mixin",
                          "mixins": ["ExampleMixin"],
                          "injectors": {"defaultRequire": 1}
                        }
                        """)
                .modClass(MOD_CLASS, "neomod", true)
                .write(directory.resolve("mods"));

        LoaderPipeline.Verdict planned = LoaderPipeline.loadAgainstHostJar(List.of(mod), host);

        assertInstanceOf(
                LoaderPipeline.Verdict.Planned.class, planned,
                () -> "defaultRequire 必须被承载为 required=true 而不是拒绝: " + planned);
    }

    /** Fabric 的默认 environment 值 "*"（两侧加载）丢弃无损，不能因为真实语料里出现得最多就被误杀。 */
    @Test
    void fabricEnvironmentStarStillConverts(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path mod = ModJarBuilder.write(
                directory.resolve("mods"),
                "starmod-1.0.0.jar",
                java.util.Map.of(
                        "fabric.mod.json",
                        """
                        {
                          "schemaVersion": 1,
                          "id": "starmod",
                          "version": "1.0.0",
                          "environment": "*",
                          "entrypoints": {"main": ["com.example.mod.ExampleMod"]},
                          "mixins": ["starmod.mixins.json"]
                        }
                        """.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                        "starmod.mixins.json",
                        """
                        {
                          "package": "com.example.mixin",
                          "mixins": ["ExampleMixin"]
                        }
                        """.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                        "com/example/mod/ExampleMod.class",
                        ModJarBuilder.classBytes("com.example.mod.ExampleMod"),
                        "com/example/mixin/ExampleMixin.class",
                        ModJarBuilder.classBytes("com.example.mixin.ExampleMixin")));

        LoaderPipeline.Verdict planned = LoaderPipeline.loadAgainstHostJar(List.of(mod), host);

        LoaderPipeline.Verdict.Planned accepted = assertInstanceOf(
                LoaderPipeline.Verdict.Planned.class, planned, () -> "environment=\"*\" 必须放行: " + planned);
        assertEquals(List.of("starmod"), accepted.modIds());
    }

    /** required=false：目标缺失时按 Mixin 语义跳过，PASS 并报告 skipped，而不是拒绝加载。 */
    @Test
    void optionalMixinTargetMissingStillPlansWithSkipped(@TempDir Path directory) throws IOException {
        Path host = ModJarBuilder.write(
                directory.resolve("host"), "empty-host.jar", java.util.Map.of());
        Path mod = ModJarBuilder.write(
                directory.resolve("mods"),
                "optionalmod-1.0.0.jar",
                java.util.Map.of(
                        "fabric.mod.json",
                        """
                        {
                          "schemaVersion": 1,
                          "id": "optionalmod",
                          "version": "1.0.0",
                          "entrypoints": {"main": ["com.example.mod.ExampleMod"]},
                          "mixins": ["optionalmod.mixins.json"]
                        }
                        """.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                        "optionalmod.mixins.json",
                        """
                        {
                          "package": "com.example.mixin",
                          "required": false,
                          "mixins": ["ExampleMixin"]
                        }
                        """.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                        "com/example/mod/ExampleMod.class",
                        ModJarBuilder.classBytes("com.example.mod.ExampleMod"),
                        "com/example/mixin/ExampleMixin.class",
                        ModJarBuilder.classBytes("com.example.mixin.ExampleMixin")));

        LoaderPipeline.Verdict planned = LoaderPipeline.loadAgainstHostJar(List.of(mod), host);

        LoaderPipeline.Verdict.Planned accepted = assertInstanceOf(
                LoaderPipeline.Verdict.Planned.class, planned, () -> "required=false 必须放行: " + planned);
        assertEquals(1, accepted.plan().skipped());
        assertEquals("optionalmod", accepted.plan().optionalInapplicable().get(0).declaredBy());
    }

    // ------------------------------------------------------------------ 夹具

    /** 真实语料：目录与六个制品都在才运行；缺任一项就带着完整配方跳过。 */
    /** 严格模式：语料缺失时失败而不是跳过（CI 应设置它，否则「真实制品端到端」会静默变成没跑）。 */
    private static final boolean STRICT = "1".equals(System.getenv("UNIMUTE_REAL_MODS_STRICT"));

    private static void requireCorpus(boolean present, java.util.function.Supplier<String> message) {
        if (STRICT) {
            assertTrue(present, message);
        } else {
            assumeTrue(present, message);
        }
    }

    private static Map<String, Path> realArtifacts() throws IOException {
        requireCorpus(
                Files.isDirectory(MODS_DIR),
                () -> "真实 NeoForge 制品目录不存在（UNIMUTE_REAL_MODS_STRICT=1 时这算失败）。目录：" + MODS_DIR.toAbsolutePath()
                        + System.lineSeparator() + downloadRecipe());
        Map<String, Path> jars = new LinkedHashMap<>();
        List<String> missing = new ArrayList<>();
        for (String name : ARTIFACTS.keySet()) {
            Path jar = MODS_DIR.resolve(name);
            if (Files.isRegularFile(jar)) {
                jars.put(name, jar);
            } else {
                missing.add(name);
            }
        }
        requireCorpus(missing.isEmpty(), () -> "真实制品缺失（严格模式下算失败）：" + missing + System.lineSeparator()
                + downloadRecipe());
        for (Map.Entry<String, Path> jar : jars.entrySet()) {
            String actual = sha256(jar.getValue());
            assertEquals(
                    ARTIFACTS.get(jar.getKey()),
                    actual,
                    () -> "制品 " + jar.getKey() + " 的 sha256 与语料不符，语料被替换过: " + jar.getValue().toAbsolutePath());
        }
        return jars;
    }

    /**
     * 宿主 jar：只含一个类（{@code net/minecraft/client/MinecraftClient.class}，测试桩，带 {@code tick()V}）。
     * 真实 Minecraft jar 不在本机，宿主必须由测试显式构造并可见，不能从任何隐藏位置读取。
     */
    private static Path hostJar(Path directory) throws IOException {
        return ModJarBuilder.write(directory, "host.jar", Map.of(HOST_ENTRY, ModJarBuilder.classBytes("net.minecraft.client.MinecraftClient")));
    }

    private static UmIr.Entrypoint entrypointOf(Path jar) throws IOException {
        return converted(jar).entrypoints().get(0);
    }

    private static UmIr.Mod converted(Path jar) throws IOException {
        NeoForgeConverter.Outcome outcome = new NeoForgeConverter().convert(jar);
        return assertInstanceOf(NeoForgeConverter.Outcome.Converted.class, outcome).ir();
    }

    private static List<LoadRefusal> allRefusals(Map<String, LoaderPipeline.Verdict> verdicts) {
        List<LoadRefusal> refusals = new ArrayList<>();
        for (LoaderPipeline.Verdict verdict : verdicts.values()) {
            if (verdict instanceof LoaderPipeline.Verdict.Refused refused) {
                refusals.addAll(refused.refusals());
            }
        }
        return refusals;
    }

    private static void assertRefusalCode(Map<String, LoaderPipeline.Verdict> verdicts, String artifact, String code) {
        LoaderPipeline.Verdict.Refused refused = assertInstanceOf(
                LoaderPipeline.Verdict.Refused.class,
                verdicts.get(artifact),
                () -> artifact + " 期望被拒绝，实际: " + verdicts.get(artifact));
        assertEquals(code, refused.refusals().get(0).code(), () -> artifact + " 的拒绝码不符");
    }

    private static void assertDetailContains(
            Map<String, LoaderPipeline.Verdict> verdicts, String artifact, String fragment) {
        LoaderPipeline.Verdict.Refused refused = assertInstanceOf(
                LoaderPipeline.Verdict.Refused.class, verdicts.get(artifact));
        assertTrue(
                refused.refusals().get(0).detail().contains(fragment),
                () -> artifact + " 的拒绝理由必须点名 " + fragment + ": " + refused.refusals().get(0).detail());
    }

    private static String describe(String name, LoaderPipeline.Verdict verdict) {
        if (verdict instanceof LoaderPipeline.Verdict.Planned planned) {
            return "artifact=" + name + " verdict=PLANNED modIds=" + planned.modIds() + " slots="
                    + planned.plan().bySlot().keySet();
        }
        LoaderPipeline.Verdict.Refused refused = (LoaderPipeline.Verdict.Refused) verdict;
        return "artifact=" + name + " verdict=REFUSED code=" + refused.refusals().get(0).code() + " detail="
                + refused.refusals().get(0).detail();
    }

    private static String describeAll(Map<String, LoaderPipeline.Verdict> verdicts) {
        StringBuilder report = new StringBuilder(System.lineSeparator());
        verdicts.forEach((name, verdict) -> report.append(describe(name, verdict)).append(System.lineSeparator()));
        return report.toString();
    }

    private static String sha256(Path jar) throws IOException {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(jar)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("运行环境缺少 SHA-256 实现", e);
        }
    }

    private static String downloadRecipe() {
        StringBuilder recipe = new StringBuilder("语料配方（" + SOURCE + "）：").append(System.lineSeparator());
        ARTIFACTS.forEach((name, sha) -> recipe.append("  ").append(name).append("  sha256=").append(sha)
                .append(System.lineSeparator()));
        return recipe.toString();
    }

    /**
     * Fabric 与 Forge 各一个真实制品：它们用来钉住两条「跨加载器」结论——
     * Fabric 制品走 FabricConverter（当前白名单太窄，停在 UNMAPPED_DECLARATIONS），
     * Forge 制品走 ForgeConverter，同样停在**它自己的**未映射声明上。
     *
     * <p>ForgeConfigAPIPort 是 1.21.1 的 Forge 制品，却在 {@code [[dependencies.*]]} 里写了 NeoForge 的
     * {@code type="required"}（FML 忽略未知键，所以我们不认），并且带一张 {@code [modproperties.*]} 表。
     * 两条都是「不能搬运」而不是「制品坏了」，所以结论是加载器缺陷，而不是模组缺陷。
     */
    @Test
    void fabricAndForgeArtifactsReachTheirOwnConclusions(@TempDir Path directory) throws IOException {
        Map<String, Path> jars = realArtifacts();
        Path host = hostJar(directory.resolve("host"));
        requireCorpus(jars.containsKey(FERRITE_CORE) && jars.containsKey(FORGE_CONFIG_API_PORT),
                () -> "缺少跨加载器样本；目录 " + MODS_DIR + "，下载配方见 docs/real-mod-corpus.md");

        LoaderPipeline.Verdict fabric = LoaderPipeline.loadAgainstHostJar(List.of(jars.get(FERRITE_CORE)), host);
        LoaderPipeline.Verdict forge = LoaderPipeline.loadAgainstHostJar(List.of(jars.get(FORGE_CONFIG_API_PORT)), host);

        LoaderPipeline.Verdict.Refused fabricRefused =
                assertInstanceOf(LoaderPipeline.Verdict.Refused.class, fabric, () -> describe(FERRITE_CORE, fabric));
        assertEquals("UNMAPPED_DECLARATIONS", fabricRefused.refusals().get(0).code(),
                "真实 Fabric 制品仍停在未映射声明（@Final/@Mutable/@Shadow 等），但拒绝理由已推进到真正的语义缺口: "
                        + describe(FERRITE_CORE, fabric));
        String fabricDetail = fabricRefused.refusals().get(0).detail();
        assertTrue(
                fabricDetail.contains("Mutable") || fabricDetail.contains("Shadow") || fabricDetail.contains("Final"),
                "首条理由必须是一条真语义缺口：@Mutable/@Shadow/@Final 会改目标成员的形状，"
                        + "记而不放行之前它们被措辞成「承载」，现在必须原样出现在理由里: " + fabricDetail);
        assertFalse(fabricRefused.refusals().get(0).detail().contains("environment"),
                "environment=\"*\" 已被识别为默认值，不得再成为拒绝理由");

        LoaderPipeline.Verdict.Refused forgeRefused =
                assertInstanceOf(LoaderPipeline.Verdict.Refused.class, forge, () -> describe(FORGE_CONFIG_API_PORT, forge));
        assertEquals("UNMAPPED_DECLARATIONS", forgeRefused.refusals().get(0).code(),
                "Forge 制品已进入转换层，停在未映射声明而不是「没有转换器」: " + describe(FORGE_CONFIG_API_PORT, forge));
        assertEquals(FailureKind.LOADER_DEFECT, forgeRefused.refusals().get(0).kind(),
                "制品合法、缺的是我们的搬运能力，归因必须是加载器缺陷");
        assertTrue(forgeRefused.refusals().get(0).detail().contains("type"),
                "首条理由必须是 NeoForge 方言字段混进 Forge 元数据这类真实缺口: "
                        + forgeRefused.refusals().get(0).detail());
        assertEquals(1, forgeRefused.tally().count(RefusalTally.Bucket.LOADER_DEFECT),
                "未映射声明属于加载器缺陷桶，不得混进模组缺陷统计");
    }

    private static Map<String, String> orderedArtifacts() {
        Map<String, String> artifacts = new LinkedHashMap<>();
        artifacts.put(
                "appleskin-neoforge-mc1.21-3.0.9.jar",
                "38b48dd6231341c9f964ce6e42c57ec866c6cc8f72bec938390a59bafb3922df");
        artifacts.put(
                "Jade-1.21.1-NeoForge-15.10.6.jar", "276f1f65a20d04f536989c4f311949d770b52c440c23c2b904a08860f3c93810");
        artifacts.put(
                "jei-1.21.1-neoforge-19.76.1.483.jar",
                "84d497eb971c0cc27421dfa98cd4f64a6b8a5d2d9de958efc12b56ce36449762");
        artifacts.put(
                "balm-neoforge-1.21.1-21.0.67.jar", "eaae887582a67a02f55a970ec2d7353f1886a99924ed6144aa4d898266606c34");
        artifacts.put(
                "cloth-config-15.0.140-neoforge.jar",
                "65e722e0d98431a07c45f8bdd8d529a217cc8c175fde1740248bd5c1b4f3c0d4");
        artifacts.put(
                "curios-neoforge-9.6.1%2B1.21.1.jar",
                "84188457b9ef22e74113f1856fca7ffeb1195445627bfdf976f2e3006f0f3f5b");
        artifacts.put(
                FERRITE_CORE, "98c3ab1d5aab8f14b5d082d3f1a467727fd335f02d124555c94339761c4c18f2");
        artifacts.put(
                FORGE_CONFIG_API_PORT, "c83919bbb24e6aeb46df2c3fa79e1ef268b38571b11b20a510307ed58ff701e1");
        return Collections.unmodifiableMap(artifacts);
    }
}
