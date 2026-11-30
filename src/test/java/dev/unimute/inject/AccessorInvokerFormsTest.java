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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * {@code @Accessor} / {@code @Invoker} 的上游形态清单里，此前只有用例覆盖不到的那几格。
 *
 * <p>每一格都由<b>读者一侧</b>证明，而不是靠台账自述：生成的桥方法要么被真的调用出正确结果
 * （接口目标、抽象目标、静态目标、构造器带参），要么被反射读出改写后的访问标志
 * （{@code @Mutable} 摘掉 {@code ACC_FINAL}），要么在拒绝时点名后果。
 *
 * <p>出处逐条写在用例上方。三处与上游的对应关系<b>必须</b>成立，否则这一族会把正常模组判死：
 *
 * <ul>
 *   <li>抽象目标不是拒绝条件（{@code AccessorGeneratorMethodProxy} 不检查目标方法的 {@code ACC_ABSTRACT}），
 *       接口目标的方法按定义全是抽象方法，所以「接口上的 {@code @Invoker}」也是一种必须能生成的形态；</li>
 *   <li>{@code @Mutable} 只决定「要不要摘掉目标字段的 {@code ACC_FINAL}」，摘掉之后这次写入才在 JVM 上合法；</li>
 *   <li>处理器上的 {@code @Final} 与目标字段的 finalness 无关（上游 {@code @Final} 在方法上是优先级标记），
 *       它既不能让一个非 final 字段变成不可写，也不能代替 {@code @Mutable}。</li>
 * </ul>
 */
class AccessorInvokerFormsTest {

    private static final String MIXIN = "com.example.mixin.FormsMixin";
    private static final String MIXIN_INTERNAL = "com/example/mixin/FormsMixin";
    private static final String HOST = "bench.Host";
    private static final String HOST_INTERNAL = "bench/Host";

    private static final String ACCESSOR = "Lorg/spongepowered/asm/mixin/gen/Accessor;";
    private static final String INVOKER = "Lorg/spongepowered/asm/mixin/gen/Invoker;";
    private static final String MUTABLE = "Lorg/spongepowered/asm/mixin/Mutable;";
    private static final String FINAL = "Lorg/spongepowered/asm/mixin/Final;";

    /** 一条 Mixin 方法声明：注解、访问标志与可选的 {@code @Accessor.value}。 */
    private record Handler(String name, String descriptor, int access, List<String> annotations, String value) {}

    private static Handler handler(String name, String descriptor, int access, String annotation) {
        return new Handler(name, descriptor, access, List.of(annotation), null);
    }

    private static Handler handler(String name, String descriptor, int access, String annotation, String extra) {
        return new Handler(name, descriptor, access, List.of(annotation, extra), null);
    }

    // ---------------------------------------------------------------- 合成字节

    /** 合成 Mixin 类：{@code @Mixin} 目标列表 + 若干方法声明（抽象方法不写方法体）。 */
    private static byte[] mixinBytes(List<Handler> handlers, String... targets) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, MIXIN_INTERNAL, null,
                "java/lang/Object", null);
        AnnotationVisitor mixin = writer.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", true);
        AnnotationVisitor targetsArray = mixin.visitArray("value");
        for (String target : targets) {
            targetsArray.visit(null, Type.getObjectType(target.replace('.', '/')));
        }
        targetsArray.visitEnd();
        mixin.visitEnd();
        for (Handler handler : handlers) {
            MethodVisitor visitor = writer.visitMethod(
                    handler.access(), handler.name(), handler.descriptor(), null, null);
            for (String annotation : handler.annotations()) {
                AnnotationVisitor attached = visitor.visitAnnotation(annotation, true);
                if (handler.value() != null && ACCESSOR.equals(annotation)) {
                    attached.visit("value", handler.value());
                }
                attached.visitEnd();
            }
            if ((handler.access() & Opcodes.ACC_ABSTRACT) == 0) {
                visitor.visitCode();
                pushDefault(visitor, Type.getReturnType(handler.descriptor()));
                visitor.visitMaxs(0, 0);
            }
            visitor.visitEnd();
        }
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static void pushDefault(MethodVisitor visitor, Type returned) {
        switch (returned.getSort()) {
            case Type.VOID -> visitor.visitInsn(Opcodes.RETURN);
            case Type.BOOLEAN, Type.BYTE, Type.CHAR, Type.SHORT, Type.INT -> {
                visitor.visitInsn(Opcodes.ICONST_0);
                visitor.visitInsn(Opcodes.IRETURN);
            }
            case Type.LONG -> {
                visitor.visitInsn(Opcodes.LCONST_0);
                visitor.visitInsn(Opcodes.LRETURN);
            }
            case Type.FLOAT -> {
                visitor.visitInsn(Opcodes.FCONST_0);
                visitor.visitInsn(Opcodes.FRETURN);
            }
            case Type.DOUBLE -> {
                visitor.visitInsn(Opcodes.DCONST_0);
                visitor.visitInsn(Opcodes.DRETURN);
            }
            default -> {
                visitor.visitInsn(Opcodes.ACONST_NULL);
                visitor.visitInsn(Opcodes.ARETURN);
            }
        }
    }

    /** 合成一个接口：每个成员都是抽象方法（接口方法按定义没有方法体）。 */
    private static byte[] interfaceBytes(String internalName, List<String[]> methods) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_INTERFACE | Opcodes.ACC_ABSTRACT,
                internalName, null, "java/lang/Object", null);
        for (String[] method : methods) {
            writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, method[0], method[1], null, null)
                    .visitEnd();
        }
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 合成一个实现类：{@code (I)I} 方法体是 {@code argument + delta}，其余方法体是默认值。 */
    private static byte[] subclassBytes(String internalName, String superName, boolean implementsInterface,
            String methodName, String descriptor, int delta) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        if (implementsInterface) {
            writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, internalName, null,
                    "java/lang/Object", new String[] {superName});
        } else {
            writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, internalName, null, superName, null);
        }
        String superConstructorOwner = implementsInterface ? "java/lang/Object" : superName;
        MethodVisitor constructor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        constructor.visitCode();
        constructor.visitVarInsn(Opcodes.ALOAD, 0);
        constructor.visitMethodInsn(Opcodes.INVOKESPECIAL, superConstructorOwner, "<init>", "()V", false);
        constructor.visitInsn(Opcodes.RETURN);
        constructor.visitMaxs(0, 0);
        constructor.visitEnd();
        MethodVisitor method = writer.visitMethod(Opcodes.ACC_PUBLIC, methodName, descriptor, null, null);
        method.visitCode();
        method.visitVarInsn(Opcodes.ILOAD, 1);
        method.visitLdcInsn(delta);
        method.visitInsn(Opcodes.IADD);
        method.visitInsn(Opcodes.IRETURN);
        method.visitMaxs(0, 0);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 抽象类宿主：一个抽象方法 + 一个只有 {@code super()} 的构造器。 */
    private static byte[] abstractHost(String abstractMethod, String descriptor) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT | Opcodes.ACC_SUPER, HOST_INTERNAL,
                null, "java/lang/Object", null);
        MethodVisitor constructor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        constructor.visitCode();
        constructor.visitVarInsn(Opcodes.ALOAD, 0);
        constructor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        constructor.visitInsn(Opcodes.RETURN);
        constructor.visitMaxs(0, 0);
        constructor.visitEnd();
        writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, abstractMethod, descriptor, null, null)
                .visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    // ---------------------------------------------------------------- 执行与读取

    private static InjectionEngine.Outcome transform(byte[] hostBytes, List<Handler> handlers) {
        return InjectionEngine.apply(
                List.of(new InjectionEngine.MixinSource(MIXIN, mixinBytes(handlers, HOST))),
                new InjectionEngine.Targets(Map.of(HOST_INTERNAL, hostBytes), Map.of()));
    }

    private static InjectionEngine.LedgerEntry single(InjectionEngine.Outcome outcome,
            InjectionEngine.Status status) {
        List<InjectionEngine.LedgerEntry> entries = outcome.of(status);
        assertEquals(1, entries.size(), outcome.ledger().toString());
        return entries.get(0);
    }

    private static Class<?> define(Map<String, byte[]> classes, String internalName) throws Exception {
        ClassLoader loader = new ClassLoader(AccessorInvokerFormsTest.class.getClassLoader()) {
            @Override
            protected Class<?> findClass(String name) throws ClassNotFoundException {
                byte[] bytes = classes.get(name.replace('.', '/'));
                if (bytes == null) {
                    throw new ClassNotFoundException(name);
                }
                return defineClass(name, bytes, 0, bytes.length);
            }
        };
        return Class.forName(internalName.replace('/', '.'), true, loader);
    }

    private static Object instantiate(Class<?> type) throws Exception {
        Constructor<?> constructor = type.getDeclaredConstructor();
        constructor.setAccessible(true);
        return constructor.newInstance();
    }

    private static Object call(Object receiver, String name, Class<?>[] parameterTypes, Object... arguments)
            throws Exception {
        Method method = receiver.getClass().getMethod(name, parameterTypes);
        method.setAccessible(true);
        return method.invoke(receiver, arguments);
    }

    private static Object callStatic(Class<?> type, String name, Class<?>[] parameterTypes, Object... arguments)
            throws Exception {
        Method method = type.getDeclaredMethod(name, parameterTypes);
        method.setAccessible(true);
        return method.invoke(null, arguments);
    }

    /** 改写后那个类里某条方法的访问标志；方法不存在返回 -1。 */
    private static int methodAccess(byte[] bytes, String name, String descriptor) {
        int[] access = {-1};
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(int flags, String methodName, String methodDescriptor, String signature,
                    String[] exceptions) {
                if (name.equals(methodName) && descriptor.equals(methodDescriptor)) {
                    access[0] = flags;
                }
                return null;
            }
        }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return access[0];
    }

    private static int fieldAccess(byte[] bytes, String name) {
        int[] access = {-1};
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public FieldVisitor visitField(int flags, String fieldName, String descriptor, String signature,
                    Object value) {
                if (name.equals(fieldName)) {
                    access[0] = flags;
                }
                return null;
            }
        }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return access[0];
    }

    // ---------------------------------------------------------------- @Invoker：抽象目标

    @Test
    void invokerOnAnInterfaceTargetGeneratesADefaultMethodThatDispatches() throws Exception {
        // 上游 AccessorGeneratorMethodProxy：对目标方法的 ACC_ABSTRACT 不做检查，桥就是一次虚调用；
        // 接口目标（方法全为抽象）必须能生成，调用落到实现类上。
        byte[] hostBytes = interfaceBytes(HOST_INTERNAL, List.<String[]>of(new String[] {"consume", "(I)I"}));
        InjectionEngine.Outcome outcome = transform(hostBytes,
                List.of(handler("callConsume", "(I)I", Opcodes.ACC_PUBLIC, INVOKER)));

        InjectionEngine.LedgerEntry entry = single(outcome, InjectionEngine.Status.APPLIED);
        assertTrue(entry.site().contains("consume(I)I"), entry.site());

        byte[] rewritten = outcome.transformedClasses().get(HOST_INTERNAL);
        assertTrue((methodAccess(rewritten, "callConsume", "(I)I") & Opcodes.ACC_ABSTRACT) == 0,
                "生成的桥必须带方法体");

        Map<String, byte[]> runtime = new LinkedHashMap<>();
        runtime.put(HOST_INTERNAL, rewritten);
        runtime.put("bench/Impl", subclassBytes("bench/Impl", HOST_INTERNAL, true, "consume", "(I)I", 1));
        Object impl = instantiate(define(runtime, "bench/Impl"));
        assertEquals(42, call(impl, "callConsume", new Class<?>[] {int.class}, 41),
                "接口上的转发桥必须落在实现类的 consume 上");
    }

    @Test
    void invokerOnAnAbstractClassTargetGeneratesAVirtualForwarder() throws Exception {
        byte[] hostBytes = abstractHost("consume", "(I)I");
        InjectionEngine.Outcome outcome = transform(hostBytes,
                List.of(handler("callConsume", "(I)I", Opcodes.ACC_PUBLIC, INVOKER)));

        single(outcome, InjectionEngine.Status.APPLIED);
        byte[] rewritten = outcome.transformedClasses().get(HOST_INTERNAL);

        Map<String, byte[]> runtime = new LinkedHashMap<>();
        runtime.put(HOST_INTERNAL, rewritten);
        runtime.put("bench/Sub", subclassBytes("bench/Sub", HOST_INTERNAL, false, "consume", "(I)I", 0));
        Object sub = instantiate(define(runtime, "bench/Sub"));
        assertEquals(21, call(sub, "callConsume", new Class<?>[] {int.class}, 21));
    }

    @Test
    void invokerOnAnAbstractTargetThatTheHostDoesNotDeclareIsStillRefused() {
        // 抽象不豁免存在性：目标类自己的成员表里没有这个名字就是没有。
        byte[] hostBytes = abstractHost("other", "()V");
        InjectionEngine.Outcome outcome = transform(hostBytes,
                List.of(handler("callConsume", "(I)I", Opcodes.ACC_PUBLIC, INVOKER)));

        assertEquals("INVOKER_METHOD_ABSENT", single(outcome, InjectionEngine.Status.REFUSED).code());
        assertTrue(outcome.transformedClasses().isEmpty());
    }

    @Test
    void invokerToAVoidTargetEndsWithReturn() throws Exception {
        // 返回 void 的桥必须以 RETURN 收尾：IRETURN 在栈上没有值时是非法字节码（VerifyError）。
        byte[] hostBytes = TransformFixtures.classFile(HOST_INTERNAL, "java/lang/Object",
                List.of(new FieldSpec("seen", "I", Opcodes.ACC_PRIVATE)),
                List.of(new MethodSpec("accept", "(I)V", Opcodes.ACC_PRIVATE, visitor -> {
                    visitor.visitVarInsn(Opcodes.ALOAD, 0);
                    visitor.visitVarInsn(Opcodes.ILOAD, 1);
                    visitor.visitFieldInsn(Opcodes.PUTFIELD, HOST_INTERNAL, "seen", "I");
                    visitor.visitInsn(Opcodes.RETURN);
                }),
                        new MethodSpec("<init>", "()V", Opcodes.ACC_PUBLIC, visitor -> {
                            visitor.visitVarInsn(Opcodes.ALOAD, 0);
                            visitor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V",
                                    false);
                            visitor.visitInsn(Opcodes.RETURN);
                        })));
        InjectionEngine.Outcome outcome = transform(hostBytes, List.of(handler(
                "callAccept", "(I)V", Opcodes.ACC_PUBLIC, INVOKER)));

        single(outcome, InjectionEngine.Status.APPLIED);
        Class<?> type = define(Map.of(HOST_INTERNAL, outcome.transformedClasses().get(HOST_INTERNAL)), HOST_INTERNAL);
        Object instance = instantiate(type);
        call(instance, "callAccept", new Class<?>[] {int.class}, 5);
        Field field = type.getDeclaredField("seen");
        field.setAccessible(true);
        assertEquals(5, field.getInt(instance));
    }

    @Test
    void staticInvokerWithMixedWideArgumentsOffsetsEverySlot() throws Exception {
        // (JI)I：long 占两格，第二个形参在槽位 2。槽位算错就是读到一半的 long。
        byte[] hostBytes = TransformFixtures.classFile(HOST_INTERNAL, "java/lang/Object", List.of(),
                List.of(new MethodSpec("add", "(JI)I", Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, visitor -> {
                    visitor.visitVarInsn(Opcodes.LLOAD, 0);
                    visitor.visitInsn(Opcodes.L2I);
                    visitor.visitVarInsn(Opcodes.ILOAD, 2);
                    visitor.visitInsn(Opcodes.IADD);
                    visitor.visitInsn(Opcodes.IRETURN);
                })));
        InjectionEngine.Outcome outcome = transform(hostBytes, List.of(handler(
                "callAdd", "(JI)I", Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_ABSTRACT, INVOKER)));

        single(outcome, InjectionEngine.Status.APPLIED);
        Class<?> type = define(Map.of(HOST_INTERNAL, outcome.transformedClasses().get(HOST_INTERNAL)), HOST_INTERNAL);
        assertEquals(10, callStatic(type, "callAdd", new Class<?>[] {long.class, int.class}, 7L, 3));
    }

    @Test
    void instanceInvokerWithWideArgumentsAndWideReturnKeepsSlots() throws Exception {
        // (JII)J：this 占槽位 0，形参从 1 起，long 再占两格。
        byte[] hostBytes = TransformFixtures.classFile(HOST_INTERNAL, "java/lang/Object", List.of(),
                List.of(new MethodSpec("sum", "(JII)J", Opcodes.ACC_PRIVATE, visitor -> {
                    visitor.visitVarInsn(Opcodes.LLOAD, 1);
                    visitor.visitVarInsn(Opcodes.ILOAD, 3);
                    visitor.visitInsn(Opcodes.I2L);
                    visitor.visitInsn(Opcodes.LADD);
                    visitor.visitVarInsn(Opcodes.ILOAD, 4);
                    visitor.visitInsn(Opcodes.I2L);
                    visitor.visitInsn(Opcodes.LADD);
                    visitor.visitInsn(Opcodes.LRETURN);
                }),
                        new MethodSpec("<init>", "()V", Opcodes.ACC_PUBLIC, visitor -> {
                            visitor.visitVarInsn(Opcodes.ALOAD, 0);
                            visitor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V",
                                    false);
                            visitor.visitInsn(Opcodes.RETURN);
                        })));
        InjectionEngine.Outcome outcome = transform(hostBytes, List.of(handler(
                "callSum", "(JII)J", Opcodes.ACC_PUBLIC, INVOKER)));

        single(outcome, InjectionEngine.Status.APPLIED);
        Class<?> type = define(Map.of(HOST_INTERNAL, outcome.transformedClasses().get(HOST_INTERNAL)), HOST_INTERNAL);
        Object instance = instantiate(type);
        assertEquals(60L, call(instance, "callSum", new Class<?>[] {long.class, int.class, int.class},
                50L, 7, 3));
    }

    @Test
    void instanceInvokerForwardsWideArgumentsToAStaticVoidTarget() throws Exception {
        // 实例处理器 → 静态 void 目标：不压 this、形参从槽位 1 起、long 占两格、以 RETURN 收尾，四件事一起对。
        byte[] hostBytes = TransformFixtures.classFile(HOST_INTERNAL, "java/lang/Object",
                List.of(new FieldSpec("seen", "J", Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC)),
                List.of(new MethodSpec("record", "(JI)V", Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, visitor -> {
                    visitor.visitVarInsn(Opcodes.LLOAD, 0);
                    visitor.visitVarInsn(Opcodes.ILOAD, 2);
                    visitor.visitInsn(Opcodes.I2L);
                    visitor.visitInsn(Opcodes.LADD);
                    visitor.visitFieldInsn(Opcodes.PUTSTATIC, HOST_INTERNAL, "seen", "J");
                    visitor.visitInsn(Opcodes.RETURN);
                }),
                        new MethodSpec("<init>", "()V", Opcodes.ACC_PUBLIC, visitor -> {
                            visitor.visitVarInsn(Opcodes.ALOAD, 0);
                            visitor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V",
                                    false);
                            visitor.visitInsn(Opcodes.RETURN);
                        })));
        InjectionEngine.Outcome outcome = transform(hostBytes, List.of(handler(
                "callRecord", "(JI)V", Opcodes.ACC_PUBLIC, INVOKER)));

        single(outcome, InjectionEngine.Status.APPLIED);
        Class<?> type = define(Map.of(HOST_INTERNAL, outcome.transformedClasses().get(HOST_INTERNAL)), HOST_INTERNAL);
        Object instance = instantiate(type);
        call(instance, "callRecord", new Class<?>[] {long.class, int.class}, 40L, 2);
        Field field = type.getDeclaredField("seen");
        field.setAccessible(true);
        assertEquals(42L, field.getLong(null));
    }

    @Test
    void staticInvokerForwardsToAStaticVoidTarget() throws Exception {
        byte[] hostBytes = TransformFixtures.classFile(HOST_INTERNAL, "java/lang/Object",
                List.of(new FieldSpec("seen", "I", Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC)),
                List.of(new MethodSpec("record", "(I)V", Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, visitor -> {
                    visitor.visitVarInsn(Opcodes.ILOAD, 0);
                    visitor.visitFieldInsn(Opcodes.PUTSTATIC, HOST_INTERNAL, "seen", "I");
                    visitor.visitInsn(Opcodes.RETURN);
                })));
        InjectionEngine.Outcome outcome = transform(hostBytes, List.of(handler(
                "callRecord", "(I)V", Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_ABSTRACT, INVOKER)));

        single(outcome, InjectionEngine.Status.APPLIED);
        Class<?> type = define(Map.of(HOST_INTERNAL, outcome.transformedClasses().get(HOST_INTERNAL)), HOST_INTERNAL);
        callStatic(type, "callRecord", new Class<?>[] {int.class}, 9);
        Field field = type.getDeclaredField("seen");
        field.setAccessible(true);
        assertEquals(9, field.getInt(null));
    }

    // ---------------------------------------------------------------- 缺字段/缺方法的拒绝理由

    @Test
    void absentFieldRefusalListsFieldsWithTheSameDescriptor() {
        // 真实形态：mojmap 名（renderables）打到 intermediary 宿主（field_22786）上，名字投影一断就长得像「字段不存在」。
        // 拒绝理由必须把同描述符的候选贴出来，读的人才知道该查映射表而不是查模组。
        byte[] hostBytes = TransformFixtures.classFile(HOST_INTERNAL, "java/lang/Object",
                List.of(new FieldSpec("field_22786", "Ljava/util/List;", Opcodes.ACC_PRIVATE)), List.of());
        InjectionEngine.Outcome outcome = transform(hostBytes, List.of(handler(
                "getRenderables", "()Ljava/util/List;", Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, ACCESSOR)));

        InjectionEngine.LedgerEntry entry = single(outcome, InjectionEngine.Status.REFUSED);
        assertEquals("ACCESSOR_FIELD_ABSENT", entry.code());
        assertTrue(entry.detail().contains("field_22786"), entry.detail());
        assertTrue(entry.detail().contains("映射"), entry.detail());
        assertTrue(entry.detail().contains("renderables"), entry.detail());
    }

    @Test
    void absentFieldRefusalSaysSoWhenNoFieldHasThatShape() {
        // 反例：连描述符都对不上时，理由必须说「形状本身就不对」，不许把「名字这一维」的提示照样贴一遍。
        byte[] hostBytes = TransformFixtures.classFile(HOST_INTERNAL, "java/lang/Object",
                List.of(new FieldSpec("other", "I", Opcodes.ACC_PRIVATE)), List.of());
        InjectionEngine.Outcome outcome = transform(hostBytes, List.of(handler(
                "getRenderables", "()Ljava/util/List;", Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, ACCESSOR)));

        InjectionEngine.LedgerEntry entry = single(outcome, InjectionEngine.Status.REFUSED);
        assertEquals("ACCESSOR_FIELD_ABSENT", entry.code());
        assertTrue(entry.detail().contains("形状本身就对不上"), entry.detail());
        assertFalse(entry.detail().contains("field_22786"), entry.detail());
    }

    @Test
    void absentInvokerTargetListsMethodsWithTheSameDescriptor() {
        byte[] hostBytes = TransformFixtures.classFile(HOST_INTERNAL, "java/lang/Object", List.of(),
                List.of(new MethodSpec("method_1234", "(I)I", Opcodes.ACC_PRIVATE, visitor -> {
                    visitor.visitInsn(Opcodes.ICONST_0);
                    visitor.visitInsn(Opcodes.IRETURN);
                })));
        InjectionEngine.Outcome outcome = transform(hostBytes, List.of(handler(
                "callConsume", "(I)I", Opcodes.ACC_PUBLIC, INVOKER)));

        InjectionEngine.LedgerEntry entry = single(outcome, InjectionEngine.Status.REFUSED);
        assertEquals("INVOKER_METHOD_ABSENT", entry.code());
        assertTrue(entry.detail().contains("method_1234"), entry.detail());
    }

    // ---------------------------------------------------------------- @Mutable / @Final

    @Test
    void mutableSetterStripsFinalFromTheFieldSoTheWriteIsLegal() throws Exception {
        // 上游 AccessorGeneratorFieldSetter.generate：mutable 时 targetField.access &= ~ACC_FINAL。
        byte[] hostBytes = finalFieldHost("count", "I");
        InjectionEngine.Outcome outcome = transform(hostBytes, List.of(new Handler(
                "setCount", "(I)V", Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT,
                List.of(ACCESSOR, MUTABLE), null)));

        InjectionEngine.LedgerEntry entry = single(outcome, InjectionEngine.Status.APPLIED);
        assertTrue(entry.site().contains("@Mutable"), entry.site());

        byte[] rewritten = outcome.transformedClasses().get(HOST_INTERNAL);
        assertEquals(0, fieldAccess(rewritten, "count") & Opcodes.ACC_FINAL,
                "带 @Mutable 的 setter 必须真的把目标字段的 ACC_FINAL 摘掉");

        Class<?> type = define(Map.of(HOST_INTERNAL, rewritten), HOST_INTERNAL);
        Object instance = instantiate(type);
        call(instance, "setCount", new Class<?>[] {int.class}, 7);
        Field field = type.getDeclaredField("count");
        field.setAccessible(true);
        assertEquals(7, field.getInt(instance), "摘掉 ACC_FINAL 之后这次写入必须真的生效");
    }

    @Test
    void setterOnAFinalFieldWithoutMutableIsGeneratedButSaysWhatWillHappen() {
        // 上游同形：照样生成，只打一条 DEBUG_VERBOSE 警告；运行期 PUTFIELD 会抛 IllegalAccessError。
        // 我们照做，并把后果写进台账那一行——既不误杀「声明了但从不调用」的模组，也不静默。
        byte[] hostBytes = finalFieldHost("count", "I");
        InjectionEngine.Outcome outcome = transform(hostBytes, List.of(handler(
                "setCount", "(I)V", Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, ACCESSOR)));

        InjectionEngine.LedgerEntry entry = single(outcome, InjectionEngine.Status.APPLIED);
        assertTrue(entry.detail().contains("IllegalAccessError"), entry.detail());
        assertTrue(entry.detail().contains("@Mutable"), entry.detail());
        byte[] rewritten = outcome.transformedClasses().get(HOST_INTERNAL);
        assertTrue((fieldAccess(rewritten, "count") & Opcodes.ACC_FINAL) != 0,
                "没有 @Mutable 就不许动目标字段的 ACC_FINAL");
    }

    @Test
    void finalAnnotationOnTheHandlerIsNotAFieldFinalityDeclaration() throws Exception {
        // 上游 @Final 在方法上是「优先级取最大」的标记，与目标字段的 final 无关。
        byte[] hostBytes = TransformFixtures.classFile(HOST_INTERNAL, "java/lang/Object",
                List.of(new FieldSpec("count", "I", Opcodes.ACC_PRIVATE)),
                List.of(new MethodSpec("<init>", "()V", Opcodes.ACC_PUBLIC, visitor -> {
                    visitor.visitVarInsn(Opcodes.ALOAD, 0);
                    visitor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
                    visitor.visitInsn(Opcodes.RETURN);
                })));
        InjectionEngine.Outcome outcome = transform(hostBytes, List.of(handler(
                "setCount", "(I)V", Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, ACCESSOR, FINAL)));

        InjectionEngine.LedgerEntry entry = single(outcome, InjectionEngine.Status.APPLIED);
        assertFalse(entry.detail().contains("IllegalAccessError"), entry.detail());

        Class<?> type = define(Map.of(HOST_INTERNAL, outcome.transformedClasses().get(HOST_INTERNAL)), HOST_INTERNAL);
        Object instance = instantiate(type);
        call(instance, "setCount", new Class<?>[] {int.class}, 11);
        Field field = type.getDeclaredField("count");
        field.setAccessible(true);
        assertEquals(11, field.getInt(instance));
    }

    private static byte[] finalFieldHost(String fieldName, String descriptor) {
        return TransformFixtures.classFile(HOST_INTERNAL, "java/lang/Object",
                List.of(new FieldSpec(fieldName, descriptor, Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL)),
                List.of(new MethodSpec("<init>", "()V", Opcodes.ACC_PUBLIC, visitor -> {
                    visitor.visitVarInsn(Opcodes.ALOAD, 0);
                    visitor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
                    visitor.visitVarInsn(Opcodes.ALOAD, 0);
                    visitor.visitInsn(Opcodes.ICONST_0);
                    visitor.visitFieldInsn(Opcodes.PUTFIELD, HOST_INTERNAL, fieldName, descriptor);
                    visitor.visitInsn(Opcodes.RETURN);
                })));
    }

    // ---------------------------------------------------------------- 静态形态

    @Test
    void staticGetterAndSetterReadAndWriteStaticFields() throws Exception {
        byte[] hostBytes = TransformFixtures.classFile(HOST_INTERNAL, "java/lang/Object",
                List.of(new FieldSpec("ticks", "I", Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC)), List.of());
        InjectionEngine.Outcome outcome = transform(hostBytes, List.of(
                handler("getTicks", "()I", Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_ABSTRACT, ACCESSOR),
                handler("setTicks", "(I)V", Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_ABSTRACT, ACCESSOR)));

        List<InjectionEngine.LedgerEntry> applied = outcome.of(InjectionEngine.Status.APPLIED);
        assertEquals(2, applied.size(), outcome.ledger().toString());
        assertTrue(applied.stream().anyMatch(entry -> entry.site().contains("GETSTATIC")), applied.toString());
        assertTrue(applied.stream().anyMatch(entry -> entry.site().contains("PUTSTATIC")), applied.toString());

        Class<?> type = define(Map.of(HOST_INTERNAL, outcome.transformedClasses().get(HOST_INTERNAL)), HOST_INTERNAL);
        callStatic(type, "setTicks", new Class<?>[] {int.class}, 5);
        assertEquals(5, callStatic(type, "getTicks", new Class<?>[] {}));
    }

    @Test
    void staticHandlerOnAnInstanceTargetIsRefused() {
        // 上游 AccessorGenerator.checkModifiers：处理器 static 而目标不是 static 是硬失败（没有接收者）。
        byte[] hostBytes = TransformFixtures.classFile(HOST_INTERNAL, "java/lang/Object",
                List.of(new FieldSpec("count", "I", Opcodes.ACC_PRIVATE)), List.of());
        InjectionEngine.Outcome outcome = transform(hostBytes, List.of(handler(
                "getCount", "()I", Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_ABSTRACT, ACCESSOR)));

        assertEquals("ACCESSOR_STATIC_MISMATCH", single(outcome, InjectionEngine.Status.REFUSED).code());
    }

    @Test
    void staticInvokerForwardsArgumentsAndReturnValue() throws Exception {
        byte[] hostBytes = TransformFixtures.classFile(HOST_INTERNAL, "java/lang/Object", List.of(),
                List.of(new MethodSpec("scale", "(I)I", Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, visitor -> {
                    visitor.visitVarInsn(Opcodes.ILOAD, 0);
                    visitor.visitInsn(Opcodes.ICONST_2);
                    visitor.visitInsn(Opcodes.IMUL);
                    visitor.visitInsn(Opcodes.IRETURN);
                })));
        InjectionEngine.Outcome outcome = transform(hostBytes, List.of(handler(
                "callScale", "(I)I", Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_ABSTRACT, INVOKER)));

        assertTrue(single(outcome, InjectionEngine.Status.APPLIED).site().contains("INVOKE"));
        Class<?> type = define(Map.of(HOST_INTERNAL, outcome.transformedClasses().get(HOST_INTERNAL)), HOST_INTERNAL);
        assertEquals(42, callStatic(type, "callScale", new Class<?>[] {int.class}, 21));
    }

    @Test
    void instanceInvokerOnAStaticTargetLoadsItsArgumentsFromSlotOne() throws Exception {
        // 上游允许「实例处理器转发静态方法」：不压 this，形参从槽位 1 起，调用走 INVOKESTATIC。
        byte[] hostBytes = TransformFixtures.classFile(HOST_INTERNAL, "java/lang/Object", List.of(),
                List.of(new MethodSpec("scale", "(I)I", Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, visitor -> {
                    visitor.visitVarInsn(Opcodes.ILOAD, 0);
                    visitor.visitInsn(Opcodes.ICONST_1);
                    visitor.visitInsn(Opcodes.IADD);
                    visitor.visitInsn(Opcodes.IRETURN);
                }),
                        new MethodSpec("<init>", "()V", Opcodes.ACC_PUBLIC, visitor -> {
                            visitor.visitVarInsn(Opcodes.ALOAD, 0);
                            visitor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V",
                                    false);
                            visitor.visitInsn(Opcodes.RETURN);
                        })));
        InjectionEngine.Outcome outcome = transform(hostBytes, List.of(handler(
                "callScale", "(I)I", Opcodes.ACC_PUBLIC, INVOKER)));

        single(outcome, InjectionEngine.Status.APPLIED);
        Class<?> type = define(Map.of(HOST_INTERNAL, outcome.transformedClasses().get(HOST_INTERNAL)), HOST_INTERNAL);
        Object instance = instantiate(type);
        assertEquals(8, call(instance, "callScale", new Class<?>[] {int.class}, 7));
    }

    @Test
    void setterAndGetterCarryWideValuesThroughBothSlots() throws Exception {
        // long/double 占两个槽位：setter 的形参在槽位 1 起、getter 的返回值也是两格，写错一处就是静默错值。
        byte[] hostBytes = TransformFixtures.classFile(HOST_INTERNAL, "java/lang/Object",
                List.of(new FieldSpec("total", "J", Opcodes.ACC_PRIVATE)),
                List.of(new MethodSpec("<init>", "()V", Opcodes.ACC_PUBLIC, visitor -> {
                    visitor.visitVarInsn(Opcodes.ALOAD, 0);
                    visitor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
                    visitor.visitInsn(Opcodes.RETURN);
                })));
        InjectionEngine.Outcome outcome = transform(hostBytes, List.of(
                handler("getTotal", "()J", Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, ACCESSOR),
                handler("setTotal", "(J)V", Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, ACCESSOR)));

        assertEquals(2, outcome.of(InjectionEngine.Status.APPLIED).size(), outcome.ledger().toString());
        Class<?> type = define(Map.of(HOST_INTERNAL, outcome.transformedClasses().get(HOST_INTERNAL)), HOST_INTERNAL);
        Object instance = instantiate(type);
        call(instance, "setTotal", new Class<?>[] {long.class}, 1L << 40);
        assertEquals(1L << 40, call(instance, "getTotal", new Class<?>[] {}),
                "两槽位的值必须原样往返，缺一格就是高位被截掉");
    }

    @Test
    void mutableSetterOnAStaticFinalFieldMakesTheWriteLegal() throws Exception {
        // 静态 final 字段与实例 final 字段在上游同一处置：@Mutable 摘 ACC_FINAL，写走 PUTSTATIC。
        byte[] hostBytes = TransformFixtures.classFile(HOST_INTERNAL, "java/lang/Object",
                List.of(new FieldSpec("limit", "I", Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL)),
                List.of(new MethodSpec("<clinit>", "()V", Opcodes.ACC_STATIC, visitor -> {
                    visitor.visitInsn(Opcodes.ICONST_3);
                    visitor.visitFieldInsn(Opcodes.PUTSTATIC, HOST_INTERNAL, "limit", "I");
                    visitor.visitInsn(Opcodes.RETURN);
                })));
        InjectionEngine.Outcome outcome = transform(hostBytes, List.of(new Handler(
                "setLimit", "(I)V", Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_ABSTRACT,
                List.of(ACCESSOR, MUTABLE), null)));

        assertTrue(single(outcome, InjectionEngine.Status.APPLIED).site().contains("PUTSTATIC"));
        byte[] rewritten = outcome.transformedClasses().get(HOST_INTERNAL);
        assertEquals(0, fieldAccess(rewritten, "limit") & Opcodes.ACC_FINAL);
        Class<?> type = define(Map.of(HOST_INTERNAL, rewritten), HOST_INTERNAL);
        callStatic(type, "setLimit", new Class<?>[] {int.class}, 9);
        Field field = type.getDeclaredField("limit");
        field.setAccessible(true);
        assertEquals(9, field.getInt(null));
    }

    // ---------------------------------------------------------------- 对象工厂

    @Test
    void factoryInvokerPassesConstructorArguments() throws Exception {
        // 上游 AccessorGeneratorObjectFactory：NEW → DUP → 形参 → INVOKESPECIAL <init> → ARETURN。
        byte[] hostBytes = TransformFixtures.classFile(HOST_INTERNAL, "java/lang/Object",
                List.of(new FieldSpec("value", "I", Opcodes.ACC_PRIVATE)),
                List.of(new MethodSpec("<init>", "(I)V", Opcodes.ACC_PUBLIC, visitor -> {
                    visitor.visitVarInsn(Opcodes.ALOAD, 0);
                    visitor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
                    visitor.visitVarInsn(Opcodes.ALOAD, 0);
                    visitor.visitVarInsn(Opcodes.ILOAD, 1);
                    visitor.visitFieldInsn(Opcodes.PUTFIELD, HOST_INTERNAL, "value", "I");
                    visitor.visitInsn(Opcodes.RETURN);
                })));
        InjectionEngine.Outcome outcome = transform(hostBytes, List.of(handler(
                "createHost", "(I)Lbench/Host;",
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_ABSTRACT, INVOKER)));

        single(outcome, InjectionEngine.Status.APPLIED);
        Class<?> type = define(Map.of(HOST_INTERNAL, outcome.transformedClasses().get(HOST_INTERNAL)), HOST_INTERNAL);
        Object created = callStatic(type, "createHost", new Class<?>[] {int.class}, 7);
        assertNotNull(created);
        Field field = type.getDeclaredField("value");
        field.setAccessible(true);
        assertEquals(7, field.getInt(created), "构造器形参必须原样透传");
    }
}
