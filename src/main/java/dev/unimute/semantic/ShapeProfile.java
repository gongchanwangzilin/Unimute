package dev.unimute.semantic;

import dev.unimute.ir.semantic.RegistrationIntent;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 一条「注册形状」：某个能力在某一族某一版上**长什么样**。纯数据，从 {@code semantic/shape/<版本>/<族>.json} 读。
 *
 * <p>它存在的理由只有一个：意图（{@link RegistrationIntent}）说"要什么"，形状说"在第几个实参、从哪几处拼"，
 * 适配器把两者接起来。把形状写进代码就会出现「加一个版本改一处 if」，写在数据里就只是加一份 JSON。
 *
 * <p>两档形态，由 {@link #carrier()} 是否为空区分：
 * <ul>
 *   <li><b>一次调用</b>（Fabric 的 {@code Registry.register(registry, id, value)}）：id 是现成实参，
 *       {@code idFrom} 里是 {@link RegistrationIntent.Slot#ID}；</li>
 *   <li><b>载体 + 注册点</b>（Forge 的 {@code DeferredRegister.create(...)} 与 {@code register(...)}）：
 *       namespace 在创建点上、path 在注册点上，中间隔着一个字段载体，
 *       {@code idFrom} 是 {@code [NAMESPACE, PATH]}——**这一档就是"映射表做不成"的实证**。</li>
 * </ul>
 *
 * @param registryConstants 注册表常量表达式（{@code owner.field}）→ 规范化注册表键。它是数据而不是白名单枚举：
 *                          枚举每加一个槽位就要改代码，而这件事实每版都不一样
 * @param valueClasses      注册值类型（内部名或简单名）→ **我们的**规范值类名。Fabric 制品的字节码写
 *                          {@code net/minecraft/class_2248}，Forge 制品写 {@code net/minecraft/world/level/block/Block}，
 *                          而宿主认的是 {@code Block}——这层投影必须落在数据里，写进代码就是按版本分支
 * @param shapes            本能力在本族本版上的全部形状，按创建顺序；同一个注册表可以有多条（不同 API 代）
 */
public record ShapeProfile(
        int formatVersion,
        String family,
        String minecraftVersion,
        String provenance,
        Map<String, String> registryConstants,
        Map<String, String> valueClasses,
        List<RegistrationShape> shapes) {

    /** 认识的档案格式；变了消费方必须显式认识，不许静默按旧格式读。 */
    public static final int FORMAT_VERSION = 1;

    public ShapeProfile {
        if (formatVersion != FORMAT_VERSION) {
            throw new IllegalArgumentException(
                    "形状档案 formatVersion 必须是 " + FORMAT_VERSION + "，读到 " + formatVersion);
        }
        requireText(family, "profile.family");
        requireText(minecraftVersion, "profile.minecraftVersion");
        requireText(provenance, "profile.provenance");
        registryConstants = Map.copyOf(Objects.requireNonNull(registryConstants, "profile.registryConstants"));
        valueClasses = Map.copyOf(Objects.requireNonNull(valueClasses, "profile.valueClasses"));
        shapes = List.copyOf(Objects.requireNonNull(shapes, "profile.shapes"));
        if (valueClasses.isEmpty()) {
            throw new IllegalArgumentException(
                    "形状档案 " + family + "/" + minecraftVersion + " 没有 valueClasses：值类投影写不进去，注册值类就永远解析不出");
        }
        if (shapes.isEmpty()) {
            throw new IllegalArgumentException("形状档案 " + family + "/" + minecraftVersion + " 没有 shapes");
        }
    }

    /** 注册表常量表达式（{@code owner.field}）→ 规范化键；不认识的常量返回空，由调用方记缺口。 */
    public Optional<String> registryKeyOf(String owner, String field) {
        return Optional.ofNullable(registryConstants.get(owner + "." + field));
    }

    /**
     * 注册值类型（内部名 {@code net/minecraft/class_2248} 或简单名 {@code Block}）→ 我们的规范值类名。
     *
     * <p>两套写法都要认：Fabric 制品写间质名、Forge 制品写 mojmap 名，同一个值类在字节码里长得不一样。
     * 认不出来返回空——那是我们的投影表缺一层，必须记缺口，不许拿内部名原样当值类名交上去。
     */
    public Optional<String> valueClassName(String internalOrSimpleName) {
        String mapped = valueClasses.get(internalOrSimpleName);
        if (mapped == null) {
            int slash = internalOrSimpleName.lastIndexOf('/');
            mapped = valueClasses.get(slash < 0 ? internalOrSimpleName : internalOrSimpleName.substring(slash + 1));
        }
        return Optional.ofNullable(mapped);
    }

    private static void requireText(String value, String field) {
        Objects.requireNonNull(value, field);
        if (value.isBlank()) {
            throw new IllegalArgumentException("形状档案必填字段不得为空: " + field);
        }
    }

    /**
     * 一条形状：入口在哪、实参哪几个槽、id 怎么拼、落在我们的哪个相位。
     *
     * @param registryKey 目标注册表的规范化键
     * @param carrier     创建载体实例的那一次调用（一次调用形态下为 null）
     * @param entry       真正交出一个注册项的那一次调用
     * @param idFrom      id 由哪几个槽位合成；只含 {@code ID} 表示现成实参，含
     *                    {@code NAMESPACE}+{@code PATH} 表示跨调用点合成
     * @param phase       落地相位（我们的相位名，不是上游事件名）
     */
    public record RegistrationShape(
            String registryKey,
            CallSite carrier,
            CallSite entry,
            List<RegistrationIntent.Slot> idFrom,
            Phase phase) {

        public RegistrationShape {
            requireText(registryKey, "shape.registryKey");
            Objects.requireNonNull(entry, "shape.entry");
            Objects.requireNonNull(phase, "shape.phase");
            idFrom = List.copyOf(Objects.requireNonNull(idFrom, "shape.idFrom"));
            if (idFrom.isEmpty()) {
                throw new IllegalArgumentException("shape.idFrom 不得为空：" + registryKey);
            }
            boolean direct = idFrom.contains(RegistrationIntent.Slot.ID);
            boolean synthesized = idFrom.contains(RegistrationIntent.Slot.NAMESPACE)
                    && idFrom.contains(RegistrationIntent.Slot.PATH);
            if (direct == synthesized) {
                throw new IllegalArgumentException(
                        "shape.idFrom 要么是 [ID]，要么是含 NAMESPACE+PATH 的合成规则，读到 " + idFrom);
            }
            if (synthesized && carrier == null) {
                throw new IllegalArgumentException(
                        "合成 id 必须有载体：namespace 在创建点上，没有 carrier 就无从合成（" + registryKey + "）");
            }
            for (RegistrationIntent.Slot slot : idFrom) {
                boolean onEntry = entry.slots().containsKey(slot);
                boolean onCarrier = carrier != null && carrier.slots().containsKey(slot);
                if (!onEntry && !onCarrier) {
                    throw new IllegalArgumentException(
                            "shape.idFrom 里的槽位 " + slot + " 在 entry/carrier 上都没绑定：" + registryKey);
                }
            }
        }
    }

    /** 我们的落地相位。名字是我们自己的，与上游事件名无关——上游叫什么由形状的 {@code entry} 决定。 */
    public enum Phase {
        /** 注册表填充阶段：注册项必须在进入世界之前就在表里。 */
        REGISTER;

        public static Phase parse(String text) {
            for (Phase phase : values()) {
                if (phase.name().equals(text)) {
                    return phase;
                }
            }
            throw new IllegalArgumentException("未知相位 " + text + "，只认 " + List.of(values()));
        }
    }

    /**
     * 一个调用点：谁的哪个成员，实参各自是哪一槽。
     *
     * <p>{@code descriptor} 支持尾部的 {@code *}：只断言**参数**那一半，返回类型写 {@code *}。
     * 这不是偷懒——返回类型在版本间变（{@code RegistryObject} / {@code BlockEntry} / 裸 {@code T}），
     * 而我们只消费它的语义；断言一个我们从不读的位置，只会在无关的版本变动上误拒。
     * 参数那一半不许通配：参数变了，槽位含义就变了。
     */
    public record CallSite(String owner, String name, String descriptor, Map<RegistrationIntent.Slot, Integer> slots) {

        public CallSite {
            requireText(owner, "call.owner");
            requireText(name, "call.name");
            requireText(descriptor, "call.descriptor");
            if (!descriptor.startsWith("(")) {
                throw new IllegalArgumentException("call.descriptor 必须以 '(' 开头: " + descriptor);
            }
            slots = Map.copyOf(Objects.requireNonNull(slots, "call.slots"));
            if (slots.isEmpty()) {
                throw new IllegalArgumentException("call.slots 不得为空: " + owner + "#" + name);
            }
            for (Map.Entry<RegistrationIntent.Slot, Integer> entry : slots.entrySet()) {
                if (entry.getValue() < 0) {
                    throw new IllegalArgumentException("call.slots 的实参下标不得为负: " + entry);
                }
            }
        }

        /** 描述符是否与本次调用的描述符匹配（只比参数，返回位置可写 {@code *}）。 */
        public boolean matches(String actualDescriptor) {
            if (descriptor.endsWith("*")) {
                return actualDescriptor.startsWith(descriptor.substring(0, descriptor.length() - 1));
            }
            return descriptor.equals(actualDescriptor);
        }

        /** 槽位 → 实参下标，按槽位声明顺序（稳定遍历用）。 */
        public Map<RegistrationIntent.Slot, Integer> orderedSlots() {
            Map<RegistrationIntent.Slot, Integer> ordered = new LinkedHashMap<>();
            for (RegistrationIntent.Slot slot : RegistrationIntent.Slot.values()) {
                Integer index = slots.get(slot);
                if (index != null) {
                    ordered.put(slot, index);
                }
            }
            return ordered;
        }
    }

    private static void requireText(String value, String field) {
        Objects.requireNonNull(value, field);
        if (value.isBlank()) {
            throw new IllegalArgumentException("形状必填字段不得为空: " + field);
        }
    }
}
