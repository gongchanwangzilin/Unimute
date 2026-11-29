package dev.unimute.convert;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.unimute.convert.classification.InstanceEvidence;
import dev.unimute.failure.Refusals;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.FailureClassifier;
import dev.unimute.failure.Attribution;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 多加载器描述符的归属判定：<b>数描述符是错的，测「实质化」才对</b>。
 *
 * <h2>为什么不能按「有几份描述符」判</h2>
 *
 * <p>真实制品里存在作者故意放的<b>桩描述符</b>：journeymap 的 jar 同时带一份
 * {@code fabric.mod.json}（{@code id=journeymap-wrongloader}、{@code version="not a fabric mod"}、
 * 只有一个 {@code preLaunch} 入口），而整个 jar 对 {@code net/fabricmc} 的引用是 0。作者要的是
 * 「Fabric 玩家装错了，给他看一行报错」，不是「这个模组是 Fabric 模组」。按描述符份数判，这种正常
 * 制品会被我们以 {@code MOD_METADATA_AMBIGUOUS} 误杀。
 *
 * <p>所以本类的判据是<b>描述符有没有被 jar 里的代码实质化</b>：
 *
 * <ul>
 *   <li>Fabric：至少一个 entrypoint 类真的在制品里，<b>且</b> jar 引用了 {@code net/fabricmc} 的 API；</li>
 *   <li>Forge / NeoForge：{@code mods.toml} 声明了 {@code modId}，<b>且</b>制品里存在 {@code @Mod} 类。</li>
 * </ul>
 *
 * <h2>三种组合，三种结局</h2>
 *
 * <table>
 *   <caption>归属判定</caption>
 *   <tr><th>情形</th><th>结局</th></tr>
 *   <tr><td>id 不同 + 一侧未实质化</td><td>{@link Chosen}，桩被忽略并留一行 {@code METADATA_STUB_IGNORED}</td></tr>
 *   <tr><td>id 相同 + 两侧都实质化</td><td>{@link Chosen}（hybrid），只按一种格式加载，留一行 {@code HYBRID_FORMAT_CHOSEN}</td></tr>
 *   <tr><td>id 不同 + 两侧都实质化</td><td>{@link Ambiguous}，由调用方以 {@code MOD_METADATA_AMBIGUOUS} 拒绝</td></tr>
 * </table>
 *
 * <p>hybrid 只选一种格式是有意的：两种格式各自只读自己那份描述符，同时跑两套入口点会<b>双注册</b>，
 * 那正好撞「注册项重名一律显式拒绝」。选一种并宣告，比双跑安全，也比拒掉一个能用的模组合理。
 *
 * <p>固定优先级只在<b>两侧都实质化</b>时才启用，顺序 Forge &gt; NeoForge &gt; Fabric：Forge 侧实质化
 * 意味着有 {@code @Mod} 类且有 forge API 引用，那是更强的证据；1.20.1 语料里「两边都真」是 0 件，
 * 所以这条只在病态制品上生效。反过来的坑是实证过的：审查员四件双描述符里有<b>两件实质化的是 Forge 侧</b>
 * （journeymap-forge、BadOptimizations），早期「固定优先 Fabric」会把桩那侧选中，按
 * {@code id=journeymap-wrongloader} 加载、模组什么都不做还记 PASS(clean)——漏报比误拒更贵。
 *
 * <p>另一个坑：<b>文件名不是判据</b>。{@code continuity-3.0.0+1.20.1.forge.jar} 名字里写着 forge，
 * forge 引用是 0、fabric 引用是 46，实质化的是 fabric 侧。
 *
 * <p>确定性：描述符按固定顺序扫描，类清单按名字排序，输出与枚举顺序、线程调度无关。
 */
public final class LoaderClaims {

    /** Fabric 的加载器元数据条目。 */
    public static final String FABRIC_DESCRIPTOR = "fabric.mod.json";

    /** NeoForge（1.20.2 起）的加载器元数据条目；1.20.1 的 NeoForge 仍沿用 {@link #FORGE_DESCRIPTOR}。 */
    public static final String NEOFORGE_DESCRIPTOR = "META-INF/neoforge.mods.toml";

    /** Forge（以及 1.20.1 的 NeoForge）的加载器元数据条目。 */
    public static final String FORGE_DESCRIPTOR = "META-INF/mods.toml";

    /** Fabric API 的内部包名：出现在类文件的常量池里，就说明这个 jar 真的调用了 Fabric 的 API。 */
    private static final String FABRIC_API_PACKAGE = "net/fabricmc";

    /** {@code @Mod} 的注解描述符：Forge 与 NeoForge 各有自己的包名，两种都认。 */
    private static final List<String> MOD_ANNOTATIONS = List.of(
            "Lnet/minecraftforge/fml/common/Mod;", "Lnet/neoforged/fml/common/Mod;");

    private static final ObjectMapper JSON = new ObjectMapper();

    /** 判定所依据的元数据规范：拒绝理由里写清我们核过哪三份描述符。 */
    private static final String METADATA_SPEC =
            "fabric.mod.json、META-INF/neoforge.mods.toml 与 META-INF/mods.toml（按实质化判定）";

    /** 来源格式。枚举顺序就是「两侧都实质化」时的优先级顺序：Forge &gt; NeoForge &gt; Fabric。 */
    public enum Format {
        FORGE,
        NEOFORGE,
        FABRIC;

        /** 写进日志与台账的小写标签。 */
        public String label() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    /**
     * 一份描述符的声明与它的实质化结论。
     *
     * @param format        这份描述符对应的来源格式
     * @param descriptor    描述符在制品里的条目名
     * @param declaredId    描述符声明的 modId（没声明就是空串）
     * @param substantiated 是否被 jar 里的代码实质化
     * @param evidence      判据本身：实质化时写「凭什么算实质化」，否则写「缺哪一条」
     * @param entrypoints   这份描述符声明的入口点类（内部名，已排序；Forge 侧为空表）
     */
    public record Claim(
            Format format,
            String descriptor,
            String declaredId,
            boolean substantiated,
            String evidence,
            List<String> entrypoints) {

        public Claim {
            entrypoints = List.copyOf(entrypoints);
        }
    }

    /** 归属结论。{@code notes} 是必须出现在启动摘要里的那一行行话（「这次放弃了什么」）。 */
    public sealed interface Selection {
        List<Claim> claims();

        List<String> notes();
    }

    /**
     * 判定完成：按 {@code format} 这一种格式加载。
     *
     * @param hybrid 两侧都实质化且 modId 相同，我们只选了优先级最高的那一种
     */
    public record Chosen(Format format, List<Claim> claims, boolean hybrid, List<String> notes)
            implements Selection {

        public Chosen {
            claims = List.copyOf(claims);
            notes = List.copyOf(notes);
        }
    }

    /**
     * 两侧都实质化且 modId 不同：调用方必须以 {@code MOD_METADATA_AMBIGUOUS} 拒绝。
     *
     * @param detail 人话：两个 id、两份描述符路径都写进去
     */
    public record Ambiguous(List<Claim> claims, String detail, List<String> notes) implements Selection {

        public Ambiguous {
            claims = List.copyOf(claims);
            notes = List.copyOf(notes);
        }
    }

    /**
     * 有描述符、但没有任何一份被代码实质化：既无法按某一种格式加载，也不该当成「读不到描述符」。
     *
     * @param detail 人话：哪几份描述符在、各自缺哪一条实质化判据
     */
    public record Unsubstantiated(List<Claim> claims, String detail, List<String> notes)
            implements Selection {

        public Unsubstantiated {
            claims = List.copyOf(claims);
            notes = List.copyOf(notes);
        }
    }

    private LoaderClaims() {}

    /**
     * 判定一个制品的来源格式。
     *
     * <p>只读制品自身：描述符内容、条目清单、类文件里的常量池与类级注解。不调用任何上游加载器。
     *
     * <p>没有实例级证据的入口：与 {@link #select(SourceJar, InstanceEvidence)} 等价于「实例这一级是空的」，
     * 结论完全由字节证据决定。{@code host/LoaderPipeline} 目前走的还是这条。
     */
    public static Selection select(SourceJar jar) throws IOException {
        return select(jar, Optional.empty());
    }

    /**
     * 带实例级证据的判定：<b>实例元数据 &gt; 字节证据</b>的第一级就落在这里。
     *
     * <p>什么时候实例说得比制品响：同一个制品里两份描述符都被代码实质化、modId 又相同（YACL 那种
     * 三份描述符的制品），字节证据只回答「两侧都有代码」，回答不了「这份 jar 该按哪一侧装」——
     * 后者只有「它来自哪个加载器实例」能答。所以这一级只在两处生效：
     *
     * <ol>
     *   <li>{@code evidence.source()} 不是 {@link InstanceEvidence.Source#UNKNOWN}（判不出来就等于没有证据，
     *       不许拿一个占位家族去猜）；</li>
     *   <li>它指的那个家族在同一份制品里确实被实质化了（否则那是「实例说 Forge、制品只有 Fabric 代码」，
     *       该落回字节证据并在痕迹里写明，不许按家族硬装）。</li>
     * </ol>
     *
     * <p><b>这一级不解决「两份不同 modId 都实质化」的歧义</b>（{@link Ambiguous}）：实例证据回答的是
     * 「这份制品该按哪个加载器装」，回答不了「里面这两个 modId 是不是同一个模组」。那种情况仍然拒绝。
     */
    public static Selection select(SourceJar jar, InstanceEvidence evidence) throws IOException {
        return select(jar, Optional.of(Objects.requireNonNull(evidence, "实例证据为 null：判不出来请用 unknown()")));
    }

    private static Selection select(SourceJar jar, Optional<InstanceEvidence> instance) throws IOException {
        List<Claim> claims = new ArrayList<>();
        if (jar.has(FABRIC_DESCRIPTOR)) {
            claims.add(fabric(jar));
        }
        if (jar.has(NEOFORGE_DESCRIPTOR)) {
            claims.add(toml(jar, Format.NEOFORGE, NEOFORGE_DESCRIPTOR));
        }
        if (jar.has(FORGE_DESCRIPTOR)) {
            claims.add(toml(jar, Format.FORGE, FORGE_DESCRIPTOR));
        }
        if (claims.isEmpty()) {
            return new Unsubstantiated(
                    List.of(),
                    "制品里没有 " + FABRIC_DESCRIPTOR + "、" + NEOFORGE_DESCRIPTOR + "、" + FORGE_DESCRIPTOR
                            + " 任何一份：没有任何可判定的来源加载器声明",
                    List.of());
        }
        List<Claim> substantive = claims.stream()
                .filter(Claim::substantiated)
                .sorted(Comparator.comparing(Claim::format))
                .toList();
        // 实例这一级：只在「来路不是 UNKNOWN」且「它指的家族确实被实质化」时参与，
        // 两条都不满足就等于这一级没说话（不拿占位家族猜，按家族硬装会把正常制品判死）。
        Optional<Claim> byInstance = instance
                .filter(evidence -> evidence.source() != InstanceEvidence.Source.UNKNOWN)
                .flatMap(evidence -> substantive.stream()
                        .filter(claim -> claim.format() == evidence.family())
                        .findFirst());
        if (substantive.isEmpty()) {
            return new Unsubstantiated(
                    claims,
                    "有描述符，但没有任何一份被 jar 里的代码实质化：" + describeAll(claims),
                    List.of());
        }
        if (substantive.size() == 1) {
            Claim chosen = substantive.get(0);
            List<String> notes = new ArrayList<>();
            for (Claim other : claims) {
                if (!other.equals(chosen)) {
                    notes.add("METADATA_STUB_IGNORED stub=" + other.format().label() + " id=" + other.declaredId()
                            + " descriptor=" + other.descriptor() + " reason=" + other.evidence());
                }
            }
            return new Chosen(chosen.format(), claims, false, notes);
        }
        Set<String> ids = new TreeSet<>();
        for (Claim claim : substantive) {
            ids.add(claim.declaredId());
        }
        Claim chosen = byInstance.orElse(substantive.get(0));
        if (ids.size() == 1) {
            List<String> notLoaded = substantive.stream()
                    .filter(claim -> !claim.equals(chosen))
                    .map(claim -> claim.format().label())
                    .toList();
            // 实例证据参与过就写下来（它是最硬的一级，事后要能回答「这次是谁定的」）；
            // 没参与时这一行与从前逐字一致，既有结论不受影响。
            String decidedBy = byInstance.isPresent() ? " decidedBy=instance" : "";
            return new Chosen(
                    chosen.format(),
                    claims,
                    true,
                    List.of("HYBRID_FORMAT_CHOSEN format=" + chosen.format().label() + " id=" + chosen.declaredId()
                            + " notLoaded=" + notLoaded + " entrypoints=" + chosen.entrypoints() + decidedBy));
        }
        List<String> parts = new ArrayList<>();
        for (Claim claim : substantive) {
            parts.add(claim.format().label() + "(id=" + claim.declaredId() + ", " + claim.descriptor() + ")");
        }
        return new Ambiguous(
                claims,
                "同一个制品里有两份以上被代码实质化的加载器声明，且 modId 不同：" + String.join(" 与 ", parts)
                        + "：按哪一份转换都会把另一份的声明当成不存在，不许猜",
                List.of());
    }

    /**
     * 判不了或判成冲突时的拒绝记录：<b>判定只有一份实现，拒绝理由也只有一份实现</b>。
     *
     * <p>来由：这套判据一度有两处产出（{@code NestedModules} 与装配层各建一条），detail 写法随之分叉，
     * 一条误杀因此在报表里长成两种样子。现在两个调用点都从这里取。
     *
     * @param jar       被判定的制品（外层或某一层内嵌）
     * @param selection 判定结果；{@link Chosen} 没有拒绝
     */
    public static Optional<LoadRefusal> refusalFor(SourceJar jar, Selection selection) {
        if (selection instanceof Ambiguous ambiguous) {
            List<String> locations = ambiguous.claims().stream()
                    .filter(Claim::substantiated)
                    .map(claim -> claim.descriptor() + "(id=" + claim.declaredId() + ")")
                    .toList();
            return Optional.of(Refusals.refuse(new FailureClassifier.Draft(
                    "MOD_METADATA_AMBIGUOUS",
                    jar.fileName(),
                    "CLS-006",
                    ambiguous.detail(),
                    new Attribution.SingleModArtifact(jar.fileName(), METADATA_SPEC, locations))));
        }
        if (selection instanceof Unsubstantiated unsubstantiated) {
            return Optional.of(Refusals.refuse(new FailureClassifier.Draft(
                    "MOD_METADATA_MISSING",
                    jar.fileName(),
                    "CLS-006",
                    unsubstantiated.detail() + "（在 " + jar.entryNames().size() + " 个条目里核过 "
                            + FABRIC_DESCRIPTOR + "、" + NEOFORGE_DESCRIPTOR + "、" + FORGE_DESCRIPTOR + "）",
                    new Attribution.SingleModArtifact(
                            jar.fileName(),
                            METADATA_SPEC,
                            List.of(FABRIC_DESCRIPTOR, NEOFORGE_DESCRIPTOR, FORGE_DESCRIPTOR)))));
        }
        return Optional.empty();
    }

    /** 逐条结论的一行人话，供启动摘要与拒绝理由复用。 */
    public static List<String> describe(Selection selection) {
        List<String> lines = new ArrayList<>();
        for (Claim claim : selection.claims()) {
            lines.add((claim.substantiated() ? "SUBSTANTIATED " : "NOT_SUBSTANTIATED ")
                    + claim.format().label() + " descriptor=" + claim.descriptor() + " id=" + claim.declaredId()
                    + " evidence=" + claim.evidence());
        }
        lines.addAll(selection.notes());
        return List.copyOf(lines);
    }

    private static String describeAll(List<Claim> claims) {
        List<String> parts = new ArrayList<>();
        for (Claim claim : claims) {
            parts.add(claim.format().label() + "(" + claim.descriptor() + "：" + claim.evidence() + ")");
        }
        return String.join("；", parts);
    }

    /** Fabric 侧：entrypoint 类在制品里，且 jar 引用了 {@code net/fabricmc}。 */
    private static Claim fabric(SourceJar jar) throws IOException {
        JsonNode root = JSON.readTree(jar.requireEntry(FABRIC_DESCRIPTOR));
        String id = root.path("id").asText("");
        JsonNode entrypoints = root.path("entrypoints");
        Set<String> classes = new TreeSet<>();
        Set<String> keys = new TreeSet<>();
        Set<String> preLaunchOnly = new TreeSet<>();
        if (entrypoints.isObject()) {
            entrypoints.fieldNames().forEachRemaining(key -> {
                keys.add(key);
                for (String name : entrypointClassNames(entrypoints.path(key))) {
                    String entry = name.replace('.', '/') + ".class";
                    classes.add(entry);
                    if (key.equals("preLaunch")) {
                        preLaunchOnly.add(entry);
                    }
                }
            });
        }
        Set<String> available = availableEntries(jar);
        Set<String> present = new TreeSet<>();
        for (String entry : classes) {
            if (available.contains(entry)) {
                present.add(entry);
            }
        }
        // 只有一个 preLaunch 入口的制品不算实质化：preLaunch 是作者用来「先打一行报错」的钩子，
        // 它不注册任何游戏内容。journeymap 的桩正是这个形态（class 存在，net/fabricmc 引用 1 个）。
        Set<String> live = new TreeSet<>(present);
        live.removeAll(preLaunchOnly);
        // 实质化对象是「描述符里任何一类声明所指的实体」，不只是入口点：语言适配器库、纯 mixin 库、
        // 只提供 API 的库都可能一条 entrypoint 都不声明，它们的实体在 mixins / languageAdapters /
        // accessWidener 里。只有全部落空才判「没被实质化」。
        Set<String> mixinClasses = new TreeSet<>();
        int mixinConfigs = 0;
        for (String configEntry : mixinConfigEntries(root, jar)) {
            mixinConfigs++;
            mixinClasses.addAll(mixinClassesOf(jar, configEntry));
        }
        // 注意顺序：mixinClassesOf 只读顶层配置，判定存在性时同样走 availableEntries。
        Set<String> mixinPresent = new TreeSet<>();
        for (String entry : mixinClasses) {
            if (available.contains(entry)) {
                mixinPresent.add(entry);
            }
        }
        List<String> adapters = new ArrayList<>();
        JsonNode declaredAdapters = root.path("languageAdapters");
        if (declaredAdapters.isObject()) {
            declaredAdapters
                    .fieldNames()
                    .forEachRemaining(key -> adapters.add(declaredAdapters.path(key).asText()));
        }
        Set<String> adaptersPresent = new TreeSet<>();
        for (String adapter : adapters) {
            String entry = adapter.replace('.', '/') + ".class";
            if (available.contains(entry)) {
                adaptersPresent.add(entry);
            }
        }
        String accessWidener = root.path("accessWidener").asText("");
        boolean accessWidenerPresent = !accessWidener.isEmpty() && available.contains(accessWidener);
        // 打包型制品（Fabric API 这种）把模块放在嵌套 jar 里，外层描述符一条入口点都不声明。
        boolean bundle = keys.isEmpty() && hasNestedDescriptor(jar);
        int references = countFabricApiReferences(jar);

        List<String> evidence = new ArrayList<>();
        evidence.add("entrypoints " + (classes.isEmpty()
                ? "未声明"
                : present.size() + "/" + classes.size() + " 个类在制品里（其中能落地到游戏的 " + live.size() + " 个）"));
        evidence.add("mixins " + (mixinConfigs == 0
                ? "未声明"
                : mixinConfigs + " 份配置列出的 " + mixinPresent.size() + "/" + mixinClasses.size() + " 个类在制品里"));
        evidence.add("languageAdapters " + (adapters.isEmpty()
                ? "未声明"
                : adaptersPresent.size() + "/" + adapters.size() + " 个适配器类在制品里"));
        evidence.add("accessWidener "
                + (accessWidener.isEmpty() ? "未声明" : (accessWidenerPresent ? "文件在制品里" : "声明的文件不在制品里")));
        evidence.add(references == 0
                ? "jar 内零 " + FABRIC_API_PACKAGE + " 引用"
                : "jar 内 " + references + " 个类引用 " + FABRIC_API_PACKAGE);

        // 判据只抓「桩」这一种形态，不要求「必须落地某一类」：
        // 一个合法模组可以一条 entrypoint、一份 mixin、一个适配器都不声明（纯资源/纯数据模组），
        // 也可能整包不引用 net/fabricmc（只靠 mixin 改原版行为、没有任何 Fabric API 调用）。
        // 把这些都判成「没被实质化」是误杀——真实教训：单 jar 的普通 fabric 制品被判
        // MOD_DEFECT/MOD_METADATA_MISSING，一条根因连带 11 个用例挂掉，连 preflight 的用例都上不了场。
        //
        // 桩的判别力来自「唯一声明的入口点只有 preLaunch」：preLaunch 是作者用来先打一行报错的钩子，
        // 它不注册任何游戏内容，而 journeymap 那种冒充件正是这个形态。除此之外一律算实质化。
        boolean onlyPreLaunch = keys.size() == 1 && keys.contains("preLaunch");
        boolean landed = !live.isEmpty() || !mixinPresent.isEmpty() || !adaptersPresent.isEmpty()
                || accessWidenerPresent || bundle;
        // 「指了东西却一个都不在制品里」就是桩：冒充件（forge 制品里塞一份 fabric.mod.json）正是这个形态，
        // 它的入口点类根本不存在。只看「有没有非 preLaunch 的键」会把这种桩判成实质化，于是两份描述符
        // 同时成立、正常的 Forge 制品被拒成 MOD_METADATA_AMBIGUOUS。
        boolean declaresCode = !classes.isEmpty() || !mixinClasses.isEmpty() || !adapters.isEmpty()
                || !accessWidener.isEmpty();
        // 一个都没指（纯资源/纯数据模组）：无从否定，算实质化；指了就必须有落地的实体。
        boolean substantiated = declaresCode ? landed : !onlyPreLaunch;
        return new Claim(
                Format.FABRIC,
                FABRIC_DESCRIPTOR,
                id,
                substantiated,
                String.join("，", evidence),
                List.copyOf(live));
    }

    /**
     * 描述符声明的 mixin 配置文件条目：{@code mixins} 既可以是字符串也可以是字符串数组。
     *
     * <p>只取制品里真实存在的配置文件——声明了却不带是制品缺陷，由转换器自己的缺口记，
     * 这里不重复判定。
     */
    private static List<String> mixinConfigEntries(JsonNode root, SourceJar jar) {
        List<String> entries = new ArrayList<>();
        JsonNode declared = root.path("mixins");
        List<String> names = new ArrayList<>();
        if (declared.isTextual()) {
            names.add(declared.asText());
        } else if (declared.isArray()) {
            for (JsonNode item : declared) {
                if (item.isTextual()) {
                    names.add(item.asText());
                } else if (item.isObject() && item.path("config").isTextual()) {
                    names.add(item.path("config").asText());
                }
            }
        }
        for (String name : names) {
            if (jar.has(name)) {
                entries.add(name);
            }
        }
        return entries;
    }

    /** 一份 mixin 配置里列出的混合类（内部名 + .class），{@code mixins}/{@code client}/{@code server} 三个键。 */
    /**
     * 制品里「能找到的条目」：顶层条目 + 每个直接嵌套 jar 自己的条目。
     *
     * <p>为什么必须搜嵌套：Fabric 的 JiJ（jar-in-jar）把模组代码放进 {@code META-INF/jars/*.jar}
     * 是合法且常见的形态，只在顶层查会把这类正常制品判成「描述符里的实体一个都不在制品里」——
     * 那是误杀，性质比缺口更贵。深度只下探一层，和 {@code NestedModules} 的既定限制一致。
     *
     * <p>{@code SourceJar.has} 自己只查当前视图（{@code base + entry}），嵌套条目在
     * {@code <nested>!/} 前缀下，所以顶层查表命中不了嵌套内容——这一层必须显式摊平。
     */
    private static Set<String> availableEntries(SourceJar jar) throws IOException {
        Set<String> available = new TreeSet<>(jar.entryNames());
        for (String nested : jar.nestedJars()) {
            Optional<SourceJar> view = jar.sub(nested);
            if (view.isPresent()) {
                available.addAll(view.get().entryNames());
            }
        }
        return available;
    }

    private static Set<String> mixinClassesOf(SourceJar jar, String configEntry) throws IOException {
        Set<String> classes = new TreeSet<>();
        JsonNode config = JSON.readTree(jar.requireEntry(configEntry));
        // 包的两种书写（点分与内部名）在真实制品里都出现过；制品条目一律是内部名，
        // 所以这里统一成斜杠——否则「mixin 类在不在制品里」永远查不到，判据静默失效。
        String packageName = config.path("package").asText("").replace('.', '/');
        for (String key : List.of("mixins", "client", "server")) {
            JsonNode list = config.path(key);
            if (!list.isArray()) {
                continue;
            }
            for (JsonNode item : list) {
                if (item.isTextual()) {
                    classes.add((packageName.isEmpty() ? "" : packageName + "/") + item.asText().replace('.', '/') + ".class");
                }
            }
        }
        return classes;
    }

    /** 嵌套 jar 里有没有自己的 {@code fabric.mod.json}：打包型制品（Fabric API 这一类）的判据。 */
    private static boolean hasNestedDescriptor(SourceJar jar) throws IOException {
        for (String nestedPath : jar.nestedJars()) {
            Optional<SourceJar> nested = jar.sub(nestedPath);
            if (nested.isPresent() && nested.get().has(FABRIC_DESCRIPTOR)) {
                return true;
            }
        }
        return false;
    }

    /** 一个 entrypoint 槽位的值：字符串或字符串数组，取里面的类名。 */
    private static List<String> entrypointClassNames(JsonNode slot) {
        List<String> names = new ArrayList<>();
        if (slot.isTextual()) {
            names.add(slot.asText());
        } else if (slot.isArray()) {
            for (JsonNode item : slot) {
                if (item.isTextual()) {
                    names.add(item.asText());
                }
            }
        }
        return names;
    }

    /**
     * 数一遍有几个类文件引用了 {@code net/fabricmc}（常量池里的内部名就是纯 ASCII）。
     *
     * <p>打包型制品（Fabric API）的模块全在嵌套 jar 里，外层一个引用都没有——外层数不到就把嵌套 jar
     * 也算上，否则一件货真价实的 Fabric API 会因为「外层零引用」被判成桩。
     */
    private static int countFabricApiReferences(SourceJar jar) throws IOException {
        int count = countReferencesIn(jar);
        for (String nestedPath : jar.nestedJars()) {
            Optional<SourceJar> nested = jar.sub(nestedPath);
            if (nested.isPresent()) {
                count += countReferencesIn(nested.get());
            }
        }
        return count;
    }

    private static int countReferencesIn(SourceJar jar) throws IOException {
        byte[] marker = FABRIC_API_PACKAGE.getBytes(StandardCharsets.US_ASCII);
        int count = 0;
        for (String entry : new TreeSet<>(jar.entryNames())) {
            if (!entry.endsWith(".class")) {
                continue;
            }
            if (contains(jar.requireEntry(entry), marker)) {
                count++;
            }
        }
        return count;
    }

    private static boolean contains(byte[] haystack, byte[] needle) {
        for (int start = 0; start + needle.length <= haystack.length; start++) {
            boolean same = true;
            for (int offset = 0; offset < needle.length; offset++) {
                if (haystack[start + offset] != needle[offset]) {
                    same = false;
                    break;
                }
            }
            if (same) {
                return true;
            }
        }
        return false;
    }

    /** Forge / NeoForge 侧：{@code [[mods]]} 声明了 modId，且制品里有 {@code @Mod} 类。 */
    private static Claim toml(SourceJar jar, Format format, String descriptor) throws IOException {
        String text = new String(jar.requireEntry(descriptor), StandardCharsets.UTF_8);
        Optional<String> id = firstModsTableId(text);
        Set<String> annotated = modAnnotatedClasses(jar);
        List<String> evidence = new ArrayList<>();
        evidence.add(id.map(value -> "[[mods]] 声明 modId=" + value).orElse("没有可读的 [[mods]] modId"));
        evidence.add(annotated.isEmpty() ? "制品里没有 @Mod 类" : "制品里有 " + annotated.size() + " 个 @Mod 类");
        // Forge 侧的实质化对象不止 @Mod：主类可以由 mods.toml 声明、实现放在别的类里，
        // 也可以在 META-INF/services 里声明服务实现。把「没有 @Mod 类」判成「没被实质化」会把
        // 这类正常形态拒成 MOD_METADATA_MISSING，正确的结论是转换器自己的 FORGE_ENTRYPOINT_ABSENT。
        // 所以这里的判据是「描述符真的声明了 modId」，@Mod 只在证据里出现。
        return new Claim(
                format, descriptor, id.orElse(""), id.isPresent(),
                String.join("，", evidence), List.of());
    }

    /** {@code [[mods]]} 表里的第一个 {@code modId}；没有就空。 */
    private static Optional<String> firstModsTableId(String text) {
        boolean inMods = false;
        for (String rawLine : text.split("\n", -1)) {
            String line = stripComment(rawLine).trim();
            if (line.isEmpty()) {
                continue;
            }
            if (line.startsWith("[")) {
                inMods = line.equals("[[mods]]");
                continue;
            }
            if (!inMods) {
                continue;
            }
            int equals = line.indexOf('=');
            if (equals < 0) {
                continue;
            }
            if (!line.substring(0, equals).trim().equals("modId")) {
                continue;
            }
            String value = line.substring(equals + 1).trim();
            if (value.length() >= 2 && (value.charAt(0) == '"' || value.charAt(0) == '\'')) {
                value = value.substring(1, value.length() - 1);
            }
            if (!value.isEmpty()) {
                return Optional.of(value);
            }
        }
        return Optional.empty();
    }

    private static String stripComment(String line) {
        int hash = line.indexOf('#');
        return hash < 0 ? line : line.substring(0, hash);
    }

    /** 制品里带 {@code @Mod} 类级注解的类（内部名，已排序）。 */
    private static Set<String> modAnnotatedClasses(SourceJar jar) throws IOException {
        Set<String> annotated = new LinkedHashSet<>();
        for (String entry : new TreeSet<>(jar.entryNames())) {
            if (!entry.endsWith(".class")) {
                continue;
            }
            boolean[] found = {false};
            new ClassReader(jar.requireEntry(entry))
                    .accept(
                            new ClassVisitor(Opcodes.ASM9) {
                                @Override
                                public org.objectweb.asm.AnnotationVisitor visitAnnotation(
                                        String descriptor, boolean visible) {
                                    if (MOD_ANNOTATIONS.contains(descriptor)) {
                                        found[0] = true;
                                    }
                                    return null;
                                }
                            },
                            ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            if (found[0]) {
                annotated.add(entry);
            }
        }
        return annotated;
    }
}
