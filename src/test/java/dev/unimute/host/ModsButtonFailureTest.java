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
 * 标题屏按钮的两条判据，一条是能力、一条是**原则**。
 *
 * <p>能力：{@code addDrawableChild}（{@code method_37063}）声明在 {@code class_437}（Screen）上，
 * {@code class_442}（TitleScreen）自己不声明。按请求类精确匹配优先、再沿父类链找——先看父类会把
 * 子类的覆写漏掉，也会让成员的归属判断跟着反过来。
 *
 * <p>原则：我们自己的注入处理器内部任何异常都要就地接住、落一条带码的缺口，然后返回，让
 * {@code TitleScreen.init} 正常结束。玩家宁可少一个按钮，也不能因为一个 UI 钩子建不起来就进不了游戏。
 * 两条一起断言：只有「能装上」那条，接住的判据就可能是「什么都不做也算对」。
 */
class ModsButtonFailureTest {

    private static final String CLIENT = "net.minecraft.class_310";
    private static final String SCREEN = "net.minecraft.class_437";
    private static final String TITLE = "net.minecraft.class_442";
    private static final String TEXT = "net.minecraft.class_2561";
    private static final String BUTTON = "net.minecraft.class_4185";
    private static final String BUILDER = "net.minecraft.class_4185$class_4242";
    private static final String PRESS_ACTION = "net.minecraft.class_4185$class_4241";

    @AfterEach
    void clearState() {
        HostBridge.reset();
        HostLoaderHandle.reset();
    }

    /** 正向：{@code method_37063} 只在父类（Screen）上有，按钮照样要装上，并打出落点那一行。 */
    @Test
    void addChildIsResolvedOnTheScreenSuperclass(@TempDir Path directory) throws Exception {
        String stdout = install(directory, true);

        assertTrue(stdout.contains("unimute ui button x=8 y="),
                "父类上的 addDrawableChild 必须被解析到，按钮要真的装上: " + stdout);
        assertTrue(stdout.contains("unimute ui report button x=134 y="), "第二个入口也要装上: " + stdout);
        assertEquals(List.of(), HostBridge.gaps(), "装上了就不该有缺口: " + HostBridge.gaps());
    }

    /**
     * 反向（原则）：继承了 {@code Screen} 却没有 {@code method_37063}——按钮建不起来。
     * 注入处理器必须就地接住：不抛、落一条码、打一行，游戏照常继续。
     */
    @Test
    void failedButtonBuildIsRecordedAndDoesNotEscape(@TempDir Path directory) throws Exception {
        String stdout = install(directory, false);

        assertTrue(stdout.contains(ModsButton.BUILD_FAILED),
                "缺口必须有一行码打到 stdout，玩家/我们才知道界面上少了什么: " + stdout);
        assertTrue(stdout.contains("游戏继续"),
                "人话里要说明这次不致命，否则读的人会以为游戏坏了: " + stdout);
        assertEquals(1, HostBridge.gaps().size(), "缺口要进台账: " + HostBridge.gaps());
        assertTrue(HostBridge.gaps().get(0).startsWith(ModsButton.BUILD_FAILED),
                "台账条目要以码开头: " + HostBridge.gaps());
        assertTrue(HostBridge.gaps().get(0).contains("method_37063"),
                "缺口要点名缺的是哪个成员: " + HostBridge.gaps());
    }

    /** 把夹具装进宿主加载器后调 {@link ModsButton#install()}，返回它打到 stdout 的内容。 */
    private static String install(Path directory, boolean screenDeclaresAddChild) throws Exception {
        Path jar = fixture(directory, screenDeclaresAddChild);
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

    private static Path fixture(Path directory, boolean screenDeclaresAddChild) throws IOException {
        Path jar = directory.resolve("fake-client.jar");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(jar))) {
            write(out, PRESS_ACTION, pressAction());
            write(out, TEXT, text());
            write(out, BUTTON, button());
            write(out, BUILDER, builder());
            write(out, SCREEN, screen(screenDeclaresAddChild));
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

    /** 屏幕基类：高度字段 +（可选）{@code method_37063}。 */
    private static byte[] screen(boolean declaresAddChild) {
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
        if (declaresAddChild) {
            MethodVisitor add = writer.visitMethod(Opcodes.ACC_PUBLIC, "method_37063",
                    "(Ljava/lang/Object;)Ljava/lang/Object;", null, null);
            add.visitCode();
            add.visitVarInsn(Opcodes.ALOAD, 1);
            add.visitInsn(Opcodes.ARETURN);
            add.visitMaxs(0, 0);
            add.visitEnd();
        }
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 标题屏：继承屏幕基类，自己**不声明** addDrawableChild（与真实的 class_442 一致）。 */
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
