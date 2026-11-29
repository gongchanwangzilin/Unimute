package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.FailureKind;
import dev.unimute.ir.UmIr;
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
 * 目标版本闸门的三态，一条用例钉一态。
 *
 * <p>背景：共享夹具曾经声明 {@code >=1.21 <1.22}，而我们的目标是 1.20.1——于是十几个不相关的用例在
 * 转换阶段就被闸门拒掉，看上去像产品回归。**闸门是对的、夹具是错的**，所以修夹具不等于可以不再钉闸门：
 * 把夹具改小之后，如果没人专门测「声明 1.21 的必须拒」，闸门就可能被悄悄放宽到「永不拒绝」而无人察觉。
 * 这三条就是那个守卫。
 *
 * <p>三态来自 {@link TargetVersion}：声明且不匹配 → 拒；声明且匹配 → 过；没声明 → 不猜、不拒，
 * 记一条缺口留痕。第三种是最容易被写成「没声明就拒」或「没声明就当匹配」的地方，两种都是错的：
 * 前者误杀合法制品，后者让 1.21 的制品以「没写版本」的样子混过去。
 */
class TargetVersionGateTest {

    private static final String TARGET = "1.20.1";

    /**
     * 声明 {@code >=1.21 <1.22} 的制品必须被拒，且理由里同时出现「制品写的范围」与「我们支持的版本」。
     *
     * <p>只断言码不断言文案是不够的：拒绝理由要能让人一眼看出「你写的是 1.21，我只做 1.20.1」，
     * 否则运维拿到的只有一串码。
     */
    @Test
    void refusesArtifactThatDeclaresANewerMinecraftRange(@TempDir Path directory) throws IOException {
        Path jar = fabricJarWith(directory, """
                "minecraft": ">=1.21 <1.22",
                "fabricloader": ">=0.15.0"
                """);

        FabricConverter.Outcome.Refused refused =
                assertInstanceOf(FabricConverter.Outcome.Refused.class, new FabricConverter().convert(jar));

        assertEquals("TARGET_VERSION_MISMATCH", refused.refusal().code());
        assertEquals(FailureKind.MOD_DEFECT, refused.refusal().kind(), "声明了不兼容的目标版本是制品侧的问题，不是我们的缺陷");
        String detail = refused.refusal().detail();
        assertTrue(detail.contains("1.21"), "拒绝理由必须带出制品自己声明的范围，实际: " + detail);
        assertTrue(detail.contains(TARGET), "拒绝理由必须带出我们支持的版本，实际: " + detail);
    }

    /**
     * 声明 {@code >=1.20 <1.21} 的制品必须转换成功——闸门不许把合法的 1.20.1 制品也拦下来。
     *
     * <p>这一条与上一条成对：只有「拒」没有「过」，闸门可以被实现成一律拒绝而测试全绿。
     */
    @Test
    void acceptsArtifactThatDeclaresTheTargetRange(@TempDir Path directory) throws IOException {
        Path jar = fabricJarWith(directory, """
                "minecraft": ">=1.20 <1.21",
                "fabricloader": ">=0.15.0"
                """);

        FabricConverter.Outcome.Converted converted =
                assertInstanceOf(FabricConverter.Outcome.Converted.class, new FabricConverter().convert(jar));

        assertEquals("examplemod", converted.ir().mod().id());
        assertEquals(
                List.of("fabricloader", "minecraft"),
                converted.ir().dependencies().stream().map(UmIr.Dependency::modId).toList(),
                "依赖按 modId 排序且都是 REQUIRED");
    }

    /**
     * 没声明 {@code minecraft} 的制品不许被拒，也不许被当成匹配：记一条缺口，留下「为哪个版本写的」的痕迹。
     *
     * <p>判据是「我们无法证明它不匹配」，按约定不猜。缺口必须带可复核的位置指针，否则审计时无法回到
     * 制品里的那一处声明。
     */
    @Test
    void acceptsUndeclaredArtifactAndRecordsAVersionGap(@TempDir Path directory) throws IOException {
        Path jar = fabricJarWith(directory, """
                "fabricloader": ">=0.15.0"
                """);

        FabricConverter.Outcome.Converted converted =
                assertInstanceOf(FabricConverter.Outcome.Converted.class, new FabricConverter().convert(jar));

        List<dev.unimute.failure.CapabilityGap> undeclared = converted.gaps().stream()
                .filter(gap -> gap.code().equals("MC_VERSION_UNDECLARED"))
                .toList();
        assertEquals(1, undeclared.size(), "没声明 MC 版本必须留一条缺口，实际: " + converted.gaps());
        assertEquals(
                "fabric.mod.json#/depends/minecraft",
                undeclared.get(0).location(),
                "缺口必须带可复核的位置指针，否则审计时回不到制品里的那一处声明");
        assertTrue(
                undeclared.get(0).reason().contains("声明"),
                "缺口理由要说明「没声明版本」，而不是一句无法复核的『未知』，实际: " + undeclared.get(0).reason());
        GapLedger.Reconciliation reconciliation = converted.reconciliation();
        assertEquals(
                reconciliation.declarations(),
                reconciliation.carried() + reconciliation.gaps(),
                "声明面必须对账：声明 " + reconciliation.declarations() + " 条 = 承载 " + reconciliation.carried()
                        + " 个 + 缺口 " + reconciliation.gaps() + " 条");
    }

    /** 一份最小 Fabric 制品，只把 {@code depends} 的内容换成调用方给的那两行。 */
    private static Path fabricJarWith(Path directory, String dependsBody) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("fabric.mod.json", metadataWith(dependsBody));
        entries.put("examplemod.mixins.json", ModJarBuilder.MINIMAL_MIXIN_CONFIG.getBytes(StandardCharsets.UTF_8));
        entries.put("com/example/mod/ExampleMod.class", ModJarBuilder.classBytes("com.example.mod.ExampleMod"));
        entries.put("com/example/mixin/ExampleMixin.class", ModJarBuilder.classBytes("com.example.mixin.ExampleMixin"));
        return ModJarBuilder.write(directory, "examplemod-1.0.0.jar", entries);
    }

    private static byte[] metadataWith(String dependsBody) {
        return ("""
                {
                  "schemaVersion": 1,
                  "id": "examplemod",
                  "version": "1.0.0",
                  "name": "Example Mod",
                  "entrypoints": {
                    "main": ["com.example.mod.ExampleMod"]
                  },
                  "mixins": ["examplemod.mixins.json"],
                  "depends": {
                """
                        + dependsBody
                        + """
                  }
                }
                """)
                .getBytes(StandardCharsets.UTF_8);
    }
}
