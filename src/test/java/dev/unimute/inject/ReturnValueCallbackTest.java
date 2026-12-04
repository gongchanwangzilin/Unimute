package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * {@code @At("RETURN")} 落点必须按**被注入方法的真实返回类型**造回调，并把**原返回值**压进去。
 *
 * <p>第五轮崩溃的根因就在这里：{@code emitWithCallbackInfo} 无条件用 {@code CallbackInfoReturnable(String, Z)}
 * 造回调，从不把原返回值压进去，于是两个独立的 {@code @At("RETURN")} 站点读到的都是 {@code null}
 * （{@code pack-stack merged=0 reason=discoverAvailable 返回 null} 与 {@code PackMount.reorder} 的 NPE）。
 *
 * <p>夹具用 ASM 直接合成（宿主 + Mixin 类各一份），不走测试侧的注解影子：影子里的 {@code @Inject}
 * 只有 {@code method}/{@code at} 两个元素，写不出 {@code cancellable}；而引擎是按描述符从字节里读注解的，
 * 合成字节与真实制品形态一致。
 *
 * <p>每条用例都断「注入后方法**真的返回了被替换的值**」，以及「回调里读到的原值等于真实返回值」——
 * 只看不抛异常证明不了任何一件事。
 */
class ReturnValueCallbackTest {

    private static final String HOST = "dev.unimute.inject.fixture.RetHost";
    private static final String MIXINS = "dev.unimute.inject.fixture.RetMixins";
    private static final String HOST_INTERNAL = HOST.replace('.', '/');
    private static final String MIXINS_INTERNAL = MIXINS.replace('.', '/');

    private static final String INJECT = "Lorg/spongepowered/asm/mixin/injection/Inject;";
    private static final String AT = "Lorg/spongepowered/asm/mixin/injection/At;";
    private static final String MIXIN = "Lorg/spongepowered/asm/mixin/Mixin;";
    private static final String CIR = "Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable;";
    private static final String CI = "Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;";
    private static final String BOXED_BOOLEAN = "(Z)Ljava/lang/Boolean;";

    /** 宿主：返回值都是可校验的具体值。 */
    private static byte[] host() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, HOST_INTERNAL, null, "java/lang/Object", null);
        method(writer, "flag", "()Z", visitor -> {
            visitor.visitInsn(Opcodes.ICONST_1);
            visitor.visitInsn(Opcodes.IRETURN);
        });
        method(writer, "big", "()J", visitor -> {
            visitor.visitLdcInsn(Long.valueOf(1234567890123L));
            visitor.visitInsn(Opcodes.LRETURN);
        });
        method(writer, "ratio", "()D", visitor -> {
            visitor.visitLdcInsn(Double.valueOf(2.5D));
            visitor.visitInsn(Opcodes.DRETURN);
        });
        method(writer, "label", "()Ljava/lang/String;", visitor -> {
            visitor.visitLdcInsn("original");
            visitor.visitInsn(Opcodes.ARETURN);
        });
        method(writer, "forbidden", "()Z", visitor -> {
            visitor.visitInsn(Opcodes.ICONST_1);
            visitor.visitInsn(Opcodes.IRETURN);
        });
        method(writer, "nothing", "()V", visitor -> visitor.visitInsn(Opcodes.RETURN));
        writer.visitEnd();
        return writer.toByteArray();
    }

    /**
     * 宿主 + 回调类字节。改写后的字节要过校验器，而校验器的类表就是这张 map：少了
     * {@code CallbackInfo(Returnable)} 它会判「类型取不到」从而拒绝整次改写
     * （{@code INJECTION_OUTPUT_UNVERIFIABLE_TYPE_ABSENT}）——那是**我们没喂类表**，不是改写写坏。
     */
    private static Map<String, byte[]> hostsWithCallbacks() throws IOException {
        Map<String, byte[]> hosts = new TreeMap<>();
        hosts.put(HOST_INTERNAL, host());
        for (String name : List.of(
                "org/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable",
                "org/spongepowered/asm/mixin/injection/callback/CallbackInfo")) {
            byte[] bytes = bytesOf(name);
            if (bytes != null) {
                hosts.put(name, bytes);
            }
        }
        return hosts;
    }

    private static byte[] bytesOf(String internalName) throws IOException {
        try (InputStream stream = ReturnValueCallbackTest.class.getResourceAsStream("/" + internalName + ".class")) {
            return stream == null ? null : stream.readAllBytes();
        }
    }

    private static void method(ClassWriter writer, String name, String descriptor, Body body) {
        MethodVisitor visitor =
                writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, name, descriptor, null, null);
        visitor.visitCode();
        body.write(visitor);
        visitor.visitMaxs(2, 0);
        visitor.visitEnd();
    }

    /**
     * Mixin：五个 {@code @At("RETURN")} 处理器，各自把「回调里读到的原值」写进自己的静态字段，
     * 再尝试替换返回值；{@code forbidden} 那条不声明 {@code cancellable}，{@code setReturnValue} 必须抛。
     */
    private static byte[] mixins() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, MIXINS_INTERNAL, null, "java/lang/Object", null);
        writer.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "seenFlag", "Z", null, null).visitEnd();
        writer.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "seenLong", "J", null, null).visitEnd();
        writer.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "seenDouble", "D", null, null).visitEnd();
        writer.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "seenLabel", "Ljava/lang/String;", null, null)
                .visitEnd();
        writer.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "voidSawCallbackInfo", "Z", null, null).visitEnd();
        AnnotationVisitor mixin = writer.visitAnnotation(MIXIN, true);
        AnnotationVisitor targets = mixin.visitArray("value");
        targets.visit(null, Type.getObjectType(HOST_INTERNAL));
        targets.visitEnd();
        mixin.visitEnd();

        handler(writer, "onFlag", "flag()Z", true, body -> {
            body.visitVarInsn(Opcodes.ALOAD, 0);
            body.visitMethodInsn(Opcodes.INVOKEVIRTUAL, CIR, "getReturnValueZ", "()Z", false);
            body.visitFieldInsn(Opcodes.PUTSTATIC, MIXINS_INTERNAL, "seenFlag", "Z");
            body.visitVarInsn(Opcodes.ALOAD, 0);
            body.visitInsn(Opcodes.ICONST_0);
            body.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Boolean", "valueOf", BOXED_BOOLEAN, false);
            body.visitMethodInsn(Opcodes.INVOKEVIRTUAL, CIR, "setReturnValue", "(Ljava/lang/Object;)V", false);
        });
        handler(writer, "onBig", "big()J", true, body -> {
            body.visitVarInsn(Opcodes.ALOAD, 0);
            body.visitMethodInsn(Opcodes.INVOKEVIRTUAL, CIR, "getReturnValueJ", "()J", false);
            body.visitFieldInsn(Opcodes.PUTSTATIC, MIXINS_INTERNAL, "seenLong", "J");
            body.visitVarInsn(Opcodes.ALOAD, 0);
            body.visitLdcInsn(Long.valueOf(7L));
            body.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Long", "valueOf", "(J)Ljava/lang/Long;", false);
            body.visitMethodInsn(Opcodes.INVOKEVIRTUAL, CIR, "setReturnValue", "(Ljava/lang/Object;)V", false);
        });
        handler(writer, "onRatio", "ratio()D", true, body -> {
            body.visitVarInsn(Opcodes.ALOAD, 0);
            body.visitMethodInsn(Opcodes.INVOKEVIRTUAL, CIR, "getReturnValueD", "()D", false);
            body.visitFieldInsn(Opcodes.PUTSTATIC, MIXINS_INTERNAL, "seenDouble", "D");
            body.visitVarInsn(Opcodes.ALOAD, 0);
            body.visitLdcInsn(Double.valueOf(9.5D));
            body.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Double", "valueOf", "(D)Ljava/lang/Double;", false);
            body.visitMethodInsn(Opcodes.INVOKEVIRTUAL, CIR, "setReturnValue", "(Ljava/lang/Object;)V", false);
        });
        handler(writer, "onLabel", "label()Ljava/lang/String;", true, body -> {
            body.visitVarInsn(Opcodes.ALOAD, 0);
            body.visitMethodInsn(Opcodes.INVOKEVIRTUAL, CIR, "getReturnValue", "()Ljava/lang/Object;", false);
            body.visitTypeInsn(Opcodes.CHECKCAST, "java/lang/String");
            body.visitFieldInsn(Opcodes.PUTSTATIC, MIXINS_INTERNAL, "seenLabel", "Ljava/lang/String;");
            body.visitVarInsn(Opcodes.ALOAD, 0);
            body.visitLdcInsn("replaced");
            body.visitMethodInsn(Opcodes.INVOKEVIRTUAL, CIR, "setReturnValue", "(Ljava/lang/Object;)V", false);
        });
        handler(writer, "onForbidden", "forbidden()Z", false, body -> {
            body.visitVarInsn(Opcodes.ALOAD, 0);
            body.visitInsn(Opcodes.ICONST_0);
            body.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Boolean", "valueOf", BOXED_BOOLEAN, false);
            body.visitMethodInsn(Opcodes.INVOKEVIRTUAL, CIR, "setReturnValue", "(Ljava/lang/Object;)V", false);
        });
        MethodVisitor nothing = writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "onNothing", "(" + CI + ")V",
                null, null);
        nothing.visitCode();
        nothing.visitInsn(Opcodes.ICONST_1);
        nothing.visitFieldInsn(Opcodes.PUTSTATIC, MIXINS_INTERNAL, "voidSawCallbackInfo", "Z");
        nothing.visitInsn(Opcodes.RETURN);
        nothing.visitMaxs(1, 1);
        annotate(nothing, "nothing()V", false);
        nothing.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private interface Body {
        void write(MethodVisitor visitor);
    }

    private static void handler(ClassWriter writer, String name, String target, boolean cancellable, Body body) {
        MethodVisitor visitor = writer.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, name, "(" + CIR + ")V", null, null);
        visitor.visitCode();
        body.write(visitor);
        visitor.visitInsn(Opcodes.RETURN);
        visitor.visitMaxs(4, 1);
        annotate(visitor, target, cancellable);
        visitor.visitEnd();
    }

    private static void annotate(MethodVisitor visitor, String target, boolean cancellable) {
        AnnotationVisitor inject = visitor.visitAnnotation(INJECT, true);
        AnnotationVisitor method = inject.visitArray("method");
        method.visit(null, target);
        method.visitEnd();
        AnnotationVisitor at = inject.visitAnnotation("at", AT);
        at.visit("value", "RETURN");
        at.visitEnd();
        if (cancellable) {
            inject.visit("cancellable", Boolean.TRUE);
        }
        inject.visitEnd();
    }

    private static Class<?> loadTransformed() throws Exception {
        InjectionEngine.Outcome outcome = InjectionEngine.apply(
                List.of(new InjectionEngine.MixinSource(MIXINS, mixins(), 0)),
                new InjectionEngine.Targets(hostsWithCallbacks(), Map.of()));
        assertTrue(outcome.of(InjectionEngine.Status.REFUSED).isEmpty(), outcome.ledger().toString());
        byte[] transformed = outcome.transformedClasses().get(HOST_INTERNAL);
        assertNotNull(transformed, "宿主字节必须被改写: " + outcome.ledger());
        return new FixtureLoader(Map.of(HOST_INTERNAL, transformed, MIXINS_INTERNAL, mixins()))
                .loadClass(HOST, true);
    }

    private static Object statics(ClassLoader loader, String field) throws Exception {
        loader.loadClass(MIXINS);
        return loader.loadClass(MIXINS).getField(field).get(null);
    }

    @Test
    void booleanReturnSiteReadsTheRealValueAndReplacesIt() throws Exception {
        Class<?> host = loadTransformed();

        Object returned = host.getMethod("flag").invoke(null);

        assertEquals(Boolean.FALSE, returned, "setReturnValue 之后方法必须真的返回被替换的值");
        assertEquals(Boolean.TRUE, statics(host.getClassLoader(), "seenFlag"),
                "回调里读到的原返回值必须等于宿主的真实返回值（不是 null 折成的 false）");
    }

    @Test
    void longAndDoubleAreCarriedByTheirOwnTypes() throws Exception {
        Class<?> host = loadTransformed();
        Method big = host.getMethod("big");
        Method ratio = host.getMethod("ratio");

        assertEquals(7L, big.invoke(null), "long 的替换值必须原样返回");
        assertEquals(1234567890123L, statics(host.getClassLoader(), "seenLong"),
                "long 的原值必须按 J 读，不能走 Object 通道折成 0");
        assertEquals(9.5D, ratio.invoke(null), "double 的替换值必须原样返回");
        assertEquals(2.5D, statics(host.getClassLoader(), "seenDouble"),
                "double 的原值必须按 D 读，不能走 Object 通道折成 0.0");
    }

    @Test
    void referenceReturnSiteReadsTheSameObject() throws Exception {
        Class<?> host = loadTransformed();

        assertEquals("replaced", host.getMethod("label").invoke(null));
        assertEquals("original", statics(host.getClassLoader(), "seenLabel"));
    }

    @Test
    void voidReturnSiteUsesPlainCallbackInfo() throws Exception {
        Class<?> host = loadTransformed();

        host.getMethod("nothing").invoke(null);

        assertEquals(Boolean.TRUE, statics(host.getClassLoader(), "voidSawCallbackInfo"),
                "void 站点的处理器必须被调用到");
    }

    @Test
    void setReturnValueThrowsWhenNotCancellable() throws Exception {
        Class<?> host = loadTransformed();

        InvocationTargetException thrown =
                assertThrows(InvocationTargetException.class, () -> host.getMethod("forbidden").invoke(null));

        Throwable cause = thrown.getCause();
        assertInstanceOf(RuntimeException.class, cause, "cancel 不可取消的注入必须抛，而不是静默替换: " + cause);
    }

    /** 子优先的装载器：夹具类自己定义，其余（shim 等）交回测试类加载器。 */
    private static final class FixtureLoader extends ClassLoader {

        private final Map<String, byte[]> classes;

        private FixtureLoader(Map<String, byte[]> classes) {
            super("return-fixture", ReturnValueCallbackTest.class.getClassLoader());
            Map<String, byte[]> binaryNamed = new TreeMap<>();
            for (Map.Entry<String, byte[]> entry : classes.entrySet()) {
                binaryNamed.put(entry.getKey().replace('/', '.'), entry.getValue());
            }
            this.classes = Map.copyOf(binaryNamed);
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            synchronized (getClassLoadingLock(name)) {
                Class<?> defined = findLoadedClass(name);
                byte[] bytes = classes.get(name);
                if (defined == null && bytes != null) {
                    defined = defineClass(name, bytes, 0, bytes.length);
                }
                if (defined == null) {
                    defined = super.loadClass(name, false);
                }
                if (resolve) {
                    resolveClass(defined);
                }
                return defined;
            }
        }
    }
}
