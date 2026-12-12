package net.fabricmc.fabric.api.command.v2;

import com.mojang.brigadier.CommandDispatcher;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.class_2168;
import net.minecraft.class_2170;
import net.minecraft.class_7157;

/**
 * 上游 {@code fabric-command-api-v2 0.92.2}（Minecraft 1.20.1）的 {@code CommandRegistrationCallback}。
 *
 * <h2>对齐情况</h2>
 *
 * <p>公开面逐字取自 {@code javap -p -s}：一个 {@code Event<CommandRegistrationCallback>} 字段 {@code EVENT}
 * 与一个抽象方法 {@code register(CommandDispatcher<class_2168>, class_7157, class_2170$class_5364)}。
 * 三个形参依次是：命令派发器、注册表访问器、注册环境（专用服务器 / 单人 / 集成服）。
 *
 * <h2>数组语义</h2>
 *
 * <p>void 回调：按注册顺序调用全部监听器。这里<b>不 catch</b>——某一条监听器注册命令失败，
 * 我们要看到的是它的栈，而不是「命令不见了但没人知道为什么」。
 *
 * <h2>派发点</h2>
 *
 * <p>宿主还没有在命令树构建时调 {@code EVENT.invoker()}：订阅会被收下，回调一次都不会发生，
 * 启动摘要里以 {@code DEBT … EVENT_UNMAPPED} 说明。
 */
public interface CommandRegistrationCallback {

    /** 命令树构建时的回调集合。 */
    Event<CommandRegistrationCallback> EVENT = EventFactory.createArrayBacked(CommandRegistrationCallback.class,
            listeners -> (dispatcher, registryAccess, environment) -> {
                for (CommandRegistrationCallback listener : listeners) {
                    listener.register(dispatcher, registryAccess, environment);
                }
            });

    /**
     * 往派发器里注册命令。
     *
     * @param dispatcher 命令派发器
     * @param registryAccess 注册表访问器
     * @param environment 注册环境
     */
    void register(CommandDispatcher<class_2168> dispatcher, class_7157 registryAccess, class_2170.class_5364 environment);
}
