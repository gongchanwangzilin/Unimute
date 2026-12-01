package dev.unimute.host;

import dev.unimute.adapt.registry.RegistryKind;
import dev.unimute.failure.CapabilityGapCodes;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Consumer;

/**
 * 注册读回的接线：把「真实注册表」折成 {@link RegistrySnapshotter.View}，再把差集与台账对账。
 *
 * <h2>为什么读回只做对账，不替代台账</h2>
 *
 * <p>台账（{@code RegistryBridge.Landed}）回答「**我们**真的注册成功了几条」；读回回答「注册表里**真的**多了几条」。
 * 后者也能看见绕过我们桥的注册——模组若自己走到原版入口，读回照样看得见。所以把读回当 {@code registered}
 * 会把别人的功劳记在我们账上，两个数必须分开印：
 *
 * <ul>
 *   <li><b>台账有、读回没有</b>：我们记了但表里没有——<b>静默少做</b>，最严重的一档；</li>
 *   <li><b>读回有、台账没有</b>：表里多了但我们的桥没看见这次调用——<b>我们的覆盖面缺陷</b>，不是模组错。</li>
 * </ul>
 *
 * <p>两类归因相反，所以只印 diff 不印两个总数不够：读的人分不出是哪一类。
 *
 * <h2>哪个字段是哪张表：不在这里再写一遍</h2>
 *
 * <p>槽位 → 注册表对象取自 {@link RegistryBridge#vanillaRegistries(ClassLoader)}（按注册表自己登记的键索引），
 * 索引口径因此只有一份。本类只补一个事实：{@code Registry.entrySet()} 的 intermediary 名。
 * {@code class_2378} 上有三个同描述符 {@code ()Ljava/util/Set;} 的方法
 * （{@code method_10235}/{@code method_42021}/{@code method_29722}），**只有 mojmap 能说明哪个是
 * {@code entrySet()}**（`client-mappings-1.20.1.txt`：`entrySet() -> g`），而它是唯一同时给出「键」与「值类」的那个。
 */
final class RegistryReadbackWiring {

    /** {@code Registry.entrySet()}：三份同描述符 Set 方法里唯一给出「键 + 值」的那个（mojmap {@code g}）。 */
    static final String ENTRY_SET = "method_29722";

    private RegistryReadbackWiring() {}

    /**
     * 一张表一个读取入口。每张表的失败由 {@link RegistrySnapshotter} 折成 {@code SnapshotFailed}，不在这里吞。
     */
    static List<RegistrySnapshotter.View> views(ClassLoader loader) {
        Map<String, Object> registries = RegistryBridge.vanillaRegistries(loader);
        List<RegistrySnapshotter.View> views = new ArrayList<>();
        for (RegistryKind kind : RegistryKind.snapshotted()) {
            String registryId = kind.key();
            Object registry = registries.get(registryId);
            if (registry == null) {
                // 键写错或这个版本没有这张表：说清「这一格没有」，别让它变成一个读不出内容的空注册表。
                views.add(new RegistrySnapshotter.View(
                        kind,
                        "BuiltInRegistries[" + registryId + "]",
                        () -> {
                            throw new IllegalStateException("BuiltInRegistries 里没有键 " + registryId
                                    + " 对应的注册表（1.20.1 的注册表名清单里没有它）");
                        }));
                continue;
            }
            views.add(new RegistrySnapshotter.View(
                    kind,
                    "BuiltInRegistries[" + registryId + "]",
                    () -> readRegistry(registryId, registry)));
        }
        return List.copyOf(views);
    }

    /**
     * 拍一张快照；拍不成时把「我们读不出这张表」落成缺口并返回空——**不崩游戏，也不静默当空表**。
     *
     * <p>空表与「读不出」在差集里长得一样（都算「没有新增」），所以读不出必须单独出声：这里落
     * {@code REGISTRY_SLOT_UNSUPPORTED}，detail 点名是哪张表、因为什么。
     */
    static Optional<RegistryReadback.Snapshot> snapshot(ClassLoader loader, Consumer<HostRunner.Gap> gaps) {
        List<RegistrySnapshotter.View> views;
        try {
            views = views(loader);
        } catch (RuntimeException | LinkageError unreadable) {
            // 连内建注册表都枚举不出来（类不在、静态初始化炸了）：同样是视野缺口，照样不崩游戏。
            gaps.accept(refuseReadback(
                    "registry-readback",
                    "BuiltInRegistries",
                    unreadable.getClass().getSimpleName() + ": " + unreadable.getMessage()));
            return Optional.empty();
        }
        // **一张表读不出来只算那一张**：此前一张表失败就抛掉整份快照，于是「两张判定路径一次都没跑过」
        // 而报表看上去一切正常。现在逐张取，失败的当场落一条缺口（点名哪张表、为什么），其余的照旧进快照。
        Map<RegistryKind, Map<String, String>> entries = new LinkedHashMap<>();
        for (RegistrySnapshotter.View view : views) {
            try {
                entries.putAll(RegistrySnapshotter.take(List.of(view)).entries());
            } catch (RegistrySnapshotter.SnapshotFailed unreadable) {
                gaps.accept(refuseReadback(
                        unreadable.kind() == null ? view.kind().key() : unreadable.kind().key(),
                        unreadable.source(),
                        unreadable.getMessage()));
            } catch (RuntimeException | LinkageError unreadable) {
                gaps.accept(refuseReadback(
                        view.kind().key(),
                        view.source(),
                        unreadable.getClass().getSimpleName() + ": " + unreadable.getMessage()));
            }
        }
        if (entries.isEmpty()) {
            // 一张都没读到：这不叫「空快照」，叫「我们什么都没看见」，交给调用方按缺口处理。
            return Optional.empty();
        }
        return Optional.of(new RegistryReadback.Snapshot(entries));
    }

    /**
     * 「这次读回被拒绝，带码」：点名是哪张表、因为什么，并写明这句话**不能**被读成「没有新增」。
     *
     * <p>名字取 {@code refuse*} 不是风格偏好：静态检查只认「抛出」或「交给以 refuse/reportDefect 命名的
     * 汇」这两种提出路，而这里确实是后者——产一条带 {@code REGISTRY_SLOT_UNSUPPORTED} 的记录交给缺口汇，
     * 然后继续加载。它既不是静默降级，也不是我们替玩家取消：缺口会在启动摘要里逐条印出来。
     */
    private static HostRunner.Gap refuseReadback(String slot, String source, String why) {
        return RegistryBridge.gap(
                CapabilityGapCodes.Code.REGISTRY_SLOT_UNSUPPORTED.code(),
                "unimute",
                slot + "|registry-readback",
                source,
                "注册表读不回来（" + why + "）：本次读回缺席，"
                        + "于是「这次没有新增」这句话不成立——那是我们没读到，不是模组没注册");
    }

    /**
     * 台账与读回的对账结果。
     *
     * @param ledgerOnly   台账有、读回没有（静默少做）
     * @param readbackOnly 读回有、台账没有（模组绕过了我们的桥）
     * @param gaps         两类差异折成的带码缺口
     */
    record Reconciliation(
            List<String> ledgerOnly,
            List<String> readbackOnly,
            List<HostRunner.Gap> gaps,
            Map<String, Integer> ledgerOnlyKinds) {

        Reconciliation {
            ledgerOnly = List.copyOf(ledgerOnly);
            readbackOnly = List.copyOf(readbackOnly);
            gaps = List.copyOf(gaps);
            ledgerOnlyKinds = Map.copyOf(ledgerOnlyKinds);
        }

        /** 两个总数与 diff 同一次印出来：只印 diff 的话，读的人分不出是哪一类差异。 */
        String line(int ledgerCount, int readbackCount) {
            String head = "registry-readback registered_ledger=" + ledgerCount
                    + " registered_readback=" + readbackCount
                    + " diff=+" + readbackOnly.size() + "/-" + ledgerOnly.size();
            if (ledgerOnlyKinds.isEmpty()) {
                return head;
            }
            // 一条一行、每次启动只印一次：这些注册**走了我们枚举不了的机制**，不是差异，也不是逐件缺口。
            StringBuilder text = new StringBuilder(head);
            for (Map.Entry<String, Integer> entry : new TreeMap<>(ledgerOnlyKinds).entrySet()) {
                text.append(" ledger-only-kind=").append(entry.getKey())
                        .append(" registrations=").append(entry.getValue())
                        .append("（目标版本没有可枚举的注册表，这些注册只进台账、不参与差集）");
            }
            return text.toString();
        }

        /** 逐条差异，顺序固定（槽位键、标识符）。 */
        List<String> lines() {
            List<String> lines = new ArrayList<>();
            for (String entry : ledgerOnly) {
                lines.add("registry-readback ledger-only " + entry);
            }
            for (String entry : readbackOnly) {
                lines.add("registry-readback readback-only " + entry);
            }
            return List.copyOf(lines);
        }
    }

    /** 台账 ↔ 读回：按「槽位 + 标识符」求交集，两类差异各自带码。 */
    static Reconciliation reconcile(List<RegistryBridge.Landed> ledger, List<HostRegistry.Registration> readback) {
        Map<String, RegistryBridge.Landed> byKey = new LinkedHashMap<>();
        for (RegistryBridge.Landed landed : ledger) {
            byKey.put(landed.registryId() + "|" + landed.identifier(), landed);
        }
        Map<String, HostRegistry.Registration> observed = new LinkedHashMap<>();
        for (HostRegistry.Registration registration : readback) {
            observed.put(registration.kind().key() + "|" + registration.identifier(), registration);
        }

        Set<String> ledgerOnly = new TreeSet<>();
        Set<String> readbackOnly = new TreeSet<>();
        List<HostRunner.Gap> gaps = new ArrayList<>();
        Map<String, Integer> ledgerOnlyKinds = new TreeMap<>();
        for (Map.Entry<String, RegistryBridge.Landed> entry : new TreeMap<>(byKey).entrySet()) {
            if (observed.containsKey(entry.getKey())) {
                continue;
            }
            RegistryBridge.Landed landed = entry.getValue();
            RegistryKind kind = RegistryKind.byKey().get(landed.registryId());
            if (kind != null && kind.backing() == RegistryKind.Backing.LEDGER_ONLY) {
                // 没有可枚举的注册表：这条注册「看得见、读不回」是我们模型的属性，不是这一件制品的问题。
                ledgerOnlyKinds.merge(kind.key(), 1, Integer::sum);
                continue;
            }
            ledgerOnly.add(entry.getKey() + " mod=" + landed.modId());
            gaps.add(RegistryBridge.gap(
                    CapabilityGapCodes.Code.REGISTRY_SLOT_UNSUPPORTED.code(),
                    landed.modId(),
                    entry.getKey(),
                    landed.identifier(),
                    "台账记了这条注册但注册表里没有它：我们做了却没落地（静默少做），不是模组的问题"));
        }
        for (Map.Entry<String, HostRegistry.Registration> entry : new TreeMap<>(observed).entrySet()) {
            if (byKey.containsKey(entry.getKey())) {
                continue;
            }
            HostRegistry.Registration registration = entry.getValue();
            readbackOnly.add(entry.getKey());
            gaps.add(RegistryBridge.gap(
                    CapabilityGapCodes.Code.REGISTRY_UNMAPPED.code(),
                    registration.modId(),
                    entry.getKey(),
                    registration.identifier(),
                    "注册表里多出这条注册，但我们的桥没看见这次调用：覆盖面缺口（我们的债），不是模组写错"));
        }
        return new Reconciliation(List.copyOf(ledgerOnly), List.copyOf(readbackOnly), gaps, ledgerOnlyKinds);
    }

    /** 读一张表：{@code entrySet()} → 「标识符 → 值类简单名」。 */
    private static Map<String, String> readRegistry(String registryId, Object registry) {
        if (registry == null) {
            throw new IllegalStateException(
                    "宿主里没有键为 " + registryId + " 的原版注册表：这张表的读回无从谈起");
        }
        try {
            Method entrySet = registry.getClass().getMethod(ENTRY_SET);
            Object observed = entrySet.invoke(registry);
            if (!(observed instanceof Set<?> entries)) {
                throw new IllegalStateException(
                        registryId + " 的 " + ENTRY_SET + " 没有返回集合: "
                                + (observed == null ? "null" : observed.getClass().getName()));
            }
            Map<String, String> table = new TreeMap<>();
            for (Object element : entries) {
                if (!(element instanceof Map.Entry<?, ?> entry) || entry.getKey() == null
                        || entry.getValue() == null) {
                    throw new IllegalStateException(registryId + " 里出现了非键值条目: " + element);
                }
                // 条目的键是 ResourceKey：它自己的 location() 给出 minecraft:stone 这种标识符。
                Method location = entry.getKey().getClass().getMethod(RegistryBridge.KEY_LOCATION_METHOD);
                Object identifier = location.invoke(entry.getKey());
                if (identifier == null) {
                    throw new IllegalStateException(registryId + " 里有条目的键给不出标识符: " + entry.getKey());
                }
                table.put(identifier.toString(), entry.getValue().getClass().getSimpleName());
            }
            return table;
        } catch (NoSuchMethodException | InvocationTargetException | IllegalAccessException
                | LinkageError | RuntimeException unreadable) {
            // 统一折成一句可归因的话；上层包成 SnapshotFailed（视野缺口），差集因此不会把它读成「没有新增」。
            throw new IllegalStateException(
                    "读 " + registryId + " 失败: " + unreadable.getClass().getSimpleName() + ": "
                            + unreadable.getMessage(),
                    unreadable);
        }
    }
}
