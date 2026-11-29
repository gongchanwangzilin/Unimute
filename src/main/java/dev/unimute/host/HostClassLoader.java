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
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

/**
 * 宿主类加载器：从宿主 jar 里定义游戏类，并优先使用注入层返回的**变换后字节**。
 *
 * <p>为什么需要它：注入改的是宿主类（{@code net.minecraft.*}），这些类不能从 JVM 的 classpath 上先被
 * 加载掉——一旦先加载，变换后的字节就永远没机会上场。所以宿主类只由本加载器定义，父加载器是平台加载器
 * （{@code java.*} 仍在平台之上），模组类由各自的 {@link ModClassLoader} 定义，它们的父是本加载器，
 * 于是模组看得见宿主类、反之不然。
 *
 * <p>能力边界（写出来而不是藏着）：变换后的宿主字节码里若有对**模组侧 handler 类**的引用，
 * 本加载器看不见那些类——那是下一层的联合加载问题，不在本轮的字节使用路径上。
 *
 * <p>读取宿主 jar 时跳过 {@code META-INF/}（签名、multi-release 变体），并对整包字节数设上限，
 * 与 {@code HostClassIndex} 的边界一致：制品的体积限制不因为这里换了读者而放宽。
 */
public final class HostClassLoader extends URLClassLoader implements ClassDefiner {

    /** 读入宿主 jar 的字节总量上限：宿主 jar 是可信输入，但没有理由不设上限。 */
    static final long MAX_HOST_BYTES = 256L * 1024 * 1024;

    /** 我们自己的类所在的包前缀：这些类只由应用加载器定义，本加载器只做转发。 */
    private static final String OUR_PACKAGE = "dev.unimute.";

    /** 创建本加载器的那个加载器：注入处理器在运行期引用的 {@code dev.unimute.**} 由它提供。 */
    private static final ClassLoader OUR_CLASSES = Objects.requireNonNull(
            HostClassLoader.class.getClassLoader(), "HostClassLoader 必须由应用加载器定义，否则没有可转发的目标");

    private final Map<String, byte[]> transformed;
    /** 原版 jar 的运行期途径：{@code null} 表示这次加载的宿主 jar 本身就是 intermediary 命名的。 */
    private final RemappedGameClasses game;
    /** 第三方库的加载器：游戏类引用 brigadier、datafixerupper 这类非 MC 依赖时必须看得见。 */
    private final URLClassLoader libraries;

    private HostClassLoader(
            Path hostJar, Map<String, byte[]> transformed, RemappedGameClasses game, URLClassLoader libraries)
            throws IOException {
        super(
                "host:" + hostJar.getFileName(),
                new java.net.URL[] {hostJar.toUri().toURL()},
                libraries == null ? ClassLoader.getPlatformClassLoader() : libraries);
        this.game = game;
        this.libraries = libraries;
        Map<String, byte[]> copy = new TreeMap<>();
        for (Map.Entry<String, byte[]> entry : transformed.entrySet()) {
            copy.put(entry.getKey().replace('.', '/'), entry.getValue().clone());
        }
        this.transformed = copy;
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
        return new HostClassLoader(hostJar, transformed, null, null);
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
        RemappedGameClasses game = RemappedGameClasses.prepare(readClasses(vanillaJar), names);
        return new HostClassLoader(vanillaJar, transformed, game, libraryLoader(libraryJars));
    }

    /**
     * 第三方库的父层：{@code libraries/} 下那些<b>非</b> MC 依赖（brigadier、datafixerupper、guava…）。
     *
     * <p>游戏类引用它们，而它们不该被我们改名——只把「JDK + 这些库」放进父层，MC 本体只从本加载器出。
     * 传进来的加载器一律打开即用；空清单时退回平台加载器，不做「尽力而为」的静默放宽。
     */
    @dev.unimute.check.ExplicitAbstain(clause = "CLS-004", reason = "没有第三方库时父层就是平台加载器，这是完整形态而不是缺失：库清单在 LoaderMain 的 host-libraries 行可见，\n     * 因此这里返回 null 不丢任何信息")
    private static URLClassLoader libraryLoader(List<Path> libraryJars) throws IOException {
        if (libraryJars == null || libraryJars.isEmpty()) {
            return null;
        }
        java.net.URL[] urls = new java.net.URL[libraryJars.size()];
        for (int index = 0; index < libraryJars.size(); index++) {
            Path jar = libraryJars.get(index);
            if (!Files.isRegularFile(jar)) {
                throw new IOException("库文件不存在或不是普通文件: " + jar);
            }
            urls[index] = jar.toUri().toURL();
        }
        return new URLClassLoader("host:libraries", urls, ClassLoader.getPlatformClassLoader());
    }

    /**
     * 这个加载器能否给出某个类（不触发装载）。
     *
     * <p>父层查询 {@code getResource("net/minecraft/class_1.class")} 对原版 jar 恒为假——
     * 里面的条目是混淆名。所以「宿主有没有这个类」必须问这里，否则一个真存在的游戏类会被判成缺口。
     */
    public boolean supplies(String binaryName) {
        String internal = binaryName.replace('.', '/');
        if (transformed.containsKey(internal)) {
            return true;
        }
        if (game != null && game.covers(internal)) {
            return true;
        }
        return findResource(internal + ".class") != null;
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
     * 我们自己的类（{@code dev.unimute.**}）一律交给创建本加载器的那个加载器解析。
     *
     * <p>为什么必须这样：注入处理器由 {@code MixinMerge} 合进宿主类，运行期就在本加载器里解析它的引用。
     * 如果这里自己再 define 一份 {@code dev.unimute.host.*}，静态状态会分裂成两份——宿主钩子看到的登记表
     * 与加载器写进去的那份不是同一个对象，「入口点已登记 / 引导已发生」这些进程级事实当场失效。
     */
    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        if (name.startsWith(OUR_PACKAGE)) {
            return OUR_CLASSES.loadClass(name);
        }
        return super.loadClass(name, resolve);
    }

    @Override
    protected Class<?> findClass(String name) throws ClassNotFoundException {
        String internal = name.replace('.', '/');
        Class<?> already = findLoadedClass(name);
        if (already != null) {
            return already;
        }
        byte[] replacement = transformed.get(internal);
        if (replacement == null && game != null) {
            replacement = game.bytes(internal);
        }
        if (replacement != null) {
            return defineClass(name, replacement, 0, replacement.length);
        }
        // 原版 jar 里没有、但版本 json 的 libraries 里有的类（netty、com.mojang.serialization 等）：
        // 不查这一层，模组类解析父接口链时会以 NoClassDefFoundError 收场，而报出来的却是「模组引用了
        // 宿主没有的类」——把我们的父加载范围缺口说成了模组的问题。
        if (libraries != null && libraries.getResource(internal + ".class") != null) {
            return libraries.loadClass(name);
        }
        return super.findClass(name);
    }

    /**
     * 读一个 jar 里全部类的字节：内部名 → 字节。跳过 {@code META-INF/}，累计字节超上限即失败。
     *
     * <p>给注入层当宿主类输入用；顺序无关（返回排序后的映射），同一 jar 两次读取结果相等。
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
                if (!name.endsWith(".class") || name.startsWith("META-INF/")) {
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
     * 同一句：输入坏是带码拒绝，不是内部缺陷。
     */
    public static void verifyReadable(Path jar) throws IOException {
        Objects.requireNonNull(jar, "jar");
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.getName().endsWith(".class")) {
                    readAll(zip.getInputStream(entry));
                    return;
                }
            }
        } catch (ZipException | EOFException unusable) {
            throw new UnusableJarException(jar, reasonOf(unusable), unusable);
        }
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
