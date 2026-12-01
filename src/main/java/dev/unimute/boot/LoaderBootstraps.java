package dev.unimute.boot;

import java.util.List;

/**
 * 第三方加载器的<b>入口类</b>名单：它们的 profile 只能当 libraries 清单的数据源，永远不许当启动入口。
 *
 * <p><b>为什么单独一个类</b>：这份名单有两个消费者——{@link BootMain} 拒绝 profile、
 * {@link UnimuteEntry} 拒绝「被换掉的那个 mainClass」。两处各写一份时，加一个新名字只会加一半：
 * 1.21 的 {@code net.minecraftforge.bootstrap.ForgeBootstrap} 就是这么漏出来的——它不在名单里，
 * 于是 Forge 的 1.21 profile 被当成普通 profile 放行，加载这一步就交给了别人。
 *
 * <p><b>按类名认，不按加载器名字认</b>：同一个加载器换实现类是常态（1.20.1 的
 * {@code cpw.mods.bootstraplauncher.BootstrapLauncher} → 1.21 起的 {@code net.minecraftforge.bootstrap.ForgeBootstrap}，
 * 两个类不在同一个 jar 里，机制也不同），能把它认出来的只有入口类名。新增一版就在这里加一行，
 * 判断点上不写字符串。
 */
public final class LoaderBootstraps {

    /** Forge 1.20.1 及更早的引导入口：在 {@code -p} 模块路径上，读 {@code -DignoreList}/{@code -DlegacyClassPath}。 */
    public static final String FORGE_BOOTSTRAP_LAUNCHER = "cpw.mods.bootstraplauncher.BootstrapLauncher";

    /**
     * Forge 1.21 起的引导入口（{@code net.minecraftforge:bootstrap}）。
     *
     * <p>与 1.20.1 那个不是同一个类：它读 {@code java.class.path}，profile 里没有模块路径，
     * 也没有 {@code -DignoreList}。名字不同、机制不同，所以必须单独认一行。
     */
    public static final String FORGE_BOOTSTRAP = "net.minecraftforge.bootstrap.ForgeBootstrap";

    /** Fabric 的启动入口。 */
    public static final String FABRIC_KNOT_CLIENT = "net.fabricmc.loader.impl.launch.knot.KnotClient";

    private static final List<String> ALL =
            List.of(FORGE_BOOTSTRAP_LAUNCHER, FORGE_BOOTSTRAP, FABRIC_KNOT_CLIENT);

    private LoaderBootstraps() {}

    /**
     * 这个名字是不是第三方加载器的启动入口。
     *
     * <p>Fabric 一侧按<b>包前缀</b>判：它的实现类换过好几次名字，包 {@code net.fabricmc.} 一直没变；
     * 而按包前缀判 Forge 是不行的——我们的垫片也住在 {@code net.minecraftforge/**} 下，那是另一码事。
     */
    public static boolean isLoaderBootstrap(String mainClass) {
        return ALL.contains(mainClass) || mainClass.startsWith("net.fabricmc.");
    }

    /** 全部已认定的入口名：拒绝理由里原样列出来，让人一眼看到我们认哪些。 */
    public static List<String> all() {
        return ALL;
    }
}
