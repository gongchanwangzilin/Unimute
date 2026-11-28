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

    @Test
    void refusesWhenAnyDeclarationIsUnmapped(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.fabricModWithAccessWidener(directory);

        FabricConverter.Outcome.Refused refused =
                assertInstanceOf(FabricConverter.Outcome.Refused.class, new FabricConverter().convert(jar));

        assertEquals(FailureKind.LOADER_DEFECT, refused.refusal().kind());
        assertEquals("UNMAPPED_DECLARATIONS", refused.refusal().code());
        assertEquals("CLS-006", refused.refusal().clause());
        UmIr.Mod auditIr = refused.auditIr().orElseThrow();
        assertTrue(
                auditIr.unmappedDeclarations().stream()
                        .anyMatch(unmapped -> unmapped.declaration().contains("accessWidener")),
                "未映射声明必须被记录，不能静默丢弃");

        List<String> problems = JsonSchemaLite.validate(SCHEMA, mapper.valueToTree(auditIr));
        assertTrue(
                problems.stream().anyMatch(problem -> problem.contains("unmappedDeclarations")),
                "带缺口的中间表示必须被 schema 拒绝，否则 CLS-006 只是文档");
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

    @Test
    void refusesAmbiguousInjectionSelectorInsteadOfGuessing(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.fabricModWithAmbiguousSelector(directory);

        FabricConverter.Outcome.Refused refused =
                assertInstanceOf(FabricConverter.Outcome.Refused.class, new FabricConverter().convert(jar));

        assertEquals(FailureKind.LOADER_DEFECT, refused.refusal().kind());
        UmIr.Mod auditIr = refused.auditIr().orElseThrow();
        assertTrue(
                auditIr.unmappedDeclarations().stream()
                        .anyMatch(unmapped -> unmapped.declaration().equals("injection-selector-without-descriptor")),
                "缺少描述符的选择器必须记为未映射，绝不能按方法名猜");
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
