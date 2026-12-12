package dev.unimute.boot;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/**
 * 第三方普通库：运行时 classpath 必须带上它们，但它们一个字节都不进我们的 jar。
 *
 * <p>为什么需要有这一栏：Forge 的补丁面（{@code net/minecraftforge/fml/config/IConfigSpec}）直接
 * {@code import com.electronwill.nightconfig.core.UnmodifiableConfig}。nightconfig 是 Forge 的<b>普通第三方依赖</b>，
 * 不是加载器，所以正确的补法是把它当库装进运行期 classpath，<b>不是</b>我们写一份配置解析垫片——
 * 写那种垫片等于替模组编造配置值。
 *
 * <p>为什么不打进 {@code unimute-loader.jar}：那是别人的库，打进去等于我们再分发一份，许可证也不是我们的。
 * 它和 vanilla 的库一样住在 {@code <libraries>} 下，由启动计划拼进 {@code -cp}。
 *
 * <p>版本从 {@code meta/versions/1.20.1-47.4.28/1.20.1-47.4.28.json} 读出（Forge 47.4.28 钉的是 3.6.4，
 * 本机 {@code meta/libraries} 下还有一份更新的 3.7.4——按目录取「较新那个」是错的），
 * 并且逐个核 sha256 与字节数：版本错会让 {@code IConfigSpec} 的方法签名对不上，
 * 症状是运行期 {@code AbstractMethodError}，比缺件难查得多。
 */
public final class PinnedLibraries {

    /** 一条钉住的库：Maven 坐标、落在 {@code <libraries>} 下的相对路径、字节数与 sha256。 */
    record Pinned(String coordinate, String version, String relativePath, long bytes, String sha256,
            String packagePrefix) {

        /** 磁盘上的文件名：去重与排错时用它，证据以磁盘上那一份为准。 */
        String fileName() {
            return Path.of(relativePath).getFileName().toString();
        }
    }

    private static final String NIGHT_CONFIG_VERSION = "3.6.4";

    private static final List<Pinned> PINNED = List.of(
            new Pinned("com.electronwill.night-config:core", NIGHT_CONFIG_VERSION,
                    "com/electronwill/night-config/core/3.6.4/core-3.6.4.jar", 199_834L,
                    "1bc71c67b54ba9c8e5030b3ddaef7dee16ae43fee6850368f76b0cffef819700",
                    "com/electronwill/nightconfig/core"),
            new Pinned("com.electronwill.night-config:toml", NIGHT_CONFIG_VERSION,
                    "com/electronwill/night-config/toml/3.6.4/toml-3.6.4.jar", 31_816L,
                    "3cb3d0ef3352e204cda68215fbe41afdc7f56425ef4fd8e84006964a656117d4",
                    "com/electronwill/nightconfig/toml"));

    private PinnedLibraries() {}

    /**
     * 把这些库解析成入 classpath 的绝对路径，并在启动日志里留一行自证。
     *
     * <p>缺件与内容不符分开处置：<b>内容不符（字节数或 sha256 对不上）一律带码拒绝</b>——那是装错了版本，
     * 症状是运行期 {@code AbstractMethodError}，越早拒越好；<b>缺件只响亮一行</b>（{@code LIBRARY_SET_MISSING}
     * 带坐标、版本与期望 sha256），因为纯 vanilla 启动根本用不到这一栏，把它判成致命会把没装 Forge 库的玩家一起判死。
     *
     * @param librariesDirectory 版本清单里的 libraries 根目录
     * @param alreadyOnClasspath 已经在 classpath 上的条目（按文件名比对，避免同一份 jar 出现两次）
     */
    static List<String> resolve(Path librariesDirectory, List<String> alreadyOnClasspath) {
        List<String> entries = new ArrayList<>();
        List<String> present = new ArrayList<>();
        List<String> absent = new ArrayList<>();
        for (Pinned pinned : PINNED) {
            Path jar = librariesDirectory.resolve(pinned.relativePath());
            if (!Files.isRegularFile(jar)) {
                // 这一栏只服务 Forge 补丁面：纯 vanilla 启动用不到它，所以缺件不该把每一次启动都判死。
                // 但也绝不静默——缺的是哪一版、期望哪个 sha256 必须出现在启动日志里，
                // 这样后面链接失败时能一眼对上号，而不是又回到「一个 com/electronwill 类都没有」那一格。
                absent.add(pinned.coordinate() + ":" + pinned.version() + " expected.sha256=" + pinned.sha256());
                continue;
            }
            long actualBytes;
            try {
                actualBytes = Files.size(jar);
            } catch (IOException unreadable) {
                throw BootRefusal.refuse(BootCode.PINNED_LIBRARY_INVALID,
                        pinned.coordinate() + ":" + pinned.version() + " 读不出大小：" + jar + "（" + unreadable + "）");
            }
            if (actualBytes != pinned.bytes()) {
                throw BootRefusal.refuse(BootCode.PINNED_LIBRARY_INVALID,
                        pinned.coordinate() + ":" + pinned.version() + " 字节数不符：期望 " + pinned.bytes()
                                + "，实际 " + actualBytes + "（" + jar + "）");
            }
            String actualSha = sha256(jar, pinned.coordinate());
            if (!actualSha.equals(pinned.sha256())) {
                throw BootRefusal.refuse(BootCode.PINNED_LIBRARY_INVALID,
                        pinned.coordinate() + ":" + pinned.version() + " sha256 不符：期望 " + pinned.sha256()
                                + "，实际 " + actualSha + "（" + jar + "）");
            }
            if (containsFileName(alreadyOnClasspath, pinned.fileName())) {
                continue;
            }
            entries.add(jar.toString());
            present.add(pinned.fileName().replace("-" + pinned.version() + ".jar", "")
                    + " sha256=" + actualSha.substring(0, 12));
        }
        if (!entries.isEmpty()) {
            System.out.println("LIBRARY_SET nightconfig=" + NIGHT_CONFIG_VERSION + " added=" + entries.size()
                    + " " + String.join(" ", present));
        }
        if (!absent.isEmpty()) {
            System.out.println("LIBRARY_SET_MISSING nightconfig=" + NIGHT_CONFIG_VERSION + " absent=" + absent.size()
                    + " " + String.join(" ", absent));
        }
        return entries;
    }

    /**
     * 某个加载不到的类是不是这一栏的库缺了——缺件情况下把「我们少装了一个库」说出来。
     *
     * <p>留给宿主侧的消费点：出现 {@code NoClassDefFoundError: com/electronwill/**} 时，
     * 归因行要能读出「缺的是哪一版、哪个坐标」，而不是让它作为一条无归属的链接错误消失在栈里。
     * 不归这几份库管就返回空——「不是这一栏的锅」同样要说得出口，不能一律套上这个理由。
     */
    public static java.util.Optional<String> attributionFor(String internalClassName) {
        if (internalClassName == null || internalClassName.isBlank()) {
            return java.util.Optional.empty();
        }
        String normalized = internalClassName.replace('.', '/');
        for (Pinned pinned : PINNED) {
            if (normalized.startsWith(pinned.packagePrefix())) {
                return java.util.Optional.of("LIBRARY_SET_MISSING nightconfig=" + NIGHT_CONFIG_VERSION
                        + " coordinate=" + pinned.coordinate() + " expected.sha256=" + pinned.sha256()
                        + " internalName=" + internalClassName);
            }
        }
        return java.util.Optional.empty();
    }

    private static boolean containsFileName(List<String> entries, String fileName) {
        for (String entry : entries) {
            if (Path.of(entry).getFileName().toString().equals(fileName)) {
                return true;
            }
        }
        return false;
    }

    private static String sha256(Path jar, String coordinate) {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException absent) {
            throw BootRefusal.refuse(BootCode.PINNED_LIBRARY_INVALID,
                    "JVM 没有 SHA-256 实现，无法核对 " + coordinate + "（" + absent + "）");
        }
        try (InputStream in = Files.newInputStream(jar)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) > 0) {
                digest.update(buffer, 0, read);
            }
        } catch (IOException unreadable) {
            throw BootRefusal.refuse(BootCode.PINNED_LIBRARY_INVALID,
                    coordinate + " 读不出内容：" + jar + "（" + unreadable + "）");
        }
        return HexFormat.of().formatHex(digest.digest());
    }
}
