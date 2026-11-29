package dev.unimute.host;

import java.util.List;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Fabric 侧的兼容垫片：模组声明的 {@code net.fabricmc.api.*} 类型由我们给出，不引入 fabric-loader。
 *
 * <p>Fabric 制品的入口类普遍写作 {@code implements net.fabricmc.api.ModInitializer}，
 * 这是 fabric-loader 里的类型。按「唯一主导原则」，fabric-loader 的 jar 只做参考数据、不进运行时 classpath，
 * 因此这些类型必须由宿自己在运行时定义——否则一个完全合法的模组会在链接阶段就 {@code NoClassDefFoundError}，
 * 被误判成模组自己的缺陷。
 *
 * <p>给出的是<b>接口与注解的形状</b>，不是 Fabric 的实现：{@code onInitialize()} 由
 * {@link EntrypointInvoker} 反射调用，实现权在我们这边。
 */
@dev.unimute.check.ExplicitAbstain(
        clause = "CLS-004",
        reason = "本类的 install 以 ClassNotFoundException 作为探测手段：类缺席是我们要定义它的理由，"
                + "不是要上报的失败；定义失败会抛 LinkageError 由调用方按装配故障处理，因此这里不产生拒绝记录")
public final class FabricCompat {

    /** 已经定义过的垫片类型（内部名）：同名类在同一加载器里只能定义一次。 */
    private static final java.util.Set<String> DEFINED = new java.util.HashSet<>();

    private static final String MOD_INITIALIZER = "net/fabricmc/api/ModInitializer";
    private static final String CLIENT_MOD_INITIALIZER = "net/fabricmc/api/ClientModInitializer";
    private static final String PRE_LAUNCH_ENTRYPOINT = "net/fabricmc/loader/api/entrypoint/PreLaunchEntrypoint";
    private static final String ENV_TYPE = "net/fabricmc/api/EnvType";
    private static final String ENVIRONMENT = "net/fabricmc/api/Environment";

    /** 宿主为 Fabric 制品提供的类型清单（二进制名），顺序固定，供报告与预检共用。 */
    public static final List<String> SUPPLIED_TYPES =
            List.of(MOD_INITIALIZER, CLIENT_MOD_INITIALIZER, PRE_LAUNCH_ENTRYPOINT, ENV_TYPE, ENVIRONMENT);

    private FabricCompat() {}

    /**
     * 把垫片全部定义进宿主加载器；已经定义过的同名类直接复用（同一个加载器里不能定义两次）。
     *
     * @return 实际定义的类数
     */
    public static int install(HostClassLoader loader) {
        int defined = 0;
        defined += install(loader, MOD_INITIALIZER, entrypointInterface(MOD_INITIALIZER, "onInitialize"));
        defined += install(
                loader, CLIENT_MOD_INITIALIZER, entrypointInterface(CLIENT_MOD_INITIALIZER, "onClientInitialize"));
        defined += install(
                loader, PRE_LAUNCH_ENTRYPOINT, entrypointInterface(PRE_LAUNCH_ENTRYPOINT, "onPreLaunch"));
        defined += install(loader, ENV_TYPE, envType());
        defined += install(loader, ENVIRONMENT, environmentAnnotation());
        return defined;
    }

    private static int install(HostClassLoader loader, String internalName, byte[] bytecode) {
        // 同一个加载器里同名类只能定义一次；用本类的记账判断，而不是「试着装载再吞掉 ClassNotFoundException」——
        // 探测缺席写成 catch 会把「该有却没有」和「本来就没有」混成一条静默路径。
        if (!DEFINED.add(internalName)) {
            return 0;
        }
        loader.define(internalName.replace('/', '.'), bytecode);
        return 1;
    }

    /** 入口点接口：只声明方法签名，谁实现由模组决定，调用由 {@link EntrypointInvoker} 负责。 */
    private static byte[] entrypointInterface(String internalName, String method) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(
                Opcodes.V1_8,
                Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT | Opcodes.ACC_INTERFACE,
                internalName,
                null,
                "java/lang/Object",
                null);
        writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, method, "()V", null, null)
                .visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** {@code EnvType} 枚举：模组在 {@code @Environment} 里分支时按值比较，因此必须是真枚举。 */
    private static byte[] envType() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(
                Opcodes.V1_8,
                Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL | Opcodes.ACC_SUPER | Opcodes.ACC_ENUM,
                ENV_TYPE,
                null,
                "java/lang/Enum",
                null);
        for (String constant : List.of("CLIENT", "SERVER")) {
            writer.visitField(
                            Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL | Opcodes.ACC_ENUM,
                            constant,
                            "L" + ENV_TYPE + ";",
                            null,
                            null)
                    .visitEnd();
        }
        writer.visitField(
                        Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL,
                        "$VALUES",
                        "[L" + ENV_TYPE + ";",
                        null,
                        null)
                .visitEnd();
        MethodVisitor values = writer.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "values", "()[L" + ENV_TYPE + ";", null, null);
        values.visitCode();
        values.visitFieldInsn(Opcodes.GETSTATIC, ENV_TYPE, "$VALUES", "[L" + ENV_TYPE + ";");
        values.visitMethodInsn(
                Opcodes.INVOKEVIRTUAL,
                "[L" + ENV_TYPE + ";",
                "clone",
                "()Ljava/lang/Object;",
                false);
        values.visitTypeInsn(Opcodes.CHECKCAST, "[L" + ENV_TYPE + ";");
        values.visitInsn(Opcodes.ARETURN);
        values.visitMaxs(0, 0);
        values.visitEnd();
        MethodVisitor valueOf = writer.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                "valueOf",
                "(Ljava/lang/String;)L" + ENV_TYPE + ";",
                null,
                null);
        valueOf.visitCode();
        valueOf.visitLdcInsn(org.objectweb.asm.Type.getObjectType(ENV_TYPE));
        valueOf.visitVarInsn(Opcodes.ALOAD, 0);
        valueOf.visitMethodInsn(
                Opcodes.INVOKESTATIC,
                "java/lang/Enum",
                "valueOf",
                "(Ljava/lang/Class;Ljava/lang/String;)Ljava/lang/Enum;",
                false);
        valueOf.visitTypeInsn(Opcodes.CHECKCAST, ENV_TYPE);
        valueOf.visitInsn(Opcodes.ARETURN);
        valueOf.visitMaxs(0, 0);
        valueOf.visitEnd();
        MethodVisitor clinit = writer.visitMethod(Opcodes.ACC_STATIC, "<clinit>", "()V", null, null);
        clinit.visitCode();
        for (int index = 0; index < 2; index++) {
            String constant = index == 0 ? "CLIENT" : "SERVER";
            clinit.visitTypeInsn(Opcodes.NEW, ENV_TYPE);
            clinit.visitInsn(Opcodes.DUP);
            clinit.visitLdcInsn(constant);
            clinit.visitIntInsn(Opcodes.BIPUSH, index);
            clinit.visitMethodInsn(
                    Opcodes.INVOKESPECIAL, ENV_TYPE, "<init>", "(Ljava/lang/String;I)V", false);
            clinit.visitFieldInsn(Opcodes.PUTSTATIC, ENV_TYPE, constant, "L" + ENV_TYPE + ";");
        }
        clinit.visitIntInsn(Opcodes.BIPUSH, 2);
        clinit.visitTypeInsn(Opcodes.ANEWARRAY, ENV_TYPE);
        clinit.visitInsn(Opcodes.DUP);
        clinit.visitInsn(Opcodes.ICONST_0);
        clinit.visitFieldInsn(Opcodes.GETSTATIC, ENV_TYPE, "CLIENT", "L" + ENV_TYPE + ";");
        clinit.visitInsn(Opcodes.AASTORE);
        clinit.visitInsn(Opcodes.DUP);
        clinit.visitInsn(Opcodes.ICONST_1);
        clinit.visitFieldInsn(Opcodes.GETSTATIC, ENV_TYPE, "SERVER", "L" + ENV_TYPE + ";");
        clinit.visitInsn(Opcodes.AASTORE);
        clinit.visitFieldInsn(Opcodes.PUTSTATIC, ENV_TYPE, "$VALUES", "[L" + ENV_TYPE + ";");
        clinit.visitInsn(Opcodes.RETURN);
        clinit.visitMaxs(0, 0);
        clinit.visitEnd();
        MethodVisitor constructor = writer.visitMethod(
                Opcodes.ACC_PRIVATE, "<init>", "(Ljava/lang/String;I)V", null, null);
        constructor.visitCode();
        constructor.visitVarInsn(Opcodes.ALOAD, 0);
        constructor.visitVarInsn(Opcodes.ALOAD, 1);
        constructor.visitVarInsn(Opcodes.ILOAD, 2);
        constructor.visitMethodInsn(
                Opcodes.INVOKESPECIAL, "java/lang/Enum", "<init>", "(Ljava/lang/String;I)V", false);
        constructor.visitInsn(Opcodes.RETURN);
        constructor.visitMaxs(0, 0);
        constructor.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** {@code @Environment(EnvType.CLIENT)}：注解保留到运行期，模组靠它声明侧别。 */
    private static byte[] environmentAnnotation() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(
                Opcodes.V1_8,
                Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT | Opcodes.ACC_INTERFACE | Opcodes.ACC_ANNOTATION,
                ENVIRONMENT,
                null,
                "java/lang/Object",
                new String[] {"java/lang/annotation/Annotation"});
        AnnotationVisitor retention = writer.visitAnnotation("Ljava/lang/annotation/Retention;", true);
        retention.visitEnum("value", "Ljava/lang/annotation/RetentionPolicy;", "RUNTIME");
        retention.visitEnd();
        AnnotationVisitor target = writer.visitAnnotation("Ljava/lang/annotation/Target;", true);
        AnnotationVisitor targets = target.visitArray("value");
        targets.visitEnum(null, "Ljava/lang/annotation/ElementType;", "TYPE");
        targets.visitEnd();
        target.visitEnd();
        MethodVisitor value = writer.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, "value", "()L" + ENV_TYPE + ";", null, null);
        value.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
