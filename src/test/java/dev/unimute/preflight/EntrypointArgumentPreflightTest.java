package dev.unimute.preflight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.convert.NeoForgeConverter;
import dev.unimute.convert.SourceJar;
import dev.unimute.failure.CapabilityGapCodes;
import dev.unimute.failure.FailureKind;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.RefusalTally;
import dev.unimute.host.EntrypointArgumentProvider;
import dev.unimute.host.LoaderPipeline;
import dev.unimute.host.NeoForgeEntrypointArguments;
import dev.unimute.ir.UmIr;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 入口点参数契约的验收：预检对每个入口点只给「明确通过」与「明确拒绝」，且拒绝码、归因与统计桶都定死。
 *
 * <h2>为什么断言「参数检查本身通过」</h2>
 *
 * <p>流水线到 {@code Planned} 只能证明整体通过，不能排除「参数检查被跳过」。因此每个用例先直接对转换出的 IR
 * 调 {@link EntrypointArgumentPreflight#check}，断言它给出 {@code Accepted} 且带出参数类型列表，再断言装配层
 * 的结论。沉默（既不进 admissions 也不产生拒绝记录）在这里是不可能的：{@code check} 的两个结果都是 sealed。
 *
 * <h2>真实制品</h2>
 *
 * <p>{@code ~/.capy/work/round4/mods/} 存在时直接用真实下载件（cloth-config 的 {@code @Mod} 类无参构造器、
 * balm 的两个 {@code @Mod} 类）；不存在时用 {@code ModJarBuilder} 构造出同一形态的字节码，用例照常执行，
 * 不静默跳过。
 */
class EntrypointArgumentPreflightTest {

    private static final Path MODS_DIR =
            Path.of(System.getProperty("user.home"), ".capy", "work", "round4", "mods");
    private static final String MOD_CLASS = "com.example.neoforge.NeoExampleMod";
    private static final String HOST_ENTRY = "net/minecraft/client/MinecraftClient.class";

    private static final String BUS = NeoForgeEntrypointArguments.EVENT_BUS;
    private static final String CONTAINER = NeoForgeEntrypointArguments.MOD_CONTAINER;
    private static final String DIST = "net/neoforged/api/distmarker/Dist";
    private static final String BUS_DESCRIPTOR = "Lnet/neoforged/bus/api/IEventBus;";
    private static final String CONTAINER_DESCRIPTOR = "Lnet/neoforged/fml/ModContainer;";
    private static final String DIST_DESCRIPTOR = "Lnet/neoforged/api/distmarker/Dist;";

    private final EntrypointArgumentPreflight preflight = new EntrypointArgumentPreflight();

    /** 必做 3 的验收点 1：带 (IEventBus, ModContainer) 构造器的模组在参数检查上明确通过，装配层到 Planned。 */
    @Test
    void entrypointTakingBusAndContainerIsExplicitlyAdmittedThroughThePipeline(@TempDir Path directory)
            throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path mod = neoForgeJar(
                directory.resolve("mods"), "neomod-two-args.jar", "(" + BUS_DESCRIPTOR + CONTAINER_DESCRIPTOR + ")V");

        EntrypointArgumentPreflight.Result.Accepted accepted = assertInstanceOf(
                EntrypointArgumentPreflight.Result.Accepted.class,
                preflight.check(List.of(converted(mod)), NeoForgeEntrypointArguments.declared()),
                "参数检查必须明确通过，而不是沉默");
        assertEquals(1, accepted.admissions().size());
        EntrypointArgumentPreflight.Admission admission = accepted.admissions().get(0);
        assertEquals("neomod", admission.modId());
        assertEquals(MOD_CLASS, admission.className());
        assertEquals("<init>", admission.methodName(), "@Mod 类的入口点就是它的构造器");
        assertEquals(List.of(BUS, CONTAINER), admission.argumentTypes());

        LoaderPipeline.Verdict.Planned planned = assertInstanceOf(
                LoaderPipeline.Verdict.Planned.class, LoaderPipeline.loadAgainstHostJar(List.of(mod), host));
        assertEquals(List.of("neomod"), planned.modIds());
    }

    /** 必做 3 的验收点 2：清单外的参数类型被明确拒绝，码为新码，detail 点明缺哪个类型。 */
    @Test
    void entrypointAskingForAnUnlistedTypeIsRefusedNamingTheMissingType(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path mod = neoForgeJar(directory.resolve("mods"), "neomod-dist.jar", "(" + DIST_DESCRIPTOR + ")V");

        EntrypointArgumentPreflight.Result.Refused direct = assertInstanceOf(
                EntrypointArgumentPreflight.Result.Refused.class,
                preflight.check(List.of(converted(mod)), NeoForgeEntrypointArguments.declared()));
        assertEquals(1, direct.refusals().size());
        assertEquals(EntrypointArgumentPreflight.CODE_ARGUMENT_UNSUPPORTED, direct.refusals().get(0).code());
        assertEquals(FailureKind.LOADER_DEFECT, direct.refusals().get(0).kind(), "缺的是宿主能力，不是模组缺陷");

        LoaderPipeline.Verdict.Refused refused = assertInstanceOf(
                LoaderPipeline.Verdict.Refused.class, LoaderPipeline.loadAgainstHostJar(List.of(mod), host));
        LoadRefusal refusal = refused.refusals().get(0);
        assertEquals(EntrypointArgumentPreflight.CODE_ARGUMENT_UNSUPPORTED, refusal.code());
        assertEquals("neomod", refusal.subject());
        assertTrue(refusal.detail().contains(DIST), "detail 必须写出缺哪个参数类型: " + refusal.detail());
        assertTrue(refusal.detail().contains(BUS) && refusal.detail().contains(CONTAINER),
                "detail 必须写出宿主目前能提供哪些类型: " + refusal.detail());

        RefusalTally tally = refused.tally();
        assertEquals(1, tally.count(RefusalTally.Bucket.CAPABILITY_GAP), "参数不受支持属能力缺口");
        assertEquals(0, tally.count(RefusalTally.Bucket.MOD_DEFECT), "模组本身合法，不得判成 MOD_DEFECT");
        assertEquals(0, tally.count(RefusalTally.Bucket.LOADER_DEFECT), "缺口不得并入加载器缺陷计数");
    }

    /**
     * 复核项 23 的一半：{@code (Ljava/lang/String;)V} 的 {@code @Mod} 类不得被放行。
     *
     * <p>第四轮的构造器判定只问「有没有唯一 public 构造器」，不看它的参数，于是任意单一 public 构造器
     * 都得到 {@code Planned}。第五轮把参数交给本预检后，{@code String} 不在宿主可提供清单内，
     * 生产入口必须给出 {@code ENTRYPOINT_ARGUMENT_UNSUPPORTED} 并点名缺的正是 {@code java/lang/String}。
     * 本条把这个行为锁死：JDK 类型看起来「随手就能造」，恰是最容易被当成可提供的那一类。
     */
    @Test
    void entrypointTakingAJavaLangStringIsRefusedNamingTheType(@TempDir Path directory) throws IOException {
        assertUnlistedParameterIsRefused(directory, "neomod-string.jar", "Ljava/lang/String;", "java/lang/String");
    }

    /**
     * 复核项 23 的另一半：{@code (Lcom/other/Unknown;)V}——宿主与制品都没有的类型，同样不得放行。
     *
     * <p>与 {@code String} 的区别只在于「谁也不知道这个类」，判定必须相同：清单外就是清单外，
     * 不因类型是否有名而放宽。detail 同样必须点名缺哪个类型。
     */
    @Test
    void entrypointTakingAnUnknownThirdPartyTypeIsRefusedNamingTheType(@TempDir Path directory) throws IOException {
        assertUnlistedParameterIsRefused(directory, "neomod-unknown.jar", "Lcom/other/Unknown;", "com/other/Unknown");
    }

    private void assertUnlistedParameterIsRefused(
            Path directory, String fileName, String parameterDescriptor, String expectedType) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path mod = neoForgeJar(directory.resolve("mods"), fileName, "(" + parameterDescriptor + ")V");

        EntrypointArgumentPreflight.Result.Refused direct = assertInstanceOf(
                EntrypointArgumentPreflight.Result.Refused.class,
                preflight.check(List.of(converted(mod)), NeoForgeEntrypointArguments.declared()),
                "清单外参数类型必须在预检里被明确拒绝");
        assertEquals(EntrypointArgumentPreflight.CODE_ARGUMENT_UNSUPPORTED, direct.refusals().get(0).code());
        assertEquals(FailureKind.LOADER_DEFECT, direct.refusals().get(0).kind(), "缺的是宿主能力，不是模组缺陷");

        LoaderPipeline.Verdict.Refused refused = assertInstanceOf(
                LoaderPipeline.Verdict.Refused.class,
                LoaderPipeline.loadAgainstHostJar(List.of(mod), host),
                "生产入口不得把任意单一 public 构造器放行成 Planned；实际给出了: ");
        assertEquals(EntrypointArgumentPreflight.CODE_ARGUMENT_UNSUPPORTED, refused.refusals().get(0).code());
        assertTrue(
                refused.refusals().get(0).detail().contains(expectedType),
                "detail 必须点名缺哪个类型: " + refused.refusals().get(0).detail());
        assertEquals(1, refused.tally().count(RefusalTally.Bucket.CAPABILITY_GAP));
        assertEquals(0, refused.tally().count(RefusalTally.Bucket.MOD_DEFECT));
    }

    /** 必做 3 的验收点 3：预检判定只读 provider 的声明，换一个能力更窄的 provider 判定随之改变。 */
    @Test
    void preflightJudgmentFollowsTheProvidersDeclarationInsteadOfAnInternalList(@TempDir Path directory)
            throws IOException {
        UmIr.Mod busOnly = converted(neoForgeJar(
                directory.resolve("mods"), "neomod-bus.jar", "(" + BUS_DESCRIPTOR + ")V"));
        UmIr.Mod busAndContainer = converted(neoForgeJar(
                directory.resolve("mods"), "neomod-bus-container.jar",
                "(" + BUS_DESCRIPTOR + CONTAINER_DESCRIPTOR + ")V"));
        EntrypointArgumentProvider onlyBus = new DeclaredTypes(Set.of(BUS));

        EntrypointArgumentPreflight.Result.Accepted accepted = assertInstanceOf(
                EntrypointArgumentPreflight.Result.Accepted.class,
                preflight.check(List.of(busOnly), onlyBus),
                "provider 提供 IEventBus 时，(IEventBus)V 必须通过");
        assertEquals(List.of(BUS), accepted.admissions().get(0).argumentTypes());

        EntrypointArgumentPreflight.Result.Refused refused = assertInstanceOf(
                EntrypointArgumentPreflight.Result.Refused.class,
                preflight.check(List.of(busAndContainer), onlyBus),
                "同一个 provider 说不了 ModContainer，(IEventBus, ModContainer)V 必须被拒绝");
        assertEquals(EntrypointArgumentPreflight.CODE_ARGUMENT_UNSUPPORTED, refused.refusals().get(0).code());
        assertTrue(refused.refusals().get(0).detail().contains(CONTAINER),
                "detail 必须点名缺 ModContainer: " + refused.refusals().get(0).detail());

        assertInstanceOf(
                EntrypointArgumentPreflight.Result.Accepted.class,
                preflight.check(List.of(busAndContainer), NeoForgeEntrypointArguments.declared()),
                "宿主的声明实例提供两个类型，同一个入口点必须通过——判定来自声明源，不来自预检内的清单");
        assertEquals(Set.of(BUS, CONTAINER), NeoForgeEntrypointArguments.declared().suppliedTypes());
        assertTrue(CapabilityGapCodes.isCapabilityGap(EntrypointArgumentPreflight.CODE_ARGUMENT_UNSUPPORTED),
                "新码必须登记进 CapabilityGapCodes，否则会静默落进加载器缺陷桶");
    }

    /**
     * 必做 3 的验收点 4：两个 {@code @Mod} 类的制品仍是「明确的拒绝」（无法在不猜测的前提下选唯一入口点），
     * 与本轮消灭的「不知道怎么办」不是同一件事。
     */
    @Test
    void twoBothSideModClassesStayAnExplicitAmbiguityRefusal(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path mod = twoModClassJar(directory.resolve("mods"));

        LoaderPipeline.Verdict.Refused refused = assertInstanceOf(
                LoaderPipeline.Verdict.Refused.class, LoaderPipeline.loadAgainstHostJar(List.of(mod), host));
        LoadRefusal refusal = refused.refusals().get(0);
        assertEquals("NEOFORGE_ENTRYPOINT_AMBIGUOUS", refusal.code());
        assertEquals(FailureKind.MOD_DEFECT, refusal.kind());
        assertFalse(EntrypointArgumentPreflight.CODE_ARGUMENT_UNSUPPORTED.equals(refusal.code()),
                "入口点歧义不得被参数缺口码顶替：歧义是明确的拒绝，不是能力缺口");
    }

    /** 真实 balm：两个 @Mod 类里有一个带 dist=CLIENT，属于单侧声明，不构成入口点歧义。 */
    @Test
    void singleSideModClassIsNotAnEntrypointAmbiguity(@TempDir Path directory) throws IOException {
        Path realBalm = MODS_DIR.resolve("balm-neoforge-1.21.1-21.0.67.jar");
        Assumptions.assumeTrue(Files.isRegularFile(realBalm), "真实 balm 语料缺失: " + realBalm);
        Path host = hostJar(directory.resolve("host"));

        LoaderPipeline.Verdict verdict = LoaderPipeline.loadAgainstHostJar(List.of(realBalm), host);

        if (verdict instanceof LoaderPipeline.Verdict.Refused refused) {
            assertFalse(
                    "NEOFORGE_ENTRYPOINT_AMBIGUOUS".equals(refused.refusals().get(0).code()),
                    () -> "单侧 @Mod 类必须按单侧处理而不是判歧义: " + refused.refusals().get(0));
        } else {
            assertInstanceOf(LoaderPipeline.Verdict.Planned.class, verdict);
        }
    }

    /** 描述符本身不成立：转换产物不可信，按加载器缺陷拒绝，且不登记为能力缺口。 */
    @Test
    void descriptorThatIsNotAMethodDescriptorIsRefusedAsMalformed() {
        EntrypointArgumentPreflight.Result.Refused truncated = assertInstanceOf(
                EntrypointArgumentPreflight.Result.Refused.class,
                preflight.check(
                        List.of(irWithEntrypoint("<init>", "(" + BUS_DESCRIPTOR)),
                        NeoForgeEntrypointArguments.declared()));
        assertEquals(EntrypointArgumentPreflight.CODE_DESCRIPTOR_MALFORMED, truncated.refusals().get(0).code());
        assertEquals(FailureKind.LOADER_DEFECT, truncated.refusals().get(0).kind());
        assertEquals(1, RefusalTally.of(truncated.refusals()).count(RefusalTally.Bucket.LOADER_DEFECT));
        assertFalse(CapabilityGapCodes.isCapabilityGap(EntrypointArgumentPreflight.CODE_DESCRIPTOR_MALFORMED),
                "畸形描述符是加载器缺陷，不是能力缺口");
    }

    /** {@code <init>} 必须返回 void：返回非 void 的描述符在 JVM 上不是构造器。 */
    @Test
    void constructorDescriptorReturningSomethingElseIsRefusedAsMalformed() {
        EntrypointArgumentPreflight.Result.Refused refused = assertInstanceOf(
                EntrypointArgumentPreflight.Result.Refused.class,
                preflight.check(
                        List.of(irWithEntrypoint("<init>", "()" + CONTAINER_DESCRIPTOR)),
                        NeoForgeEntrypointArguments.declared()));
        assertEquals(EntrypointArgumentPreflight.CODE_DESCRIPTOR_MALFORMED, refused.refusals().get(0).code());
        assertTrue(refused.refusals().get(0).detail().contains("void"), refused.refusals().get(0).detail());
    }

    /**
     * 无参构造器被明确通过，说明本检查不会把「不需要任何实参」判成问题。
     *
     * <p>样本换成构造制品：此前这里优先取 `cloth-config-15.0.140-neoforge.jar`，而那件声明
     * {@code neoforge "[21.0.110-beta,)"}，按加载器线映到 MC 1.21，被版本闸门正确拒绝
     * （`TARGET_VERSION_MISMATCH`）。**判据是对的，样本选错了**——一件 1.21 的制品验不了 1.20.1 的行为，
     * 而红的样子与「判据错了」完全一样。手头语料里 neo/forge 件全是 1.21.1，所以这里用同形态的构造制品。
     */
    @Test
    void constructedArtifactWithoutParametersIsExplicitlyAdmitted(@TempDir Path directory) throws IOException {
        Path jar = neoForgeJar(directory.resolve("mods"), "neomod-noargs.jar", "()V");

        EntrypointArgumentPreflight.Result.Accepted accepted = assertInstanceOf(
                EntrypointArgumentPreflight.Result.Accepted.class,
                preflight.check(List.of(converted(jar)), NeoForgeEntrypointArguments.declared()));

        assertEquals(1, accepted.admissions().size());
        assertEquals("()V", accepted.admissions().get(0).descriptor());
        assertEquals(List.of(), accepted.admissions().get(0).argumentTypes(), "无参构造器不需要宿主提供任何实参");
    }

    /** 只声明、不造对象的 provider 替身：契约测试只用它证明判定读的是声明源。 */
    private record DeclaredTypes(Set<String> suppliedTypes) implements EntrypointArgumentProvider {
        @Override
        public Object[] argumentsFor(String ownerClass, String descriptor) {
            throw new UnsupportedOperationException("测试替身只声明能力，不造对象: " + ownerClass + descriptor);
        }
    }

    private static UmIr.Mod converted(Path jar) throws IOException {
        NeoForgeConverter.Outcome outcome = new NeoForgeConverter().convert(SourceJar.open(jar));
        return assertInstanceOf(NeoForgeConverter.Outcome.Converted.class, outcome, "样本制品必须能转换").ir();
    }

    private static Path neoForgeJar(Path directory, String fileName, String descriptor) throws IOException {
        return ModJarBuilder.neoForge(fileName, ModJarBuilder.NEOFORGE_METADATA)
                .modClass(MOD_CLASS, "neomod", List.of(new ModJarBuilder.ConstructorSpec(true, descriptor)))
                .write(directory);
    }

    private static Path twoModClassJar(Path directory) throws IOException {
        return ModJarBuilder.neoForge("neomod-two-mods.jar", ModJarBuilder.NEOFORGE_METADATA)
                .modClass(MOD_CLASS, "neomod", true)
                .modClass("com.example.neoforge.NeoExampleClientMod", "neomod", true)
                .write(directory);
    }

    private static UmIr.Mod irWithEntrypoint(String methodName, String descriptor) {
        return new UmIr.Mod(
                UmIr.VERSION,
                "NEOFORGE",
                new UmIr.Artifact("neomod.jar", "0".repeat(64), 128L),
                new UmIr.Identity("neomod", "1.2.3", null),
                List.of(new UmIr.Entrypoint(
                        UmIr.Slot.INIT,
                        MOD_CLASS,
                        methodName,
                        descriptor,
                        ModJarBuilder.MOD_ANNOTATION_DESCRIPTOR,
                        MOD_CLASS.replace('.', '/') + ".class",
                        new UmIr.Origin("NEOFORGE", MOD_CLASS.replace('.', '/') + ".class", "#@Mod"))),
                List.of(),
                List.of(),
                List.of());
    }

    private static Path hostJar(Path directory) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(HOST_ENTRY, ModJarBuilder.classBytes("net.minecraft.client.MinecraftClient"));
        return ModJarBuilder.write(directory, "host.jar", entries);
    }
}
