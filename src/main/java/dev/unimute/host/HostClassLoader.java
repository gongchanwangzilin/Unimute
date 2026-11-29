package dev.unimute.host;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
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
public final class HostClassLoader extends URLClassLoader {

    /** 读入宿主 jar 的字节总量上限：宿主 jar 是可信输入，但没有理由不设上限。 */
    static final long MAX_HOST_BYTES = 256L * 1024 * 1024;

    private final Map<String, byte[]> transformed;

    private HostClassLoader(Path hostJar, Map<String, byte[]> transformed) throws IOException {
        super("host:" + hostJar.getFileName(), new java.net.URL[] {hostJar.toUri().toURL()}, ClassLoader.getPlatformClassLoader());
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
        return new HostClassLoader(hostJar, transformed);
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

    /** 本次用上了多少条变换后的字节。 */
    public int transformedCount() {
        return transformed.size();
    }

    @Override
    protected Class<?> findClass(String name) throws ClassNotFoundException {
        String internal = name.replace('.', '/');
        Class<?> already = findLoadedClass(name);
        if (already != null) {
            return already;
        }
        byte[] replacement = transformed.get(internal);
        if (replacement != null) {
            return defineClass(name, replacement, 0, replacement.length);
        }
        return super.findClass(name);
    }

    /**
     * 读一个 jar 里全部类的字节：内部名 → 字节。跳过 {@code META-INF/}，累计字节超上限即失败。
     *
     * <p>给注入层当宿主类输入用；顺序无关（返回排序后的映射），同一 jar 两次读取结果相等。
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
        }
        return new LinkedHashMap<>(classes);
    }

    private static byte[] readAll(InputStream stream) throws IOException {
        try (InputStream input = stream) {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            input.transferTo(buffer);
            return buffer.toByteArray();
        }
    }
}
