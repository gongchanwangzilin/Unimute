package dev.unimute.host.builtin.packs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 合并资源包：**返回新表、不改入参、顺序钉死、结果不可写**。
 *
 * <p><b>四条判据都来自第六轮真实崩溃。</b>上游 {@code discoverAvailable()} 返回的是 {@code ImmutableMap}，
 * 我们直接 {@code putAll} 的后果是 {@code UnsupportedOperationException} 死在 {@code Initializing game}；
 * 而顺序决定优先级（{@code FallbackResourceManager#getResource} 从列表末尾往前取第一个命中），
 * 用不保序的复制等于把「模组盖住原版」悄悄降级成「看运气」。
 *
 * <p>用例测的是 {@link PackMerge}（裸 {@code Map}、不引用任何客户端类型）：合并语义与「包对象是什么类型」
 * 无关，绑在 {@link PackMount} 上时测试运行期缺客户端 jar，调用一次就 {@code NoClassDefFoundError}，
 * 这条判据就只能靠读代码。
 */
class PackMergeTest {

    @Test
    void mergeReturnsANewMapWithUpstreamFirstAndOursLast() {
        Map upstream = readOnly(Map.of("vanilla", "pack:vanilla"));
        Map ours = new LinkedHashMap();
        ours.put("unimute/s5probe", "pack:s5probe");

        Map merged = PackMerge.merge(upstream, ours);

        assertNotSame(upstream, merged, "必须是一张新表：往上游那张 ImmutableMap 里写会当场炸");
        assertEquals(List.copyOf(merged.keySet()), List.of("vanilla", "unimute/s5probe"),
                "顺序必须钉死：原版在前、我们的包在后（靠后者胜）: " + merged.keySet());
        assertEquals("pack:s5probe", merged.get("unimute/s5probe"), "值也要原样带过来: " + merged);
    }

    @Test
    void mergeNeverTouchesTheUpstreamTable() {
        Map upstream = readOnly(Map.of("vanilla", "pack:vanilla"));
        Map ours = Map.of("unimute/s5probe", "pack:s5probe");

        PackMerge.merge(upstream, ours);

        assertEquals(1, upstream.size(), "入参一格都不许变: " + upstream);
        assertThrows(UnsupportedOperationException.class, () -> upstream.put("anything", "x"),
                "上游那张表本来就不可写——这正是我们必须返回新表的原因");
    }

    @Test
    void theResultIsReadOnlySoAFailedWriteShoutsImmediately() {
        Map merged = PackMerge.merge(readOnly(Map.of("vanilla", "pack:vanilla")),
                Map.of("unimute/s5probe", "pack:s5probe"));

        assertThrows(UnsupportedOperationException.class, () -> merged.put("anything", "x"),
                "合并结果也必须不可写：谁再往里写，当场响，而不是等下一轮启动才发现顺序没生效");
    }

    @Test
    void mergingWithNothingOfOursStillReturnsACopy() {
        Map upstream = readOnly(Map.of("vanilla", "pack:vanilla"));

        Map merged = PackMerge.merge(upstream, Map.of());

        assertNotSame(upstream, merged, "没有我们的包时也要返回副本：handler 会把它 setReturnValue 回上游");
        assertTrue(merged.containsKey("vanilla"), "原版包照旧: " + merged.keySet());
    }

    private static Map readOnly(Map source) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(source));
    }
}
