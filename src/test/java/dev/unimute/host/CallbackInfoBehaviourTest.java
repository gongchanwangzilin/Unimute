package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 垫片 {@code CallbackInfo} 的<b>行为</b>证据：这些断言不检查「类在不在、成员在不在」，而是让模组形态的
 * 字节码在注入点真的调用 {@code ci.cancel()}，再看目标方法是否提前返回、副作用是否没有发生。
 *
 * <p>为什么必须从字节码调用而不是从测试源码直接调用：上游包名前缀目录下的垫片只由模组字节码经反射/注入
 * 消费，仓内直接调用它是缺陷（等于宿主替模组做决定）。测试若直接 {@code new CallbackInfo(...).cancel()}，
 * 证明的是「Java 能调这个方法」，而不是「模组字节码在注入点调它时，控制流真的被取消」。
 *
 * <p>注入点字节码这里由夹具<b>手写</b>，形态与 L4 变换产出的完全一致：注入点前构造 {@code CallbackInfo}，
 * 调用处理器（此处内联成一个 {@code cancel()}），注入点后读 {@code isCancelled()} 决定是否提前返回。
 * 因此这组用例证明的是<b>垫片语义</b>，不证明 L4 的变换；后者要等变换链真的 defineClass 之后再单独取证。
 */
class CallbackInfoBehaviourTest {

    private static final String TARGET = "com.example.hook.HookTarget";
    private static final String TARGET_ENTRY = "com/example/hook/HookTarget.class";

    /** 模组在注入点调 cancel()：目标方法必须提前返回，return 之后的副作用一次都不许发生。 */
    @Test
    void cancelStopsTheTargetMethodBeforeItsRemainingBody(@TempDir Path directory) throws Exception {
        Captured captured = run(directory, hookClass(true, true));

        assertEquals("BEFORE", captured.out().strip(), "cancel() 之后目标方法必须提前返回：AFTER 不该被执行");
        assertNull(captured.thrown(), "可取消的注入点调 cancel() 不是异常路径");
    }

    /** cancellable=false 时同一份模组字节码必须拿到上游那个具体异常类型，而不是静默什么都不发生。 */
    @Test
    void cancelWithoutCancellableThrowsTheUpstreamExceptionType(@TempDir Path directory) throws Exception {
        Captured captured = run(directory, hookClass(false, false));

        Throwable thrown = captured.thrown();
        assertFalse(thrown == null, "不可取消的注入点上调 cancel() 必须抛，不许静默");
        Throwable cause = thrown instanceof InvocationTargetException invoke ? invoke.getCause() : thrown;
        // 上游事实：CancellationException extends RuntimeException（不是 IllegalStateException）。
        // 我们垫片与上游一致；这条断言原先写反了，方向钉在两个方向上：既要是 RuntimeException，
        // 又不许是 IllegalStateException——只断前者会被一个「顺手也继承 IllegalStateException」的实现蒙过去，
        // 而模组 catch (IllegalStateException) 时行为就变了。
        assertInstanceOf(RuntimeException.class, cause,
                "上游把 CancellationException 定义成 RuntimeException 的子类：模组可能 catch 父类");
        assertFalse(cause instanceof IllegalStateException,
                "不许把它实现成 IllegalStateException 的子类：模组按上游语义 catch 父类，多继承一层就换分支");
        assertEquals(
                "org.spongepowered.asm.mixin.injection.callback.CancellationException",
                cause.getClass().getName(),
                "必须是这个名字的具体类型：模组 catch (CancellationException) 时兄弟分支抓不到");
        assertEquals("BEFORE", captured.out().strip(), "抛异常也要停在 cancel() 那一行，AFTER 不该被执行");
    }

    /** 没设置过返回值时读原始类型：给零值，不抛——真实语料的用法是「读当前值再决定」。 */
    @Test
    void readingAnUnsetReturnValueYieldsTheZeroValue(@TempDir Path directory) throws Exception {
        Captured captured = run(directory, returnValueReaderClass("getReturnValueI", "()I"));

        assertNull(captured.thrown());
        assertEquals("0", captured.out().strip(), "未设置返回值时原始类型取值必须是零值");
    }

    // ---------------------------------------------------------------- fixtures

    private record Captured(String out, Throwable thrown) {}

    private static Captured run(Path directory, byte[] target) throws Exception {
        Path jar = jar(directory, Map.of(TARGET_ENTRY, target));
        PrintStream original = System.out;
        ByteArrayOutputStream sink = new ByteArrayOutputStream();
        try (ModClassLoader loader = ModClassLoader.open("callbackfixture", jar, CallbackInfoBehaviourTest.class.getClassLoader());
                PrintStream capture = new PrintStream(sink, true, StandardCharsets.UTF_8)) {
            System.setOut(capture);
            Throwable thrown = null;
            try {
                Class<?> loaded = loader.load(TARGET);
                Method run = loaded.getMethod("run", boolean.class);
                run.invoke(loaded.getDeclaredConstructor().newInstance(), true);
            } catch (Throwable failed) {
                thrown = failed;
            } finally {
                System.setOut(original);
            }
            return new Captured(sink.toString(StandardCharsets.UTF_8), thrown);
        }
    }

    private static Path jar(Path directory, Map<String, byte[]> entries) throws IOException {
        Path jar = directory.resolve("callbackfixture.jar");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(jar))) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                out.putNextEntry(new ZipEntry(entry.getKey()));
                out.write(entry.getValue());
                out.closeEntry();
            }
        }
        return jar;
    }

    /**
     * 注入点的回调形态：{@code CallbackInfo ci = new CallbackInfo("run", cancellable); ci.cancel();
     * if (ci.isCancelled()) return;} 之后才是方法原来的方法体。
     *
     * @param cancellable  构造 CallbackInfo 时声明的可取消性
     * @param guardAfterCall 是否在 cancel 之后读 isCancelled()（不可取消时根本走不到这里，因为 cancel 会抛）
     */
    private static byte[] hookClass(boolean cancellable, boolean guardAfterCall) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        writer.visit(
                Opcodes.V17,
                Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                TARGET.replace('.', '/'),
                null,
                "java/lang/Object",
                null);

        MethodVisitor init = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(0, 0);
        init.visitEnd();

        MethodVisitor body = writer.visitMethod(Opcodes.ACC_PUBLIC, "run", "(Z)V", null, null);
        body.visitCode();
        println(body, "BEFORE");
        body.visitTypeInsn(Opcodes.NEW, "org/spongepowered/asm/mixin/injection/callback/CallbackInfo");
        body.visitInsn(Opcodes.DUP);
        body.visitLdcInsn("run");
        body.visitInsn(cancellable ? Opcodes.ICONST_1 : Opcodes.ICONST_0);
        body.visitMethodInsn(
                Opcodes.INVOKESPECIAL,
                "org/spongepowered/asm/mixin/injection/callback/CallbackInfo",
                "<init>",
                "(Ljava/lang/String;Z)V",
                false);
        body.visitVarInsn(Opcodes.ASTORE, 2);
        body.visitVarInsn(Opcodes.ALOAD, 2);
        body.visitMethodInsn(
                Opcodes.INVOKEVIRTUAL,
                "org/spongepowered/asm/mixin/injection/callback/CallbackInfo",
                "cancel",
                "()V",
                false);
        if (guardAfterCall) {
            body.visitVarInsn(Opcodes.ALOAD, 2);
            body.visitMethodInsn(
                    Opcodes.INVOKEVIRTUAL,
                    "org/spongepowered/asm/mixin/injection/callback/CallbackInfo",
                    "isCancelled",
                    "()Z",
                    false);
            var after = new org.objectweb.asm.Label();
            body.visitJumpInsn(Opcodes.IFEQ, after);
            body.visitInsn(Opcodes.RETURN);
            body.visitLabel(after);
        }
        println(body, "AFTER");
        body.visitInsn(Opcodes.RETURN);
        body.visitMaxs(0, 0);
        body.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /**
     * 模组读未设置的返回值：{@code new CallbackInfoReturnable("run", true).getReturnValueI()} 之后打印结果。
     * 方法名与描述符参数化，便于将来给 getReturnValue()（引用类型）等成员补同样的证据。
     */
    private static byte[] returnValueReaderClass(String getter, String getterDescriptor) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        writer.visit(
                Opcodes.V17,
                Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                TARGET.replace('.', '/'),
                null,
                "java/lang/Object",
                null);

        MethodVisitor init = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(0, 0);
        init.visitEnd();

        MethodVisitor body = writer.visitMethod(Opcodes.ACC_PUBLIC, "run", "(Z)V", null, null);
        body.visitCode();
        body.visitTypeInsn(Opcodes.NEW, "org/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable");
        body.visitInsn(Opcodes.DUP);
        body.visitLdcInsn("run");
        body.visitInsn(Opcodes.ICONST_1);
        body.visitMethodInsn(
                Opcodes.INVOKESPECIAL,
                "org/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable",
                "<init>",
                "(Ljava/lang/String;Z)V",
                false);
        body.visitVarInsn(Opcodes.ASTORE, 2);
        body.visitVarInsn(Opcodes.ALOAD, 2);
        body.visitMethodInsn(
                Opcodes.INVOKEVIRTUAL,
                "org/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable",
                getter,
                getterDescriptor,
                false);
        body.visitVarInsn(Opcodes.ISTORE, 3);
        body.visitFieldInsn(Opcodes.GETSTATIC, "java/lang/System", "out", "Ljava/io/PrintStream;");
        body.visitVarInsn(Opcodes.ILOAD, 3);
        body.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/io/PrintStream", "println", "(I)V", false);
        body.visitInsn(Opcodes.RETURN);
        body.visitMaxs(0, 0);
        body.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static void println(MethodVisitor body, String text) {
        body.visitFieldInsn(Opcodes.GETSTATIC, "java/lang/System", "out", "Ljava/io/PrintStream;");
        body.visitLdcInsn(text);
        body.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/io/PrintStream", "println", "(Ljava/lang/String;)V", false);
    }
}
