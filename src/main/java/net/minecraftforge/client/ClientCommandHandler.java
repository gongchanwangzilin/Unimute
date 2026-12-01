package net.minecraftforge.client;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Optional;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.class_124;
import net.minecraft.class_2164;
import net.minecraft.class_2168;
import net.minecraft.class_2172;
import net.minecraft.class_2558;
import net.minecraft.class_2561;
import net.minecraft.class_2564;
import net.minecraft.class_2568;
import net.minecraft.class_310;
import net.minecraft.class_5250;
import net.minecraft.class_634;
import net.minecraft.class_7157;
import net.minecraft.class_746;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.common.MinecraftForge;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * upstream: Forge 47.4.28 {@code net.minecraftforge.client.ClientCommandHandler}（上游
 * {@code mergeServerCommands} 带 {@code @ApiStatus.Internal}；本仓没有 {@code org.jetbrains.annotations} 依赖，
 * 注解省略，方法注释代替）。
 *
 * <p>客户端命令的注册与执行：玩家登入时把客户端命令树并进服务端的建议树（这样客户端命令也能出现在补全
 * 列表里），并在聊天里输入 {@code /clientcmd} 时优先由客户端命令树执行、执行不了再交给服务端。
 *
 * <p>intermediary 名逐条用 {@code javap} 在 {@code libs/minecraft-1.20.1-intermediary.jar} 与
 * {@code build/at-view/minecraft-1.20.1-intermediary-forge-widened.jar} 上复核：
 * {@code CommandSourceStack} = {@code class_2168}、{@code SharedSuggestionProvider} = {@code class_2172}、
 * {@code CommandBuildContext} = {@code class_7157}、{@code ClientPacketListener} = {@code class_634}
 * （{@code commands} 字段 = {@code field_3696}，原版 {@code private}、加宽视图 {@code public}，
 * 与 Forge 的 access transformer 一致；{@code registryAccess()} = {@code method_29091()}、
 * {@code enabledFeatures()} = {@code method_45735()}）、{@code Minecraft} = {@code class_310}
 * （{@code player} = {@code field_1724}）、{@code LocalPlayer} = {@code class_746}
 * （{@code connection} = {@code field_3944}）、{@code CommandRuntimeException} = {@code class_2164}、
 * {@code Component} = {@code class_2561}、{@code MutableComponent} = {@code class_5250}、
 * {@code ComponentUtils} = {@code class_2564}、{@code ClickEvent} = {@code class_2558}、
 * {@code HoverEvent} = {@code class_2568}、{@code ChatFormatting} = {@code class_124}。
 * brigadier 是库 jar，类名明文（{@code com.mojang.brigadier}，版次照 1.20.1 version json 的
 * {@code com.mojang:brigadier:1.1.8}）。
 *
 * <p><b>已实现</b>：
 * <ul>
 *   <li>{@code init()}：把登入回调挂到 {@code MinecraftForge.EVENT_BUS}（上游同样挂在游戏事件总线上）。</li>
 *   <li>{@code handleClientPlayerLogin(LoggingIn)}：取玩家的连接，按原版注册表视图构造
 *       {@code CommandBuildContext}（{@code class_7157#method_46722(HolderLookup.Provider, FeatureFlagSet)}，
 *       {@code RegistryAccess} 就是 {@code HolderLookup.Provider}，{@code class_5455} 声明里已复核），
 *       再把合并结果写回连接的命令派发器。</li>
 *   <li>{@code getDispatcher()}：客户端命令派发器（未初始化时为 {@code null}，上游字段同样为空）。</li>
 *   <li>{@code getSource()}：当前玩家的 {@code ClientCommandSourceStack}。</li>
 *   <li>{@code runCommand(String)}：在客户端命令树上执行，三种失败结局各自给出人话：命令自身抛
 *       {@code CommandRuntimeException} 显示它的消息；{@code CommandSyntaxException} 里「未知命令/未知参数」
 *       回 {@code false} 交服务端处理，其余显示红色错误并按上游画出出错位置的上下文与「点我重试」；
 *       其余异常显示 {@code command.failed} 并把完整堆栈写进日志。</li>
 * </ul>
 *
 * <p><b>未实现（调用即抛，带原因）</b>：{@code mergeServerCommands(CommandDispatcher, CommandBuildContext)}。
 * 上游这一步的核心是 {@code net.minecraftforge.server.command.CommandHelper#mergeCommandNode}——把客户端命令树
 * 并进服务端树、并把每个补全提供器包成「按客户端命令树重新解析」的那一层。本仓没有
 * {@code net.minecraftforge.server.command} 包，自写一份合并会改变补全的来源与返回码语义（suggestion 看的是
 * 哪一棵树、返回的是哪一份上下文），而这里随便返回一个「没合并的派发器」正是最难发现的那种假值：
 * 客户端命令能执行，但补全列表里静默少了它们。所以这里抛 {@link UnsupportedOperationException}，
 * 连带 {@code handleClientPlayerLogin} 在登入时也响亮失败——那是上游「服务端没发命令包」兜底路径必须做的
 * 那一步，跳过去只会让玩家在补全里看到「命令不存在」。
 *
 * <p><b>两处「Forge 补在原版类上的成员」用反射探测</b>：{@code LocalPlayer#getPermissionLevel}
 * （Forge 往 {@code class_746} 上补的 {@code public} override，vanilla 里只有 {@code class_1297#method_5691()}
 * 这个 {@code protected} 版本，加宽视图里也没加宽）用 {@link ClientMemberProbes#publicMethod} 找到再调；
 * 找不到就抛，不编一个权限等级——编出来的数字会让客户端命令按错误的权限判定执行。
 */
public class ClientCommandHandler {

    private static final Logger LOGGER = LogManager.getLogger();

    private static CommandDispatcher<class_2168> commands;

    /** Forge 补在 {@code class_746} 上的 {@code public int getPermissionLevel()}（intermediary 名 {@code method_5691}）。 */
    private static final Optional<Method> PERMISSION_LEVEL = ClientMemberProbes.publicMethod(class_746.class, "method_5691");

    public static void init() {
        MinecraftForge.EVENT_BUS.addListener(ClientCommandHandler::handleClientPlayerLogin);
    }

    private static void handleClientPlayerLogin(ClientPlayerNetworkEvent.LoggingIn event) {
        final class_634 connection = event.getPlayer().field_3944;
        // 有些服务端实现根本不发 ClientboundCommandsPacket，这里的兜底让「仅客户端命令」的补全仍然可用。
        connection.field_3696 = mergeServerCommands(new CommandDispatcher<>(),
                class_7157.method_46722(connection.method_29091(), connection.method_45735()));
    }

    /**
     * 上游把客户端命令合并进服务端命令树（两边各复制一份根，重定向不会串到对面的树上）。
     *
     * @throws UnsupportedOperationException 恒抛：合并器 {@code CommandHelper#mergeCommandNode} 本仓没有，
     *     详见类注释「未实现」
     */
    public static CommandDispatcher<class_2172> mergeServerCommands(CommandDispatcher<class_2172> serverCommands,
            class_7157 buildContext) {
        throw new UnsupportedOperationException(
                "CLIENT_COMMAND_MERGE_UNIMPLEMENTED: ClientCommandHandler#mergeServerCommands"
                        + " —— 上游靠 net.minecraftforge.server.command.CommandHelper#mergeCommandNode 把客户端命令树"
                        + "并进服务端建议树（" + serverCommands + " / buildContext=" + buildContext + "），"
                        + "本仓没有 net.minecraftforge.server.command 包；返回一个未合并的派发器会让客户端命令的补全静默缺失");
    }

    /** 上游：客户端命令派发器；还没建立时是 {@code null}（上游字段同为空，调用方据此判断「还没并树」）。 */
    public static CommandDispatcher<class_2168> getDispatcher() {
        return commands;
    }

    /** 上游：当前玩家的命令源；客户端没有玩家时上游是 NPE，这里换成带原因的失败。 */
    public static ClientCommandSourceStack getSource() {
        class_746 player = requirePlayer("ClientCommandHandler#getSource");
        return new ClientCommandSourceStack(player, player.method_19538(), player.method_5802(), permissionLevel(player),
                player.method_5477().getString(), player.method_5476(), player);
    }

    /**
     * 上游：先用客户端命令树执行；「未知命令/未知参数」回 {@code false} 交服务端，其余错误在这里显示完再回
     * {@code true}（消息已被吃掉，不该再发到服务端）。
     *
     * @param command 完整命令，不带前导斜杠
     * @return {@code false} 表示这条消息仍应发往服务端；{@code true} 表示已经由客户端处理
     */
    public static boolean runCommand(String command) {
        StringReader reader = new StringReader(command);
        ClientCommandSourceStack source = getSource();
        CommandDispatcher<class_2168> dispatcher = commands;
        if (dispatcher == null) {
            throw new IllegalStateException(
                    "CLIENT_COMMAND_DISPATCHER_ABSENT: ClientCommandHandler#runCommand —— 客户端命令派发器还没建立"
                            + "（mergeServerCommands 从未成功执行过）；上游此处 NPE，这里带上原因");
        }
        try {
            dispatcher.execute(reader, source);
        } catch (class_2164 execution) {
            sendMessage(class_2561.method_43470("").method_10852(execution.method_9199()).method_27692(class_124.field_1061));
        } catch (CommandSyntaxException syntax) {
            if (syntax.getType() == CommandSyntaxException.BUILT_IN_EXCEPTIONS.dispatcherUnknownCommand()
                    || syntax.getType() == CommandSyntaxException.BUILT_IN_EXCEPTIONS.dispatcherUnknownArgument()) {
                // 未知命令交给服务端再试一次，这是上游的「客户端优先、服务端兜底」。
                return false;
            }
            sendMessage(class_2561.method_43470("")
                    .method_10852(class_2564.method_10883(syntax.getRawMessage()))
                    .method_27692(class_124.field_1061));
            if (syntax.getInput() != null && syntax.getCursor() >= 0) {
                int position = Math.min(syntax.getInput().length(), syntax.getCursor());
                class_5250 details = class_2561.method_43470("")
                        .method_27692(class_124.field_1080)
                        .method_27694(style -> style.method_10958(
                                new class_2558(class_2558.class_2559.field_11745, reader.getString())));
                if (position > 10) {
                    details.method_27693("...");
                }
                details.method_27693(syntax.getInput().substring(Math.max(0, position - 10), position));
                if (position < syntax.getInput().length()) {
                    details.method_10852(class_2561.method_43470(syntax.getInput().substring(position))
                            .method_27695(class_124.field_1061, class_124.field_1073));
                }
                details.method_10852(class_2561.method_43471("command.context.here")
                        .method_27695(class_124.field_1061, class_124.field_1056));
                sendMessage(class_2561.method_43470("").method_10852(details).method_27692(class_124.field_1061));
            }
        } catch (Exception generic) {
            class_5250 message = class_2561.method_43470(
                    generic.getMessage() == null ? generic.getClass().getName() : generic.getMessage());
            sendMessage(class_2561.method_43471("command.failed")
                    .method_27692(class_124.field_1061)
                    .method_27694(style -> style.method_10949(
                            new class_2568(class_2568.class_5247.field_24342, message))));
            LOGGER.error("Error executing client command \"{}\"", command, generic);
        }
        return true;
    }

    /** 上游：{@code Minecraft.getInstance().player.sendSystemMessage(message)}（{@code class_746#method_43496}）。 */
    private static void sendMessage(class_2561 message) {
        requirePlayer("ClientCommandHandler#sendMessage").method_43496(message);
    }

    private static class_746 requirePlayer(String where) {
        class_746 player = class_310.method_1551().field_1724;
        if (player == null) {
            throw new IllegalStateException(
                    "CLIENT_PLAYER_ABSENT: " + where + " —— 客户端当前没有玩家（主菜单 / 断开连接阶段）；"
                            + "上游此处 NPE，这里带上原因");
        }
        return player;
    }

    /**
     * Forge 补在 {@code class_746} 上的 {@code getPermissionLevel()}。
     *
     * <p>上游直接调 {@code player.m_8088_()}，因为 Forge 的 access transformer 把
     * {@code net.minecraft.client.player.LocalPlayer m_8088_()I} 加宽成 {@code public}；那是运行期补丁，
     * 我们的编译视图里没有，所以反射调。调不到就抛——编一个权限等级会让客户端命令按错误的等级判定。
     */
    private static int permissionLevel(class_746 player) {
        Method method = PERMISSION_LEVEL.orElseThrow(() -> new UnsupportedOperationException(
                "CLIENT_PERMISSION_LEVEL_UNPROBED: LocalPlayer#getPermissionLevel"
                        + " —— Forge 47.4.28 往 class_746 上补的 public override（vanilla 只有 class_1297#method_5691 的"
                        + " protected 版本），宿主的补丁视图里不存在；编一个数字会让客户端命令按错误的权限等级执行"));
        try {
            return (Integer) method.invoke(player);
        } catch (IllegalAccessException access) {
            throw new IllegalStateException(
                    "CLIENT_PERMISSION_LEVEL_INACCESSIBLE: LocalPlayer#getPermissionLevel 可见但调不通", access);
        } catch (InvocationTargetException thrown) {
            throw new IllegalStateException(
                    "CLIENT_PERMISSION_LEVEL_THREW: LocalPlayer#getPermissionLevel 自身抛出", thrown.getCause());
        }
    }
}
