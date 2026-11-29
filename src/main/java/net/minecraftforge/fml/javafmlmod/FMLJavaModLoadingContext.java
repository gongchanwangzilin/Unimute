package net.minecraftforge.fml.javafmlmod;

import net.minecraftforge.eventbus.api.IEventBus;

/**
 * Java FML 的加载上下文（上游 1.20.1 的 {@code net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext}）。
 *
 * <p>{@code @Mod} 类的常规形态是「构造器收 {@code FMLJavaModLoadingContext} 或直接调
 * {@code FMLJavaModLoadingContext.get().getModEventBus()}」，所以这个类必须存在且 {@code getModEventBus()}
 * 返回<b>我们自己的</b>总线（{@code dev.unimute.host.shims.ForgeEventBus.INSTANCE}），不返回假值、也不启动 FML。
 *
 * <p><b>上游 1.20.1 {@code javap} 原文</b>：{@code public class FMLJavaModLoadingContext extends
 * net.minecraftforge.fml.ModLoadingContext}——它是 {@code ModLoadingContext} 的<b>子类</b>。
 * 继承关系必须一致：模组写 {@code ModLoadingContext ctx = FMLJavaModLoadingContext.get();} 时，
 * 两边没有这条关系会在赋值处 {@code IncompatibleClassChangeError}。
 *
 * <p><b>已实现</b>：{@code get()}、{@code getModEventBus()}、继承来的
 * {@code getContainer()}/{@code getActiveContainer()}/{@code getActiveNamespace()}/
 * {@code registerExtensionPoint(...)}。
 *
 * <p><b>未实现</b>：上游重载的 {@code public FMLModContainer getContainer()}——返回类型是
 * {@code net.minecraftforge.fml.javafmlmod.FMLModContainer}，那个类型我们还没有垫片。
 * 后果要说清：模组若按这个更具体的返回类型调用，得到 {@code NoSuchMethodError}；
 * 按 {@code ModContainer} 接收的调用走父类那条描述符，能命中。记我方债。
 */
public class FMLJavaModLoadingContext extends net.minecraftforge.fml.ModLoadingContext {

    private static final FMLJavaModLoadingContext INSTANCE = new FMLJavaModLoadingContext();

    public static FMLJavaModLoadingContext get() {
        return INSTANCE;
    }

    /** 模组生命周期事件总线：我们全进程只有一条（与 {@code MinecraftForge.EVENT_BUS} 是两个不同的总线，上游也如此）。 */
    public IEventBus getModEventBus() {
        return dev.unimute.host.shims.ForgeEventBus.INSTANCE;
    }
}
