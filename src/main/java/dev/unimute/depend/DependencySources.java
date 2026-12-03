package dev.unimute.depend;

import dev.unimute.ir.UmIr;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 一次加载里「手上有哪些东西可以用来满足依赖」的全集。
 *
 * <p>为什么不能只看 {@code List<UmIr.Mod>}：依赖解析的六档里，第 3 档（制品自带 / JiJ）与第 4 档
 * （跨加载器同 modid）的候选<b>不是本次要装载的模组</b>——前者是某个制品里夹带的载荷，后者是别的来源格式的
 * 同名制品。把它们塞进 {@code UmIr.Mod} 列表会被当成「要装载的模组」，那是两件事。
 *
 * <p>六档的顺序写死在 {@link DependencyGraph#requireSatisfied} 里，这里只提供素材；本类型不做判定。
 *
 * @param candidates 所有可参与解析的制品（含本次装载的、含夹带的），一个制品一条
 * @param shims      我们的 API 面等价物：被顶上的依赖 id → 垫片名。<b>用垫片顶上是我们的债</b>，
 *                   消费方据此落缺口台账，不许当成通过
 * @param allTiers   这份素材是否覆盖了全部六档：{@code false} 表示调用方只给了「本次装载集合」，
 *                   第 3 档（制品自带）与第 5 档（垫片）根本没看。<b>这一位决定「找不到」能不能判模组</b>：
 *                   看不见那两档时，{@code REQUIRED} 落空只能记我方债——见
 *                   `DependencyGraph.unresolved(...)` 里的降级路径（码是 {@link dev.unimute.failure.Refusals#DEPENDENCY_UNRESOLVABLE}）
 */
public record DependencySources(List<Candidate> candidates, Map<String, String> shims, boolean allTiers) {

    /**
     * 一个候选制品。
     *
     * @param fileName  制品文件名（报告里点名用）
     * @param format    来源格式：{@code fabric} / {@code forge} / {@code neoforge}
     * @param modId     它声明的 modId
     * @param version   它声明的版本
     * @param bundled   它夹带的载荷：载荷 modId → 载荷版本（JiJ / nested），按 modId 排序；没有就是空表
     */
    public record Candidate(
            String fileName,
            String format,
            String modId,
            String version,
            String innerPath,
            Map<String, String> bundled) {

        public Candidate {
            fileName = fileName == null ? "" : fileName;
            format = format == null ? "" : format.trim().toLowerCase(java.util.Locale.ROOT);
            modId = modId == null ? "" : modId;
            version = version == null ? "" : version;
            innerPath = innerPath == null ? "" : innerPath;
            bundled = java.util.Collections.unmodifiableMap(
                    new java.util.TreeMap<>(bundled == null ? Map.of() : bundled));
        }

        public Candidate(String fileName, String format, String modId, String version) {
            this(fileName, format, modId, version, "", Map.of());
        }

        public Candidate(String fileName, String format, String modId, String version, Map<String, String> bundled) {
            this(fileName, format, modId, version, "", bundled);
        }

        /** 这一条自己是不是某个制品夹带的载荷（{@code META-INF/jarjar/} 或 {@code META-INF/jars/}）。 */
        public boolean nested() {
            return !innerPath.isEmpty();
        }

        /** 报表里的一行来源：{@code 外层制品} 或 {@code 外层制品!/内层路径}。 */
        public String origin() {
            return innerPath.isEmpty() ? fileName : fileName + "!/" + innerPath;
        }
    }

    public DependencySources {
        candidates = List.copyOf(candidates == null ? List.of() : candidates);
        shims = java.util.Collections.unmodifiableMap(
                new java.util.TreeMap<>(shims == null ? Map.of() : shims));
    }

    /**
     * 调用方只给得出候选与垫片、没单独表态档位覆盖时，按「全档可见」处理。
     *
     * <p>为什么默认是 {@code true} 而不是 {@code false}：这个构造器是测试与已有调用点的写法，
     * 把默认设成「看不见」等于给每一个不表态的地方塞一条我方债，报表上会凭空多出一栏。
     * 唯一必须显式表态 {@code false} 的是 {@link #loadedOnly}——它就是产品当前那条只看得见第 1、2 档的路。
     */
    public DependencySources(List<Candidate> candidates, Map<String, String> shims) {
        this(candidates, shims, true);
    }

    /**
     * 只有本次装载的模组、没有夹带项也没有垫片覆盖：{@link DependencyGraph#evaluate(List)} 的旧口径。
     *
     * <p>它不是「猜」：这个集合就是调用方手里全部的东西，第 3–5 档因此必然不命中。所以这一份素材
     * <b>不是全档可见</b>（{@code allTiers=false}）：拿它判出「找不到」只能说明我们没看那两档。
     *
     * <p><b>产品路不走这里</b>：{@code host/LoaderPipeline} 自己装配素材，用三参构造、{@code allTiers =
     * missingBundled.isEmpty()}——只要夹带清单齐，生产上就是全档可见，那时「找不到」才配记
     * {@code DEPENDENCY_MISSING}（模组缺依赖）。所以在只给装载集合的素材上，本方法判出的任何「找不到」一律是
     * 我方债 {@code DEPENDENCY_UNRESOLVABLE}，这不是判据宽松，是「我们没看」不该记成「模组没装」。
     *
     * <p>因此 {@link DependencyGraph#evaluate(List)} 属于**测试用的镜像入口**：要验「真缺就是模组缺陷」，必须像产品
     * 那样交全档素材（两参 {@code new DependencySources(candidates, shims)} 即 {@code allTiers=true}），
     * 否则用例验的那条路不是运行走的那条。
     */
    public static DependencySources loadedOnly(List<UmIr.Mod> mods) {
        List<Candidate> candidates = new ArrayList<>();
        for (UmIr.Mod mod : mods) {
            candidates.add(new Candidate(
                    mod.artifact().fileName(),
                    formatOf(mod),
                    mod.mod().id(),
                    mod.mod().version()));
        }
        return new DependencySources(candidates, Map.of(), false);
    }

    /** 制品按哪种来源格式装载。IR 里的 {@code sourceLoader} 就是它，不做第二次推断。 */
    public static String formatOf(UmIr.Mod mod) {
        return mod.sourceLoader().trim().toLowerCase(java.util.Locale.ROOT);
    }

    /** 同格式、同 modId 的候选（第 1、2 档的素材），按（版本，文件名）排序保证结果与入参顺序无关。 */
    public List<Candidate> sameFormat(String modId, String format) {
        return candidates.stream()
                .filter(candidate -> candidate.modId().equals(modId))
                .filter(candidate -> candidate.format().equals(format))
                .sorted(java.util.Comparator.comparing(Candidate::version).thenComparing(Candidate::fileName))
                .toList();
    }

    /** 别的来源格式、同 modId 的候选（第 4 档的素材）。 */
    public List<Candidate> otherFormats(String modId, String format) {
        return candidates.stream()
                .filter(candidate -> candidate.modId().equals(modId))
                .filter(candidate -> !candidate.format().equals(format))
                .sorted(java.util.Comparator
                        .comparing(Candidate::format)
                        .thenComparing(Candidate::version)
                        .thenComparing(Candidate::fileName))
                .toList();
    }

    /** 夹带了这个 modId 的候选（第 3 档的素材），每条带上载荷声明的版本。 */
    public List<Bundled> bundled(String modId) {
        List<Bundled> found = new ArrayList<>();
        for (Candidate candidate : candidates) {
            String version = candidate.bundled().get(modId);
            if (version != null) {
                found.add(new Bundled(candidate, version));
            }
        }
        found.sort(java.util.Comparator.comparing(bundled -> bundled.holder().fileName()));
        return List.copyOf(found);
    }

    /** 一条「制品自带」的候选：夹带它的制品 + 载荷自己声明的版本。 */
    public record Bundled(Candidate holder, String version) {}

    /** 有没有任何一件制品（不论格式与版本）声称自己是这个 id：归属判定用它区分「没打包」与「装错了版本」。 */
    public Optional<Candidate> anyWithId(String modId) {
        return candidates.stream()
                .filter(candidate -> candidate.modId().equals(modId))
                .sorted(java.util.Comparator.comparing(Candidate::fileName))
                .findFirst();
    }

    /** 平台自带的模块前缀：这些 id 属于「我们该提供但还没提供」，不是模组没打包。 */
    private static final List<String> PLATFORM_MODULE_PREFIXES =
            List.of("fabric-", "forge-", "neoforge-", "quilt-");

    /** 这个 id 是不是平台自带模块（第 6 档归属判定用）。 */
    public static boolean platformModule(String modId) {
        String id = modId.toLowerCase(java.util.Locale.ROOT);
        for (String prefix : PLATFORM_MODULE_PREFIXES) {
            if (id.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    /** 便于报表：把候选按键展开成 {@code 文件名(format:modId@version)} 形式。 */
    public static String describe(Candidate candidate) {
        return candidate.origin() + "(" + candidate.format() + ":" + candidate.modId() + "@" + candidate.version() + ")";
    }

    /** 空集合：调用方手上什么都没有时用（例如只判定一个制品的自洽性）。 */
    public static DependencySources empty() {
        return new DependencySources(List.of(), new LinkedHashMap<>());
    }
}
