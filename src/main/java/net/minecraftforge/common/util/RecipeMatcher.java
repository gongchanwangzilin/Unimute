package net.minecraftforge.common.util;

import java.util.BitSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Queue;
import java.util.function.Predicate;

/**
 * 配方匹配器（对标 Forge 1.20.1 / 47.4.28 的 {@code net.minecraftforge.common.util.RecipeMatcher}）。
 *
 * <p>给一份「手上的物品」和一份「配方要求的谓词」，求一个一一对应：返回的数组**按物品下标索引**，
 * {@code match[i] = j} 表示第 {@code i} 个物品满足第 {@code j} 个谓词、且未配上时为 {@code -1}
 * （索引方向取自字节码：{@code claim} 里写的是 {@code match[slot] = node}，{@code slot} 是物品位、{@code node} 是谓词）；
 * 求不出就返回 {@code null}——上游语义就是返回 null，不是抛。
 *
 * <p><b>依据</b>：universal jar 的 {@code javap -p -c} 逐条对齐，包括那套位图布局——
 * 一个 {@code (count + 2) * count} 位的 {@code BitSet}，前 {@code count} 位是「这个物品已被占用」，
 * 之后每个谓词占 {@code count} 位、起始于 {@code (i + 2) * count}，再把「谓词 i 已被匹配」记在
 * {@code count + i} 位上。这套布局是上游用来做增广路（Hungarian / Kuhn）的，**换成更好读的结构会改变返回的匹配**，
 * 因此照抄位运算，不重排。
 *
 * <p><b>为什么这里可以真实现</b>：整类只依赖 {@code java.util}，不引用任何原版类型，
 * 也不需要原版补丁——是本栏少数能 100% 落地的类。
 */
public class RecipeMatcher {

    public RecipeMatcher() {
    }

    /**
     * 求一一对应。
     *
     * @return 长度等于物品数的数组，{@code match[i]} 是第 {@code i} 个物品配上的谓词下标（未配上是 {@code -1}）；
     *         任何一步无解都返回 {@code null}
     */
    public static <T> int[] findMatches(List<T> inputs, List<? extends Predicate<T>> ingredients) {
        int count = inputs.size();
        if (count != ingredients.size()) {
            return null;
        }

        int[] match = new int[count];
        for (int i = 0; i < count; i++) {
            match[i] = -1;
        }

        BitSet used = new BitSet((count + 2) * count);
        for (int node = 0; node < count; node++) {
            int candidates = 0;
            int rowStart = (node + 2) * count;
            Predicate<T> ingredient = ingredients.get(node);
            for (int slot = 0; slot < count; slot++) {
                if (used.get(slot)) {
                    continue;
                }
                if (!ingredient.test(inputs.get(slot))) {
                    continue;
                }
                used.set(rowStart + slot);
                candidates++;
            }
            if (candidates == 0) {
                return null;
            }
            if (candidates == 1 && !claim(match, used, node, count)) {
                return null;
            }
        }

        if (used.nextClearBit(0) >= count) {
            return match;
        }
        return backtrack(used, match, 0, count) ? match : null;
    }

    /**
     * 只有一个候选的谓词直接占位，并把由此产生的「只剩一个候选」的谓词继续占位（增广链）。
     *
     * @return 这条链上没有出现「候选被清空」的谓词时为 {@code true}
     */
    private static boolean claim(int[] match, BitSet used, int node, int count) {
        Queue<Integer> queue = new LinkedList<>();
        queue.add(node);
        while (queue.peek() != null) {
            int current = queue.poll();
            int rowStart = (current + 2) * count;
            int slot = used.nextSetBit(rowStart) - rowStart;
            if (slot >= count || slot < 0) {
                throw new IllegalStateException("RecipeMatcher#claim: 谓词 " + current + " 没有可占的槽（slot=" + slot
                        + "）——位图布局被改坏了，上游在此同样抛");
            }
            used.set(slot);
            used.set(count + current);
            match[slot] = current;

            for (int other = 0; other < count; other++) {
                int otherRow = (other + 2) * count;
                if (!used.get(otherRow + slot) || used.get(count + other)) {
                    continue;
                }
                used.clear(otherRow + slot);
                int remaining = 0;
                for (int bit = otherRow; bit < otherRow + count; bit++) {
                    if (used.get(bit)) {
                        remaining++;
                    }
                }
                if (remaining == 0) {
                    return false;
                }
                if (remaining == 1) {
                    queue.add(other);
                }
            }
        }
        return true;
    }

    /**
     * 深度优先的增广路搜索：从第一个未被匹配的谓词开始找一条可增广的路径。
     */
    private static boolean backtrack(BitSet used, int[] match, int index, int count) {
        int slot = used.nextClearBit(count + index) - count;
        if (slot >= count) {
            return true;
        }
        if (slot < 0) {
            throw new IllegalStateException("RecipeMatcher#backtrack: 位图越界（slot=" + slot + "）");
        }

        int rowStart = (slot + 2) * count;
        for (int input = 0; input < count; input++) {
            if (!used.get(rowStart + input) || used.get(input)) {
                continue;
            }
            used.set(input);
            if (backtrack(used, match, slot + 1, count)) {
                match[input] = slot;
                return true;
            }
            used.clear(input);
        }
        return false;
    }
}
