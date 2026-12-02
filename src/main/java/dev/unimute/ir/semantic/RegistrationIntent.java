package dev.unimute.ir.semantic;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * 一条「注册意图」：**只说模组要什么，不说它长什么样**。
 *
 * <p>这是语义层的上半端。它不允许出现加载器名、MC 版本名、上游类名，也不允许出现
 * 「第几个实参」这类调用形态信息——那是形状的事（{@code semantic/**} 里的数据）。
 * 意图能被表达，说明这个能力跨加载器是同一件事；表达不了，就是缺口，不是"再写一个适配器"。
 *
 * <p>为什么一条意图带 {@link Binding} 列表而不是一个光秃秃的 identifier：
 * id 在 Forge 侧根本不在任何一个实参里（namespace 在 {@code DeferredRegister.create} 的第 2 参、
 * path 在 {@code register} 的第 1 参，跨两个调用点经字段载体拼出来）。写成一个字符串就等于抹掉
 * "它从哪儿来"；而"从哪儿来"是审计唯一的抓手，也是运行期算出的值时唯一能区分
 * 「不可静态证明」与「这条注册丢了」的东西。
 *
 * <p>构造期强制三条不变式，违反即抛（不让错误写法落到下游）：
 * <ol>
 *   <li>{@code identifier} 是规范化的 {@code namespace:path}；</li>
 *   <li>如果存在 {@link Slot#ID} 绑定，它的值必须**逐字等于** {@code identifier}；</li>
 *   <li>如果 id 是合成的，{@link Slot#NAMESPACE} 与 {@link Slot#PATH} 必须都在，且
 *       {@code namespace + ":" + path} 必须等于 {@code identifier}——合成规则与结论不许各说一套。</li>
 * </ol>
 */
public record RegistrationIntent(
        String registryKey,
        String identifier,
        String valueClass,
        String phase,
        List<Binding> bindings,
        String sourceRef) {

    /** 规范化注册表键（{@code minecraft:block}），与加载器无关。 */
    private static final Pattern REGISTRY_KEY = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");
    private static final Pattern IDENTIFIER = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");

    public RegistrationIntent {
        requireText(registryKey, "intent.registryKey");
        requireText(identifier, "intent.identifier");
        requireText(valueClass, "intent.valueClass");
        requireText(phase, "intent.phase");
        requireText(sourceRef, "intent.sourceRef");
        if (!REGISTRY_KEY.matcher(registryKey).matches()) {
            throw new IllegalArgumentException("intent.registryKey 必须是 namespace:path: " + registryKey);
        }
        if (!IDENTIFIER.matcher(identifier).matches()) {
            throw new IllegalArgumentException("intent.identifier 必须是小写 namespace:path: " + identifier);
        }
        bindings = sorted(bindings);
        Slot.Binding id = binding(bindings, Slot.ID);
        if (id != null && !id.value().equals(identifier)) {
            throw new IllegalArgumentException(
                    "intent.identifier 与 ID 绑定不一致：identifier=" + identifier + " binding=" + id.value());
        }
        Slot.Binding namespace = binding(bindings, Slot.NAMESPACE);
        Slot.Binding path = binding(bindings, Slot.PATH);
        if (id == null) {
            if (namespace == null || path == null) {
                throw new IllegalArgumentException(
                        "合成 id 必须同时给出 NAMESPACE 与 PATH 绑定：" + identifier + " bindings=" + bindings);
            }
            String composed = namespace.value() + ":" + path.value();
            if (!composed.equals(identifier)) {
                throw new IllegalArgumentException(
                        "合成规则与结论不一致：合成=" + composed + " identifier=" + identifier);
            }
        }
    }

    /** 某个槽位的绑定，没有则 null。 */
    public Slot.Binding binding(Slot slot) {
        return binding(bindings, slot);
    }

    /** 这条意图的 id 是否为**合成**而来（跨调用点），而不是现成实参。 */
    public boolean synthesizedId() {
        return binding(Slot.ID) == null;
    }

    private static Slot.Binding binding(List<Binding> bindings, Slot slot) {
        for (Binding binding : bindings) {
            if (binding.slot() == slot) {
                return binding;
            }
        }
        return null;
    }

    /** 按槽位声明顺序去重排序：同一份输入换个栈序（或换个类文件顺序）产出同一份字节。 */
    private static List<Binding> sorted(List<Binding> bindings) {
        Objects.requireNonNull(bindings, "intent.bindings");
        LinkedHashSet<Binding> unique = new LinkedHashSet<>();
        for (Binding binding : bindings) {
            unique.add(Objects.requireNonNull(binding, "intent.bindings[]"));
        }
        List<Binding> ordered = new ArrayList<>(unique);
        ordered.sort(Comparator.comparing((Binding b) -> b.slot().ordinal()).thenComparing(Binding::value));
        return List.copyOf(ordered);
    }

    private static void requireText(String value, String field) {
        Objects.requireNonNull(value, field);
        if (value.isBlank()) {
            throw new IllegalArgumentException("语义意图必填字段不得为空: " + field);
        }
    }

    /** 值的来源：它凭什么可信。 */
    public enum Provenance {
        /** 调用点上的字面量常量。 */
        LITERAL,
        /** 经静态常量字段解析出来的常量（{@code MODID} 这类 {@code static final String}）。 */
        CONSTANT_FIELD,
        /** **跨调用点合成**：namespace 来自创建点、path 来自注册点，经同一个载体实例拼出来。 */
        SYNTHESIZED
    }

    /** 意图里可以被绑定的槽位。槽位名与加载器无关，形状数据（JSON）负责把实参映射到这些槽位上。 */
    public enum Slot {
        /** 目标注册表的身份（已规范化成 {@code minecraft:block}）。 */
        REGISTRY,
        /** 名字空间，例如 {@code createmod}。 */
        NAMESPACE,
        /** 路径部分，例如 {@code zinc_block}。 */
        PATH,
        /** 完整的 {@code namespace:path}，现成实参就是它时使用。 */
        ID,
        /** 注册值本身（内联构造）。 */
        VALUE,
        /** 值的工厂载体（{@code Supplier} / {@code Function} / 方法引用）。 */
        FACTORY
    }

    /**
     * 一条槽位绑定。
     *
     * @param slot       槽位
     * @param value      绑定到的值（规范化的字符串形态）
     * @param provenance 这个值凭什么可信
     * @param site       它在字节码里的位置（{@code 内部名:偏移}），用于审计与复现
     */
    public record Binding(Slot slot, String value, Provenance provenance, String site) {
        public Binding {
            Objects.requireNonNull(slot, "binding.slot");
            requireText(value, "binding.value");
            Objects.requireNonNull(provenance, "binding.provenance");
            requireText(site, "binding.site");
        }
    }
}
