package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.ir.UmIr;
import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code required} 的缺省与 {@code injectors.defaultRequire} 的落点。
 *
 * <p>上游 {@code MixinConfig#requiredValue} 是装箱 {@code Boolean}，解析时 {@code required = requiredValue != null
 * && requiredValue.booleanValue() && …}——**键不存在就是 false**。我们曾把缺省写成 true，于是每一个没写这个键的
 * 配置都被当成「必须生效」，其中任何一处 target 解析不到就硬拒整件制品（配置级误杀）。
 *
 * <p>另一条：{@code defaultRequire} 是**每条注入至少匹配几处**，属于 {@link UmIr.MixinConfig#requiredCount()}，
 * 与 {@code required}（目标类缺席时是否跳过整个配置）是两个字段，互相不折算。本用例的唯一变量就是这两个键。
 */
class MixinRequiredDefaultTest {

    private static final String MIXIN_CONFIG_ENTRY = "examplemod.mixins.json";

    @Test
    void requiredDefaultsToFalseWhenTheKeyIsAbsent(@TempDir Path directory) throws IOException {
        UmIr.MixinConfig config = convert(directory, "required-absent.jar", """
                {
                  "package": "com.example.mixin",
                  "mixins": ["ExampleMixin"]
                }
                """);

        assertFalse(config.required(), "上游缺省是 false：目标类缺席时跳过整个配置，而不是把它变成必须生效");
    }

    @Test
    void declaredRequiredTrueIsCarried(@TempDir Path directory) throws IOException {
        UmIr.MixinConfig config = convert(directory, "required-true.jar", """
                {
                  "package": "com.example.mixin",
                  "mixins": ["ExampleMixin"],
                  "required": true
                }
                """);

        assertTrue(config.required(), "显式写的 required 必须原样承载");
    }

    @Test
    void defaultRequireIsNotFoldedIntoRequired(@TempDir Path directory) throws IOException {
        UmIr.MixinConfig config = convert(directory, "default-require-one.jar", """
                {
                  "package": "com.example.mixin",
                  "mixins": ["ExampleMixin"],
                  "injectors": {"defaultRequire": 1}
                }
                """);

        assertFalse(config.required(), "defaultRequire 讲的是注入点计数要求，不能把配置级 required 翻成 true");
        assertEquals(1, config.requiredCount(), "计数要求落在它自己的槽位");
    }

    @Test
    void countAboveOneIsCarriedInsteadOfRefused(@TempDir Path directory) throws IOException {
        UmIr.MixinConfig config = convert(directory, "default-require-two.jar", """
                {
                  "package": "com.example.mixin",
                  "mixins": ["ExampleMixin"],
                  "injectors": {"defaultRequire": 2}
                }
                """);

        assertEquals(2, config.requiredCount(), "上游的「至少匹配 N 处」由 requiredCount 承载，不再按能力缺口拒绝");
        assertFalse(config.required(), "计数要求仍不许把配置级 required 翻成 true");
    }

    @Test
    void absentDefaultRequireMeansNoCountRequirement(@TempDir Path directory) throws IOException {
        UmIr.MixinConfig config = convert(directory, "default-require-absent.jar", """
                {
                  "package": "com.example.mixin",
                  "mixins": ["ExampleMixin"]
                }
                """);

        assertEquals(0, config.requiredCount(), "上游 defaultRequire 缺省是 0（没有计数要求）");
    }

    private static UmIr.MixinConfig convert(Path directory, String fileName, String mixinConfig) throws IOException {
        String metadata = """
                {
                  "schemaVersion": 1,
                  "id": "examplemod",
                  "version": "1.0.0",
                  "mixins": ["%s"]
                }
                """.formatted(MIXIN_CONFIG_ENTRY);
        Path jar = FabricFixtures.mod(fileName, metadata)
                .json(MIXIN_CONFIG_ENTRY, mixinConfig)
                .classEntry("com.example.mixin.ExampleMixin")
                .write(directory);

        FabricConverter.Outcome.Converted converted = assertInstanceOf(
                FabricConverter.Outcome.Converted.class, new FabricConverter().convert(jar));
        assertEquals(1, converted.ir().mixins().size(), "样本里只有一份 mixin 配置");
        return converted.ir().mixins().get(0);
    }
}
