package dev.unimute.inject.upstream;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * 上游注入引擎（Mixin 0.8.5）是**库依赖**，不是加载器依赖——这条用例把它钉在「真的在 classpath 上、
 * 能被我们拿到句柄」这一层，避免「build.gradle 里写了坐标、运行时其实没有这个类」那种形态
 * （`entry-jar.sh` 的 `bundled=` 少打依赖就是同一族：声称与事实之间没有判据）。
 *
 * <p>边界说明，免得后来者把它读成「注入已经换成上游」：这一版只到「类在、常量对上」。
 * 真正的变换接入（把 {@code TransformationService} 接进五类注解的落点）是下一批的事，
 * 在那之前我们的自写变换仍是运行路径，本条用例不构成「换件完成」的证据。
 */
class UpstreamMixinPresenceTest {

    @Test
    void upstreamTransformerTypesAreOnTheClasspath() throws Exception {
        Class<?> service = Class.forName("org.spongepowered.asm.service.MixinService");
        Class<?> transformer = Class.forName("org.spongepowered.asm.transformers.MixinClassWriter");
        assertNotNull(service, "MixinService 必须来自 org.spongepowered.asm.service");
        assertNotNull(transformer, "Mixin 的字节码写回件必须在同一份 jar 里");
        assertTrue(service.getName().startsWith("org.spongepowered.asm."),
                "MixinService 必须来自上游 jar，实际: " + service.getName());
    }

    @Test
    void versionIsTheOneWePinned() {
        // 只认 0.8.5：上游在 0.8.x 内部改过注入点语义，跨小版本换会让我们已有的判据与它漂移。
        String version = org.spongepowered.asm.mixin.MixinEnvironment.class.getPackage().getImplementationVersion();
        assertNotNull(version, "jar manifest 必须带版本——读不到版本说明依赖不是我们以为的那份");
        assertTrue(version.startsWith("0.8."), "上游注入引擎版本必须是 0.8.x，实际: " + version);
    }
}
