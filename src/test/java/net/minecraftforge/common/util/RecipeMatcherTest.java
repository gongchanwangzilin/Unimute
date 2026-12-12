package net.minecraftforge.common.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import java.util.function.Predicate;

import org.junit.jupiter.api.Test;

/**
 * {@link RecipeMatcher#findMatches} 的四个方向：数量不等、无候选、唯一候选直取、有歧义但可解。
 *
 * <p>期望值只写我按字节码能推出来的形态；「有歧义」那条不钉具体排列（排列由增广路顺序决定，
 * 钉死等于把实现细节当规格），只断言**结果是一个合法的一一对应**。
 */
class RecipeMatcherTest {

    @Test
    void differentSizesYieldNull() {
        assertNull(RecipeMatcher.findMatches(List.of("a", "b"), List.<Predicate<String>>of(value -> true)));
    }

    @Test
    void ingredientWithNoCandidateYieldsNull() {
        assertNull(RecipeMatcher.findMatches(List.of("a", "b"),
                List.<Predicate<String>>of("a"::equals, "zzz"::equals)));
    }

    @Test
    void uniqueCandidatesAreTakenDirectly() {
        int[] match = RecipeMatcher.findMatches(List.of("a", "b", "c"),
                List.<Predicate<String>>of("a"::equals, "b"::equals, "c"::equals));
        assertNotNull(match, "每个谓词都只有一个候选时必须解得出来");
        assertArrayEquals(new int[] {0, 1, 2}, match);
    }

    @Test
    void ambiguousButSolvableYieldsAValidBijection() {
        List<String> inputs = List.of("a", "b");
        List<Predicate<String>> ingredients = List.of(value -> true, "a"::equals);

        int[] match = RecipeMatcher.findMatches(inputs, ingredients);
        assertNotNull(match, "存在合法对应时必须返回结果，不许返回 null");

        boolean[] predicateUsed = new boolean[ingredients.size()];
        int matched = 0;
        for (int input = 0; input < match.length; input++) {
            int predicate = match[input];
            if (predicate < 0) {
                continue;
            }
            assertTrue(predicate < ingredients.size(), "谓词下标越界: " + Arrays.toString(match));
            assertTrue(!predicateUsed[predicate], "同一个谓词被配了两次: " + Arrays.toString(match));
            assertTrue(ingredients.get(predicate).test(inputs.get(input)),
                    "配上的谓词必须真的满足该物品: " + Arrays.toString(match));
            predicateUsed[predicate] = true;
            matched++;
        }
        assertEquals(ingredients.size(), matched, "每个谓词都必须配上一次: " + Arrays.toString(match));
    }
}
