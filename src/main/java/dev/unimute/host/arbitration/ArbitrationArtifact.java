package dev.unimute.host.arbitration;

import dev.unimute.depend.DependencyGraph;
import dev.unimute.ir.UmIr;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * 仲裁上下文里的一件制品：文件名、sha256、它声明了哪几个模组、以及每个模组声明的依赖。
 *
 * <h2>为什么按制品而不是按模组聚合</h2>
 *
 * <p>启动前仲裁问的是「玩家该把哪个 <b>文件</b> 移出去」，而一个 jar 可以声明多个模组
 * （`embeddium` 同时声明 `rubidium`，宿主侧允许）。按模组切分会给出「移出 sodium 这个 mod」这种
 * 玩家无法执行的结论——目录里没有 `sodium` 这个文件，只有 `sodium-fabric-….jar`。
 *
 * <p>所以身份的<b>最小单位是制品</b>，模组是它里面的成员；指纹、禁用、清单里的一行都落在制品上。
 *
 * <h2>依赖只取声明，不在这里第二次求值</h2>
 *
 * <p>{@code REQUIRED} 是否满足由 {@link DependencyGraph} 在加载期判定。这里保留声明原文是为了算
 * 「反向闭包」（谁依赖我）——那是加载期不产出的事实，不是把版本求值再写一份。
 */
public record ArbitrationArtifact(
        String fileName,
        String sha256,
        boolean nested,
        Optional<Path> file,
        List<Member> members) {

    public ArbitrationArtifact {
        if (fileName == null || fileName.isBlank()) {
            throw new IllegalArgumentException("artifact.fileName 不得为空");
        }
        if (sha256 == null || sha256.isBlank()) {
            throw new IllegalArgumentException("artifact.sha256 不得为空：指纹与清单都要靠它认人");
        }
        Objects.requireNonNull(file, "artifact.file 用 Optional.empty() 表示「读不到路径」，不用 null");
        members = List.copyOf(members);
        if (members.isEmpty()) {
            throw new IllegalArgumentException("制品 " + fileName + " 一个模组都没声明，不参与仲裁");
        }
    }

    /**
     * 制品里的一个模组：id、版本、它声明的必需依赖、以及它自己声明「和谁不兼容」。
     *
     * <p>{@code breaks} 是<b>制品自己写下的证据</b>（描述符里的 {@code breaks} / {@code CONFLICTS}），
     * 优先级最高：这不是我们猜的兼容性，是模组作者的原话。版本条件跟声明一起带出来。
     */
    public record Member(String modId, String version, List<String> requires, List<Break> breaks) {
        public Member {
            if (modId == null || modId.isBlank()) {
                throw new IllegalArgumentException("member.modId 不得为空");
            }
            version = version == null || version.isBlank() ? "0" : version;
            requires = List.copyOf(requires);
            breaks = List.copyOf(breaks);
        }

        public Member(String modId, String version, List<String> requires) {
            this(modId, version, requires, List.of());
        }
    }

    /** 一条「我和它不兼容」的声明：目标 id + 版本范围原文（可能为空 = 没有条件）。 */
    public record Break(String modId, String versionRange) {
        public Break {
            if (modId == null || modId.isBlank()) {
                throw new IllegalArgumentException("break.modId 不得为空");
            }
            versionRange = versionRange == null ? "" : versionRange;
        }
    }

    /** 身份指纹的一格：{@code modId@version#sha12}。三样缺一不可，见 {@link ArbitrationChoices}。 */
    public String identityOf(Member member) {
        return member.modId() + "@" + member.version() + "#" + sha256.substring(0, 12);
    }

    /** 这件制品提供的全部身份，确定性排序。 */
    public List<String> identities() {
        List<String> ids = new ArrayList<>();
        members.forEach(member -> ids.add(identityOf(member)));
        ids.sort(Comparator.naturalOrder());
        return List.copyOf(ids);
    }

    public Set<String> modIds() {
        Set<String> ids = new LinkedHashSet<>();
        members.forEach(member -> ids.add(member.modId()));
        return ids;
    }

    /**
     * 把一次转换的结果按制品归并。
     *
     * <p>入参是 UMIR 的模组记录（一件制品可能有多条），出参是仲裁的最小单位。
     * 路径用加载器手里那张 {@code 文件名 → 路径} 表补上——移文件必须知道真实路径，
     * 而 UMIR 里只有文件名。
     */
    public static List<ArbitrationArtifact> fromIr(List<UmIr.Mod> mods, Map<String, Path> pathsByFileName) {
        Map<String, List<UmIr.Mod>> byFile = new LinkedHashMap<>();
        for (UmIr.Mod mod : mods) {
            byFile.computeIfAbsent(mod.artifact().fileName(), key -> new ArrayList<>()).add(mod);
        }
        List<ArbitrationArtifact> result = new ArrayList<>();
        for (Map.Entry<String, List<UmIr.Mod>> entry : byFile.entrySet()) {
            List<ArbitrationArtifact.Member> members = new ArrayList<>();
            String sha256 = null;
            for (UmIr.Mod mod : entry.getValue()) {
                sha256 = sha256 == null ? mod.artifact().sha256() : sha256;
                List<String> requires = new ArrayList<>();
                List<ArbitrationArtifact.Break> breaks = new ArrayList<>();
                for (UmIr.Dependency dependency : mod.dependencies()) {
                    boolean platform = DependencyGraph.platformProvidedIds().contains(dependency.modId());
                    if (dependency.kind() == UmIr.DependencyKind.REQUIRED && !platform) {
                        requires.add(dependency.modId());
                    }
                    if ((dependency.kind() == UmIr.DependencyKind.BREAKS
                                    || dependency.kind() == UmIr.DependencyKind.CONFLICTS)
                            && !platform) {
                        breaks.add(new ArbitrationArtifact.Break(
                                dependency.modId(), dependency.versionRange() == null ? "" : dependency.versionRange()));
                    }
                }
                members.add(new ArbitrationArtifact.Member(
                        mod.mod().id(), mod.mod().version(), requires, breaks));
            }
            result.add(new ArbitrationArtifact(
                    entry.getKey(),
                    sha256,
                    entry.getKey().contains("!/"),
                    Optional.ofNullable(pathsByFileName.get(entry.getKey())),
                    members));
        }
        result.sort(Comparator.comparing(ArbitrationArtifact::fileName));
        return List.copyOf(result);
    }

    /**
     * 一件从未被转换过的制品：只给出文件与身份，用于「同一 modId 两份文件」这类纯文件级判定。
     *
     * <p><b>测试专用镜像</b>：产品路径只有 {@link #fromIr} 一个入口（转换之后拿 IR 建），
     * 这个方法没有产品调用点——审计器把它记成 {@code [test-only]} 是对的。留着它是因为构件用例
     * 需要造「没有 IR 的制品」，删掉就要改冻结用例，那是 主 的批次。
     *
     * <p>两个入口在同一输入上必须给出同一结论：同一份文件、同一个 sha、同一个模组、不声明依赖时，
     * {@code ofFile} 与 {@code fromIr} 建出来的文件名 / 指纹 / 嵌套标记 / 路径 / 成员（id、版本、
     * 空 requires、空 breaks）逐项相等。断言在 {@code ArbitrationArtifactMirrorTest}，
     * 改任何一边都要它继续绿——否则用例验的那条路就不是产品走的那条。
     */
    public static ArbitrationArtifact ofFile(
            String fileName, String sha256, Optional<Path> file, List<String> modIds, String version) {
        List<Member> members = new ArrayList<>();
        for (String modId : modIds) {
            members.add(new Member(modId, version, List.of()));
        }
        return new ArbitrationArtifact(fileName, sha256, fileName.contains("!/"), file, members);
    }
}
