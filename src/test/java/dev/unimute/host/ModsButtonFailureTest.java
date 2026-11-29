package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.host.builtin.ModsButton;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 标题屏按钮的**失败路径**：这是一条原则，不只是这个按钮的 bug。
 *
 * <p>我们自己的注入处理器内部任何异常都要就地接住、落一条带码的缺口，然后返回，让
 * {@code TitleScreen.init} 正常结束。玩家的窗口已经起来了，宁可少一个按钮，也要让游戏进得去；
 * 但缺口必须响亮——码、缺的是哪个成员、首帧、以及「游戏继续」这句人话，一样都不许省。
 *
 * <p><b>这里不断言几何</b>：按钮落在哪一格是设计，设计由 {@code ModsButtonSplitAnchorTest} 覆盖
 * （「第三行与原版那格平分」）。把几何写进失败路径用例，设计一改这条用例就红，红得像能力坏了。
 *
 * <p>夹具照真实形态搭：屏幕（{@code class_437}）上<b>没有</b> {@code method_37063}
 * （{@code addDrawableChild}），子控件接口 {@code class_364} 在——于是失败点正好落在「成员缺失」，
 * 而不是「连接口都加载不了」。
 */
class ModsButtonFailureTest {

    private static final String CLIENT = "net.minecraft.class_310";
    private static final String SCREEN = "net.minecraft.class_437";
    private static final String TITLE = "net.minecraft.class_442";
    private static final String TEXT = "net.minecraft.class_2561";
    private static final String BUTTON = "net.minecraft.class_4185";
    private static final String ELEMENT = "net.minecraft.class_364";
    private static final String BUILDER = "net.minecraft.class_4185$class_4242";
    private static final String PRESS_ACTION = "net.minecraft.class_4185$class_4241";

    @AfterEach
    void clearState() {
        HostBridge.reset();
        HostLoaderHandle.reset();
    }

    /** 反向：屏幕不声明 {@code method_37063}——按钮建不起来，处理器必须就地接住并留下可查的证据。 */
    @Test
    void addChildAbsentIsRecordedWithTheMemberNameAndDoesNotEscape(@TempDir Path directory) throws Exception {
        String stdout = install(directory);

        assertTrue(stdout.contains(ModsButton.BUILD_FAILED),
                "缺口必须有一行码打到 stdout，玩家/我们才知道界面上少了什么: " + stdout);
        assertTrue(stdout.contains("method_37063"),
                "缺口要点名缺的是哪个成员，否则读的人不知道差的是 addDrawableChild: " + stdout);
        assertTrue(stdout.contains("首帧"),
                "缺口要带首帧，否则排查只能从「按钮没出现」倒推: " + stdout);
        assertTrue(stdout.contains("游戏继续"),
                "人话里要说明这次不致命，否则读的人会以为游戏坏了: " + stdout);
        assertEquals(1, HostBridge.gaps().size(), "缺口要进台账，且只有一条: " + HostBridge.gaps());
        assertTrue(HostBridge.gaps().get(0).startsWith(ModsButton.BUILD_FAILED),
                "台账条目要以码开头: " + HostBridge.gaps());
    }

    /** 把夹具装进宿主加载器后调 {@link ModsButton#install()}，返回它打到 stdout 的内容。 */
    private static String install(Path directory) throws Exception {
        Path jar = fixture(directory);
        try (URLClassLoader loader = new URLClassLoader(new URL[] {jar.toUri().toURL()},
                ModsButtonFailureTest.class.getClassLoader())) {
            HostLoaderHandle.set(loader);
            PrintStream original = System.out;
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            try (PrintStream capture = new PrintStream(buffer, true, StandardCharsets.UTF_8)) {
                System.setOut(capture);
                ModsButton.install();
            } finally {
                System.setOut(original);
            }
            return buffer.toString(StandardCharsets.UTF_8);
        }
    }

    private static Path fixture(Path directory) throws IOException {
        Path jar = directory.resolve("fake-client.jar");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(jar))) {
            write(out, PRESS_ACTION, pressAction());
            write(out, TEXT, text());
            write(out, BUTTON, button());
            write(out, BUILDER, builder());
            write(out, ELEMENT, element());
            write(out, SCREEN, screen());
            write(out, TITLE, title());
            write(out, CLIENT, client());
        }
        return jar;
    }

    private static void write(ZipOutputStream out, String binaryName, byte[] bytes) throws IOException {
        out.putNextEntry(new ZipEntry(binaryName.replace('.', '/') + ".class"));
        out.write(bytes);
        out.closeEntry();
    }

    private static byte[] emptyCtor(ClassWriter writer, String internalName) {
        MethodVisitor ctor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(0, 0);
        ctor.visitEnd();
        return writer.toByteArray();
    }

    /** 按钮按下去的回调接口：一个抽象方法就够，代理只按它建。 */
    private static byte[] pressAction() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_INTERFACE | Opcodes.ACC_ABSTRACT,
                PRESS_ACTION.replace('.', '/'), null, "java/lang/Object", null);
        writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, "onPress", "(Ljava/lang/Object;)V", null, null)
                .visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 子控件接口（{@code class_364}）：空接口就够，它只用于参数/返回类型擦除后的名字。 */
    private static byte[] element() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_INTERFACE | Opcodes.ACC_ABSTRACT,
                ELEMENT.replace('.', '/'), null, "java/lang/Object", null);
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 文本：{@code method_43470(String)} 造一个真的 {@code class_2561} 实例（返回类型必须对得上）。 */
    private static byte[] text() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, TEXT.replace('.', '/'), null, "java/lang/Object", null);
        writer.visitField(Opcodes.ACC_PUBLIC, "value", "Ljava/lang/String;", null, null).visitEnd();

        MethodVisitor ctor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(0, 0);
        ctor.visitEnd();

        MethodVisitor literal = writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "method_43470",
                "(Ljava/lang/String;)Lnet/minecraft/class_2561;", null, null);
        literal.visitCode();
        literal.visitTypeInsn(Opcodes.NEW, TEXT.replace('.', '/'));
        literal.visitInsn(Opcodes.DUP);
        literal.visitMethodInsn(Opcodes.INVOKESPECIAL, TEXT.replace('.', '/'), "<init>", "()V", false);
        literal.visitVarInsn(Opcodes.ASTORE, 1);
        literal.visitVarInsn(Opcodes.ALOAD, 1);
        literal.visitVarInsn(Opcodes.ALOAD, 0);
        literal.visitFieldInsn(Opcodes.PUTFIELD, TEXT.replace('.', '/'), "value", "Ljava/lang/String;");
        literal.visitVarInsn(Opcodes.ALOAD, 1);
        literal.visitInsn(Opcodes.ARETURN);
        literal.visitMaxs(0, 0);
        literal.visitEnd();

        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 按钮：静态工厂 {@code method_46430(Text, PressAction)} → 构造器对象。 */
    private static byte[] button() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, BUTTON.replace('.', '/'), null, "java/lang/Object", null);
        MethodVisitor factory = writer.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                "method_46430",
                "(Lnet/minecraft/class_2561;Lnet/minecraft/class_4185$class_4241;)Lnet/minecraft/class_4185$class_4242;",
                null,
                null);
        factory.visitCode();
        factory.visitTypeInsn(Opcodes.NEW, BUILDER.replace('.', '/'));
        factory.visitInsn(Opcodes.DUP);
        factory.visitMethodInsn(Opcodes.INVOKESPECIAL, BUILDER.replace('.', '/'), "<init>", "()V", false);
        factory.visitInsn(Opcodes.ARETURN);
        factory.visitMaxs(0, 0);
        factory.visitEnd();
        writer.visitEnd();
        return emptyCtor(writer, BUTTON);
    }

    /** 构造器对象：{@code method_46434(IIII)} 设尺寸返回自身，{@code method_46431()} 造按钮。 */
    private static byte[] builder() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, BUILDER.replace('.', '/'), null, "java/lang/Object", null);

        MethodVisitor sized = writer.visitMethod(Opcodes.ACC_PUBLIC, "method_46434",
                "(IIII)Lnet/minecraft/class_4185$class_4242;", null, null);
        sized.visitCode();
        sized.visitVarInsn(Opcodes.ALOAD, 0);
        sized.visitInsn(Opcodes.ARETURN);
        sized.visitMaxs(0, 0);
        sized.visitEnd();

        MethodVisitor build = writer.visitMethod(Opcodes.ACC_PUBLIC, "method_46431",
                "()Lnet/minecraft/class_4185;", null, null);
        build.visitCode();
        build.visitTypeInsn(Opcodes.NEW, BUTTON.replace('.', '/'));
        build.visitInsn(Opcodes.DUP);
        build.visitMethodInsn(Opcodes.INVOKESPECIAL, BUTTON.replace('.', '/'), "<init>", "()V", false);
        build.visitInsn(Opcodes.ARETURN);
        build.visitMaxs(0, 0);
        build.visitEnd();

        writer.visitEnd();
        return emptyCtor(writer, BUILDER);
    }

    /** 屏幕基类：高度字段（固定带要靠它算底边），**不声明** {@code method_37063}。 */
    private static byte[] screen() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, SCREEN.replace('.', '/'), null, "java/lang/Object", null);
        writer.visitField(Opcodes.ACC_PUBLIC, "field_22790", "I", null, null).visitEnd();
        MethodVisitor ctor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitLdcInsn(320);
        ctor.visitFieldInsn(Opcodes.PUTFIELD, SCREEN.replace('.', '/'), "field_22790", "I");
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(0, 0);
        ctor.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 标题屏：继承屏幕基类，自己也不声明 {@code addDrawableChild}（与真实的 class_442 一致）。 */
    private static byte[] title() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, TITLE.replace('.', '/'), null, SCREEN.replace('.', '/'), null);
        workbenchFields(writer, TITLE);
        MethodVisitor ctor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, SCREEN.replace('.', '/'), "<init>", "()V", false);
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(0, 0);
        ctor.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /**
     * 让标题屏带一个静态实例、并把 {@code field_1755} 指向它：真实路径是
     * {@code MinecraftClient.getInstance().currentScreen}，夹具按下同一条读法。
     */
    private static void workbenchFields(ClassWriter writer, String internalName) {
        // 描述符里必须是内部名（斜杠）：带点的二进制名会被 JVM 以 ClassFormatError 拒绝。
        writer.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "field_1755",
                        "L" + internalName.replace('.', '/') + ";", null, null)
                .visitEnd();
    }

    /** 客户端：{@code method_1551()} 返回一个带 {@code field_1755} 的实例。 */
    private static byte[] client() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS | ClassWriter.COMPUTE_FRAMES);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, CLIENT.replace('.', '/'), null, "java/lang/Object", null);
        writer.visitField(Opcodes.ACC_PUBLIC, "field_1755", "Ljava/lang/Object;", null, null).visitEnd();

        MethodVisitor ctor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitTypeInsn(Opcodes.NEW, TITLE.replace('.', '/'));
        ctor.visitInsn(Opcodes.DUP);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, TITLE.replace('.', '/'), "<init>", "()V", false);
        ctor.visitFieldInsn(Opcodes.PUTFIELD, CLIENT.replace('.', '/'), "field_1755", "Ljava/lang/Object;");
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(0, 0);
        ctor.visitEnd();

        MethodVisitor instance = writer.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "method_1551", "()L" + CLIENT.replace('.', '/') + ";", null, null);
        instance.visitCode();
        instance.visitTypeInsn(Opcodes.NEW, CLIENT.replace('.', '/'));
        instance.visitInsn(Opcodes.DUP);
        instance.visitMethodInsn(Opcodes.INVOKESPECIAL, CLIENT.replace('.', '/'), "<init>", "()V", false);
        instance.visitInsn(Opcodes.ARETURN);
        instance.visitMaxs(0, 0);
        instance.visitEnd();

        writer.visitEnd();
        return writer.toByteArray();
    }
}
