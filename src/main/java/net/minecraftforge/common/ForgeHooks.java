package net.minecraftforge.common;

import net.minecraft.class_1282;
import net.minecraft.class_1297;
import net.minecraft.class_1309;
import net.minecraft.class_1657;
import net.minecraft.class_1890;
import net.minecraft.class_2960;
import net.minecraftforge.event.entity.living.LootingLevelEvent;

/**
 * Forge 给原版各处留的钩子入口（对标 {@code net.minecraftforge:forge:1.20.1-47.4.28} 里同名类）。
 *
 * <p><b>这一版只声明了三个接得上的成员</b>，其余**故意不声明**——理由写在下面那张接缝表里，
 * 并整理成给 L5 的需求单 {@code handoffs/UNIM-80-forgehooks-seam-requests.md}。原则仍是那条：
 * 缺一个方法会在模组链接期**响亮**失败；写一个假实现是**静默**错（燃烧时间全变 0、骨粉判定全放行），后者贵得多。
 *
 * <p><b>已实现</b>：
 * <ul>
 *   <li>{@link #setCraftingPlayer(class_1657)}：上游就是一个静态字段的写入，用于在工作台合成时把
 *       「谁在合成」传给配方判定（{@code CraftingHelper} 那一侧读它）。字段不跨线程共享的话语义会变，
 *       所以这里与上游一样用普通静态字段。</li>
 *   <li>{@link #getLootingLevel(class_1297, class_1297, class_1282)}：上游语义 = 「先取击杀者的抢夺附魔等级，
 *       再让 {@code LootingLevelEvent} 覆盖它，最后返回事件里的值」。三句都照抄；
 *       击杀者不是生物时不取附魔（{@code looting} 保持 0），目标不是生物时不发事件。</li>
 *   <li>{@link #prefixNamespace(class_2960)}：上游两分支照抄——命名空间等于 {@code forge} 时只给路径，
 *       否则 {@code 命名空间:路径}。由补丁面搬到原版类上的 {@code TagsProvider} 六参构造器体消费。</li>
 * </ul>
 *
 * <p><b>未声明（等接缝）</b>，括号是语料引用类数：
 * <table border="1">
 *   <caption>ForgeHooks 的接缝依赖</caption>
 *   <tr><th>成员</th><th>缺什么</th><th>归谁</th></tr>
 *   <tr><td>{@code getBurnTime}(7)</td><td>{@code ItemStack#getBurnTime} 是 Forge 给原版加的方法，
 *       我们的编译/运行视图里没有（{@code class_1799} 无 burn 相关成员）</td><td>投影债，L3/L5 协商</td></tr>
 *   <tr><td>{@code onCropsGrowPre}(5)、{@code onCropsGrowPost}(6)</td>
 *       <td>{@code BlockEvent.CropGrowEvent.Pre/Post} 类型 + 生长调用点接线</td><td>L5（{@code event/**}、{@code host/**}）</td></tr>
 *   <tr><td>{@code onRightClickBlock}(2)、{@code onLeftClickBlock}(1)</td>
 *       <td>类型我们有，缺 vanilla 调用点派发</td><td>L5</td></tr>
 *   <tr><td>{@code onLivingAttack}(1)、{@code onInteractEntity}(1)、{@code onBlockBreakEvent}(1)、
 *       {@code isLivingOnLadder}(1)</td><td>各自的 vanilla 调用点与事件短路</td><td>L5</td></tr>
 *   <tr><td>{@code isCorrectToolForDrops}(1)、{@code loadLootTable}(1)</td>
 *       <td>前者要 {@code BlockState} 的 Forge patch 成员，后者要数据包战利品表解析链</td><td>投影债 / L5</td></tr>
 * </table>
 *
 * <p>这些成员一旦接缝到位就补上，补的时候语义仍以 `javap -p -c` 为准，不按印象。
 */
public class ForgeHooks {

    /** 正在合成的玩家（{@code CraftingHelper} 一侧读它；上游是普通静态字段）。 */
    private static class_1657 craftingPlayer;

    /** 设置「正在合成的人」。上游同形，无返回值。 */
    public static void setCraftingPlayer(class_1657 player) {
        craftingPlayer = player;
    }

    /** 正在合成的玩家；没设过给 {@code null}。 */
    public static class_1657 getCraftingPlayer() {
        return craftingPlayer;
    }

    /**
     * 抢夺等级：击杀者的附魔等级，允许 {@link LootingLevelEvent} 覆盖。
     *
     * @param target 被打死的实体（不是生物时不发事件）
     * @param killer 击杀者（不是生物时按 0 计）
     * @param cause  伤害来源（事件里原样带出去）
     */
    public static int getLootingLevel(class_1297 target, class_1297 killer, class_1282 cause) {
        int looting = 0;
        if (killer instanceof class_1309 livingKiller) {
            looting = class_1890.method_8226(livingKiller);
        }
        if (target instanceof class_1309 livingTarget) {
            LootingLevelEvent event = new LootingLevelEvent(livingTarget, cause, looting);
            MinecraftForge.EVENT_BUS.post(event);
            looting = event.getLootingLevel();
        }
        return looting;
    }

    /**
     * 把资源位置写成「带命名空间的路径串」：命名空间是 {@code forge} 时只给路径，否则给 {@code 命名空间:路径}。
     *
     * <p>上游语义（47.4.28 universal jar 反汇编，`ForgeHooks.class#prefixNamespace`）：
     * {@code if (location.getNamespace().equals("forge")) return location.getPath(); else return location.getNamespace() + ":" + location.getPath();}
     * ——比较写的是常量的 {@code equals}，两个分支取的是同一个对象的两种串，没有别的分支。
     *
     * <p><b>谁消费它</b>：补丁面把 Forge 的 {@code TagsProvider} 六参构造器搬到原版类上，那条体在尾部用它
     * 拼 {@code existingFileHelper} 的元素资源前缀（见 `handoffs/patch-face-findings.md`）。仓内暂无人直接调——
     * 它和本类其它成员一样，由模组字节码与补丁体消费，不是「定义了没人看」。
     */
    public static String prefixNamespace(class_2960 location) {
        String namespace = location.method_12836();
        String path = location.method_12832();
        return namespace.equals("forge") ? path : namespace + ":" + path;
    }
}
