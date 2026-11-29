package dev.unimute.host;

/**
 * 能定义「由我们生成的类」的加载器：宿主加载器与每个模组的加载器都实现它。
 *
 * <p>垫片（{@code net.fabricmc.api.*} / {@code net.minecraftforge.*}）必须在**模组类装载之前**
 * 就对该模组可见，否则一个完全合法的模组会在链接期 {@code NoClassDefFoundError}——被误判成模组缺陷。
 * 因此安装点是「执行层」，不是某个 CLI 入口：{@link HostRunner} 打开每个模组加载器后立刻装垫片。
 */
public interface ClassDefiner {

    /**
     * 定义一个类（同名已定义时返回已加载的那个）。
     *
     * @param binaryName 点分二进制名
     * @param bytecode   类字节
     */
    Class<?> define(String binaryName, byte[] bytecode);
}
