package dev.unimute.host;

import dev.unimute.adapt.registry.RegistryKind;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * 注册读回：入口点跑完之后，从真实注册表里取「这一次新增了什么」，逐条落成 {@link HostRegistry.Registration}。
 *
 * <h2>为什么只能读回，不能静态扫</h2>
 *
 * <p>`RegistrySiteScanner.Site` 只有 {@code (kind, shape, sourceRef)}，拿不到 {@code identifier} 与
 * {@code registryKey}——类文件里那两样多数是运行期算出来的。而 {@code RegistryCall} 的构造器要求四样齐全，
 * identifier 还必须匹配 {@code namespace:path} 小写形态。**静态扫描要填满那个构造器，唯一写法是编造标识符。**
 * 所以注册事实的来源只能是运行期：把入口点执行前后的注册表各拍一张快照，取差集。
 *
 * <h2>归因</h2>
 *
 * <p>新增条目的 {@code modId} 取标识符的命名空间（{@code example:foo} → {@code example}）。这是**推定**，
 * 不是证明：模组可以替别的命名空间注册。要证到「谁注册的」，得在注册调用点上插桩（注入层的事）。
 * 所以这里的归因只用于分组与摘要，不用于定责；定责仍看 binder 的冲突判定。
 *
 * <h2>为什么这个类不碰 MC 类型</h2>
 *
 * <p>快照由调用方给（真实路径上是从 {@code class_2378} 的各个注册表枚举出来的），本类只做差集。
 * 这样它能在不起游戏的情况下被用例验——差集逻辑弄错，运行期看到的每个数字都是错的，
 * 而那种错在真启动日志里长得完全正常。
 */
public final class RegistryReadback {

    private RegistryReadback() {
    }

    /**
     * 一张注册表快照：槽位 → (标识符 → 值类型简单名)。
     *
     * <p>值类型进快照是必须的：同一个 identifier 被换成另一个类注册，在「只看 identifier」的层面上
     * 看不出任何变化，而那正是最该被抓到的一种。
     */
    public record Snapshot(Map<RegistryKind, Map<String, String>> entries) {

        public Snapshot {
            Map<RegistryKind, Map<String, String>> copy = new LinkedHashMap<>();
            for (Map.Entry<RegistryKind, Map<String, String>> slot : entries.entrySet()) {
                copy.put(Objects.requireNonNull(slot.getKey(), "snapshot.kind"),
                        new TreeMap<>(Objects.requireNonNull(slot.getValue(), "snapshot.slot")));
            }
            entries = copy;
        }

        /** 空快照：入口点还没跑时的那一张。 */
        public static Snapshot empty() {
            return new Snapshot(Map.of());
        }

        int size() {
            int total = 0;
            for (Map<String, String> slot : entries.values()) {
                total += slot.size();
            }
            return total;
        }
    }

    /**
     * {@code after} 相对 {@code before} 新增的注册项，按槽位键与标识符排序（确定性）。
     *
     * <p>三种结局都要能分出来：新增、被替换（同 id 换了类）、删除。删除**不产生**注册条目——
     * 但它也不该被静默吞掉，所以返回结构里单列一栏，由调用方决定是打印还是当缺口。
     *
     * @param before 入口点执行前
     * @param after  入口点执行后
     */
    public static Diff diff(Snapshot before, Snapshot after) {
        Objects.requireNonNull(before, "before");
        Objects.requireNonNull(after, "after");
        List<HostRegistry.Registration> added = new ArrayList<>();
        List<String> replaced = new ArrayList<>();
        List<String> removed = new ArrayList<>();
        for (Map.Entry<RegistryKind, Map<String, String>> slot : new TreeMap<>(after.entries).entrySet()) {
            RegistryKind kind = slot.getKey();
            Map<String, String> previous = before.entries.getOrDefault(kind, Map.of());
            for (Map.Entry<String, String> entry : slot.getValue().entrySet()) {
                String identifier = entry.getKey();
                String valueClass = entry.getValue();
                String wasClass = previous.get(identifier);
                if (wasClass == null) {
                    added.add(new HostRegistry.Registration(
                            kind, identifier, valueClass, namespaceOf(identifier)));
                    continue;
                }
                if (!wasClass.equals(valueClass)) {
                    replaced.add(kind.key() + "|" + identifier + " " + wasClass + " -> " + valueClass);
                }
            }
        }
        for (Map.Entry<RegistryKind, Map<String, String>> slot : new TreeMap<>(before.entries).entrySet()) {
            Map<String, String> now = after.entries.getOrDefault(slot.getKey(), Map.of());
            for (String identifier : slot.getValue().keySet()) {
                if (!now.containsKey(identifier)) {
                    removed.add(slot.getKey().key() + "|" + identifier);
                }
            }
        }
        added.sort(java.util.Comparator.comparing((HostRegistry.Registration registration) -> registration.kind().key())
                .thenComparing(HostRegistry.Registration::identifier));
        return new Diff(List.copyOf(added), List.copyOf(replaced), List.copyOf(removed));
    }

    /**
     * 一次差集的全部结局：新增的注册项、同 id 换了类的、消失的。
     *
     * <p>三种分开是因为它们要走的处置完全不同：新增落表；换类要报（那是「同一个 id 两个值类型」，
     * 玩家看到的行为会变而日志里什么都没有）；消失不落表但要留痕。
     */
    public record Diff(List<HostRegistry.Registration> added, List<String> replaced, List<String> removed) {

        public Diff {
            added = List.copyOf(added);
            replaced = List.copyOf(replaced);
            removed = List.copyOf(removed);
        }
    }

    /** 标识符的命名空间；没有冒号时返回空串——**不猜**，由调用方当缺口处理。 */
    static String namespaceOf(String identifier) {
        int colon = identifier.indexOf(':');
        return colon > 0 ? identifier.substring(0, colon) : "";
    }
}
