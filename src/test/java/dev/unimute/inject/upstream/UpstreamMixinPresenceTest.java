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
        // 只认我们**没有自己实现**的那两个包：org.spongepowered.asm.service 与 ...mixin 我们铺了垫片，
        // 拿它们做「上游在不在」的判据会恒真——那是一条从上线起就没生效过的判据。
        // org.spongepowered.asm.transformers 与 ...service.TransformationService 我们一个都没铺。
        //
        // 只认 …transformers.MixinClassWriter 一个类：它在我们仓里没有对应物，必然是依赖 jar 里的。
        // （曾经想再加 service.TransformationService，实测 mixin 0.8.5 里没有这个类型，
        //  ClassNotFoundException 会把「上游在不在」换成「我引用的名字对不对」——那是两个问题。）
        Class<?> transformer = Class.forName("org.spongepowered.asm.transformers.MixinClassWriter");
        assertNotNull(transformer, "Mixin 的字节码写回件必须在上游 jar 里");
        Class<?> ourShim = Class.forName("org.spongepowered.asm.mixin.MixinEnvironment");
        assertTrue(
                transformer.getProtectionDomain().getCodeSource() != null
                        && ourShim.getProtectionDomain().getCodeSource() != null,
                "两个类都必须有 code source，否则「来自哪个 jar」无从判断");
    }

    @Test
    void versionIsTheOneWePinned() {
        // 只认 0.8.x：上游在 0.8.x 内部改过注入点语义，跨小版本换会让我们已有的判据与它漂移。
        //
        // 版本要读**上游的类**，不能读 MixinEnvironment：那个包（org.spongepowered.asm.mixin）我们铺了垫片，
        // classpath 上先命中的是我们的编译产物，它的 MANIFEST 里没有 ImplementationVersion，
        // 于是「读不到版本」被报成「依赖不是我们以为的那份」——红的话术指向供应链，真相是读错了类。
        // org.spongepowered.asm.transformers 包我们一个类都没实现，它只可能来自依赖 jar。
        String version = org.spongepowered.asm.transformers.MixinClassWriter.class
                .getPackage()
                .getImplementationVersion();
        assertNotNull(version, "jar manifest 必须带版本——读不到版本说明依赖不是我们以为的那份");
        assertTrue(version.startsWith("0.8."), "上游注入引擎版本必须是 0.8.x，实际: " + version);
    }
}
