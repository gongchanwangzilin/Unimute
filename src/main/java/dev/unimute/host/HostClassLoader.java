package dev.unimute.host;

import dev.unimute.failure.HostCodes;
import dev.unimute.preflight.host.HostClassView;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.security.CodeSource;
import java.security.ProtectionDomain;
import java.security.cert.Certificate;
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
 * 加载掉——一旦先加载，变换后的字节就永远没机会上场。所以宿主类只由本加载器定义，模组类由各自的
 * {@link ModClassLoader} 定义，它们的父是本加载器。
 *
 * <p><b>两个工厂的父加载器不同，差别是实打实的</b>（早先这里写「父加载器是平台加载器」，
 * 与下面第三域的「第三方库唯一主人是 app 加载器」自相矛盾）：
 * <ul>
 *   <li>{@link #open}：父 = **平台加载器**。{@code java.*} 正常，但 netty / gson / slf4j 这些在 app 加载器上的
 *       第三方库**一条都解析不到**——需要第三方库的调用方不许走这条；</li>
 *   <li>{@link #openRemapped}：父 = 本类所属的 **app 加载器**（{@code OUR_CLASSES}），第三方库可解析，
 *       这也是类头第三域所指的那条路。</li>
 * </ul>
 * 两条路都在构造前打一行 {@code host-loader parent=… path=…}，让「本次走的是哪条路」在日志里可见，
 * 不靠读代码推。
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
 *   <li><b>其余第三方库</b>（netty、gson、log4j…）：<b>只有一个主人</b>——父加载器，也就是 JVM 的 app
 *       加载器（启动 classpath 上那批库 jar）。本加载器不为它们另建加载器：同一批 jar 在两条链上各有一份，
 *       同一个名字就有两个 Class（真机 {@code org/slf4j/MarkerFactory}）。父层给不出才失败。</li>
 * </ol>
 *
 * <p>另有一条不变量让 signer 问题在源头消失：本加载器<b>只定义自己读出来的字节</b>，一次都不让
 * {@code URLClassLoader} 从 jar URL 自己 define——那条路会把类挂到 jar 位置上，签名 jar 上那份
 * {@code CodeSource} 就是证书。我们自己 define 时挂的是一份**有位置、无证书**的域
 * （{@code new CodeSource(位置, (Certificate[]) null)}）：证书集恒为 {@code null}，
 * {@code getSigners()} 与 {@code getCertificates()} 都是 {@code null}，于是 {@code ClassLoader.checkCerts}
 * 没有可比对的东西，那个 {@code SecurityException} 无从产生。
 *
 * <p><b>为什么必须给位置</b>：位置为 null 时，模组读
 * {@code Minecraft.class.getProtectionDomain().getCodeSource().getLocation()} 会在自己的入口点里
 * 撞 {@code NullPointerException}（与 {@link ModClassLoader} 里那段同一个病）。位置取的是本加载器
 * 服务的那份 jar（重映射路径下就是原版客户端 jar，宿主 jar 路径下就是宿主 jar）。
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
     * <p>所以这一族**只走父加载器（app）那一级**：不进 bundled（入口 jar），也不进模组。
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
    /** 独占包里那些只存在于库 jar 的类的字节（{@code com.mojang.brigadier} 这类），由我们自己读、自己定义。 */
    private final Map<String, byte[]> libraryClasses;
    private final Path jarPath;

    /** 本加载器定义的所有类共用的域：位置是本加载器服务的 jar，证书恒为 {@code null}。见类头那条不变量。 */
    private final ProtectionDomain protectionDomain;
    /**
     * 宿主类视图（一份条目答三套写法）：用来把「同一份类以另一个名字被问到」接成同一个 Class。
     *
     * <p>为空表示这条加载路径没有视图（证据探针、单元夹具）：那时不做别名，宁可报缺席，
     * 也不拿一张自己拼的表去猜——猜出来的名字会把加载器缺陷伪装成「宿主里没有这个类」。
     */
    private HostClassView hostView;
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
            Map<String, byte[]> libraryClasses,
            ClassLoader parent)
            throws IOException {
        super("host:" + hostJar.getFileName(), new java.net.URL[] {hostJar.toUri().toURL()}, parent);
        this.game = game;
        Map<String, byte[]> copy = new TreeMap<>();
        for (Map.Entry<String, byte[]> entry : transformed.entrySet()) {
            copy.put(entry.getKey().replace('.', '/'), entry.getValue().clone());
        }
        this.transformed = copy;
        this.libraryClasses = new TreeMap<>(libraryClasses);
        this.jarPath = hostJar;
        this.protectionDomain = new ProtectionDomain(
                new CodeSource(hostJar.toUri().toURL(), (Certificate[]) null), null);
        reportHeldBridgeNames(hostJar);
        // 装配自证：无条件打印，`files=0` 也打。没有这一行时「AT 读了 0 个文件」与「装配根本没被调用」
        // 在日志里长得一模一样，而两者的修法完全不同（前者是数据没发出去，后者是接线漏了）。
        System.out.println(dev.unimute.inject.at.AccessTransformerEngine.summary());
        // access widener 的自证行同样无条件打印：`declared=0` 与「装了但只命中 0 条」是两个事实，
        // 而两者的修法完全不同（前者是制品没声明，后者是我们的目标名/命名空间对不上）。
        System.out.println(AccessWidenerEngine.summary());
        // 接口注入的自证行同样无条件打印：`table=absent` 与「表装了但一条没命中」必须能分开。
        System.out.println(InterfaceInjection.line("loading"));
        // 能力存档的已知边界：进启动摘要，不只写在 javadoc 里——数据不落盘是玩家会遇到的事，
        // 而 javadoc 只有改代码的人看。方向必须写清：不是「格式不同」这种中性话，是「根本没有写出点」。
        System.out.println("capability-storage format=none keyed-by=attach-key"
                + " write=none read=none upstream-read=not-supported"
                + " note=能力数据不落盘（我们没有 serializeCaps/deserializeCaps 的调用点，入口已删），"
                + "表现为静默少功能、不崩"
                + " trigger=任何一次存档重载——世界保存再载入后挂在物品/方块实体上的能力全部消失"
                + "（不是上游格式兼容问题，是我们没有写出点）；载入已有 Forge 存档读不回是同一件事的附带后果"
                + " code=" + HostLauncher.CAPABILITY_PERSISTENCE_GAP + " mod=host");
        // 静态成员补丁那一条不在这里报：报「装不上」是装配点（HostPatches.install）的决定，
        // 而装载器的构造发生在装配之前——在这里报会把「后来装上了」也印成缺口。
    }

    /**
     * 宿主手里握着、但**不许由宿主作答**的桥接类有多少个：真机一行 {@code bridge-split … holds-class=yes
     * same-owner=no} 说明宿主 jar 里也有 {@code org/slf4j/**} 的字节（索引为了注入类表把库并了进去）。
     *
     * <p>现在 {@link #BRIDGE_PREFIXES} 让父层独答，所以不会炸；但「宿主持有而不答」这件事本身要能数出来，
     * 否则哪天有路径让宿主 child-first 定义这些名字，「实现不是子类型」会原样回来，而且没人知道有多少个。
     * 只数条目名，不读字节——这条只在建加载器时印一次。
     */
    private static void reportHeldBridgeNames(Path hostJar) {
        java.util.List<String> held = new java.util.ArrayList<>();
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(hostJar.toFile())) {
            java.util.Enumeration<? extends java.util.zip.ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                String name = entries.nextElement().getName();
                if (!name.endsWith(".class")) {
                    continue;
                }
                for (String prefix : BRIDGE_PREFIXES) {
                    if (name.startsWith(prefix)) {
                        held.add(name);
                        break;
                    }
                }
            }
        } catch (IOException unreadable) {
            reportDefect("host-held-bridge count=unreadable jar=" + hostJar.getFileName()
                    + " reason=" + unreadable + "（这条只影响观测；宿主类解析自身有各自的码）");
        }
        if (!held.isEmpty()) {
            java.util.Collections.sort(held);
            System.out.println("host-held-bridge names=" + held.size()
                    + " rule=parent-only jar=" + hostJar.getFileName()
                    + " first=" + held.get(0));
        }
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
        // 父加载器写进启动摘要：这条路的第三方库解析不了（见类头第三域与 open/openRemapped 的差异说明）。
        // 打印而不是只在 javadoc 里写，是因为「本次走的是哪条路」属于运行期事实，读者不该靠读代码猜。
        System.out.println("host-loader parent=platform path=open"
                + " third-party-libs=unresolvable"
                + "（netty/gson/slf4j 这类库在 app 加载器上，本路父是平台加载器，故一条都解析不到；"
                + "需要第三方库时走 openRemapped）");
        return new HostClassLoader(hostJar, transformed, null, Map.of(), platform);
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
        // 库类只有一个主人：JVM 的 app 加载器（启动 classpath 上那 64 个 jar）。这里**不再自建库加载器**——
        // 同一批 jar 在 -cp 上已有一份，再建一只就有两个同名 Class：真机 org/slf4j/MarkerFactory 两个身份
        // → SLF4JServiceProvider not a subtype → ClassCircularityError → HOST_LOADER_UNRESOLVED。
        // 这不是 slf4j 一家的事，netty/brigadier/guava 全在那一批里，只是还没撞到 instanceof。
        ClassLoader parent = OUR_CLASSES;
        System.out.println("host-loader parent=app path=openRemapped"
                + " third-party-libs=resolvable"
                + "（父是本类所属的 app 加载器；这也是类头第三域「第三方库唯一主人」所指的那条）");
        return new HostClassLoader(
                vanillaJar, transformed, game, readExclusiveLibraryClasses(jars), parent);
    }

    /**
     * 夹具入口：把父加载器换成记账代理，验「宿主独占包一次都没问父加载器」。
     *
     * <p>生产路径只走 {@link #open}/{@link #openRemapped}；父加载器在生产里只有两种形态（平台加载器、
     * app 加载器），没有第三种可选，因此不把这个参数暴露给公开 API。包内可见与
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
                hostJar, transformed, null, libraryClasses == null ? Map.of() : libraryClasses, parent);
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

    /** 我们亲手 define 过的类名 → 字节摘要，用来分辨「同一份」与「同名不同字节」。 */
    private final Map<String, String> definedDigests = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 在宿主加载器里定义一个由我们生成的类（例如 Forge 侧兼容垫片）。
     *
     * <p><b>同名不等于同一份</b>：早先这里是「已经加载过就直接返回」，于是**第二份不同字节的同名类被无声丢掉**——
     * 那是最不能留的形态（跑起来的是哪一份谁都说不清，症状还会以别人的名义出现）。现在分三种结局：
     * <ul>
     *   <li>字节摘要相同：这是同一次定义的重复请求，返回已加载的类，语义不变；</li>
     *   <li>字节摘要不同：<b>抛</b> {@link IllegalStateException}，两个摘要都写进消息——重复定义是执行器自己的缺陷，
     *       让它响亮失败，而不是悄悄用先到的那一份；</li>
     *   <li>类已存在但我们没记过它的字节（由别的路径装进来的）：同样抛，消息里说明「无法判断是不是同一份」。</li>
     * </ul>
     *
     * <p><b>边界（未处理，别误判成设计如此）</b>：若「同名不同字节」来自**两个不同制品**（两个模组各自 shade
     * 了同一个库的不同版本），那在语义上是**模组间冲突**，按项目口径应当「显式拒绝 + 给出两个来源 + 停」，
     * 而不是走这里的内部不变量抛成 {@code EXIT=3}。今天语料里没见到这种形态，所以暂按执行器不变量抛；
     * 真见到时应改成带码的制品级拒绝（需要拿到两个来源）。
     */
    public Class<?> define(String binaryName, byte[] bytecode) {
        Objects.requireNonNull(binaryName, "binaryName");
        Objects.requireNonNull(bytecode, "bytecode");
        synchronized (getClassLoadingLock(binaryName)) {
            Class<?> already = findLoadedClass(binaryName);
            if (already != null) {
                String incoming = digestOf(bytecode);
                String recorded = definedDigests.get(binaryName);
                if (incoming.equals(recorded)) {
                    return already;
                }
                if (recorded == null) {
                    throw new IllegalStateException(
                            "同名类已存在但本加载器没记过它的字节，无法判断是否同一份: " + binaryName
                                    + " incoming=" + incoming + "（先到的那一份可能来自 findClass 那条路）");
                }
                throw new IllegalStateException(
                        "同名类被两份不同字节定义: " + binaryName
                                + " defined=" + recorded + " incoming=" + incoming
                                + "（重复定义是执行器自己的缺陷，不许静默取先到的那一份）");
            }
            // 这条入口同样是我们写字节、我们定义：与 findClass 那条一样先过写回校验。
            WrittenBytecodeVerification.requireValid(binaryName, bytecode);
            Class<?> defined = defineClass(binaryName, bytecode, 0, bytecode.length, protectionDomain);
            definedDigests.put(binaryName, digestOf(bytecode));
            return defined;
        }
    }

    /**
     * 字节的稳定摘要（SHA-256 十六进制）。只用于分辨「同一份」与「同名不同字节」，
     * 不进任何报告或日志的判定口径，所以不需要按内容寻址那套更重的机制。
     */
    private static String digestOf(byte[] bytecode) {
        try {
            byte[] hash = java.security.MessageDigest.getInstance("SHA-256").digest(bytecode);
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException missing) {
            throw new IllegalStateException("JVM 没有 SHA-256", missing);
        }
    }

    /** 关掉自身句柄。关不掉就是环境故障，抛给调用方折成诊断，不做「关了一半就当成功」的降级。 */
    @Override
    public void close() throws IOException {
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
     * 桥接包第一次解析就把「谁定义它」打出来，并且**同一次打印里**说明链上还有谁握着这份字节。
     *
     * <p>为什么要提前打：等到 {@code not a subtype} 再查时，日志里只剩「实现自己的 {@code <clinit>} 失败」，
     * 真正的因（两份同名类）已经被淹没。
     *
     * <p><b>观测不许有加载副作用</b>：这里只用 {@code getResource} 问「那边有没有这份字节」，
     * <b>绝不</b> {@code Class.forName}。真机上 {@code LogUtils.<clinit>} 正要这个类时我们进来报告，
     * 若在同一个名字上再发一次加载，JVM 判为 {@code ClassCircularityError}——观测把游戏弄崩了，
     * 而栈指向 {@code LogUtils}，看起来像游戏的问题。而这个类此刻已经解析完了：
     * 「谁定义它」由传进来的 {@code resolved} 直接给出，不需要再加载任何东西。
     */
    private void reportBridgeOnce(String binaryName, String internal, Class<?> resolved) {
        if (!bridgeReported.add(internal)) {
            return;
        }
        ClassLoader definer = resolved.getClassLoader();
        System.out.println("bridge-api name=" + internal
                + " answered-by=" + label(definer)
                + " creator-copy=" + (holdsClass(OUR_CLASSES, internal) ? "yes" : "no")
                + " rule=parent-only");
        // 同一个名字只要被两只加载器各握一份字节，ServiceLoader 的 isAssignableFrom 就会失败，
        // 而报错写的是「实现不是子类型」——那行不指向真正的因。所以这里把**链上每一只加载器**
        // 是否握着这份字节并排打出来：一眼能看出是漏了某个前缀还是有人绕过了 findClass。
        java.util.Set<ClassLoader> candidates = new java.util.LinkedHashSet<>(
                java.util.Arrays.asList(getParent(), OUR_CLASSES, this));
        for (ClassLoader candidate : candidates) {
            System.out.println("bridge-split iface=" + internal + " iface-loader=" + label(definer)
                    + " candidate=" + label(candidate)
                    + " holds-class=" + (holdsClass(candidate, internal) ? "yes" : "no")
                    + " same-owner=" + (candidate == definer ? "yes" : "no"));
        }
    }

    /** 二进制名 ↔ 内部名只差分隔符；两处都出现，写一次。 */
    private static String internalOf(String binaryName) {
        return binaryName.replace('.', '/');
    }

    /** 字节的前 8 位 sha256：诊断行里要能分辨「同一份」与「不同份」，又不必贴整段十六进制。 */
    private static String sha8(byte[] bytes) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder text = new StringBuilder(8);
            for (int index = 0; index < 4; index++) {
                text.append(String.format("%02x", digest[index]));
            }
            return text.toString();
        } catch (java.security.NoSuchAlgorithmException absent) {
            throw new IllegalStateException("JDK 没有 SHA-256，无法给出字节指纹", absent);
        }
    }

    /** 某只加载器握不握着这份字节：只看资源表，不装类——装类就有副作用，而这里只做观测。 */
    private static boolean holdsClass(ClassLoader loader, String internal) {
        return loader != null && loader.getResource(internal + ".class") != null;
    }

    /** 加载器名@身份哈希：两只同名加载器只能靠身份哈希区分，名字本身会完全一样。 */
    private static String label(ClassLoader loader) {
        return loader == null ? "bootstrap" : loader.getName() + "@" + Integer.toHexString(System.identityHashCode(loader));
    }

    /** 开放期设一次，之后只读：给的是「实际用于校验的那一份」视图，不是另建一份。 */
    public void hostView(HostClassView view) {
        this.hostView = view;
    }

    /** 目前暴露给本加载器的模组 id，按并入顺序：摘要行与诊断行都读这一处。 */
    public List<String> exposedModIds() {
        synchronized (modLoaders) {
            return List.copyOf(modLoaders.keySet());
        }
    }

    /**
     * 按名在模组加载器里找这个类，同名出现在多个制品时按**来源格式与字节**三分。
     *
     * <p>三种结局，缺一条都会把一种真实情形当成另一种：
     * <ol>
     *   <li><b>同一来源格式的两件都声明同名类</b> → 拒绝。这是模组之间打架，先到者胜会让另一个模组的
     *       {@code instanceof} 静默失效。</li>
     *   <li><b>不同来源格式、字节逐字节相同</b> → 合并。那是同一份库被打进两个制品（自带的
     *       {@code kotlin-stdlib}、{@code joml} 这类），两份字节是同一个类，只装一份，类型身份只有一个。</li>
     *   <li><b>不同来源格式、字节不同</b> → 拒绝，并点名两侧制品与各自字节的 sha。同名的两份不同字节
     *       是两个不同的类，挑哪一份都会让另一侧的调用拿到错的方法表。</li>
     * </ol>
     *
     * <p>合并选哪一份必须**确定性**：按模组 id 字典序取第一个，否则两次启动可能装进不同的那一份。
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
        // 用 loadOwn 而不是 load：load 会先委托父加载器（就是本加载器），本加载器又回头问模组，
        // 同一个名字来回委托直到栈耗尽。这里直接由那只加载器定义自己的字节，单向。
        if (owners.size() == 1) {
            return owners.get(0).loadOwn(binaryName);
        }
        owners.sort(java.util.Comparator.comparing(ModClassLoader::modId));
        java.util.Set<String> families = new java.util.LinkedHashSet<>();
        for (ModClassLoader owner : owners) {
            families.add(owner.sourceLoader());
        }
        String described = owners.stream()
                .map(owner -> owner.modId() + "(" + owner.sourceLoader() + ", " + owner.jar().getFileName() + ")")
                .collect(java.util.stream.Collectors.joining(" 与 "));
        if (families.size() < owners.size()) {
            throw new IllegalStateException("类名冲突：" + binaryName + " 同时出现在 " + described
                    + " 的制品里，且其中两件是同一来源格式；冲突不降级——先到者胜会让另一个模组的 instanceof 静默失效");
        }
        ModClassLoader first = owners.get(0);
        byte[] reference = first.classBytesOf(internalOf(binaryName));
        for (ModClassLoader other : owners.subList(1, owners.size())) {
            byte[] bytes = other.classBytesOf(internalOf(binaryName));
            if (!java.util.Arrays.equals(reference, bytes)) {
                throw new IllegalStateException("类名冲突：" + binaryName + " 在 " + described
                        + " 里字节不同（" + sha8(reference) + " vs " + sha8(bytes)
                        + "）；跨来源格式的同名类只允许逐字节相同（同一份库被打进两个制品），"
                        + "不同就是两个类，装哪一份都会让另一侧拿到错的方法表");
            }
        }
        // 合并：只装一份，但必须说出来——「两个制品里都有这个类、我们用了一份」是观测，不许静默。
        System.out.println("modclass-merge name=" + binaryName + " mods=" + owners.stream()
                .map(ModClassLoader::modId).toList() + " families=" + families
                + " bytes.sha256=" + sha8(reference) + " 决定=取 " + first.modId());
        return first.loadOwn(binaryName);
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
            // 桥接包只有一条路：父加载器（app，即启动 classpath 上的那批库）。不走 bundled、不走模组——
            // 否则同一个接口会被两只加载器各答一份，ServiceLoader 的 instanceof 当场失败，
            // 而报错指向的是「实现不是子类型」。
            Class<?> resolved = super.loadClass(name, resolve);
            reportBridgeOnce(name, internal, resolved);
            return resolved;
        }
        // 宿主/游戏类加载器的查找链，次序写死在这里：**自己的 jar → 父层（app 的库）→ 模组装载器最后**。
        //   · 自己那一级由上面三个分支（独占包 / 我们自己的类 / 平台包）负责，`net/minecraft/**` 永远由本加载器答，
        //     不会被模组抢走——类归属不许换手；
        //   · 第三方库（netty、brigadier、log4j…）只有一个主人：父层那只 app 加载器。库**不再**由本加载器另建
        //     一只 URLClassLoader 去答——同一批 jar 在 -cp 上已有一份，两只加载器答同一个名字就有两个 Class；
        //   · 模组装载器**最后**：宿主类里的注入调用点指向模组自己的类时（Sodium 的 VertexSorters）才轮到这里，
        //     而它只回答「谁定义了它」，不复制字节。
        try {
            return super.loadClass(name, resolve);
        } catch (ClassNotFoundException absent) {
            return requirePresent(name, absent);
        }
    }

    /**
     * 最后一级来源：模组装载器。父加载器就是 app（库的唯一主人），所以这里只剩这一级；
     * 答不上时把父加载器那条未找到异常原样抛回，不新造一个「我们也没找到」的说法。
     *
     * <p>模组放在最后，是因为「类归属不许换手」：一个名字只要父层（app，即库与入口 jar 的真库）能答，
     * 就不该由模组的字节回答；反之宿主类里注入代码引用模组自己的类时，父层答不上，自然落到这里。
     */
    private Class<?> requirePresent(String binaryName, ClassNotFoundException absent)
            throws ClassNotFoundException {
        Class<?> fromMod = modClass(binaryName);
        if (fromMod != null) {
            return fromMod;
        }
        throw absent;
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
                try {
                    loaded = findClass(name);
                } catch (NoClassDefFoundError absent) {
                    throw classAbsent(name, absent);
                }
            }
            if (resolve) {
                try {
                    resolveClass(loaded);
                } catch (NoClassDefFoundError absent) {
                    throw classAbsent(name, absent);
                }
            }
            return loaded;
        }
    }

    /**
     * 缺类是「我们视野里没有这个类」这一档，不许以 {@code NoClassDefFoundError} 的形态离开加载器。
     *
     * <p>为什么必须在这里收：{@code defineClass} 本身不解析超类，超类缺了要到 {@code resolveClass}
     * 或第一次链接才炸，那时抛的是 {@code NoClassDefFoundError}——它一路穿到进程边界，被读成
     * 「加载器崩了」（退出码 3），而真相是「我们没提供这个类」。两者的处置完全不同：
     * 前者是 {@code EXIT=1} 的带码拒绝，后者是不该发生的内伤。
     *
     * <p>形态选 {@code ClassNotFoundException} 而不是我们自己的失败类型：{@code loadClass} 的契约就是它，
     * JVM 在模组字节链接期也只会把这一种当作「这个类没有」，其余异常会变成另一层语义。码与证据写进消息，
     * 原文挂在 cause 上——{@code NoClassDefFoundError} 的 cause 链一眼能看到是谁要的。
     */
    private ClassNotFoundException classAbsent(String name, NoClassDefFoundError absent) {
        String missing = absent.getMessage() == null ? name : absent.getMessage();
        String internal = missing.replace('.', '/');
        System.out.println("class-absent name=" + internal + " requester=" + requesterOf()
                + " via=" + name.replace('.', '/'));
        // cause 必须由构造器一并给出：{@code ClassNotFoundException(String)} 内部走的是
        // {@code super(s, null)}，cause 已经被「初始化成 null」，之后再 {@code initCause} 会抛
        // {@code IllegalStateException: Can't overwrite cause}——于是「缺超类」这条路离开加载器的不是
        // 带码的 CNFE，而是一句与缺类无关的 ISE，读的人无从知道缺的是哪一环。
        return new ClassNotFoundException(CLASS_ABSENT + ": " + missing
                + " 解析 " + name + " 的过程中缺这一环，取不到字节；请求方 " + requesterOf()
                + "；逐条查过：" + absenceReport(internal)
                + dev.unimute.boot.PinnedLibraries.attributionFor(internal)
                        .map(line -> "；" + line + " requester=" + requesterOf())
                        .orElse(""),
                absent);
    }

    /**
     * 表要把某个原版类的超类换成别的类时，那一侧必须真的取得到。
     *
     * <p>写死一个取不到的超类不会在定义期报错（JVM 延迟解析），要到第一次 {@code new} 才炸，
     * 而那时栈在构造器上——读的人看不出这是「我们换错了父类」。所以在这里问一句。
     */
    private boolean resolvableSuper(String internal) {
        try {
            Class.forName(internal.replace('/', '.'), false, this);
            return true;
        } catch (ClassNotFoundException absent) {
            // 「取不到」不是默认值，是一条带码的判决：返回 false 会让调用方那句 throw 看起来是
            // 唯一出口，实际吞掉的是这个异常自己的类型与消息（它是延迟解析失败的唯一现场）。
            throw new IllegalStateException(HostCodes.INTERFACE_INJECTION_SUPER_UNRESOLVED
                    + ": 宿主加载器里取不到 " + internal + "（换上去只会在第一次实例化时炸）", absent);
        }
    }

    /**
     * 「往原版类里补静态成员」这条路这次没装上：记一条门面缺口，进启动摘要「本次加载我们放弃了什么」。
     *
     * <p><b>判据已经从「机制没接」改成「表里有几行、donor 在不在」</b>：机制与装配点都已就位
     * （{@code host/patch/HostPatches} → {@code ForgePatchMembers} → 补丁表），剩下的缺口是
     * **donor 产物没随分发发布**，所以这次一个成员也补不上。报的是这个事实，不是「代码没写」。
     *
     * <p>为什么每次启动都记：判据是机制层的事实（表里有 N 行要补），不是「这个模组恰好需要它」。
     * 按需才报会漏掉最坏的那种——模组撞 {@code NoSuchMethodError} 时报错指向它自己，
     * 而我们的日志里什么都没有。
     */
    public static void reportStaticMemberPatchUnavailable() {
        int tableRows = dev.unimute.inject.patch.ForgeVanillaPatchTable.entries().size();
        HostBridge.recordGap(HostLauncher.STATIC_MEMBER_PATCH_UNAVAILABLE, "static-member-patch",
                "往原版类里补静态成员：补丁表里有 " + tableRows + " 行要补，但本次分发没带 donor 产物"
                        + "（META-INF/unimute-patch-donors.properties 不在），装配点因此什么都没装。"
                        + "上游补在原版类上的成员（class_4696#getRenderLayers 这类）一个都不会长出来，"
                        + "需要它们的模组会在链接期撞 NoSuchMethodError，而报错指向模组自己",
                HostBridge.ATTRIBUTION_OURS);
    }

    @Override
    protected Class<?> findClass(String name) throws ClassNotFoundException {
        String internal = name.replace('.', '/');
        if (startsWith(internal, UNSUPPORTED_SHIM_PREFIXES)) {
            // 这一子树引用的类型在 1.20.1 根本不存在（1.12 的 launchwrapper），端上来必然在链接期炸。
            // 判据必须写在**字节的唯一入口**上：上一版只写进 readExclusiveLibraryClasses，于是另一条来源
            // 照旧供字节，模组得到的不是「点名类名的拒绝」，而是 resolveClass 时一句
            // NoClassDefFoundError——读的人只看到「链接失败」，看不出这是我们有意不支持。
            throw new ClassNotFoundException(CLASS_ABSENT + ": " + name
                    + " 属于我们明确不支持的垫片子树（它引用 1.12 时代已不存在的类型），本加载器不提供它的字节");
        }
        Optional<byte[]> own = ownBytes(internal);
        if (own.isPresent()) {
            byte[] bytes = own.get();
            // AT 只作用在**宿主侧原版类**上：模组自己的类不经过这里（那是「放宽原版的可见性」，
            // 对模组类没有语义）。放在写回校验之前，校验器看到的就是最终会进 JVM 的那份字节。
            // 与 ClassTransforms 是同一条类变换链上的相邻两步，不是第二套 classloader。
            bytes = dev.unimute.inject.at.AccessTransformerEngine.apply(internal, bytes);
            // access widener 与 AT 是同一条链上的相邻两步，判据不同、位置相同：都必须在字节进 JVM 之前落地。
            bytes = AccessWidenerEngine.apply(internal, bytes);
            // access 位白名单：Forge 有几处 API 成立的前提是加载期摘掉原版的类级修饰符
            // （Ingredient 的 FINAL、EnchantmentCategory 的 ABSTRACT）。白名单外一个字节不动，
            // 命中时逐条打 class-transform 行。放在静态成员补丁之前：补丁那一步可能依赖类已不是 abstract。
            bytes = ClassTransforms.apply(internal, bytes);
            // 上游给原版类补的静态成员（{@code class_4696#getRenderLayers} 这一类）必须在这里长上去：
            // 模组是直接 {@code invokestatic} 打到原版类上的，类一旦定义字节就定死，这里是最后一次机会。
            // 放在写回校验之前：校验器看到的就是最终会进 JVM 的那份字节。
            bytes = StaticMemberPatch.apply(internal, bytes);
            // Forge 的 interface injection：{@code implements IForge*} 必须在 defineClass 之前长上去——
            // 模组字节里是 INVOKEINTERFACE 打到接口上，类不实现那个接口就是链接期失败。
            bytes = InterfaceInjection.apply(internal, bytes, this::resolvableSuper);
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
            return defineClass(name, bytes, 0, bytes.length, protectionDomain);
        }
        // 别名：视图说这个名字以另一套写法存在时，把那一份类**同一个对象**交回去。
        // 不许按请求名再定义一份——两份 Class 身份会让 instanceof、注入身份与反射三处静默分叉。
        if (hostView != null) {
            HostClassView.Lookup lookup = hostView.resolve(internal);
            if (lookup instanceof HostClassView.Lookup.Hit hit && !hit.internalName().equals(internal)) {
                try {
                    return loadClass(hit.internalName().replace('/', '.'), false);
                } catch (ClassNotFoundException aliasedAbsent) {
                    throw new ClassNotFoundException(CLASS_ABSENT + ": " + name + " 在视图里是 "
                            + hit.internalName() + "（" + hit.namespace() + "），但那个内部名也取不到："
                            + aliasedAbsent.getMessage(), aliasedAbsent);
                }
            }
            if (lookup instanceof HostClassView.Lookup.Uncovered uncovered) {
                // 「我们答不了」不许变成一次成功的加载，也不许悄悄折成「不存在」。
                throw new ClassNotFoundException(CLASS_ABSENT + ": " + name + " 我们答不了（"
                        + uncovered.reason() + "）——未覆盖不等于不存在，requester=" + requesterOf());
            }
        }
        // 诊断行（只印不改行为）：缺类时把「谁在要它、那个类是谁定义的」打出来。
        // 这条的存在理由很具体：一次真实启动里 Forge 模组引用 mojmap 名而宿主是 intermediary 空间，
        // 报出来的只有一句 NoClassDefFoundError——分不清「投影没跑」与「投影跑了但没换掉」。
        // 判据是「请求方由哪个加载器定义」：ModClassLoader ⇒ 投影该跑而过；HostClassLoader/父层 ⇒ 投影根本没跑。
        // 独占前缀（`net/fabricmc/**` 这类我们自己的垫片包）里，**模组也可以带同名包**：
        // fabric-api 这个模组自己就带 `net/fabricmc/fabric/impl/**` 与 `net/fabricmc/fabric/api/**`。
        // 独占规则只排除「父加载器兜底」（同一 package 两种来源会让 JVM 以 signer mismatch 拒整个加载），
        // **不排除模组装载器**——模组类必须由它自己的加载器定义，否则宿主类里的注入调用点指向它时
        // 就只剩一句 HOST_CLASS_ABSENT，而那个类其实就在某个嵌套模块里。
        if (startsWith(internal, EXCLUSIVE_PREFIXES)) {
            Class<?> fromMod = modClass(name);
            if (fromMod != null) {
                System.out.println("exclusive-prefix-from-mod name=" + internal + " definedBy="
                        + fromMod.getClassLoader().getName());
                return fromMod;
            }
        }
        String requester = requesterOf();
        System.out.println("class-absent name=" + internal + " requester=" + requester);
        // 请求方必须同时进异常消息，不能只打在 stdout：判决行与拒绝记录是从异常消息里取的，
        // 玩家/开发者拿到的那一行如果只有类名，就只能靠猜是谁在要它。
        throw new ClassNotFoundException(CLASS_ABSENT + ": " + name + " 取不到字节，requester=" + requester
                + "；逐条查过：" + absenceReport(internal)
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

    /**
     * 缺类时的请求方：第一个不属于本加载器的栈帧，附上「那个类实际由哪个加载器定义」。
     *
     * <p>只用于诊断，不进任何判决。取不到时给 {@code <unknown>}，而不是编一个名字。
     */
    private static String requesterOf() {
        return java.lang.StackWalker.getInstance(java.lang.StackWalker.Option.RETAIN_CLASS_REFERENCE)
                .walk(frames -> frames
                .filter(frame -> !frame.getClassName().startsWith("dev.unimute.host.HostClassLoader"))
                // 跳过类加载的「管道帧」：它们不是请求方，只是把 loadClass 一层层转发下来的 JDK 自己的代码。
                // 不跳的话，findClass 那条路上的第一帧永远是 {@code java.lang.ClassLoader}，
                // 于是「请求方」这一栏永远是同一句没有信息量的答案——而这一栏的用途恰恰是点名是谁在要它。
                .filter(frame -> !isClassLoadingPlumbing(frame.getClassName()))
                .findFirst()
                .map(frame -> {
                    String cls = frame.getClassName();
                    Class<?> owner = frame.getDeclaringClass();
                    ClassLoader definedBy = owner == null ? null : owner.getClassLoader();
                    return cls + " definedBy="
                            + (definedBy == null ? "<bootstrap>" : definedBy.getClass().getSimpleName());
                })
                .orElse("<unknown>"));
    }

    /** 类加载自身的管道帧：{@code ClassLoader.loadClass/findClass}、{@code Class} 的反射入口、JDK 内部转发。 */
    private static boolean isClassLoadingPlumbing(String className) {
        return className.equals("java.lang.ClassLoader")
                || className.startsWith("java.lang.ClassLoader$")
                || className.equals("java.lang.Class")
                || className.startsWith("jdk.internal.loader.")
                || className.startsWith("jdk.internal.reflect.");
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
