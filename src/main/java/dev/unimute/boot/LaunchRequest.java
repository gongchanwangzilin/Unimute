package dev.unimute.boot;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

/**
 * 接缝需要的四样东西，全部从「启动器实际给了什么」里推出来，不要求用户配任何属性。
 *
 * <p><b>宿主 jar 怎么认</b>：{@code -D}{@link #HOST_JAR_PROPERTY} 给出路径（我们自己的启动计划拼的），
 * 也可能是某个 {@code -cp} 条目装着 {@code net/minecraft/client/main/Main.class}（别的启动器会自己把版本 jar
 * 放上 classpath）。两条路都**按内容核**而不是按文件名猜，因为玩家可以把版本改名叫任何东西；
 * 无论哪条路认出来的那只 jar 都**绝不当库**塞进类表。
 *
 * <p><b>库怎么认</b>：同一个 {@code -cp} 里除宿主 jar 与我们自己之外的 jar。接缝拿它建类表，
 * 帧计算要沿父链走到 netty、brigadier 这些库里，少了它们注入会以「父链解析不到」收场。
 *
 * <p><b>映射怎么认</b>：属性 {@code -Dunimute.mappings}，一份 official→intermediary 的 Tiny v2。
 * <b>缺了不会退化成「按官方名跑」</b>：我们的目标全是 intermediary 名，没有映射就没有一条能把它们解析成
 * 官方名的路，所以接缝在拿到 {@code null} 时按 {@code MAPPINGS_ABSENT} 拒绝——带码、说清做不到什么，
 * 而不是静默少注入。
 *
 * <p><b>模组怎么认</b>：{@code <gameDir>/mods} 下的 jar，按文件名排序（确定性）。
 */
public record LaunchRequest(Path hostJar, Path mappings, List<Path> libraries, List<Path> modJars) {

    /** 映射文件的系统属性名：official→intermediary 的 Tiny v2。 */
    public static final String MAPPINGS_PROPERTY = "unimute.mappings";

    /**
     * 客户端 jar 路径的系统属性名，由 {@link CommandPlanner} 拼进 {@code -D}。
     *
     * <p>客户端 jar <b>不在启动 classpath 上</b>：接缝的定义是「游戏类只由宿主加载器从文件里打开」，
     * {@code -cp} 上留着它等于接缝有两半，而且启动路径上任何一次解析都可能顺手把 MC 的静态初始化拉起来。
     * 所以路径只能以数据形式传进来，进不进得用还按内容核（见 {@link #carriesGameMain}）。
     */
    public static final String HOST_JAR_PROPERTY = "unimute.hostJar";

    /** 客户端主类的资源名：宿主 jar 必须带着它，路径是别人给的也一样按内容核。 */
    private static final String GAME_MAIN_RESOURCE = "net/minecraft/client/main/Main.class";

    /**
     * 解析接缝所需的四样东西。
     *
     * @throws BootRefusal {@link BootCode#HOST_JAR_UNRESOLVED}：classpath 上没有客户端 jar
     *                     {@link BootCode#MAPPINGS_UNREADABLE}：指定了映射文件但读不到
     */
    public static LaunchRequest resolve(Path gameDirectory) throws IOException {
        return resolve(System.getProperty("java.class.path"), codeSource(), gameDirectory,
                System.getProperty(MAPPINGS_PROPERTY, ""), System.getProperty(HOST_JAR_PROPERTY, ""));
    }

    /** 没配置 {@code -Dunimute.hostJar} 的调用方（老启动器、直接反射调用）仍按 classpath 内容认宿主 jar。 */
    static LaunchRequest resolve(String classpath, Path self, Path gameDirectory, String mappingsProperty)
            throws IOException {
        return resolve(classpath, self, gameDirectory, mappingsProperty, "");
    }

    /**
     * 纯函数版本：classpath 串、自身位置、游戏目录、映射属性都由调用方给。
     *
     * <p>这样「按内容认宿主 jar」「排除自身」「模组按名排序」三件事都能在没有真启动器的情况下验。
     */
    static LaunchRequest resolve(
            String classpath, Path self, Path gameDirectory, String mappingsProperty, String hostJarProperty)
            throws IOException {
        Path hostJar = configuredHostJar(hostJarProperty);
        List<Path> libraries = new ArrayList<>();
        for (String entry : classpath.split(File.pathSeparator)) {
            if (entry.isBlank()) {
                continue;
            }
            Path path = Path.of(entry).toAbsolutePath().normalize();
            if (!Files.isRegularFile(path)) {
                continue;
            }
            if (carriesGameMain(path)) {
                // 认出来是客户端 jar 的那一条，无论属性有没有给过，都不许进类表。
                if (hostJar == null) {
                    hostJar = path;
                }
                continue;
            }
            if (self != null && path.equals(self)) {
                continue;
            }
            libraries.add(path);
        }
        if (hostJar == null) {
            throw BootRefusal.refuse(BootCode.HOST_JAR_UNRESOLVED,
                    "既没有 -D" + HOST_JAR_PROPERTY + "，classpath 上也没有条目带 " + GAME_MAIN_RESOURCE
                            + "；启动计划没把客户端 jar 交出来");
        }
        Path mappings = null;
        String configured = mappingsProperty;
        if (!configured.isBlank()) {
            mappings = Path.of(configured).toAbsolutePath().normalize();
            if (!Files.isRegularFile(mappings)) {
                throw BootRefusal.refuse(BootCode.MAPPINGS_UNREADABLE,
                        "D" + MAPPINGS_PROPERTY + "=" + configured + "，但这个文件读不到");
            }
        }
        return new LaunchRequest(hostJar, mappings, List.copyOf(libraries), modJars(gameDirectory));
    }

    /**
     * {@code -Dunimute.hostJar} 给出的那条路径。
     *
     * <p>「路径是启动计划给的」不等于「它一定对」：不是文件、或者文件里没有游戏主类，都按
     * {@link BootCode#HOST_JAR_UNRESOLVED} 拒绝并点名是哪一个——接缝宁可建不起来，也不许带着错的 jar 往下走。
     */
    private static Path configuredHostJar(String hostJarProperty) {
        if (hostJarProperty.isBlank()) {
            return null;
        }
        Path candidate = Path.of(hostJarProperty).toAbsolutePath().normalize();
        if (!Files.isRegularFile(candidate)) {
            throw BootRefusal.refuse(BootCode.HOST_JAR_UNRESOLVED,
                    "-D" + HOST_JAR_PROPERTY + "=" + hostJarProperty + "，但这个路径不是普通文件");
        }
        if (!carriesGameMain(candidate)) {
            throw BootRefusal.refuse(BootCode.HOST_JAR_UNRESOLVED,
                    "-D" + HOST_JAR_PROPERTY + "=" + hostJarProperty + "，但这个 jar 里没有 " + GAME_MAIN_RESOURCE);
        }
        return candidate;
    }

    /** {@code <gameDir>/mods} 下的 jar，按文件名排序。目录不存在就是零个模组，不是错误。 */
    private static List<Path> modJars(Path gameDirectory) throws IOException {
        Path mods = gameDirectory.resolve("mods");
        if (!Files.isDirectory(mods)) {
            return List.of();
        }
        try (Stream<Path> entries = Files.list(mods)) {
            return entries.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".jar"))
                    .sorted()
                    .toList();
        }
    }

    private static boolean carriesGameMain(Path jar) {
        try (java.util.zip.ZipFile archive = new java.util.zip.ZipFile(jar.toFile())) {
            return archive.getEntry(GAME_MAIN_RESOURCE) != null;
        } catch (IOException unreadable) {
            throw new java.io.UncheckedIOException("读不了 classpath 条目: " + jar, unreadable);
        }
    }

    /** 我们自己的 jar（接缝的 jar 不该当库塞进类表）。 */
    private static Path codeSource() {
        try {
            var location = UnimuteEntry.class.getProtectionDomain().getCodeSource().getLocation();
            return Path.of(location.toURI()).toAbsolutePath().normalize();
        } catch (java.net.URISyntaxException | NullPointerException unknown) {
            throw new IllegalStateException(
                    "解析不了入口类自己的位置（CodeSource 缺失）；接缝无法排除自身 jar", unknown);
        }
    }

    /** 打印解析结果，作为启动证据的一部分（不筛、不改）。 */
    public String describe() {
        return "UNIMUTE_LAUNCH hostJar=" + hostJar
                + " hostJarOnClasspath=" + onClasspath(hostJar)
                + " mappings=" + (mappings == null ? "（无，按官方名运行）" : mappings)
                + " libraries=" + libraries.size()
                + " mods=" + modJars.size();
    }

    /**
     * 客户端 jar 还在 {@code -cp} 上吗——这是「接缝只有一半」的直接证据。
     *
     * <p>我们自己拼的计划里它应当永远是 {@code false}；{@code true} 只该出现在别的启动器
     * （比如 PCL2）自己把版本 jar 放上 classpath 的时候——那种情况我们改不了，但必须写出来。
     */
    private static boolean onClasspath(Path hostJar) {
        String classpath = System.getProperty("java.class.path", "");
        for (String entry : classpath.split(File.pathSeparator)) {
            if (entry.isBlank()) {
                continue;
            }
            if (Path.of(entry).toAbsolutePath().normalize().equals(hostJar)) {
                return true;
            }
        }
        return false;
    }

    /** 参数原样转成列表，只做视图转换。 */
    public static List<String> passThrough(String[] args) {
        return Arrays.asList(args);
    }
}
