package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.unimute.failure.CapabilityGap;
import dev.unimute.contract.ClauseRegistry;
import dev.unimute.failure.Attribution;
import dev.unimute.failure.FailureKind;
import dev.unimute.ir.UmIr;
import dev.unimute.schema.JsonSchemaLite;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * M1 · Fabric 声明解析的表驱动测试：把 {@code fabric.mod.json} 各字段的合法形态与必须拒绝的非法形态钉死。
 *
 * <p>每个断言都落在可核对的事实上——失败码、归因标签、条款、unmapped 的声明名与指针、排序结果——
 * 而不是“没有抛异常”。样本一律是真实 jar，条目是真实编译的 {@code .class}。
 *
 * <p>能力白名单来自 {@code docs/ir-spec-v1.md} 第 4 节：白名单外的声明必须进入
 * {@code unmappedDeclarations} 并导致拒绝（CLS-006），不得扩白名单、不得静默跳过。
 */
class FabricDeclarationParsingTest {

    private static final Path SCHEMA = ClauseRegistry.resolveRepositoryRoot().resolve("schema/umir-v1.schema.json");

    private static final ObjectMapper MAPPER = new ObjectMapper();

    // ---------------------------------------------------------------- 入口点

    @Test
    void multipleEntrypointsInSameSlotKeepBothWithDeclarationIndexedPointers(@TempDir Path directory)
            throws IOException {
        Path jar = FabricFixtures.mod(
                        "examplemod-two-entrypoints.jar",
                        """
                        {
                          "schemaVersion": 1,
                          "id": "examplemod",
                          "version": "1.0.0",
                          "entrypoints": {
                            "main": ["com.example.mod.ExampleMod", "com.example.other.OtherMod"]
                          }
                        }
                        """)
                .classEntry("com.example.mod.ExampleMod")
                .classEntry("com.example.other.OtherMod")
                .write(directory);

        UmIr.Mod ir = converted(new FabricConverter().convert(jar)).ir();

        assertEquals(
                List.of("com.example.mod.ExampleMod", "com.example.other.OtherMod"),
                ir.entrypoints().stream().map(UmIr.Entrypoint::className).toList(),
                "同一插槽的两个入口点都保留，并按 className 排序");
        assertEquals(
                List.of("/entrypoints/main/0", "/entrypoints/main/1"),
                ir.entrypoints().stream().map(entrypoint -> entrypoint.origin().pointer()).toList(),
                "指针必须按声明下标定位，不能随排序漂移");
        for (UmIr.Entrypoint entrypoint : ir.entrypoints()) {
            assertEquals(UmIr.Slot.INIT, entrypoint.slot());
            assertEquals("onInitialize", entrypoint.methodName());
            assertEquals("()V", entrypoint.descriptor());
            assertEquals("net.fabricmc.api.ModInitializer", entrypoint.sourceInterface());
        }
        assertTrue(ir.unmappedDeclarations().isEmpty());
    }

    @Test
    void entrypointOrderIsIndependentOfDeclarationOrder(@TempDir Path directory) throws IOException {
        Path jar = FabricFixtures.mod(
                        "examplemod-reversed-entrypoints.jar",
                        """
                        {
                          "schemaVersion": 1,
                          "id": "examplemod",
                          "version": "1.0.0",
                          "entrypoints": {
                            "main": ["com.example.other.OtherMod", "com.example.mod.ExampleMod"]
                          }
                        }
                        """)
                .classEntry("com.example.mod.ExampleMod")
                .classEntry("com.example.other.OtherMod")
                .write(directory);

        UmIr.Mod ir = converted(new FabricConverter().convert(jar)).ir();

        assertEquals(
                List.of("com.example.mod.ExampleMod", "com.example.other.OtherMod"),
                ir.entrypoints().stream().map(UmIr.Entrypoint::className).toList(),
                "输出顺序由 className 决定，与声明顺序无关");
        assertEquals(
                List.of("/entrypoints/main/1", "/entrypoints/main/0"),
                ir.entrypoints().stream().map(entrypoint -> entrypoint.origin().pointer()).toList(),
                "排序后指针仍指回各自的声明下标");
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({
        "main, INIT, onInitialize, ()V, net.fabricmc.api.ModInitializer",
        "client, CLIENT_INIT, onInitializeClient, ()V, net.fabricmc.api.ClientModInitializer",
        "server, SERVER_INIT, onInitializeServer, ()V, net.fabricmc.api.DedicatedServerModInitializer",
        "preLaunch, PRE_LAUNCH, onPreLaunch, ()V, net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint"
    })
    void eachWhitelistedEntrypointKeyMapsToItsSlotContract(
            String key,
            UmIr.Slot slot,
            String methodName,
            String descriptor,
            String sourceInterface,
            @TempDir Path directory)
            throws IOException {
        String metadata = """
                {
                  "schemaVersion": 1,
                  "id": "examplemod",
                  "version": "1.0.0",
                  "entrypoints": {"%s": ["com.example.mod.ExampleMod"]}
                }
                """
                .formatted(key);
        Path jar = FabricFixtures.mod("examplemod-" + key + ".jar", metadata)
                .classEntry("com.example.mod.ExampleMod")
                .write(directory);

        UmIr.Mod ir = converted(new FabricConverter().convert(jar)).ir();

        assertEquals(1, ir.entrypoints().size());
        UmIr.Entrypoint entrypoint = ir.entrypoints().get(0);
        assertEquals(slot, entrypoint.slot());
        assertEquals(methodName, entrypoint.methodName());
        assertEquals(descriptor, entrypoint.descriptor());
        assertEquals(sourceInterface, entrypoint.sourceInterface());
        assertEquals(key, pointerSlot(entrypoint), "指针必须指回声明所在的入口点键");
    }

    // ------------------------------------------------- 未映射声明 → LOADER_DEFECT

    static Stream<Arguments> unmappedDeclarationCases() {
        return Stream.of(
                Arguments.of(
                        "未来的 schemaVersion=2",
                        """
                        {
                          "schemaVersion": 2,
                          "id": "examplemod",
                          "version": "1.0.0",
                          "entrypoints": {"main": ["com.example.mod.ExampleMod"]}
                        }
                        """,
                        "schemaVersion=2",
                        "fabric.mod.json#/schemaVersion"));
    }

    /**
     * 对象形式的入口点带 {@code adapter: "default"}：默认适配器就是恒等适配器，UMIR 有等价表达，
     * 所以它现在被承载而不是记成未映射声明。断言落在「入口点真的进了 IR」上——只看「没有缺口」
     * 分不清「承载了」和「整条被丢掉了」。
     */
    @Test
    void objectFormEntrypointWithDefaultAdapterIsCarried(@TempDir Path directory) throws IOException {
        Path jar = jarWithExampleEntrypoint(directory, "examplemod-adapter.jar", """
                {
                  "schemaVersion": 1,
                  "id": "examplemod",
                  "version": "1.0.0",
                  "entrypoints": {
                    "main": [{"value": "com.example.mod.ExampleMod", "adapter": "default"}]
                  }
                }
                """);

        FabricConverter.Outcome.Converted converted = assertInstanceOf(
                FabricConverter.Outcome.Converted.class, new FabricConverter().convert(jar),
                "default 适配器是恒等适配器，没有等价表达缺口的制品不许被拒");

        assertEquals(1, converted.ir().entrypoints().size(), "入口点必须真的进 IR，不是被整条丢掉");
        assertEquals("com.example.mod.ExampleMod", converted.ir().entrypoints().get(0).className());
        assertTrue(
                converted.gaps().isEmpty(),
                "恒等适配器是承载，不是缺口：干净夹具出现缺口说明判据放松了（缺口会被算成我方债）："
                        + converted.gaps());
        assertEquals(
                converted.gaps().size(), converted.reconciliation().gaps(), "台账条数与缺口行数必须一致");
    }

    /**
     * 我们不认识的入口点键（{@code modmenu}）：键是元数据，制品照跑，记一条能力缺口（我方债），
     * 不进 {@code unmappedDeclarations}——进了那栏就等于按 CLS-006 拒绝整件制品。
     */
    @Test
    void unknownEntrypointKeyBecomesACapabilityGap(@TempDir Path directory) throws IOException {
        Path jar = jarWithExampleEntrypoint(directory, "examplemod-modmenu.jar", """
                {
                  "schemaVersion": 1,
                  "id": "examplemod",
                  "version": "1.0.0",
                  "entrypoints": {
                    "main": ["com.example.mod.ExampleMod"],
                    "modmenu": [{"value": "com.example.mod.ModMenuIntegration"}]
                  }
                }
                """);

        FabricConverter.Outcome.Converted converted = assertInstanceOf(
                FabricConverter.Outcome.Converted.class, new FabricConverter().convert(jar),
                "没映射的入口点键是能力缺口，不是制品缺陷");

        assertEquals(1, converted.gaps().size(), "一个没映射的入口点键就是一条缺口：" + converted.gaps());
        CapabilityGap gap = converted.gaps().get(0);
        assertEquals("ENTRYPOINT_SLOT_UNKNOWN", gap.code(), "缺口要带已登记的码：" + gap);
        assertEquals("entrypoints-slot.modmenu", gap.declaration(), "缺口要挂在那条声明上（制品原文的键名）：" + gap);
        assertTrue(
                gap.location().contains("fabric.mod.json"),
                "缺口行必须指回描述符里那一处，位置不许留空：" + gap.location());
        assertTrue(converted.ir().unmappedDeclarations().isEmpty(), "键不进 unmappedDeclarations");
        assertEquals(
                converted.gaps().size(), converted.reconciliation().gaps(), "台账条数与缺口行数必须一致");
        assertEquals(1, converted.ir().entrypoints().size(), "已知的那条入口点照常承载");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("unmappedDeclarationCases")
    void unmappedDeclarationIsRefusedAsLoaderDefect(
            String scenario, String metadata, String expectedDeclaration, String expectedPointer, @TempDir Path directory)
            throws IOException {
        Path jar = jarWithExampleEntrypoint(directory, "examplemod-unmapped.jar", metadata);

        FabricConverter.Outcome.Refused refused =
                assertInstanceOf(FabricConverter.Outcome.Refused.class, new FabricConverter().convert(jar));

        assertEquals(FailureKind.LOADER_DEFECT, refused.refusal().kind(), "能力缺口归加载器，不归模组");
        assertEquals("UNMAPPED_DECLARATIONS", refused.refusal().code());
        assertEquals("CLS-006", refused.refusal().clause());

        UmIr.Mod auditIr = refused.auditIr().orElseThrow();
        assertEquals(1, auditIr.unmappedDeclarations().size(), "只记录真正无法映射的那一条，不多不少");
        UmIr.UnmappedDeclaration unmapped = auditIr.unmappedDeclarations().get(0);
        assertEquals(expectedDeclaration, unmapped.declaration());
        assertEquals(expectedPointer, unmapped.pointer());
        assertTrue(unmapped.reason().length() >= 8, "未映射理由必须具体，不能是空泛表述");

        List<String> problems = JsonSchemaLite.validate(SCHEMA, MAPPER.valueToTree(auditIr));
        assertTrue(
                problems.stream().anyMatch(problem -> problem.contains("unmappedDeclarations")),
                "带缺口的中间表示必须被 schema 拒绝，否则拒绝只是装饰");
    }

    // ------------------------------------------------ 模组自身缺陷 → MOD_DEFECT

    static Stream<Arguments> modDefectCases() {
        return Stream.of(
                Arguments.of(
                        "入口点类不在制品内",
                        """
                        {
                          "schemaVersion": 1,
                          "id": "examplemod",
                          "version": "1.0.0",
                          "entrypoints": {"main": ["com.example.mod.MissingMod"]}
                        }
                        """,
                        "ENTRYPOINT_CLASS_ABSENT",
                        "com/example/mod/MissingMod.class",
                        "com.example.mod.MissingMod"),
                Arguments.of(
                        "依赖版本谓词是数字",
                        """
                        {
                          "schemaVersion": 1,
                          "id": "examplemod",
                          "version": "1.0.0",
                          "entrypoints": {"main": ["com.example.mod.ExampleMod"]},
                          "depends": {"minecraft": 1.21}
                        }
                        """,
                        "DEPENDENCY_METADATA_INVALID",
                        "fabric.mod.json#/depends/minecraft",
                        "depends.minecraft"),
                Arguments.of(
                        "依赖版本谓词是混入非字符串的数组",
                        """
                        {
                          "schemaVersion": 1,
                          "id": "examplemod",
                          "version": "1.0.0",
                          "entrypoints": {"main": ["com.example.mod.ExampleMod"]},
                          "depends": {"minecraft": [">=1.21", 1.22]}
                        }
                        """,
                        "DEPENDENCY_METADATA_INVALID",
                        "fabric.mod.json#/depends/minecraft",
                        "depends.minecraft"),
                Arguments.of(
                        "entrypoints 不是对象",
                        """
                        {
                          "schemaVersion": 1,
                          "id": "examplemod",
                          "version": "1.0.0",
                          "entrypoints": []
                        }
                        """,
                        "MOD_METADATA_INVALID",
                        "fabric.mod.json#/entrypoints",
                        "entrypoints"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("modDefectCases")
    void modDefectIsRefusedWithoutPartialIr(
            String scenario,
            String metadata,
            String expectedCode,
            String expectedLocation,
            String expectedDetailFragment,
            @TempDir Path directory)
            throws IOException {
        Path jar = jarWithExampleEntrypoint(directory, "examplemod-moddefect.jar", metadata);

        FabricConverter.Outcome.Refused refused =
                assertInstanceOf(FabricConverter.Outcome.Refused.class, new FabricConverter().convert(jar));

        assertEquals(FailureKind.MOD_DEFECT, refused.refusal().kind());
        assertEquals(expectedCode, refused.refusal().code());
        assertEquals("CLS-006", refused.refusal().clause());
        assertTrue(
                refused.refusal().detail().contains(expectedDetailFragment),
                () -> "拒绝理由必须点出具体位置，实际: " + refused.refusal().detail());
        assertTrue(
                refused.refusal().attribution() instanceof Attribution.SingleModArtifact single
                        && single.locationsInModArtifact().contains(expectedLocation),
                () -> "归因证据必须定位到制品内部: " + refused.refusal().attribution());
        assertTrue(refused.auditIr().isEmpty(), "模组缺陷下不得产出中间表示，更不得产出默认值");
    }

    // ---------------------------------------------------------------- 依赖

    @Test
    void fiveDependencySectionsMapToKindsAndSortByModIdThenKind(@TempDir Path directory) throws IOException {
        Path jar = jarWithExampleEntrypoint(
                directory,
                "examplemod-dependencies.jar",
                """
                {
                  "schemaVersion": 1,
                  "id": "examplemod",
                  "version": "1.0.0",
                  "entrypoints": {"main": ["com.example.mod.ExampleMod"]},
                  "depends": {"minecraft": ">=1.20 <1.21", "shared_mod": ">=2"},
                  "recommends": {"modmenu": ">=10"},
                  "suggests": {"shared_mod": ">=3", "jei": "*"},
                  "breaks": {"old_core": "<1.0"},
                  "conflicts": {"bad_mod": ">=0"}
                }
                """);

        UmIr.Mod ir = converted(new FabricConverter().convert(jar)).ir();

        assertEquals(
                List.of(
                        "bad_mod|CONFLICTS|>=0",
                        "jei|SUGGESTS|*",
                        "minecraft|REQUIRED|>=1.20 <1.21",
                        "modmenu|RECOMMENDS|>=10",
                        "old_core|BREAKS|<1.0",
                        "shared_mod|REQUIRED|>=2",
                        "shared_mod|SUGGESTS|>=3"),
                ir.dependencies().stream()
                        .map(dependency ->
                                dependency.modId() + "|" + dependency.kind() + "|" + dependency.versionRange())
                        .toList(),
                "五个依赖段分别映射为 REQUIRED/RECOMMENDS/SUGGESTS/BREAKS/CONFLICTS，并按 (modId, kind) 排序");
        assertEquals(
                List.of(
                        "/conflicts/bad_mod",
                        "/suggests/jei",
                        "/depends/minecraft",
                        "/recommends/modmenu",
                        "/breaks/old_core",
                        "/depends/shared_mod",
                        "/suggests/shared_mod"),
                ir.dependencies().stream().map(dependency -> dependency.origin().pointer()).toList(),
                "每条依赖的指针必须指回它出现的那个依赖段");
    }

    /**
     * 版本谓词的数组形式：fabric-loader 的语义是「任一子句成立」。
     *
     * <p>依据是上游 0.15.11 的 `ModDependencyImpl#matches`（`ranges` 里任一 predicate 命中即真，
     * `ModDependencyImpl.java:57-63`），而 `VersionPredicateParser#parse(Collection)` 把每个字符串各自
     * 解析成一条 predicate（`VersionPredicateParser.java:101-106`）。所以把数组拼成 `||` 析取是语义无损的，
     * 我们此前把它记成「无法搬运」是欠账：区间解析能力不足，不是制品写错。
     *
     * <p>断言落在承载结果上（依赖进了 IR、范围是那条析取、指针指回原始位置），不是只看「没有缺口」。
     */
    @Test
    void stringArrayDependencyRangeIsCarriedAsADisjunction(@TempDir Path directory) throws IOException {
        Path jar = jarWithExampleEntrypoint(
                directory,
                "examplemod-array-depends.jar",
                """
                {
                  "schemaVersion": 1,
                  "id": "examplemod",
                  "version": "1.0.0",
                  "entrypoints": {"main": ["com.example.mod.ExampleMod"]},
                  "depends": {"minecraft": [">=1.20", "<1.21"], "fabricloader": ">=0.15.0"}
                }
                """);

        FabricConverter.Outcome.Converted converted = assertInstanceOf(
                FabricConverter.Outcome.Converted.class, new FabricConverter().convert(jar),
                "数组形式的版本谓词我们已经能求值，不许再整件拒绝");
        UmIr.Mod ir = converted.ir();

        assertEquals(
                List.of("fabricloader|REQUIRED|>=0.15.0", "minecraft|REQUIRED|>=1.20 || <1.21"),
                ir.dependencies().stream()
                        .map(dependency ->
                                dependency.modId() + "|" + dependency.kind() + "|" + dependency.versionRange())
                        .toList(),
                "数组按「任一子句成立」拼成一条析取，语义与上游一致");
        assertEquals(
                "/depends/minecraft",
                ir.dependencies().get(1).origin().pointer(),
                "指针要指回数组所在的依赖行，不是某一项");
        assertTrue(ir.unmappedDeclarations().isEmpty(), "能搬运的依赖不许再留在未映射栏：" + ir.unmappedDeclarations());
        assertEquals(1, ir.entrypoints().size(), "入口点不受影响");
    }

    // ---------------------------------------------------------------- Mixin

    @Test
    void mixinConfigsAreSortedByConfigIdAndKeepTheirOwnPackage(@TempDir Path directory) throws IOException {
        Path jar = FabricFixtures.mod(
                        "examplemod-two-mixin-configs.jar",
                        """
                        {
                          "schemaVersion": 1,
                          "id": "examplemod",
                          "version": "1.0.0",
                          "entrypoints": {"main": ["com.example.mod.ExampleMod"]},
                          "mixins": ["zeta.mixins.json", "alpha.mixins.json"]
                        }
                        """)
                .classEntry("com.example.mod.ExampleMod")
                .json(
                        "zeta.mixins.json",
                        """
                        {"package": "com.example.other.mixin", "mixins": ["OtherMixin"]}
                        """)
                .json(
                        "alpha.mixins.json",
                        """
                        {"package": "com.example.mixin", "mixins": ["ExampleMixin"]}
                        """)
                .classEntry("com.example.other.mixin.OtherMixin")
                .classEntry("com.example.mixin.ExampleMixin")
                .write(directory);

        UmIr.Mod ir = converted(new FabricConverter().convert(jar)).ir();

        assertEquals(
                List.of("alpha.mixins.json", "zeta.mixins.json"),
                ir.mixins().stream().map(UmIr.MixinConfig::configId).toList(),
                "多个 Mixin 配置按 configId 排序");
        UmIr.MixinConfig alpha = ir.mixins().get(0);
        UmIr.MixinConfig zeta = ir.mixins().get(1);
        assertEquals("alpha.mixins.json", alpha.configEntry());
        assertEquals("com.example.mixin", alpha.packageName());
        assertEquals(
                List.of("com.example.mixin.ExampleMixin"),
                alpha.mixins().stream().map(UmIr.MixinClass::className).toList());
        assertEquals("/mixins/1", alpha.origin().pointer(), "排序后的配置仍指回它在 fabric.mod.json 中的声明下标");
        assertEquals("zeta.mixins.json", zeta.configEntry());
        assertEquals("com.example.other.mixin", zeta.packageName());
        assertEquals(
                List.of("com.example.other.mixin.OtherMixin"),
                zeta.mixins().stream().map(UmIr.MixinClass::className).toList());
        assertEquals("/mixins/0", zeta.origin().pointer());
        assertTrue(
                alpha.mixins().get(0).injectionTargets().stream()
                        .allMatch(target -> "net.minecraft.client.MinecraftClient".equals(target.targetClass())));
    }

    @Test
    void mixinClassesWithinOneConfigAreSortedByClassName(@TempDir Path directory) throws IOException {
        Path jar = FabricFixtures.mod(
                        "examplemod-unsorted-mixins.jar",
                        """
                        {
                          "schemaVersion": 1,
                          "id": "examplemod",
                          "version": "1.0.0",
                          "entrypoints": {"main": ["com.example.mod.ExampleMod"]},
                          "mixins": ["examplemod.mixins.json"]
                        }
                        """)
                .classEntry("com.example.mod.ExampleMod")
                .json(
                        "examplemod.mixins.json",
                        """
                        {"package": "com.example.mixin", "mixins": ["ZebraMixin", "AntMixin"]}
                        """)
                .classAt("dev.unimute.convert.FabricFixtures$ZebraMixin", "com/example/mixin/ZebraMixin.class")
                .classAt("dev.unimute.convert.FabricFixtures$AntMixin", "com/example/mixin/AntMixin.class")
                .write(directory);

        UmIr.Mod ir = converted(new FabricConverter().convert(jar)).ir();

        assertEquals(
                List.of("com.example.mixin.AntMixin", "com.example.mixin.ZebraMixin"),
                ir.mixins().get(0).mixins().stream().map(UmIr.MixinClass::className).toList(),
                "配置内的 Mixin 类按类名排序，与配置里的声明顺序无关");
        assertEquals(
                List.of("com/example/mixin/AntMixin.class", "com/example/mixin/ZebraMixin.class"),
                ir.mixins().get(0).mixins().stream().map(UmIr.MixinClass::classEntry).toList());
    }

    @Test
    void absentMixinClassIsModDefectPinnedToItsDeclarationInTheConfig(@TempDir Path directory) throws IOException {
        Path jar = FabricFixtures.mod(
                        "examplemod-missing-mixin.jar",
                        """
                        {
                          "schemaVersion": 1,
                          "id": "examplemod",
                          "version": "1.0.0",
                          "entrypoints": {"main": ["com.example.mod.ExampleMod"]},
                          "mixins": ["examplemod.mixins.json"]
                        }
                        """)
                .classEntry("com.example.mod.ExampleMod")
                .json(
                        "examplemod.mixins.json",
                        """
                        {"package": "com.example.mixin", "mixins": ["GhostMixin"]}
                        """)
                .write(directory);

        FabricConverter.Outcome.Refused refused =
                assertInstanceOf(FabricConverter.Outcome.Refused.class, new FabricConverter().convert(jar));

        assertEquals(FailureKind.MOD_DEFECT, refused.refusal().kind());
        assertEquals("MIXIN_CLASS_ABSENT", refused.refusal().code());
        assertTrue(refused.refusal().detail().contains("com.example.mixin.GhostMixin"));
        assertTrue(
                refused.refusal().attribution() instanceof Attribution.SingleModArtifact single
                        && single.locationsInModArtifact().contains("examplemod.mixins.json#/mixins/0"),
                () -> "定位必须指回运维可见的配置文件指针，而不是裸 JSON 指针: "
                        + refused.refusal().attribution());
        assertTrue(refused.auditIr().isEmpty());
    }

    // ---------------------------------------------------------------- 纯展示键

    @Test
    void nullabilityAnnotationsAreHarmless(@TempDir Path directory) throws IOException {
        Path jar = FabricFixtures.mod(
                        "examplemod-nullable.jar",
                        """
                        {
                          "schemaVersion": 1,
                          "id": "examplemod",
                          "version": "1.0.0",
                          "mixins": ["examplemod.mixins.json"]
                        }
                        """)
                .json("examplemod.mixins.json", """
                        {"package": "com.example.mixin", "mixins": ["NullableAnnotatedMixin"]}
                        """)
                .classEntry("com.example.mixin.NullableAnnotatedMixin")
                .write(directory);

        UmIr.Mod ir = converted(new FabricConverter().convert(jar)).ir();

        assertTrue(ir.unmappedDeclarations().isEmpty(), () -> "@Nullable 等空值注解不得产生未映射声明: "
                + ir.unmappedDeclarations());
        assertEquals(1, ir.mixins().get(0).mixins().get(0).injectionTargets().size());
    }

    @Test
    void presentationalKeysProduceNoUnmappedDeclarations(@TempDir Path directory) throws IOException {
        Path jar = FabricFixtures.mod(
                "examplemod-presentational.jar",
                """
                {
                  "schemaVersion": 1,
                  "id": "examplemod",
                  "version": "1.0.0",
                  "name": "Example Mod",
                  "description": "A mod that deliberately does nothing at all.",
                  "authors": [{"name": "Alice", "contact": {"email": "alice@example.com"}}],
                  "contributors": ["Bob"],
                  "contact": {"homepage": "https://example.com/examplemod"},
                  "license": "MIT",
                  "icon": "assets/examplemod/icon.png",
                  "entrypoints": {"main": ["com.example.mod.ExampleMod"]}
                }
                """)
                .classEntry("com.example.mod.ExampleMod")
                .write(directory);

        UmIr.Mod ir = converted(new FabricConverter().convert(jar)).ir();

        assertEquals(List.of(), ir.unmappedDeclarations(), "纯展示键不携带行为语义，不得记为未映射");
        assertEquals("Example Mod", ir.mod().name());
        assertEquals(1, ir.entrypoints().size());
        assertTrue(ir.dependencies().isEmpty());
        assertTrue(ir.mixins().isEmpty());
        List<String> problems = JsonSchemaLite.validate(SCHEMA, MAPPER.valueToTree(ir));
        assertTrue(problems.isEmpty(), () -> "可加载的中间表示必须通过 schema: " + problems);
    }

    // ---------------------------------------------------------------- 辅助

    /** 含一个合法入口点类的制品：入口点解析先于依赖/Mixin，避免别的缺陷掩盖被测缺陷。 */
    private static Path jarWithExampleEntrypoint(Path directory, String fileName, String metadata)
            throws IOException {
        return FabricFixtures.mod(fileName, metadata)
                .classEntry("com.example.mod.ExampleMod")
                .write(directory);
    }

    private static FabricConverter.Outcome.Converted converted(FabricConverter.Outcome outcome) {
        return assertInstanceOf(FabricConverter.Outcome.Converted.class, outcome);
    }

    private static String pointerSlot(UmIr.Entrypoint entrypoint) {
        String pointer = entrypoint.origin().pointer();
        String trimmed = pointer.substring("/entrypoints/".length());
        return trimmed.substring(0, trimmed.indexOf('/'));
    }
}
