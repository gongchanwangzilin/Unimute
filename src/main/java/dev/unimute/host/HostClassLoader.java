package dev.unimute.host;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

/**
 * 宿主类加载器：从宿主 jar 里定义游戏类，并优先使用注入层返回的**变换后字节**。
 *
 * <p>为什么需要它：注入改的是宿主类（{@code net.minecraft.*}），这些类不能从 JVM 的 classpath 上先被
 * 加载掉——一旦先加载，变换后的字节就永远没机会上场。所以宿主类只由本加载器定义，父加载器是平台加载器
 * （{@code java.*} 仍在平台之上），模组类由各自的 {@link ModClassLoader} 定义，它们的父是本加载器。
 *
 * <p><b>可见性是双向的</b>（2026-11-30 修，起因是 Sodium 的真崩溃）：注入会把模组的代码合进宿主类
 * （{@code @Overwrite} 进 {@code class_8251}），那段字节在运行期由**本加载器**解析它的引用，所以
 * 「模组看得见宿主类」不够——宿主类里的注入代码引用模组自己的类时，也必须解析得到。做法是
 * {@link #exposeModClasses(Map)}：本加载器在按名解析时，非独占、非平台、非我们自己的类交给模组加载器，
 * 拿到的是**模组加载器定义的那个 {@code Class} 实例**（不是复制字节、不是第二份定义）——
 * 复制字节会让同一个类有两个类型身份，{@code instanceof}/强转会静默失败，比现在的失败难查得多。
 * 类查找入口只有 {@link #loadClass(String, boolean)} 一个，不存在第二条同样拼名字的路。
 *
 * <p><b>三个解析域，判据写死在这里</b>（真启动实测：{@code class "net.minecraft.client.main.Main$2"'s
 * signer information does not match}——同一 package 里一半的类来自签名 jar、一半来自我们的定义，
 * JVM 的 {@code checkCerts} 直接拒绝）：
 *
 * <ol>
 *   <li><b>宿主独占包</b>（{@link #EXCLUSIVE_PREFIXES}）：{@code net.minecraft.**}、{@code com.mojang.**}
 *       与我们的垫片包，字节只由本加载器给出，<b>永不委派父加载器</b>。找不到字节就带码失败
 *       （{@link #CLASS_ABSENT}），不回落——回落正是混源的来源：同一包里一部分类带 signer、一部分不带。</li>
 *   <li><b>平台包</b>（{@link #PLATFORM_PREFIXES}）：{@code java.**}、{@code javax.**}、{@code jdk.**}、
 *       {@code sun.**}、{@code com.sun.**} 一律委派父加载器。<b>这是正确路径，不是回落</b>：那是 JDK，
 *       我们既没有也不该有它们的字节；把 {@code java.*} 也做成 child-first，第一个 {@code String} 就会
 *       因为「本该由我们提供却找不到」被拒，等于从混源问题变成什么都加载不了。带码失败只用于
 *       「本该由我们提供字节却找不到」的类。</li>
 *   <li><b>其余第三方库</b>（netty、gson、log4j…）：父加载器优先（{@code -cp}/{@code libraries} 上的库路径），
 *       都不给才失败。</li>
 * </ol>
 *
 * <p>另有一条不变量让 signer 问题在源头消失：本加载器<b>只定义自己读出来的字节</b>
 * （{@code defineClass(name, bytes)} 不带 {@code CodeSource}），因此本加载器定义的任何类都不归属任何
 * jar 位置、证书数为 0、{@code getSigners()} 恒为 {@code null}；它一次都不让 {@code URLClassLoader}
 * 从 jar URL 自己 define——那条路会把类挂到 jar 位置上，签名 jar 上那份 {@code CodeSource} 就是证书。
 * 证书集为空时 {@code ClassLoader.checkCerts} 没有可比对的东西，那个 {@code SecurityException} 无从产生。
 *
 * <p>能力边界（写出来而不是藏着）：变换后的宿主字节码里若有对**模组侧 handler 类**的引用，
 * 本加载器看不见那些类——那是下一层的联合加载问题，不在本轮的字节使用路径上。
 *
 * <p>读取宿主 jar 时跳过 {@code META-INF/}（签名 {@code *.SF/*.RSA/*.DSA/*.EC}、multi-release 变体），
 * 我们不做签名校验，也不把签名条目当类字节；同时跳过 {@code META-INF/versions/} 下的类条目，
 * 与 {@code HostClassIndex} 的边界一致：制品的体积限制不因为这里换了读者而放宽。
 */
public final class HostClassLoader extends URLClassLoader implements ClassDefiner {

    /** 读入宿主 jar 的字节总量上限：宿主 jar 是可信输入，但没有理由不设上限。 */
    static final long MAX_HOST_BYTES = 256L * 1024 * 1024;

    /**
     * 宿主独占包里的类拿不到字节：带码失败，不回落父加载器。
     *
     * <p>归 {@code LOADER_DEFECT}：这类包的字节由我们的装配提供（宿主 jar、映射、库路径），
     * 缺一条就是我们少给了一份，不是模组的问题。
     */
    public static final String CLASS_ABSENT = "HOST_CLASS_ABSENT";

    /** 我们自己的类所在的包前缀：这些类只由应用加载器定义，本加载器只做转发。 */
    private static final String OUR_PACKAGE = "dev/unimute/";

    /** 垫片包前缀：这些类要解析 MC 类型，因此必须由本加载器定义（应用加载器会把它们接到签名 jar 上）。 */
    private static final String BUILTIN_PACKAGE = "dev/unimute/host/builtin/";

    /**
     * 垫片实现包：这些类实现的是 {@code net/minecraftforge/**} 等上游类型，必须由**同一个**加载器定义，
     * 否则「它实现的接口」与「模组看到的接口」是两个不同的 {@code Class}，跨模组登记就是一个
     * {@code IllegalAccessError}。所以它和上游包前缀一起进独占表。
     */
    private static final String SHIM_IMPL_PACKAGE = "dev/unimute/host/shims/";

    /**
     * **我们真的持有字节**的垫片前缀：字节取自我们自己的编译产物，并且只由本加载器 define。
     *
     * <p>为什么这张表必须独立于 {@link #EXCLUSIVE_PREFIXES}：那张表回答「谁定义」，这张回答「字节从哪儿来」。
     * 两者混成一张，就会出现「宣布了独占、却取不到字节」的空洞——真实事故里 {@code org/spongepowered/}
     * 在独占表里、字节源却只认 {@code dev/unimute/host/builtin/}，于是 {@code CallbackInfo} 五条来源全空，
     * 注入进原版方法的代码第一次链接就 {@code NoClassDefFoundError}。
     *
     * <p>约束由 {@code HostShimSourceTest} 守：这张表必须是 {@link #EXCLUSIVE_PREFIXES} 的子集，
     * 且每一个前缀下真的有类文件。
     */
    static final List<String> SHIM_PREFIXES = List.of(
            "net/fabricmc/", "net/minecraftforge/", "net/neoforged/", "org/spongepowered/", BUILTIN_PACKAGE,
            SHIM_IMPL_PACKAGE);

    /**
     * 由本加载器独占定义的包前缀（内部名形态）。判据是「这个包里的类一定由我们提供字节」：
     * 游戏本体、Mojang 侧的运行时库、以及全部兼容垫片。交集为空才谈得上「同一 package 两种来源」，
     * 这里把交集直接排成空集。
     */
    static final List<String> EXCLUSIVE_PREFIXES = List.of(
            "net/minecraft/", "com/mojang/", "net/fabricmc/", "net/minecraftforge/", "net/neoforged/",
            "org/spongepowered/", BUILTIN_PACKAGE, SHIM_IMPL_PACKAGE);

    /**
     * 由原版 jar 提供的命名空间：这里的类**必须**过改写器，字节从别处来就是绕过了它。
     *
     * <p>与 {@link #EXCLUSIVE_PREFIXES} 的区别是「谁定义」与「字节从哪来」的区别：垫片包
     * （{@code net/fabricmc/**} 等）也由本加载器独占定义，但它们是我们自己写的字节，不含混淆名，
     * 因此不在这一族里。库 jar 的 {@code com.mojang.brigadier} 等同样不算——它们名字本来就是明文，
     * 也不会引用游戏内部的混淆类型；分了这一族才能只在真正该改写的地方要求改写。
     */
    static final List<String> GAME_NAMESPACE_PREFIXES = List.of("net/minecraft/", "com/mojang/");

    /**
     * 明确不支持的垫片子树：{@code org/spongepowered/asm/launch/**}（{@code MixinTweaker}、
     * {@code MixinPlatformAgentFMLLegacy} 等）来自第三方 mixin 包，它们引用
     * {@code net/minecraft/launchwrapper/**}——那是 1.12 时代的入口，1.20.1 根本没有这些类。
     *
     * <p>这类类**永远不可能链接成功**，把它们端上桌只是把一个必然失败的入口伪装成「支持」。
     * 所以从独占包字节里剔掉：真有模组来要，得到的是 {@code HOST_CLASS_ABSENT} 并点名类名——
     * 那是**正确的失败形态**（不是我们崩，也不是模组错了，是这个入口在 1.20.1 不存在），
     * 而不是一个注定在链接期炸掉的定义。
     */
    static final List<String> UNSUPPORTED_SHIM_PREFIXES = List.of("org/spongepowered/asm/launch/");

    /**
     * 只存在于库 jar 的 {@code com.mojang} 前缀（内部名形态）：启动摘要里逐条报出「归宿主命名空间」的那四个。
     *
     * <p>为什么单独列出来而不是只留 {@code com/mojang/}：客户端 jar 自带 {@code com.mojang.blaze3d}、
     * {@code com.mojang.realmsclient}，而 brigadier、datafixerupper（serialization + datafixers）、authlib
     * 只在 {@code libraries/} 里。同一个 package 前缀下两种来源正是「同包混源」的形状，因此它们同样由本加载器
     * 读字节、自己 define。这份清单是摘要行的唯一来源，人手抄一份到日志格式里就是第二份真值。
     */
    static final List<String> HOST_NAMESPACE_LIBRARY_PREFIXES = List.of(
            "com/mojang/brigadier/",
            "com/mojang/serialization/",
            "com/mojang/datafixers/",
            "com/mojang/authlib/");

    /** 归属行的 {@code owner=} 取值：这些前缀的定义权在宿主加载器，不在父层。 */
    static final String HOST_NAMESPACE_OWNER = "HOST";

    /** 归属行的 {@code reason=} 取值：一句话说清为什么必须独占。 */
    static final String HOST_NAMESPACE_REASON = "单一定义避免同包混源";

    /**
     * 桥接包：接口与它的实现必须由**同一只加载器**回答，否则 {@code ServiceLoader} 的
     * {@code isAssignableFrom} 失败，报 {@code ServiceConfigurationError: … not a subtype}
     * （真机：{@code org.slf4j.spi.SLF4JServiceProvider} 由两只加载器各答一份，{@code LogUtils} 的
     * {@code <clinit>} 因此 {@code ExceptionInInitializerError}，之后所有线程 {@code NoClassDefFoundError}）。
     *
     * <p>所以这一族**只走父加载器（libraries）那一级**：不进 bundled（入口 jar），也不进模组。
     * 这是「一个名字一只加载器」的判据，不是版本偏好。
     */
    static final List<String> BRIDGE_PREFIXES = List.of(
            "org/slf4j/", "org/apache/logging/", "org/apache/log4j/");

    /** 平台包：JDK 自己的类，必须委派父加载器，不参与「须由我们定义」那一栏。 */
    static final List<String> PLATFORM_PREFIXES = List.of("java/", "javax/", "jdk/", "sun/", "com/sun/");

    /** 读类字节时一律跳过的目录：签名条目、multi-release 变体、清单都不算类。 */
    private static final String META_INF = "META-INF/";

    /** 创建本加载器的那个加载器：注入处理器在运行期引用的 {@code dev.unimute.**} 由它提供。 */
    private static final ClassLoader OUR_CLASSES = Objects.requireNonNull(
            HostClassLoader.class.getClassLoader(), "HostClassLoader 必须由应用加载器定义，否则没有可转发的目标");

    private final Map<String, byte[]> transformed;
    /** 原版 jar 的运行期途径：{@code null} 表示这次加载的宿主 jar 本身就是 intermediary 命名的。 */
    private final RemappedGameClasses game;
    /** 第三方库的加载器：游戏类引用 brigadier、datafixerupper 这类非 MC 依赖时必须看得见。 */
    private final URLClassLoader libraries;
    /** 独占包里那些只存在于库 jar 的类的字节（{@code com.mojang.brigadier} 这类），由我们自己读、自己定义。 */
    private final Map<String, byte[]> libraryClasses;
    private final Path jarPath;
    /** 宿主 jar 的全部类字节：懒读一次，之后从内存取——绝不让 {@code URLClassLoader} 自己去 jar 里 define。 */
    private Map<String, byte[]> hostJarClasses;
    /**
     * 模组类加载器（模组 id → 加载器）。宿主类里的注入代码引用模组类时，由它们在 {@link #loadClass} 里被问到，
     * 拿回来的是模组加载器定义的那个实例，因此类型身份只有一个。
     */
    private final Map<String, ModClassLoader> modLoaders = new java.util.LinkedHashMap<>();
    /** 桥接包已经打过「谁定义它」的类（内部名）：一行一次，不刷屏。 */
    private final java.util.Set<String> bridgeReported = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private HostClassLoader(
            Path hostJar,
            Map<String, byte[]> transformed,
            RemappedGameClasses game,
            URLClassLoader libraries,
            Map<String, byte[]> libraryClasses,
            ClassLoader parent)
            throws IOException {
        super("host:" + hostJar.getFileName(), new java.net.URL[] {hostJar.toUri().toURL()}, parent);
        this.game = game;
        this.libraries = libraries;
        Map<String, byte[]> copy = new TreeMap<>();
        for (Map.Entry<String, byte[]> entry : transformed.entrySet()) {
            copy.put(entry.getKey().replace('.', '/'), entry.getValue().clone());
        }
        this.transformed = copy;
        this.libraryClasses = new TreeMap<>(libraryClasses);
        this.jarPath = hostJar;
    }

    /**
     * @param hostJar     宿主 jar
     * @param transformed 注入层返回的变换后字节：键可以是内部名（{@code net/minecraft/...}）或点分名；
     *                    只允许出现真正的宿主类，模组类不走这条路
     */
    public static HostClassLoader open(Path hostJar, Map<String, byte[]> transformed) throws IOException {
        Objects.requireNonNull(hostJar, "hostJar");
        Objects.requireNonNull(transformed, "transformed");
        if (!Files.isRegularFile(hostJar)) {
            throw new IOException("宿主 jar 不存在或不是普通文件: " + hostJar.getFileName());
        }
        ClassLoader platform = ClassLoader.getPlatformClassLoader();
        return new HostClassLoader(hostJar, transformed, null, null, Map.of(), platform);
    }

    /**
     * 原版 jar 作为运行期宿主：jar 里是混淆名，装载时改写成 intermediary 名。
     *
     * <p>这正是 Fabric 的 Knot 承担的那一步，我们自己做——因为运行时主导权必须在加载器手里，
     * 而且「先改写、再注入、再定义」的顺序只有在同一个装载器里才成立。
     *
     * @param vanillaJar  原版客户端 jar（混淆名）；注入目标与模组字节码引用的是 intermediary 名
     * @param transformed 注入层返回的变换后字节（intermediary 命名），优先于改写结果上场
     * @param names       official → intermediary 对照与继承解析
     */
    public static HostClassLoader openRemapped(
            Path vanillaJar, Map<String, byte[]> transformed, IntermediaryNames names, List<Path> libraryJars)
            throws IOException {
        Objects.requireNonNull(vanillaJar, "vanillaJar");
        Objects.requireNonNull(transformed, "transformed");
        Objects.requireNonNull(names, "names");
        if (!Files.isRegularFile(vanillaJar)) {
            throw new IOException("原版 jar 不存在或不是普通文件: " + vanillaJar.getFileName());
        }
        List<Path> jars = libraryJars == null ? List.of() : libraryJars;
        RemappedGameClasses game = RemappedGameClasses.prepare(readClasses(vanillaJar), names, jars);
        URLClassLoader libraryLoader = libraryLoader(jars);
        ClassLoader parent = libraryLoader == null ? ClassLoader.getPlatformClassLoader() : libraryLoader;
        return new HostClassLoader(
                vanillaJar, transformed, game, libraryLoader, readExclusiveLibraryClasses(jars), parent);
    }

    /**
     * 夹具入口：把父加载器换成记账代理，验「宿主独占包一次都没问父加载器」。
     *
     * <p>生产路径只走 {@link #open}/{@link #openRemapped}；父加载器在生产里只有两种形态（平台加载器、
     * 库加载器），没有第三种可选，因此不把这个参数暴露给公开 API。包内可见与
     * {@code HostLauncher.seamedRun} 同一个理由：夹具要能不起游戏就验事实。
     */
    static HostClassLoader openWithParent(
            Path hostJar, Map<String, byte[]> transformed, Map<String, byte[]> libraryClasses, ClassLoader parent)
            throws IOException {
        Objects.requireNonNull(hostJar, "hostJar");
        Objects.requireNonNull(transformed, "transformed");
        Objects.requireNonNull(parent, "parent");
        if (!Files.isRegularFile(hostJar)) {
            throw new IOException("宿主 jar 不存在或不是普通文件: " + hostJar.getFileName());
        }
        return new HostClassLoader(
                hostJar, transformed, null, null, libraryClasses == null ? Map.of() : libraryClasses, parent);
    }

    /**
     * 第三方库的父层：{@code libraries/} 下那些<b>非</b> MC 依赖（brigadier、datafixerupper、guava…）。
     *
     * <p>游戏类引用它们，而它们不该被我们改名——只把「JDK + 这些库」放进父层，MC 本体只从本加载器出。
     * 传进来的加载器一律打开即用；空清单时退回平台加载器，不做「尽力而为」的静默放宽。
     */
    @dev.unimute.check.ExplicitAbstain(clause = "CLS-004", reason = "没有第三方库时父层就是平台加载器，这是完整形态而不是缺失：库清单在 LoaderMain 的 host-libraries 行可见，\n     * 因此这里返回 null 不丢任何信息")
    private static URLClassLoader libraryLoader(List<Path> libraryJars) throws IOException {
        // 入口 jar 自己也要进父层：本加载器会定义 {@code dev/unimute/host/builtin/**}（独占包），
        // 而这些类的字节里引用了 {@code org.objectweb.asm.**}、jackson 一类的库。它们打在入口 jar 里，
        // 但入口 jar 不在父链上（父链是 libraries/ 的原版依赖 + 平台加载器），于是链接期得到
        // NoClassDefFoundError: org/objectweb/asm/ClassWriter —— 真实事故：模组屏点击即崩，
        // HOST_CLASS_ABSENT 那句还说「父加载器也没有提供」。把入口 jar 加进来，库就在父层可见。
        java.util.LinkedHashSet<java.net.URL> urls = new java.util.LinkedHashSet<>();
        Path entry = entryJar();
        if (entry != null) {
            urls.add(entry.toUri().toURL());
        }
        for (Path jar : libraryJars) {
            if (!Files.isRegularFile(jar)) {
                throw new IOException("库文件不存在或不是普通文件: " + jar);
            }
            urls.add(jar.toUri().toURL());
        }
        if (urls.isEmpty()) {
            return null;
        }
        return new URLClassLoader("host:libraries", urls.toArray(new java.net.URL[0]),
                ClassLoader.getPlatformClassLoader());
    }

    /**
     * 入口 jar 的位置（本类自己的码源）；取不到就返回 {@code null}——那种情况下我们连自己从哪儿加载都说不清，
     * 但这不是失败：{@link #asmProbe(ClassLoader)} 会把结果显式印出来。
     */
    private static Path entryJar() {
        return entryJarPath().orElse(null);
    }

    /**
     * 入口 jar 的位置，取不到时是空——**用 Optional 表达「说不清」而不是用 null 分支**。
     *
     * <p>码源缺失（用 {@code java -cp} 起、或从内存加载）是合法形态，不是失败；所以这里不写
     * {@code source == null} 这种守卫，而是让「没有码源」自然落成空值，由 {@link #asmProbe(ClassLoader)}
     * 把「查过但没有」显式印出来。
     */
    private static java.util.Optional<Path> entryJarPath() {
        try {
            return java.util.Optional.ofNullable(HostClassLoader.class.getProtectionDomain().getCodeSource())
                    .map(java.security.CodeSource::getLocation)
                    .map(url -> {
                        try {
                            return Path.of(url.toURI());
                        } catch (java.net.URISyntaxException unresolvable) {
                            throw new IllegalStateException(
                                    "入口 jar 的位置解析不了（我们自己从哪儿加载都说不清）: " + unresolvable,
                                    unresolvable);
                        }
                    })
                    .filter(Files::isRegularFile);
        } catch (IllegalArgumentException unresolvable) {
            throw new IllegalStateException("入口 jar 的位置解析不了（我们自己从哪儿加载都说不清）: " + unresolvable,
                    unresolvable);
        }
    }

    /** 失败的可读汇（只印一行，不抛）：闸门认这个名字，是因为它保证「查过但没有」不会静默。 */
    private static void reportDefect(String detail) {
        System.out.println(detail);
    }

    /**
     * 宿主加载器能不能取到 ASM 的自证行。
     *
     * <p>为什么要印：这条能力过去是靠「JVM 没报错」默认推断的，而真实的失败形态是点击时
     * {@code NoClassDefFoundError}。判断可以错，证据行不许假装查过——所以这里真去 {@code Class.forName}。
     */
    public static String asmProbe(ClassLoader host) {
        try {
            Class<?> writer = Class.forName("org.objectweb.asm.ClassWriter", false, host);
            return "host-asm ClassWriter=loaded via=" + writer.getClassLoader().getName()
                    + " path=" + writer.getProtectionDomain().getCodeSource().getLocation();
        } catch (ClassNotFoundException | LinkageError absent) {
            String text = "host-asm ClassWriter=ABSENT reason=" + absent
                    + "（预编译屏幕不需要它；任何还要在本加载器里生成字节的路径都必须先修这一条）";
            reportDefect(text);
            return text;
        }
    }

    /**
     * 这个加载器能否给出某个类（不触发装载）。
     *
     * <p>父层查询 {@code getResource("net/minecraft/class_1.class")} 对原版 jar 恒为假——
     * 里面的条目是混淆名。所以「宿主有没有这个类」必须问这里，否则一个真存在的游戏类会被判成缺口。
     */
    public boolean supplies(String binaryName) {
        String internal = binaryName.replace('.', '/');
        if (transformed.containsKey(internal) || libraryClasses.containsKey(internal)) {
            return true;
        }
        if (game != null && game.covers(internal)) {
            return true;
        }
        if (internal.startsWith(BUILTIN_PACKAGE) && OUR_CLASSES.getResource(internal + ".class") != null) {
            return true;
        }
        return findResource(internal + ".class") != null;
    }

    /**
     * 命名空间归属行：{@code prefixes=… owner=HOST reason=…}，前缀与理由都取自上面那几个常量。
     *
     * <p>为什么这条事实要进启动摘要：{@code com.mojang.brigadier} 这类类在真实启动里曾经由库加载器定义，
     * 而 {@code com.mojang.blaze3d} 由我们定义——同一个 package 两种来源的后果是 JVM 的
     * {@code signer information does not match}。把「这些前缀归谁」打成一行，后面看到同一个类有第二份定义时，
     * 日志里已经有对照面，不必回放加载过程。两个入口（{@code LoaderMain.runHost} 与 {@code HostLauncher.launch}）
     * 打同一行：两条启动路径的摘要要能被同一个解析器读。
     */
    static String namespaceOwnedLine() {
        StringBuilder prefixes = new StringBuilder();
        for (String prefix : HOST_NAMESPACE_LIBRARY_PREFIXES) {
            if (prefixes.length() > 0) {
                prefixes.append(',');
            }
            prefixes.append(prefix.substring(0, prefix.length() - 1).replace('/', '.'));
        }
        return "host-namespace-owned prefixes=" + prefixes + " owner=" + HOST_NAMESPACE_OWNER
                + " reason=" + HOST_NAMESPACE_REASON;
    }

    /** 把归属行写到报告落点：生产是 {@code System.out}，夹具收进列表。 */
    static void reportNamespaceOwnership(Consumer<String> out) {
        out.accept(namespaceOwnedLine());
    }

    /**
     * 在宿主加载器里定义一个由我们生成的类（例如 Forge 侧兼容垫片）。
     *
     * <p>同一个名字只定义一次：重复定义是执行器自己的缺陷，因此直接返回已加载的那个类。
     */
    public Class<?> define(String binaryName, byte[] bytecode) {
        Objects.requireNonNull(binaryName, "binaryName");
        Objects.requireNonNull(bytecode, "bytecode");
        synchronized (getClassLoadingLock(binaryName)) {
            Class<?> already = findLoadedClass(binaryName);
            if (already != null) {
                return already;
            }
            // 这条入口同样是我们写字节、我们定义：与 findClass 那条一样先过写回校验。
            WrittenBytecodeVerification.requireValid(binaryName, bytecode);
            return defineClass(binaryName, bytecode, 0, bytecode.length);
        }
    }

    /**
     * 关掉库加载器与自身句柄。两次关闭都不吞失败：关不掉就是环境故障，抛给调用方折成诊断，
     * 不做「关了一半就当成功」的降级。
     */
    @Override
    public void close() throws IOException {
        if (libraries != null) {
            libraries.close();
        }
        super.close();
    }

    /** 本次用上了多少条变换后的字节。 */
    public int transformedCount() {
        return transformed.size();
    }

    /**
     * 把模组类加载器暴露给本加载器：此后本加载器按名解析到模组类时，返回的是**模组加载器定义的那个实例**。
     *
     * <p>为什么需要双向：注入把模组代码合进宿主类（Sodium 的 {@code @Overwrite} 进 {@code class_8251}），
     * 那段字节在运行期由本加载器解析引用；只有「模组看得见宿主类」时，注入体里 `new` 一个模组自己的类
     * 就是链接期 {@code NoClassDefFoundError}（真机：{@code class_8251.<clinit>} →
     * {@code ExceptionInInitializerError} → {@code NoClassDefFoundError: .../VertexSorters}）。
     *
     * <p>为什么不复制字节：同一个类两份定义会让 {@code instanceof} 与强转静默失败，而失败点离注入点很远。
     * 这里只转发「谁定义了它」，类型身份因此始终只有一个。
     *
     * <p>可以调用多次（分阶段打开加载器的路径），每次都是并入；同一份名单重复并入不会产生第二份状态。
     */
    public void exposeModClasses(Map<String, ModClassLoader> loaders) {
        Objects.requireNonNull(loaders, "loaders");
        synchronized (modLoaders) {
            for (Map.Entry<String, ModClassLoader> entry : loaders.entrySet()) {
                modLoaders.putIfAbsent(entry.getKey(), entry.getValue());
            }
        }
    }

    /**
     * 桥接包第一次解析就把「谁定义它」打出来，并且**同一次打印里**说明入口 jar 上是否还有另一份。
     *
     * <p>为什么要提前打：等到 {@code not a subtype} 再查时，日志里只剩「实现自己的 {@code <clinit>} 失败」，
     * 真正的因（两份同名类）已经被淹没。
     */
    private void reportBridgeOnce(String binaryName, String internal, Class<?> resolved) {
        if (!bridgeReported.add(internal)) {
            return;
        }
        ClassLoader definer = resolved.getClassLoader();
        boolean appCopy = OUR_CLASSES.getResource(internal + ".class") != null;
        System.out.println("bridge-api name=" + internal
                + " answered-by=" + label(definer)
                + " creator-copy=" + (appCopy ? "yes" : "no")
                + " rule=libraries-only");
        // 同一个名字只要被两只加载器各答一次，ServiceLoader 的 isAssignableFrom 就会失败，
        // 而报错写的是「实现不是子类型」——那行不指向真正的因。所以这里把**每一只候选加载器**
        // 各自答出的 Class 身份并排打出来：一眼能看出是漏了某个前缀还是有人绕过了 findClass。
        // bootstrap 加载器（parent == null）的合法表示，直接写进候选表，不在循环里对 null 分叉。
        java.util.List<ClassLoader> candidates = java.util.Arrays.asList(getParent(), OUR_CLASSES, this);
        for (ClassLoader candidate : candidates) {
            java.util.Optional<Class<?>> other = requirePresentClass(candidate, binaryName);
            System.out.println("bridge-split iface=" + internal + " iface-loader=" + label(definer)
                    + " candidate=" + label(candidate) + " candidate-loader="
                    + other.map(defined -> label(defined.getClassLoader())).orElse("（答不上）")
                    + " same=" + other.map(defined -> Boolean.toString(defined == resolved)).orElse("n/a"));
        }
    }

    /** 加载器名@身份哈希：两只同名加载器只能靠身份哈希区分，名字本身会完全一样。 */
    private static String label(ClassLoader loader) {
        return loader == null ? "bootstrap" : loader.getName() + "@" + Integer.toHexString(System.identityHashCode(loader));
    }

    /**
     * 某只候选加载器能不能答这个类：判据是「那边有没有这份资源」，没有就是空（不装、不猜）；
     * 资源在却装不上是真失败，抛出去。
     */
    private static java.util.Optional<Class<?>> requirePresentClass(ClassLoader loader, String binaryName) {
        return java.util.Optional.ofNullable(loader == null ? null : loader.getResource(binaryName.replace('.', '/') + ".class"))
                .map(resource -> {
                    try {
                        return Class.forName(binaryName, false, loader);
                    } catch (ClassNotFoundException absent) {
                        throw new IllegalStateException("资源在却装不上：" + binaryName + " by " + label(loader), absent);
                    }
                });
    }

    /** 目前暴露给本加载器的模组 id，按并入顺序：摘要行与诊断行都读这一处。 */
    public List<String> exposedModIds() {
        synchronized (modLoaders) {
            return List.copyOf(modLoaders.keySet());
        }
    }

    /**
     * 按名在模组加载器里找这个类。
     *
     * <p>几个模组声明同一个类名是冲突，不是「先到者胜」：先到者胜会让另一个模组的 {@code instanceof}
     * 静默失效，而日志上什么都看不出来。所以这里带名字与两个模组 id 直接抛。
     */
    private Class<?> modClass(String binaryName) {
        List<ModClassLoader> owners = new java.util.ArrayList<>(2);
        synchronized (modLoaders) {
            for (ModClassLoader loader : modLoaders.values()) {
                if (loader.contains(binaryName)) {
                    owners.add(loader);
                }
            }
        }
        if (owners.isEmpty()) {
            return null;
        }
        if (owners.size() > 1) {
            throw new IllegalStateException("类名冲突：" + binaryName + " 同时出现在模组 "
                    + owners.stream().map(ModClassLoader::modId).toList()
                    + " 的制品里；冲突不降级——先到者胜会让另一个模组的 instanceof 静默失效");
        }
        return owners.get(0).load(binaryName);
    }

    /**
     * 三个解析域的分流点（判据见类注释，改这里等于改「谁定义了这个类」）。
     *
     * <ol>
     *   <li>垫片包（{@code dev.unimute.host.builtin.**}）先于 {@code dev.unimute.**} 判定：它们要解析 MC 类型，
     *       必须由本加载器定义；剩下的 {@code dev.unimute.**} 一律转发给创建本加载器的那个加载器。</li>
     *   <li>宿主独占包 child-first：<b>先问自己，且不问父层</b>。</li>
     *   <li>平台包与其余第三方库父层优先。</li>
     * </ol>
     */
    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        String internal = name.replace('.', '/');
        if (startsWith(internal, EXCLUSIVE_PREFIXES)) {
            return defineExclusive(name, resolve);
        }
        if (internal.startsWith(OUR_PACKAGE)) {
            // 我们自己的类（登记簿、台账、转换器…）一律交给创建本加载器的那个加载器解析。
            // 为什么必须这样：注入处理器由 MixinMerge 合进宿主类，运行期就在本加载器里解析它的引用。
            // 如果这里自己再 define 一份 dev.unimute.host.*，静态状态会分裂成两份——宿主钩子看到的登记表
            // 与加载器写进去的那份不是同一个对象，「入口点已登记 / 引导已发生」这些进程级事实当场失效。
            return OUR_CLASSES.loadClass(name);
        }
        if (startsWith(internal, PLATFORM_PREFIXES)) {
            return getParent().loadClass(name);
        }
        if (startsWith(internal, BRIDGE_PREFIXES)) {
            // 桥接包只有一条路：父加载器（libraries）。不走 bundled、不走模组——否则同一个接口会被两只加载器
            // 各答一份，ServiceLoader 的 instanceof 当场失败，而报错指向的是「实现不是子类型」。
            Class<?> resolved = super.loadClass(name, resolve);
            reportBridgeOnce(name, internal, resolved);
            return resolved;
        }
        // 宿主/游戏类加载器的查找链，次序写死在这里：**自己的 jar → libraries → bundled 库 → 模组装载器最后**。
        //   · 自己那一级由上面三个分支（独占包 / 我们自己的类 / 平台包）负责，`net/minecraft/**` 永远由本加载器答，
        //     不会被模组抢走——类归属不许换手；
        //   · libraries 与入口 jar 的 bundled 真库（nightconfig、jackson、asm…）在中间：同名不同版本的库
        //     一旦让入口 jar 那份抢先，注入产物校验与重映射都会跟着变（真机代价），所以它们排在模组之前；
        //   · 模组装载器**最后**：宿主类里的注入调用点指向模组自己的类时（Sodium 的 VertexSorters）才轮到这里，
        //     而它只回答「谁定义了它」，不复制字节。
        try {
            return super.loadClass(name, resolve);
        } catch (ClassNotFoundException absent) {
            return requirePresent(name, internal, absent);
        }
    }

    /**
     * 最后两级来源：入口 jar 的 bundled 真库，然后才是模组装载器；都没有时把父加载器那条未找到异常原样抛回。
     *
     * <p>模组在后面，是因为「类归属不许换手」：一个名字只要 libraries 或 bundled 能答，就不该由模组的字节回答；
     * 反之宿主类里注入代码引用模组自己的类时，前面几级都答不上，自然落到这里。
     */
    private Class<?> requirePresent(String binaryName, String internal, ClassNotFoundException absent)
            throws ClassNotFoundException {
        Optional<Class<?>> bundled = bundledClass(binaryName, internal);
        if (bundled.isPresent()) {
            return bundled.get();
        }
        Optional<Class<?>> fromMod = Optional.ofNullable(modClass(binaryName));
        if (fromMod.isPresent()) {
            return fromMod.get();
        }
        throw absent;
    }

    /**
     * 这个类是不是入口 jar 里 bundled 的真库提供的：是就交给创建本加载器的那个加载器解析（那里有真库）。
     *
     * <p>判据是「那边有这份资源」，而不是维护一张 bundled 清单：清单会与 {@code scripts/runtime-libs.sh}
     * 的真实打包集合漂移，而资源探测问的就是同一份东西。资源在却装不上是真失败——那不是「那边没有」，
     * 是那份字节坏了，所以抛并点名资源位置；资源不在才回答「不归 bundled 管」。
     */
    private Optional<Class<?>> bundledClass(String binaryName, String internal) {
        return Optional.ofNullable(OUR_CLASSES.getResource(internal + ".class"))
                .map(resource -> loadFromApplication(binaryName, resource));
    }

    /** 从创建本加载器的那个加载器装上这个类；资源在却装不上是那份字节坏了，抛并点名资源位置。 */
    private static Class<?> loadFromApplication(String binaryName, java.net.URL resource) {
        try {
            return OUR_CLASSES.loadClass(binaryName);
        } catch (ClassNotFoundException absent) {
            throw new IllegalStateException("入口 jar 里有 " + resource + " 这份字节，却装不上 " + binaryName
                    + "：这不是「那边没有这个类」，是那份字节坏了（" + absent + "）", absent);
        }
    }

    /**
     * 宿主独占包的 child-first 解析：锁内先看已定义、再由自己定义；字节缺失即带码失败。
     *
     * <p>这里没有「父加载器兜底」那一步：兜底会把同一 package 的一半类换成父层（签名 jar）给的，
     * JVM 随即以 {@code signer information does not match} 拒掉整个加载。
     */
    private Class<?> defineExclusive(String name, boolean resolve) throws ClassNotFoundException {
        synchronized (getClassLoadingLock(name)) {
            Class<?> loaded = findLoadedClass(name);
            if (loaded == null) {
                loaded = findClass(name);
            }
            if (resolve) {
                resolveClass(loaded);
            }
            return loaded;
        }
    }

    @Override
    protected Class<?> findClass(String name) throws ClassNotFoundException {
        String internal = name.replace('.', '/');
        Optional<byte[]> own = ownBytes(internal);
        if (own.isPresent()) {
            byte[] bytes = own.get();
            // 写回校验：变换字节与重映射字节都是我们自己写出来的，坏了必须在这里带码拒绝，
            // 而不是等 JVM 在链接期抛一个指不回「谁写坏了」的 VerifyError。
            if (transformed.containsKey(internal) || (game != null && game.covers(internal))) {
                WrittenBytecodeVerification.requireValid(name, bytes);
            } else if (game != null && startsWith(internal, GAME_NAMESPACE_PREFIXES)) {
                // 游戏命名空间里的类却来自「非改写」的那几条路：它就是绕过了改写器的那一份字节。
                // 名字上看不出异常（{@code com/mojang/blaze3d/**} 本来就叫这个名），但描述符里的混淆名
                // 会在运行期变成一句指回模组的 NoSuchMethodError，所以在这里带码拒绝。
                game.requireNoResidue(name, bytes);
            }
            return defineClass(name, bytes, 0, bytes.length);
        }
        throw new ClassNotFoundException(CLASS_ABSENT + ": " + name + " 取不到字节；逐条查过："
                + absenceReport(internal)
                + (startsWith(internal, EXCLUSIVE_PREFIXES)
                        ? "；该包由本加载器独占定义，不回落父加载器——同一 package 两种来源会让 JVM 以"
                                + " signer information does not match 拒绝整个加载"
                        : ""));
    }

    /**
     * 「这几个来源各自返回什么」的逐条结果。
     *
     * <p>为什么不能只写一句固定文案：上一版括号里列着「变换字节 / 原版 jar / 宿主 jar / 独占包的库字节」，
     * 读起来像「我查过了」，实际一个字都没查——它只是把来源清单抄了一遍。真实代价是排查时被这句话带偏：
     * {@code org.objectweb.asm.ClassWriter} 明明打在入口 jar 里，读到「父加载器也没有提供」只能靠猜。
     * 判断可以错，证据行不许假装查过。
     */
    private String absenceReport(String internal) {
        StringBuilder text = new StringBuilder();
        probe(text, "变换字节", transformed.containsKey(internal));
        probe(text, "原版jar改写", game == null ? null : game.bytes(internal) != null);
        probe(text, "宿主jar", jarBytes(internal).isPresent());
        probe(text, "垫片包", builtinBytes(internal).isPresent());
        probe(text, "独占库字节", libraryClasses.containsKey(internal));
        String mods = String.join(",", exposedModIds());
        append(text, "模组类", mods.isEmpty()
                ? "没有（本加载器还没接模组加载器）"
                : "查过模组 " + mods + "，都不含这个条目");
        ClassLoader parent = getParent();
        if (parent == null) {
            append(text, "父加载器", "无（platform 之上）");
        } else {
            java.net.URL found = parent.getResource(internal + ".class");
            append(text, "父加载器[" + parent.getName() + "]", found == null ? "没有" : "有 " + found);
        }
        return text.toString();
    }

    private static void probe(StringBuilder text, String source, boolean present) {
        append(text, source, present ? "有" : "没有");
    }

    private static void probe(StringBuilder text, String source, Boolean present) {
        append(text, source, present == null ? "没有（改写器未接）" : present ? "有" : "没有");
    }

    private static void append(StringBuilder text, String source, String result) {
        if (text.length() > 0) {
            text.append(", ");
        }
        text.append(source).append('=').append(result);
    }

    /**
     * 一个类的字节，按固定优先序取：变换字节 → 原版 jar 改写 → 宿主 jar 自身的条目 → 垫片包资源 →
     * 独占包的库字节。
     *
     * <p>前两条是本加载器存在的理由（注入后的字节必须上场）；后三条都<b>由我们读、交给
     * {@code defineClass} 定义</b>，因此永远不带 {@code CodeSource}（证书数为 0、signer 为 null），
     * 也就永远不参与 {@code checkCerts} 的比对。
     */
    private Optional<byte[]> ownBytes(String internal) {
        return Optional.ofNullable(transformed.get(internal))
                .or(() -> Optional.ofNullable(game == null ? null : game.bytes(internal)))
                .or(() -> jarBytes(internal))
                .or(() -> builtinBytes(internal))
                .or(() -> Optional.ofNullable(libraryClasses.get(internal)));
    }

    /**
     * 宿主 jar 里某个条目的字节：我们自己把 jar 读进内存（{@link #readClasses}，跳过 {@code META-INF/}），
     * 再 {@code defineClass} 原始字节。
     *
     * <p>为什么不直接把 jar 的 URL 交给 {@code URLClassLoader} 的 define 路径：那条路会给类挂上
     * {@code CodeSource}，而签名 jar 上的 {@code CodeSource} 就是那份证书——同一 package 里一半带证书一半不带，
     * JVM 随即以 {@code signer information does not match} 拒绝。自己读字节则永远不带。
     */
    private Optional<byte[]> jarBytes(String internal) {
        return Optional.ofNullable(hostJarClasses().get(internal));
    }

    /** 懒读宿主 jar 的类字节：一次读齐，之后从内存取，不留任何打开的 jar 句柄（句柄会让 tempDir 删不掉）。 */
    private synchronized Map<String, byte[]> hostJarClasses() {
        if (hostJarClasses == null) {
            try {
                hostJarClasses = readClasses(jarPath);
            } catch (IOException unreadable) {
                throw new IllegalStateException(
                        "宿主 jar 的类条目读不出来: " + jarPath.getFileName() + "（" + unreadable + "）——"
                                + "这不是缺字节，是字节坏了",
                        unreadable);
            }
        }
        return hostJarClasses;
    }

    /**
     * 垫片字节：按 {@link #SHIM_PREFIXES} 判前缀，字节取自我们自己的编译产物。
     *
     * <p>前缀命中却取不到字节时**返回空**，让 {@link #findClass} 走 {@code HOST_CLASS_ABSENT} 并点名这个类——
     * 那是「我们宣布了这个包由自己提供，却没给字节」的唯一正确结局：带码拒绝、可归因、不静默。
     * 这里不抛 {@code IllegalStateException}：缺垫片类与「字节坏了」是两件事，混成同一句诊断会让下一个人
     * 去查构建而不是查缺哪个类。
     */
    private Optional<byte[]> builtinBytes(String internal) {
        return shimBytes(internal);
    }

    /**
     * 一份垫片类的字节：只认我们自己的编译产物，不认应用加载器那条 classpath 上的同名类。
     *
     * <p>为什么不走应用加载器：同一个类名两份定义，{@code instanceof} 当场失效，而模组正是按
     * {@code instanceof} 与接口实现分叉的。前缀判据也只在这里——放在调用方就会长出第二份前缀表。
     */
    static Optional<byte[]> shimBytes(String internal) {
        if (!startsWith(internal, SHIM_PREFIXES)) {
            return Optional.empty();
        }
        // 取不到就是空，交给 findClass 走 HOST_CLASS_ABSENT 并点名这个类——这里不自己造诊断，
        // 一份前缀表配两处「缺字节」的措辞，下一次就会出现两种互相矛盾的证据。
        return Optional.ofNullable(OUR_CLASSES.getResource(internal + ".class"))
                .map(HostClassLoader::readShimBytes);
    }

    /** 读一份垫片类的字节；读不动是构建/磁盘问题，抛而不是降级（降级会变成「类不存在」的假证据）。 */
    private static byte[] readShimBytes(java.net.URL entry) {
        try (InputStream input = entry.openStream()) {
            return readAll(input);
        } catch (IOException unreadable) {
            throw new IllegalStateException("垫片类字节读不出来: " + entry + "（" + unreadable + "）", unreadable);
        }
    }

    /**
     * 读一个 jar 里全部类的字节：内部名 → 字节。跳过 {@code META-INF/}，累计字节超上限即失败。
     *
     * <p>给注入层当宿主类输入用；顺序无关（返回排序后的映射），同一 jar 两次读取结果相等。
     *
     * <p>跳过整个 {@code META-INF/} 同时覆盖签名条目（{@code *.SF}、{@code *.RSA}、{@code *.DSA}、
     * {@code *.EC}）与 multi-release 变体：我们不做签名校验，签名条目也不是类字节。把它们读进来当类，
     * 只会让「哪些字节来自我们」这件事变得说不清。
     *
     * <p>读不动（不是 zip 容器、条目被截断）时抛 {@link UnusableJarException}，由入口折算成带码拒绝
     * {@link UnusableJarException#CODE}。分桶判据写死在这里：**只有我们自己代码里的不变量被破坏才配记
     * {@code INTERNAL_DEFECT}；输入字节坏（jar、清单、映射、版本 json）永远是带码拒绝并点名那一项**——
     * 把「输入坏」记成「加载器内部缺陷」等于把玩家的环境问题伪装成我们的崩溃，两边都查不到真因。
     */
    public static Map<String, byte[]> readClasses(Path jar) throws IOException {
        Objects.requireNonNull(jar, "jar");
        Map<String, byte[]> classes = new TreeMap<>();
        long total = 0;
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (!name.endsWith(".class") || name.startsWith(META_INF)) {
                    continue;
                }
                byte[] bytes = readAll(zip.getInputStream(entry));
                total += bytes.length;
                if (total > MAX_HOST_BYTES) {
                    throw new IOException("宿主 jar 的类字节总量超过上限 " + MAX_HOST_BYTES + " 字节: " + jar.getFileName());
                }
                classes.put(name.substring(0, name.length() - ".class".length()), bytes);
            }
        } catch (ZipException | EOFException unusable) {
            throw new UnusableJarException(jar, reasonOf(unusable), unusable);
        }
        return new LinkedHashMap<>(classes);
    }

    /**
     * 只验输入 jar 可读：打开 zip、完整读出一条类字节，其余不保留。
     *
     * <p>为什么单独一个入口：不给 {@code --run} 时我们只建索引、不读字节，坏 jar 会让索引为空而判决仍然是
     * {@code PASS}——那是一条把「我们读不动」伪装成「一切正常」的假通过。判据与 {@link #readClasses}
     * 同一句：输入坏是带码拒绝，不是内部缺陷；跳过哪些条目的判据也同一句（{@code META-INF/} 下的签名条目与
     * multi-release 变体都不算可验的类字节，只有它们时这个 jar 就是「没有类」而不是「读不动」）。
     */
    public static void verifyReadable(Path jar) throws IOException {
        Objects.requireNonNull(jar, "jar");
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (name.endsWith(".class") && !name.startsWith(META_INF)) {
                    readAll(zip.getInputStream(entry));
                    return;
                }
            }
        } catch (ZipException | EOFException unusable) {
            throw new UnusableJarException(jar, reasonOf(unusable), unusable);
        }
    }

    /**
     * 独占包里只存在于库 jar 的类（{@code com.mojang.brigadier}、{@code com.mojang.serialization}…）：
     * 由我们自己读、自己定义，因此它们与 {@code com.mojang.blaze3d} 这类客户端 jar 里的类落在同一个
     * 加载器和同一个 package 上，signer 集合恒为空。
     *
     * <p>只取独占包前缀的条目：其余库类（netty、gson…）照旧由库加载器定义，不在这里复制一份，
     * 否则同一个类会存在两份静态状态。
     *
     * <p>{@link #UNSUPPORTED_SHIM_PREFIXES} 那一族被剔掉：它们引用的类型在 1.20.1 不存在，
     * 端上去必然链接失败。剔掉之后，模组要它们会得到点名类名的 {@code HOST_CLASS_ABSENT}。
     */
    static Map<String, byte[]> readExclusiveLibraryClasses(List<Path> libraryJars) throws IOException {
        Map<String, byte[]> classes = new TreeMap<>();
        long total = 0;
        for (Path jar : libraryJars) {
            try (ZipFile zip = new ZipFile(jar.toFile())) {
                var entries = zip.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry entry = entries.nextElement();
                    String name = entry.getName();
                    if (!name.endsWith(".class") || name.startsWith(META_INF)) {
                        continue;
                    }
                    String internal = name.substring(0, name.length() - ".class".length());
                    if (!startsWith(internal, EXCLUSIVE_PREFIXES) || startsWith(internal, UNSUPPORTED_SHIM_PREFIXES)) {
                        continue;
                    }
                    byte[] bytes = readAll(zip.getInputStream(entry));
                    total += bytes.length;
                    if (total > MAX_HOST_BYTES) {
                        throw new IOException("独占包的库类字节总量超过上限 " + MAX_HOST_BYTES + " 字节: "
                                + jar.getFileName());
                    }
                    classes.putIfAbsent(internal, bytes);
                }
            } catch (ZipException | EOFException unusable) {
                throw new UnusableJarException(jar, reasonOf(unusable), unusable);
            }
        }
        return classes;
    }

    private static boolean startsWith(String internal, List<String> prefixes) {
        for (String prefix : prefixes) {
            if (internal.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private static String reasonOf(Exception unusable) {
        String message = unusable.getMessage();
        return message == null || message.isBlank()
                ? unusable.getClass().getSimpleName()
                : unusable.getClass().getSimpleName() + ": " + message;
    }

    /**
     * 输入 jar 的字节不可用：不是 zip 容器、中央目录损坏、条目被截断。
     *
     * <p>它不是内部缺陷，因此不落 {@code INTERNAL_DEFECT}，而是带着 {@link #CODE} 与出事文件名走带码拒绝：
     * 玩家要看到的是「哪个文件坏了、为什么」，不是我们的首三帧。
     */
    public static final class UnusableJarException extends IOException {

        /** 拒绝码：库/宿主 jar 的字节本身不可用。 */
        public static final String CODE = "LIBRARY_JAR_UNUSABLE";

        private final transient Path jar;
        private final String reason;
        private static final long serialVersionUID = 1L;

        UnusableJarException(Path jar, String reason, Throwable cause) {
            super(CODE + " jar=" + jar + " reason=" + reason, cause);
            this.jar = jar;
            this.reason = reason;
        }

        public Path jar() {
            return jar;
        }

        public String reason() {
            return reason;
        }
    }

    private static byte[] readAll(InputStream stream) throws IOException {
        try (InputStream input = stream) {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            input.transferTo(buffer);
            return buffer.toByteArray();
        }
    }
}
