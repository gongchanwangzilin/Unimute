package dev.unimute.host.arbitration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 注入面：某件制品改写了哪些 {@code 类#成员}，以及（可选）引用了哪些。
 *
 * <h2>数据来源与「不许自己再解析一遍」</h2>
 *
 * <p>按主导者 2026-11-30 的裁定，注入面由 L4 按制品产出（当前交付在
 * {@code handoffs/injection-surface-r13/}，一件制品一个 {@code <jar>.json}），这里只读，
 * <b>不重新解析 mixin 配置</b>——同一件事两份解析早晚分叉，而分叉出来的结论会指向模组。
 *
 * <p>读的 schema 就是 L4 那一份：
 * {@code {artifact, naming, classesChanged, overwrites, unresolved, entries[{target, kind, count}]}}。
 * {@code naming} 不是 {@code intermediary} 的、以及 {@code unresolved>0} 的，都必须留痕——
 * 前者比出来的一定是零重叠，后者说明我们的视野有洞；两种都<b>不许</b>被读成「这件制品不碰任何地方」。
 *
 * <h2>两种证据面必须分开报</h2>
 *
 * <ul>
 *   <li><b>改写面</b>（{@code rewrites}）：这件制品 {@code @Overwrite/@Redirect/@Inject} 打在哪；</li>
 *   <li><b>引用面</b>（{@code references}）：其它制品调用/继承/字段读到哪儿。</li>
 * </ul>
 *
 * <p>「玩家装了钠，一堆模组冷炸」的机制是 <b>改写面撞引用面</b>。只拿到改写面也能算出「互相改写同一处」的
 * 重叠（同族自撞），但算不出「被波及的模组」——那种情形必须显式写成
 * {@code basis=rewrites-only}，不许拿改写面的数字冒充引用面的结论。
 */
public final class InjectionSurface {

    /**
     * 改写种类，取值域就是 L4 产出的 {@code kind} 原串，不由我们二次推断。
     *
     * <p>L4 的对照表：{@code OVERWRITE} 是 {@code @Overwrite}；{@code REDIRECT} 是 {@code @Redirect}；
     * {@code INJECT} 是 {@code @Inject}；{@code ACCESSOR} 是 {@code @Accessor}/{@code @Invoker}；
     * {@code OTHERS} 是 {@code @ModifyArg}/{@code @ModifyVariable}/{@code @ModifyConstant}。
     */
    public enum RewriteKind {
        OVERWRITE,
        REDIRECT,
        INJECT,
        ACCESSOR,
        OTHERS,
        /** 文件里写了我们不认识的种类：保留原串，按「算重叠但记一行」处理，不许静默丢。 */
        UNRECOGNIZED
    }

    /** 一处改写或引用。{@code target} 形如 {@code net/minecraft/class_761#method_3252(…)V}。 */
    public record Ref(String target, RewriteKind kind, String rawKind) {
        public Ref {
            if (target == null || target.isBlank()) {
                throw new IllegalArgumentException("injection-surface 的 target 不得为空");
            }
        }
    }

    /**
     * 一件制品的注入面。
     *
     * @param hasReferences 文件里是否真的带了引用面。{@code false} 时「被波及的模组」不可计算，必须说出来
     * @param naming        {@code entries} 里的目标名是哪套命名（L4 目前只产 {@code intermediary}）
     * @param unresolved    本制品<b>没落成的声明条数</b>（{@code REFUSED + LOCATED + SKIPPED}）。
     *                      {@code entries} 为空不等于「它什么都不改」——可能只是目标名解析不到，
     *                      所以这一栏必须读、必须印
     */
    public record Surface(
            String artifact,
            List<Ref> rewrites,
            List<Ref> references,
            boolean hasReferences,
            String naming,
            int unresolved) {
        public Surface {
            rewrites = List.copyOf(rewrites);
            references = List.copyOf(references);
            naming = naming == null || naming.isBlank() ? "intermediary" : naming;
            if (unresolved < 0) {
                throw new IllegalArgumentException("surface.unresolved 不得为负：" + unresolved);
            }
        }

        /** 只带改写面与「引用面在不在」的老形态（合成用例，以及还没有 unresolved 栏的旧文件）。 */
        public Surface(String artifact, List<Ref> rewrites, List<Ref> references, boolean hasReferences) {
            this(artifact, rewrites, references, hasReferences, "intermediary", 0);
        }

        /** 目标名是不是与宿主表同一套命名。不同命名之间比出来的一定是「零重叠」，那种零不许当结论。 */
        public boolean comparableWithHost() {
            return "intermediary".equalsIgnoreCase(naming);
        }

        /** 视野是否完整：{@code unresolved>0} 说明还有我们没解析到的声明，不能拿它证明「没碰过」。 */
        public boolean visionComplete() {
            return unresolved == 0 && comparableWithHost();
        }

        public Set<String> rewriteTargets() {
            Set<String> targets = new TreeSet<>();
            rewrites.forEach(ref -> targets.add(ref.target()));
            return targets;
        }

        public Set<String> referenceTargets() {
            Set<String> targets = new TreeSet<>();
            references.forEach(ref -> targets.add(ref.target()));
            return targets;
        }
    }

    /**
     * 一次重叠计算的结果。
     *
     * @param affectedByArtifact 制品 → 会被它波及的其它制品（确定性排序）
     * @param referencesAvailable 引用面是否可用；{@code false} 时上面那栏只含「互相改写同一处」的部分
     * @param notes 缺文件、缺引用面、无法归属等事实，一条一行
     */
    public record Overlap(
            Map<String, Set<String>> affectedByArtifact, boolean referencesAvailable, List<String> notes) {
        public Overlap {
            Map<String, Set<String>> copy = new TreeMap<>();
            affectedByArtifact.forEach((artifact, affected) -> copy.put(artifact, new TreeSet<>(affected)));
            affectedByArtifact = Map.copyOf(copy);
            notes = List.copyOf(notes);
        }

        public Set<String> affectedBy(String artifact) {
            return affectedByArtifact.getOrDefault(artifact, Set.of());
        }

        /** 证据面自述：给报告与摘要固定一行，省得读者猜这份数字来自哪一半。 */
        public String basis() {
            return referencesAvailable ? "rewrites+references" : "rewrites-only";
        }
    }

    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * 重叠面计算的作用域：哪些包前缀是「制品各自捆进来的库」，不参与重叠判定。
     *
     * <p>契约写在 {@code rules/overlap-scope.json}，代码里不写包名——普查实测
     * {@code c2me×embeddium 108}、{@code c2me×modernfix 107} 全是各自捆的 MixinExtras，
     * 不剔掉的话每个自带 MixinExtras 的模组都会被判成和邻件冲突。
     */
    public record Scope(List<String> excludedPrefixes) {
        public Scope {
            excludedPrefixes = List.copyOf(excludedPrefixes);
        }

        public static Scope none() {
            return new Scope(List.of());
        }

        public static Scope load(Path json, List<String> notes) {
            if (!Files.isRegularFile(json)) {
                notes.add("overlap-scope-absent path=" + json + "：vendored 库不过滤，重叠面会虚高");
                return none();
            }
            JsonNode root;
            try {
                root = JSON.readTree(Files.readString(json, StandardCharsets.UTF_8));
            } catch (IOException broken) {
                throw new IllegalStateException("重叠面作用域读不出来（" + json + "）：" + broken.getMessage(), broken);
            }
            List<String> prefixes = new ArrayList<>();
            root.path("excluded_package_prefixes").forEach(node -> prefixes.add(node.asText()));
            return new Scope(prefixes);
        }

        /** 一处 target 的类名部分（去掉 {@code #member} 与描述符）是否落在被剔除的库里。 */
        public boolean excluded(String target) {
            int cut = target.indexOf('#');
            String className = cut < 0 ? target : target.substring(0, cut);
            for (String prefix : excludedPrefixes) {
                if (className.startsWith(prefix)) {
                    return true;
                }
            }
            return false;
        }
    }

    private InjectionSurface() {}

    /**
     * 读一个注入面目录（或单个文件）。目录里的 {@code *.json} 全部读进来，按制品名合并。
     *
     * @return 制品名 → 注入面；同时把「目录里没有注入面」这件事记进 notes，不静默
     */
    public static Map<String, Surface> load(Path pathOrDirectory, List<String> notes) {
        if (!Files.exists(pathOrDirectory)) {
            notes.add("injection-surface-absent path=" + pathOrDirectory
                    + "：GLOBAL_IMPACT 无法判定（本次只按家族与依赖判，别的照常）");
            return Map.of();
        }
        List<Path> files = new ArrayList<>();
        if (Files.isDirectory(pathOrDirectory)) {
            try (var stream = Files.list(pathOrDirectory)) {
                stream.filter(file -> file.getFileName().toString().endsWith(".json"))
                        .sorted()
                        .forEach(files::add);
            } catch (IOException unreadable) {
                throw new IllegalStateException("注入面目录读不出来（" + pathOrDirectory + "）：" + unreadable.getMessage(), unreadable);
            }
            if (files.isEmpty()) {
                notes.add("injection-surface-empty dir=" + pathOrDirectory + "：目录里一个 json 都没有");
            }
        } else {
            files.add(pathOrDirectory);
        }
        Map<String, Surface> surfaces = new LinkedHashMap<>();
        for (Path file : files) {
            for (Surface surface : readFile(file, notes)) {
                Surface previous = surfaces.put(surface.artifact(), surface);
                if (previous != null) {
                    notes.add("injection-surface-duplicate artifact=" + surface.artifact()
                            + "：两份文件都声明了它，后读的 " + file.getFileName() + " 生效");
                }
            }
        }
        return Map.copyOf(surfaces);
    }

    private static List<Surface> readFile(Path file, List<String> notes) {
        JsonNode root;
        try {
            root = JSON.readTree(Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException broken) {
            throw new IllegalStateException("注入面文件读不出来（" + file + "）：" + broken.getMessage(), broken);
        }
        List<Surface> surfaces = new ArrayList<>();
        JsonNode artifacts = root.isArray() ? root : root.path("artifacts");
        if (artifacts.isArray()) {
            for (JsonNode artifact : artifacts) {
                surfaces.add(surfaceOf(artifact, file, notes));
            }
            return List.copyOf(surfaces);
        }
        if (root.path("artifact").asText("").isEmpty()) {
            notes.add("injection-surface-malformed file=" + file
                    + "：既不是 {artifacts:[…]} 也不是单件对象，整份跳过");
            return List.of();
        }
        surfaces.add(surfaceOf(root, file, notes));
        return List.copyOf(surfaces);
    }

    private static Surface surfaceOf(JsonNode node, Path file, List<String> notes) {
        String artifact = node.path("artifact").asText("");
        String naming = node.path("naming").asText("intermediary");
        int unresolved = node.path("unresolved").asInt(0);
        JsonNode entries = node.path("entries");
        if (!entries.isArray()) {
            throw new IllegalStateException("注入面文件里没有 entries 数组（" + file + "，artifact=" + artifact
                    + "）：L4 的 schema 是 {artifact, naming, classesChanged, overwrites, unresolved, entries[]}");
        }
        List<Ref> rewrites = refsOf(entries, notes, artifact);
        JsonNode referenceNode = node.path("references");
        boolean hasReferences = referenceNode.isArray();
        List<Ref> references = hasReferences ? refsOf(referenceNode, notes, artifact) : List.of();
        if (!hasReferences) {
            notes.add("injection-surface-no-references artifact=" + artifact + " file=" + file.getFileName()
                    + "：没有引用面，「被波及的模组」这一栏本次算不出来");
        }
        if (!"intermediary".equalsIgnoreCase(naming)) {
            notes.add("injection-surface-naming artifact=" + artifact + " naming=" + naming
                    + "：与宿主表（intermediary）不是同一套命名，本件的重叠面不可比，跳过");
        }
        if (unresolved > 0) {
            notes.add("injection-surface-vision-gap artifact=" + artifact + " unresolved=" + unresolved
                    + " entries=" + rewrites.size()
                    + "：这些声明我们没解析到目标，entries 少不代表它不动别处");
        }
        return new Surface(artifact, rewrites, references, hasReferences, naming, unresolved);
    }

    private static java.util.Optional<RewriteKind> kindOf(String text) {
        String normalized = text == null ? "" : text.toUpperCase(java.util.Locale.ROOT);
        for (RewriteKind candidate : RewriteKind.values()) {
            if (candidate.name().equals(normalized)) {
                return java.util.Optional.of(candidate);
            }
        }
        return java.util.Optional.empty();
    }

    private static List<Ref> refsOf(JsonNode array, List<String> notes, String artifact) {
        List<Ref> refs = new ArrayList<>();
        for (JsonNode node : array) {
            String target = node.path("target").asText("");
            String rawKind = node.path("kind").asText("");
            RewriteKind kind = kindOf(rawKind).orElseGet(() -> {
                notes.add("injection-surface-unknown-kind artifact=" + artifact + " kind=" + rawKind
                        + "：按 UNRECOGNIZED 保留并参与重叠");
                return RewriteKind.UNRECOGNIZED;
            });
            if (target.isBlank()) {
                notes.add("injection-surface-missing-target artifact=" + artifact + " kind=" + rawKind
                        + "：这条没有 target，跳过（计入本行，不静默）");
                continue;
            }
            refs.add(new Ref(target, kind, rawKind));
        }
        return List.copyOf(refs);
    }

    /**
     * 算重叠面：谁改写的目标会被谁碰到。
     *
     * <p>两半互斥且相加等于总数：<b>改写撞改写</b>（同一处被两个制品改）与
     * <b>改写撞引用</b>（别人读了我改的那一处）。引用面缺失时后一半为空，由 {@link Overlap#basis()} 说出来。
     */
    public static Overlap overlap(Map<String, Surface> surfaces, Scope scope) {
        Map<String, Set<String>> affected = new TreeMap<>();
        long excludedHits = 0;
        boolean referencesAvailable = !surfaces.isEmpty();
        for (Surface surface : surfaces.values()) {
            referencesAvailable = referencesAvailable && surface.hasReferences();
        }
        List<String> notes = new ArrayList<>();
        long visionGaps = surfaces.values().stream().filter(surface -> !surface.visionComplete()).count();
        if (visionGaps > 0) {
            notes.add("overlap-vision-gap artifacts=" + visionGaps + " of " + surfaces.size()
                    + "：这些制品有没解析到的声明，下面的重叠数只会偏小，不会偏大");
        }
        for (Surface owner : surfaces.values()) {
            if (!owner.comparableWithHost()) {
                continue;
            }
            Set<String> targets = new TreeSet<>();
            for (String target : owner.rewriteTargets()) {
                if (scope.excluded(target)) {
                    excludedHits++;
                    continue;
                }
                targets.add(target);
            }
            if (targets.isEmpty()) {
                continue;
            }
            Set<String> victims = new TreeSet<>();
            for (Surface other : surfaces.values()) {
                if (other.artifact().equals(owner.artifact()) || !other.comparableWithHost()) {
                    continue;
                }
                if (!java.util.Collections.disjoint(targets, filtered(other.rewriteTargets(), scope))) {
                    victims.add(other.artifact());
                }
                if (!java.util.Collections.disjoint(targets, filtered(other.referenceTargets(), scope))) {
                    victims.add(other.artifact());
                }
            }
            affected.put(owner.artifact(), victims);
        }
        if (excludedHits > 0) {
            notes.add("overlap-excluded vendored-targets=" + excludedHits + " prefixes=" + scope.excludedPrefixes().size());
        }
        return new Overlap(affected, referencesAvailable, notes);
    }

    private static Set<String> filtered(Set<String> targets, Scope scope) {
        Set<String> kept = new TreeSet<>();
        for (String target : targets) {
            if (!scope.excluded(target)) {
                kept.add(target);
            }
        }
        return kept;
    }

    /** 一件制品改写的目标条数，摘要里直接用，避免各处再数一遍。 */
    public static int rewriteCount(Map<String, Surface> surfaces, String artifact) {
        Surface surface = surfaces.get(artifact);
        return surface == null ? 0 : surface.rewriteTargets().size();
    }

    /** 去重后的被波及制品数，GLOBAL_IMPACT 判据直接用它。 */
    public static int affectedCount(Overlap overlap, String artifact) {
        Set<String> union = new LinkedHashSet<>(overlap.affectedBy(artifact));
        return union.size();
    }
}
