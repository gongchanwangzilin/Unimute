package net.minecraftforge.fml.event.lifecycle;

import net.minecraftforge.fml.ModContainer;
import net.minecraftforge.fml.ModLoadingStage;

/**
 * 客户端初始化阶段（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent}）。
 *
 * <p>上游 javap 原文：{@code public class FMLClientSetupEvent extends ParallelDispatchEvent}，
 * 唯一的成员是构造器 {@code (ModContainer, ModLoadingStage)}——与 {@link FMLCommonSetupEvent}
 * 同形，区别只在**哪个阶段派发**：这个阶段客户端专用注册（按键、屏幕、渲染类型）才允许落地。
 *
 * <p>与 {@code FMLCommonSetupEvent} 分开两个类型是上游的形态，不许合并成一个「通用初始化」：
 * 模组的监听器按类型注册，合并等于把客户端专用代码在服务端也跑一遍。
 */
public class FMLClientSetupEvent extends ParallelDispatchEvent {

    public FMLClientSetupEvent(ModContainer container, ModLoadingStage stage) {
        super(container, stage);
    }
}
