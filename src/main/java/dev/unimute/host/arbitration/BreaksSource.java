package dev.unimute.host.arbitration;

import dev.unimute.depend.DependencyGraph;
import dev.unimute.ir.UmIr;
import java.util.ArrayList;
import java.util.List;

/**
 * 「制品自己声明不兼容」这一件事的<b>唯一取数口</b>。
 *
 * <h2>为什么只有一个口</h2>
 *
 * <p>同一个事实有两条读法（依赖表的 {@code BREAKS/CONFLICTS} 行、{@code Artifact.breaks[]}），
 * 两条各自演化的那一天没人能说清仲裁用的是哪份。仲裁又是拿这个答案去<b>移动玩家文件</b>的，
 * 所以取数只许一处，换实现只改这里，调用点一行不动。
 *
 * <h2>现在读哪一条，以及为什么还没换成 IR 字段</h2>
 *
 * <p>L3 已把 {@code UmIr.Artifact.breaks[]} 合进整合分支（{@code bb1dcdcb7}），本类也曾按
 * 「字段落地就换」准备切换。<b>2026-12-01 实测：没有任何产出方</b>——
 * {@code convert/} 下三处 {@code new UmIr.Artifact(fileName, sha256, sizeBytes)} 仍走四参形态
 * （{@code FabricConverter:1713}、{@code forge/ForgeConverter:1656}、{@code NeoForgeConverter:1306}），
 * 四参构造把 {@code breaks} 填成 null。
 *
 * <p>在四个真实制品上用转换器实测（同一份字节、同一棵树）：
 *
 * <pre>
 * create-fabric-6.0.8.1  依赖表 23 条（含 sodium 的双区间、optifabric 的 {@code *}）  IR 字段 null
 * jei-1.20.1-fabric      依赖表  1 条 {@code mezz_config_gui@<0.7.2 || >=0.8}        IR 字段 null
 * appleskin-fabric       依赖表  1 条 {@code roughlyenoughitems@<6.0.306-alpha}       IR 字段 null
 * modmenu-7.2.2          依赖表  1 条 {@code better_mod_button@*}                    IR 字段 null
 * </pre>
 *
 * <p>所以此刻切过去等于把 23/1/1/1 条真实声明判成「没有声明」——那不是「技术债」，是
 * <b>把作者写下的不兼容声明静默丢掉</b>，冲突双方会被一起装进游戏。安全优先于兼容，这条不能换。
 *
 * <h2>换的条件（一条，可验证）</h2>
 *
 * <p>L2 在 {@code convert/**} 里用 {@code BreaksDeclaration.of(mod)} 填
 * {@code new UmIr.Artifact(fileName, sha256, sizeBytes, breaks)} 之后，把本方法改成读
 * {@code mod.artifact().breaks()}、删掉下面的筛法即可；届时先跑一次上面这四个制品的对账，
 * <b>逐制品比 {@code modId} 集合（不取并集）</b>，一致才换。
 *
 * <p>{@code CONFLICTS} 与 {@code BREAKS} 同义（Fabric 的 {@code conflicts} 是 {@code breaks} 的旧名），
 * 两个 kind 都算；平台身份（{@code minecraft}/{@code forge}/…）不算——它们由我们作答，
 * 不存在「和平台不兼容」这种玩家能处理的事。
 */
final class BreaksSource {

    private BreaksSource() {}

    /**
     * 一件制品声明的 {@code breaks}/{@code conflicts}，带它来自哪份描述符。
     *
     * <p>{@code source} 是给开发者复核用的证据：同一批制品里三份描述符可能各写一条，
     * 只说「某模组声明不兼容」而不说是哪份文件写的，复核的人得重新把 jar 拆一遍。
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
                    dependency.modId(),
                    dependency.versionRange() == null ? "" : dependency.versionRange(),
                    dependency.origin().path()));
        }
        return List.copyOf(breaks);
    }
}
