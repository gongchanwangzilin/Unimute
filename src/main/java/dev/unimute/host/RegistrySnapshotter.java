package dev.unimute.host;

import dev.unimute.adapt.registry.RegistryKind;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Supplier;

/**
 * 给真实注册表拍快照：把一张张「槽位 → (标识符 → 值类型)」读出来，交给 {@link RegistryReadback} 做差集。
 *
 * <h2>为什么不直接依赖 {@code class_2378}</h2>
 *
 * <p>本类**不引用任何游戏类型**：一张表由一个 {@link View} 描述（槽位 + 读取入口），真实路径上那个读取入口
 * 由宿主在游戏加载器里用反射造出来。这样「拍快照」这件事能在不起游戏的情况下被用例验——快照错一位，
 * 差集就整片错，而那种错在真启动日志里长得完全正常。
 *
 * <h2>两种失败不许混</h2>
 *
 * <ul>
 *   <li><b>同一槽位有两个来源</b>：那是我们自己装配错了（两张表都自称是 {@code minecraft:item}），
 *       直接抛——不合并、不先到者胜，合并出来的快照没法解释；</li>
 *   <li><b>某张表读不出来</b>：那是**我们的视野缺口**，抛 {@link SnapshotFailed} 并点名是哪张表，
 *       绝不静默跳过——跳过的后果是把「我们没读到」变成「这次没有新增」，而差集本身不会说话。</li>
 * </ul>
 */
public final class RegistrySnapshotter {

    private RegistrySnapshotter() {
    }

    /**
     * 一张注册表的读取入口。
     *
     * @param kind    槽位
     * @param source  这张表从哪儿来（人话，进失败记录与摘要）
     * @param entries 读取入口：返回「标识符 → 值类型简单名」；每次调用都重新读，不许缓存上一次的结果
     */
    public record View(RegistryKind kind, String source, Supplier<Map<String, String>> entries) {

        public View {
            Objects.requireNonNull(kind, "view.kind");
            Objects.requireNonNull(entries, "view.entries");
            if (source == null || source.isBlank()) {
                throw new IllegalArgumentException("view.source 不能为空白：失败时要能说出是哪张表");
            }
        }
    }

    /** 拍一张快照。同一槽位出现两次即抛；任何一张表读不出来即抛，不静默跳过。 */
    public static RegistryReadback.Snapshot take(List<View> views) {
        Objects.requireNonNull(views, "views");
        Map<RegistryKind, Map<String, String>> collected = new LinkedHashMap<>();
        for (View view : views) {
            if (collected.containsKey(view.kind())) {
                throw new IllegalStateException(
                        "槽位 " + view.kind().key() + " 有两个来源（含 " + view.source() + "）："
                                + "一张表只许一个读取入口，合并出来的快照没法解释");
            }
            Map<String, String> entries;
            try {
                entries = view.entries().get();
            } catch (RuntimeException | LinkageError unreadable) {
                throw new SnapshotFailed(view.kind(), view.source(),
                        "注册表 " + view.kind().key() + " 读不出来（" + view.source() + "）: " + unreadable,
                        unreadable);
            }
            collected.put(view.kind(), new TreeMap<>(entries));
        }
        return new RegistryReadback.Snapshot(collected);
    }

    /**
     * 一张表读不出来。**它是我们的视野缺口，不是「这次没有新增」**——差集本身不会说话，所以这一步必须响。
     */
    public static final class SnapshotFailed extends IllegalStateException {

        private final transient RegistryKind kind;
        private final String source;

        SnapshotFailed(RegistryKind kind, String source, String message, Throwable cause) {
            super(message, cause);
            this.kind = kind;
            this.source = source;
        }

        /** 读不出来的那张表。 */
        public RegistryKind kind() {
            return kind;
        }

        /** 那张表的来源说明。 */
        public String source() {
            return source;
        }
    }
}
