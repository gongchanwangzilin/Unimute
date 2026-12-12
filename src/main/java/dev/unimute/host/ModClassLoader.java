package dev.unimute.host;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.security.CodeSource;
import java.security.ProtectionDomain;
import java.security.cert.Certificate;
import java.util.List;
import java.util.Objects;

/**
 * 每个模组一份的独立类加载器：制品里的类只在这里定义，因此两个模组可以各自带一份同名类而互不覆盖。
 *
 * <p>可见性顺序是父优先（{@link URLClassLoader} 的默认语义），理由是宿主与模组必须看到<b>同一份</b>
 * 宿主 API 类——如果让模组自带副本优先，「模组实现的接口」与「我们用来反射调用的接口」会是两个不同的
 * {@code Class} 对象，反射会以 {@code IllegalArgumentException} 收场。代价是模组自带的库副本会被宿主
 * 已加载的版本遮蔽；这是 v1 的声明边界，不是静默行为：{@link #open} 的调用方在文档里写明。
 *
 * <p>失败一律折算成 {@link HostFailure}，不把 {@code ClassNotFoundException} / {@code NoClassDefFoundError}
 * 抛给调用点：
 * <ul>
 *   <li>类既不在制品里、也不在父加载器可见范围内 → {@link HostFailure#MOD_CLASS_UNRESOLVED}（CLS-004：
 *       证据不足以判定是模组缺依赖还是宿主缺 API，默认拒绝并归加载器缺陷）；</li>
 *   <li>类在制品里但 JVM 拒绝装载/链接 → {@link HostFailure#MOD_CLASS_LINK_FAILED}（缺陷在制品内部）。</li>
 * </ul>
 *
 * <p>本类只做装载，不触发静态初始化：{@link #load} 用 {@code initialize=false}，
 * 静态初始化器的失败留给入口点调用方按 {@link HostFailure#MOD_CLASS_INIT_FAILED} 定责——
 * 「装载失败」和「模组自己的 {@code <clinit>} 抛异常」是两种事实，不能混成一个码。
 */
public final class ModClassLoader extends URLClassLoader implements ClassDefiner {

    private static final String COMPONENT = "class-loading";
    private static final String CLAUSE = "CLS-004";

    /** 没有登记来源格式（旧工厂、测试里的构造）：判据必须能把它与真实格式区分开。 */
    static final String UNKNOWN_SOURCE = "unknown";

    private final String modId;

    /**
     * 这个模组制品的**来源格式**（{@code fabric} / {@code forge} / {@code neoforge}，UMIR 的 {@code sourceLoader}）。
     *
     * <p>为什么加载器要带着它：同名类同时出现在两个制品里时，「能不能合并」取决于<em>来源格式</em>——
     * 同一格式的两件各自声明同名类，说明模组之间打架（拒绝）；不同格式的两件带着逐字节相同的类，
     * 那是同一份库被打进两个制品（可以合并）。没有这一维，「冲突」与「同一份库」分不开。
     */
    private final String sourceLoader;

    private final Path jar;

    /**
     * 本加载器定义的所有类都挂这一份域：**有位置、无证书**。
     *
     * <p><b>为什么非挂不可。</b>不挂域时 JVM 给类一个「位置为 null」的 {@code CodeSource}，
     * 而「读自己 jar 在哪」是生态里的常见写法
     * （{@code getProtectionDomain().getCodeSource().getLocation()} 找同目录的配置/资源/附属 jar）。
     * 那一行在入口点第一次执行时就是 {@code NullPointerException: Cannot invoke "java.net.URL.toString()"
     * because the return value of "java.security.CodeSource.getLocation()" is null}——
     * 报错指向模组，而事实是我们没给它位置。
     *
     * <p>证书一律 {@code null}（不是空数组）：{@code getCertificates()} 因此是 {@code null}，
     * {@code getSigners()} 也是 {@code null}，与 {@link HostClassLoader} 那条「不做签名语义」的口径一致。
     */
    private final ProtectionDomain protectionDomain;
    /** 这个加载器服务哪些类、每类字节是什么：**唯一一份**，由 {@link LoadClassSet} 持有。 */
    private final LoadClassSet classes;

    private ModClassLoader(String modId, String sourceLoader, Path jar, ClassLoader parent, LoadClassSet classes)
            throws IOException {
        super("mod:" + modId, new URL[] {jar.toUri().toURL()}, parent);
        this.modId = modId;
        this.sourceLoader = sourceLoader;
        this.jar = jar;
        this.classes = classes;
        this.protectionDomain = new ProtectionDomain(
                new CodeSource(jar.toUri().toURL(), (Certificate[]) null), null);
        // 把制品打开成 jar: 文件系统并**留到本加载器关闭**：模组写 `Paths.get(<自己 jar 的 URI>)`
        // （真机 r27 的 touhou_little_maid）时，那条路径要求这个 URI 的 zipfs 已经存在。
        // 上游 Forge 在模组发现阶段就开着（SecureJar），模组正依赖这一点。
        ModJarFileSystems.acquire(jar);
    }

    /**
     * 打开一个模组的独立加载器。
     *
     * @param parent 宿主 API 的可见来源；模组类一旦引用它，解析结果必须与宿主自己用的是同一个 Class 对象
     */
    public static ModClassLoader open(String modId, Path jar, ClassLoader parent) throws IOException {
        Objects.requireNonNull(modId, "modId");
        Objects.requireNonNull(jar, "jar");
        Objects.requireNonNull(parent, "parent");
        if (!jar.toFile().isFile()) {
            throw new IOException("模组制品不存在或不是普通文件: " + jar.getFileName());
        }
        return new ModClassLoader(modId, UNKNOWN_SOURCE, jar, parent, LoadClassSet.ofJar(jar));
    }

    /**
     * 用调用方已经建好的类集合打开加载器：生产路径要把 {@link LoaderPipeline} 建的那一份交进来，
     * 这样「注入看得见的类」与「加载器能定义的类」是同一个集合，而不是各取一次。
     */
    public static ModClassLoader open(String modId, Path jar, ClassLoader parent, LoadClassSet classes)
            throws IOException {
        Objects.requireNonNull(modId, "modId");
        Objects.requireNonNull(jar, "jar");
        Objects.requireNonNull(parent, "parent");
        Objects.requireNonNull(classes, "classes");
        if (!jar.toFile().isFile()) {
            throw new IOException("模组制品不存在或不是普通文件: " + jar.getFileName());
        }
        return new ModClassLoader(modId, UNKNOWN_SOURCE, jar, parent, classes);
    }

    /**
     * 带上来源格式打开加载器：生产路径用它。
     *
     * <p>不填来源格式的旧工厂仍然可用（{@link #UNKNOWN_SOURCE}），那种加载器与别的加载器之间
     * 只能按字节比较判「能不能合并」——把「不知道」当成「同一格式」会把真正的模组间冲突降级。
     *
     * @param sourceLoader UMIR 的 {@code sourceLoader}：{@code fabric} / {@code forge} / {@code neoforge}
     */
    public static ModClassLoader open(String modId, String sourceLoader, Path jar, ClassLoader parent,
            LoadClassSet classes) throws IOException {
        Objects.requireNonNull(modId, "modId");
        Objects.requireNonNull(sourceLoader, "sourceLoader");
        Objects.requireNonNull(jar, "jar");
        Objects.requireNonNull(parent, "parent");
        Objects.requireNonNull(classes, "classes");
        if (!jar.toFile().isFile()) {
            throw new IOException("模组制品不存在或不是普通文件: " + jar.getFileName());
        }
        return new ModClassLoader(modId, sourceLoader, jar, parent, classes);
    }

    /** 来源格式；没有登记时是 {@link #UNKNOWN_SOURCE}。 */
    public String sourceLoader() {
        return sourceLoader;
    }

    public String modId() {
        return modId;
    }

    /** 该模组被装载的制品（只用于诊断，不进入任何可比输出）。 */
    public Path jar() {
        return jar;
    }

    /**
     * 这个加载器能服务的**全部**类（内部名，如 {@code net/minecraft/client/Minecraft}）。
     *
     * <p>委托给 {@link LoadClassSet#internalNames()}：整集只有一份，就是 pipeline 建的那一份。
     * 这里不枚举文件——注入与预检必须在任何类被 define 之前就看到整集，从加载器自己拼出来的集合
     * 会把首轮注入变成「看不见」。
     */
    public java.util.Set<String> loadedClassNames() {
        return classes.internalNames();
    }

    /**
     * 这个加载器服务的某个类的字节。
     *
     * <p>约定：**查不到返回 {@code null}**（与 {@code ClassLoader#getResourceAsStream} 一族同一风格），
     * 不抛——调用方要先能问「有没有」。整集里有、却取不到字节是两份视图不一致，{@link LoadClassSet#bytesOf}
     * 会显式失败；想分辨三种结局用 {@link LoadClassSet#lookup(String)}。
     */
    public byte[] classBytesOf(String internalName) {
        java.util.Objects.requireNonNull(internalName, "internalName");
        return classes.bytesOf(internalName);
    }

    /** 这个加载器用的类集合（自证行要报条数；生产路径与它同一份）。 */
    LoadClassSet classSet() {
        return classes;
    }

    /**
     * 这个加载器的类集合里是否有这个类；回答「类该在制品里却没在」与「宿主没有这个类」的区别。
     *
     * <p>判据是**类集合**，不是 {@code findResource}：嵌套制品（{@code a.jar!/META-INF/jarjar/b.jar}）的类
     * 不在外层 jar 的条目里，用 {@code findResource} 会把整层内嵌模组的类全判成「不在制品内」——
     * 真机上四个 JiJ 模块的 {@code present=} 因此只有外层那一个为 {@code true}。
     */
    public boolean contains(String binaryName) {
        return classes.lookup(binaryName.replace('.', '/')) instanceof LoadClassSet.Lookup.Found;
    }

    /**
     * 按二进制名装载（不初始化）。
     *
     * @throws HostFailureException 装载失败，携带 {@link HostFailure#MOD_CLASS_UNRESOLVED} 或
     *                              {@link HostFailure#MOD_CLASS_LINK_FAILED}
     */
    public Class<?> load(String binaryName) {
        Objects.requireNonNull(binaryName, "binaryName");
        try {
            return Class.forName(binaryName, false, this);
        } catch (ClassNotFoundException missing) {
            throw new HostFailureException(HostFailure.refuseLoaderGap(
                    COMPONENT,
                    HostFailure.MOD_CLASS_UNRESOLVED,
                    CLAUSE,
                    modId,
                    "模组 " + modId + " 引用的类 " + binaryName + " 既不在制品内，也不在父加载器可见范围内："
                            + "宿主当前没有提供这个类（能力缺口），拒绝继续执行而不是让 JVM 抛裸的 "
                            + "NoClassDefFoundError"));
        } catch (LinkageError broken) {
            throw new HostFailureException(classifyLinkage(
                    modId,
                    jar,
                    getParent(),
                    broken,
                    "模组 " + modId + " 的类 " + binaryName + " 在装载/链接阶段被 JVM 拒绝",
                    java.util.List.of(binaryName.replace('.', '/') + ".class")));
        }
    }

    /**
     * 从**本加载器自己的类集合**定义这个类，不委托父加载器（不初始化）。
     *
     * <p>为什么不能在这里用 {@link #load(String)}：宿主加载器解析「游戏类引用了模组类」时要问到这里
     * （{@code HostClassLoader#loadClass} 的兜底 → 模组那一级），而 {@code load} 走
     * {@code Class.forName(…, this)}，它会<b>先委托父加载器</b>（宿主加载器），宿主加载器又回头问模组——
     * 同一个名字在同一线程上你来我往，结局是栈耗尽而不是装载成功。真机形态：
     * Sodium 的 {@code VertexSorters} 被注入进 {@code class_8251.method_49906}，
     * 而 {@code class_8251} 由宿主加载器定义，于是这个环就在启动路径上。
     *
     * <p>这里直接定义自己的字节：单向、无回环，且与 {@link #findClass(String)} 是同一条写字节的路
     * （注册调用包装式拦截、写回校验都在那里，不另开一份）。
     */
    public Class<?> loadOwn(String binaryName) {
        Objects.requireNonNull(binaryName, "binaryName");
        synchronized (getClassLoadingLock(binaryName)) {
            Class<?> already = findLoadedClass(binaryName);
            if (already != null) {
                return already;
            }
            try {
                return findClass(binaryName);
            } catch (ClassNotFoundException missing) {
                throw new HostFailureException(HostFailure.refuseLoaderGap(
                        COMPONENT,
                        HostFailure.MOD_CLASS_UNRESOLVED,
                        CLAUSE,
                        modId,
                        "模组 " + modId + " 的类 " + binaryName + " 在类集合里查不到字节（"
                                + missing.getMessage() + "）：名字与字节两份视图不一致，不静默当成「不在制品里」"));
            }
        }
    }

    /**
     * 把一次链接失败定责：缺的是宿主没提供的类型 → 加载器缺口，缺的是制品自己的问题 → 模组缺陷。
     *
     * <p>JVM 抛 {@code NoClassDefFoundError} 时消息就是内部名（斜杠分隔），这是唯一能区分
     * 「宿主 API 没到位」与「制品字节码坏了」的硬证据。不做名字猜测：点不出名字的链接错误一律
     * 按模组缺陷报，因为那才是「模组自己的字节码不自洽」的形态。
     *
     * @param jar       该模组的制品；为 {@code null} 表示这一层看不到制品（例如生成的类），此时不判缺口
     * @param parent    宿主可见范围；为 {@code null} 时只查制品
     * @param locations 失败定位（制品条目），进拒绝证据
     */
    public static HostFailure classifyLinkage(
            String modId, Path jar, ClassLoader parent, LinkageError broken, String what, List<String> locations) {
        Objects.requireNonNull(modId, "modId");
        Objects.requireNonNull(broken, "broken");
        Objects.requireNonNull(what, "what");
        // 先判「我们自己的垫片少了成员」：这类链接错误点名的 owner 是我们提供的类型，
        // 落成模组缺陷就把我们的债记到模组头上了。类型缺失那条判据不管成员，所以必须分开。
        String member = absentShimMember(broken);
        if (!member.isBlank()) {
            return HostFailure.refuseLoaderGap(
                    COMPONENT,
                    HostFailure.MOD_SHIM_MEMBER_ABSENT,
                    CLAUSE,
                    modId,
                    what + "：我们提供的垫片类型上缺成员 " + member
                            + "（这个类型由宿主作答，成员没实现是加载器的债，不是模组写错）");        }
        String absent = absentType(broken);
        if (!absent.isBlank() && !inArtifact(jar, absent) && !visibleTo(parent, absent)) {
            return HostFailure.refuseLoaderGap(
                    COMPONENT,
                    HostFailure.MOD_CLASS_UNRESOLVED,
                    CLAUSE,
                    modId,
                    what + "：缺少类型 " + absent
                            + "，它既不在制品内，也不在宿主可见范围内（宿主没有提供这个 API）"
                            + libraryAttribution(absent, modId)
                            + causeChain(broken));
        }
        return HostFailure.refuseModDefect(
                modId,
                HostFailure.MOD_CLASS_LINK_FAILED,
                "CLS-022",
                what + ": " + broken.getClass().getName() + ": " + broken.getMessage() + causeChain(broken),
                List.copyOf(locations));
    }

    /**
     * 链接错误里被点名、且属于我们垫片包的成员，形态 {@code owner#member(描述符) raw=<JVM 原文>}；
     * 不属于垫片或不点名时返回空串。
     *
     * <p>上游的报错文本形如
     * {@code 'void net.minecraftforge.fml.ModLoadingContext.registerExtensionPoint(java.lang.Class, java.util.function.Supplier)'}
     * 或 {@code net.minecraftforge.X.y}（字段）。所以先截掉返回类型，再把参数表从源码形态折成 JVM 描述符——
     * **只报「缺成员」而不写描述符，读的人还得去猜是哪个重载**（真机上 flywheel 那条就是这么被猜的）。
     * 参数表折不出来时，把 JVM 原文整段贴出来，不编一个像样的形状。
     *
     * <p>只认垫片包前缀：模组自己类上的 {@code NoSuchMethodError} 仍然归模组缺陷。
     */
    private static String absentShimMember(LinkageError broken) {
        boolean memberShaped = broken instanceof NoSuchMethodError
                || broken instanceof NoSuchFieldError
                || broken instanceof AbstractMethodError;
        if (!memberShaped) {
            return "";
        }
        String raw = java.util.Optional.ofNullable(broken.getMessage()).orElse("").trim();
        if (raw.isEmpty()) {
            return "";
        }
        String descriptor = "";
        String head = raw;
        int open = raw.indexOf('(');
        if (open >= 0) {
            int close = raw.lastIndexOf(')');
            if (close > open) {
                descriptor = "(" + descriptorOf(raw.substring(open + 1, close)) + ")";
                head = raw.substring(0, open);
            } else {
                // 括号不成对：不猜参数，保留原文让读者自己看
                descriptor = "";
                head = raw.substring(0, open);
            }
        }
        int space = head.lastIndexOf(' ');
        if (space >= 0) {
            head = head.substring(space + 1);
        }
        int dot = head.lastIndexOf('.');
        if (dot <= 0) {
            return "";
        }
        String owner = head.substring(0, dot);
        for (String prefix : SHIM_PACKAGES) {
            if (owner.startsWith(prefix)) {
                return owner + "#" + head.substring(dot + 1) + descriptor + " raw=" + raw;
            }
        }
        return "";
    }

    /**
     * 把 JVM 报错里源码形态的参数表折成 JVM 描述符：{@code java.lang.Class, int} → {@code Ljava/lang/Class;I}。
     *
     * <p>折不出来（出现我们不认的形态）时返回 {@code <?>} 并把原文留在调用方的 {@code raw=} 里——
     * 写一个猜出来的描述符比不写更糟：它会让人去找一个根本不存在的重载。
     */
    private static String descriptorOf(String parameters) {
        String trimmed = parameters.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        StringBuilder descriptor = new StringBuilder();
        for (String parameter : trimmed.split(",")) {
            String type = parameter.trim();
            if (type.startsWith("?")) {
                return "<?>";
            }
            int arrays = 0;
            while (type.endsWith("[]")) {
                type = type.substring(0, type.length() - 2).trim();
                arrays++;
            }
            String base = switch (type) {
                case "void" -> "V";
                case "int" -> "I";
                case "long" -> "J";
                case "boolean" -> "Z";
                case "byte" -> "B";
                case "char" -> "C";
                case "short" -> "S";
                case "float" -> "F";
                case "double" -> "D";
                default -> type.contains(".") ? "L" + type.replace('.', '/') + ";" : "";
            };
            if (base.isEmpty()) {
                return "<?>";
            }
            descriptor.append("[".repeat(arrays)).append(base);
        }
        return descriptor.toString();
    }

    /**
     * 链接错误的 cause 链，一条一行地跟在主消息后面。
     *
     * <p>为什么必须有：「{@code NoClassDefFoundError: com/electronwill/nightconfig/core/UnmodifiableConfig}」
     * 这一行既可能是「类不在可见范围」（修法：接上来源），也可能是「那个类自己的 {@code <clinit>} 失败了」
     * （修法：查那个类）。**两者的修法完全相反，而没有 cause 的日志判不出是哪一种。**
     */
    private static String causeChain(Throwable broken) {
        StringBuilder chain = new StringBuilder();
        java.util.Set<Throwable> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        seen.add(broken);
        Throwable cause = broken.getCause();
        Throwable deepest = broken;
        while (cause != null && seen.add(cause)) {
            chain.append(" ← caused by ").append(cause.getClass().getName()).append(": ")
                    .append(nameOf(cause));
            deepest = cause;
            cause = cause.getCause();
        }
        // 最内层单独点一次：判据是「最后一行要能直接指出缺的是哪个类」。
        if (deepest != broken) {
            chain.append(" ← 最内层 ").append(deepest.getClass().getName()).append(": ").append(nameOf(deepest));
        }
        return chain.toString();
    }

    /** 异常消息；{@code NoClassDefFoundError} 的消息就是缺失类型的内部名，原样给出来，不截断。 */
    private static String nameOf(Throwable throwable) {
        String message = throwable.getMessage();
        return message == null || message.isBlank() ? "（无消息）" : message;
    }

    /** 由我们作答的上游包前缀：这些类型里的成员缺失是我们的债。 */
    private static final java.util.List<String> SHIM_PACKAGES = java.util.List.of(
            "net.minecraftforge.", "net.fabricmc.", "org.spongepowered.", "org.apache.logging.", "cpw.mods.");

    /**
     * 链接错误里被点到名的类型（二进制名）；点不出名字时返回空串，不硬凑一个名字。
     */
    /**
     * 缺的这个类是不是**我们这一栏钉住的库**少了——是就把坐标、版本与期望 sha256 并进归因行。
     *
     * <p>为什么要有这一句：真机形态是 {@code NoClassDefFoundError: com/electronwill/nightconfig/core/
     * UnmodifiableConfig} 一路穿到制品归因，读的人只看到「模组链接失败」，看不出**我们少装了一个库**。
     * 归因行的读者是开发者，他需要的是「缺哪一版、哪个坐标、期望的 sha256 是多少」。
     *
     * <p><b>不命中就一个字符都不加</b>：判定交给 {@code PinnedLibraries.attributionFor}（L6 那一栏，
     * 按包前缀对钉住的坐标），返空说明「不归这几份库管」——那时套上这句话会把所有缺类都说成「库没装」，
     * 那比不说更坏。所以这里只用它给的原文，不自己按包名拼理由。
     *
     * @param internalOrDotted 缺的类名（点分或内部名都行，{@code attributionFor} 自己归一化）
     * @param modId            谁在链、谁缺——同一个读的人要能立刻知道去问哪个模组
     * @return 命中时是「；」加一整行原文，未命中是空串
     */
    private static String libraryAttribution(String internalOrDotted, String modId) {
        return dev.unimute.boot.PinnedLibraries.attributionFor(internalOrDotted)
                .map(line -> "；" + line + " mod=" + modId)
                .orElse("");
    }

    private static String absentType(LinkageError broken) {
        Throwable current = broken;
        while (current != null) {
            if (current instanceof NoClassDefFoundError notFound) {
                String name = notFound.getMessage();
                if (name != null && !name.isBlank()) {
                    return name.replace('/', '.');
                }
            }
            current = current.getCause();
        }
        return "";
    }

    /** 制品里是否有这个类的字节码条目；制品为 {@code null} 时回答「没有」。 */
    @dev.unimute.check.ExplicitAbstain(clause = "CLS-004", reason = "jar 为 null 表示这一层看不到制品（例如我们生成的类），不是「制品里没有这个类」以外的断言：\n     * 缺失在 classifyLinkage 里已经按「既不在制品也不可见」定责，信息不丢")
    private static boolean inArtifact(Path jar, String binaryName) {
        if (jar == null || !jar.toFile().isFile()) {
            return false;
        }
        try (java.util.zip.ZipFile archive = new java.util.zip.ZipFile(jar.toFile())) {
            return archive.getEntry(binaryName.replace('.', '/') + ".class") != null;
        } catch (IOException unreadable) {
            // 读不出制品字节是环境故障，不许在这里降级成「没有这个类」：那会把坏 jar 变成静默缺口。
            throw new java.io.UncheckedIOException(
                    "制品 " + jar.getFileName() + " 无法读取，无法判定 " + binaryName + " 是否在其内部", unreadable);
        }
    }

    /**
     * 父加载器能否看见这个类：只查资源，不触发装载，因此探测本身不会变成一次失败。
     *
     * <p>宿主加载器要单独问一次：原版 jar 的条目是混淆名，{@code getResource(intermediary)} 恒为空，
     * 直接查资源会把「真存在的游戏类」判成缺口。
     */
    private static boolean visibleTo(ClassLoader parent, String binaryName) {
        if (parent instanceof HostClassLoader host) {
            return host.supplies(binaryName);
        }
        return parent != null && parent.getResource(binaryName.replace('.', '/') + ".class") != null;
    }

    /**
     * 定义模组自己的类：这里是**注册调用包装式拦截**的唯一入口（只改三者全匹配的那一条，栈形不变）。
     *
     * <p>为什么在这里而不是在注入管线里：模组类字节本来由 {@link URLClassLoader} 直接定义，
     * 注入管线只变换宿主类；把这个 pass 挂在定义点，改写与「真正被加载的字节」必然是同一份。
     *
     * <p>为什么用 {@code findResource} 而不是 {@code getResourceAsStream}：后者会先问父加载器，
     * 于是可能把我们自己的类定义成父加载器里同名类的字节——那是身份错乱，不是小事。
     */
    /**
     * 定义模组自己的一个类。
     *
     * <p><b>字节从类集合读，不从 jar URL 读</b>：走 {@code jar:file:…!/…} 的 {@code openStream()} 会落到 JDK 的
     * 全局 {@code JarFile} 缓存里，而那份缓存 {@code URLClassLoader.close()} 关不掉——Windows 上表现为
     * 「制品被占用、删不掉」。真实事故：12 条 {@code @TempDir} 用例在关闭后仍报
     * {@code Failed to close extension context}，探针对照证明同一个 jar 用纯 {@code URLClassLoader} 关了就删得掉，
     * 用我们的加载器就删不掉。类集合本来就已经在内存里（含嵌套容器），没有理由再经由 URL 打开一次。
     *
     * <p>{@code jar:} URL 仍然保留在这个加载器的 URL 列表里，那是给<b>资源</b>用的（{@code getResource}）；
     * 类定义的这条路不再产生任何操作系统句柄。
     */
    /**
     * 父层与本层都说「没有」时，**把父层的理由带上**。
     *
     * <p>标准 {@code URLClassLoader} 的次序是「父层 → 本层」，两层都失败时抛的是本层那句 CNFE，
     * 父层那句（往往才是真因：它点名缺的是哪个类、属于哪一层）被丢掉。真机形态：
     * {@code NoClassDefFoundError: net/minecraftforge/fml/config/IConfigSpec} 的 cause 只写着
     * 「模组 solmaid 的类集合里没有 …」，读的人无从知道**宿主那一层为什么不答**——而那才是要修的地方。
     *
     * <p>这里把父层的理由并进消息（并作为 suppressed 保留原异常对象），一条日志就能分辨
     * 「模组没带、宿主也没有」与「宿主自己的超类型缺了」。
     */
    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        Class<?> loaded = findLoadedClass(name);
        if (loaded == null && classes.find(name.replace('.', '/')).isPresent()) {
            // <b>模组自己的类必须 child-first</b>：它就在本加载器的类集合里，而本加载器是唯一会给它跑
            // ModByteProjection 的地方。父层（宿主加载器）若答得上来，返回的是**没有投影过的原字节**，
            // 于是模组代码里仍是 mojmap 名，撞上宿主 intermediary 类型就报 NoSuchFieldError——
            // 真机形态：`ForgeRegistries$Keys does not have member field
            // 'net.minecraft.resources.ResourceKey ENTITY_DATA_SERIALIZERS'`（类对、类型对不上）。
            // 不捕、不回落：这个类归我们定义，取不到字节就带着理由抛出去。回落父层等于把
            // 「没有投影过的字节」再放进来一次，那正是这一格要堵的东西。
            loaded = findClass(name);
        }
        if (loaded == null) {
            try {
                loaded = getParent().loadClass(name);
            } catch (ClassNotFoundException parentAbsent) {
                try {
                    loaded = findClass(name);
                } catch (ClassNotFoundException ownAbsent) {
                    // 父层那句往往才是真因（它点名缺的是哪个类、属于哪一层）：并进消息、原异常留在 suppressed 里。
                    // suppressed 必须挂在**最终抛出去的那一个**上：挂在 cause 上等于链断在半路，
                    // 读者拿到的仍是一段文字而不是可继续追的异常对象。
                    ClassNotFoundException combined = new ClassNotFoundException(
                            ownAbsent.getMessage() + "；父加载器的理由：" + parentAbsent.getMessage(), ownAbsent);
                    combined.addSuppressed(parentAbsent);
                    throw combined;
                }
            }
        }
        if (resolve) {
            resolveClass(loaded);
        }
        return loaded;
    }

    @Override
    protected Class<?> findClass(String name) throws ClassNotFoundException {
        String internal = name.replace('.', '/');
        byte[] original;
        try {
            original = classes.bytesOf(internal);
        } catch (RuntimeException inconsistent) {
            // 「整集里有它、却读不出字节」是我们两份视图不一致（LOADER_DEFECT），不是模组缺陷。
            // 它必须是一条带码的失败，而不是一条裸异常：裸异常会一路冒到进程边界，
            // 被记成「主类抛出」然后把整场启动杀掉——一个模组的类读不出来不该有这种结局。
            throw new HostFailureException(HostFailure.refuseLoaderGap(
                    COMPONENT,
                    HostFailure.MOD_CLASS_BYTES_UNREADABLE,
                    CLAUSE,
                    modId,
                    "模组 " + modId + " 的类 " + name + " 在类集合里有名字，但顺着登记它的容器读不出字节："
                            + inconsistent.getMessage()));
        }
        if (original == null) {
            throw new ClassNotFoundException("模组 " + modId + " 的类集合里没有 " + name);
        }
        byte[] projected = ModByteProjection.project(original, name, modId, jar);
        byte[] bytecode = RegistryCallRedirect.mentionsVanillaRegister(projected)
                ? RegistryCallRedirect.rewrite(projected)
                : projected;
        // 重映射之后、写出去之前过一遍校验：这是我们自己改写的字节，坏了是我们的账。
        WrittenBytecodeVerification.requireValid(name, bytecode);
        // 定义成功就是一次进度：健康判据据此把「正在装载」与「卡住」分开（r28 那次误判的直接修正）。
        WatchdogHooks.progress();
        return defineClass(name, bytecode, 0, bytecode.length, protectionDomain);
    }

    /**
     * 在宿主执行期内定义一个由我们生成的类（例如宿主补齐的 API 垫片）。
     *
     * <p>与 {@link #load} 同一个 loader，因此生成类与制品里的类共享包级可见性；
     * 同一个名字只允许定义一次，重复定义是执行器自己的缺陷而不是模组缺陷。
     */
    public Class<?> define(String binaryName, byte[] bytecode) {
        Objects.requireNonNull(binaryName, "binaryName");
        Objects.requireNonNull(bytecode, "bytecode");
        synchronized (getClassLoadingLock(binaryName)) {
            Class<?> already = findLoadedClass(binaryName);
            if (already != null) {
                return already;
            }
            try {
                return defineClass(binaryName, bytecode, 0, bytecode.length, protectionDomain);
            } catch (LinkageError broken) {
                throw new HostFailureException(HostFailure.refuseModDefect(
                        modId,
                        HostFailure.MOD_CLASS_LINK_FAILED,
                        "CLS-022",
                        "生成的类 " + binaryName + " 无法定义: "
                                + broken.getClass().getName() + ": " + broken.getMessage(),
                        java.util.List.of(binaryName.replace('.', '/') + ".class")));
            }
        }
    }

    @Override
    public void close() throws IOException {
        super.close();
        // 顺序：先关本加载器（它可能还握着 jar 句柄），再归还文件系统引用；最后一个持有者才真正 close。
        ModJarFileSystems.release(jar);
    }

    /** 执行层的受检失败：把 {@link HostFailure} 带过调用栈，不携带任何模组可控的字符串以外的状态。 */
    @SuppressWarnings("serial")
    public static final class HostFailureException extends RuntimeException {

        private final transient HostFailure failure;

        HostFailureException(HostFailure failure) {
            super(failure.code() + " " + failure.detail());
            this.failure = failure;
        }

        public HostFailure failure() {
            return failure;
        }
    }
}
