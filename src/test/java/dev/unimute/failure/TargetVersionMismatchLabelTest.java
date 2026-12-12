package dev.unimute.failure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.convert.FabricConverter;
import dev.unimute.convert.NeoForgeConverter;
import dev.unimute.convert.forge.ForgeConverter;
import dev.unimute.convert.forge.ForgeTomlFixtures;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code TARGET_VERSION_MISMATCH} 的三件事必须同时成立：**有标签、渲染得出四段、真实制品走到的就是它**。
 *
 * <p>这个码在三个转换器里各有一处产出点（Fabric / Forge / NeoForge），而 {@link CodeLabels} 里长期没有它
 * ——这正是「登记一个码就要有产出点，新增产出点就要登记」的反向那一半没做到。后果不是文案难看，
 * 而是 {@link RefusalLine#format} 走到 {@link CodeLabels#require} 直接抛 {@code CodeLabelMissing}：
 * 拒绝路径自己变成崩溃点，而它发生在**最常见的输入**上（一件为别的 MC 版本编译的模组）。
 *
 * <p>两条用例各钉一半，缺一半都不算修好：
 *
 * <ol>
 *   <li>只测「标签存在」，等于没测渲染——而这条 bug 的全部内容就是渲染会抛；</li>
 *   <li>只测「转换器产出这个码」，等于没测标签——真实语料此前就在这一步产出了码，只是没人渲染过它。</li>
 * </ol>
 *
 * <p>夹具里三种描述符各跑一次，是因为产出点有三处：只钉住 Fabric，Forge / NeoForge 的产出点仍然可以
 * 悄悄换成别的码而全绿。
 */
class TargetVersionMismatchLabelTest {

    /** 我们答的 MC 版本：三个夹具都声明成别的版本线，闸门才该拒。 */
    private static final String TARGET = "1.20.1";

    /**
     * 渲染原文：一行机器字段 + 三段人读的。逐字节钉住，因为「渲染会不会抛」这件事只有真渲染一次才算测到。
     *
     * <p>行分隔符取 {@link System#lineSeparator()}：这段文本是给人看的，但测试不许因平台而假红。
     */
    private static final String RENDERED = String.join(
            System.lineSeparator(),
            "REFUSED examplemod-1.21.0.jar",
            "  code=MOD_DEFECT/TARGET_VERSION_MISMATCH clause=CLS-028 subject=examplemod",
            "  玩家: 这件模组是为另一个游戏版本做的，现在这版装不上；换成对应 1.20.1 的版本再启动。",
            "  证据: 制品写 \"[1.21,1.22)\"，我们答 1.20.1；查过 fabric.mod.json#/depends/minecraft",
            "  指路: 把制品描述里的游戏版本声明改成本加载器答的那一版（1.20.1），或换一件为 1.20.1 编译的制品；"
                    + "制品自己写的范围与加载器答的版本见证据段。");

    @Test
    void theCodeHasALabelAndRendersAllFourSections() {
        CodeLabels.Label label = CodeLabels.require(Refusals.TARGET_VERSION_MISMATCH);

        assertEquals(CodeLabels.Owner.MOD_DEFECT, label.owner(), "声明了别的版本是制品侧的问题，不是我们的债");
        assertEquals("CLS-028", label.clause(), "条款是「版本声明表是唯一来源」，见 contracts/clauses.json");
        assertTrue(
                label.player().length() <= CodeLabels.PLAYER_LIMIT,
                () -> "人话超过一屏上限 " + CodeLabels.PLAYER_LIMIT + " 字: " + label.player().length());
        assertFalse(
                label.player().contains(Refusals.TARGET_VERSION_MISMATCH),
                "人话里不许出现码名——玩家读不出那是给自己的话");

        String rendered = RefusalLine.format(new RefusalLine.Record(
                "REFUSED examplemod-1.21.0.jar",
                Refusals.TARGET_VERSION_MISMATCH,
                label.clause(),
                "examplemod",
                "制品写 \"[1.21,1.22)\"，我们答 " + TARGET + "；查过 fabric.mod.json#/depends/minecraft",
                label.fix()));

        assertEquals(RENDERED, rendered, "四段渲染原文必须与钉住的一致（这条断言同时证明渲染不会抛）");
        System.out.println(rendered);
    }

    /**
     * 三种描述符各造一件「声明了别的 MC 版本」的最小制品，走各自的转换器：**得到带码的拒绝，而不是异常**。
     *
     * <p>三处产出点都要走到，因为任何一处漏标签，那一族的制品就会在拒绝路径上崩。
     */
    @Test
    void allThreeDescriptorsRefuseWithTheCodeInsteadOfThrowing(@TempDir Path directory) throws IOException {
        assertRefusedWithTheCode(
                new FabricConverter().convert(fabricJarDeclaringAnotherVersion(directory.resolve("fabric"))),
                "fabric.mod.json 的 depends.minecraft 写成 >=1.21 <1.22");
        assertRefusedWithTheCode(
                new ForgeConverter().convert(forgeJarDeclaringAnotherVersion(directory.resolve("forge"))),
                "META-INF/mods.toml 的 minecraft 依赖行写成 [1.21,1.22)");
        assertRefusedWithTheCode(
                new NeoForgeConverter().convert(neoForgeJarDeclaringAnotherVersion(directory.resolve("neoforge"))),
                "META-INF/neoforge.mods.toml 的 neoforge 依赖行写成 [21.1,22)（= MC 1.21.1 线）");
    }

    private static void assertRefusedWithTheCode(Object outcome, String what) {
        Object refused = assertInstanceOf(
                refusedTypeOf(outcome), outcome, () -> "声明了不匹配的目标版本必须被拒绝，而不是转换成功: " + what);
        LoadRefusal refusal = refusalOf(refused);
        assertEquals(Refusals.TARGET_VERSION_MISMATCH, refusal.code(), () -> "码必须是版本不符这一枚: " + what);
        assertEquals(
                FailureKind.MOD_DEFECT,
                refusal.kind(),
                () -> "声明了不兼容的目标版本是制品侧的问题，不是加载器缺陷: " + what);
        assertTrue(
                refusal.detail().contains(TARGET),
                () -> "拒绝理由必须带出我们支持的版本，否则玩家只知道「不兼容」: " + refusal.detail());
    }

    /** 三个转换器各有自己的 {@code Outcome.Refused} 嵌套类型，这里按实际结果取它的类型，断言用它判定。 */
    private static Class<?> refusedTypeOf(Object outcome) {
        if (outcome instanceof FabricConverter.Outcome.Refused) {
            return FabricConverter.Outcome.Refused.class;
        }
        if (outcome instanceof ForgeConverter.Outcome.Refused) {
            return ForgeConverter.Outcome.Refused.class;
        }
        return NeoForgeConverter.Outcome.Refused.class;
    }

    private static LoadRefusal refusalOf(Object refused) {
        if (refused instanceof FabricConverter.Outcome.Refused value) {
            return value.refusal();
        }
        if (refused instanceof ForgeConverter.Outcome.Refused value) {
            return value.refusal();
        }
        return ((NeoForgeConverter.Outcome.Refused) refused).refusal();
    }

    private static Path fabricJarDeclaringAnotherVersion(Path directory) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(
                "fabric.mod.json",
                ("""
                        {
                          "schemaVersion": 1,
                          "id": "examplemod",
                          "version": "1.21.0",
                          "name": "Example Mod",
                          "entrypoints": { "main": ["com.example.mod.ExampleMod"] },
                          "mixins": ["examplemod.mixins.json"],
                          "depends": {
                            "minecraft": ">=1.21 <1.22",
                            "fabricloader": ">=0.15.0"
                          }
                        }
                        """)
                        .getBytes(StandardCharsets.UTF_8));
        entries.put("examplemod.mixins.json", ModJarBuilder.MINIMAL_MIXIN_CONFIG.getBytes(StandardCharsets.UTF_8));
        entries.put("com/example/mod/ExampleMod.class", ModJarBuilder.classBytes("com.example.mod.ExampleMod"));
        entries.put(
                "com/example/mixin/ExampleMixin.class", ModJarBuilder.classBytes("com.example.mixin.ExampleMixin"));
        return ModJarBuilder.write(directory, "examplemod-1.21.0.jar", entries);
    }

    /** Forge：MC 版本由 {@code mods.toml} 里 {@code modId="minecraft"} 的依赖行声明（作者手写的那一格不作判据）。 */
    private static Path forgeJarDeclaringAnotherVersion(Path directory) throws IOException {
        return ForgeTomlFixtures.withToml(
                        "exampleforge-1.21.0.jar",
                        """
                        modLoader="javafml"
                        loaderVersion="[47,)"
                        license="MIT"

                        [[mods]]
                        modId="exampleforge"
                        version="1.21.0"
                        displayName="Forge Example Mod"

                        [[mixins]]
                        config="examplemod.forge.mixins.json"

                        [[dependencies.exampleforge]]
                        modId="minecraft"
                        mandatory=true
                        versionRange="[1.21,1.22)"
                        ordering="NONE"
                        side="BOTH"
                        """)
                .entry(ForgeTomlFixtures.MIXIN_CONFIG_PATH, ForgeTomlFixtures.MIXIN_CONFIG)
                .classEntry("com.example.mixin.ExampleMixin")
                .modClass(
                        ForgeTomlFixtures.MOD_CLASS,
                        "exampleforge",
                        List.of(new ForgeTomlFixtures.ConstructorSpec(true, "()V")))
                .write(directory);
    }

    /** NeoForge：{@code neoforge} 依赖行写 21.1 线（= MC 1.21.1），与 47.x 线（1.20.1）不是一代。 */
    private static Path neoForgeJarDeclaringAnotherVersion(Path directory) throws IOException {
        return ModJarBuilder.neoForge(
                        "neonomod-1.21.1.jar",
                        """
                        modLoader="javafml"
                        loaderVersion="[4,)"
                        license="MIT"

                        [[mods]]
                        modId="neonomod"
                        version="1.21.1"
                        displayName="Neo 1.21 Mod"

                        [[dependencies.neonomod]]
                        modId="neoforge"
                        type="required"
                        versionRange="[21.1,22)"
                        """)
                .modClass("com.example.mod.NeoMod", "neonomod", true)
                .write(directory.resolve("mods"));
    }
}
