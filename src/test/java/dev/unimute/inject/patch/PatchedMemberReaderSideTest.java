package dev.unimute.inject.patch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;

/**
 * 「补上去了」必须由<b>读者一侧</b>证明：把补过的原版字节交给 JVM 定义，再从反射里看见那个成员。
 *
 * <p>为什么不能只报 {@link ClassPatchAppender.Result} 里的计数：今天已经踩过三次同一个坑
 * （AT 加宽 {@code widened=264} 而引用方 {@code InnerClasses} 一格没变、选择器裸名「已承载」而计划里没有、
 * AT 资产 {@code widened=0} 被当成正常）。写入方自己的统计不能证明读的人看到了变化。
 *
 * <p>这里用真实原版字节（{@code libs/minecraft-1.20.1-intermediary.jar} 里的
 * {@code PlayerDataStorage}），来源类由一个最小的 donor 字节充当，体是
 * {@code return this.field_144}——{@code field_144} 是 {@code java.io.File} 类型的私有字段，
 * 与 Forge 那条 {@code getPlayerDataFolder()} 的语义一致，是四处里唯一不需要再猜上游实现的。
 */
class PatchedMemberReaderSideTest {

    private static final String VANILLA_JAR = "libs/minecraft-1.20.1-intermediary.jar";
    private static final String TARGET = "net/minecraft/class_29";
    private static final String DONOR = "dev/unimute/patch/donor/PlayerDataStoragePatchDonor";
    private static final String FOLDER = "getPlayerDataFolder";
    private static final String FOLDER_DESC = "()Ljava/io/File;";
    private static final String PLAYER_DIR = "field_144";

    @Test
    void patchedVanillaClassExposesTheMemberToTheJvm() throws Exception {
        byte[] vanilla = vanillaBytes();
        assertFalse(read(vanilla).methods.stream().anyMatch(m -> m.name.equals(FOLDER) && m.desc.equals(FOLDER_DESC)),
                "前置：原版字节里本来没有这个成员，否则整条用例证明的是别的东西");

        List<ClassPatchAppender.Member> members =
                ForgeVanillaPatchTable.membersOf(TARGET).stream()
                        .filter(member -> member.name().equals(FOLDER))
                        .toList();
        assertEquals(1, members.size(), "表里必须给这个目标类声明一条 getPlayerDataFolder");

        ClassPatchAppender.Result result =
                ClassPatchAppender.apply(vanilla, donorBytes(), members);
        assertTrue(result.applied(), "补丁没落上：" + result.code() + " " + result.detail());

        Class<?> defined = define(result.bytes());
        Method found = null;
        for (Method method : defined.getDeclaredMethods()) {
            if (method.getName().equals(FOLDER) && method.getParameterCount() == 0) {
                found = method;
            }
        }
        assertTrue(found != null, "JVM 定义出来的类里没有 " + FOLDER
                + "：写入方说落了，读者看不见，等于没落");
        assertEquals("java.io.File", found.getReturnType().getName(), "反射读到的返回类型必须是 java.io.File");
        assertFalse(java.lang.reflect.Modifier.isStatic(found.getModifiers()), "这是实例成员，不是静态成员");
    }

    @Test
    void patchingTwiceIsIdempotentNotDuplicating() throws Exception {
        byte[] vanilla = vanillaBytes();
        int before = read(vanilla).methods.size();
        List<ClassPatchAppender.Member> members =
                ForgeVanillaPatchTable.membersOf(TARGET).stream()
                        .filter(member -> member.name().equals(FOLDER))
                        .toList();

        byte[] once = ClassPatchAppender.apply(vanilla, donorBytes(), members).bytes();
        assertEquals(before + 1, read(once).methods.size(), "补过之后的方法数只能比原版多这一条");

        ClassPatchAppender.Result twice = ClassPatchAppender.apply(once, donorBytes(), members);
        assertTrue(twice.skipped(), "第二次必须判成「已经是补丁后的形态」，再追加一份就是 ClassFormatError");
        assertEquals(before + 1, read(once).methods.size(), "跳过不能改动已经补好的字节");
    }

    @Test
    void donorWithoutTheMemberIsRefusedWithACode() throws Exception {
        ClassPatchAppender.Result result = ClassPatchAppender.apply(vanillaBytes(), emptyDonorBytes(),
                ForgeVanillaPatchTable.membersOf(TARGET));
        assertFalse(result.applied(), "来源类没有这个成员时必须拒绝");
        assertFalse(result.code().isBlank(), "拒绝必须带码，否则报表里这一条会落进「其它」栏");
    }

    private byte[] vanillaBytes() throws IOException {
        try (ZipFile jar = new ZipFile(VANILLA_JAR)) {
            ZipEntry entry = jar.getEntry(TARGET + ".class");
            if (entry == null) {
                throw new AssertionError("原版 jar 里没有 " + TARGET);
            }
            try (InputStream stream = jar.getInputStream(entry)) {
                return stream.readAllBytes();
            }
        }
    }

    /**
     * 来源类：只有一个 {@code getPlayerDataFolder()Ljava/io/File;}，体为 {@code return this.field_144}。
     *
     * <p>体里引用的是<b>来源类自己</b>的 {@code field_144}——{@link ClassPatchAppender} 的 rebase 会把它改到
     * 目标类上，这正是「搬过去之后得能在原版类里跑」的关键一步，也是这条用例顺带证明的东西。
     */
    private static byte[] donorBytes() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, DONOR, null, "java/lang/Object", null);
        MethodVisitor method = writer.visitMethod(Opcodes.ACC_PUBLIC, FOLDER, FOLDER_DESC, null, null);
        method.visitCode();
        method.visitVarInsn(Opcodes.ALOAD, 0);
        method.visitFieldInsn(Opcodes.GETFIELD, DONOR, PLAYER_DIR, "Ljava/io/File;");
        method.visitInsn(Opcodes.ARETURN);
        method.visitMaxs(0, 0);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] emptyDonorBytes() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, DONOR, null, "java/lang/Object", null);
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static ClassNode read(byte[] bytes) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);
        return node;
    }

    /**
     * 真正让 JVM 读这份字节：定义成功即过了校验器，「读者一侧」从这里开始成立。
     *
     * <p>父加载器挂的是原版 jar 本身——反射 {@code getDeclaredMethods()} 会解析形参类型
     * （{@code class_1657} 这类），只给一个空加载器会以 {@code NoClassDefFoundError} 结束，
     * 那证明不了「读者看得见成员」，只证明「读者连类都拼不出来」。
     */
    private static Class<?> define(byte[] bytes) throws IOException {
        java.net.URL jar = java.nio.file.Path.of(VANILLA_JAR).toUri().toURL();
        try (java.net.URLClassLoader parent =
                new java.net.URLClassLoader(new java.net.URL[] {jar}, null)) {
            return new java.net.URLClassLoader(new java.net.URL[] {jar}, parent) {
                Class<?> defineIt(byte[] data) {
                    return defineClass(null, data, 0, data.length);
                }
            }.defineIt(bytes);
        }
    }
}
