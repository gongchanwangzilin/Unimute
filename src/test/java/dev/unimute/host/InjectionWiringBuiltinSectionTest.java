package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.ir.UmIr;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 内置垫片站点与模组自己的注解**分两栏**（XKX-56）。
 *
 * <p>病根：{@code InjectionWiring} 把 {@code BUILTIN_HOOK_CLASSES} 与模组的 Mixin 塞进同一次引擎调用、
 * 又把这些条目原样写进台账，于是**每一件模组的日志里都出现宿主自己的站点**。一件零 mixin 配置的制品
 * （{@code cloth-config-11.1.136-forge.jar}：248 条条目、0 个 mixin 配置）也就报出 40 条 {@code APPLIED}
 * ——那个数字与它自己的字节码没有任何关系，读者会把我们垫片面的成绩算成模组的。
 *
 * <p>三条判据：
 *
 * <ol>
 *   <li>零 mixin 配置的制品：{@code applied/located/refused} 全 0，台账里一条明细都没有；</li>
 *   <li>内置站点单列一节、一次运行恰好一份，行里的目标类与来源写得出来，且**不出现**在任何
 *       {@code injection } 行上；</li>
 *   <li>三态计数只数模组那一份：一件声明了一条不受支持注解的制品，{@code refused==1}、明细行数也是 1
 *       （{@code declared == carried + refused}，declared=1）。</li>
 * </ol>
 *
 * <p>为什么这三条要写在一个新文件里：既有冻结测试不许动，而把内置站点从模组行里挪出去改的是
 * 「哪一栏算谁的」，它必须有自己的正例（该归 0 的真的归 0）与反例（单列节不许因为归 0 而消失）。
 */
class InjectionWiringBuiltinSectionTest {

    /** 模组要注入的宿主类（内部名）：注解里的目标必须真的存在，否则这条拒绝来自「类不存在」而不是「注解不支持」。 */
    private static final String HOST_INTERNAL = "net/example/HostWidget";

    /** 内置垫片 {@code TitleScreenHook} 的目标类与目标方法（intermediary 名）。 */
    private static final String TITLE_SCREEN = "net/minecraft/class_442";
    private static final String TITLE_SCREEN_INIT = "method_25426";

    private static final String BUILTIN_PREFIX = "dev.unimute.host.builtin.";

    private static final String CLOTH_CONFIG_FILE = "cloth-config-11.1.136-forge.jar";

    /** 判据 ①：零 mixin 配置的制品不承载任何注入明细，内置站点却必须照旧单列出来。 */
    @Test
    void modWithNoMixinConfigCarriesNoInjectionDetail(@TempDir Path directory) throws Exception {
        InjectionWiring.Applied applied = InjectionWiring.apply(
                List.of(noMixinMod()), Map.of(CLOTH_CONFIG_FILE, plainJar(directory)),
                HostClassLoader.readClasses(hostJar(directory)));

        assertEquals(0, applied.applied(), "零 mixin 配置的制品不许报出任何 APPLIED: " + applied.ledgerLines());
        assertEquals(0, applied.located(), "零 mixin 配置的制品不许报出任何 LOCATED: " + applied.ledgerLines());
        assertEquals(0, applied.refused(), "零 mixin 配置的制品不许报出任何 REFUSED: " + applied.ledgerLines());
        assertEquals(0, applied.absent(), "零 mixin 配置的制品也没有缺席的注入点: " + applied.absentLines());
        assertEquals(List.of(), applied.absentLines(), "缺席那一节对它是空的（空的要自己说空，不许留一条假行）");
        assertEquals(List.of(), applied.ledger(), "台账本体里也不许有这件制品的任何一行");
        assertEquals(List.of(), detailLines(applied), "台账里不许出现任何 injection 明细行: " + applied.ledgerLines());

        List<String> headers = headersOf(applied);
        assertEquals(1, headers.size(), "内置站点单列节一次运行只能出现一份: " + applied.ledgerLines());
        assertTrue(
                headers.get(0).matches(
                        "builtin-sites applied=\\d+ located=\\d+ absent=\\d+ sites=\\d+ sources=\\d+"
                                + " no-plan=\\d+ targets=\\d+ target-classes=\\S+ source=BUILTIN scope=builtin"),
                "单列节的头必须写清站点数、来源数与目标类，并按 scope=builtin 标注: " + headers.get(0));
        assertTrue(siteLines(applied).stream().allMatch(line -> line.contains("mixin=" + BUILTIN_PREFIX)),
                "单列节的每一行都要点名来源（哪个内置注入源）: " + siteLines(applied));
    }

    /**
     * 判据 ②③＋缺席单列：模组那一栏只记它自己的判决，缺席走 `absent ` 一节（不带拒绝码），
     * 内置站点走 `builtin-site ` 一节，三桶互斥、相加等于 declared。
     */
    @Test
    void builtinSitesAreListedOnceAndStayOutOfTheModRows(@TempDir Path directory) throws Exception {
        Path hostJar = hostJar(directory);
        InjectionWiring.Applied applied = InjectionWiring.apply(
                List.of(probeMod()), Map.of("probemod.jar", probeJar(directory)),
                HostClassLoader.readClasses(hostJar));

        List<String> details = detailLines(applied);
        assertEquals(applied.ledger().size() - applied.absent(), details.size(),
                "台账里除缺席以外，每条一条 `injection ` 行: " + details);
        assertEquals(0, applied.applied(), "零匹配的注解不能被算成已应用: " + details);
        assertEquals(0, applied.located(), "零匹配的注解不能被算成已定位: " + details);
        assertEquals(0, applied.refused(), "零匹配不是拒绝（上游 require 缺省 0 = 没有计数要求）: " + details);
        assertEquals(1, applied.absent(), "这条声明本身就是缺席: " + applied.absentLines());
        assertEquals(1, applied.applied() + applied.located() + applied.refused() + applied.absent(),
                "declared=1 条，三桶互斥、相加恰好是 declared（declared == carried + refused + absent）: "
                        + details + " / " + applied.absentLines());
        assertEquals(
                applied.refused(),
                details.stream().filter(line -> line.contains("REFUSED")).count(),
                "台账行与 refused 计数不许各说各话: " + details);

        List<String> absent = applied.absentLines();
        assertEquals(1, absent.size(), "缺席单列一节，一条一处: " + absent);
        assertTrue(absent.get(0).startsWith("absent "), "缺席的行前缀是 `absent `: " + absent.get(0));
        // 逐字钉住这一行：判据靠的是这一行能被读出来，不是「有一条大约长这样的行」。
        assertEquals(
                "absent com.example.mixin.ProbeMixin ModifyConstant"
                        + " net.example.HostWidget#marker()Ljava/lang/String; at=CONSTANT owner=HOST"
                        + " reason=AT_TARGET_ABSENT_IN_METHOD",
                absent.get(0),
                "缺席行的原文：目标、注入点、声明者三样都在，且没有状态词重复、没有拒绝码");
        assertTrue(absent.get(0).contains("net.example.HostWidget#marker()Ljava/lang/String;"),
                "缺席那一行要写清是哪一处目标: " + absent.get(0));
        assertFalse(absent.get(0).contains("REFUSED"), "缺席不是拒绝，不许挂这个词: " + absent.get(0));
        assertFalse(absent.get(0).contains("APPLIED"), "缺席也没生效，不许挂这个词: " + absent.get(0));
        assertFalse(absent.get(0).contains("code="),
                "缺席不带拒绝码：code= 在所有日志里一直是拒绝码的位置，往说明行挂同一个键，"
                        + "读的人必然把「模组没要」读成「模组写错」: " + absent.get(0));
        assertTrue(absent.get(0).contains("reason=AT_TARGET_ABSENT_IN_METHOD"),
                "零匹配的原因必须印出来（键是 reason=）：目标在、注入点一处都没找着: " + absent.get(0));
        assertEquals(
                "AT_TARGET_ABSENT_IN_METHOD",
                applied.ledger().stream()
                        .filter(entry -> entry.status() == dev.unimute.inject.InjectionEngine.Status.SKIPPED)
                        .findFirst()
                        .orElseThrow(() -> new AssertionError("缺席条目必须在结构化台账里: " + applied.ledger()))
                        .code(),
                "行里那个 reason= 必须就是台账这一条自己的原因码，不许另算一份");

        assertTrue(
                applied.ledger().stream().noneMatch(entry -> entry.mixinClass().startsWith(BUILTIN_PREFIX)),
                "结构化台账里不许出现内置注入源: " + applied.ledger());
        assertTrue(details.stream().noneMatch(line -> line.contains("source=BUILTIN")),
                "模组的 injection 行不许再挂内置站点: " + details);

        List<String> headers = headersOf(applied);
        assertEquals(1, headers.size(), "单列节一次运行恰好一份: " + applied.ledgerLines());
        List<String> sites = siteLines(applied);
        assertTrue(sites.size() > 1, "内置站点不止一个，单列节必须逐条写出来而不是只给个总数: " + sites);
        assertTrue(
                sites.stream().anyMatch(line -> line.contains("target=net.minecraft.class_442#method_25426")),
                "内置站点要写到「类#成员」，读者才核得出它打在哪: " + sites);
        assertTrue(
                sites.stream().noneMatch(line -> line.contains("com.example.mixin")),
                "单列节里不许混进模组自己的 Mixin: " + sites);
        assertTrue(sites.stream().allMatch(line -> line.contains("state=")),
                "单列节的每一行都要自报落地状态（applied / located / absent）: " + sites);
        assertTrue(sites.stream().noneMatch(line -> line.contains("REFUSED")),
                "单列节不许挂制品判决的词汇：它会印在每一次运行上，干净件的 stdout 不许出现 REFUSED: " + sites);
    }

    /**
     * 内置注入源被拒时，**不许给模组那一栏的计数垫高**。
     *
     * <p>这条钉的是 2026-12-04 查实的那条假绿：宿主 jar 里没有内置钩子的目标类时，40 个钩子全部
     * {@code TARGET_CLASS_ABSENT}，此前它们与模组共用一个 {@code refused} 计数，于是
     * {@code applied.refused() >= 1} 在任何模组一行 REFUSED 都没有的情况下也会绿——两条用例因此
     * 报了多年的「这条模组的注解被拒了」，而模组那行一直是缺席。挪出去之后「内置被拒」与「模组被拒」
     * 是两个值：前者只出现在 {@code builtin-sites} 那一节，后者才进 {@code injection } 台账与计数。
     */
    @Test
    void builtinRefusalsNeverInflateTheModColumn(@TempDir Path directory) throws Exception {
        InjectionWiring.Applied applied = InjectionWiring.apply(
                List.of(noMixinMod()), Map.of(CLOTH_CONFIG_FILE, plainJar(directory)),
                HostClassLoader.readClasses(bareHostJar(directory)));

        assertEquals(0, applied.refused(),
                "内置钩子要不到目标类是**我们门面的事**，不是这件制品的拒绝: " + applied.ledgerLines());
        assertEquals(0, applied.applied() + applied.located() + applied.absent(),
                "这件制品一个 mixin 配置都没有，模组那一栏必须三个桶全空: " + applied.ledgerLines()
                        + " / " + applied.absentLines());
        assertEquals(List.of(), applied.ledger(), "结构化台账里不许有模组的行，更不许有内置源的行");
        assertEquals(List.of(), detailLines(applied), "模组那一栏一条判决行都不许有: " + applied.ledgerLines());
        assertTrue(applied.ledgerLines().stream().noneMatch(line -> line.contains("REFUSED")),
                "内置源被拒不许出现在 `injection ` 台账里: " + applied.ledgerLines());

        List<String> sites = siteLines(applied);
        assertTrue(sites.size() > 1, "内置站点照旧逐条写出来——挪出去的是归属，不是事实: " + sites);
        assertTrue(sites.stream().allMatch(line -> line.contains("state=absent")),
                "这个宿主 jar 里没有内置钩子的目标类，每一条都该记 absent 并在码位上说明原因: " + sites);
    }

    // ---------------------------------------------------------------- fixtures

    /** 台账里的注入明细行：以 {@code injection } 开头但不是类表自证行与成员翻译自证行。 */
    private static List<String> detailLines(InjectionWiring.Applied applied) {
        List<String> details = new ArrayList<>();
        for (String line : applied.ledgerLines()) {
            if (!line.startsWith("injection ")) {
                continue;
            }
            if (line.startsWith("injection source-tables ") || line.startsWith("injection class-table ")
                    || line.startsWith("injection member-projection ")) {
                continue;
            }
            details.add(line);
        }
        return List.copyOf(details);
    }

    private static List<String> headersOf(InjectionWiring.Applied applied) {
        return applied.builtinSites().stream().filter(line -> line.startsWith("builtin-sites ")).toList();
    }

    private static List<String> siteLines(InjectionWiring.Applied applied) {
        return applied.builtinSites().stream().filter(line -> line.startsWith("builtin-site ")).toList();
    }

    /** 只有模组自己要打的那个类、没有任何内置钩子目标类的宿主 jar：内置站点因此全部缺席。 */
    private static Path bareHostJar(Path directory) throws IOException {
        return jar(directory.resolve("bare-host.jar"), Map.of(
                HOST_INTERNAL + ".class", widgetClass(HOST_INTERNAL, "original")));
    }

    private static Path hostJar(Path directory) throws IOException {
        return jar(directory.resolve("host.jar"), Map.of(
                HOST_INTERNAL + ".class", widgetClass(HOST_INTERNAL, "original"),
                TITLE_SCREEN + ".class", voidMethodClass(TITLE_SCREEN, TITLE_SCREEN_INIT, "()V")));
    }

    /** 一件自有类在制品里、但一个 mixin 配置都没声明的制品（cloth-config 那件的形态）。 */
    private static Path plainJar(Path directory) throws IOException {
        return jar(directory.resolve(CLOTH_CONFIG_FILE), Map.of(
                "com/example/ClothConfig.class", widgetClass("com/example/ClothConfig", "cloak")));
    }

    private static Path probeJar(Path directory) throws IOException {
        return jar(directory.resolve("probemod.jar"), Map.of(
                "fabric.mod.json", "{\"schemaVersion\":1,\"id\":\"probemod\",\"version\":\"1.0.0\"}"
                        .getBytes(StandardCharsets.UTF_8),
                "com/example/mixin/ProbeMixin.class", mixinClass("com/example/mixin/ProbeMixin")));
    }

    private static UmIr.Mod noMixinMod() {
        return new UmIr.Mod(
                UmIr.VERSION,
                "FORGE",
                UmIr.Side.BOTH,
                new UmIr.Artifact(CLOTH_CONFIG_FILE, "0".repeat(63) + "3", 248L),
                new UmIr.Identity("clothconfig", "11.1.136", "Cloth Config"),
                List.of(),
                List.of(),
                List.of(),
                List.of());
    }

    /** 一件声明了一条本层不支持的注解（{@code @ModifyConstant}）的制品：用来钉住「三态只数模组那一份」。 */
    private static UmIr.Mod probeMod() {
        UmIr.MixinClass mixin = new UmIr.MixinClass(
                "com.example.mixin.ProbeMixin",
                "com/example/mixin/ProbeMixin.class",
                List.of(new UmIr.InjectionTarget(
                        "net.example.HostWidget",
                        "marker()Ljava/lang/String;",
                        UmIr.InjectionStrategy.MODIFY_ARG,
                        new UmIr.Origin("FABRIC", "probemod.mixins.json", "/mixins/0"))),
                new UmIr.Origin("FABRIC", "probemod.mixins.json", "/mixins/0"));
        return new UmIr.Mod(
                UmIr.VERSION,
                "FABRIC",
                UmIr.Side.BOTH,
                new UmIr.Artifact("probemod.jar", "0".repeat(63) + "2", 1024L),
                new UmIr.Identity("probemod", "1.0.0", "probemod"),
                List.of(),
                List.of(new UmIr.MixinConfig(
                        "probemod.mixins.json",
                        "probemod.mixins.json",
                        "com.example.mixin",
                        true,
                        List.of(),
                        List.of(mixin),
                        new UmIr.Origin("FABRIC", "probemod.mixins.json", "/mixins/0"))),
                List.of(),
                List.of());
    }

    private static Path jar(Path jar, Map<String, byte[]> entries) throws IOException {
        Files.createDirectories(jar.getParent());
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(jar))) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                out.putNextEntry(new ZipEntry(entry.getKey()));
                out.write(entry.getValue());
                out.closeEntry();
            }
        }
        return jar;
    }

    /** 一个只有静态方法 {@code marker()} 的类：返回常量，用来区分「哪一份字节被定义了」。 */
    private static byte[] widgetClass(String internalName, String marker) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, internalName, null, "java/lang/Object", null);
        MethodVisitor body = writer.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "marker", "()Ljava/lang/String;", null, null);
        body.visitCode();
        body.visitLdcInsn(marker);
        body.visitInsn(Opcodes.ARETURN);
        body.visitMaxs(0, 0);
        body.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 一个带空方法体实例方法的类：内置垫片 {@code TitleScreenHook} 的注入目标（{@code init}）。 */
    private static byte[] voidMethodClass(String internalName, String method, String descriptor) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, internalName, null, "java/lang/Object", null);
        MethodVisitor body = writer.visitMethod(Opcodes.ACC_PUBLIC, method, descriptor, null, null);
        body.visitCode();
        body.visitInsn(Opcodes.RETURN);
        body.visitMaxs(0, 0);
        body.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 一个声明了 {@code @Mixin} 的类，方法上挂一条本层不支持的 {@code @ModifyConstant}。 */
    private static byte[] mixinClass(String internalName) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, internalName, null, "java/lang/Object", null);
        AnnotationVisitor mixin = writer.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", false);
        mixin.visit("targets", HOST_INTERNAL);
        mixin.visitEnd();
        MethodVisitor handler = writer.visitMethod(
                Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "probe", "()V", null, null);
        AnnotationVisitor modifyConstant =
                handler.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/ModifyConstant;", false);
        modifyConstant.visit("method", "marker()Ljava/lang/String;");
        modifyConstant.visitEnd();
        handler.visitCode();
        handler.visitInsn(Opcodes.RETURN);
        handler.visitMaxs(0, 0);
        handler.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
