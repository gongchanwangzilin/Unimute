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
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 转换器的输入输出契约：输入最小模组 jar，输出符合 schema/umir-v1.schema.json 的中间表示。
 * 断言既有“必填字段齐全、类型正确”，也有“不可完整转换即拒绝”（CLS-006、CLS-007、CLS-008）。
 */
class ConverterContractTest {

    private static final Path REPOSITORY_ROOT = ClauseRegistry.resolveRepositoryRoot();
    private static final Path SCHEMA = REPOSITORY_ROOT.resolve("schema/umir-v1.schema.json");

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void convertsMinimalFabricModToSchemaCompliantIr(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.minimalFabricMod(directory);

        FabricConverter.Outcome.Converted converted =
                assertInstanceOf(FabricConverter.Outcome.Converted.class, new FabricConverter().convert(jar));
        UmIr.Mod ir = converted.ir();

        assertEquals(UmIr.VERSION, ir.umirVersion());
        assertEquals("FABRIC", ir.sourceLoader());
        assertEquals("examplemod", ir.mod().id());
        assertEquals("1.0.0", ir.mod().version());
        assertEquals("Example Mod", ir.mod().name());
        assertEquals("examplemod-1.0.0.jar", ir.artifact().fileName());
        assertEquals(Files.size(jar), ir.artifact().sizeBytes());
        assertEquals(sha256(Files.readAllBytes(jar)), ir.artifact().sha256());

        assertEquals(1, ir.entrypoints().size());
        UmIr.Entrypoint entrypoint = ir.entrypoints().get(0);
        assertEquals(UmIr.Slot.INIT, entrypoint.slot());
        assertEquals("com.example.mod.ExampleMod", entrypoint.className());
        assertEquals("onInitialize", entrypoint.methodName());
        assertEquals("()V", entrypoint.descriptor());
        assertEquals("net.fabricmc.api.ModInitializer", entrypoint.sourceInterface());
        assertEquals("com/example/mod/ExampleMod.class", entrypoint.classEntry());

        assertEquals(1, ir.mixins().size());
        UmIr.MixinConfig mixinConfig = ir.mixins().get(0);
        assertEquals("examplemod.mixins.json", mixinConfig.configId());
        assertEquals("com.example.mixin", mixinConfig.packageName());
        assertEquals(1, mixinConfig.mixins().size());
        UmIr.MixinClass mixinClass = mixinConfig.mixins().get(0);
        assertEquals("com.example.mixin.ExampleMixin", mixinClass.className());
        assertEquals("com/example/mixin/ExampleMixin.class", mixinClass.classEntry());
        assertEquals(1, mixinClass.injectionTargets().size());
        UmIr.InjectionTarget target = mixinClass.injectionTargets().get(0);
        assertEquals("net.minecraft.client.MinecraftClient", target.targetClass());
        assertEquals("tick()V", target.member());
        assertEquals(UmIr.InjectionStrategy.OVERWRITE, target.strategy());

        assertEquals(
                List.of("fabricloader", "minecraft"),
                ir.dependencies().stream().map(UmIr.Dependency::modId).toList(),
                "依赖必须按 modId 排序，保证与遍历顺序无关");
        assertTrue(ir.dependencies().stream().allMatch(dependency -> dependency.kind() == UmIr.DependencyKind.REQUIRED));
        assertTrue(ir.unmappedDeclarations().isEmpty());

        JsonNode json = mapper.valueToTree(ir);
        List<String> problems = JsonSchemaLite.validate(SCHEMA, json);
        assertTrue(problems.isEmpty(), () -> "中间表示不符合 schema: " + problems);
        assertTrue(json.get("entrypoints").get(0).get("slot").isTextual(), "slot 必须以字符串出现在 JSON 中");
        assertTrue(json.get("mod").get("version").isTextual());
        assertTrue(json.get("artifact").get("sizeBytes").isIntegralNumber());
    }

    @Test
    void everyDerivedElementCarriesProvenance(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.minimalFabricMod(directory);
        UmIr.Mod ir = assertInstanceOf(
                        FabricConverter.Outcome.Converted.class, new FabricConverter().convert(jar))
                .ir();

        assertEquals("fabric.mod.json", ir.entrypoints().get(0).origin().path());
        assertEquals("/entrypoints/main/0", ir.entrypoints().get(0).origin().pointer());
        assertEquals("examplemod.mixins.json", ir.mixins().get(0).origin().path());
        assertEquals("/mixins/0", ir.mixins().get(0).origin().pointer());
        UmIr.Origin injectionOrigin = ir.mixins().get(0).mixins().get(0).injectionTargets().get(0).origin();
        assertEquals("com/example/mixin/ExampleMixin.class", injectionOrigin.path());
        assertTrue(injectionOrigin.pointer().contains("tick()V"), "注入点必须能指回具体的成员位置");
        assertEquals("fabric.mod.json", ir.dependencies().get(0).origin().path());
        assertTrue(ir.dependencies().get(0).origin().pointer().startsWith("/depends/"));
    }

    @Test
    void outputIsByteIdenticalAcrossRuns(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.minimalFabricMod(directory);
        FabricConverter converter = new FabricConverter();

        UmIr.Mod first = assertInstanceOf(FabricConverter.Outcome.Converted.class, converter.convert(jar)).ir();
        UmIr.Mod second = assertInstanceOf(FabricConverter.Outcome.Converted.class, converter.convert(jar)).ir();

        assertEquals(first, second, "同一输入两次转换必须得到相等的中间表示");
        assertEquals(
                mapper.writeValueAsString(first),
                mapper.writeValueAsString(second),
                "序列化结果必须逐字节一致");
        String json = mapper.writeValueAsString(first);
        assertFalse(json.contains(directory.toString()), "中间表示不得包含本机绝对路径");
    }

    /**
     * 已登记的能力缺口不再整件拒绝：制品以 {@code PASS(degraded)} 通过，缺口进台账。
     *
     * <p>这条取代了原来的 {@code refusesWhenAnyDeclarationIsUnmapped}——CLS-006 已收窄：只有
     * 「既没有已登记缺口码、也无法承载」的声明才整件拒绝；有码的缺口是**我们的债**，记台账继续跑。
     * 断言落在三件事上：转换成功、缺口带码与位置、声明面对账（声明 = 承载 + 缺口）。
     */
    @Test
    void registeredGapYieldsADegradedPassInsteadOfWholeArtifactRefusal(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.write(
                directory,
                "examplemod-1.0.0.jar",
                Map.of(
                        "fabric.mod.json",
                        (ModJarBuilder.MINIMAL_METADATA.replace(
                                        "\"schemaVersion\": 1,",
                                        "\"schemaVersion\": 1,\n  \"metadata-key-probe\": {\"note\": \"free metadata\"},"))
                                .getBytes(java.nio.charset.StandardCharsets.UTF_8),
                        "examplemod.mixins.json",
                        ModJarBuilder.MINIMAL_MIXIN_CONFIG.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                        "com/example/mod/ExampleMod.class",
                        ModJarBuilder.classBytes("com.example.mod.ExampleMod"),
                        "com/example/mixin/ExampleMixin.class",
                        ModJarBuilder.classBytes("com.example.mixin.ExampleMixin")));

        FabricConverter.Outcome.Converted converted =
                assertInstanceOf(FabricConverter.Outcome.Converted.class, new FabricConverter().convert(jar));

        assertTrue(
                converted.gaps().stream().anyMatch(gap -> gap.code().equals("METADATA_KEY_UNSUPPORTED")),
                "未承载的元数据键必须带已登记的缺口码进台账，实际: " + converted.gaps());
        assertTrue(
                converted.gaps().stream().allMatch(gap -> !gap.location().isBlank()),
                "每条缺口都要带可复核的位置指针: " + converted.gaps());
        assertEquals(
                converted.reconciliation().declarations(),
                converted.reconciliation().carried() + converted.reconciliation().gaps(),
                "声明面必须对账");
        assertTrue(
                converted.ir().unmappedDeclarations().isEmpty(),
                "缺口走台账，不许残留在中间表示里——IR 只承载能执行的部分");
        List<String> problems = JsonSchemaLite.validate(SCHEMA, mapper.valueToTree(converted.ir()));
        assertTrue(problems.isEmpty(), () -> "PASS(degraded) 的中间表示本身必须完全合规: " + problems);
    }

    @Test
    void modDefectForMissingRequiredMetadata(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.fabricModMissingVersion(directory);

        FabricConverter.Outcome.Refused refused =
                assertInstanceOf(FabricConverter.Outcome.Refused.class, new FabricConverter().convert(jar));

        assertEquals(FailureKind.MOD_DEFECT, refused.refusal().kind());
        assertEquals("MOD_METADATA_MISSING_FIELD", refused.refusal().code());
        assertTrue(refused.auditIr().isEmpty(), "元数据不完整时不可能产出中间表示，必须为空而不是默认值");
        assertTrue(refused.refusal().detail().contains("version"));
    }

    @Test
    void modDefectForMixinClassAbsentFromArtifact(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.fabricModMissingMixinClass(directory);

        FabricConverter.Outcome.Refused refused =
                assertInstanceOf(FabricConverter.Outcome.Refused.class, new FabricConverter().convert(jar));

        assertEquals(FailureKind.MOD_DEFECT, refused.refusal().kind());
        assertEquals("MIXIN_CLASS_ABSENT", refused.refusal().code());
    }

    /**
     * 缺描述符的选择器记为能力缺口，绝不能按方法名猜。
     *
     * <p>原来这里期望整件拒绝；CLS-006 收窄后它走台账（PASS(degraded)），
     * 但「不猜」这个硬约束不变：缺口里必须出现该声明，且携带已登记的码。
     */
    /**
     * 缺描述符的选择器**原样承载**，转换期不替它挑一个落点。
     *
     * <p>澄清一件曾经被写错的事：这个判定不在转换阶段。转换器读到的就是一个没有描述符的选择器，
     * 它必须原样写进 IR（不猜、也不整件拒绝），由预检在宿主索引里判「唯一即定 / 多候选拒绝 / 不存在」。
     * 把「猜」搬到转换期会让同一个选择器在两处得到不同结论；把它藏进缺口台账则会让注入静默不生效。
     */
    @Test
    void descriptorlessSelectorIsCarriedVerbatimForPreflightToJudge(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.fabricModWithAmbiguousSelector(directory);

        FabricConverter.Outcome.Converted converted =
                assertInstanceOf(FabricConverter.Outcome.Converted.class, new FabricConverter().convert(jar));

        List<String> members = converted.ir().mixins().stream()
                .flatMap(config -> config.mixins().stream())
                .flatMap(mixin -> mixin.injectionTargets().stream())
                .map(UmIr.InjectionTarget::member)
                .toList();
        assertFalse(members.isEmpty(), "注入目标不能因为选择器缺描述符而整条消失: " + converted.ir().mixins());
        assertTrue(
                members.stream().anyMatch(member -> !member.contains("(")),
                "缺描述符的选择器必须原样承载（不带括号），转换期不许补一个猜出来的描述符: " + members);
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("运行环境缺少 SHA-256", e);
        }
    }

    @Test
    void artifactsAreReproducibleFixtureBytes(@TempDir Path directory) throws IOException {
        Path first = ModJarBuilder.minimalFabricMod(directory.resolve("a"));
        Path second = ModJarBuilder.minimalFabricMod(directory.resolve("b"));
        assertEquals(
                sha256(Files.readAllBytes(first)),
                sha256(Files.readAllBytes(second)),
                "测试制品必须是可复现的，否则哈希断言没有意义");
        assertEquals("examplemod-1.0.0.jar", first.getFileName().toString());
    }
}
