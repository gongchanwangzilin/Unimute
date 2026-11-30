package net.minecraftforge.network;

import java.util.Objects;
import java.util.function.Consumer;
import net.minecraft.class_2338;
import net.minecraft.class_2540;
import net.minecraft.class_2596;
import net.minecraft.class_2602;
import net.minecraft.class_3222;
import net.minecraft.class_3908;
import net.minecraft.class_1297;

/**
 * 加载器给模组准备的几个「网络侧动作」（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.network.NetworkHooks}，只保留模组真的调的那几个成员）。
 *
 * <p>上游是一个很大的类（握手、注册表下发、连接类型判定都在里面）。这里声明的是语料里出现过的四个：
 * {@code openScreen} 的三档与 {@code getEntitySpawningPacket}。其余成员<b>不声明</b>——
 * 声明成空壳只会把 {@code NoSuchMethodError} 推后到运行期的某个玩家身上。
 *
 * <p><b>四个都是能力缺口</b>：它们都要求真的把包发给某个连接（打开容器界面 / 实体的生成包），
 * 而我们还没有网络层。被调用时抛 {@code NETWORK_TRANSPORT_UNSUPPORTED}，带上具体的动作与参数类型。
 *
 * <p>为什么不返回 {@code null}：{@code getEntitySpawningPacket} 回 {@code null} 会让调用方的发送逻辑
 * 静默跳过这个实体——玩家看到的是「实体不出现」，日志里什么都没有。
 */
public final class NetworkHooks {

    private NetworkHooks() {}

    /** 打开一个容器界面（上游：把 {@code MenuProvider} 的容器类型与标题发给玩家）。 */
    public static void openScreen(class_3222 player, class_3908 menu) {
        throw unsupported("openScreen", player, menu);
    }

    /** 在指定方块位置打开容器界面。 */
    public static void openScreen(class_3222 player, class_3908 menu, class_2338 pos) {
        throw unsupported("openScreen(pos)", player, menu, pos);
    }

    /** 打开容器界面并额外写一段自定义数据。 */
    public static void openScreen(class_3222 player, class_3908 menu, Consumer<class_2540> extraData) {
        throw unsupported("openScreen(extraData)", player, menu, extraData);
    }

    /** 上游：实体自己的生成包（模组用它做自定义生成）。 */
    public static class_2596 getEntitySpawningPacket(class_1297 entity) {
        throw unsupported("getEntitySpawningPacket", entity);
    }

    private static UnsupportedOperationException unsupported(String what, Object... arguments) {
        StringBuilder detail = new StringBuilder();
        for (Object argument : arguments) {
            Objects.requireNonNull(argument, what + " 的参数");
            if (detail.length() > 0) {
                detail.append(", ");
            }
            detail.append(argument.getClass().getName());
        }
        return new UnsupportedOperationException("NETWORK_TRANSPORT_UNSUPPORTED: NetworkHooks." + what
                + "(" + detail + ") 需要真实连接，我们还没有网络层。这一条是能力缺口，不是模组的问题");
    }
}
