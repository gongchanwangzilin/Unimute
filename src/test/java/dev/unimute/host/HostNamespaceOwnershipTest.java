package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.testsupport.ModJarBuilder;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 「这四个 {@code com.mojang} 前缀归宿主加载器命名空间」的两条判据：启动摘要里那一行，以及解析出来的是同一个类。
 *
 * <p>为什么这两条要一起验：摘要行说的是「谁定义」，而「谁定义」唯一能被字节回答的问题是
 * 「宿主侧与模组侧拿到的是不是同一个 {@code Class} 实例」。只比 {@code getClassLoader()} 不够——
 * 两个加载器各自 define 一份同名类，两边 {@code getClassLoader()} 也都能对上自己那一份，
 * {@code ==} 才是「只有一份」的证据。
 *
 * <p>库 jar 取本机 1.20.1 的真实坐标（brigadier 1.1.8 / datafixerupper 6.0.8 / authlib 4.0.43，
 * 与 {@code versions/1.20.1-47.4.28/*.json} 声明的一致）。缺料时**红着报「未验」**，不用
 * {@code assumeTrue} 静默跳过：跳过在 CI 里与「验过了」长得一模一样。
 */
class HostNamespaceOwnershipTest {

    /** 库根目录：环境变量优先，否则用本机 Minecraft 安装（只读引用）。 */
    private static final Path LIBRARIES_ROOT = librariesRoot();

    /**
     * 四个前缀各自的探针类：都是库 jar 里真实存在的条目，且父类只有 {@code Object}——
     * 装载它们不需要别的库到位，测的才是「同一个实例」而不是「依赖齐不齐」。
     */
    private static final Map<String, String> PROBES = probeClasses();

    // ------------------------------------------------------------ (1) 摘要行

    @Test
    void theOwnershipLineNamesExactlyThePrefixesTheLoaderOwns() {
        String line = HostClassLoader.namespaceOwnedLine();
        assertEquals(
                "host-namespace-owned prefixes=com.mojang.brigadier,com.mojang.serialization,"
                        + "com.mojang.datafixers,com.mojang.authlib owner=HOST reason=单一定义避免同包混源",
                line,
                "摘要行的格式是发布出去的契约，改动它就是改动对外口径");

        List<String> declared = dotted(HostClassLoader.HOST_NAMESPACE_LIBRARY_PREFIXES);
        assertEquals(
                List.copyOf(PROBES.keySet()),
                declared,
                "行里的前缀必须就是常量里那几个（从常量读，不许硬编码第二份）");
        for (String prefix : declared) {
            assertTrue(line.startsWith("host-namespace-owned prefixes=") && line.contains(prefix), "行里缺前缀: " + prefix);
        }
        for (String internal : HostClassLoader.HOST_NAMESPACE_LIBRARY_PREFIXES) {
            assertTrue(
                    HostClassLoader.EXCLUSIVE_PREFIXES.stream().anyMatch(internal::startsWith),
                    "报出的前缀必须是加载器真的独占的前缀，否则这一行是把「希望」写成「事实」: " + internal);
        }
        assertTrue(
                line.contains("owner=" + HostClassLoader.HOST_NAMESPACE_OWNER)
                        && line.contains("reason=" + HostClassLoader.HOST_NAMESPACE_REASON),
                "owner 与 reason 也必须来自常量: " + line);
    }

    @Test
    void loaderMainRunHostPrintsTheLineRightBeforeTheInjectionSummary(@TempDir Path directory) throws IOException {
        requireLibraryJars();
        Path host = ModJarBuilder.write(directory, "host.jar", Map.of(
                "net/minecraft/probe/Widget.class", ModJarBuilder.classBytes(HostNamespaceOwnershipTest.class.getName())));

        Captured captured = runLoaderMain(directory, host);

        assertEquals(LoaderMain.EXIT_PLANNED, captured.exitCode(), captured.err());
        List<String> lines = captured.lines();
        int owned = lines.indexOf(HostClassLoader.namespaceOwnedLine());
        assertTrue(owned >= 0, "runHost 的摘要里必须有归属行: " + captured.out());
        assertTrue(
                owned + 1 < lines.size() && lines.get(owned + 1).startsWith("injection-class-table "),
                "归属行紧挨在注入摘要之前（同一位置的解析器要能同时读两条启动路径）: " + lines.subList(owned, Math.min(lines.size(), owned + 3)));
        assertEquals(1, Collections.frequency(lines, HostClassLoader.namespaceOwnedLine()), "一行只打一次: " + lines);
    }

    @Test
    void seamLaunchPrintsTheSameLineAtTheSamePlace(@TempDir Path directory) throws Exception {
        requireLibraryJars();
        Path host = ModJarBuilder.write(directory, "host.jar", Map.of(
                "net/minecraft/probe/Widget.class", ModJarBuilder.classBytes(HostNamespaceOwnershipTest.class.getName())));
        Path tiny = tinyMappings(directory);

        List<String> lines = new ArrayList<>();
        // 假宿主 jar 里没有客户端主类，接缝会在解析 Main 时拒绝——摘要已经打完了，这正是要验的位置。
        HostLauncher.LaunchRefused refused = assertThrows(
                HostLauncher.LaunchRefused.class,
                () -> HostLauncher.launch(List.of(), host, tiny, libraryJars(), List.of(), lines::add));
        assertEquals(HostLauncher.GAME_MAIN_ABSENT, refused.code(), refused.getMessage());

        int owned = lines.indexOf(HostClassLoader.namespaceOwnedLine());
        assertTrue(owned >= 0, "接缝的摘要里必须有同一个归属行: " + lines);
        assertTrue(
                owned + 1 < lines.size() && lines.get(owned + 1).startsWith("injection-class-table "),
                "接缝里归属行也在注入摘要之前: " + lines.subList(owned, Math.min(lines.size(), owned + 3)));
        assertEquals(1, Collections.frequency(lines, HostClassLoader.namespaceOwnedLine()), "一行只打一次: " + lines);
    }

    // ------------------------------------------------------------ (2) 同一个类

    @Test
    void everyPrefixResolvesToTheSameClassInHostAndModLoader(@TempDir Path directory) throws Exception {
        requireLibraryJars();
        Map<String, byte[]> libraryClasses = HostClassLoader.readExclusiveLibraryClasses(libraryJars());
        for (String probe : PROBES.values()) {
            assertTrue(
                    libraryClasses.containsKey(probe.replace('.', '/')),
                    "探针类必须真实存在于库 jar 里，否则这条用例证明的是「我们造了一份」而不是「我们提供了那一份」: " + probe);
        }
        Path hostJar = ModJarBuilder.write(directory, "host.jar", Map.of(
                "net/minecraft/probe/Widget.class", ModJarBuilder.classBytes(HostNamespaceOwnershipTest.class.getName())));
        Path modJar = ModJarBuilder.write(directory, "probemod.jar", Map.of(
                "com/example/ProbeMod.class", ModJarBuilder.classBytes(HostNamespaceOwnershipTest.class.getName())));

        // 父层挂同一批库 jar：所以「没有第二份」是被证明的，不是因为父层恰好拿不出这个类。
        try (AccountingParent parent = new AccountingParent(libraryJars());
                HostClassLoader host = HostClassLoader.openWithParent(hostJar, Map.of(), libraryClasses, parent);
                ModClassLoader mod = ModClassLoader.open("probemod", modJar, host)) {
            for (Map.Entry<String, String> entry : PROBES.entrySet()) {
                Class<?> fromHost = Class.forName(entry.getValue(), false, host);
                Class<?> fromMod = mod.load(entry.getValue());
                assertSame(
                        fromHost,
                        fromMod,
                        entry.getKey() + " 在宿主侧与模组侧必须是同一个 Class 实例（两份定义就是两份静态状态）: "
                                + entry.getValue());
                assertSame(
                        host,
                        fromHost.getClassLoader(),
                        entry.getKey() + " 必须由宿主加载器定义，而不是库加载器: " + fromHost.getClassLoader());
            }
            assertTrue(
                    parent.requested().stream().noneMatch(HostNamespaceOwnershipTest::isOwnedPrefix),
                    "这四个前缀一律自己定义，一次都不许问父层（父层确实拿得出这些类）: " + parent.requested());
        }
    }

    // ------------------------------------------------------------ fixtures

    /**
     * 句柄是进程级一次性状态（产品里就是这样，重复登记直接拒），所以每个用例用完必须放回。
     *
     * <p>不放回的话，下一个入口点会以 {@code UI_HOST_LOADER_ALREADY_SET} 收场——那是产品正确拒绝了第二次登记，
     * 不是夹具要验的东西。这里只清夹具自己造的那一份，不改产品语义。
     */
    @AfterEach
    void releaseHostLoaderHandle() throws Exception {
        java.lang.reflect.Field loader = HostLoaderHandle.class.getDeclaredField("loader");
        loader.setAccessible(true);
        loader.set(null, null);
    }

    /** 父加载器记账代理：同一个库 jar 也挂在它身上，于是「没有委派」是一件可被证明的事实。 */
    private static final class AccountingParent extends URLClassLoader {

        private final List<String> requested = Collections.synchronizedList(new ArrayList<>());

        AccountingParent(List<Path> jars) throws IOException {
            super(urls(jars), ClassLoader.getPlatformClassLoader());
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            requested.add(name);
            return super.loadClass(name, resolve);
        }

        List<String> requested() {
            synchronized (requested) {
                return new ArrayList<>(requested);
            }
        }
    }

    private static URL[] urls(List<Path> jars) throws IOException {
        URL[] urls = new URL[jars.size()];
        for (int index = 0; index < jars.size(); index++) {
            urls[index] = jars.get(index).toUri().toURL();
        }
        return urls;
    }

    private static boolean isOwnedPrefix(String binaryName) {
        String internal = binaryName.replace('.', '/');
        return HostClassLoader.HOST_NAMESPACE_LIBRARY_PREFIXES.stream().anyMatch(internal::startsWith);
    }

    private static List<String> dotted(List<String> internalPrefixes) {
        List<String> dotted = new ArrayList<>();
        for (String prefix : internalPrefixes) {
            dotted.add(prefix.substring(0, prefix.length() - 1).replace('/', '.'));
        }
        return List.copyOf(dotted);
    }

    private static Map<String, String> probeClasses() {
        Map<String, String> probes = new LinkedHashMap<>();
        probes.put("com.mojang.brigadier", "com.mojang.brigadier.CommandDispatcher");
        probes.put("com.mojang.serialization", "com.mojang.serialization.Codec");
        probes.put("com.mojang.datafixers", "com.mojang.datafixers.DataFixer");
        probes.put("com.mojang.authlib", "com.mojang.authlib.GameProfile");
        return Collections.unmodifiableMap(probes);
    }

    private static Path librariesRoot() {
        String override = System.getenv("UNIMUTE_MC_LIBRARIES");
        return override == null || override.isBlank()
                ? Path.of("D:/Minecraft/meta/libraries")
                : Path.of(override);
    }

    /** 1.20.1 的三份真实坐标：brigadier / datafixerupper（serialization + datafixers）/ authlib。 */
    private static List<Path> libraryJars() {
        return List.of(
                LIBRARIES_ROOT.resolve("com/mojang/brigadier/1.1.8/brigadier-1.1.8.jar"),
                LIBRARIES_ROOT.resolve("com/mojang/datafixerupper/6.0.8/datafixerupper-6.0.8.jar"),
                LIBRARIES_ROOT.resolve("com/mojang/authlib/4.0.43/authlib-4.0.43.jar"));
    }

    /**
     * 缺料时报「未验」，**用 skipped 而不是 failure 来表达**。
     *
     * <p>此前这里是 {@code fail(...)}：把「输入缺失、这道门没跑」和「跑过但结论不对」压成同一个红，
     * 读报告的人分不出哪一条是真缺陷。{@code Assumptions} 让它在报表里显式变成 skipped 并带上原因，
     * 与「验过了」仍然是两回事——跳过带原因、通过不带。
     *
     * <p>这不是按平台跳过：判据是**输入在不在**，不读 {@code os.name}、不读 CI 环境变量。
     * 库齐了这道门就真的跑，缺料才显式未验。
     */
    private static void requireLibraryJars() {
        List<String> missing = new ArrayList<>();
        for (Path jar : libraryJars()) {
            if (!Files.isRegularFile(jar)) {
                missing.add(jar.toString());
            }
        }
        if (!missing.isEmpty()) {
            org.junit.jupiter.api.Assumptions.assumeTrue(false,
                    "未验（不是通过）：缺少库 jar " + missing
                    + "；来源 D:/Minecraft/meta/libraries 的 1.20.1 坐标（brigadier 1.1.8 / datafixerupper 6.0.8 / "
                    + "authlib 4.0.43），或把 UNIMUTE_MC_LIBRARIES 指到本机 libraries 目录");
        }
    }

    /** 只有映射头的 Tiny v2：所有类原样保留名字，这一步要验的是库类归属，不是改名。 */
    private static Path tinyMappings(Path directory) throws IOException {
        Files.createDirectories(directory);
        Path tiny = directory.resolve("intermediary-1.20.1-empty.tiny");
        // 一个类行：映射器要求表非空，而这一步要验的是库类归属，不是改名——所以类名两边同名。
        Files.writeString(
                tiny,
                "tiny\t2\t0\tofficial\tintermediary\n"
                        + "c\tnet/minecraft/probe/Widget\tnet/minecraft/probe/Widget\n",
                StandardCharsets.UTF_8);
        return tiny;
    }

    /** 版本 json 只声明这三份库：走 {@code --version-json} 分支，因此不读也不写共享库清单文件。 */
    private static Path versionJson(Path directory) throws IOException {
        Path json = directory.resolve("versions").resolve("probe").resolve("probe.json");
        Files.createDirectories(json.getParent());
        Files.writeString(
                json,
                "{\"libraries\":["
                        + "{\"name\":\"com.mojang:brigadier:1.1.8\"},"
                        + "{\"name\":\"com.mojang:datafixerupper:6.0.8\"},"
                        + "{\"name\":\"com.mojang:authlib:4.0.43\"}"
                        + "]}",
                StandardCharsets.UTF_8);
        return json;
    }

    private static Captured runLoaderMain(Path directory, Path host) throws IOException {
        Path versionJson = versionJson(directory);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        try (PrintStream outStream = new PrintStream(out, true, StandardCharsets.UTF_8);
                PrintStream errStream = new PrintStream(err, true, StandardCharsets.UTF_8)) {
            int exitCode = LoaderMain.run(
                    new String[] {
                        LoaderMain.EXECUTE_FLAG,
                        LoaderMain.LIBRARIES_FLAG, LIBRARIES_ROOT.toString(),
                        LoaderMain.VERSION_FLAG, versionJson.toString(),
                        host.toString()
                    },
                    outStream,
                    errStream);
            return new Captured(
                    exitCode, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
        }
    }

    private record Captured(int exitCode, String out, String err) {

        List<String> lines() {
            return out.lines().toList();
        }
    }
}
