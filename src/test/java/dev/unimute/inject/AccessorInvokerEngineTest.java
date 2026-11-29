package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.inject.injectAt.TransformFixtures;
import dev.unimute.inject.injectAt.TransformFixtures.FieldSpec;
import dev.unimute.inject.injectAt.TransformFixtures.MethodSpec;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;

/**
 * {@code @Accessor} / {@code @Invoker} 的字节码落地：生成的桥方法必须真的写进目标类、真的能读/写/转发，
 * 目标缺失与描述符不符必须硬失败并带码。
 *
 * <p>「真能读/写/转发」不靠读字节码猜：把改写后的类放进独立 {@link ClassLoader} 定义出来，
 * 再用反射调那个生成的方法。<b>台账说 APPLIED 与字节码里真有这个方法必须同时成立</b>——
 * 只查台账正是此前 {@code @Redirect} 静默少做那一类回归的形状。
 */
class AccessorInvokerEngineTest {

    private static final String HOST = "bench.Host";
    private static final String MIXIN = "com.example.mixin.AccessorMixin";
    private static final String INVOKER = "Lorg/spongepowered/asm/mixin/gen/Invoker;";

    private static byte[] host(List<FieldSpec> fields, List<MethodSpec> methods) {
        List<MethodSpec> withConstructor = new java.util.ArrayList<>(methods);
        withConstructor.add(constructor());
        return TransformFixtures.classFile(HOST, "java/lang/Object", fields, withConstructor);
    }

    private static MethodSpec constructor() {
        return new MethodSpec("<init>", "()V", Opcodes.ACC_PUBLIC, visitor -> {
            visitor.visitVarInsn(Opcodes.ALOAD, 0);
            visitor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
            visitor.visitInsn(Opcodes.RETURN);
        });
    }

    private static InjectionEngine.Outcome apply(MixinFixture fixture, byte[] hostBytes) {
        return InjectionEngine.apply(
                List.of(new InjectionEngine.MixinSource(MIXIN, fixture.build())),
                new InjectionEngine.Targets(
                        Map.of(HOST.replace('.', '/'), hostBytes), Map.of()));
    }

    private static MixinFixture mixin() {
        return MixinFixture.of(MIXIN).targets(HOST);
    }

    private static Object instantiate(Class<?> type) throws Exception {
        Constructor<?> constructor = type.getDeclaredConstructor();
        constructor.setAccessible(true);
        return constructor.newInstance();
    }

    private static Object invoke(Object receiver, String name, Class<?>[] parameterTypes, Object... arguments)
            throws Exception {
        Method method = receiver.getClass().getDeclaredMethod(name, parameterTypes);
        method.setAccessible(true);
        return method.invoke(receiver, arguments);
    }

    private static Object invokeStatic(Class<?> type, String name, Class<?>[] parameterTypes, Object... arguments)
            throws Exception {
        Method method = type.getDeclaredMethod(name, parameterTypes);
        method.setAccessible(true);
        return method.invoke(null, arguments);
    }

    /** 把改写后的目标类定义出来；只定义这一个类，父类走测试自己的 loader。 */
    private static Class<?> define(byte[] bytes) throws Exception {
        ClassLoader loader = new ClassLoader(AccessorInvokerEngineTest.class.getClassLoader()) {
            @Override
            protected Class<?> findClass(String name) throws ClassNotFoundException {
                if (!HOST.equals(name)) {
                    throw new ClassNotFoundException(name);
                }
                return defineClass(name, bytes, 0, bytes.length);
            }
        };
        return Class.forName(HOST, true, loader);
    }

    @Test
    void accessorGetterIsGeneratedAndReadsTheField() throws Exception {
        byte[] hostBytes = host(List.of(new FieldSpec("mouseX", "D", Opcodes.ACC_PRIVATE)), List.of());
        InjectionEngine.Outcome outcome = apply(mixin()
                .handler("getMouseX", "()D", MixinFixture.ACCESSOR, elements -> {}), hostBytes);

        assertEquals(1, outcome.of(InjectionEngine.Status.APPLIED).size(), outcome.ledger().toString());
        InjectionEngine.LedgerEntry entry = outcome.of(InjectionEngine.Status.APPLIED).get(0);
        assertEquals("ACCESSOR", entry.kind());
        assertEquals("mouseX:D", entry.targetMember(), "字段选择器写成 name:descriptor");
        assertTrue(entry.site().contains("GETFIELD"), entry.site());

        Class<?> type = define(outcome.transformedClasses().get(HOST.replace('.', '/')));
        Object instance = instantiate(type);
        Field field = type.getDeclaredField("mouseX");
        field.setAccessible(true);
        field.setDouble(instance, 2.5);

        assertEquals(2.5, (Double) invoke(instance, "getMouseX", new Class<?>[] {}));
    }

    @Test
    void accessorSetterIsGeneratedAndWritesTheField() throws Exception {
        byte[] hostBytes = host(List.of(new FieldSpec("visible", "Z", Opcodes.ACC_PRIVATE)), List.of());
        InjectionEngine.Outcome outcome = apply(mixin()
                .handler("setVisible", "(Z)V", MixinFixture.ACCESSOR, elements -> {}), hostBytes);

        assertEquals(1, outcome.of(InjectionEngine.Status.APPLIED).size(), outcome.ledger().toString());
        Class<?> type = define(outcome.transformedClasses().get(HOST.replace('.', '/')));
        Object instance = instantiate(type);

        invoke(instance, "setVisible", new Class<?>[] {boolean.class}, true);

        Field field = type.getDeclaredField("visible");
        field.setAccessible(true);
        assertTrue(field.getBoolean(instance), "生成的 setter 必须真的写进目标字段");
    }

    @Test
    void invokerForwardsArgumentsAndReturnValueToThePrivateMethod() throws Exception {
        byte[] hostBytes = host(List.of(), List.of(new MethodSpec("consume", "(I)I", Opcodes.ACC_PRIVATE, visitor -> {
            visitor.visitVarInsn(Opcodes.ILOAD, 1);
            visitor.visitInsn(Opcodes.ICONST_1);
            visitor.visitInsn(Opcodes.IADD);
            visitor.visitInsn(Opcodes.IRETURN);
        })));
        InjectionEngine.Outcome outcome = apply(mixin()
                .handler("callConsume", "(I)I", Opcodes.ACC_PUBLIC, INVOKER, elements -> {}), hostBytes);

        assertEquals(1, outcome.of(InjectionEngine.Status.APPLIED).size(), outcome.ledger().toString());
        assertTrue(outcome.of(InjectionEngine.Status.APPLIED).get(0).site().contains("consume"), "台账要写出转发到哪个成员");

        Class<?> type = define(outcome.transformedClasses().get(HOST.replace('.', '/')));
        Object instance = instantiate(type);
        assertEquals(42, invoke(instance, "callConsume", new Class<?>[] {int.class}, 41));
    }

    @Test
    void invokerFactoryCreatesTheTargetClass() throws Exception {
        byte[] hostBytes = host(List.of(), List.of());
        InjectionEngine.Outcome outcome = apply(mixin()
                .handler("createHost", "()Lbench/Host;", Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                        INVOKER, elements -> {}), hostBytes);

        assertEquals(1, outcome.of(InjectionEngine.Status.APPLIED).size(), outcome.ledger().toString());
        Class<?> type = define(outcome.transformedClasses().get(HOST.replace('.', '/')));
        Object created = invokeStatic(type, "createHost", new Class<?>[] {});
        assertNotNull(created);
        assertEquals(HOST, created.getClass().getName());
    }

    @Test
    void accessorOnAbsentFieldIsRefusedWithItsOwnCode() {
        byte[] hostBytes = host(List.of(), List.of());
        InjectionEngine.Outcome outcome = apply(mixin()
                .handler("getMouseX", "()D", MixinFixture.ACCESSOR, elements -> {}), hostBytes);

        assertEquals(List.of("ACCESSOR_FIELD_ABSENT"),
                outcome.of(InjectionEngine.Status.REFUSED).stream()
                        .map(InjectionEngine.LedgerEntry::code).toList());
        assertTrue(outcome.transformedClasses().isEmpty(), "拒了就不许返回半成品字节");
    }

    @Test
    void accessorOnFieldWithAnotherDescriptorIsRefusedAsMismatch() {
        byte[] hostBytes = host(List.of(new FieldSpec("mouseX", "I", Opcodes.ACC_PRIVATE)), List.of());
        InjectionEngine.Outcome outcome = apply(mixin()
                .handler("getMouseX", "()D", MixinFixture.ACCESSOR, elements -> {}), hostBytes);

        assertEquals(List.of("ACCESSOR_FIELD_DESCRIPTOR_MISMATCH"),
                outcome.of(InjectionEngine.Status.REFUSED).stream()
                        .map(InjectionEngine.LedgerEntry::code).toList());
        InjectionEngine.LedgerEntry entry = outcome.of(InjectionEngine.Status.REFUSED).get(0);
        assertTrue(entry.detail().contains("I") && entry.detail().contains("D"), entry.detail());
    }

    @Test
    void invokerOnAbsentMethodIsRefusedWithItsOwnCode() {
        byte[] hostBytes = host(List.of(), List.of());
        InjectionEngine.Outcome outcome = apply(mixin()
                .handler("callConsume", "(I)I", Opcodes.ACC_PUBLIC, INVOKER, elements -> {}), hostBytes);

        assertEquals(List.of("INVOKER_METHOD_ABSENT"),
                outcome.of(InjectionEngine.Status.REFUSED).stream()
                        .map(InjectionEngine.LedgerEntry::code).toList());
    }

    @Test
    void invokerOnMethodWithAnotherDescriptorIsRefusedAsMismatch() {
        byte[] hostBytes = host(List.of(), List.of(new MethodSpec("consume", "(J)I", Opcodes.ACC_PRIVATE,
                visitor -> {
                    visitor.visitInsn(Opcodes.ICONST_0);
                    visitor.visitInsn(Opcodes.IRETURN);
                })));
        InjectionEngine.Outcome outcome = apply(mixin()
                .handler("callConsume", "(I)I", Opcodes.ACC_PUBLIC, INVOKER, elements -> {}), hostBytes);

        assertEquals(List.of("INVOKER_METHOD_DESCRIPTOR_MISMATCH"),
                outcome.of(InjectionEngine.Status.REFUSED).stream()
                        .map(InjectionEngine.LedgerEntry::code).toList());
        assertFalse(outcome.complete());
    }
}
