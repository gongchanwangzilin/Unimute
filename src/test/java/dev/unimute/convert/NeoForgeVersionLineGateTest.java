package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.FailureKind;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * NeoForge 版本线闸的守卫：声明 21.1 线（= MC 1.21.1）的制品必须被拒。
 *
 * <p>共享夹具 {@link ModJarBuilder#NEOFORGE_METADATA} 曾经声明的是 21.1 线，于是十几个与版本无关的用例
 * 全在闸门上被拒。把夹具改成 47.x 线（= 1.20.1）是修正夹具，但**改夹具的同时必须留一条用例看着闸门**：
 * 否则「把闸门放宽到永不拒绝」也能让整棵树变绿，而那种绿意味着 1.21 的制品会被我们放进来在运行期崩。
 *
 * <p>判据分三层，缺一层都不算钉住：码是 {@code TARGET_VERSION_MISMATCH}、kind 是 {@code MOD_DEFECT}
 * （声明不兼容的目标版本是制品侧的问题），detail 同时写出「制品要什么」与「我们是什么」。
 */
class NeoForgeVersionLineGateTest {

    private static final String NEOFORGE_21_TOML = """
            modLoader="javafml"
            loaderVersion="[4,)"
            license="MIT"

            [[mods]]
            modId="neonomod"
            version="1.2.3"
            displayName="Neo 1.21 Mod"

            [[dependencies.neonomod]]
            modId="neoforge"
            type="required"
            versionRange="[21.1,22)"
            """;

    @Test
    void neoforgeTwentyOneLineIsRefusedAsAModDefect(@TempDir Path directory) throws IOException {
        // 必须带 @Mod 类：不带的话转换器先报 NEOFORGE_ENTRYPOINT_ABSENT，
        // 版本闸还没轮上——那样测的就不是闸门，而是「夹具不完整」。
        Path jar = ModJarBuilder.neoForge("neonomod-1.2.3.jar", NEOFORGE_21_TOML)
                .modClass("com.example.mod.NeoMod", "neonomod", true)
                .write(directory.resolve("mods"));

        NeoForgeConverter.Outcome.Refused refused =
                assertInstanceOf(NeoForgeConverter.Outcome.Refused.class, new NeoForgeConverter().convert(jar));

        assertEquals("TARGET_VERSION_MISMATCH", refused.refusal().code());
        assertEquals(
                FailureKind.MOD_DEFECT, refused.refusal().kind(),
                "声明了我们不支持的版本线是制品侧的问题，不是加载器缺陷");
        String detail = refused.refusal().detail();
        assertTrue(detail.contains("21.1"), "detail 必须带出制品自己声明的范围，实际: " + detail);
        assertTrue(detail.contains("1.20.1"), "detail 必须带出我们支持的版本，实际: " + detail);
    }
}
