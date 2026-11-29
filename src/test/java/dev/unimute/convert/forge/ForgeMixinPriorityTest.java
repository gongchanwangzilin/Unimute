package dev.unimute.convert.forge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import dev.unimute.convert.SourceJar;
import dev.unimute.ir.UmIr;
import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Forge 侧同样按值承载 {@code priority} / {@code mixinPriority}。
 *
 * <p>三个转换器读的是同一份 Mixin 配置格式，取值规则与缺省值只有一份（
 * {@link dev.unimute.convert.MixinOrdering}）。这条用例存在的理由是：三处组装点各写一次，
 * 只要有一处忘了填，那一路的注入顺序就会悄悄退回缺省，而其它两路看起来完全正常。
 */
class ForgeMixinPriorityTest {

    private static final String CONFIG_PATH = ForgeTomlFixtures.MIXIN_CONFIG_PATH;

    @Test
    void forgeConfigPriorityLandsInIr(@TempDir Path directory) throws IOException {
        Path jar = ForgeTomlFixtures.minimal("forgeprio-1.0.0.jar")
                .entry(CONFIG_PATH, """
                        {
                          "package": "com.example.mixin",
                          "mixins": ["ExampleMixin"],
                          "priority": 1300,
                          "mixinPriority": 800
                        }
                        """)
                .write(directory);

        UmIr.MixinConfig config = assertInstanceOf(
                        ForgeConverter.Outcome.Converted.class,
                        new ForgeConverter().convert(SourceJar.open(jar)))
                .ir()
                .mixins()
                .get(0);

        assertEquals(1300, config.priority(), "配置级优先级必须按值承载");
        assertEquals(800, config.mixinPriority());
    }
}
