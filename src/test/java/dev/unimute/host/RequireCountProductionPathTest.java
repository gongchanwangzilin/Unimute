package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.inject.InjectionEngine;
import dev.unimute.ir.UmIr;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * 配置级 {@code injectors.defaultRequire} 必须真的起作用：{@code defaultRequire: 2}、实际只匹配到 1 处，
 * 结局是**带码拒绝** {@code MIXIN_REQUIRE_COUNT_UNMET}，理由里带 {@code require=2 matched=1}。
 *
 * <p>这条用例此前不可能存在：装配层一直调两参 {@code InjectionEngine.apply}，引擎内部把下界写死成
 * {@code DEFAULT_REQUIRE = 0}，配置里写什么、注解里写什么，产品路上都不生效——<b>一个字段怎么填都无所谓，
 * 所以没人发现它填错了</b>。下界改成按配置逐个带进 {@code MixinSource} 之后，这条路径第一次能产出拒绝。
 *
 * <p><b>为什么走 {@link InjectionWiring#apply} 而不是 {@code LoaderMain.run}。</b>{@code LoaderMain} 只有在
 * {@code --execute} 那一支里才跑注入，测试入口跑的是「计划」那一支——注入台账根本不产生，用它对这条断言
 * 只会得到「永远不红也不会绿」的空转（实测：同一件制品在 {@code LoaderMain.run} 下打印 `PASS` 与
 * `skipped.plan=0`，一行 `injection` 都没有）。{@code InjectionWiring.apply} 正是 {@code LoaderMain} 在
 * {@code --execute} 时调的那段装配代码，同一个入口，不是复刻件。
 *
 * <p>夹具是**合成制品**（{@code ModJarBuilder} 现场写出），只证明判据路径，不参与真实通过率。
 * 两套语料 72 件里没有任何一件声明非零 {@code defaultRequire}——这条路径至今没有真实制品覆盖。
 */
class RequireCountProductionPathTest {

    private static final String HOST_INTERNAL = "net/minecraft/client/MinecraftClient";
    private static final String HOST_ENTRY = HOST_INTERNAL + ".class";
    private static final String MIXIN_INTERNAL = "com/example/mixin/RequireTwoMixin";
    private static final String MOD_FILE = "require-two.jar";

    @Test
    void configuredCountRequirementAboveOneIsRefusedThroughTheAssemblyEntry(@TempDir Path directory)
            throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path modJar = ModJarBuilder.write(directory.resolve("mods"), MOD_FILE,
                Map.of(MIXIN_INTERNAL + ".class", requireTwoMixin()));

        InjectionWiring.Applied applied = InjectionWiring.apply(
                List.of(requireTwoMod()), Map.of(MOD_FILE, modJar), HostClassLoader.readClasses(host));

        List<InjectionEngine.LedgerEntry> own = applied.ledger().stream()
                .filter(entry -> "com.example.mixin.RequireTwoMixin".equals(entry.mixinClass()))
                .toList();
        // 证据原样进 CI 日志：这条路径的拒绝行此前没有任何人见过。
        own.forEach(entry -> System.out.println("REQUIRE-COUNT-EVIDENCE " + entry.describe()
                + " site=" + entry.site() + " detail=" + entry.detail()));

        // 台账里这一份注入占两行：先记「写进去了又撤回」（INJECTION_CLASS_ROLLED_BACK，说清已落地的字节
        // 一并回退），再记这次的落差本身。计数要求没满足这件事只认后者——把撤回那行也算成一次拒绝，
        // 「拒绝数」就会比真实拒绝多一倍。
        List<InjectionEngine.LedgerEntry> unmet = own.stream()
                .filter(entry -> dev.unimute.failure.Refusals.MIXIN_REQUIRE_COUNT_UNMET.equals(entry.code()))
                .toList();
        assertEquals(1, unmet.size(),
                "计数不足必须恰好落一条 MIXIN_REQUIRE_COUNT_UNMET（不是定位期的零匹配码）: " + applied.ledgerLines());
        assertEquals(InjectionEngine.Status.REFUSED, unmet.get(0).status(),
                "下界 2 只匹配到 1 处是硬失败（上游对计数不符就是硬失败）: " + unmet.get(0).describe());
        assertEquals("1/2", unmet.get(0).site(),
                "落在几处/要求几处必须印在这一行上: " + unmet.get(0).describe());
        assertTrue(unmet.get(0).detail().contains("require=2 matched=1"),
                () -> "拒绝理由必须带 `require=2 matched=1`——只写「数量不符」的话，"
                        + "读日志的人得自己去数目标方法里有几条指令: " + unmet.get(0).detail());
        assertTrue(applied.ledgerLines().stream()
                        .anyMatch(line -> line.contains("REFUSED") && line.contains("MIXIN_REQUIRE_COUNT_UNMET")),
                "拒绝必须出现在装配方打印的台账行里，不能只活在结构化对象里: " + applied.ledgerLines());
        assertEquals(0, applied.applied(), "计数不足那天一条都不许写进去: " + applied.ledgerLines());
    }

    private static Path hostJar(Path directory) throws IOException {
        Files.createDirectories(directory);
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(HOST_ENTRY, ModJarBuilder.classBytes(HOST_INTERNAL));
        return ModJarBuilder.write(directory, "host.jar", entries);
    }

    private static UmIr.Mod requireTwoMod() {
        UmIr.MixinClass mixin = new UmIr.MixinClass(
                "com.example.mixin.RequireTwoMixin",
                MIXIN_INTERNAL + ".class",
                List.of(new UmIr.InjectionTarget(
                        HOST_INTERNAL,
                        "tick()V",
                        UmIr.InjectionStrategy.INJECT,
                        new UmIr.Origin("FABRIC", "require2.mixins.json", "/mixins/0"))),
                new UmIr.Origin("FABRIC", "require2.mixins.json", "/mixins/0"));
        return new UmIr.Mod(
                UmIr.VERSION,
                "FABRIC",
                UmIr.Side.BOTH,
                new UmIr.Artifact(MOD_FILE, "0".repeat(63) + "2", 1024L),
                new UmIr.Identity("require2", "1.0.0", "require2"),
                List.of(),
                List.of(new UmIr.MixinConfig(
                        "require2.mixins.json",
                        "require2.mixins.json",
                        "com.example.mixin",
                        true,
                        2,
                        List.of(),
                        List.of(mixin),
                        new UmIr.Origin("FABRIC", "require2.mixins.json", "/mixins/0"))),
                List.of(),
                List.of());
    }

    /** {@code @Mixin(MinecraftClient.class)} + {@code @Inject(method="tick()V", at=@At("RETURN"))}。 */
    private static byte[] requireTwoMixin() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                MIXIN_INTERNAL, null, "java/lang/Object", null);
        AnnotationVisitor mixin = writer.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", true);
        AnnotationVisitor targets = mixin.visitArray("value");
        targets.visit(null, Type.getObjectType(HOST_INTERNAL));
        targets.visitEnd();
        mixin.visitEnd();
        MethodVisitor body = writer.visitMethod(Opcodes.ACC_PUBLIC, "onReturn", "()V", null, null);
        AnnotationVisitor inject = body.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Inject;", true);
        inject.visit("method", "tick()V");
        AnnotationVisitor at = inject.visitAnnotation("at", "Lorg/spongepowered/asm/mixin/injection/At;");
        at.visit("value", "RETURN");
        at.visitEnd();
        inject.visitEnd();
        body.visitCode();
        body.visitInsn(Opcodes.RETURN);
        body.visitMaxs(0, 1);
        body.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
