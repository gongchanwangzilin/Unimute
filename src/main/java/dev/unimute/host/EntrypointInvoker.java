package dev.unimute.host;

import dev.unimute.failure.CapabilityGapCodes;
import dev.unimute.ir.UmIr;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.objectweb.asm.Type;

/**
 * 入口点执行：把 UMIR 里声明的入口点变成一次真实的调用。
 *
 * <p>UMIR 只描述「谁、在哪个插槽、哪个类的哪个方法」；这里负责剩下的部分：
 * 用 {@link ModClassLoader} 装载声明类、按描述符找方法（{@code name+descriptor} 精确匹配，
 * 沿父类与接口链查找）、实例入口点先用无参构造器实例化、带参入口点向
 * {@link EntrypointArgumentProvider} 取实参（与预检读同一份能力声明）。
 *
 * <p>失败一律带码（CLS-022），且「谁的责任」按证据形态分开：
 * 模组自己抛异常 / 类里没有这个方法 / 没有无参构造器 → {@code MOD_DEFECT}；
 * 宿主没有这个类、没有这个参数类型的实参来源 → {@code LOADER_DEFECT}（能力缺口）。
 *
 * <p>本类不打印探针、不写 stdout：入口点执行后模组自己打印的东西由宿主进程的 stdout 承接，
 * 这里只回答「这次调用真的发生了」这一事实（{@link Execution}）。
 */
public final class EntrypointInvoker {

    static final String COMPONENT = "entrypoint-executor";

    /** 「制品文件系统自证行」是否已经打过：一次运行只打一次，`HostBridge#reset()` 清掉。 */
    private static final java.util.concurrent.atomic.AtomicBoolean FILESYSTEMS_REPORTED =
            new java.util.concurrent.atomic.AtomicBoolean();

    /** 一次运行开始时清掉自证状态，否则第二次启动的日志里一行都没有。 */
    static void resetEvidence() {
        FILESYSTEMS_REPORTED.set(false);
        ModJarFileSystems.resetEvidence();
    }

    /** Kotlin 给每个类都打的注解（RUNTIME 保留）：按全名认，不在编译期依赖 Kotlin 运行时。 */
    private static final String KOTLIN_METADATA = "kotlin.Metadata";

    /** Kotlin {@code object} 的单例字段名（上游 kotlin 适配器取的就是它）。 */
    private static final String INSTANCE_FIELD = "INSTANCE";
    private static final String CONSTRUCTOR = "<init>";
    private static final String STATIC_INITIALIZER = "<clinit>";

    private final EntrypointArgumentProvider arguments;

    /**
     * @param arguments 入口点实参来源；预检与执行必须用同一份能力声明，因此这里不接受 null
     */
    public EntrypointInvoker(EntrypointArgumentProvider arguments) {
        this.arguments = Objects.requireNonNull(arguments, "arguments");
    }

    /** 一次成功的调用：插槽、声明类、方法名与描述符，都是 UMIR 里的原值，不加工。 */
    public record Execution(UmIr.Slot slot, String modId, String className, String methodName, String descriptor) {

        /** 一行可审计的执行记录：{@code modId@SLOT 类#方法描述符}。 */
        public String describe() {
            return modId + "@" + slot.name() + " " + className + "#" + methodName + descriptor;
        }
    }

    /**
     * 执行一个入口点。
     *
     * @throws ModClassLoader.HostFailureException 任何失败形态，携带具体码与归因
     */
    public Execution invoke(ModClassLoader loader, String modId, UmIr.Entrypoint entrypoint) {
        // 一次运行只打一次：第一个入口点执行前，把「制品文件系统开着几个」报出来。
        // 放在这里而不是装载处，是因为装载处没有「一次运行」的边界；入口点执行是模组第一次真正用文件系统的地方。
        if (FILESYSTEMS_REPORTED.compareAndSet(false, true)) {
            System.out.println(ModJarFileSystems.summaryLine());
        }
        Objects.requireNonNull(loader, "loader");
        Objects.requireNonNull(modId, "modId");
        Objects.requireNonNull(entrypoint, "entrypoint");
        if (STATIC_INITIALIZER.equals(entrypoint.methodName())) {
            throw malformed(
                    modId, entrypoint, "入口点方法名是 <clinit>：静态初始化器不能被当作入口点调用，它由类装载自动触发");
        }
        Type[] parameterTypes;
        try {
            parameterTypes = Type.getArgumentTypes(entrypoint.descriptor());
        } catch (IllegalArgumentException malformedDescriptor) {
            throw malformed(
                    modId,
                    entrypoint,
                    "描述符不是合法方法描述符: " + entrypoint.descriptor() + "（" + malformedDescriptor.getMessage() + "）");
        }

        Class<?> declared = loader.load(entrypoint.className());
        Class<?>[] parameters = parameterClasses(loader, modId, entrypoint, parameterTypes);
        // 实参能不能凑出来先判：那是我们的能力缺口（LOADER_DEFECT），比「模组方法不在」更该先说。
        // 顺序反过来会把「宿主喂不了参数」一路掩盖成「模组方法不存在」，玩家看到的是指责模组。
        Object[] supplied = CONSTRUCTOR.equals(entrypoint.methodName())
                ? new Object[0]
                : arguments(loader, modId, entrypoint, parameterTypes);
        // 构造器入口点（Forge @Mod 的常规形态）必须先于方法查找：反射的方法列表里没有 <init>，
        // 先查方法会让「构造器明明在」的制品被判成 ENTRYPOINT_METHOD_ABSENT，那是误报不是缺口。
        if (CONSTRUCTOR.equals(entrypoint.methodName())) {
            return construct(declared, loader, modId, entrypoint, parameters, supplied);
        }
        Method found = lookup(loader, modId, entrypoint, declared);
        if (found == null) {
            throw new ModClassLoader.HostFailureException(HostFailure.refuseModDefect(
                    modId,
                    HostFailure.ENTRYPOINT_METHOD_ABSENT,
                    "CLS-022",
                    "入口点 " + entrypoint.slot() + " 声明的 " + entrypoint.className() + "#"
                            + entrypoint.methodName() + entrypoint.descriptor()
                            + " 在类及其父类/接口链里不存在；声明与制品字节码不一致",
                    List.of(entrypoint.classEntry(), entrypoint.origin().pointer())));
        }
        Method method = found;
        Object instance = Modifier.isStatic(method.getModifiers())
                ? null
                : instantiate(declared, loader, modId, entrypoint);
        call(method, instance, loader, modId, entrypoint, supplied);
        return new Execution(
                entrypoint.slot(), modId, entrypoint.className(), entrypoint.methodName(), entrypoint.descriptor());
    }

    /**
     * 找入口点方法。反射读方法签名会把参数类型解析成 {@code Class}，宿主缺某个类型时 JVM 在这里抛
     * {@code NoClassDefFoundError}——那是我们的 API 缺口，不能让它裸逃到进程边界被读成「加载器崩了」。
     *
     * @return 找到的方法；没有同名同描述符的方法时返回 {@code null}
     */
    private static Method lookup(
            ModClassLoader loader, String modId, UmIr.Entrypoint entrypoint, Class<?> declared) {
        try {
            return findMethod(declared, entrypoint.methodName(), entrypoint.descriptor()).orElse(null);
        } catch (LinkageError broken) {
            throw new ModClassLoader.HostFailureException(ModClassLoader.classifyLinkage(
                    modId,
                    loader.jar(),
                    loader.getParent(),
                    broken,
                    "入口点 " + entrypoint.className() + "#" + entrypoint.methodName() + entrypoint.descriptor()
                            + " 的方法签名无法解析",
                    List.of(entrypoint.classEntry(), entrypoint.origin().pointer())));
        }
    }

    /** 描述符里的参数类型 → Class：类型解析不出来说明宿主缺这个类，按能力缺口拒绝。 */
    private static Class<?>[] parameterClasses(
            ModClassLoader loader, String modId, UmIr.Entrypoint entrypoint, Type[] parameterTypes) {
        Class<?>[] classes = new Class<?>[parameterTypes.length];
        for (int index = 0; index < parameterTypes.length; index++) {
            classes[index] = switch (parameterTypes[index].getSort()) {
                case Type.OBJECT -> loader.load(parameterTypes[index].getClassName());
                case Type.ARRAY -> arrayClass(loader, parameterTypes[index]);
                case Type.BOOLEAN -> boolean.class;
                case Type.BYTE -> byte.class;
                case Type.CHAR -> char.class;
                case Type.SHORT -> short.class;
                case Type.INT -> int.class;
                case Type.FLOAT -> float.class;
                case Type.LONG -> long.class;
                case Type.DOUBLE -> double.class;
                case Type.VOID -> throw malformed(modId, entrypoint, "描述符的参数列表中出现了 void");
                default -> throw malformed(
                        modId, entrypoint, "描述符参数类型无法解析: " + parameterTypes[index].getDescriptor());
            };
        }
        return classes;
    }

    private static Class<?> arrayClass(ModClassLoader loader, Type arrayType) {
        Class<?> component = arrayType.getElementType().getSort() == Type.OBJECT
                ? loader.load(arrayType.getElementType().getClassName())
                : primitive(arrayType.getElementType());
        return arrayClass(component, arrayType.getDimensions());
    }

    /**
     * 按维度数建数组类。
     *
     * <p>为什么维度要显式传：{@code Type.getElementType()} 剥掉的是**全部**维度，
     * {@code [[I} 的元素类型是 {@code I}。按「元素类型 + 一层数组」去构造，得到的是 {@code int[]}，
     * 而方法参数声明的是 {@code int[][]}——反射调用当场 {@code IllegalArgumentException}，
     * 且报错只说参数不匹配，不指向这里。
     */
    static Class<?> arrayClass(Class<?> component, int dimensions) {
        if (dimensions <= 0) {
            throw new IllegalArgumentException("数组维度必须为正: " + dimensions);
        }
        return java.lang.reflect.Array.newInstance(component, new int[dimensions]).getClass();
    }

    private static Class<?> primitive(Type type) {
        return switch (type.getSort()) {
            case Type.BOOLEAN -> boolean.class;
            case Type.BYTE -> byte.class;
            case Type.CHAR -> char.class;
            case Type.SHORT -> short.class;
            case Type.INT -> int.class;
            case Type.FLOAT -> float.class;
            case Type.LONG -> long.class;
            case Type.DOUBLE -> double.class;
            default -> throw new IllegalArgumentException("不是基本类型: " + type);
        };
    }

    /** 取实参：先问能力声明，再向来源要对象；两侧任一缺失都带码，绝不传 null 顶替。 */
    private Object[] arguments(
            ModClassLoader loader, String modId, UmIr.Entrypoint entrypoint, Type[] parameterTypes) {
        if (parameterTypes.length == 0) {
            return new Object[0];
        }
        List<String> missing = new ArrayList<>();
        for (Type parameterType : parameterTypes) {
            String typeName = EntrypointArgumentProvider.typeName(parameterType);
            if (!arguments.supplies(typeName)) {
                missing.add(typeName);
            }
        }
        if (!missing.isEmpty()) {
            throw new ModClassLoader.HostFailureException(HostFailure.refuseLoaderGap(
                    COMPONENT,
                    CapabilityGapCodes.Code.ENTRYPOINT_ARGUMENT_UNSUPPORTED.code(),
                    "CLS-004",
                    modId,
                    "入口点 " + entrypoint.className() + "#" + entrypoint.methodName() + entrypoint.descriptor()
                            + " 需要的参数类型 " + missing + " 不在宿主可提供清单内（宿主能提供: "
                            + new java.util.TreeSet<>(arguments.suppliedTypes()) + "），拒绝用占位对象顶替"));
        }
        try {
            Object[] supplied = arguments.argumentsFor(entrypoint.className(), entrypoint.descriptor());
            if (supplied.length != parameterTypes.length) {
                throw new ModClassLoader.HostFailureException(HostFailure.refuseLoaderGap(
                        COMPONENT,
                        HostFailure.ENTRYPOINT_ARGUMENT_SOURCE_MISSING,
                        "CLS-004",
                        modId,
                        "实参来源为 " + entrypoint.className() + entrypoint.descriptor() + " 返回了 "
                                + supplied.length + " 个对象，描述符要求 " + parameterTypes.length
                                + " 个：运行时与能力声明不一致"));
            }
            return supplied;
        } catch (IllegalArgumentException refused) {
            throw new ModClassLoader.HostFailureException(HostFailure.refuseLoaderGap(
                    COMPONENT,
                    CapabilityGapCodes.Code.ENTRYPOINT_ARGUMENT_UNSUPPORTED.code(),
                    "CLS-004",
                    modId,
                    "实参来源拒绝为 " + entrypoint.className() + entrypoint.descriptor() + " 提供对象: "
                            + refused.getMessage()));
        } catch (IllegalStateException missingSource) {
            throw new ModClassLoader.HostFailureException(HostFailure.refuseLoaderGap(
                    COMPONENT,
                    HostFailure.ENTRYPOINT_ARGUMENT_SOURCE_MISSING,
                    "CLS-004",
                    modId,
                    "宿主执行器没有安装实参来源: " + missingSource.getMessage()));
        }
    }

    /**
     * 实例入口点：先认 {@code object} 单例，再走无参构造器；构造器自己抛异常按模组缺陷定责。
     *
     * <p><b>为什么先认单例</b>：Kotlin 的 {@code object Foo : ModInitializer} 编译出来是「私有构造器 +
     * 公开静态 {@code INSTANCE} 字段」。只按 {@code getDeclaredConstructor()} 走，会有两种坏结果：
     * 私有构造器可访问时我们造出**第二个实例**（模组写在 object 里的状态从此分叉，乐观分支全错），
     * 构造器**真的不存在**时以 {@code ENTRYPOINT_CONSTRUCTOR_ABSENT}（MOD_DEFECT）失败——那是模组写错了；
     * 构造器**存在但不可访问**时以 {@code ENTRYPOINT_INACCESSIBLE}（LOADER_DEFECT）失败——那是我们的债
     * （主流加载器在这里做 {@code setAccessible}）。旧注释曾把这两件事都记成模组的错，那笔账已按原因拆开。
     * 上游 Fabric 的 kotlin 语言适配器就是取 {@code INSTANCE}，我们按同一形态判定，不猜。
     *
     * <p><b>判据（可证伪）</b>：类上有 {@code kotlin.Metadata} 注解**且**有一个公开静态、
     * 类型可赋给自己的 {@code INSTANCE} 字段。两个条件同时成立才当 Kotlin object——只看字段名会把普通单例
     * 类的构造路径换成取字段，那是把上游 Java 适配器的语义改掉了。
     */
    private static Object instantiate(
            Class<?> type, ModClassLoader loader, String modId, UmIr.Entrypoint entrypoint) {
        Optional<Object> singleton = kotlinObject(type);
        if (singleton.isPresent()) {
            return singleton.get();
        }
        boolean kotlinClass = hasKotlinMetadata(type);
        Constructor<?> constructor;
        try {
            constructor = type.getDeclaredConstructor();
        } catch (NoSuchMethodException absent) {
            if (kotlinClass) {
                throw new ModClassLoader.HostFailureException(HostFailure.refuseLoaderGap(
                        COMPONENT,
                        CapabilityGapCodes.Code.LANGUAGE_ADAPTER_UNSUPPORTED.code(),
                        "CLS-022",
                        modId,
                        "Kotlin 入口点 " + type.getName() + " 既没有无参构造器，也没有可用的 INSTANCE 单例字段："
                                + "上游靠 kotlin 语言适配器实例化的形态我们还没做完（这是能力缺口，不是模组写错）"));
            }
            throw new ModClassLoader.HostFailureException(HostFailure.refuseModDefect(
                    modId,
                    HostFailure.ENTRYPOINT_CONSTRUCTOR_ABSENT,
                    "CLS-022",
                    "实例入口点 " + type.getName() + " 没有无参构造器，宿主无法实例化后调用 "
                            + entrypoint.methodName() + entrypoint.descriptor(),
                    List.of(entrypoint.classEntry(), entrypoint.origin().pointer())));
        }
        if (!constructor.trySetAccessible()) {
            throw new ModClassLoader.HostFailureException(HostFailure.refuseLoaderGap(
                    COMPONENT,
                    HostFailure.ENTRYPOINT_INACCESSIBLE,
                    "CLS-022",
                    modId,
                    "入口点类 " + type.getName() + " 的无参构造器不可访问（模块或可见性限制）"));
        }
        try {
            return constructor.newInstance();
        } catch (InvocationTargetException thrown) {
            throw aware(loader, modId, entrypoint, "入口点类的构造器抛出异常", thrown.getCause());
        } catch (ReflectiveOperationException | LinkageError broken) {
            throw aware(loader, modId, entrypoint, "入口点类无法实例化", broken);
        }
    }

    /** 类上有没有 {@code kotlin.Metadata}：按注解全名认，不在编译期依赖 Kotlin 运行时。 */
    static boolean hasKotlinMetadata(Class<?> type) {
        for (java.lang.annotation.Annotation annotation : type.getDeclaredAnnotations()) {
            if (annotation.annotationType().getName().equals(KOTLIN_METADATA)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Kotlin {@code object} 的单例：公开静态 {@code INSTANCE} 字段，且类型可赋给入口点类本身。
     *
     * <p>读不到（没有这个字段、不是静态、不可访问、类型不符）就返回空——由调用方回落到构造器路径。
     * 这里不抛：它只是「这个类不是 object 形态」的一种回答，不是错误。
     */
    static Optional<Object> kotlinObject(Class<?> type) {
        if (!hasKotlinMetadata(type)) {
            return Optional.empty();
        }
        // 用「取字段表再筛」而不是 `getField` + catch：没有这个字段是**这个类不是 object 形态**的正常回答，
        // 不该靠异常表达；catch 里再返回默认值正是 SC002/SC004 要拦的形态（把「没读到」写成「没有」）。
        return java.util.Arrays.stream(type.getFields())
                .filter(candidate -> candidate.getName().equals(INSTANCE_FIELD))
                .filter(candidate -> Modifier.isStatic(candidate.getModifiers()))
                .filter(candidate -> type.isAssignableFrom(candidate.getType()))
                .findFirst()
                .flatMap(EntrypointInvoker::singletonValue);
    }

    /** 取静态单例字段的值；取不到（不可访问）是加载器视角的错误，必须抛而不是回落。 */
    private static Optional<Object> singletonValue(Field field) {
        try {
            return Optional.ofNullable(field.get(null));
        } catch (IllegalAccessException denied) {
            throw new IllegalStateException("Kotlin object 的 " + field.getDeclaringClass().getName() + "."
                    + INSTANCE_FIELD + " 不可访问（模块或可见性限制）：入口点无法取到那个唯一实例", denied);
        }
    }

    private static Execution construct(
            Class<?> type,
            ModClassLoader loader,
            String modId,
            UmIr.Entrypoint entrypoint,
            Class<?>[] parameters,
            Object[] supplied) {
        Constructor<?> constructor;
        try {
            constructor = type.getDeclaredConstructor(parameters);
        } catch (NoSuchMethodException absent) {
            throw new ModClassLoader.HostFailureException(HostFailure.refuseModDefect(
                    modId,
                    HostFailure.ENTRYPOINT_CONSTRUCTOR_ABSENT,
                    "CLS-022",
                    "构造器入口点 " + type.getName() + " 缺少 " + entrypoint.descriptor() + " 的构造器"
                            + "（构造器不继承，这一档只可能是不一致或无参形态对不上）",
                    List.of(entrypoint.classEntry(), entrypoint.origin().pointer())));
        }
        if (!constructor.trySetAccessible()) {
            throw new ModClassLoader.HostFailureException(HostFailure.refuseLoaderGap(
                    COMPONENT,
                    HostFailure.ENTRYPOINT_INACCESSIBLE,
                    "CLS-022",
                    modId,
                    "构造器入口点 " + type.getName() + entrypoint.descriptor() + " 不可访问"));
        }
        // 构造器入口点同样要在模组自己的上下文里跑（见 call 里那段理由）。
        Thread thread = Thread.currentThread();
        ClassLoader previousContext = thread.getContextClassLoader();
        thread.setContextClassLoader(loader);
        try {
            constructor.newInstance(supplied);
        } catch (InvocationTargetException thrown) {
            throw aware(loader, modId, entrypoint, "构造器入口点抛出异常", thrown.getCause());
        } catch (ReflectiveOperationException | LinkageError broken) {
            throw aware(loader, modId, entrypoint, "构造器入口点无法调用", broken);
        } finally {
            thread.setContextClassLoader(previousContext);
        }
        return new Execution(
                entrypoint.slot(), modId, entrypoint.className(), entrypoint.methodName(), entrypoint.descriptor());
    }

    private static void call(
            Method method,
            Object instance,
            ModClassLoader loader,
            String modId,
            UmIr.Entrypoint entrypoint,
            Object[] supplied) {
        if (!method.trySetAccessible()) {
            throw new ModClassLoader.HostFailureException(HostFailure.refuseLoaderGap(
                    COMPONENT,
                    HostFailure.ENTRYPOINT_INACCESSIBLE,
                    "CLS-022",
                    modId,
                    "入口点方法 " + method.getDeclaringClass().getName() + "#" + entrypoint.methodName()
                            + entrypoint.descriptor() + " 不可访问（不是 public 且无法开放反射访问）"));
        }
        // 上下文类加载器：入口点执行期间必须是**这个模组自己的加载器**。
        // 模组读自己 jar 里的资源（语言文件、配置模板、data/）普遍走
        // Thread.currentThread().getContextClassLoader().getResourceAsStream(...)，而这条线程的 TCCL
        // 在接缝里被设成宿主加载器——宿主加载器看不到任何模组 jar，那些读取会静默拿到 null，
        // 症状是模组入口点里一个 NPE，报错指向模组自己（与 CodeSource 位置为 null 同一族病）。
        Thread thread = Thread.currentThread();
        ClassLoader previousContext = thread.getContextClassLoader();
        thread.setContextClassLoader(loader);
        try {
            // 返回值（例如 Forge 的 main）不参与任何分配：调用发生过就是全部事实。
            method.invoke(instance, supplied);
        } catch (InvocationTargetException thrown) {
            throw aware(loader, modId, entrypoint, "入口点方法抛出异常", thrown.getCause());
        } catch (IllegalArgumentException mismatch) {
            throw new ModClassLoader.HostFailureException(HostFailure.refuseModDefect(
                    modId,
                    HostFailure.ENTRYPOINT_DESCRIPTOR_MALFORMED,
                    "CLS-022",
                    "入口点 " + entrypoint.className() + "#" + entrypoint.methodName() + entrypoint.descriptor()
                            + " 的实参与声明描述符不一致: " + mismatch.getMessage(),
                    List.of(entrypoint.classEntry(), entrypoint.origin().pointer())));
        } catch (IllegalAccessException refused) {
            throw new ModClassLoader.HostFailureException(HostFailure.refuseLoaderGap(
                    COMPONENT,
                    HostFailure.ENTRYPOINT_INACCESSIBLE,
                    "CLS-022",
                    modId,
                    "入口点方法 " + entrypoint.methodName() + entrypoint.descriptor() + " 拒绝反射调用: "
                            + refused.getMessage()));
        } catch (LinkageError broken) {
            throw aware(loader, modId, entrypoint, "入口点调用触发链接错误", broken);
        } finally {
            thread.setContextClassLoader(previousContext);
        }
    }

    /** 异常链里有没有原版引导守卫（{@code IllegalStateException: Not bootstrapped}）。 */
    static boolean notBootstrapped(Throwable thrown) {
        for (Throwable current = thrown; current != null; current = current.getCause()) {
            if (current instanceof IllegalStateException
                    && current.getMessage() != null
                    && current.getMessage().contains("Not bootstrapped")) {
                return true;
            }
            if (current.getCause() == current) {
                break;
            }
        }
        return false;
    }

    /**
     * 逃逸异常的可复核描述：**类型 + 消息 + 整条 cause 链 + 首帧与宿主帧**。
     *
     * <p><b>为什么必须有帧</b>：只打 {@code 类型: 消息} 时，{@code FileSystemNotFoundException: null} 这类
     * 「消息本身就是 null」的异常在日志里等于没有线索——读的人分不清是模组自己要读包内资源、还是我们给的
     * 类来源/资源 URL 不是它期待的形状。首帧说明「谁抛的」，模组帧说明「它当时在干什么」，我们的帧
     * （{@code HostClassLoader}/{@code ModClassLoader}）说明「是不是在我们这一侧折的」。
     *
     * <p>选帧规则：先取前 {@value #FRAME_LIMIT} 帧原文，再额外附上第一条属于宿主加载器的帧（如果不在前面出现过）。
     * 两条都缺时明说「无帧」，不许留空——空串与「没有栈」在读日志时长得一样。
     */
    static String describe(Throwable thrown) {
        if (thrown == null) {
            return "（没有异常对象）";
        }
        StringBuilder text = new StringBuilder(thrown.getClass().getName()).append(": ").append(thrown.getMessage());
        int depth = 0;
        for (Throwable cause = thrown.getCause(); cause != null && depth < CAUSE_LIMIT; cause = cause.getCause()) {
            text.append(" | cause=").append(cause.getClass().getName()).append(": ").append(cause.getMessage());
            if (cause.getCause() == cause) {
                break;
            }
            depth++;
        }
        StackTraceElement[] frames = thrown.getStackTrace();
        if (frames.length == 0) {
            return text.append(" | 无帧").toString();
        }
        int shown = Math.min(FRAME_LIMIT, frames.length);
        for (int i = 0; i < shown; i++) {
            text.append(" | at ").append(frames[i]);
        }
        if (frames.length > shown) {
            text.append(" | +").append(frames.length - shown).append("帧");
        }
        for (StackTraceElement frame : frames) {
            if (frame.getClassName().startsWith(LOADER_FRAME_PREFIX)) {
                text.append(" | loader=").append(frame);
                break;
            }
        }
        return text.toString();
    }

    /** {@code describe} 里「首几帧」的上限：够看出模组在干什么，又不至于把一行日志撑成一段。 */
    private static final int FRAME_LIMIT = 6;

    /** {@code cause} 链的上限：真实形态很少超过三层，多了是环。 */
    private static final int CAUSE_LIMIT = 4;

    /** 属于「我们这一侧」的帧前缀：命中它就把那一帧单独标出来（是不是在我们这里折的）。 */
    private static final String LOADER_FRAME_PREFIX = "dev.unimute.host.";

    /**
     * 把调用中逃出来的东西折成具体码：静态初始化失败 → {@code MOD_CLASS_INIT_FAILED}，
     * 链接错误 → {@code MOD_CLASS_LINK_FAILED}，其余（模组自己抛的）→ {@code ENTRYPOINT_INVOCATION_FAILED}。
     */
    private static ModClassLoader.HostFailureException aware(
            ModClassLoader loader, String modId, UmIr.Entrypoint entrypoint, String what, Throwable thrown) {
        String reference = "入口点 " + entrypoint.className() + "#" + entrypoint.methodName()
                + entrypoint.descriptor();
        // 判据：入口点执行的前提条件不满足时，归加载器缺陷，不归模组缺陷——前提是我们该负责的运行时状态。
        // 原版 Bootstrap 的守卫原文是 "Not bootstrapped"，而唯一调 Bootstrap.bootStrap() 的是
        // net.minecraft.client.main.Main（字节码 1170 处 invokestatic acs.a()），我们在这之前跑入口点。
        if (notBootstrapped(thrown)) {
            return new ModClassLoader.HostFailureException(HostFailure.refuseLoaderGap(
                    "entrypoint",
                    HostFailure.REGISTRY_NOT_BOOTSTRAPPED,
                    "CLS-022",
                    reference,
                    reference + " 执行时原版注册表未引导（运行路径未完成 Bootstrap.bootStrap()）："
                            + describe(thrown)));
        }
        // ExceptionInInitializerError 是 LinkageError 的子类：先判它，否则「静态初始化失败」永远被
        // 折成 MOD_CLASS_LINK_FAILED，下面那句 MOD_CLASS_INIT_FAILED 就成了永不产出的死分支。
        if (thrown instanceof ExceptionInInitializerError initializerFailed) {
            Throwable cause = initializerFailed.getCause() == null ? initializerFailed : initializerFailed.getCause();
            return new ModClassLoader.HostFailureException(HostFailure.refuseModDefect(
                    modId,
                    HostFailure.MOD_CLASS_INIT_FAILED,
                    "CLS-022",
                    reference + " 的静态初始化器抛出异常：" + cause.getClass().getName() + ": " + cause.getMessage(),
                    List.of(entrypoint.classEntry(), entrypoint.origin().pointer())));
        }
        if (thrown instanceof LinkageError broken) {
            return new ModClassLoader.HostFailureException(ModClassLoader.classifyLinkage(
                    modId,
                    loader.jar(),
                    loader.getParent(),
                    broken,
                    what + "（" + reference + "）",
                    List.of(entrypoint.classEntry(), entrypoint.origin().pointer())));
        }
        String description = what + "：" + describe(thrown);
        return new ModClassLoader.HostFailureException(HostFailure.refuseModDefect(
                modId,
                HostFailure.ENTRYPOINT_INVOCATION_FAILED,
                "CLS-022",
                reference + " 执行失败，" + description,
                List.of(entrypoint.classEntry(), entrypoint.origin().pointer())));
    }

    private static ModClassLoader.HostFailureException malformed(
            String modId, UmIr.Entrypoint entrypoint, String detail) {
        return new ModClassLoader.HostFailureException(HostFailure.refuseLoaderGap(
                COMPONENT,
                HostFailure.ENTRYPOINT_DESCRIPTOR_MALFORMED,
                "CLS-006",
                modId,
                "入口点 " + entrypoint.className() + "#" + entrypoint.methodName() + entrypoint.descriptor()
                        + " 的声明不合法：" + detail));
    }

    /** {@code name+descriptor} 精确匹配，沿父类链与已实现的接口（含父接口）查找。 */
    static Optional<Method> findMethod(Class<?> type, String name, String descriptor) {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            for (Method method : current.getDeclaredMethods()) {
                if (method.getName().equals(name) && Type.getMethodDescriptor(method).equals(descriptor)) {
                    return Optional.of(method);
                }
            }
        }
        for (Class<?> iface : allInterfaces(type)) {
            for (Method method : iface.getDeclaredMethods()) {
                if (method.getName().equals(name) && Type.getMethodDescriptor(method).equals(descriptor)) {
                    return Optional.of(method);
                }
            }
        }
        return Optional.empty();
    }

    private static Set<Class<?>> allInterfaces(Class<?> type) {
        Set<Class<?>> collected = new LinkedHashSet<>();
        Deque<Class<?>> pending = new ArrayDeque<>();
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            for (Class<?> iface : current.getInterfaces()) {
                pending.add(iface);
            }
        }
        while (!pending.isEmpty()) {
            Class<?> iface = pending.removeFirst();
            if (collected.add(iface)) {
                for (Class<?> parent : iface.getInterfaces()) {
                    pending.addLast(parent);
                }
            }
        }
        return collected;
    }
}
