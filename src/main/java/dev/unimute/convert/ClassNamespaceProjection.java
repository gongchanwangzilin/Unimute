package dev.unimute.convert;

import dev.unimute.preflight.host.HostNameMappings;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.Optional;

/**
 * 官方名（mojmap）→ 运行期名（intermediary）的类级投影：<b>只消费</b>索引侧那一份实现。
 *
 * <h2>为什么在转换层需要它</h2>
 *
 * <p>Forge / NeoForge 制品的 {@code @Mixin(targets=…)} 写的是官方名，宿主索引是 intermediary。
 * 之前这条投影只由装配层递进来的 {@code TargetProjection} 提供，而它在没有 {@code --mojmap} 时恒空——
 * 45 件语料里有 1634 条拒绝的原文就是「没有 mojmap↔intermediary 投影可查」。而那张表其实一直在
 * {@code libs/maps/official-mojmap-intermediary-*.tiny} 里（表头 {@code official mojmap intermediary}）。
 *
 * <h2>投影逻辑不在这里</h2>
 *
 * <p>{@link HostNameMappings.NamespaceViews} 是「按源命名空间查询」的唯一实现（{@code preflight/host} 那一栏）：
 * 列数不写死、查不到返回空、命名空间不在表头时带码拒绝。本类只做两件事——按仓内布局找到那张表，
 * 然后调用它。这里<b>没有</b>第二份 tiny 解析、也没有第二份名字对照。
 */
final class ClassNamespaceProjection {

    /** 制品写的命名空间；1.20.1 的 Forge / NeoForge 目标类名都是它。 */
    private static final String SOURCE_NAMESPACE = "mojmap";

    /** 索引的命名空间。 */
    private static final String TARGET_NAMESPACE = "intermediary";

    private static final String TABLE_PREFIX = "official-mojmap-intermediary-";

    private ClassNamespaceProjection() {}

    /**
     * 进程内共享的一份：映射表是只读常量数据，内容随文件而不随制品变化。
     *
     * <p>与 {@link SrgMapping#shared()} 同一个理由——每个制品重读一次 7 MB 的表会在 45 件语料上放大成分钟级开销。
     */
    private static final class Holder {
        private static final Optional<HostNameMappings.NamespaceViews> VIEWS = load();
    }

    /**
     * 一个类名的运行期形态；表里没有就是空。
     *
     * <p>点分与斜杠都收（调用方给的是注解原文，`$` 内嵌类照旧）；返回的是点分形态，与 IR 的
     * {@link dev.unimute.ir.UmIr.InjectionTarget#targetClass()} 同一个约定。查不到返回空而**不是**原名：
     * 「我们查不到」与「它就叫这个名字」是两件事，退原名会让下游把缺口读成事实。
     */
    static Optional<String> projectClass(String dottedOrInternal) {
        String internal = dottedOrInternal.replace('.', '/');
        return Holder.VIEWS
                .flatMap(views -> views.projectClass(SOURCE_NAMESPACE, TARGET_NAMESPACE, internal))
                .map(projected -> projected.replace('/', '.'));
    }

    /**
     * 表从哪儿来：只经 {@code preflight/host/MappingTables}（classpath 优先，文件系统只在显式开发开关下）。
     *
     * <p>此前这里从 CWD 往上找 {@code libs/maps/}，于是发行物里那张表**发出去却没人读**——
     * 同一个文件有两套位置解析，只有开发树那套能跑通。现在只有一条路，读不到就是读不到。
     */
    private static Optional<HostNameMappings.NamespaceViews> load() {
        try {
            dev.unimute.preflight.host.MappingTables.Resolution resolution =
                    dev.unimute.preflight.host.MappingTables.find(TABLE_PREFIX);
            return resolution instanceof dev.unimute.preflight.host.MappingTables.Resolution.Hit hit
                    ? Optional.of(HostNameMappings.fromTinyV2AllPairs(hit.found().text(), hit.found().label()))
                    : Optional.empty();
        } catch (IOException unreadable) {
            throw new UncheckedIOException(new IOException("命名空间投影表读不出来（"
                    + unreadable.getMessage() + "）：表在但解析失败是我们的数据问题，归加载器缺陷；"
                    + "把它当成「没有表」会让全部官方名目标背假缺口", unreadable));
        }
    }
}
