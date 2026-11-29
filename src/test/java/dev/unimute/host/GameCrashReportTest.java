package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 游戏起来之后再崩，必须崩在玩家认得的那一页上；窗口不在时不许走这条路。
 *
 * <p>三类形态各一条，判据（而不是异常）是这组的重点：
 * <ol>
 *   <li>窗口不在（{@code Minecraft.getInstance()} 为 null）→ 不碰崩溃页，回 {@code NO_WINDOW}。
 *       这条防的是「把窗口期的失败塞进一个还不存在的窗口」；</li>
 *   <li>窗口在 → 原版崩溃页被调用一次，且正文里有我们那一节（码、制品、视野、注册扫描、报告路径）；</li>
 *   <li>窗口在但原版崩溃路径对不上（没有 {@code crash(CrashReport)}）→ 抛 {@code Unavailable}，
 *       由调用方落带码的拒绝记录。**不许当成没事**。</li>
 * </ol>
 *
 * <p>夹具是三个同名同包的假类，从临时 jar 里由独立加载器定义——用真实原版类需要跑起来一次游戏，
 * 而那正是这条路径最贵的地方。判据落在「我们自己这一侧怎么决策」上，原版页面本身由那次启动验。
 */
class GameCrashReportTest {

    private static final String MINECRAFT = "net.minecraft.client.Minecraft";
    private static final String CRASH_REPORT = "net.minecraft.CrashReport";
    private static final String CATEGORY = "net.minecraft.CrashReportCategory";

    @Test
    void windowAbsentMeansNoCrashPage(@TempDir Path directory) throws Exception {
        try (URLClassLoader loader = fakeGame(directory, true)) {
            GameCrashReport.Outcome outcome = GameCrashReport.present(
                    loader, new IllegalStateException("boom"), "GAME_MAIN_THREW", context());

            assertEquals(GameCrashReport.Outcome.NO_WINDOW, outcome,
                    "实例还没建：这条路径本来就不该走，不许把窗口期的失败塞进崩溃页");
            assertEquals(0, crashes(loader), "窗口不在时不许调原版崩溃页");
        }
    }

    @Test
    void windowPresentRoutesTheExceptionToTheVanillaCrashPage(@TempDir Path directory) throws Exception {
        try (URLClassLoader loader = fakeGame(directory, true)) {
            setInstance(loader);
            GameCrashReport.Outcome outcome = GameCrashReport.present(
                    loader, new IllegalStateException("boom"), "GAME_MAIN_THREW", context());

            assertEquals(GameCrashReport.Outcome.SHOWN, outcome, "窗口在就必须走原版崩溃页");
            assertEquals(1, crashes(loader), "崩溃页必须被调用且只调一次");
            List<String> lines = recorded(loader);
            assertEquals(6, lines.size(), "我们那一节要逐项写进去: " + lines);
            String joined = String.join("\n", lines);
            for (String expected : List.of(
                    "码 = GAME_MAIN_THREW",
                    "制品 = probemod.jar",
                    "视野 = host-index coverage=HOST_COMPLETE",
                    "注册扫描 = registry scanned=1",
                    "加载报告 = C:/game/unimute-report.json")) {
                assertTrue(joined.contains(expected), "崩溃页正文缺了这一项 " + expected + "：" + joined);
            }
        }
    }

    @Test
    void brokenVanillaPathIsRefusedNotSwallowed(@TempDir Path directory) throws Exception {
        try (URLClassLoader loader = fakeGame(directory, false)) {
            setInstance(loader);
            GameCrashReport.Unavailable broken = assertThrows(
                    GameCrashReport.Unavailable.class,
                    () -> GameCrashReport.present(
                            loader, new IllegalStateException("boom"), "GAME_MAIN_THREW", context()),
                    "原版崩溃路径对不上时必须抛，不许返回「已经展示过」");
            assertTrue(broken.getMessage().contains("crash"),
                    "拒绝消息要点名缺的是哪一步: " + broken.getMessage());
        }
    }

    private static GameCrashReport.Context context() {
        return new GameCrashReport.Context(
                "probemod.jar",
                "host-index coverage=HOST_COMPLETE libs=3 source=client-jar+libraries provenance=none indexed=7",
                "registry scanned=1 matched=1 blocked=0 executable=1 unmatched=0 registered=0 ids=",
                "C:/game/unimute-report.json");
    }

    private static void setInstance(ClassLoader loader) throws Exception {
        Class<?> minecraft = loader.loadClass(MINECRAFT);
        Class<?> report = loader.loadClass(CRASH_REPORT);
        Object instance = minecraft.getConstructor().newInstance();
        minecraft.getField("INSTANCE").set(null, instance);
        assertEquals(0, crashes(loader), "夹具刚建好时不该有崩溃记录: " + report.getName());
    }

    private static int crashes(ClassLoader loader) throws Exception {
        return loader.loadClass(MINECRAFT).getField("CRASHES").getInt(null);
    }

    @SuppressWarnings("unchecked")
    private static List<String> recorded(ClassLoader loader) throws Exception {
        return (List<String>) loader.loadClass(CATEGORY).getField("RECORDED").get(null);
    }

    /** 三个同名同包的假类打成 jar，再用独立加载器定义——判据只看我们自己这一侧怎么决策。 */
    private static URLClassLoader fakeGame(Path directory, boolean withCrashMethod) throws IOException {
        Path jar = directory.resolve("fake-game.jar");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(jar))) {
            write(out, CATEGORY, category());
            write(out, CRASH_REPORT, crashReport());
            write(out, MINECRAFT, minecraft(withCrashMethod));
        }
        return new URLClassLoader(new URL[] {jar.toUri().toURL()}, GameCrashReportTest.class.getClassLoader());
    }

    private static void write(ZipOutputStream out, String binaryName, byte[] bytes) throws IOException {
        out.putNextEntry(new ZipEntry(binaryName.replace('.', '/') + ".class"));
        out.write(bytes);
        out.closeEntry();
    }

    /** {@code CrashReportCategory}：把每一节记进静态表，测试据此看正文。 */
    private static byte[] category() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS | ClassWriter.COMPUTE_FRAMES);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "net/minecraft/CrashReportCategory", null, "java/lang/Object", null);
        writer.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "RECORDED", "Ljava/util/List;", null, null).visitEnd();

        MethodVisitor clinit = writer.visitMethod(Opcodes.ACC_STATIC, "<clinit>", "()V", null, null);
        clinit.visitCode();
        clinit.visitTypeInsn(Opcodes.NEW, "java/util/ArrayList");
        clinit.visitInsn(Opcodes.DUP);
        clinit.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/util/ArrayList", "<init>", "()V", false);
        clinit.visitFieldInsn(Opcodes.PUTSTATIC, "net/minecraft/CrashReportCategory", "RECORDED", "Ljava/util/List;");
        clinit.visitInsn(Opcodes.RETURN);
        clinit.visitMaxs(0, 0);
        clinit.visitEnd();

        // 类文件里没有 <init> 就没有构造器：假类必须自己写一个，否则 new 出来是 InstantiationError。
        MethodVisitor ctor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(0, 0);
        ctor.visitEnd();

        MethodVisitor add = writer.visitMethod(
                Opcodes.ACC_PUBLIC, "addCrashSection", "(Ljava/lang/String;Ljava/lang/String;)V", null, null);
        add.visitCode();
        add.visitFieldInsn(Opcodes.GETSTATIC, "net/minecraft/CrashReportCategory", "RECORDED", "Ljava/util/List;");
        add.visitTypeInsn(Opcodes.NEW, "java/lang/StringBuilder");
        add.visitInsn(Opcodes.DUP);
        add.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/StringBuilder", "<init>", "()V", false);
        add.visitVarInsn(Opcodes.ALOAD, 1);
        add.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append",
                "(Ljava/lang/String;)Ljava/lang/StringBuilder;", false);
        add.visitLdcInsn("=");
        add.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append",
                "(Ljava/lang/String;)Ljava/lang/StringBuilder;", false);
        add.visitVarInsn(Opcodes.ALOAD, 2);
        add.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append",
                "(Ljava/lang/String;)Ljava/lang/StringBuilder;", false);
        add.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "toString", "()Ljava/lang/String;", false);
        add.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/List", "add", "(Ljava/lang/Object;)Z", true);
        add.visitInsn(Opcodes.POP);
        add.visitInsn(Opcodes.RETURN);
        add.visitMaxs(0, 0);
        add.visitEnd();

        writer.visitEnd();
        return writer.toByteArray();
    }

    /** {@code CrashReport(Throwable, String)} + {@code getCategory()}。 */
    private static byte[] crashReport() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS | ClassWriter.COMPUTE_FRAMES);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "net/minecraft/CrashReport", null, "java/lang/Object", null);
        writer.visitField(Opcodes.ACC_PRIVATE, "category", "Lnet/minecraft/CrashReportCategory;", null, null).visitEnd();

        MethodVisitor ctor = writer.visitMethod(
                Opcodes.ACC_PUBLIC, "<init>", "(Ljava/lang/Throwable;Ljava/lang/String;)V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitTypeInsn(Opcodes.NEW, "net/minecraft/CrashReportCategory");
        ctor.visitInsn(Opcodes.DUP);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "net/minecraft/CrashReportCategory", "<init>", "()V", false);
        ctor.visitFieldInsn(Opcodes.PUTFIELD, "net/minecraft/CrashReport", "category",
                "Lnet/minecraft/CrashReportCategory;");
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(0, 0);
        ctor.visitEnd();

        MethodVisitor get = writer.visitMethod(
                Opcodes.ACC_PUBLIC, "getCategory", "()Lnet/minecraft/CrashReportCategory;", null, null);
        get.visitCode();
        get.visitVarInsn(Opcodes.ALOAD, 0);
        get.visitFieldInsn(Opcodes.GETFIELD, "net/minecraft/CrashReport", "category",
                "Lnet/minecraft/CrashReportCategory;");
        get.visitInsn(Opcodes.ARETURN);
        get.visitMaxs(0, 0);
        get.visitEnd();

        writer.visitEnd();
        return writer.toByteArray();
    }

    /** {@code Minecraft}：静态实例 + {@code getInstance()} +（可选）{@code crash(CrashReport)}。 */
    private static byte[] minecraft(boolean withCrashMethod) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS | ClassWriter.COMPUTE_FRAMES);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "net/minecraft/client/Minecraft", null, "java/lang/Object", null);
        writer.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "INSTANCE", "Ljava/lang/Object;", null, null).visitEnd();
        writer.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "CRASHES", "I", null, null).visitEnd();

        MethodVisitor ctor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(0, 0);
        ctor.visitEnd();

        MethodVisitor getInstance = writer.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "getInstance", "()Ljava/lang/Object;", null, null);
        getInstance.visitCode();
        getInstance.visitFieldInsn(Opcodes.GETSTATIC, "net/minecraft/client/Minecraft", "INSTANCE", "Ljava/lang/Object;");
        getInstance.visitInsn(Opcodes.ARETURN);
        getInstance.visitMaxs(0, 0);
        getInstance.visitEnd();

        if (withCrashMethod) {
            MethodVisitor crash = writer.visitMethod(
                    Opcodes.ACC_PUBLIC, "crash", "(Lnet/minecraft/CrashReport;)V", null, null);
            crash.visitCode();
            crash.visitFieldInsn(Opcodes.GETSTATIC, "net/minecraft/client/Minecraft", "CRASHES", "I");
            crash.visitInsn(Opcodes.ICONST_1);
            crash.visitInsn(Opcodes.IADD);
            crash.visitFieldInsn(Opcodes.PUTSTATIC, "net/minecraft/client/Minecraft", "CRASHES", "I");
            crash.visitInsn(Opcodes.RETURN);
            crash.visitMaxs(0, 0);
            crash.visitEnd();
        }

        writer.visitEnd();
        return writer.toByteArray();
    }
}
