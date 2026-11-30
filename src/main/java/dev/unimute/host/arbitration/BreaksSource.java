package dev.unimute.host.arbitration;

import dev.unimute.depend.DependencyGraph;
import dev.unimute.ir.UmIr;
import java.util.ArrayList;
import java.util.List;

/**
 * 「制品自己声明不兼容」这一件事的<b>唯一取数口</b>。
 *
 * <h2>现在从哪取</h2>
 *
 * <p>从 L2 的转换结果：{@link UmIr.Mod#dependencies()} 里 {@code kind=BREAKS/CONFLICTS} 的那几条。
 * 仲裁层<b>不解析任何描述符</b>（本包里没有 zip/toml/json 描述符读取，一条都没有）——
 * 三份描述符（fabric.mod.json / mods.toml / neoforge.mods.toml）由 L2 负责读，
 * 同一个事实两个解析器迟早给出两个答案，而仲裁是拿这个答案去移动玩家文件的。
 *
 * <h2>为什么要一个口，而不是直接写在调用点</h2>
 *
 * <p>L3 正在给 {@link UmIr.Artifact} 加只读字段 {@code breaks[] {modId, versionRange, source}}，L2 负责填。
 * 那个字段落地后，这里换实现、删掉现在的筛法，<b>调用点一行不动</b>；
 * 否则就会变成「依赖表筛一份 + artifact 字段读一份」，两条路各自演化的那一天没人能说清仲裁用的是哪份。
 *
 * <p>换实现之前必须先确认：新字段与依赖表在真实制品上给出<b>同一批</b> {@code modId}。
 * 不一致时按字段为准还是按依赖表为准，是一次需要证据的裁定，不许在代码里悄悄取并集。
 */
final class BreaksSource {

    private BreaksSource() {}

    /**
     * 一件制品声明的 {@code breaks}/{@code conflicts}。
     *
     * <p>平台身份（{@code minecraft}/{@code forge}/…）不参与：它们由我们作答，不存在「和平台不兼容」
     * 这种玩家能处理的事。
     */
    static List<ArbitrationArtifact.Break> sourceOf(UmIr.Mod mod) {
        List<ArbitrationArtifact.Break> breaks = new ArrayList<>();
        for (UmIr.Dependency dependency : mod.dependencies()) {
            boolean isBreak = dependency.kind() == UmIr.DependencyKind.BREAKS
                    || dependency.kind() == UmIr.DependencyKind.CONFLICTS;
            if (!isBreak || DependencyGraph.platformProvidedIds().contains(dependency.modId())) {
                continue;
            }
            breaks.add(new ArbitrationArtifact.Break(
                    dependency.modId(), dependency.versionRange() == null ? "" : dependency.versionRange()));
        }
        return List.copyOf(breaks);
    }
}
