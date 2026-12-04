package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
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
    private static final String CIR =
            "Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable;";
    /** {@code INVOKEVIRTUAL} 的 owner 必须是**内部名**；{@link #CIR} 是描述符形态，只能出现在描述符里。 */
    private static final String CIR_INTERNAL =
            "org/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable";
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
            body.visitMethodInsn(Opcodes.INVOKEVIRTUAL, CIR_INTERNAL, "getReturnValueZ", "()Z", false);
            body.visitFieldInsn(Opcodes.PUTSTATIC, MIXINS_INTERNAL, "seenFlag", "Z");
            body.visitVarInsn(Opcodes.ALOAD, 0);
            body.visitInsn(Opcodes.ICONST_0);
            body.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Boolean", "valueOf", BOXED_BOOLEAN, false);
            body.visitMethodInsn(Opcodes.INVOKEVIRTUAL, CIR_INTERNAL, "setReturnValue", "(Ljava/lang/Object;)V", false);
        });
        handler(writer, "onBig", "big()J", true, body -> {
            body.visitVarInsn(Opcodes.ALOAD, 0);
            body.visitMethodInsn(Opcodes.INVOKEVIRTUAL, CIR_INTERNAL, "getReturnValueJ", "()J", false);
            body.visitFieldInsn(Opcodes.PUTSTATIC, MIXINS_INTERNAL, "seenLong", "J");
            body.visitVarInsn(Opcodes.ALOAD, 0);
            body.visitLdcInsn(Long.valueOf(7L));
            body.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Long", "valueOf", "(J)Ljava/lang/Long;", false);
            body.visitMethodInsn(Opcodes.INVOKEVIRTUAL, CIR_INTERNAL, "setReturnValue", "(Ljava/lang/Object;)V", false);
        });
        handler(writer, "onRatio", "ratio()D", true, body -> {
            body.visitVarInsn(Opcodes.ALOAD, 0);
            body.visitMethodInsn(Opcodes.INVOKEVIRTUAL, CIR_INTERNAL, "getReturnValueD", "()D", false);
            body.visitFieldInsn(Opcodes.PUTSTATIC, MIXINS_INTERNAL, "seenDouble", "D");
            body.visitVarInsn(Opcodes.ALOAD, 0);
            body.visitLdcInsn(Double.valueOf(9.5D));
            body.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Double", "valueOf", "(D)Ljava/lang/Double;", false);
            body.visitMethodInsn(Opcodes.INVOKEVIRTUAL, CIR_INTERNAL, "setReturnValue", "(Ljava/lang/Object;)V", false);
        });
        handler(writer, "onLabel", "label()Ljava/lang/String;", true, body -> {
            body.visitVarInsn(Opcodes.ALOAD, 0);
            body.visitMethodInsn(Opcodes.INVOKEVIRTUAL, CIR_INTERNAL, "getReturnValue", "()Ljava/lang/Object;", false);
            body.visitTypeInsn(Opcodes.CHECKCAST, "java/lang/String");
            body.visitFieldInsn(Opcodes.PUTSTATIC, MIXINS_INTERNAL, "seenLabel", "Ljava/lang/String;");
            body.visitVarInsn(Opcodes.ALOAD, 0);
            body.visitLdcInsn("replaced");
            body.visitMethodInsn(Opcodes.INVOKEVIRTUAL, CIR_INTERNAL, "setReturnValue", "(Ljava/lang/Object;)V", false);
        });
        handler(writer, "onForbidden", "forbidden()Z", false, body -> {
            body.visitVarInsn(Opcodes.ALOAD, 0);
            body.visitInsn(Opcodes.ICONST_0);
            body.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Boolean", "valueOf", BOXED_BOOLEAN, false);
            body.visitMethodInsn(Opcodes.INVOKEVIRTUAL, CIR_INTERNAL, "setReturnValue", "(Ljava/lang/Object;)V", false);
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

    private static byte[] transformedHost() {
        InjectionEngine.Outcome outcome = InjectionEngine.apply(
                List.of(new InjectionEngine.MixinSource(MIXINS, mixins(), 0)),
                new InjectionEngine.Targets(Map.of(HOST_INTERNAL, host()), Map.of(), null)
                        .withTranslation(TargetNameTranslation.IDENTITY)
                        .withTypeAssignability(TypeAssignability.NONE));
        assertTrue(outcome.of(InjectionEngine.Status.REFUSED).isEmpty(), outcome.ledger().toString());
        byte[] transformed = outcome.transformedClasses().get(HOST_INTERNAL);
        assertNotNull(transformed, "宿主字节必须被改写: " + outcome.ledger());
        return transformed;
    }

    private static Class<?> loadTransformed() throws Exception {
        return new FixtureLoader(Map.of(HOST_INTERNAL, transformedHost(), MIXINS_INTERNAL, mixins()))
                .loadClass(HOST, true);
    }

    /** 某个方法里的写指令原文：`NEW` / `INVOKE` / `xSTORE` / `xLOAD`，用来让红自己说出「两参还是三参」。 */
    private static List<String> instructionsOf(byte[] bytes, String method, String descriptor) {
        List<String> out = new ArrayList<>();
        new org.objectweb.asm.ClassReader(bytes).accept(new org.objectweb.asm.ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc, String signature, String[] thrown) {
                if (!name.equals(method) || !desc.equals(descriptor)) {
                    return null;
                }
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitInsn(int opcode) {
                        out.add("INSN " + opcode);
                    }

                    @Override
                    public void visitVarInsn(int opcode, int var) {
                        out.add("VAR " + opcode + " slot=" + var);
                    }

                    @Override
                    public void visitTypeInsn(int opcode, String type) {
                        out.add("TYPE " + opcode + " " + type);
                    }

                    @Override
                    public void visitMethodInsn(int opcode, String owner, String name, String desc, boolean itf) {
                        out.add("CALL " + opcode + " " + owner + "." + name + desc);
                    }
                };
            }
        }, 0);
        return out;
    }

    /**
     * 读处理器写下的静态字段。处理器会被**合入宿主**（调用点的 owner 是宿主），所以字段可能在宿主那一份里，
     * 也可能还留在 Mixin 类上——两处都试，找不到才算错。
     */
    private static Object statics(ClassLoader loader, String field) throws Exception {
        for (String owner : List.of(HOST, MIXINS)) {
            try {
                return loader.loadClass(owner).getField(field).get(null);
            } catch (NoSuchFieldException absent) {
                continue;
            }
        }
        throw new AssertionError("宿主与 Mixin 类上都没有字段 " + field);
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

    /**
     * 字节自证：RETURN 站点的回调必须用**三参构造**，且原值确实经过一次 store/load；void 站点必须见到
     * {@code CallbackInfo} 与处理器调用。红的时候这条会直接把两参还是三参、有没有发射，印在失败消息里。
     */
    @Test
    void emittedCallbackShapeIsVisibleInTheBytes() {
        byte[] bytes = transformedHost();

        List<String> flag = instructionsOf(bytes, "flag", "()Z");
        assertTrue(flag.contains("CALL 183 org/spongepowered/asm/mixin/injection/callback/"
                        + "CallbackInfoReturnable.<init>(Ljava/lang/String;ZZ)V"),
                "RETURN 站点必须用三参构造（l 是两个布尔之一），实际: " + flag);
        assertTrue(flag.stream().anyMatch(step -> step.startsWith("VAR 54 ")),
                "原返回值必须先存进暂存槽（ISTORE）：" + flag);
        assertTrue(flag.stream().anyMatch(step -> step.startsWith("VAR 21 ")),
                "构造回调前必须把暂存槽读回来（ILOAD）：" + flag);

        List<String> nothing = instructionsOf(bytes, "nothing", "()V");
        assertTrue(nothing.stream().anyMatch(step -> step.startsWith("CALL 184 ") && step.contains(".onNothing(")),
                "void 站点的处理器必须真的被调用（owner 可能是宿主——处理器会合入宿主）: " + nothing);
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
