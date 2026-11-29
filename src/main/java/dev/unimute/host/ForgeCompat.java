package dev.unimute.host;

import java.util.List;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Forge 侧兼容垫片：模组以为自己在对 FML 说话，实际对话对象是我们。
 *
 * <p>只生成模组构造器/初始化期真正需要的类型，按「身份按来源格式作答」的原则：
 *
 * <ul>
 *   <li>{@code net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext}：{@code get().getModEventBus()}
 *       返回<b>我们自己的</b>事件总线垫片（{@link ForgeBusBridge}），不启动 FML；</li>
 *   <li>{@code net.minecraftforge.fml.ModLoadingContext} / {@code net.minecraftforge.fml.ModContainer}：
 *       给出宿主自己的容器句柄，{@code getModId()} 回答 {@code unimute}；</li>
 *   <li>{@code net.minecraftforge.eventbus.api.IEventBus}：总线接口；</li>
 *   <li>{@code net.minecraftforge.fml.common.Mod}：注解类型，供反射读取（不是实现）。</li>
 * </ul>
 *
 * <p>这些类型由本类用 ASM 生成、定义在模组能看见的宿主加载器里（{@link HostClassLoader}），
 * 因此不会在仓库里凭空多出一个 {@code net.minecraftforge} 源码目录——垫片属于我们，但它们的字节由我们
 * 在运行时给出，边界清楚。
 */
public final class ForgeCompat {

    private static final String IEVENT_BUS = "net/minecraftforge/eventbus/api/IEventBus";
    private static final String MOD_CONTAINER = "net/minecraftforge/fml/ModContainer";
    private static final String MOD_LOADING_CONTEXT = "net/minecraftforge/fml/ModLoadingContext";
    private static final String FML_CONTEXT = "net/minecraftforge/fml/javafmlmod/FMLJavaModLoadingContext";
    private static final String MOD_ANNOTATION = "net/minecraftforge/fml/common/Mod";
    private static final String BUS_SHIM = "dev/unimute/host/shims/ForgeEventBus";
    private static final String EXTENSION_POINTS = "dev/unimute/host/shims/ExtensionPoints";

    /** 宿主为 Forge 制品提供的类型清单（二进制名），顺序固定，供报告与预检共用。 */
    public static final List<String> SUPPLIED_TYPES =
            List.of(IEVENT_BUS, MOD_CONTAINER, MOD_LOADING_CONTEXT, FML_CONTEXT);

    private ForgeCompat() {}

    /**
     * 把垫片全部定义进宿主加载器；已经定义过的同名类直接复用（同一个加载器里不能定义两次）。
     *
     * @return 实际定义的类数
     */
    public static int install(ClassDefiner loader) {
        int defined = 0;
        // IEventBus 与它的实现（dev.unimute.host.shims.ForgeEventBus）是**源码类**，
        // 由宿主加载器独占定义（HostClassLoader#EXCLUSIVE_PREFIXES）——所有模组解析到同一个 Class 对象。
        // 这里再在模组加载器里生成一份，就会出现「同一个名字两个类」，跨模组的监听器互不相认。
        defined += install(loader, MOD_CONTAINER, modContainer());
        defined += install(loader, MOD_LOADING_CONTEXT, modLoadingContext());
        defined += install(loader, FML_CONTEXT, fmlContext());
        defined += install(loader, MOD_ANNOTATION, modAnnotation());
        return defined;
    }

    private static int install(ClassDefiner loader, String internalName, byte[] bytecode) {
        // 同名类已定义时 define 返回已加载的那个，因此重复安装是幂等的，不需要「试装载再看是否缺席」。
        loader.define(internalName.replace('/', '.'), bytecode);
        return 1;
    }

    private static byte[] eventBusInterface() {
        // 从零生成的垫片类：方法体全是直线代码（无跳转、无帧表），COMPUTE_MAXS 够用——
        // 这里没有会改变栈形的改写，也没有需要重算的 StackMapTable。
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(
                Opcodes.V1_8,
                Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT | Opcodes.ACC_INTERFACE,
                IEVENT_BUS,
                null,
                "java/lang/Object",
                null);
        writer.visitMethod(
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT,
                        "addListener",
                        "(Ljava/lang/Object;)V",
                        null,
                        null)
                .visitEnd();
        writer.visitMethod(
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT,
                        "addListener",
                        "([Ljava/lang/Object;)V",
                        null,
                        null)
                .visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 总线垫片：静态单例 + 两个 {@code addListener} 重载，全部落到 {@link ForgeBusBridge}。 */
    private static byte[] eventBusShim() {
        // 从零生成的垫片类：方法体全是直线代码（无跳转、无帧表），COMPUTE_MAXS 够用——
        // 这里没有会改变栈形的改写，也没有需要重算的 StackMapTable。
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(
                Opcodes.V1_8,
                Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                BUS_SHIM,
                null,
                "java/lang/Object",
                new String[] {IEVENT_BUS});
        writer.visitField(
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL,
                        "INSTANCE",
                        "L" + BUS_SHIM + ";",
                        null,
                        null)
                .visitEnd();
        staticSingleton(writer, BUS_SHIM);
        privateConstructor(writer);
        MethodVisitor single = writer.visitMethod(
                Opcodes.ACC_PUBLIC, "addListener", "(Ljava/lang/Object;)V", null, null);
        single.visitCode();
        single.visitVarInsn(Opcodes.ALOAD, 1);
        single.visitMethodInsn(
                Opcodes.INVOKESTATIC, "dev/unimute/host/ForgeBusBridge", "addListener", "(Ljava/lang/Object;)V", false);
        single.visitInsn(Opcodes.RETURN);
        single.visitMaxs(0, 0);
        single.visitEnd();
        MethodVisitor many = writer.visitMethod(
                Opcodes.ACC_PUBLIC, "addListener", "([Ljava/lang/Object;)V", null, null);
        many.visitCode();
        many.visitVarInsn(Opcodes.ALOAD, 1);
        many.visitMethodInsn(
                Opcodes.INVOKESTATIC, "dev/unimute/host/ForgeBusBridge", "addListener", "(Ljava/lang/Object;)V", false);
        many.visitInsn(Opcodes.RETURN);
        many.visitMaxs(0, 0);
        many.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 容器句柄：{@code getModId()} 回答 {@code unimute}——加载器自己也是一个模组。 */
    private static byte[] modContainer() {
        // 从零生成的垫片类：方法体全是直线代码（无跳转、无帧表），COMPUTE_MAXS 够用——
        // 这里没有会改变栈形的改写，也没有需要重算的 StackMapTable。
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(
                Opcodes.V1_8,
                Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                MOD_CONTAINER,
                null,
                "java/lang/Object",
                null);
        writer.visitField(
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL,
                        "INSTANCE",
                        "L" + MOD_CONTAINER + ";",
                        null,
                        null)
                .visitEnd();
        staticSingleton(writer, MOD_CONTAINER);
        privateConstructor(writer);
        MethodVisitor modId =
                writer.visitMethod(Opcodes.ACC_PUBLIC, "getModId", "()Ljava/lang/String;", null, null);
        modId.visitCode();
        modId.visitLdcInsn(ModList.LOADER_ID);
        modId.visitInsn(Opcodes.ARETURN);
        modId.visitMaxs(0, 0);
        modId.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** {@code ModLoadingContext.get()} 返回宿主自己的加载上下文。 */
    private static byte[] modLoadingContext() {
        // 从零生成的垫片类：方法体全是直线代码（无跳转、无帧表），COMPUTE_MAXS 够用——
        // 这里没有会改变栈形的改写，也没有需要重算的 StackMapTable。
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(
                Opcodes.V1_8,
                Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                MOD_LOADING_CONTEXT,
                null,
                "java/lang/Object",
                null);
        writer.visitField(
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL,
                        "INSTANCE",
                        "L" + MOD_LOADING_CONTEXT + ";",
                        null,
                        null)
                .visitEnd();
        staticSingleton(writer, MOD_LOADING_CONTEXT);
        privateConstructor(writer);
        for (String name : List.of("getContainer", "getActiveContainer")) {
            MethodVisitor container = writer.visitMethod(
                    Opcodes.ACC_PUBLIC, name, "()L" + MOD_CONTAINER + ";", null, null);
            container.visitCode();
            container.visitFieldInsn(Opcodes.GETSTATIC, MOD_CONTAINER, "INSTANCE", "L" + MOD_CONTAINER + ";");
            container.visitInsn(Opcodes.ARETURN);
            container.visitMaxs(0, 0);
            container.visitEnd();
        }
        // 上游 47.x：registerExtensionPoint(Class<? extends IExtensionPoint<T>>, Supplier<T>)。
        // 真实制品 cloth-config 的入口点构造器直接调它，缺这个方法就是 NoSuchMethodError 裸崩。
        // 登记进我们自己的表（ExtensionPoints），不返回假值、也不假装协商过版本。
        MethodVisitor register = writer.visitMethod(
                Opcodes.ACC_PUBLIC,
                "registerExtensionPoint",
                "(Ljava/lang/Class;Ljava/util/function/Supplier;)V",
                null,
                null);
        register.visitCode();
        register.visitVarInsn(Opcodes.ALOAD, 1);
        register.visitVarInsn(Opcodes.ALOAD, 2);
        register.visitMethodInsn(Opcodes.INVOKESTATIC, EXTENSION_POINTS, "register",
                "(Ljava/lang/Class;Ljava/util/function/Supplier;)V", false);
        register.visitInsn(Opcodes.RETURN);
        register.visitMaxs(0, 0);
        register.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** {@code FMLJavaModLoadingContext.get().getModEventBus()} 返回我们自己的总线。 */
    private static byte[] fmlContext() {
        // 从零生成的垫片类：方法体全是直线代码（无跳转、无帧表），COMPUTE_MAXS 够用——
        // 这里没有会改变栈形的改写，也没有需要重算的 StackMapTable。
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, FML_CONTEXT, null, "java/lang/Object", null);
        writer.visitField(
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL,
                        "INSTANCE",
                        "L" + FML_CONTEXT + ";",
                        null,
                        null)
                .visitEnd();
        staticSingleton(writer, FML_CONTEXT);
        privateConstructor(writer);
        MethodVisitor bus = writer.visitMethod(
                Opcodes.ACC_PUBLIC, "getModEventBus", "()L" + IEVENT_BUS + ";", null, null);
        bus.visitCode();
        bus.visitFieldInsn(Opcodes.GETSTATIC, BUS_SHIM, "INSTANCE", "L" + IEVENT_BUS + ";");
        bus.visitInsn(Opcodes.ARETURN);
        bus.visitMaxs(0, 0);
        bus.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** {@code @Mod} 注解类型：只供反射读取，不走实现。 */
    private static byte[] modAnnotation() {
        // 从零生成的垫片类：方法体全是直线代码（无跳转、无帧表），COMPUTE_MAXS 够用——
        // 这里没有会改变栈形的改写，也没有需要重算的 StackMapTable。
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(
                Opcodes.V1_8,
                Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT | Opcodes.ACC_INTERFACE | Opcodes.ACC_ANNOTATION,
                MOD_ANNOTATION,
                null,
                "java/lang/Object",
                new String[] {"java/lang/annotation/Annotation"});
        AnnotationVisitor retention =
                writer.visitAnnotation("Ljava/lang/annotation/Retention;", true);
        retention.visitEnum("value", "Ljava/lang/annotation/RetentionPolicy;", "RUNTIME");
        retention.visitEnd();
        AnnotationVisitor target = writer.visitAnnotation("Ljava/lang/annotation/Target;", true);
        AnnotationVisitor targets = target.visitArray("value");
        targets.visitEnum(null, "Ljava/lang/annotation/ElementType;", "TYPE");
        targets.visitEnd();
        target.visitEnd();
        MethodVisitor value = writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, "value", "()Ljava/lang/String;", null, null);
        value.visitAnnotationDefault().visit(null, "");
        value.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 私有构造器必须有真实的空实现体：缺 Code 属性的具体方法会让 JVM 直接抛 {@code ClassFormatError}。 */
    private static void privateConstructor(ClassWriter writer) {
        MethodVisitor constructor = writer.visitMethod(Opcodes.ACC_PRIVATE, "<init>", "()V", null, null);
        constructor.visitCode();
        constructor.visitVarInsn(Opcodes.ALOAD, 0);
        constructor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        constructor.visitInsn(Opcodes.RETURN);
        constructor.visitMaxs(0, 0);
        constructor.visitEnd();
    }

    /** 公共部分：{@code <clinit>} 造单例，{@code static get()} 取单例。 */
    private static void staticSingleton(ClassWriter writer, String internalName) {
        MethodVisitor clinit = writer.visitMethod(Opcodes.ACC_STATIC, "<clinit>", "()V", null, null);
        clinit.visitCode();
        clinit.visitTypeInsn(Opcodes.NEW, internalName);
        clinit.visitInsn(Opcodes.DUP);
        clinit.visitMethodInsn(Opcodes.INVOKESPECIAL, internalName, "<init>", "()V", false);
        clinit.visitFieldInsn(Opcodes.PUTSTATIC, internalName, "INSTANCE", "L" + internalName + ";");
        clinit.visitInsn(Opcodes.RETURN);
        clinit.visitMaxs(0, 0);
        clinit.visitEnd();
        MethodVisitor get = writer.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "get", "()L" + internalName + ";", null, null);
        get.visitCode();
        get.visitFieldInsn(Opcodes.GETSTATIC, internalName, "INSTANCE", "L" + internalName + ";");
        get.visitInsn(Opcodes.ARETURN);
        get.visitMaxs(0, 0);
        get.visitEnd();
    }
}
