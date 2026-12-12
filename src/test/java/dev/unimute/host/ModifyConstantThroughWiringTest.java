package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.inject.InjectionEngine;
import dev.unimute.ir.UmIr;
import java.io.IOException;
import java.lang.reflect.Method;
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
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * 转换期把 {@code @ModifyConstant} 记成 {@code MIXIN_INJECTOR_UNSUPPORTED} 缺口，而注入层其实会把它落地 ——
 * 本用例把这条「记账与实做分离」钉在**产品入口** {@link InjectionWiring#apply} 上。
 *
 * <p>为什么需要这条用例：{@code GapLedger} 的缺口行会让这件制品按「我方债」计入通过率分母，
 * 若同一处注入在运行期其实 {@code APPLIED}，账上说的（没承载）与实做的（改了字节）就是两件事，
 * 而报表只看得见前者。判「要不要退这笔账」的前提是先把后者量出来，不能靠读代码推。
 *
 * <p>夹具刻意做成「IR 一条注入都不携带」（{@code MixinClass#injections()} 为空）——这正是转换期
 * 记了缺口之后的形态：类还在 UMIR 里、注入声明不在。若引擎仍能 APPLIED，说明这条注入的落地
 * 从来不依赖 IR 的注入清单，缺口的唯一作用就是把这件制品从 PASS 挪进 PARTIAL。
 *
 * <p>「真的改了字节」不停留在台账上：改写后的宿主类被真定义、真调用，返回值必须是
 * 原常量被处理器结果替换后的结果（{@code 1 + 41} → {@code 1 + 82}）。
 */
class ModifyConstantThroughWiringTest {

    private static final String HOST_INTERNAL = "net/example/ConstantHost";
    private static final String HOST = "net.example.ConstantHost";
    private static final String MIXIN_INTERNAL = "com/example/mixin/ConstantMixin";
    private static final String MIXIN = "com.example.mixin.ConstantMixin";

    @Test
    void constantInjectionWithoutAnyIrEntryStillLandsOnTheProductPath(@TempDir Path directory) throws Exception {
        Path hostJar = jar(directory.resolve("host.jar"), Map.of(HOST_INTERNAL + ".class", hostClass()));
        Path modJar = jar(directory.resolve("probemod.jar"), Map.of(
                "fabric.mod.json", "{\"schemaVersion\":1,\"id\":\"probemod\",\"version\":\"1.0.0\"}"
                        .getBytes(StandardCharsets.UTF_8),
                MIXIN_INTERNAL + ".class", mixinClass()));

        // 转换期记了缺口之后的形态：Mixin 类在、注入清单空。
        UmIr.MixinClass mixin = new UmIr.MixinClass(
                MIXIN,
                MIXIN_INTERNAL + ".class",
                List.of(),
                new UmIr.Origin("FABRIC", "probemod.mixins.json", "/mixins/0"));
        UmIr.Mod mod = new UmIr.Mod(
                UmIr.VERSION,
                "FABRIC",
                UmIr.Side.BOTH,
                new UmIr.Artifact("probemod.jar", "0".repeat(63) + "3", 1024L),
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

        List<InjectionEngine.LedgerEntry> own = applied.ledger().stream()
                .filter(entry -> MIXIN.equals(entry.mixinClass()))
                .toList();
        assertEquals(1, own.size(), "这条 mixin 只声明了一条注入，台账里只该有它自己那一行: " + applied.ledgerLines());
        assertEquals(
                InjectionEngine.Status.APPLIED,
                own.get(0).status(),
                "IR 不携带这条注入时，引擎仍然从字节里扫到并落地（这就是账与实做不一致的证据）: " + applied.ledgerLines());
        assertEquals("MODIFY_CONSTANT", own.get(0).kind(), own.get(0).site());

        byte[] transformed = applied.transformedClasses().get(HOST_INTERNAL);
        assertNotNull(transformed, "没有改写后的宿主字节，台账是 " + applied.ledgerLines());
        assertTrue(
                calls(transformed).stream().anyMatch(text -> text.contains(".doubleIt(I)I")),
                "落点处必须真的换成处理器调用：" + calls(transformed));

        Object host = instantiate(transformed);
        Method compute = host.getClass().getMethod("compute", int.class);
        assertEquals(83, compute.invoke(host, 1), "常量 41 被换成 82，方法返回值必须是 1 + 82");
    }

    private static List<String> calls(byte[] classBytes) {
        ClassNode node = new ClassNode();
        new ClassReader(classBytes).accept(node, 0);
        List<String> text = new ArrayList<>();
        for (MethodNode method : node.methods) {
            for (AbstractInsnNode insn : method.instructions) {
                if (insn instanceof MethodInsnNode call) {
                    text.add("call " + call.owner + "." + call.name + call.desc);
                }
            }
        }
        return text;
    }

    /** 用改写后的字节定义宿主类：变换算完就丢的形态在台账上是绿的，在运行期等于没做。 */
    private static Object instantiate(byte[] classBytes) throws Exception {
        ClassLoader loader = new ClassLoader(ModifyConstantThroughWiringTest.class.getClassLoader()) {
            @Override
            protected Class<?> findClass(String name) throws ClassNotFoundException {
                if (!name.equals(HOST)) {
                    throw new ClassNotFoundException(name);
                }
                return defineClass(name, classBytes, 0, classBytes.length);
            }
        };
        return loader.loadClass(HOST).getDeclaredConstructor().newInstance();
    }

    private static Path jar(Path path, Map<String, byte[]> entries) throws IOException {
        Files.createDirectories(path.getParent());
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(path))) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                out.putNextEntry(new ZipEntry(entry.getKey()));
                out.write(entry.getValue());
                out.closeEntry();
            }
        }
        return path;
    }

    /** 宿主类：{@code compute(int x)} 返回 {@code x + 41}，常量 41 是注入落点。 */
    private static byte[] hostClass() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, HOST_INTERNAL, null, "java/lang/Object", null);
        MethodVisitor init = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(0, 0);
        init.visitEnd();
        MethodVisitor body = writer.visitMethod(Opcodes.ACC_PUBLIC, "compute", "(I)I", null, null);
        body.visitCode();
        body.visitVarInsn(Opcodes.ILOAD, 1);
        body.visitIntInsn(Opcodes.BIPUSH, 41);
        body.visitInsn(Opcodes.IADD);
        body.visitInsn(Opcodes.IRETURN);
        body.visitMaxs(0, 0);
        body.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** {@code @Mixin(targets = ConstantHost)} + {@code @ModifyConstant(method = "compute(I)I", require = 1)}。 */
    private static byte[] mixinClass() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, MIXIN_INTERNAL, null, "java/lang/Object", null);
        AnnotationVisitor mixin = writer.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", false);
        mixin.visit("targets", Type.getObjectType(HOST_INTERNAL).getDescriptor());
        mixin.visitEnd();
        MethodVisitor handler = writer.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "doubleIt", "(I)I", null, null);
        AnnotationVisitor modify = handler.visitAnnotation(
                "Lorg/spongepowered/asm/mixin/injection/ModifyConstant;", false);
        AnnotationVisitor methods = modify.visitArray("method");
        methods.visit(null, "compute(I)I");
        methods.visitEnd();
        modify.visit("require", 1);
        modify.visitEnd();
        handler.visitCode();
        handler.visitVarInsn(Opcodes.ILOAD, 0);
        handler.visitInsn(Opcodes.ICONST_2);
        handler.visitInsn(Opcodes.IMUL);
        handler.visitInsn(Opcodes.IRETURN);
        handler.visitMaxs(0, 0);
        handler.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
