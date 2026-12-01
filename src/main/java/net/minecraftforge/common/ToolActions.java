package net.minecraftforge.common;

import java.util.Set;

/**
 * 原版工具能做的动作表（对标 {@code net.minecraftforge:forge:1.20.1-47.4.28} 里同名类；
 * 17 个动作名与 8 组 {@code DEFAULT_*} 的成员归属按 {@code javap -p -c} 的 {@code static {}} 逐条抄下来）。
 *
 * <p><b>名字不是字段名的小写</b>：{@code HOE_TILL} 的动作名是 {@code "till"}（不是 {@code "hoe_till"}），
 * {@code SHIELD_BLOCK} 是 {@code "shield_block"}，{@code FISHING_ROD_CAST} 是 {@code "fishing_rod_cast"}。
 * 这些字符串进模组的比较逻辑（{@code ToolAction.get("till")}），抄错一个就是一个静默不生效的钩子。
 *
 * <p>字段顺序也按上游（动作在前、{@code DEFAULT_*} 组在后），因为类初始化顺序决定
 * {@code ToolAction.get} 首次登记的顺序，而 {@code ToolAction.getActions()} 的迭代序对外可见。
 */
public class ToolActions {

    public static final ToolAction AXE_DIG = ToolAction.get("axe_dig");
    public static final ToolAction PICKAXE_DIG = ToolAction.get("pickaxe_dig");
    public static final ToolAction SHOVEL_DIG = ToolAction.get("shovel_dig");
    public static final ToolAction HOE_DIG = ToolAction.get("hoe_dig");
    public static final ToolAction SWORD_DIG = ToolAction.get("sword_dig");
    public static final ToolAction SHEARS_DIG = ToolAction.get("shears_dig");
    public static final ToolAction AXE_STRIP = ToolAction.get("axe_strip");
    public static final ToolAction AXE_SCRAPE = ToolAction.get("axe_scrape");
    public static final ToolAction AXE_WAX_OFF = ToolAction.get("axe_wax_off");
    public static final ToolAction SHOVEL_FLATTEN = ToolAction.get("shovel_flatten");
    public static final ToolAction SWORD_SWEEP = ToolAction.get("sword_sweep");
    public static final ToolAction SHEARS_HARVEST = ToolAction.get("shears_harvest");
    public static final ToolAction SHEARS_CARVE = ToolAction.get("shears_carve");
    public static final ToolAction SHEARS_DISARM = ToolAction.get("shears_disarm");
    public static final ToolAction HOE_TILL = ToolAction.get("till");
    public static final ToolAction SHIELD_BLOCK = ToolAction.get("shield_block");
    public static final ToolAction FISHING_ROD_CAST = ToolAction.get("fishing_rod_cast");

    public static final Set<ToolAction> DEFAULT_AXE_ACTIONS =
            of(AXE_DIG, AXE_STRIP, AXE_SCRAPE, AXE_WAX_OFF);
    public static final Set<ToolAction> DEFAULT_HOE_ACTIONS = of(HOE_DIG, HOE_TILL);
    public static final Set<ToolAction> DEFAULT_SHOVEL_ACTIONS = of(SHOVEL_DIG, SHOVEL_FLATTEN);
    public static final Set<ToolAction> DEFAULT_PICKAXE_ACTIONS = of(PICKAXE_DIG);
    public static final Set<ToolAction> DEFAULT_SWORD_ACTIONS = of(SWORD_DIG, SWORD_SWEEP);
    public static final Set<ToolAction> DEFAULT_SHEARS_ACTIONS =
            of(SHEARS_DIG, SHEARS_HARVEST, SHEARS_CARVE, SHEARS_DISARM);
    public static final Set<ToolAction> DEFAULT_SHIELD_ACTIONS = of(SHIELD_BLOCK);
    public static final Set<ToolAction> DEFAULT_FISHING_ROD_ACTIONS = of(FISHING_ROD_CAST);

    public ToolActions() {}

    /** 上游同名的私有工厂：不可变集合，重复项会被 {@code Set.of} 自己拒掉（上游同形）。 */
    private static Set<ToolAction> of(ToolAction... actions) {
        return Set.of(actions);
    }
}
