package dev.unimute.boot;

import java.util.stream.Collectors;

/**
 * 从启动层（boot layer）里按类名取一个类。
 *
 * <p>版本 json 把引导链上的 jar 放在 {@code -p} 模块路径并加 {@code --add-modules ALL-MODULE-PATH}，
 * 所以 {@code cpw.mods.bootstraplauncher.BootstrapLauncher} 属于<b>已解析的命名模块</b>，不在 classpath 上。
 * 从 classpath 里 {@code Class.forName(name)} 是看不到它的；能用的路径只有
 * {@link Class#forName(Module, String)}：先找到包所属的模块，再让那模块自己的类加载器去解析。
 *
 * <p>找不到模块就拒绝并列出已解析的模块名——「启动层里没有它」与「类名拼错了」是两件事，证据不同。
 */
public final class BootLayerClasses {

    private BootLayerClasses() {}

    /**
     * 解析类名。
     *
     * @throws BootRefusal           {@link BootCode#ENTRYPOINT_UNREACHABLE}：启动层里没有提供该包的模块
     * @throws ClassNotFoundException 模块在，但没有这个类（由调用方作为入口不可达处理）
     */
    public static Class<?> load(String binaryName) throws ClassNotFoundException {
        int lastDot = binaryName.lastIndexOf('.');
        if (lastDot <= 0) {
            throw BootRefusal.refuse(BootCode.ENTRYPOINT_UNREACHABLE, "不是带包名的类名: " + binaryName);
        }
        String packageName = binaryName.substring(0, lastDot);
        Module owner = ModuleLayer.boot().modules().stream()
                .filter(module -> module.getPackages().contains(packageName))
                .findFirst()
                .orElseThrow(() -> BootRefusal.refuse(BootCode.ENTRYPOINT_UNREACHABLE,
                        "启动层里没有提供包 " + packageName + " 的模块；已解析模块: " + moduleNames()));
        return Class.forName(owner, binaryName);
    }

    private static String moduleNames() {
        return ModuleLayer.boot().modules().stream()
                .map(Module::getName)
                .sorted()
                .collect(Collectors.joining(", ", "[", "]"));
    }
}
