package dev.unimute.host.builtin.packs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.host.builtin.PackRepositoryHook;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 合并包**不许改上游那张表**，而且**必须回写**合并结果。
 *
 * <p><b>两条都是第六轮真实启动的现场。</b>上游 {@code discoverAvailable()} 返回的是 {@code ImmutableMap}，
 * 我们直接 {@code putAll} 的后果是 {@code UnsupportedOperationException} 死在 {@code Initializing game}
 * ——游戏连主循环都没到。而即使那张表可写，改完也回不到上游：调用方读的是这个方法的返回值，
 * 不是我们手里那张表。所以正确的形制是「收一张表、返回一张新表」，handler 里再 {@code setReturnValue}。
 *
 * <p>夹具用 {@code null} 值占位：这些用例验的是**表的身份与可写性**，不构造真实包对象
 * （{@code class_3288} 只有运行期客户端 jar 里有）。
 */
class PackMergeDoesNotMutateUpstreamTest {

    @Test
    void mergeReturnsANewMapAndLeavesTheUpstreamOneUntouched() {
        Map upstream = readOnlyVanilla();
        Map ours = new LinkedHashMap();
        ours.put("unimute/s5probe", null);

        Map merged = PackMount.merge(upstream, ours);

        assertNotSame(upstream, merged, "必须是一张新表：往上游那张 ImmutableMap 里写会当场炸");
        assertTrue(merged.containsKey("vanilla"), "原版包必须还在: " + merged.keySet());
        assertTrue(merged.containsKey("unimute/s5probe"), "我们的包必须在: " + merged.keySet());
        assertEquals(List.copyOf(merged.keySet()), List.of("vanilla", "unimute/s5probe"),
                "顺序必须钉死：原版在前、我们的包在后（FallbackResourceManager 从末尾往前取，靠后者胜）");
        assertEquals(1, upstream.size(), "入参一格都不许变: " + upstream);
        assertThrows(UnsupportedOperationException.class, () -> upstream.put("anything", null),
                "上游那张表本来就不可写——这正是我们必须返回新表的原因");
        assertThrows(UnsupportedOperationException.class, () -> merged.put("anything", null),
                "合并结果也交成不可变视图：谁再往里写，当场响，而不是等下一轮启动才发现顺序没生效");
    }

    @Test
    void theHandlerWritesTheMergedMapBackIntoCancellation() {
        Map upstream = readOnlyVanilla();
        Recording callback = new Recording(upstream);

        new PackRepositoryHook().unimuteMergePacks(callback);

        assertEquals(1, callback.sets,
                "handler 必须 setReturnValue 恰好一次：不回写等于没做，上游用的还是它自己那张表");
        assertNotSame(upstream, callback.getReturnValue(),
                "回写的必须是合并后的新表，不是上游那张: " + callback.getReturnValue());
        assertTrue(callback.getReturnValue().containsKey("vanilla"),
                "回写的表里原版包还在: " + callback.getReturnValue());
    }

    @Test
    void aNullReturnValueRecordsTheGapAndSetsNothing() {
        Recording callback = new Recording(null);

        String printed = captureOut(() -> new PackRepositoryHook().unimuteMergePacks(callback));

        assertEquals(0, callback.sets,
                "拿不到原返回值时不许 set：写一张我们编的表会把「我们没拿到」变成「上游没有包」");
        assertNull(callback.getReturnValue(), "没 set 过，返回值仍然是 null");
        assertTrue(printed.contains("pack-stack merged=0"),
                "这条事实必须留在日志里，不能静默: " + printed);
        assertTrue(printed.contains("与上游实现无关"),
                "归因必须写清是我们这一侧的缺口: " + printed);
    }

    private static Map readOnlyVanilla() {
        Map mutable = new LinkedHashMap<>();
        mutable.put("vanilla", null);
        return Collections.unmodifiableMap(mutable);
    }

    private static String captureOut(Runnable action) {
        PrintStream original = System.out;
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (PrintStream capture = new PrintStream(buffer, true, StandardCharsets.UTF_8)) {
            System.setOut(capture);
            action.run();
        } finally {
            System.setOut(original);
        }
        return buffer.toString(StandardCharsets.UTF_8);
    }

    /** 记一次 {@code setReturnValue}：断「回写了没有」比断字符串可靠。 */
    private static final class Recording extends CallbackInfoReturnable<Map> {

        private int sets;

        Recording(Map initial) {
            super("unimuteMergePacks", true, initial);
        }

        @Override
        public void setReturnValue(Map value) {
            sets++;
            super.setReturnValue(value);
        }
    }
}
