package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.LedgerCodes;
import dev.unimute.inject.InjectionEngine;
import dev.unimute.ir.UmIr;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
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
 * 注入接线的两条判据：变换后的宿主字节**真的被类加载器用上**；台账**真的进得了加载报告**。
 *
 * <p>第一条绕开注入层的变换正确性（那是 L4 的判据），只证明「宿主类加载器优先使用注入层返回的字节」：
 * 同一个类的两份字节返回不同的字符串，看加载出来的是哪一份。
 *
 * <p>第二条把一条注入层不支持的注解喂进生产入口，断言它变成台账里的 {@code REFUSED} 行、计入报告，
 * 且不抛裸异常——接线工作不是「调用一下就完」。
 */
class HostInjectionWiringTest {

    private static final String HOST_INTERNAL = "net/example/HostWidget";

    @Test
    void transformedHostBytesAreWhatTheLoaderActuallyDefines(@TempDir Path directory) throws Exception {
        Path hostJar = hostJar(directory, "original");
        byte[] transformed = widgetClass(HOST_INTERNAL, "transformed");

        try (HostClassLoader plain = HostClassLoader.open(hostJar, Map.of())) {
            assertEquals("original", marker(plain), "对照组：没有变换时加载的是宿主 jar 里的原字节");
        }
        try (HostClassLoader injected = HostClassLoader.open(hostJar, Map.of(HOST_INTERNAL, transformed))) {
            assertEquals(1, injected.transformedCount());
            assertEquals("transformed", marker(injected),
                    "注入层返回的字节必须真的被这个加载器定义，而不是算完就丢");
        }
    }

    @Test
    void unsupportedInjectionAnnotationLandsInTheLedgerAsRefused(@TempDir Path directory) throws IOException {
        Path hostJar = hostJar(directory, "original");
        Path modJar = jar(directory.resolve("mod.jar"), Map.of(
                "fabric.mod.json", "{\"schemaVersion\":1,\"id\":\"probemod\",\"version\":\"1.0.0\"}"
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8),
                "com/example/mixin/ProbeMixin.class", mixinClass("com/example/mixin/ProbeMixin")));

        UmIr.MixinClass mixin = new UmIr.MixinClass(
                "com.example.mixin.ProbeMixin",
                "com/example/mixin/ProbeMixin.class",
                List.of(new UmIr.InjectionTarget(
                        "net.example.HostWidget",
                        "marker()Ljava/lang/String;",
                        UmIr.InjectionStrategy.MODIFY_ARG,
                        new UmIr.Origin("FABRIC", "probemod.mixins.json", "/mixins/0"))),
                new UmIr.Origin("FABRIC", "probemod.mixins.json", "/mixins/0"));
        UmIr.Mod mod = new UmIr.Mod(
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

        InjectionWiring.Applied applied = InjectionWiring.apply(
                List.of(mod), Map.of("probemod.jar", modJar), HostClassLoader.readClasses(hostJar));

        assertEquals(0, applied.applied(), "这条注解本层不实现，不能被算成已应用");
        // 断言落在**这件制品自己那一行**上：聚合计数（refused() >= 1）分不清「模组的注解被拒」与
        // 「内置钩子要不到宿主类」——后者每次都产生 40 条 TARGET_CLASS_ABSENT，足以把任何 `>= 1` 顶绿。
        List<InjectionEngine.LedgerEntry> own = applied.ledger().stream()
                .filter(entry -> "com.example.mixin.ProbeMixin".equals(entry.mixinClass()))
                .toList();
        assertEquals(1, own.size(), "夹具只声明了一条注入注解，台账里只该有它自己那一行: " + applied.ledgerLines());
        assertEquals(
                InjectionEngine.Status.REFUSED,
                own.get(0).status(),
                "require=1（上游：至少匹配一处）而注入点零匹配，这条必须以 REFUSED 进台账: " + applied.ledgerLines());
        assertTrue(
                applied.ledgerLines().stream()
                        .anyMatch(line -> line.contains("REFUSED")
                                && line.contains("com.example.mixin.ProbeMixin")
                                && line.contains("net.example.HostWidget#marker()Ljava/lang/String;")),
                "REFUSED 那一行必须点名这件制品自己的 mixin 与目标: " + applied.ledgerLines());
        assertEquals(
                applied.refused(),
                applied.ledgerLines().stream().filter(line -> line.contains("REFUSED")).count(),
                "台账行与计数必须一致，不能各说各话");
        assertEquals(
                "injection applied=" + applied.applied() + " located=" + applied.located() + " refused="
                        + applied.refused() + " classes=" + applied.transformedClasses().size(),
                applied.summary());
    }

    /**
     * 我们这层根本没实现的注入点类型，必须以它自己的码落 {@code REFUSED}——不是「目标类不存在」那一档。
     *
     * <p>出处：{@code AtReader} 在 {@code @At.value} 判不出内置种类时走 {@code customKindCode}，
     * 带 {@code .} 或 {@code /} 的字面量判成 {@code AT_CUSTOM_INJECTION_POINT_UNSUPPORTED}，拒绝话术是
     * 「我们不执行模组的注入点实现，也拿不到它的语义……这是我方缺口，模组没写错」。台账码同名字面量
     * （{@link LedgerCodes#AT_CUSTOM_INJECTION_POINT_UNSUPPORTED}），由 {@code ledgerCodeOf} 原样透传。
     *
     * <p>它与 {@code TARGET_CLASS_ABSENT} 是两件事：后者说「宿主字节码里没有这个类」，前者说「这个注入点
     * 类型我们没实现」。夹具的宿主类是在的，所以只可能是后者——混起来就把我方的债算成模组缺陷。
     */
    @Test
    void injectionPointTypeWeDoNotImplementIsRefusedWithItsOwnCode(@TempDir Path directory) throws IOException {
        Path hostJar = hostJar(directory, "original");
        Path modJar = jar(directory.resolve("custompoint.jar"), Map.of(
                "fabric.mod.json", "{\"schemaVersion\":1,\"id\":\"custompoint\",\"version\":\"1.0.0\"}"
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8),
                "com/example/mixin/CustomPointMixin.class", customPointMixinClass("com/example/mixin/CustomPointMixin")));

        UmIr.MixinClass mixin = new UmIr.MixinClass(
                "com.example.mixin.CustomPointMixin",
                "com/example/mixin/CustomPointMixin.class",
                List.of(new UmIr.InjectionTarget(
                        "net.example.HostWidget",
                        "marker()Ljava/lang/String;",
                        UmIr.InjectionStrategy.INJECT,
                        new UmIr.Origin("FABRIC", "custompoint.mixins.json", "/mixins/0"))),
                new UmIr.Origin("FABRIC", "custompoint.mixins.json", "/mixins/0"));
        UmIr.Mod mod = new UmIr.Mod(
                UmIr.VERSION,
                "FABRIC",
                UmIr.Side.BOTH,
                new UmIr.Artifact("custompoint.jar", "0".repeat(63) + "3", 1024L),
                new UmIr.Identity("custompoint", "1.0.0", "custompoint"),
                List.of(),
                List.of(new UmIr.MixinConfig(
                        "custompoint.mixins.json",
                        "custompoint.mixins.json",
                        "com.example.mixin",
                        true,
                        List.of(),
                        List.of(mixin),
                        new UmIr.Origin("FABRIC", "custompoint.mixins.json", "/mixins/0"))),
                List.of(),
                List.of());

        InjectionWiring.Applied applied = InjectionWiring.apply(
                List.of(mod), Map.of("custompoint.jar", modJar), HostClassLoader.readClasses(hostJar));

        assertEquals(0, applied.applied(), "不实现的注入点类型不能被算成已应用");
        List<InjectionEngine.LedgerEntry> own = applied.ledger().stream()
                .filter(entry -> "com.example.mixin.CustomPointMixin".equals(entry.mixinClass()))
                .toList();
        assertEquals(1, own.size(), "夹具只声明了一条注入注解，台账里只该有它自己那一行: " + applied.ledgerLines());
        assertEquals(
                InjectionEngine.Status.REFUSED,
                own.get(0).status(),
                "不实现的注入点类型必须直接落 REFUSED，不许降级成「跳过」: " + applied.ledgerLines());
        assertEquals(
                LedgerCodes.AT_CUSTOM_INJECTION_POINT_UNSUPPORTED,
                own.get(0).code(),
                "理由必须是「这个注入点类型我们没实现」，不是 TARGET_CLASS_ABSENT 那类目标解析失败: "
                        + applied.ledgerLines());
        assertTrue(
                applied.ledgerLines().stream()
                        .anyMatch(line -> line.contains("REFUSED")
                                && line.contains("com.example.mixin.CustomPointMixin")
                                && line.contains(LedgerCodes.AT_CUSTOM_INJECTION_POINT_UNSUPPORTED)),
                "REFUSED 那一行必须点名这件制品自己的 mixin 与我们没实现的注入点类型: " + applied.ledgerLines());
    }

    // ---------------------------------------------------------------- fixtures

    private static String marker(ClassLoader loader) throws Exception {
        Class<?> widget = Class.forName(HOST_INTERNAL.replace('/', '.'), true, loader);
        return (String) widget.getMethod("marker").invoke(null);
    }

    private static Path hostJar(Path directory, String marker) throws IOException {
        return jar(directory.resolve("host.jar"), Map.of(
                HOST_INTERNAL + ".class", widgetClass(HOST_INTERNAL, marker)));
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
        // require=1 是上游的「至少匹配一处」：零匹配即失败，于是这条注解**真的**落到 REFUSED。
        // 不写 require 时上游缺省 0（没有计数要求，零匹配不报错），那条零匹配只算缺席——用它来验
        // 「不支持的注解必须以 REFUSED 进台账」，验的是另一件事，而且这条断言此前一直是被内置钩子的
        // TARGET_CLASS_ABSENT 行垫绿的（2026-12-04 查实）。
        modifyConstant.visit("require", 1);
        modifyConstant.visitEnd();
        handler.visitCode();
        handler.visitInsn(Opcodes.RETURN);
        handler.visitMaxs(0, 0);
        handler.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 一个 {@code @Mixin} 类：{@code @Inject} 的 {@code @At} 直接写了自定义注入点的全限定类名。 */
    private static byte[] customPointMixinClass(String internalName) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, internalName, null, "java/lang/Object", null);
        AnnotationVisitor mixin = writer.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", false);
        mixin.visit("targets", HOST_INTERNAL);
        mixin.visitEnd();
        MethodVisitor handler = writer.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "probe",
                "(Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V", null, null);
        AnnotationVisitor inject =
                handler.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Inject;", false);
        inject.visit("method", "marker()Ljava/lang/String;");
        AnnotationVisitor at = inject.visitAnnotation("at", "Lorg/spongepowered/asm/mixin/injection/At;");
        at.visit("value", "com.example.injector.MyInjectionPoint");
        at.visitEnd();
        inject.visitEnd();
        handler.visitCode();
        handler.visitInsn(Opcodes.RETURN);
        handler.visitMaxs(0, 0);
        handler.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
