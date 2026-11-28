package dev.unimute.preflight;

/**
 * 宿主侧注入目标注册表：由我们定义哪些类/成员是可注入的插槽。
 * 解析不到即插槽代数不完备，属于加载器缺陷（CLS-005）。
 */
public interface InjectionTargetRegistry {

    /**
     * @param targetClass 目标类全限定名，例如 net.minecraft.client.MinecraftClient
     * @param member      目标成员描述，例如 tick()V
     * @return 该注入点是否可解析
     */
    boolean resolves(String targetClass, String member);
}
