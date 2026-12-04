package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;

/**
 * 归因轴：模组自己的声明有缺陷（CLS-032）与我方目标解析不到（CLS-005）不许折叠成一个标签。
 *
 * <p>要钉住的是<b>归因</b>而不是输入形态——同样是「这个目标没落地」，写坏注解的模组与视野不足的我们
 * 是两件事，读者靠条款标签分辨它们。契约里 CLS-032 的执行器就是本方法的名字，字符对字符不可改。
 *
 * <p>CLS-032 尚未落表之前，模组声明族<b>不带标签</b>；这里断言的正是「它不许被挂成 CLS-005」，
 * 且一旦有标签就必须是 CLS-032。CLS-005 那一侧保持原样：目标类/成员解析不到恒挂 CLS-005，
 * 哪一方有责由码与归因承载，不由标签承载。
 */
class ModDeclarationAttributionTest {

    /** 模组把 {@code @Mixin(targets=)} 写成空、或 {@code @At} 指了不可能存在的成员时落的码。 */
    private static final String MOD_DECLARATION_DEFECT = "MIXIN_TARGETS_UNDECLARED";

    @Test
    void aDefectiveModDeclarationIsNotOurSlotAlgebraFault() {
        String modTag = InjectionEngine.clauseTag(MOD_DECLARATION_DEFECT);
        assertFalse("[CLS-005]".equals(modTag),
                "模组自己把声明写坏，不许挂成「目标解析不到」那条条款：" + MOD_DECLARATION_DEFECT);
        if (!modTag.isEmpty()) {
            assertEquals("[CLS-032]", modTag,
                    "有标签时只能是 CLS-032「模组声明缺陷不得折成加载器插槽不完备」：" + MOD_DECLARATION_DEFECT);
        }

        assertEquals("[CLS-005]", InjectionEngine.clauseTag(LedgerCodes.TARGET_CLASS_ABSENT),
                "目标类解析不到仍然恒挂 CLS-005：归因变化不许把这一档带走");
    }
}
