package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 内置注入处理器只要会 {@code cancel()} 或 {@code setReturnValue(...)}，它的 {@code @Inject} 就必须写
 * {@code cancellable = true}。
 *
 * <p><b>为什么这条必须是静态用例。</b>第七轮真实启动死在
 * {@code CancellationException: The call method_29212()Ljava/util/Map; is not cancellable}：
 * `PackRepositoryHook` 两个处理器都写回返回值，注解却没声明可取消。这一档**编译过、单测过、只在真启动时炸**，
 * 而且炸点落在原版类的构造里（`class_310.<init>`），读日志的人第一眼根本看不出是我们的注解漏了一格。
 *
 * <p>扫的是**字节与注解原文**（ASM 读 {@code @Inject#cancellable} 元素 + 处理器方法体里的调用），不是源码字符串：
 * 源码里出现 `setReturnValue` 但没写进标注、或写着却走不到，这两种源码匹配都判不出来。
 *
 * <p>判据两向都验：漏写的合成夹具必须被判红，写对的必须判绿——只有一面的判据通常是从没触发过的那一面。
 */
class BuiltinHookCancellableDeclaredTest {

    private static final String CALLBACK = "org/spongepowered/asm/mixin/injection/callback/";
    private static final String INJECT = "Lorg/spongepowered/asm/mixin/injection/Inject;";
    private static final String BUILTIN_PACKAGE = "dev/unimute/host/builtin";

    @Test
    void everyBuiltinHandlerThatCancelsOrWritesBackDeclaresCancellable() throws IOException {
        List<String> offenders = new ArrayList<>();
        List<String> scanned = new ArrayList<>();
        for (String internal : builtinHookClasses()) {
            byte[] bytes = readClass(internal);
            if (bytes == null) {
                continue;
            }
            scanned.add(internal);
            offenders.addAll(offenders(internal, bytes));
        }
        // 下限写出处：今天 `host/builtin/` 顶层有 24 个类（25 个 .java，`packs/` 是子包不计），
        // 其中 14 个类带 `@Inject`（BootstrapHook、Chrome/作物七个 hook、InGameHudHook、LoadingOverlayHook、
        // LoadingPhaseHook、PackRepositoryHook、PlayerInteractHook、TitleScreenHook、WindowTitleHook）。
        // 少了就是枚举没走遍或有人删了类——两种情况都必须有人看一眼，所以两个数都断。
        assertTrue(scanned.size() >= 20,
                "扫到的内置处理器类太少（" + scanned.size() + "）：枚举走空了这条用例就是假绿，实际扫到 " + scanned);
        assertTrue(scannedWithInject(scanned) >= 10,
                "带 @Inject 的处理器类太少（" + scannedWithInject(scanned) + "）：判据附近没东西可判，实际扫到 " + scanned);
        assertEquals(List.of(), offenders,
                "这些处理器会 cancel()/setReturnValue() 却没在 @Inject 上声明 cancellable = true —— "
                        + "真启动时会抛 CancellationException（第七轮就是这么死的）");
    }

    @Test
    void theCheckerFlagsAFixtureWhoseAnnotationForgetsCancellable() {
        byte[] forgetful = handler(false);
        assertEquals(List.of("probe/Forgetful#onReturn"), offenders("probe/Forgetful", forgetful),
                "漏写的夹具必须被判红，否则这条判据永远不会响");
    }

    @Test
    void theCheckerAcceptsAFixtureThatDeclaresCancellable() {
        assertEquals(List.of(), offenders("probe/Declared", handler(true)),
                "写对的夹具必须绿——只有一面会响的判据证明不了任何事");
    }

    @Test
    void aHandlerThatNeverCancelsNeedsNoDeclaration() {
        assertEquals(List.of(), offenders("probe/Innocent", handler(false, false)),
                "不 cancel 也不回写的处理器不需要声明；把这一档也判红会把所有只读观察点逼成可取消");
    }

    // ---------------------------------------------------------------- 判据本体

    /** 找出「会 cancel/setReturnValue 而 @Inject 没写 cancellable=true」的处理器方法（{@code 类#方法}）。 */
    static List<String> offenders(String internalName, byte[] classBytes) {
        // 一个方法一格里攒状态：注解与方法体的访问先后由 ClassReader 决定，不能边读边判。
        java.util.Map<String, boolean[]> state = new java.util.LinkedHashMap<>();
        new ClassReader(classBytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor, String signature,
                    String[] exceptions) {
                boolean[] slot = state.computeIfAbsent(name + descriptor, unused -> new boolean[3]);
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public org.objectweb.asm.AnnotationVisitor visitAnnotation(String annotation, boolean visible) {
                        if (!INJECT.equals(annotation)) {
                            return null;
                        }
                        slot[0] = true;
                        return new org.objectweb.asm.AnnotationVisitor(Opcodes.ASM9) {
                            @Override
                            public void visit(String element, Object value) {
                                if ("cancellable".equals(element) && Boolean.TRUE.equals(value)) {
                                    slot[1] = true;
                                }
                            }
                        };
                    }

                    @Override
                    public void visitMethodInsn(int opcode, String owner, String method, String desc,
                            boolean isInterface) {
                        if (owner.startsWith(CALLBACK)
                                && ("cancel".equals(method) || "setReturnValue".equals(method))) {
                            slot[2] = true;
                        }
                    }
                };
            }
        }, 0);
        List<String> found = new ArrayList<>();
        for (java.util.Map.Entry<String, boolean[]> entry : state.entrySet()) {
            boolean[] slot = entry.getValue();
            if (slot[0] && slot[2] && !slot[1]) {
                String name = entry.getKey().substring(0, entry.getKey().indexOf('('));
                found.add(internalName + "#" + name);
            }
        }
        return List.copyOf(found);
    }

    /** 扫到的类里带 `@Inject` 的个数：只用于守卫（判据附近得有东西可判）。 */
    private static long scannedWithInject(List<String> classes) {
        long count = 0;
        for (String internal : classes) {
            try {
                byte[] bytes = readClass(internal);
                if (bytes != null && readsAsHook(bytes)) {
                    count++;
                }
            } catch (IOException unreadable) {
                throw new java.io.UncheckedIOException("读不出 " + internal + " 的字节", unreadable);
            }
        }
        return count;
    }

    /** 这个类的字节里有没有 `@Inject` 注解（只要出现一次就算）。 */
    private static boolean readsAsHook(byte[] classBytes) {
        boolean[] found = {false};
        new ClassReader(classBytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor, String signature,
                    String[] exceptions) {
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public org.objectweb.asm.AnnotationVisitor visitAnnotation(String annotation, boolean visible) {
                        if (INJECT.equals(annotation)) {
                            found[0] = true;
                        }
                        return null;
                    }
                };
            }
        }, 0);
        return found[0];
    }

    // ---------------------------------------------------------------- 枚举与读取

    /**
     * 内置处理器类的**编译产物目录**：`<main classes>/dev/unimute/host/builtin/*.class`。
     *
     * <p>为什么不用 classpath 资源枚举：第一发 CI 上只找到 4 个类（`getResource` 在测试运行期指向的那份
     * 位置并不包含全部），于是守卫「扫到的类太少就红」当场响了——那是对的，修的方向是**让枚举真的走遍**，
     * 不是降阈值。这里直接定位产品类的 code source（Gradle 下就是 `build/classes/java/main/`），
     * 从那里逐个读，扫到几个就报几个。
     */
    private static List<String> builtinHookClasses() throws IOException {
        java.security.CodeSource source = InjectionWiring.class.getProtectionDomain().getCodeSource();
        java.nio.file.Path root = java.nio.file.Path.of(java.net.URI.create(
                source.getLocation().toString()));
        java.nio.file.Path packageDir = root.resolve(BUILTIN_PACKAGE);
        List<String> classes = new ArrayList<>();
        try (java.util.stream.Stream<java.nio.file.Path> stream = java.nio.file.Files.list(packageDir)) {
            stream.filter(path -> path.getFileName().toString().endsWith(".class"))
                    .map(path -> path.getFileName().toString())
                    .filter(name -> !name.contains("$"))
                    .sorted()
                    .forEach(name -> classes.add(BUILTIN_PACKAGE + "/" + name.substring(0, name.length() - 6)));
        }
        System.out.println("BUILTIN-HOOKS scanned=" + classes.size() + " from=" + packageDir + " classes="
                + classes.stream().map(name -> name.substring(name.lastIndexOf('/') + 1)).toList());
        return List.copyOf(classes);
    }

    /** 产品类的编译产物根目录（Gradle 下是 `build/classes/java/main/`）。 */
    private static java.nio.file.Path mainClassesRoot() {
        return java.nio.file.Path.of(java.net.URI.create(
                InjectionWiring.class.getProtectionDomain().getCodeSource().getLocation().toString()));
    }

    /**
     * 读一个产品类的字节：**优先从编译产物目录读**，读不到才回落 classpath。
     *
     * <p>回落那一支是为了让「目录不在」时给出空结果而不是假绿——真正的守卫是上面那两个数。
     */
    private static byte[] readClass(String internalName) throws IOException {
        java.nio.file.Path compiled = mainClassesRoot().resolve(internalName + ".class");
        if (java.nio.file.Files.isRegularFile(compiled)) {
            return java.nio.file.Files.readAllBytes(compiled);
        }
        try (InputStream in = BuiltinHookCancellableDeclaredTest.class.getClassLoader()
                .getResourceAsStream(internalName + ".class")) {
            return in == null ? null : in.readAllBytes();
        }
    }

    // ---------------------------------------------------------------- 合成夹具

    private static byte[] handler(boolean cancellable) {
        return handler(cancellable, true);
    }

    /** 一个 {@code @Inject} + 处理器方法；{@code writesBack=false} 时方法体只做观察。 */
    private static byte[] handler(boolean cancellable, boolean writesBack) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, "probe/Forgetful", null,
                "java/lang/Object", null);
        MethodVisitor method = writer.visitMethod(Opcodes.ACC_PUBLIC, "onReturn",
                "(Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable;)V", null, null);
        org.objectweb.asm.AnnotationVisitor inject =
                method.visitAnnotation(INJECT, true);
        if (cancellable) {
            inject.visit("cancellable", Boolean.TRUE);
        }
        inject.visitEnd();
        method.visitCode();
        if (writesBack) {
            method.visitVarInsn(Opcodes.ALOAD, 1);
            method.visitInsn(Opcodes.ACONST_NULL);
            method.visitMethodInsn(Opcodes.INVOKEVIRTUAL,
                    CALLBACK + "CallbackInfoReturnable", "setReturnValue", "(Ljava/lang/Object;)V", false);
        }
        method.visitInsn(Opcodes.RETURN);
        method.visitMaxs(0, 2);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
