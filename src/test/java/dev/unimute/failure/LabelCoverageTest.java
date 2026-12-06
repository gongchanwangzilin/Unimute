package dev.unimute.failure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * 「登记一个码就要有产出点」的反向一半：**每个码都要有一句人话**。
 *
 * <p>为什么要全量遍历而不是抽查：{@link CodeLabels#require(String)} 取不到标签就抛，于是漏登记的那条码
 * 只会在**它真的产出时**炸——那正是玩家已经看到它的那一刻。抽查抽不到的那几个，恰好就是从来没人写过的。
 *
 * <p>两个方向一起钉：
 *
 * <ol>
 *   <li>码表里的每个常量（{@link Refusals} 的字符串常量 ∪ {@link CapabilityGapCodes.Code} 的全部取值）
 *       都能在标签表里取到；</li>
 *   <li>标签表里的每一条也都能在码表里找到来源——多出来的标签等于有人在表外造了一个码。</li>
 * </ol>
 */
class LabelCoverageTest {

    @Test
    void everyCodeConstantHasALabel() throws Exception {
        Set<String> codes = declaredCodes();
        Set<String> missing = new TreeSet<>();
        for (String code : codes) {
            if (CodeLabels.of(code).isEmpty()) {
                missing.add(code);
            }
        }
        assertTrue(missing.isEmpty(),
                "这些码能产出却没有玩家文案（每个码都要在 CodeLabels 登记归属/人话/指路/条款）：" + missing);
    }

    @Test
    void theLabelTableHasNoOrphanEntries() throws Exception {
        Set<String> codes = declaredCodes();
        Set<String> orphans = new TreeSet<>();
        for (String labelled : CodeLabels.all()) {
            if (!codes.contains(labelled)) {
                orphans.add(labelled);
            }
        }
        assertTrue(orphans.isEmpty(), "标签表里有码表里不存在的码（表外造词？）：" + orphans);
        assertEquals(codes.size(), CodeLabels.all().size(),
                "标签条数与码表条数不一致：码 " + codes.size() + " 条，标签 " + CodeLabels.all().size() + " 条");
    }

    /** 两个码表里的全部码字符串。{@link Refusals} 的常量可能带别名，所以按 value 去重。 */
    private static Set<String> declaredCodes() throws IllegalAccessException {
        Set<String> codes = new TreeSet<>();
        for (Field field : Refusals.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) && field.getType() == String.class) {
                codes.add((String) field.get(null));
            }
        }
        for (CapabilityGapCodes.Code code : CapabilityGapCodes.Code.values()) {
            codes.add(code.code());
        }
        return codes;
    }
}
