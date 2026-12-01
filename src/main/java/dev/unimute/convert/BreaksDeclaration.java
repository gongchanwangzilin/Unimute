package dev.unimute.convert;

import dev.unimute.ir.UmIr;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 一份制品声明了哪些「不许共存」（{@code breaks}）——只读投影，供冲突仲裁消费。
 *
 * <p><b>它不参与任何拒绝判决。</b>依赖求值里的 {@code BREAKS}/{@code CONFLICTS} 命中有自己的一条路径
 * （{@code depend/DependencyGraph#rejectWhenPresent}），这里只是把同一份声明按「谁、什么范围、从哪份描述符来」
 * 摊平成仲裁方要的形状，不另做判定——两份实现迟早分叉。
 *
 * <p>来源没有第二种解析：三种描述符的依赖段早就由 {@link FabricDependencyMapper}、
 * {@link dev.unimute.depend.ForgeModsToml}、{@link dev.unimute.depend.NeoForgeModsToml} 读进 IR 的
 * {@code dependencies}（Fabric 的 {@code breaks} 键、Forge 的 {@code type="incompatible"}、
 * NeoForge 的 {@code incompatible} 各自映射到 {@link UmIr.DependencyKind#BREAKS}）。本类只筛。
 *
 * @param modId        被声明「不许共存」的另一个 modId
 * @param versionRange 声明原文的范围（没有范围时是空串，由 {@code UmIr.Dependency} 保持原样）
 * @param source       哪份描述符写下的这条声明（{@code fabric.mod.json} / {@code META-INF/mods.toml} /
 *                     {@code META-INF/neoforge.mods.toml}）
 */
public record BreaksDeclaration(String modId, String versionRange, String source) {

    /**
     * <b>临时类型，到期日＝L3 把 {@code UmIr.Artifact.breaks[]} 合进整合分支那天。</b>
     *
     * <p>届时本类型连同 {@code BreaksDeclarations} 一并删除，改为直接填 IR 字段。留着两个类型同时活着，
     * 仲裁方读哪一份就成了第二个真相。
     */
    public BreaksDeclaration {
        if (modId == null || modId.isBlank()) {
            throw new IllegalArgumentException("breaks.modId 不得为空");
        }
        versionRange = versionRange == null ? "" : versionRange;
        source = source == null ? "" : source;
    }

    /** 一份制品的全部「不许共存」声明，按（modId，范围，来源）排序保证与入参顺序无关。 */
    public static List<BreaksDeclaration> of(UmIr.Mod mod) {
        return ofDependencies(mod.dependencies());
    }

    /** 同 {@link #of(UmIr.Mod)}，但入参是已经算好的依赖表——制品还没构造出来时用它（见 IR 的 {@code Artifact}）。 */
    public static List<BreaksDeclaration> ofDependencies(List<UmIr.Dependency> dependencies) {
        List<BreaksDeclaration> found = new ArrayList<>();
        for (UmIr.Dependency dependency : dependencies) {
            if (dependency.kind() != UmIr.DependencyKind.BREAKS) {
                continue;
            }
            found.add(new BreaksDeclaration(
                    dependency.modId(), dependency.versionRange(), dependency.origin().path()));
        }
        found.sort(java.util.Comparator.comparing(BreaksDeclaration::modId)
                .thenComparing(BreaksDeclaration::versionRange)
                .thenComparing(BreaksDeclaration::source));
        return List.copyOf(found);
    }

    /**
     * 直接给 {@link UmIr.Artifact#breaks()} 的那一栏：同一份声明，落进 IR 的只读字段。
     *
     * <p>为什么两个类型都在：{@link BreaksDeclaration} 是报表/仲裁方读的形状，{@code UmIr.Break} 是 IR 的形状；
     * 两者都由 {@link #ofDependencies(List)} 一份判据产出，不存在「第二条解析路径」。
     */
    public static List<UmIr.Break> irBreaks(List<UmIr.Dependency> dependencies) {
        List<UmIr.Break> found = new ArrayList<>();
        for (BreaksDeclaration declaration : ofDependencies(dependencies)) {
            found.add(new UmIr.Break(declaration.modId(), declaration.versionRange(), declaration.source()));
        }
        return List.copyOf(found);
    }

    /** 报表一行：{@code breaks=<modId>@<范围> from <描述符>}。 */
    public String describe() {
        return "breaks=" + modId + (versionRange.isEmpty() ? "" : "@" + versionRange) + " from "
                + source.toLowerCase(Locale.ROOT);
    }
}
