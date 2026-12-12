package dev.unimute.host;

import dev.unimute.failure.HostCodes;
import dev.unimute.adapt.registry.RegistryKind;
import dev.unimute.failure.CapabilityGapCodes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * 宿主的注册表：物品 / 方块 / 实体三张表，模组代码或适配层把注册真的落在这里。
 *
 * <p>与静态扫描器的分工：扫描器回答「模组声明了什么」，本类回答「宿主里到底有没有」。一条注册只有
 * 走完 {@link #register} 并出现在 {@link #snapshot()} 里，才算「注册得到」；解析出来的清单本身不算。
 *
 * <p>重复注册不在这里定责：{@link Result.Duplicate} 只陈述「这个槽位已经被谁占了」。跨模组重复是冲突、
 * 同模组重复是模组缺陷，两种归因需要不同形态的证据（最小碰撞见证 / 制品内部定位），由持有全部声明的
 * 适配层判定——注册表不猜。
 *
 * <p>快照排序键固定为 (注册表键, 标识符)，与插入顺序和线程调度无关。
 */
public final class HostRegistry {

    private static final Pattern IDENTIFIER = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");
    /** Minecraft 自己的命名空间：模组不得往里注册，否则会与宿主自带内容静默撞名。 */
    private static final String RESERVED_NAMESPACE = "minecraft";

    private final TreeMap<String, Registration> bySlotKey = new TreeMap<>();

    /** 一条已落表的注册：谁注册的、注册到哪张表、标识符与注册值类型。 */
    public record Registration(RegistryKind kind, String identifier, String valueClass, String modId) {

        public Registration {
            Objects.requireNonNull(kind, "registration.kind");
            requireText(identifier, "registration.identifier");
            requireText(valueClass, "registration.valueClass");
            requireText(modId, "registration.modId");
        }

        /** 排序与查表用的一次性键：{@code minecraft:item|ns:path}。 */
        public String slotKey() {
            return kind.key() + "|" + identifier;
        }
    }

    /** 一次注册的结论：落表、撞名（谁先占的）、或被具体码拒绝。 */
    public sealed interface Result {
        record Registered(Registration registration) implements Result {}

        /** 槽位已被占用。{@code existing} 是先前那一条，调用方据此判同模组重复还是跨模组冲突。 */
        record Duplicate(Registration existing) implements Result {}

        record Rejected(HostFailure failure) implements Result {}
    }

    /**
     * 注册一条。
     *
     * @param kind      注册表种类（白名单外没有对应的种类，因此不可能走到这里）
     * @param identifier 规范化的 {@code namespace:path}
     * @param valueClass 注册值类的简单名；必须在该注册表的值类白名单内
     */
    public Result register(String modId, RegistryKind kind, String identifier, String valueClass) {
        Objects.requireNonNull(modId, "modId");
        if (kind == null) {
            return new Result.Rejected(HostFailure.refuseLoaderGap(
                    "host-registry",
                    CapabilityGapCodes.Code.REGISTRY_SLOT_UNSUPPORTED.code(),
                    "CLS-005",
                    modId,
                    "模组 " + modId + " 想注册到一个宿主没有的注册表：宿主只有 "
                            + RegistryKind.byKey().keySet() + " 三张表"));
        }
        if (identifier == null || !IDENTIFIER.matcher(identifier).matches()) {
            return new Result.Rejected(HostFailure.refuseModDefect(
                    modId,
                    HostCodes.REGISTRY_IDENTIFIER_INVALID,
                    "CLS-022",
                    "模组 " + modId + " 用非法标识符注册 " + kind.key() + "：" + identifier
                            + "（必须是小写 namespace:path）",
                    List.of("registry/" + kind.key() + "#" + identifier)));
        }
        String namespace = identifier.substring(0, identifier.indexOf(':'));
        if (RESERVED_NAMESPACE.equals(namespace)) {
            return new Result.Rejected(HostFailure.refuseModDefect(
                    modId,
                    dev.unimute.failure.Refusals.REGISTRY_NAMESPACE_RESERVED,
                    "CLS-022",
                    "模组 " + modId + " 试图注册到保留命名空间 " + RESERVED_NAMESPACE + "：" + identifier,
                    List.of("registry/" + kind.key() + "#" + identifier)));
        }
        if (valueClass == null || valueClass.isBlank()) {
            return new Result.Rejected(HostFailure.refuseModDefect(
                    modId,
                    dev.unimute.failure.CapabilityGapCodes.Code.REGISTRY_VALUE_ABSENT.code(),
                    "CLS-022",
                    "模组 " + modId + " 注册 " + identifier + " 时没有给出注册值类",
                    List.of("registry/" + kind.key() + "#" + identifier)));
        }
        if (!kind.supportsValueClass(valueClass)) {
            return new Result.Rejected(HostFailure.refuseLoaderGap(
                    "host-registry",
                    CapabilityGapCodes.Code.REGISTRY_VALUE_CLASS_UNSUPPORTED.code(),
                    "CLS-005",
                    modId,
                    "注册值类 " + valueClass + " 不在 " + kind.key() + " 的值类白名单内（允许: "
                            + kind.valueClasses() + "）：宿主只能按白名单里的基类装载"));
        }
        Registration registration = new Registration(kind, identifier, valueClass, modId);
        Registration existing = bySlotKey.putIfAbsent(registration.slotKey(), registration);
        if (existing != null) {
            return new Result.Duplicate(existing);
        }
        return new Result.Registered(registration);
    }

    /** 注册表快照：按 (注册表键, 标识符) 升序，与插入顺序无关。 */
    public List<Registration> snapshot() {
        return List.copyOf(bySlotKey.values());
    }

    public int size() {
        return bySlotKey.size();
    }

    public Optional<Registration> find(RegistryKind kind, String identifier) {
        return Optional.ofNullable(bySlotKey.get(kind.key() + "|" + identifier));
    }

    /** 按注册表键分组的只读视图，供日志与报告使用。 */
    public List<Registration> of(RegistryKind kind) {
        List<Registration> selected = new ArrayList<>();
        for (Registration registration : bySlotKey.values()) {
            if (registration.kind() == kind) {
                selected.add(registration);
            }
        }
        selected.sort(Comparator.comparing(Registration::identifier));
        return List.copyOf(selected);
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Registration 字段不得为空: " + field);
        }
    }
}
