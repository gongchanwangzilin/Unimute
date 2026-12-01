package net.minecraftforge.fml.event.lifecycle;

import net.minecraftforge.fml.ModContainer;
import net.minecraftforge.fml.ModLoadingStage;

/**
 * 加载流程全部完成（模组与数据都就绪、游戏主循环还没开始）。（对标 {@code net.minecraftforge:forge:1.20.1-47.4.28} 里同名类，
 * {@code javap -p} 核过的形状只有构造器 {@code (ModContainer, ModLoadingStage)}、父类是
 * {@link ParallelDispatchEvent}）。
 *
 * <p>上游没有给这个类加任何成员，所以这里也只声明构造器——{@code enqueueWork} 的行为与
 * 「当场执行而不是收入队列」的差异写在父类 {@link ParallelDispatchEvent} 上，不在每个子类里重复一份。
 */
public class FMLLoadCompleteEvent extends ParallelDispatchEvent {

    public FMLLoadCompleteEvent(ModContainer container, ModLoadingStage stage) {
        super(container, stage);
    }
}
