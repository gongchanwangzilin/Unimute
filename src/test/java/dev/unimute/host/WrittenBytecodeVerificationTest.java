package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * 写回校验的两个方向：该放的必须放、该拒的必须拒，且拒绝码与证据都在。
 *
 * <h2>为什么这条用例必须存在</h2>
 *
 * <p>{@code 10f20120} 那次真实第二启动倒在 {@code GAME_MAIN_THREW}：
 * {@code net/minecraft/class_2244#method_30836 @31 aaload}，帧里局部 6 是 {@code [I}。
 * 根因是 {@link IntermediaryNames} 把 {@code int[][]} 改写成了 {@code int[]}（维度少补一层），
 * 于是「原版合法的一层数组元素取用」在改写后变成「对 int 数组做引用取用」。
 *
 * <p>所以这里要钉住两件事，缺一条都说明闸门是假的：
 * <ol>
 *   <li><b>该放的真的放了</b>：真实客户端 jar 里那个类的改写产物通过校验，且它的 {@code [[I} 一次都没被压扁
 *       ——这条同时是根因的回归用例；</li>
 *   <li><b>该拒的真的拒了</b>：把 {@code iaload} 改成 {@code aaload} 的最小夹具被
 *       {@code WRITTEN_BYTECODE_INVALID} 拒掉，证据里有 {@code 类名#方法名}。</li>
 * </ol>
 *
 * <p>夹具与真实输入都在仓外：客户端 jar 默认读
 * {@code D:/Minecraft/meta/versions/1.20.1-47.4.28/1.20.1-47.4.28.jar}，可用环境变量
 * {@code UNIMUTE_MC_CLIENT_JAR} 覆盖；映射读 {@code ~/.capy/work/host-jar/maps/}。
 * 输入缺失时这条用例**显式跳过并说明是缺输入**（{@code Assumptions}，消息带「本机缺输入」前缀），
 * 不判红、也不算通过。判红会让每一轮全量的失败集合里混进一条永远修不掉的项，真正的回归就藏在它后面；
 * 静默跳过则与「验过了」无法区分——所以跳过必须带那句前缀，读报告的人一眼就能把两者分开。
 */
class WrittenBytecodeVerificationTest {

    private static final Path HOME = Path.of(System.getProperty("user.home"));
    private static final Path CLIENT_JAR = clientJar();
    private static final Path TINY = HOME.resolve(".capy/work/host-jar/maps/intermediary/mappings/mappings.tiny");
    /** 真实失败现场的那个类（原版混淆名 {@code cpg}）。 */
    private static final String FAILED_CLASS = "net/minecraft/class_2244";
    private static final String FAILED_METHOD = "method_30836";

    /** 缺输入时显式未验：跳过，并把「缺的是哪一样、去哪儿拿」写进跳过消息。 */
    private static void requireInputs(String firstName, Path firstPath, String secondName, Path secondPath) {
        java.util.List<String> missing = new java.util.ArrayList<>();
        if (!Files.isRegularFile(firstPath)) {
            missing.add(firstName + "=" + firstPath);
        }
        if (!Files.isRegularFile(secondPath)) {
            missing.add(secondName + "=" + secondPath);
        }
        org.junit.jupiter.api.Assumptions.assumeTrue(
                missing.isEmpty(), "本机缺输入：" + missing + "（真实字节校验在缺输入时不判红、也不算通过）");
    }

    @Test
    void realRewriteIsAcceptedAndKeepsArrayDimensions() throws IOException {
        requireInputs("客户端 jar", CLIENT_JAR, "intermediary 映射", TINY);
        IntermediaryNames names = IntermediaryNames.load(TINY, CLIENT_JAR);
        RemappedGameClasses game = RemappedGameClasses.prepare(readClasses(CLIENT_JAR), names, java.util.List.of());

        byte[] rewritten = game.bytes(FAILED_CLASS);
        assertTrue(rewritten != null, "改写路径没有给出 " + FAILED_CLASS + " 的字节");

        // 根因回归：三维以下的多维数组必须原样保留维度，{@code int[][]} 不许被压成 {@code int[]}。
        String descriptor = methodDescriptor(rewritten, FAILED_METHOD);
        assertEquals("(Lnet/minecraft/class_1299;Lnet/minecraft/class_1941;Lnet/minecraft/class_2338;[[IZ)"
                + "Ljava/util/Optional;", descriptor,
                "改写后的描述符丢了数组维度，帧里的 [[I 与指令就对不上了");

        // 闸门这一侧：真实改写产物必须被放行（不抛 = 放行）。
        WrittenBytecodeVerification.requireValid(FAILED_CLASS.replace('/', '.'), rewritten);
    }

    @Test
    void validMultiDimensionalArrayLoadIsAccepted() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "fixture/GoodArrayLoad", null, "java/lang/Object", null);
        MethodVisitor method = writer.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "pick", "([[I)I", null, null);
        method.visitCode();
        method.visitVarInsn(Opcodes.ALOAD, 0);
        method.visitInsn(Opcodes.ICONST_0);
        method.visitInsn(Opcodes.AALOAD);
        method.visitInsn(Opcodes.ICONST_1);
        method.visitInsn(Opcodes.IALOAD);
        method.visitInsn(Opcodes.IRETURN);
        method.visitMaxs(0, 0);
        method.visitEnd();
        writer.visitEnd();

        WrittenBytecodeVerification.requireValid("fixture.GoodArrayLoad", writer.toByteArray());
    }

    @Test
    void arrayElementOpcodeMismatchIsRejectedWithCodeAndLocation() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "fixture/BadArrayLoad", null, "java/lang/Object", null);
        MethodVisitor method = writer.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "pick", "([I)I", null, null);
        method.visitCode();
        method.visitVarInsn(Opcodes.ALOAD, 0);
        method.visitInsn(Opcodes.ICONST_0);
        // 夹具：这里本该是 iaload（int 数组取元素），故意写成 aaload（引用数组取元素）。
        method.visitInsn(Opcodes.AALOAD);
        method.visitInsn(Opcodes.IRETURN);
        method.visitMaxs(0, 0);
        method.visitEnd();
        writer.visitEnd();

        WrittenBytecodeVerification.WrittenBytecodeInvalid rejected = assertThrows(
                WrittenBytecodeVerification.WrittenBytecodeInvalid.class,
                () -> WrittenBytecodeVerification.requireValid("fixture.BadArrayLoad", writer.toByteArray()));

        assertEquals(HostFailure.WRITTEN_BYTECODE_INVALID, rejected.code(), "拒绝码必须是登记的那个常量");
        String detail = rejected.detail();
        assertTrue(detail.contains("fixture/BadArrayLoad#pick"), "证据里必须有 类名#方法名：" + detail);
        assertTrue(detail.contains("aaload"), "证据里必须点名失败的指令：" + detail);
        assertTrue(detail.contains("[I"), "证据里必须写出实际的数组类型：" + detail);
        assertFalse(detail.contains("GoodArrayLoad"), "证据不许串到别的类：" + detail);
    }

    private static Path clientJar() {
        String override = System.getenv("UNIMUTE_MC_CLIENT_JAR");
        return override == null || override.isBlank()
                ? Path.of("D:/Minecraft/meta/versions/1.20.1-47.4.28/1.20.1-47.4.28.jar")
                : Path.of(override);
    }

    private static Map<String, byte[]> readClasses(Path jar) throws IOException {
        Map<String, byte[]> classes = new HashMap<>();
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (!name.endsWith(".class") || name.startsWith("META-INF/")) {
                    continue;
                }
                try (InputStream in = zip.getInputStream(entry)) {
                    classes.put(name.substring(0, name.length() - ".class".length()), in.readAllBytes());
                }
            }
        }
        return classes;
    }

    /** 读出某个方法改写后的描述符（按名字取第一条匹配）。 */
    private static String methodDescriptor(byte[] bytecode, String methodName) {
        String[][] found = new String[1][];
        new ClassReader(bytecode).accept(new org.objectweb.asm.ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(
                    int access, String name, String descriptor, String signature, String[] exceptions) {
                if (name.equals(methodName) && found[0] == null) {
                    found[0] = new String[] {descriptor};
                }
                return null;
            }
        }, ClassReader.SKIP_CODE | ClassReader.SKIP_FRAMES | ClassReader.SKIP_DEBUG);
        assertTrue(found[0] != null, "改写产物里没有 " + methodName);
        assertEquals(Type.METHOD, Type.getMethodType(found[0][0]).getSort());
        return found[0][0];
    }
}
