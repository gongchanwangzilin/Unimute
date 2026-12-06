package dev.unimute.inject.at;

/**
 * Access Transformer 用到的那几个码：<b>唯一登记点</b>。
 *
 * <p>归属写死在这里是有意的：
 * <ul>
 *   <li>{@link #TARGET_ABSENT}（新码，待登记进 {@code CapabilityGapCodes}）：规则解析成功、目标类/成员
 *       在宿主里不存在。归我方债——该在的类没在，是我们发出去的面缺东西或投影表缺行，不是模组写错。
 *       产出点：{@link AccessTransformerEngine#install}（类级）与 {@link AccessTransformerProgram}
 *       （成员级：规则在这份字节里没命中）。</li>
 *   <li>{@link #SOURCE_MISSING}：随加载器发布的那份 Forge widening 集没读到。已登记在
 *       {@code CapabilityGapCodes.ACCESS_TRANSFORMER_SOURCE_MISSING}。</li>
 *   <li>{@link #SYNTAX}：行不成形，模组缺陷（{@code MOD_DEFECT}），拒绝并把原文行贴出来。</li>
 * </ul>
 */
public final class AccessTransformerCodes {

    /** 目标类/成员不存在（我方债）：ATTN 登记表新增一行，产出点见类注释。 */
    public static final String TARGET_ABSENT = "ACCESS_TRANSFORMER_TARGET_ABSENT";

    /** 随加载器发布的 Forge AT 数据资产没读到（已登记）。 */
    public static final String SOURCE_MISSING = "ACCESS_TRANSFORMER_SOURCE_MISSING";

    /** 语法错误的归属码：模组的事，不是我们的缺口。 */
    public static final String SYNTAX = "MOD_DEFECT";

    private AccessTransformerCodes() {}
}
