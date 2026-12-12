package net.minecraftforge.common;

import net.minecraft.class_1268;
import net.minecraft.class_1269;
import net.minecraft.class_1282;
import net.minecraft.class_1297;
import net.minecraft.class_1309;
import net.minecraft.class_1657;
import net.minecraft.class_1799;
import net.minecraft.class_1890;
import net.minecraft.class_1937;
import net.minecraft.class_2338;
import net.minecraft.class_2350;
import net.minecraft.class_2680;
import net.minecraft.class_2846;
import net.minecraft.class_2960;
import net.minecraft.class_3965;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.event.entity.living.LivingFallEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.living.LivingKnockBackEvent;
import net.minecraftforge.event.entity.living.LivingUseTotemEvent;
import net.minecraftforge.event.entity.living.LootingLevelEvent;
import net.minecraftforge.event.entity.player.CriticalHitEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.eventbus.api.Event;

/**
 * Forge 给原版各处留的钩子入口（对标 {@code net.minecraftforge:forge:1.20.1-47.4.28} 里同名类）。
 *
 * <p><b>这一版声明了接得上的成员</b>（合成/抢夺/命名空间三个 + 战斗族十条 + 交互与作物族六条），其余**故意不声明**——理由写在下面那张接缝表里，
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
 *   <li><b>战斗族十条</b>（{@code onLivingAttack}、{@code onPlayerAttack}、{@code onLivingHurt}、
 *       {@code onLivingDamage}、{@code onLivingDeath}、{@code onLivingFall}、{@code onLivingKnockBack}、
 *       {@code onLivingUseTotem}、{@code onLivingTick}、{@code getCriticalHit}）：逐条按
 *       {@code javap -p -c} 的 47.4.28 字节码移植，语义见各自 javadoc。它们**只负责发事件与把结果折回调用方**；
 *       vanilla 调用点（谁在什么时候调它）属于补丁面，不在这里。</li>
 *   <li><b>交互与作物族六条</b>（{@code onRightClickBlock}、{@code onLeftClickBlock} 两个重载、{@code onInteractEntity}、
 *       {@code onCropsGrowPre}、{@code onCropsGrowPost}）：同上按字节码移植；左键三参重载固定传
 *       {@code ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK}，与上游一致。</li>
 * </ul>
 *
 * <p><b>未声明（等接缝）</b>，括号是语料引用类数：
 * <table border="1">
 *   <caption>ForgeHooks 的接缝依赖</caption>
 *   <tr><th>成员</th><th>缺什么</th><th>归谁</th></tr>
 *   <tr><td>{@code getBurnTime}(7)</td><td>{@code ItemStack#getBurnTime} 是 Forge 给原版加的方法，
 *       我们的编译/运行视图里没有（{@code class_1799} 无 burn 相关成员）</td><td>投影债，L3/L5 协商</td></tr>
 *   <tr><td>{@code canContinueUsing}(1)</td><td>体只有一句 {@code item.canContinueUsing(a, b)}，
 *       而这个方法挂在 {@code IForgeItem} 上、要求原版 {@code class_1792} 实现该接口；接口归 UNIM-118，
 *       原版类那侧要补丁面（把 {@code Item implements IForgeItem} 落到 {@code class_1792}）</td>
 *       <td>补丁面 / UNIM-118</td></tr>
 *   <tr><td>{@code onBlockBreakEvent}(1)</td><td>体里串了 {@code Item#canAttackBlock}、
 *       {@code ItemStack#canDestroySpecial}、{@code GameType} 三档与 {@code BreakEvent} 短路，
 *       全都要原版类的 Forge 补丁成员</td><td>补丁面 / L5</td></tr>
 *   <tr><td>{@code isLivingOnLadder}(1)</td><td>体读 {@code BlockState} 的 Forge 补丁成员与
 *       {@code LivingEntity} 的姿态判定，两者都要补丁视图</td><td>投影债</td></tr>
 *   <tr><td>{@code isCorrectToolForDrops}(1)</td><td>要 {@code BlockState#isCorrectToolForDrops}
 *       这类 Forge 给原版加的成员（投影/补丁视图）</td><td>投影债</td></tr>
 *   <tr><td>{@code loadLootTable}(1)</td><td>要数据包战利品表反序列化链（{@code LootTable} 的
 *       Forge 补丁构造与 {@code LootTableContext} 栈）</td><td>L5 数据链</td></tr>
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
     * <p>命名空间与路径从 {@code toString()} 里拆，不调 {@code getNamespace()}/{@code getPath()} 被映射后的名字——
     * {@code toString()} 不依赖被映射的访问器名，在 official / intermediary / yarn 三种视图下都成立。
     * {@code toString()} 对 {@code minecraft} 省略前缀，所以缺省分支补回 {@code minecraft:}，与原判据逐字等价。
     *
     * <p><b>谁消费它</b>：补丁面把 Forge 的 {@code TagsProvider} 六参构造器搬到原版类上，那条体在尾部用它
     * 拼 {@code existingFileHelper} 的元素资源前缀（见 `handoffs/patch-face-findings.md`）。仓内暂无人直接调——
     * 它和本类其它成员一样，由模组字节码与补丁体消费，不是「定义了没人看」。
     */
    public static String prefixNamespace(class_2960 location) {
        String text = location.toString();
        int colon = text.indexOf(':');
        if (colon < 0) {
            return "minecraft:" + text;
        }
        String namespace = text.substring(0, colon);
        if (namespace.equals("forge")) {
            return text.substring(colon + 1);
        }
        return text;
    }

    /**
     * 生物受伤前的攻击钩子：非玩家生物会发 {@link LivingAttackEvent}。
     *
     * <p>上游语义：玩家走 {@link #onPlayerAttack} 那条（多一条「玩家攻击」的入口），所以这里是
     * {@code if (entity instanceof Player) return true;}，其余情况取「事件没被取消」。
     */
    public static boolean onLivingAttack(class_1309 entity, class_1282 source, float amount) {
        if (entity instanceof class_1657) {
            return true;
        }
        return !MinecraftForge.EVENT_BUS.post(new LivingAttackEvent(entity, source, amount));
    }

    /**
     * 玩家攻击钩子：无条件发 {@link LivingAttackEvent}，返回「事件没被取消」。
     */
    public static boolean onPlayerAttack(class_1309 entity, class_1282 source, float amount) {
        return !MinecraftForge.EVENT_BUS.post(new LivingAttackEvent(entity, source, amount));
    }

    /**
     * 伤害结算钩子：事件取消时返回 {@code 0}（这次伤害归零），否则返回事件里的量。
     */
    public static float onLivingHurt(class_1309 entity, class_1282 source, float amount) {
        LivingHurtEvent event = new LivingHurtEvent(entity, source, amount);
        return MinecraftForge.EVENT_BUS.post(event) ? 0.0F : event.getAmount();
    }

    /**
     * 伤害落地后的钩子：语义与 {@link #onLivingHurt} 同形，事件类型是 {@link LivingDamageEvent}。
     */
    public static float onLivingDamage(class_1309 entity, class_1282 source, float amount) {
        LivingDamageEvent event = new LivingDamageEvent(entity, source, amount);
        return MinecraftForge.EVENT_BUS.post(event) ? 0.0F : event.getAmount();
    }

    /**
     * 死亡钩子：返回「事件被取消」，取消即拦下这次死亡。
     */
    public static boolean onLivingDeath(class_1309 entity, class_1282 source) {
        return MinecraftForge.EVENT_BUS.post(new LivingDeathEvent(entity, source));
    }

    /**
     * 摔落钩子：返回 {@code {距离, 伤害倍率}}；事件被取消时返回 {@code null}（上游就是这么表达「不要摔落伤害了」，
     * 调用方按 null 判短路）。这个 {@code null} 不是静默降级，是上游与补丁体之间的约定值。
     */
    public static float[] onLivingFall(class_1309 entity, float distance, float damageMultiplier) {
        LivingFallEvent event = new LivingFallEvent(entity, distance, damageMultiplier);
        if (MinecraftForge.EVENT_BUS.post(event)) {
            return null;
        }
        return new float[] {event.getDistance(), event.getDamageMultiplier()};
    }

    /**
     * 击退钩子：发事件并**始终返回事件对象**——击退不取消，只允许改强度与方向。
     */
    public static LivingKnockBackEvent onLivingKnockBack(class_1309 entity, float strength, double ratioX, double ratioZ) {
        LivingKnockBackEvent event = new LivingKnockBackEvent(entity, strength, ratioX, ratioZ);
        MinecraftForge.EVENT_BUS.post(event);
        return event;
    }

    /**
     * 不死图腾钩子：返回「事件没被取消」，取消即不消耗图腾。
     */
    public static boolean onLivingUseTotem(class_1309 entity, class_1282 source, class_1799 totem, class_1268 hand) {
        return !MinecraftForge.EVENT_BUS.post(new LivingUseTotemEvent(entity, source, totem, hand));
    }

    /**
     * 生物每 tick 钩子：返回「事件被取消」，取消即这次 tick 内容跳过。
     */
    public static boolean onLivingTick(class_1309 entity) {
        return MinecraftForge.EVENT_BUS.post(new LivingEvent.LivingTickEvent(entity));
    }

    /**
     * 暴击钩子：上游判据是
     * {@code result == ALLOW || (vanillaCritical && result == DEFAULT)} 才返回事件对象，否则 {@code null}
     * ——也就是「显式允许时给事件」「原版本来就暴击、实体也没否决时给事件」，其余（含 {@code DENY}）返回 {@code null}
     * 让调用方按「不是暴击」走。返回 {@code null} 是这条判据的三个结局之一，不是缺省值。
     */
    public static CriticalHitEvent getCriticalHit(class_1657 player, class_1297 target, boolean vanillaCritical, float damageModifier) {
        CriticalHitEvent event = new CriticalHitEvent(player, target, damageModifier, vanillaCritical);
        MinecraftForge.EVENT_BUS.post(event);
        if (event.getResult() == Event.Result.ALLOW
                || (vanillaCritical && event.getResult() == Event.Result.DEFAULT)) {
            return event;
        }
        return null;
    }

    /**
     * 右键方块钩子：发 {@link PlayerInteractEvent.RightClickBlock} 并**始终返回事件对象**——调用方按
     * {@code getUseBlock()}/{@code getUseItem()} 三态各自决定怎么继续，所以这里不折成布尔。
     */
    public static PlayerInteractEvent.RightClickBlock onRightClickBlock(class_1657 player, class_1268 hand,
            class_2338 pos, class_3965 hitVec) {
        PlayerInteractEvent.RightClickBlock event = new PlayerInteractEvent.RightClickBlock(player, hand, pos, hitVec);
        MinecraftForge.EVENT_BUS.post(event);
        return event;
    }

    /**
     * 左键方块钩子（三参形态）：上游是同一条的重载，动作固定为 {@code START_DESTROY_BLOCK}。
     */
    public static PlayerInteractEvent.LeftClickBlock onLeftClickBlock(class_1657 player, class_2338 pos,
            class_2350 face) {
        return onLeftClickBlock(player, pos, face, class_2846.class_2847.field_12968);
    }

    /**
     * 左键方块钩子：把网络包的动作折成事件里的 {@code Action} 之后发事件，并始终返回事件对象。
     */
    public static PlayerInteractEvent.LeftClickBlock onLeftClickBlock(class_1657 player, class_2338 pos,
            class_2350 face, class_2846.class_2847 action) {
        PlayerInteractEvent.LeftClickBlock event =
                new PlayerInteractEvent.LeftClickBlock(player, pos, face,
                        PlayerInteractEvent.LeftClickBlock.Action.convert(action));
        MinecraftForge.EVENT_BUS.post(event);
        return event;
    }

    /**
     * 右键实体钩子：事件被取消时返回调用方先前设进事件的「取消结果」（模组说这次交互算什么），
     * 否则返回 {@code null} 表示「没意见，继续原版流程」。{@code null} 是上游这条判据的合法结局之一。
     */
    public static class_1269 onInteractEntity(class_1657 player, class_1297 target, class_1268 hand) {
        PlayerInteractEvent.EntityInteract event = new PlayerInteractEvent.EntityInteract(player, hand, target);
        MinecraftForge.EVENT_BUS.post(event);
        return event.isCanceled() ? event.getCancellationResult() : null;
    }

    /**
     * 作物生长前钩子：上游判据是 {@code result == ALLOW || (result == DEFAULT && defaultValue)}。
     *
     * <p>{@code ALLOW} 只是「允许长」，真正的推进仍由原版随机刻决定；我们这条判据只回一个布尔，
     * 与上游同义。{@code DENY} 时返回 {@code false}，调用点据此取消这次随机刻。
     */
    public static boolean onCropsGrowPre(class_1937 level, class_2338 pos, class_2680 state, boolean defaultValue) {
        BlockEvent.CropGrowEvent.Pre event = new BlockEvent.CropGrowEvent.Pre(level, pos, state);
        MinecraftForge.EVENT_BUS.post(event);
        if (event.getResult() == Event.Result.ALLOW) {
            return true;
        }
        return event.getResult() == Event.Result.DEFAULT && defaultValue;
    }

    /**
     * 作物生长后通知：{@code originalState} 取调用方传进来的「生长前状态」，当前状态从世界里现读
     * ——上游字节码就是把 {@code level.getBlockState(pos)} 当第四个构造参数。
     */
    public static void onCropsGrowPost(class_1937 level, class_2338 pos, class_2680 state) {
        MinecraftForge.EVENT_BUS.post(
                new BlockEvent.CropGrowEvent.Post(level, pos, state, level.method_8320(pos)));
    }
}
