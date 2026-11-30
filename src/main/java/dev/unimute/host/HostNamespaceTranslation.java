package dev.unimute.host;

import dev.unimute.inject.TargetNameTranslation;
import dev.unimute.preflight.host.HostNameMappings;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 把「制品或我们自己的垫片写的类名」翻到**本次宿主类的命名空间**：注入目标的唯一翻译入口。
 *
 * <p>为什么必须有这一层：宿主索引有两种命名空间——Fabric 族跑 intermediary 索引
 * （{@code 1.20.1-47.4.28-intermediary-*.jar}），Forge 族跑 mojmap 索引（{@code …-mojmap-*.jar}）。
 * 我们自己的 5 个内置钩子把目标类写死成 {@code net.minecraft.class_310} 这类 intermediary 名，
 * 于是 <b>mojmap 路径上一条都装不上</b>：语料实测 {@code TARGET_CLASS_ABSENT} 25 条全是它们
 * （UNIM-70）。钩子是门面的一部分，装不上不是「少个功能」，是「Forge 路径上没有门面」。
 *
 * <p>判据只有一条：<b>名字落不进本次宿主类表，就说明它不在这个命名空间里</b>，此时去两张表里翻——
 * 先按源→目标（模组写的 mojmap/SRG 名 → intermediary），再按目标→源（intermediary → mojmap）。
 * 两个方向都翻不出来才拒绝，且结局要区分「它在别的命名空间」（{@link Outcome.NotIndexed}，我方视野问题）
 * 与「它不是我们的类」（{@link Outcome.ModOwnClass}）。
 *
 * <p><b>只翻类名，不翻包前缀的可见性</b>：这一层不参与 {@code HostClassLoader#loadClass} 的三个解析域，
 * 也不改变任何包对模组可见或不可见——类与注册表的可见性不随身份收窄。
 */
final class HostNamespaceTranslation implements TargetNameTranslation {

    /** 本次宿主类表里的内部名（{@code HostClassLoader#readClasses} 的键）。 */
    private final Map<String, byte[]> hostClasses;

    /** 投影表（{@code mojmap↔intermediary} 这一族）；没有表时为空清单，此时只能按纯名字回答。 */
    private final List<HostNameMappings> tables;

    private HostNamespaceTranslation(Map<String, byte[]> hostClasses, List<HostNameMappings> tables) {
        this.hostClasses = Map.copyOf(hostClasses);
        this.tables = List.copyOf(tables);
    }

    /**
     * 按本次宿主类表与已加载的投影表造一份翻译。
     *
     * @param hostClasses 宿主类字节表：内部名 → 字节（判定「这个名字在这个命名空间里存不存在」只认它）
     */
    static TargetNameTranslation forHost(Map<String, byte[]> hostClasses) {
        Objects.requireNonNull(hostClasses, "hostNamespaceTranslation.hostClasses");
        List<HostNameMappings> tables = ModByteProjection.srgBridge()
                .map(ModByteProjection.SrgBridge::tables)
                .orElse(List.of());
        return new HostNamespaceTranslation(hostClasses, tables);
    }

    @Override
    public Outcome translate(String requestedInternalName) {
        Objects.requireNonNull(requestedInternalName, "requestedInternalName");
        if (hostClasses.containsKey(requestedInternalName)) {
            return new Outcome.Translated(requestedInternalName);
        }
        // 源→目标：模组按 mojmap / SRG 写的名字，投影到 intermediary（宿主是那套命名空间时命中）。
        for (HostNameMappings table : tables) {
            if (!table.covers(requestedInternalName)) {
                continue;
            }
            String mapped = table.classNameOrSame(requestedInternalName);
            if (hostClasses.containsKey(mapped)) {
                return new Outcome.Translated(mapped);
            }
        }
        // 目标→源：我们自己写的 intermediary 名，宿主是 mojmap 时命中。同名的恒等行也算命中
        // （`MinecraftServer` 这类从未混淆的类在表里有一行、两侧同名），所以判据用 reverse 表而不是「名字变了」。
        for (HostNameMappings table : tables) {
            Optional<String> reversed = table.sourceClassName(requestedInternalName);
            if (reversed.isPresent() && hostClasses.containsKey(reversed.get())) {
                return new Outcome.Translated(reversed.get());
            }
        }
        if (requestedInternalName.startsWith(ModByteProjection.officialPrefix())) {
            // 是原版类的形态，但两张表都落不进本次宿主类表：我们的视野没覆盖它，不是模组写错。
            return new Outcome.NotIndexed(requestedInternalName,
                    "映射表 tables=" + tables.size() + "、宿主类表 classes=" + hostClasses.size()
                            + "，两个方向都翻不出这个类；宿主索引的命名空间可能与制品不一致");
        }
        return new Outcome.ModOwnClass(requestedInternalName);
    }
}
