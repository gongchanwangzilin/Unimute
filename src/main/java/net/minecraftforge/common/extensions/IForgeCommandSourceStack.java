package net.minecraftforge.common.extensions;

import net.minecraft.class_161;
import net.minecraft.class_1863;
import net.minecraft.class_1937;
import net.minecraft.class_2168;
import net.minecraft.class_269;
import net.minecraft.class_2960;
import net.minecraft.server.MinecraftServer;

/**
 * Forge 给 {@code CommandSourceStack} 加的扩展接口（对标 Forge 47.4.28
 * {@code net.minecraftforge.common.extensions.IForgeCommandSourceStack}）。
 *
 * <p><b>为什么这个接口必须存在</b>：注入表把 {@code net.minecraft.class_2168}（{@code CommandSourceStack}）
 * 与这里对上。原版命令源只暴露「服务器 / 实体 / 位置 / 维度」，Forge 再补四条最常被命令与模组问的东西：
 * 计分板、成就管理、配方管理、以及「不带侧别」的 {@code Level}。
 *
 * <p><b>依据</b>：上游 sources（{@code forge-1.20.1-47.4.28-sources.jar}，只作阅读依据）；类名/成员名经
 * {@code libs/maps} 的 Tiny 表机械翻成 intermediary，并按真实类型编译校验。成员面与 universal jar 对齐（4 条 default）。
 *
 * <p><b>会抛的成员</b>：{@link #getScoreboard()}，理由见该方法的注释。
 */
public interface IForgeCommandSourceStack {

    /** 上游 {@code private CommandSourceStack self()}（intermediary {@code class_2168}）。 */
    @SuppressWarnings("unchecked")
    private class_2168 self() {
        return (class_2168) (Object) this;
    }

    /**
     * 这个命令源所在服务器的计分板。
     *
     * <p><b>带码抛</b>：上游是 {@code self().m_81377_().m_129896_()}，也就是
     * 「取 {@code MinecraftServer}，再调它的 {@code getScoreboard()}」。而<b>我们索引里的
     * {@code net.minecraft.server.MinecraftServer} 没有这个方法</b>——我们据以建索引的是客户端 jar，
     * 服务端那半边在里面只是桩（同类里 {@code method_3851} 返回成就管理器、{@code method_3772} 返回配方管理器都在，
     * 唯独计分板那一格不在）。
     *
     * <p>归类是 <b>B（我方视野缺口）</b>：我们是客户端加载器，计分板在服务端路径上，客户端 jar 里的
     * {@code MinecraftServer} 是桩，服务端独有成员天生不在我们的视野里。**不能写成「原版没有计分板」**——那是事实错误；
     * 也不是模组缺陷。返回 null 会让调用方在自己的代码里 NPE，归因就跑到模组头上了。
     *
     * <p>证据（同一份 {@code MinecraftServer}，2026-12-06 核）：{@code method_3851()} 返回 {@code class_2989}、
     * {@code method_3772()} 返回 {@code class_1863}，两条服务端管理器都在；整类里 grep 不到任何 {@code class_269}。
     */
    default class_269 getScoreboard() {
        throw new UnsupportedOperationException(
                "COMMAND_SOURCE_SCOREBOARD_UNRESOLVED: IForgeCommandSourceStack#getScoreboard —— 上游经 "
                        + "MinecraftServer#getScoreboard()，该成员不在我们据以建索引的客户端 jar 里"
                        + "（客户端 jar 里的 MinecraftServer 是桩，服务端独有成员不在我们的视野里）；"
                        + "归类 B(视野)，不是模组缺陷，也不是「原版没有计分板」");
    }

    /** 按 id 取成就；上游是 {@code getServer().getAdvancements().getAdvancement(id)}。 */
    default class_161 getAdvancement(class_2960 id) {
        MinecraftServer server = self().method_9211();
        return server.method_3851().method_12896(id);
    }

    /** 服务器配方管理器；上游是 {@code getServer().getRecipeManager()}。 */
    default class_1863 getRecipeManager() {
        return self().method_9211().method_3772();
    }

    /**
     * 「不带侧别」的 {@code Level}：命令源永远在一个具体 {@code ServerLevel} 上，
     * 上游返回的就是它（{@code m_81372_}），只是把签名放宽成 {@code Level}。
     */
    default class_1937 getUnsidedLevel() {
        return self().method_9225();
    }
}
