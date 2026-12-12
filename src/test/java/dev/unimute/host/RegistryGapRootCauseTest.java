package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 缺口行必须写出<b>首因</b>：r31 真机的 209 条注册缺口里，绝大多数只写着
 * {@code java.lang.ExceptionInInitializerError: null}——按规范那一层的 {@code getMessage()} 就是 {@code null}，
 * 真正的原因在 {@code getException()} 里，于是「工厂失败」这四个字谁也无法拿去补代码。
 *
 * <p>本文件钉住三件事，每条都走产品那条路（{@link RegistryBridge#deferred} → {@link RegistryBridge#land}，
 * 也就是 {@code LoaderMain} 落地时走的同一条 {@code landOne}）：
 *
 * <ol>
 *   <li>静态初始化抛 {@code RuntimeException("x-probe-token")} 的类，缺口行里能看到那个 token、类全名与 {@code <clinit>} 帧；</li>
 *   <li>{@code ExceptionInInitializerError} 包着 {@code NullPointerException("npe-layer-token")} 时，
 *       缺口行里能看到 NPE 那一层（外层 {@code EIEE} 也留着一份原样）；</li>
 *   <li>同一条首因只展开一次：首次 {@code #1 完整首因}，之后 {@code （同 #1）}，汇总里按首因分组计数。</li>
 * </ol>
 *
 * <p>夹具只装落地路径要反射的那几样原版类型（{@code class_2378} 的静态注册入口与自报键、{@code class_5321}
 * 的键位置、{@code class_2960} 标识符、{@code class_7923} 里的那张表），由 {@link FixtureLoader} 现场装入，
 * 不进测试源的类路径——那会把「夹具里没有原版注册表」这个既有前提从别的用例底下抽走。
 */
class RegistryGapRootCauseTest {

    /** 静态初始化就抛的探针：token 用来断言缺口行真的带上了首因，而不是一句「工厂失败」。 */
    private static final String BOOM_RUNTIME = "dev.unimute.host.RegistryGapRootCauseTest$BoomRuntime";

    private static final String BOOM_NPE = "dev.unimute.host.RegistryGapRootCauseTest$BoomNpe";

    /** 帧里的文件名是外层文件名（嵌套类与外壳同源文件），两个探针都在本文件里。 */
    private static final String SOURCE = "RegistryGapRootCauseTest.java:";

    /**
     * 静态初始化抛 {@code RuntimeException("x-probe-token")}：缺口行必须出现这个 token、抛出类全名与 {@code <clinit>} 帧。
     *
     * <p>断言的是**具体内容**（token + 类名 + 帧 + {@code <clinit>}），不是「消息非空」——后者在
     * {@code ExceptionInInitializerError: null} 这种形态上照样为真，正是这一轮要修的病。
     */
    @Test
    void staticInitializerFailureCarriesItsReasonIntoTheGapLine() {
        RegistryBridge.install();
        try {
            FixtureLoader fixture = new FixtureLoader(getClass().getClassLoader());
            RegistryBridge.deferred("probemod", "boom_runtime", fixture.registry(),
                    () -> initialize(BOOM_RUNTIME, fixture));

            RegistryBridge.Result result = RegistryBridge.land(fixture);

            assertEquals(1, result.gaps().size(), "一条落地失败必须恰好记一条缺口: " + result.gaps());
            String line = result.gaps().get(0).line();
            assertTrue(line.contains("java.lang.ExceptionInInitializerError"),
                    "外层 EIEE 必须留着——它是这条缺口的形态: " + line);
            assertTrue(line.contains("java.lang.RuntimeException: x-probe-token"),
                    "缺口行里没有首因的类与消息: " + line);
            assertTrue(line.contains("BoomRuntime.<clinit>(" + SOURCE), "缺口行里没有静态初始化那一帧: " + line);
            assertTrue(line.contains("BoomRuntime.boom(" + SOURCE), "首因帧里没有真正抛出的那一层: " + line);
        } finally {
            RegistryBridge.reset();
        }
    }

    /**
     * {@code ExceptionInInitializerError} 包着 {@code NullPointerException("npe-layer-token")}：
     * 缺口行必须能看到 NPE 那一层，而不是只写 {@code ExceptionInInitializerError: null}。
     */
    @Test
    void exceptionInInitializerErrorShowsTheInnerLayer() {
        RegistryBridge.install();
        try {
            FixtureLoader fixture = new FixtureLoader(getClass().getClassLoader());
            RegistryBridge.deferred("probemod", "boom_npe", fixture.registry(),
                    () -> initialize(BOOM_NPE, fixture));

            RegistryBridge.Result result = RegistryBridge.land(fixture);

            assertEquals(1, result.gaps().size(), "一条落地失败必须恰好记一条缺口: " + result.gaps());
            String line = result.gaps().get(0).line();
            assertTrue(line.contains("java.lang.ExceptionInInitializerError"),
                    "外层 EIEE 必须留着——它是这条缺口的形态: " + line);
            assertTrue(line.contains("java.lang.NullPointerException: npe-layer-token"),
                    "缺口行里看不到 NPE 那一层: " + line);
            assertTrue(line.contains("BoomNpe.<clinit>(" + SOURCE), "缺口行里没有 NPE 的抛出点: " + line);
        } finally {
            RegistryBridge.reset();
        }
    }

    /**
     * 同一条首因只展开一次：第一次 {@code #1} 带完整首因，第二次 {@code （同 #1）}，另一条首因才是 {@code #2}；
     * 汇总行给「按首因分组」的计数（两族、三条）。
     */
    @Test
    void sameRootCauseIsExpandedOnceAndGroupedInTheSummary() {
        RegistryBridge.install();
        try {
            FixtureLoader fixture = new FixtureLoader(getClass().getClassLoader());
            Object registry = fixture.registry();
            RegistryBridge.deferred("probemod", "repeat_a", registry, RegistryGapRootCauseTest::repeatFailure);
            RegistryBridge.deferred("probemod", "repeat_b", registry, RegistryGapRootCauseTest::repeatFailure);
            RegistryBridge.deferred("probemod", "other", registry, RegistryGapRootCauseTest::otherFailure);

            RegistryBridge.Result result = RegistryBridge.land(fixture);

            assertEquals(3, result.gaps().size(), "三条落地失败必须各记一条缺口: " + result.gaps());
            String first = result.gaps().get(0).line();
            String second = result.gaps().get(1).line();
            String third = result.gaps().get(2).line();
            assertTrue(first.contains("首因 #1 "), "第一条必须带序号与完整首因: " + first);
            assertTrue(first.contains("java.lang.IllegalStateException: repeat-token"), "第一条必须带首因的类与消息: " + first);
            assertTrue(second.contains("（同 #1）"), "同一条首因的第二次必须写「（同 #1）」: " + second);
            assertFalse(second.contains("repeat-token"), "第二次不许再贴一份完整首因: " + second);
            assertTrue(third.contains("首因 #2 "), "不同首因必须是新的一族: " + third);
            assertTrue(third.contains("java.lang.IllegalArgumentException: other-token"), "第二族必须带自己的消息: " + third);

            List<String> summary = RegistryBridge.rootCauseSummary();
            assertEquals(1, summary.size(), "分组计数必须恰好一行: " + summary);
            String line = summary.get(0);
            assertTrue(line.contains("groups=2"), "分组数不对: " + line);
            assertTrue(line.contains("total=3"), "条目总数不对: " + line);
            assertTrue(line.contains("×2 "), "同族计数没写出来: " + line);
            assertTrue(line.contains("×1 "), "另一族的计数没写出来: " + line);
        } finally {
            RegistryBridge.reset();
        }
    }

    /** 同一条首因的工厂：类与消息都相同，只有 lambda 的行号不同——那不该被算成两族。 */
    private static Object repeatFailure() {
        throw new IllegalStateException("repeat-token");
    }

    /** 另一族首因。 */
    private static Object otherFailure() {
        throw new IllegalArgumentException("other-token");
    }

    /** 触发探针类的静态初始化：失败以 {@code ExceptionInInitializerError} 的形式冒出来（与真机同形）。 */
    private static Object initialize(String binaryName, ClassLoader loader) {
        try {
            return Class.forName(binaryName, true, loader);
        } catch (ClassNotFoundException absent) {
            throw new IllegalStateException("夹具类不存在: " + binaryName, absent);
        }
    }

    /** 静态初始化抛 {@code RuntimeException} 的探针。 */
    static final class BoomRuntime {

        static {
            boom();
        }

        private static void boom() {
            throw new RuntimeException("x-probe-token");
        }
    }

    /** 静态初始化抛 {@code NullPointerException} 的探针：外层由 JVM 包成 {@code ExceptionInInitializerError}。 */
    static final class BoomNpe {

        static {
            boom();
        }

        private static void boom() {
            throw new NullPointerException("npe-layer-token");
        }
    }

    /**
     * 只装落地路径要反射的原版类型。表实例自报 {@code registryKeyName=minecraft:item}，
     * 并且能给出自己的键（{@code method_30517} → {@code class_5321.method_29177} → {@code minecraft:item}）——
     * {@code vanillaRegistries} 走的是后一条，两条都按产品代码里的名字给。
     */
    private static final class FixtureLoader extends ClassLoader {

        private final Map<String, byte[]> classes = new HashMap<>();

        FixtureLoader(ClassLoader parent) {
            super(parent);
            classes.put("net/minecraft/class_2960", identifier());
            classes.put("net/minecraft/class_5321", resourceKey());
            classes.put("net/minecraft/class_2378", registryInterface());
            classes.put("fixture/KeyStub", keyStub());
            classes.put("fixture/RegistryStub", registryStub());
            classes.put("net/minecraft/class_7923", builtinRegistries());
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            byte[] bytes = classes.get(name.replace('.', '/'));
            if (bytes == null) {
                return super.loadClass(name, resolve);
            }
            Class<?> loaded = findLoadedClass(name);
            if (loaded == null) {
                loaded = defineClass(name, bytes, 0, bytes.length);
            }
            if (resolve) {
                resolveClass(loaded);
            }
            return loaded;
        }

        /** 落地路径要的那张表实例（{@code class_7923.ITEMS}）。 */
        Object registry() {
            try {
                Class<?> builtin = Class.forName("net.minecraft.class_7923", true, this);
                Field field = builtin.getDeclaredField("ITEMS");
                field.setAccessible(true);
                return field.get(null);
            } catch (ReflectiveOperationException broken) {
                throw new IllegalStateException("夹具装不起来", broken);
            }
        }

        private static byte[] identifier() {
            ClassWriter writer = new ClassWriter(0);
            writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL, "net/minecraft/class_2960", null,
                    "java/lang/Object", null);
            writer.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL, "namespace", "Ljava/lang/String;", null, null)
                    .visitEnd();
            writer.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL, "path", "Ljava/lang/String;", null, null)
                    .visitEnd();
            MethodVisitor init = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>",
                    "(Ljava/lang/String;Ljava/lang/String;)V", null, null);
            init.visitCode();
            init.visitVarInsn(Opcodes.ALOAD, 0);
            init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
            init.visitVarInsn(Opcodes.ALOAD, 0);
            init.visitVarInsn(Opcodes.ALOAD, 1);
            init.visitFieldInsn(Opcodes.PUTFIELD, "net/minecraft/class_2960", "namespace", "Ljava/lang/String;");
            init.visitVarInsn(Opcodes.ALOAD, 0);
            init.visitVarInsn(Opcodes.ALOAD, 2);
            init.visitFieldInsn(Opcodes.PUTFIELD, "net/minecraft/class_2960", "path", "Ljava/lang/String;");
            init.visitInsn(Opcodes.RETURN);
            init.visitMaxs(2, 3);
            init.visitEnd();
            writer.visitEnd();
            return writer.toByteArray();
        }

        private static byte[] resourceKey() {
            ClassWriter writer = new ClassWriter(0);
            writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT | Opcodes.ACC_INTERFACE,
                    "net/minecraft/class_5321", null, "java/lang/Object", null);
            writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, "method_29177",
                    "()Ljava/lang/Object;", null, null).visitEnd();
            writer.visitEnd();
            return writer.toByteArray();
        }

        private static byte[] registryInterface() {
            ClassWriter writer = new ClassWriter(0);
            writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT | Opcodes.ACC_INTERFACE,
                    "net/minecraft/class_2378", null, "java/lang/Object", null);
            writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, "method_30517",
                    "()Ljava/lang/Object;", null, null).visitEnd();
            MethodVisitor register = writer.visitMethod(
                    Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "method_10230",
                    "(Lnet/minecraft/class_2378;Lnet/minecraft/class_2960;Ljava/lang/Object;)Ljava/lang/Object;",
                    null, null);
            register.visitCode();
            register.visitInsn(Opcodes.ACONST_NULL);
            register.visitInsn(Opcodes.ARETURN);
            register.visitMaxs(1, 3);
            register.visitEnd();
            writer.visitEnd();
            return writer.toByteArray();
        }

        private static byte[] keyStub() {
            ClassWriter writer = new ClassWriter(0);
            writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL, "fixture/KeyStub", null,
                    "java/lang/Object", new String[] {"net/minecraft/class_5321"});
            MethodVisitor init = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
            init.visitCode();
            init.visitVarInsn(Opcodes.ALOAD, 0);
            init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
            init.visitInsn(Opcodes.RETURN);
            init.visitMaxs(1, 1);
            init.visitEnd();
            MethodVisitor location = writer.visitMethod(Opcodes.ACC_PUBLIC, "method_29177",
                    "()Ljava/lang/Object;", null, null);
            location.visitCode();
            location.visitLdcInsn("minecraft:item");
            location.visitInsn(Opcodes.ARETURN);
            location.visitMaxs(1, 1);
            location.visitEnd();
            writer.visitEnd();
            return writer.toByteArray();
        }

        private static byte[] registryStub() {
            ClassWriter writer = new ClassWriter(0);
            writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL, "fixture/RegistryStub", null,
                    "java/lang/Object", new String[] {"net/minecraft/class_2378"});
            MethodVisitor init = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
            init.visitCode();
            init.visitVarInsn(Opcodes.ALOAD, 0);
            init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
            init.visitInsn(Opcodes.RETURN);
            init.visitMaxs(1, 1);
            init.visitEnd();
            MethodVisitor name = writer.visitMethod(Opcodes.ACC_PUBLIC, "registryKeyName", "()Ljava/lang/String;",
                    null, null);
            name.visitCode();
            name.visitLdcInsn("minecraft:item");
            name.visitInsn(Opcodes.ARETURN);
            name.visitMaxs(1, 1);
            name.visitEnd();
            MethodVisitor key = writer.visitMethod(Opcodes.ACC_PUBLIC, "method_30517", "()Ljava/lang/Object;",
                    null, null);
            key.visitCode();
            key.visitTypeInsn(Opcodes.NEW, "fixture/KeyStub");
            key.visitInsn(Opcodes.DUP);
            key.visitMethodInsn(Opcodes.INVOKESPECIAL, "fixture/KeyStub", "<init>", "()V", false);
            key.visitInsn(Opcodes.ARETURN);
            key.visitMaxs(2, 1);
            key.visitEnd();
            writer.visitEnd();
            return writer.toByteArray();
        }

        private static byte[] builtinRegistries() {
            ClassWriter writer = new ClassWriter(0);
            writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL, "net/minecraft/class_7923", null,
                    "java/lang/Object", null);
            writer.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL, "ITEMS",
                    "Lfixture/RegistryStub;", null, null).visitEnd();
            MethodVisitor init = writer.visitMethod(Opcodes.ACC_STATIC, "<clinit>", "()V", null, null);
            init.visitCode();
            init.visitTypeInsn(Opcodes.NEW, "fixture/RegistryStub");
            init.visitInsn(Opcodes.DUP);
            init.visitMethodInsn(Opcodes.INVOKESPECIAL, "fixture/RegistryStub", "<init>", "()V", false);
            init.visitFieldInsn(Opcodes.PUTSTATIC, "net/minecraft/class_7923", "ITEMS", "Lfixture/RegistryStub;");
            init.visitInsn(Opcodes.RETURN);
            init.visitMaxs(2, 0);
            init.visitEnd();
            writer.visitEnd();
            return writer.toByteArray();
        }
    }
}
