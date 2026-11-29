package net.minecraftforge.client.event;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.class_2168;
import net.minecraft.class_7157;
import net.minecraftforge.eventbus.api.Event;

/**
 * 客户端命令注册事件（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.client.event.RegisterClientCommandsEvent}）。
 *
 * <p>上游 javap 原文：
 * <pre>
 * public class RegisterClientCommandsEvent extends net.minecraftforge.eventbus.api.Event {
 *   public RegisterClientCommandsEvent(com.mojang.brigadier.CommandDispatcher&lt;CommandSourceStack&gt;,
 *                                      net.minecraft.commands.CommandBuildContext);
 *   public com.mojang.brigadier.CommandDispatcher&lt;CommandSourceStack&gt; getDispatcher();
 *   public net.minecraft.commands.CommandBuildContext getBuildContext();
 * }
 * </pre>
 * 模组在 {@code RegisterClientCommandsEvent} 里往 {@code getDispatcher()} 上挂子命令，
 * 所以这个类型**必须存在且两个取值器签名一致**——少一个成员就是运行期 {@code NoSuchMethodError}。
 *
 * <p>两个类型在 intermediay 里的名字：{@code CommandSourceStack} = {@code class_2168}，
 * {@code CommandBuildContext} = {@code class_7157}（表 {@code mojmap-intermediary-5e1a8709}）。
 * {@code CommandDispatcher} 是 brigadier 的类，本身就是明文名，不需要投影。
 *
 * <p><b>谁构造它</b>：只有宿主在派发时构造；模组只读。本类不提供「自己造一个事件」的便利构造，
 * 那会让「谁派发的」这条证据消失。
 */
public class RegisterClientCommandsEvent extends Event {

    private final CommandDispatcher<class_2168> dispatcher;

    private final class_7157 buildContext;

    public RegisterClientCommandsEvent(CommandDispatcher<class_2168> dispatcher, class_7157 buildContext) {
        this.dispatcher = dispatcher;
        this.buildContext = buildContext;
    }

    /** 模组往上挂命令的那只派发器。 */
    public CommandDispatcher<class_2168> getDispatcher() {
        return dispatcher;
    }

    /** 解析参数时要用的注册表视图。 */
    public class_7157 getBuildContext() {
        return buildContext;
    }
}
