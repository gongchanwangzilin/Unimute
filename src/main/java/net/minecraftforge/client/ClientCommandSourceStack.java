package net.minecraftforge.client;

import java.util.Collection;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.minecraft.class_1297;
import net.minecraft.class_161;
import net.minecraft.class_1657;
import net.minecraft.class_1863;
import net.minecraft.class_1937;
import net.minecraft.class_2165;
import net.minecraft.class_2168;
import net.minecraft.class_241;
import net.minecraft.class_243;
import net.minecraft.class_2561;
import net.minecraft.class_269;
import net.minecraft.class_2960;
import net.minecraft.class_310;
import net.minecraft.class_5321;
import net.minecraft.class_5455;
import net.minecraft.class_634;
import net.minecraft.class_3218;
import net.minecraft.class_638;
import net.minecraft.server.MinecraftServer;

/**
 * 让 {@code CommandSourceStack} 在客户端也能跑的那层覆写（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.client.ClientCommandSourceStack}）。
 *
 * <p>上游：构造器把 {@code ServerLevel} 与 {@code MinecraftServer} 都传 {@code null}（客户端没有这两个），
 * 再把「发消息 / 取队伍 / 取等级 / 取配方 / 取成就」这些方法全部改到客户端对象上。
 *
 * <p><b>已实现</b>：构造器、{@code sendSuccess}（{@code m_288197_}，语料在方法体里调用它）、
 * {@code getUnsidedLevel()}/{@code getScoreboard()}/{@code getRecipeManager()}（都取客户端 level 上的同一份对象），
 * 以及 {@code getLevel()}/{@code getServer()}（客户端没有，回 {@code null}——上游同样如此）。
 *
 * <p><b>未实现</b>：{@code getAdvancement}、{@code getOnlinePlayerNames}/{@code getTeamNames}/
 * {@code getAvailableSoundEvents}/{@code getSelectedEntities}/{@code registryAccess}。
 * 它们上游从客户端 level 现取集合，每条都要再核三到四个成员名；语料从未调用（{@code phase=-}），
 * 所以这里不写「看起来像实现」的猜测。缺失的表现是 {@code NoSuchMethodError}——指向我们没做，
 * 而不是一个假值。{@code getAdvancement} 例外：它显式抛，因为回 {@code null} 会让
 * 「这个成就存在」与「我们查不到」变成同一个结果。
 */
public class ClientCommandSourceStack extends class_2168 {

    public ClientCommandSourceStack(class_2165 source, class_243 position, class_241 rotation, int permission,
            String plainTextName, class_2561 displayName, class_1297 executing) {
        super(source, position, rotation, (class_3218) null, permission, plainTextName, displayName,
                (MinecraftServer) null, executing);
    }

    /** 上游：{@code Minecraft.player.displayClientMessage(message.get(), false)}——不走服务端的管理员列表。 */
    @Override
    public void method_9226(Supplier<class_2561> message, boolean sendToAdmins) {
        class_310 client = class_310.method_1551();
        if (client.field_1724 != null) {
            ((class_1657) client.field_1724).method_7353(message.get(), false);
        }
    }

    /** 上游：客户端 level（原版 {@code getLevel()} 要 {@code ServerLevel}）。 */
    public class_1937 getUnsidedLevel() {
        return class_310.method_1551().field_1687;
    }

    /** 上游：{@code Minecraft.level.getScoreboard()}。 */
    public class_269 getScoreboard() {
        class_638 level = class_310.method_1551().field_1687;
        return level == null ? null : level.method_8428();
    }

    /** 上游：{@code Minecraft.level.getRecipeManager()}。 */
    public class_1863 getRecipeManager() {
        class_638 level = class_310.method_1551().field_1687;
        return level == null ? null : level.method_8433();
    }

    /** 上游 {@code m_5983_}：{@code Minecraft.level.getScoreboard().getPlayerTeams()}，客户端队伍名集合。 */
    @Override
    public Collection<String> method_9267() {
        return class_310.method_1551().field_1687.method_8428().method_1196();
    }

    /** 上游 {@code m_5982_}：{@code Minecraft.getConnection().getOnlinePlayers()} 逐个取 {@code getProfile().getName()}。 */
    @Override
    public Collection<String> method_9262() {
        return class_310.method_1551().method_1562().method_2880().stream()
                .map(player -> player.method_2966().getName())
                .collect(Collectors.toList());
    }

    /** 上游 {@code m_6860_}：客户端配方表里的配方 id（{@code getRecipeManager().getRecipeIds()}）。 */
    @Override
    public Stream<class_2960> method_9273() {
        return class_310.method_1551().method_1562().method_2877().method_8127();
    }

    /** 上游 {@code m_6553_}：客户端连接里的维度键集合。 */
    @Override
    public Set<class_5321<class_1937>> method_29310() {
        return class_310.method_1551().method_1562().method_29356();
    }

    /** 上游 {@code m_5894_}：客户端连接的 {@code RegistryAccess}。 */
    @Override
    public class_5455 method_30497() {
        return class_310.method_1551().method_1562().method_29091();
    }

    /**
     * 上游：{@code Minecraft.getConnection().getAdvancements().getAdvancement(id)}。
     *
     * <p>未实现（语料 {@code phase=-}）：{@code ClientAdvancements} 那条链的成员名本仓没核过。
     * 这里响亮失败而不是回 {@code null}——回 null 会让「这个成就存在」与「我们查不到」变成同一个结果。
     */
    public class_161 getAdvancement(class_2960 id) {
        throw new UnsupportedOperationException(
                "CLIENT_COMMAND_SOURCE_UNIMPLEMENTED: ClientCommandSourceStack#getAdvancement(" + id
                        + ") —— 需要 ClientAdvancements 那条链，本仓未核过其成员名，不返回 null 冒充「查不到」");
    }

    /** 上游：客户端没有 {@code ServerLevel}，回 {@code null}。 */
    @Override
    public class_3218 method_9225() {
        return null;
    }

    /** 上游：客户端没有 {@code MinecraftServer}，回 {@code null}。 */
    @Override
    public MinecraftServer method_9211() {
        return null;
    }
}
