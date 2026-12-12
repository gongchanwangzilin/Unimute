package cpw.mods.modlauncher.api;

/**
 * 上游 {@code modlauncher} 的 {@code ServiceRunner}（{@code javap -p} 原文：静态字段 {@code NOOP} 与
 * {@code void run() throws Throwable}）。
 *
 * <p>启动处理器把「进游戏」这件事包成一个可调用的动作交回给 modlauncher。本宿主的启动入口不走这条路
 * （见唯一主导原则：启动入口是我们的），所以这里只有类型与那个空动作常量，没有任何调度方。
 */
public interface ServiceRunner {

    /** 上游的「什么都不做」：装到字段里，调用方拿到它就意味着没有服务可跑。 */
    ServiceRunner NOOP = () -> {
    };

    void run() throws Throwable;
}
