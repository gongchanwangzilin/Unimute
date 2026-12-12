package net.minecraftforge.common.util;

import com.mojang.authlib.GameProfile;
import net.minecraft.class_1282;
import net.minecraft.class_1657;
import net.minecraft.class_2561;
import net.minecraft.class_3218;
import net.minecraft.class_3222;
import net.minecraft.class_3445;

/**
 * 假玩家（对标 Forge 47.4.28 {@code net.minecraftforge.common.util.FakePlayer}）。
 *
 * <p><b>为什么需要它</b>：模组要做「替玩家做的事」——模拟右键、模拟采集、给掉落物记一个来源玩家——
 * 需要一个 {@code ServerPlayer} 实例，但没有真实连接。上游的做法是继承 {@code ServerPlayer}、
 * 把「往客户端发消息」「记统计」「死亡」这些副作用统统空实现。
 *
 * <p><b>依据</b>：上游 universal jar 的 {@code javap -p}（签名）与 {@code libs/maps} 的 SRG→intermediary 表
 * （六个 override 的名字全部按描述符/映射表定，命中 6/6）：
 *
 * <table border="1">
 *   <caption>override 对照</caption>
 *   <tr><th>上游 SRG</th><th>intermediary</th><th>语义</th></tr>
 *   <tr><td>{@code m_5661_}</td><td>{@code method_7353}</td><td>往客户端发消息 → 空实现（没有客户端）</td></tr>
 *   <tr><td>{@code m_6278_}</td><td>{@code method_7342}</td><td>记统计 → 空实现（不是真玩家）</td></tr>
 *   <tr><td>{@code m_6673_}</td><td>{@code method_5679}</td><td>受伤 → 原样转给父类</td></tr>
 *   <tr><td>{@code m_7099_}</td><td>{@code method_7256}</td><td>对玩家判定 → 原样转给父类</td></tr>
 *   <tr><td>{@code m_6667_}</td><td>{@code method_6078}</td><td>死亡 → 空实现（假玩家不该死）</td></tr>
 *   <tr><td>{@code m_8119_}</td><td>{@code method_5773}</td><td>每 tick → 空实现（没有 tick 循环）</td></tr>
 * </table>
 *
 * <p><b>构造器带码抛（B 栏）</b>：上游构造器在 {@code super(...)} 之后还要装两样东西——
 * {@code FakePlayerNetHandler}（假的连接处理器）与 {@code ServerPlayerGameMode}（假的游戏模式），
 * 本仓两者都没有。**没有它们造出来的实例会在下一次发包/交互时崩在更远的地方**，
 * 所以这里选择在构造处就给码，而不是造一个「能 new 出来但一用就炸」的对象。
 * 六个 override 是真实现的空实现/转调：它们保证链接期不会缺方法，也让这个类即使将来接上假连接也不必再改。
 *
 * <p><b>会抛的成员</b>：构造器。
 */
public class FakePlayer extends class_3222 {

    /**
     * @throws UnsupportedOperationException 本仓缺少上游构造所需的两样支撑物（见类注释）
     */
    public FakePlayer(class_3218 level, GameProfile profile) {
        super(level.method_8503(), level, profile);
        throw new UnsupportedOperationException(
                "SHIM_MEMBER_UNIMPLEMENTED: FakePlayer(ServerLevel, GameProfile) —— 上游构造后还要装 "
                        + "FakePlayerNetHandler（假连接）与 ServerPlayerGameMode（假游戏模式），本仓两者都没有；"
                        + "造一个能 new 但一用就炸的实例比直接给码更贵");
    }

    @Override
    public void method_7353(class_2561 message, boolean actionBar) {
        // 上游空实现：假玩家没有客户端可发。
    }

    @Override
    public void method_7342(class_3445<?> stat, int amount) {
        // 上游空实现：假玩家不进统计。
    }

    @Override
    public boolean method_5679(class_1282 source) {
        return super.method_5679(source);
    }

    @Override
    public boolean method_7256(class_1657 player) {
        return super.method_7256(player);
    }

    @Override
    public void method_6078(class_1282 source) {
        // 上游空实现：假玩家不参与死亡流程。
    }

    @Override
    public void method_5773() {
        // 上游空实现：假玩家不由世界 tick 驱动。
    }
}
