package dev.unimute.boot;

import dev.unimute.boot.ui.BootPhase;
import dev.unimute.boot.ui.BootProgress;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

/**
 * 「把原加载器入口换成我们入口」的骨架：命令行里的 {@code mainClass} 由版本 json 的
 * {@code cpw.mods.bootstraplauncher.BootstrapLauncher} 换成这个类，其余参数一个不改地透传。
 *
 * <p><b>参数透传</b>：JVM 会把 json {@code arguments.game} 那一串（{@code --username ... --launchTarget forgeclient}）
 * 原样交给 {@code main(String[])}，这里把这些实参原封不动再交给 BootstrapLauncher.main。参数不解析、不重排、
 * 不增删——任何「顺手补一个参数」都会让两条启动路径的行为出现分叉。
 *
 * <p><b>为什么不是简单改个字符串就完事</b>：
 * <ol>
 *   <li>BootstrapLauncher 在 {@code -p} 模块路径上，是已解析的命名模块。我们的入口在 classpath 上，
 *       只能通过 {@link BootLayerClasses} 走 {@code Class.forName(Module, name)} 拿到它，而且依赖
 *       {@code --add-modules ALL-MODULE-PATH} 已经把它解析进了启动层；</li>
 *   <li>BootstrapLauncher 读不到 {@code -DlegacyClassPath} 时回落到 {@code java.class.path}，也就是 {@code -cp}
 *       的那一串。我们的 jar 一旦加进 {@code -cp}，它就会被当成 legacy 模块参与模块层构造，除非把文件名
 *       加进 {@code -DignoreList}（模板里这一项是 {@code -DignoreList=...,${version_name}.jar}）；</li>
 *   <li>因此这个类不改 classpath、不改 {@code -DignoreList}：它只做「换入口 + 透传」，classpath 与
 *       ignoreList 的调整由 {@link CommandPlanner.Entrypoint} 在拼命令行时显式追加，两件事分开看得到。</li>
 * </ol>
 *
 * <p>{@value #SELF_CHECK} 是本类的自检开关：带上它时只打印「我是入口、我收到了哪些参数」就退出，
 * 用来证明 JVM 真的以这个类为入口起来了，而不需要把客户端 GUI 跑起来。
 */
public final class UnimuteEntry {

    /** 自检开关：只报告接管事实与收到的参数，然后正常退出。 */
    public static final String SELF_CHECK = "--unimute-selfcheck";

    /** 版本 json 当前的 {@code mainClass}（原版 profile 是 {@code net.minecraft.client.main.Main}）。 */
    public static final String BOOTSTRAP_LAUNCHER = "cpw.mods.bootstraplauncher.BootstrapLauncher";

    /**
     * 引导链把「原版 profile 的 mainClass 是谁」用这个系统属性传进来。
     *
     * <p>我们的入口替换掉了命令行上的 {@code mainClass}，被替换掉的那个名字就只能这样传——原版 profile 的类
     * 在 classpath 上，Forge 的 bootstrap 在 {@code -p} 模块层里，两条路都要能走。
     */
    public static final String BOOTSTRAP_MAIN_PROPERTY = "unimute.bootstrap.main";

    /**
     * 品牌串的系统属性名：{@code Unimute <launcherVersion> (<mcVersion>)}。
     *
     * <p>主菜单左下角、窗口标题、崩溃报告都该是这一串。宿主的
     * {@code ClientBrandRetriever} 直接读这个属性即可，不必自己解析命令行——
     * 两处各算一遍就会在两处各错一次。
     */
    public static final String BRAND_PROPERTY = "unimute.brand";

    private UnimuteEntry() {}

    /**
     * 进程入口。
     *
     * @throws ReflectiveOperationException BootstrapLauncher 不可调用（模块不可读、方法签名不符）
     * @throws ClassNotFoundException       启动层里找不到 BootstrapLauncher 类
     */
    public static void main(String[] args) throws ReflectiveOperationException, ClassNotFoundException {
        if (Arrays.asList(args).contains(SELF_CHECK)) {
            report(args);
            return;
        }
        Path gameDirectory = Path.of(valueAfter(args, "--gameDir"));
        int modCount = countMods(gameDirectory);
        try (BootProgress progress = BootProgress.open(versionString(args), gameDirectory)) {
            progress.advance(BootPhase.ARTIFACTS, gameDirectory.getFileName().toString(), 0, modCount);
            progress.advance(BootPhase.METADATA, valueAfter(args, "--version"), 0, modCount);

            String target = System.getProperty(BOOTSTRAP_MAIN_PROPERTY, BOOTSTRAP_LAUNCHER);
            Class<?> launcher = resolve(target);
            System.out.println("UNIMUTE_ENTRY delegating to " + launcher.getName()
                    + " module=" + (launcher.getModule().isNamed() ? launcher.getModule().getName() : "app")
                    + " orchestrator=unimute"
                    + " passThroughArguments=" + args.length
                    + " mods=" + modCount);
            progress.advance(BootPhase.ENTRYPOINT, launcher.getName(), modCount, modCount);
            launcher.getMethod("main", String[].class).invoke(null, (Object) args);
        }
    }

    /** 主菜单左下角要显示的版本串：前缀是我们自己的名字，括注原版版本。 */
    static String versionString(String[] args) {
        return versionString(valueAfter(args, "--version"));
    }

    /** 只要原版版本号的形态：{@code Unimute <launcherVersion> (<mcVersion>)}。 */
    static String versionString(String mcVersion) {
        String launcherVersion = System.getProperty("minecraft.launcher.version", "dev");
        return "Unimute " + launcherVersion + " (" + mcVersion + ")";
    }

    /** 待处理制品数：{@code <gameDir>/mods} 下的 jar。真实计数，不写死。 */
    private static int countMods(Path gameDirectory) {
        Path mods = gameDirectory.resolve("mods");
        if (!Files.isDirectory(mods)) {
            return 0;
        }
        try (Stream<Path> entries = Files.list(mods)) {
            return (int) entries.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".jar"))
                    .count();
        } catch (IOException unreadable) {
            throw new java.io.UncheckedIOException("无法列出 mods 目录: " + mods, unreadable);
        }
    }

    /**
     * 目标类在 classpath 上还是启动层里，事先问资源，不用「先 try 再 catch」——两条路都是显式的：
     * 原版 profile 的类在 classpath 上（系统类加载器能找到它的 .class），
     * Forge 的 bootstrap 只存在于 {@code -p} 解析出来的命名模块里。
     */
    private static Class<?> resolve(String className) throws ClassNotFoundException {
        if (ClassLoader.getSystemResource(className.replace('.', '/') + ".class") != null) {
            return Class.forName(className, false, ClassLoader.getSystemClassLoader());
        }
        return BootLayerClasses.load(className);
    }

    private static void report(String[] args) {
        List<String> passThrough = Arrays.asList(args);
        System.out.println("UNIMUTE_ENTRY class=" + UnimuteEntry.class.getName());
        System.out.println("UNIMUTE_ENTRY java=" + System.getProperty("java.version")
                + " vm=" + System.getProperty("java.vm.name"));
        System.out.println("UNIMUTE_ENTRY classpathEntries="
                + System.getProperty("java.class.path").split(java.io.File.pathSeparator, -1).length);
        System.out.println("UNIMUTE_ENTRY natives=" + System.getProperty("java.library.path"));
        System.out.println("UNIMUTE_ENTRY bootModules=" + ModuleLayer.boot().modules().size());
        System.out.println("UNIMUTE_ENTRY passThroughArguments=" + passThrough.size());
        System.out.println("UNIMUTE_ENTRY launchTarget=" + valueAfter(passThrough, "--launchTarget")
                + " version=" + valueAfter(passThrough, "--version")
                + " gameDir=" + valueAfter(passThrough, "--gameDir")
                + " username=" + valueAfter(passThrough, "--username"));
    }

    /** 实参数组版本：入口拿到的是 {@code String[]}，这一层只是把它转成列表视图。 */
    static String valueAfter(String[] arguments, String flag) {
        return valueAfter(Arrays.asList(arguments), flag);
    }

    private static String valueAfter(List<String> arguments, String flag) {
        int index = arguments.indexOf(flag);
        return index >= 0 && index + 1 < arguments.size() ? arguments.get(index + 1) : "<absent>";
    }
}
