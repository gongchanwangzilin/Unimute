package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.ir.UmIr;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 配置级排序权重必须真的落进 IR，而不是「校验过 → 记缺口 → 按缺省 1000 处理」。
 *
 * <p>来由：IR 的 {@code MixinConfig.priority} / {@code mixinPriority}（L3 加的槽位）落地之前，
 * 转换器对这两个键的处置是「读出来校验取值、然后记一条能力缺口」——放行但丢值，等于把上游的应用顺序
 * 换成我们自己的顺序，而顺序错了只在「两份注入打到同一处」时才显形，日志与用例都看不出来。
 * 槽位落地后按值承载，并保留上游的两个缺省语义：没写与 {@code -1} 都折成 {@code DEFAULT_PRIORITY}。
 */
class MixinPriorityCarriedTest {

    @Test
    void fabricConfigPriorityLandsInIr(@TempDir Path directory) throws IOException {
        UmIr.MixinConfig config = fabric(directory, """
                {
                  "package": "com.example.mixin",
                  "mixins": ["ExampleMixin"],
                  "priority": 1100,
                  "mixinPriority": 1500
                }
                """);

        assertEquals(1100, config.priority(), "配置级优先级必须按值承载");
        assertEquals(1500, config.mixinPriority(), "类级缺省优先级必须按值承载");
        assertTrue(
                config.ignoredKeys().stream().noneMatch(key -> key.startsWith("priority")),
                "读了的键不许进「我们放弃了什么」：" + config.ignoredKeys());
    }

    @Test
    void absentPriorityFoldsToUpstreamDefault(@TempDir Path directory) throws IOException {
        UmIr.MixinConfig config = fabric(directory, """
                {
                  "package": "com.example.mixin",
                  "mixins": ["ExampleMixin"]
                }
                """);

        assertEquals(UmIr.MixinConfig.DEFAULT_PRIORITY, config.priority());
        assertEquals(UmIr.MixinConfig.DEFAULT_PRIORITY, config.mixinPriority());
    }

    @Test
    void upstreamMinusOneMeansUseTheDefault(@TempDir Path directory) throws IOException {
        UmIr.MixinConfig config = fabric(directory, """
                {
                  "package": "com.example.mixin",
                  "mixins": ["ExampleMixin"],
                  "priority": -1,
                  "mixinPriority": -1
                }
                """);

        assertEquals(UmIr.MixinConfig.DEFAULT_PRIORITY, config.priority(), "-1 是上游的「用默认值」，不是负权重");
        assertEquals(UmIr.MixinConfig.DEFAULT_PRIORITY, config.mixinPriority());
    }

    @Test
    void anyOtherNegativeIsRefusedInsteadOfBeingGuessed(@TempDir Path directory) throws IOException {
        FabricConverter.Outcome.Refused refused = assertInstanceOf(
                FabricConverter.Outcome.Refused.class,
                new FabricConverter().convert(jar(directory, """
                        {
                          "package": "com.example.mixin",
                          "mixins": ["ExampleMixin"],
                          "priority": -7
                        }
                        """)));

        assertTrue(refused.refusal().detail().contains("priority"), refused.refusal().detail());
    }

    @Test
    void neoForgeConfigPriorityLandsInIr(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.neoForge("neoprio-1.0.0.jar", ModJarBuilder.NEOFORGE_METADATA)
                .modClass("com.example.neoforge.NeoExampleMod", "neomod", true)
                .entry(ModJarBuilder.NEOFORGE_MIXIN_CONFIG_ENTRY, """
                        {
                          "package": "com.example.mixin",
                          "mixins": ["ExampleMixin"],
                          "priority": 1200,
                          "mixinPriority": 900
                        }
                        """)
                .write(directory);

        UmIr.MixinConfig config = assertInstanceOf(
                        NeoForgeConverter.Outcome.Converted.class,
                        new NeoForgeConverter().convert(SourceJar.open(jar)))
                .ir()
                .mixins()
                .get(0);

        assertEquals(1200, config.priority());
        assertEquals(900, config.mixinPriority(), "900 小于缺省，说明折默认值没把声明值盖掉");
    }

    // ---- 制品构造 ----

    private static UmIr.MixinConfig fabric(Path directory, String configJson) throws IOException {
        return assertInstanceOf(
                        FabricConverter.Outcome.Converted.class,
                        new FabricConverter().convert(jar(directory, configJson)))
                .ir()
                .mixins()
                .get(0);
    }

    private static Path jar(Path directory, String configJson) throws IOException {
        return ModJarBuilder.write(
                directory,
                "fabricprio.jar",
                new java.util.LinkedHashMap<>(java.util.Map.of(
                        "fabric.mod.json",
                        ("{\"schemaVersion\":1,\"id\":\"prio\",\"version\":\"1.0.0\",\"mixins\":[\"prio.mixins.json\"]}")
                                .getBytes(StandardCharsets.UTF_8),
                        "prio.mixins.json",
                        configJson.getBytes(StandardCharsets.UTF_8),
                        "com/example/mixin/ExampleMixin.class",
                        ModJarBuilder.classBytes("com.example.mixin.ExampleMixin"))));
    }
}
