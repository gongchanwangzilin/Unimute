package dev.unimute.boot;

import java.io.File;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * 按类名取一个类，<b>按 profile 的形态走两条不同的路</b>。
 *
 * <h2>两种形态，谁在哪一边</h2>
 *
 * <ul>
 *   <li><b>模块路径形态</b>（Forge 1.20.1 及更早）：版本 json 把引导链的 jar 放在 {@code -p} 上并加
 *       {@code --add-modules ALL-MODULE-PATH}，于是 {@code cpw.mods.bootstraplauncher.BootstrapLauncher}
 *       是<b>已解析的命名模块</b>，不在 classpath 上。从 classpath 里 {@code Class.forName(name)} 看不到它，
 *       能用的路径只有 {@link Class#forName(Module, String)}：先找到包所属的模块，再让那模块自己的类加载器去解析。</li>
 *   <li><b>classpath 形态</b>（Forge 1.21 起）：profile 里<b>没有模块路径</b>，
 *       {@code net.minecraftforge.bootstrap.ForgeBootstrap} 就在普通 {@code -cp} 上，
 *       而且 {@code Bootstrap.class} 读的就是 {@code java.class.path}（字节里既无 {@code legacyClassPath}
 *       也无 {@code ignoreList}）。这种形态下按模块去找永远找不到——那不是「类不存在」，是判据问错了地方。</li>
 * </ul>
 *
 * <h2>为什么不许两种原因共用一枚码</h2>
 *
 * <p>「模块在、类不在」是真的不可达（{@code ENTRYPOINT_UNREACHABLE}）；
 * 「profile 根本不提供我们能解析的形态」是另一件事（{@code ENTRYPOINT_RESOLUTION_SHAPE_UNSUPPORTED}）——
 * 前者要人改 jar，后者要人看 profile。两件事共用一个结论，排查时会照着错的证据去改。
 */
public final class BootLayerClasses {

    private BootLayerClasses() {}

    /**
     * 解析类名：先按模块找（1.20.1 形态），找不到模块再按 classpath 找（1.21/26 形态）。
     *
     * @throws BootRefusal {@code ENTRYPOINT_UNREACHABLE}：模块提供了这个包但没有这个类；
     *                     {@code ENTRYPOINT_RESOLUTION_SHAPE_UNSUPPORTED}：两种形态都解析不到，
     *                     且细节里写明这条 profile 属于哪一种形态
     * @throws ClassNotFoundException 由模块解析时抛出的「模块在、类不在」，由调用方按入口不可达处理
     */
    public static Class<?> load(String binaryName) throws ClassNotFoundException {
        int lastDot = binaryName.lastIndexOf('.');
        if (lastDot <= 0) {
            throw BootRefusal.refuse(BootCode.ENTRYPOINT_UNREACHABLE, "不是带包名的类名: " + binaryName);
        }
        String packageName = binaryName.substring(0, lastDot);
        Optional<Module> owner = moduleProviding(packageName);
        if (owner.isPresent()) {
            return Class.forName(owner.orElseThrow(), binaryName);
        }
        return fromClasspath(binaryName, packageName);
    }

    /** 启动层里提供这个包的模块；没有就是没有（1.21/26 的 profile 一个都不提供）。 */
    private static Optional<Module> moduleProviding(String packageName) {
        return ModuleLayer.boot().modules().stream()
                .filter(module -> module.getPackages().contains(packageName))
                .findFirst();
    }

    /**
     * classpath 形态：入口在普通 {@code -cp} 上，用系统类加载器解析。
     *
     * <p><b>不许初始化</b>（{@code initialize=false}）：这一步是「在哪」的问题，不是「能用吗」的问题。
     * 实测 {@code Class.forName("…ForgeBootstrap")} 会顺带跑它的静态初始化并链接父类，于是
     * 「依赖没齐」（{@code NoClassDefFoundError: securemodules/…}）被报成了「类不存在」——
     * 探针自己 classpath 不全，结论却指向入口。初始化留给真正要用它的那一刻。
     */
    private static Class<?> fromClasspath(String binaryName, String packageName) {
        try {
            return Class.forName(binaryName, false, ClassLoader.getSystemClassLoader());
        } catch (ClassNotFoundException absent) {
            throw BootRefusal.refuse(BootCode.ENTRYPOINT_RESOLUTION_SHAPE_UNSUPPORTED,
                    binaryName + " 在两种形态里都解析不到：没有模块提供包 " + packageName
                            + "（启动层已解析模块: " + moduleNames() + "），classpath 条目 "
                            + classpathEntries() + " 个里也没有它；"
                            + "这条 profile 属于 classpath 形态（无 -p/--add-module），需要的是把入口放进 -cp 或改回模块形态");
        }
    }

    private static String moduleNames() {
        return ModuleLayer.boot().modules().stream()
                .map(Module::getName)
                .sorted()
                .collect(Collectors.joining(", ", "[", "]"));
    }

    /** classpath 条目个数：只在拒绝理由里出现，用来区分「classpath 空」与「classpath 有东西但没有这个类」。 */
    private static int classpathEntries() {
        String classpath = System.getProperty("java.class.path", "");
        return classpath.isEmpty() ? 0 : classpath.split(File.pathSeparator, -1).length;
    }
}
