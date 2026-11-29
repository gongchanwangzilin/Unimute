package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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

    /**
     * 排序键被校验、按值承载、且不写进 {@code ignoredKeys}。
     *
     * <p>`ignoredKeys` 的语义是「这个键我们没认、丢了」。`priority`/`mixinPriority` 我们读了值，
     * 把名字写进去等于在台账里留一句假话——报表读那一栏是为了知道「放弃了什么」，写进去会让读者以为它被处理过。
     *
     * <p>槽位（{@code UmIr.MixinConfig.priority}/{@code mixinPriority}）落地前，它们的归宿是缺口；
     * 落地后必须有值承载且**不再产生缺口**——「校验过就按缺省处理」等于把上游的应用顺序换成我们自己的。
     */
    @Test
    void orderingKeysAreValidatedAndCarriedWithoutGaps(@TempDir Path directory) throws IOException {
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
        assertTrue(
                ignored.stream().noneMatch(key -> key.startsWith("priority") || key.startsWith("mixinPriority")),
                "读了的键不许出现在「我们放弃了什么」里：" + ignored);
        assertEquals(1100, converted.ir().mixins().get(0).priority(), "配置级优先级要按值承载");
        assertEquals(1500, converted.ir().mixins().get(0).mixinPriority(), "类级缺省优先级要按值承载");
        assertTrue(
                converted.gaps().stream()
                        .noneMatch(gap -> gap.declaration().startsWith("mixinConfig.priority")
                                || gap.declaration().startsWith("mixinConfig.mixinPriority")),
                "槽位落地后排序键不再是缺口，否则正常制品会背着一条永不清零的债：" + converted.gaps());
    }

    /** 取值读不出来（不是整数）就是配置写坏：拒绝，并指出是哪个键。 */
    @Test
    void nonIntegralOrderingValueIsRefusedAsMalformed(@TempDir Path directory) throws IOException {
        Path jar = jar(directory, """
                {
                  "package": "com.example.mixin",
                  "mixins": ["ExampleMixin"],
                  "mixinPriority": "high"
                }
                """);

        FabricConverter.Outcome.Refused refused = assertInstanceOf(
                FabricConverter.Outcome.Refused.class, new FabricConverter().convert(jar));
        assertTrue(refused.refusal().detail().contains("mixinPriority"), refused.refusal().detail());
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

    /**
     * `setSourceFile` 只影响 Mixin 自己的栈信息，识别并留痕即可；`compatibilityLevel` 我们已经读值校验
     * （见 {@code MixinVersion}），所以它既不进忽略键、也不记缺口。
     */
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
        assertFalse(
                ignored.contains("compatibilityLevel"),
                "读过并校验的键不许出现在「我们放弃了什么」里：" + ignored.toString());
        assertTrue(
                converted.gaps().stream().noneMatch(gap -> gap.declaration().startsWith("mixinConfig.compatibilityLevel")
                        && gap.declaration().contains("JAVA_17")),
                "JAVA_17 是我们目标级别，不该记缺口：" + converted.gaps());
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
