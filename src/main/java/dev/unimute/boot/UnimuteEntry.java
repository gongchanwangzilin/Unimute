package dev.unimute.boot;

import java.util.Arrays;
import java.util.List;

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

    /** 版本 json 当前的 {@code mainClass}。 */
    public static final String BOOTSTRAP_LAUNCHER = "cpw.mods.bootstraplauncher.BootstrapLauncher";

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
        Class<?> launcher = BootLayerClasses.load(BOOTSTRAP_LAUNCHER);
        System.out.println("UNIMUTE_ENTRY delegating to " + launcher.getName()
                + " module=" + launcher.getModule().getName()
                + " passThroughArguments=" + args.length);
        launcher.getMethod("main", String[].class).invoke(null, (Object) args);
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

    private static String valueAfter(List<String> arguments, String flag) {
        int index = arguments.indexOf(flag);
        return index >= 0 && index + 1 < arguments.size() ? arguments.get(index + 1) : "<absent>";
    }
}
