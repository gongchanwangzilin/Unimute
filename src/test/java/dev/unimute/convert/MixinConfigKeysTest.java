package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.CapabilityGapCodes;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Mixin 配置键表的口径：**每个进白名单的键要么有读取点，要么有缺口产出点**。
 *
 * <p>真实事故：`BadOptimizations-3.0.1-1.20.1.jar` 的 `mixinPriority` 不在白名单，一条标准配置键
 * 把整组装载挡停（44 件从未被评估）。它是 Mixin 的标准键，缺省 1000，决定同一目标类上多个 mixin 的
 * 应用顺序——**放行却丢掉值**同样不行：顺序会改变注入结果。
 */
class MixinConfigKeysTest {

    private static final String CONFIG = "keys.mixins.json";

    /** 排序键必须被读到，并且值原样留痕（UMIR v1 没有排序槽位，值不许静默消失）。 */
    @Test
    void orderingKeysAreReadAndTheirValuesAreKept(@TempDir Path directory) throws IOException {
        Path jar = jar(directory, """
                {
                  "package": "com.example.mixin",
                  "mixins": ["ExampleMixin"],
                  "priority": 1100,
                  "mixinPriority": 1500
                }
                """);

        FabricConverter.Outcome.Converted converted = assertInstanceOf(
                FabricConverter.Outcome.Converted.class, new FabricConverter().convert(jar),
                "标准配置键把整组挡停是误杀");

        List<String> ignored = converted.ir().mixins().get(0).ignoredKeys();
        assertTrue(ignored.contains("priority=1100"), "配置级权重要带值留痕：" + ignored);
        assertTrue(ignored.contains("mixinPriority=1500"), "同目标类上的应用顺序要带值留痕：" + ignored);
        assertTrue(
                converted.gaps().stream().noneMatch(gap -> gap.declaration().startsWith("mixinConfig.priority")
                        || gap.declaration().startsWith("mixinConfig.mixinPriority")),
                "有读取点的键不该同时记缺口：" + converted.gaps());
    }

    /** 没有读取点的键不进白名单：`overwrites` 改变覆盖语义，我们是缺口，不是放行。 */
    @Test
    void keysWithoutAReaderBecomeCapabilityGaps(@TempDir Path directory) throws IOException {
        Path jar = jar(directory, """
                {
                  "package": "com.example.mixin",
                  "mixins": ["ExampleMixin"],
                  "overwrites": {"conformVisibility": true}
                }
                """);

        FabricConverter.Outcome.Converted converted = assertInstanceOf(
                FabricConverter.Outcome.Converted.class, new FabricConverter().convert(jar));

        assertTrue(
                converted.gaps().stream().anyMatch(gap -> gap.declaration().startsWith("mixinConfig.overwrites")
                        && gap.code().equals(CapabilityGapCodes.Code.METADATA_KEY_UNSUPPORTED.code())),
                "没有读取点的键必须是缺口（我方债），不许静默放行：" + converted.gaps());
    }

    /** `setSourceFile` 只影响 Mixin 自己的栈信息，识别并留痕即可。 */
    @Test
    void presentationalKeysAreTracedNotRejected(@TempDir Path directory) throws IOException {
        Path jar = jar(directory, """
                {
                  "package": "com.example.mixin",
                  "mixins": ["ExampleMixin"],
                  "setSourceFile": false,
                  "compatibilityLevel": "JAVA_17"
                }
                """);

        FabricConverter.Outcome.Converted converted = assertInstanceOf(
                FabricConverter.Outcome.Converted.class, new FabricConverter().convert(jar));

        List<String> ignored = converted.ir().mixins().get(0).ignoredKeys();
        assertTrue(ignored.contains("setSourceFile"), ignored.toString());
        assertTrue(ignored.contains("compatibilityLevel"), ignored.toString());
    }

    private static Path jar(Path directory, String config) throws IOException {
        return FabricFixtures.mod("keys.jar", """
                {
                  "schemaVersion": 1,
                  "id": "examplemod",
                  "version": "1.0.0",
                  "mixins": ["%s"]
                }
                """.formatted(CONFIG))
                .json(CONFIG, config)
                .classEntry("com.example.mixin.ExampleMixin")
                .write(directory);
    }
}
