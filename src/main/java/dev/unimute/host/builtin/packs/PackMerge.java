package dev.unimute.host.builtin.packs;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 资源包合并：**只合并两张表，不引用任何客户端类型**。
 *
 * <p><b>为什么它得独立成一个类。</b>这条语义（原版在前、我们的包在后、返回新表、绝不改入参）是第六轮
 * 真实崩溃的正题：上游 `discoverAvailable()` 返回 `ImmutableMap`，我们直接 `putAll` 的后果是
 * {@code UnsupportedOperationException} 死在 {@code Initializing game}。而合并的判据与「包对象是什么类型」
 * 毫无关系——把它写在 {@link PackMount} 里时，因为那个类的方法签名里全是 {@code class_3288}/{@code class_2561}，
 * 用例只要一调用就 {@code NoClassDefFoundError}（测试运行期没有客户端 jar），于是这条判据只能靠读代码。
 *
 * <p>这里入参出参一律是裸 {@code Map}：**合并逻辑因此可被单测**，而 {@link PackMount} 只负责取包与记账。
 */
final class PackMerge {

    private PackMerge() {}

    /**
     * 合并两张表，返回不可变的新表。
     *
     * <p>顺序即优先级：{@code available} 的条目在前、{@code ours} 在后。靠后者胜——
     * {@code FallbackResourceManager#getResource} 从列表末尾往前取第一个命中。
     *
     * <p>用 {@link LinkedHashMap} 而不是 {@code Map.copyOf}：后者不保证遍历顺序，用它会把优先级顺序丢掉。
     *
     * @param available 上游 {@code discoverAvailable()} 的返回值（可能是不可变表，本方法不写它）
     * @param ours      我们自己的包
     * @return 不可变视图；写它会当场抛，而不是等下一轮启动才发现顺序没生效
     */
    static Map merge(Map available, Map ours) {
        Map combined = new LinkedHashMap<>(available);
        combined.putAll(ours);
        return Collections.unmodifiableMap(combined);
    }
}
