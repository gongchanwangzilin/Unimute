package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.EventCodes;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 占位描述符的<b>两条</b>判据：它不进编号判定，而且「我们不取它」这件事必须留下一条能被读到的行。
 *
 * <p>Sinytra Connector 用 {@code [properties] connector:placeholder = true} 把一份制品挂到别的渠道上：
 * 那份 toml 的 version 描述的是包装/发行渠道，不是格式。此前的实现把它和「这份描述符根本没有 version 键」
 * 一起返回空串——两种东西一个值，读的人分不出「按定义不用它」与「读的时候没取到」。
 *
 * <p>正反两条都在这里：占位描述符必须产出 {@link EventCodes#METADATA_STUB_IGNORED} 那一行，
 * 普通描述符则一条都不许有。只有一条的判据通常是从没触发过的那个方向。
 */
class LoaderClaimsPlaceholderTest {

    private static final String MOD_CLASS = "com.example.neomod.ExampleMod";
    private static final String FABRIC_DESCRIPTOR = "fabric.mod.json";
    private static final String FABRIC_METADATA = """
            {
              "schemaVersion": 1,
              "id": "neomod",
              "version": "1.2.3+1.20.1",
              "entrypoints": {"main": ["com.example.neomod.ExampleMod"]}
            }
            """;

    @Test
    void placeholderDescriptorContributesNoFormatTagAndSaysWhy(@TempDir Path directory) throws IOException {
        // 真实形态就是跨平台制品：Fabric 描述符才实质化，那份带占位标记的 toml 只是渠道包装（continuity 那件）。
        Path jar = ModJarBuilder.neoForge("neomod-1.2.3.jar", withProperties("connector:placeholder = true"))
                .entry(FABRIC_DESCRIPTOR, FABRIC_METADATA)
                .modClass(MOD_CLASS, "neomod", true)
                .write(directory);
        LoaderClaims.Selection selection = LoaderClaims.select(SourceJar.open(jar));

        List<String> lines = LoaderClaims.describe(selection);
        assertTrue(
                lines.stream().anyMatch(line -> line.startsWith(EventCodes.METADATA_STUB_IGNORED)
                        && line.contains("connector:placeholder")),
                "占位描述符「按定义不取 version」这条决策必须出现在摘要里，否则它与「读失败」不可区分：" + lines);
        assertTrue(
                lines.stream().anyMatch(line -> line.contains("占位描述符")),
                "那一行要写人话，不能只给一个码：" + lines);
    }

    @Test
    void ordinaryDescriptorProducesNoPlaceholderLine(@TempDir Path directory) throws IOException {
        LoaderClaims.Selection selection = select(directory, ModJarBuilder.NEOFORGE_METADATA);

        assertInstanceOf(LoaderClaims.Chosen.class, selection, selection.toString());
        List<String> lines = LoaderClaims.describe(selection);
        assertFalse(
                lines.stream().anyMatch(line -> line.startsWith(EventCodes.METADATA_STUB_IGNORED)),
                "普通描述符不许凭空多出一条「我们没取」的决策行，否则真缺口会被噪声淹掉：" + lines);
    }

    private static LoaderClaims.Selection select(Path directory, String toml) throws IOException {
        Path jar = ModJarBuilder.neoForge("neomod-1.2.3.jar", toml)
                .modClass(MOD_CLASS, "neomod", true)
                .write(directory);
        return LoaderClaims.select(SourceJar.open(jar));
    }

    /** 在原夹具末尾追加一份 {@code [properties]} 表（占位标记住在那里）。 */
    private static String withProperties(String propertyLine) {
        return ModJarBuilder.NEOFORGE_METADATA + "\n[properties]\n" + propertyLine + "\n";
    }
}
