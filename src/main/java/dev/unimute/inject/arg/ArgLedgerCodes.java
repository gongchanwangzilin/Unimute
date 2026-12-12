package dev.unimute.inject.arg;

import dev.unimute.inject.LedgerCodes;

/**
 * 实参族缺口的台账码映射：{@link ArgGapCode} 是我们的内部事实，台账/报表按字符串码聚合，
 * 这张表是两者之间唯一的翻译点（产出点在 {@code InjectionEngine}，它委派到这里）。
 *
 * <p><b>分栏口径（同一事实只落一栏）</b>：实参族自己的缺口一律落 {@code ARG_} 前缀那一栏，
 * 这样报表里「实参族某某形态没实现」与「注入点族某某形态没实现」是两栏可分开数。只有三处**故意**
 * 不落 {@code ARG_} 前缀，因为它们与注入点族是**同一个事实**，分成两栏会把一份缺失拆成两份：
 *
 * <ul>
 *   <li>{@link ArgGapCode#TARGET_NOT_INDEXED} → {@code MIXIN_TARGET_COVERAGE_UNPROVEN}：
 *       「这个名字不在我们视野里」。mixin 族的 preflight、宿主视图注册表对同一形态产出同一个码，
 *       实参族若自起一个名字，报表按码聚合时同一件事会变成两栏，读的人无从判断是覆盖面小了还是
 *       实参族特有的问题。</li>
 *   <li>{@link ArgGapCode#TARGET_METHOD_ABSENT} → {@code TARGET_MEMBER_UNRESOLVED}：
 *       「名字和描述符在宿主里都不命中」，与注入点族同一形态同码。</li>
 *   <li>{@link ArgGapCode#TARGET_CLASS_ABSENT} → {@code TARGET_CLASS_ABSENT}：不分族的通用码，
 *       「目标类在宿主、参评集制品与平台类里都不存在」，两族共用一个事实一个码。</li>
 * </ul>
 *
 * <p>反过来，这张表里**不许**出现 {@code MIXIN_REQUIRED_*} 那一族：那些码归因是模组缺陷
 * （「要求的目标有证据证明不在」），而这里每一条都是我们没承载，借用它们等于把我们的视野缺口
 * 记到模组头上。
 */
public final class ArgLedgerCodes {

    private ArgLedgerCodes() {
    }

    /** 台账码：{@link ArgGapCode} 的每一条都必须有映射，缺一条就是报表里的一栏没人登记。 */
    public static String of(ArgGapCode code) {
        return switch (code) {
            case SELECTOR_SHAPE_UNIMPLEMENTED -> LedgerCodes.ARG_SELECTOR_SHAPE_UNIMPLEMENTED;
            case SELECTOR_WITHOUT_DESCRIPTOR_UNSUPPORTED -> LedgerCodes.ARG_SELECTOR_WITHOUT_DESCRIPTOR;
            case AT_TARGET_SHAPE_UNIMPLEMENTED -> LedgerCodes.ARG_AT_TARGET_SHAPE_UNIMPLEMENTED;
            case AT_TARGET_WITHOUT_DESCRIPTOR_UNSUPPORTED -> LedgerCodes.ARG_AT_TARGET_WITHOUT_DESCRIPTOR;
            // @At 上的 desc=@Desc(...)：与选择器缺口同族（放弃这条声明、其余照常），但缺的是另一维。
            case AT_ELEMENT_UNSUPPORTED -> LedgerCodes.AT_ELEMENT_UNSUPPORTED;
            // 与 mixin 族同一个事实：「这个名字不在我们视野里」。台账理由里仍保留更具体的 TARGET_NOT_INDEXED，
            // 审计时才数得清是「覆盖面不全」还是别的；报表分栏按 mixin 族那一栏走。
            case TARGET_NOT_INDEXED -> dev.unimute.failure.CapabilityGapCodes.Code.MIXIN_TARGET_COVERAGE_UNPROVEN.code();
            // 「裸名展开后目标类里没有同名方法」与「名字+描述符在宿主里不命中」是同一件事：
            // 一枚事实只给一个码，报表按码聚合时才不会把一份缺失拆成两栏。
            case TARGET_METHOD_ABSENT -> LedgerCodes.TARGET_MEMBER_UNRESOLVED;
            case TARGET_CLASS_ABSENT -> LedgerCodes.TARGET_CLASS_ABSENT;
        };
    }
}
