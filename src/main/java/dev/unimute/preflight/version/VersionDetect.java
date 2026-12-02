package dev.unimute.preflight.version;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.unimute.convert.DescriptorVersion;
import dev.unimute.depend.VersionRange;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 版本自动检测：一件制品该打哪几张表，由**它自己的声明**回答，字节码只用来定命名空间。
 *
 * <p>三条口径，每条都带证据行，不给「检测结果：1.20.1」这种没有出处的话：
 *
 * <ol>
 *   <li><b>描述符是主证据</b>：{@code fabric.mod.json} 的 {@code depends.minecraft}、
 *       {@code META-INF/mods.toml} 的 {@code minecraftVersion} 或 {@code modId="minecraft"} 依赖行。
 *       多份描述符是跨平台制品的正常形态，全部记下来，不挑一份装作只有一份；</li>
 *   <li><b>区间求值只有一份</b>：直接调 {@link VersionRange#evaluate(String, String)}，
 *       本类不解析版本号、不比较范围——两份求值器就会有两个答案；</li>
 *   <li><b>没声明 ≠ 读不懂</b>：键不存在 ⇒ 无约束（所有已知版本都是候选）；
 *       区间解析不了 ⇒ {@code UNCERTAIN}，不猜、也不放行。</li>
 * </ol>
 *
 * <p>命名空间从字节码推断：intermediary 表里的类名形如 {@code class_310}、成员形如 {@code method_1550}；
 * SRG 的成员形如 {@code m_20194_}（1.20.1 的 Forge 制品就是这一形态）。类名与成员名都不带这些形态时，
 * 按官方名（mojmap / 未混淆）处理。
 */
public final class VersionDetect {

    /** 候选版本的判定档位。 */
    public enum Fit {
        /** 声明明确覆盖这个版本。 */
        IN_RANGE,
        /** 声明明确不覆盖。 */
        OUT_OF_RANGE,
        /** 求值器判不了（范围语法读不懂、版本限定符不可比）：既不进候选也不排除。 */
        UNCERTAIN,
        /** 制品没有声明任何 MC 约束。 */
        UNCONSTRAINED
    }

    /**
     * 一次检测的结论。
     *
     * @param descriptors 找到的描述符条目（可能多份）
     * @param declaredRange 声明里的 MC 区间原文；没有声明就是 {@link java.util.Optional#empty()}
     * @param fits     每个已知版本一档
     * @param candidates 候选版本（{@link Fit#IN_RANGE} 与 {@link Fit#UNCONSTRAINED} 的并集）
     * @param namespace 推断出的命名空间
     * @param evidence 证据行：每条结论一行
     */
    public record Detection(List<String> descriptors, String declaredRange, Map<String, Fit> fits,
            List<String> candidates, String namespace, List<String> evidence) {
        public Detection {
            descriptors = List.copyOf(descriptors);
            fits = Map.copyOf(fits);
            candidates = List.copyOf(candidates);
            evidence = List.copyOf(evidence);
        }
    }

    private static final Pattern INTERMEDIARY_CLASS = Pattern.compile("^class_\\d+$");
    private static final Pattern SRG_MEMBER = Pattern.compile("^[mf]_\\d+_$");
    private static final Pattern INTERMEDIARY_MEMBER = Pattern.compile("^method_\\d+$|^field_\\d+$");
    private static final String MINECRAFT_PACKAGE = "net/minecraft/";

    /** 描述符条目，顺序固定：证据行与候选表都按这个顺序产出，与压缩包里条目的物理顺序无关。 */
    private static final List<String> DESCRIPTORS =
            List.of("fabric.mod.json", "META-INF/neoforge.mods.toml", "META-INF/mods.toml");

    private VersionDetect() {}

    /**
     * 检测一件制品：哪些版本是候选、凭什么。
     *
     * @param artifact 制品
     * @param tables   表集合（候选版本只在它的 lineage 里挑——表没有的版本我们答不了）
     */
    public static Detection detect(Path artifact, VersionTables tables) throws IOException {
        List<String> evidence = new ArrayList<>();
        Map<String, String> texts = descriptorTexts(artifact);
        Map<String, String> declared = declaredRanges(texts, evidence);
        loaderConstraints(texts, evidence);

        String declaredRange = null;
        for (String range : declared.values()) {
            if (declaredRange == null) {
                declaredRange = range;
            }
        }

        Map<String, Fit> fits = new LinkedHashMap<>();
        List<String> candidates = new ArrayList<>();
        for (String version : tables.lineage()) {
            Fit fit = fit(version, declared.values(), evidence);
            fits.put(version, fit);
            if (fit == Fit.IN_RANGE || fit == Fit.UNCONSTRAINED) {
                candidates.add(version);
            }
        }

        String namespace = inferNamespace(ArtifactScan.scan(artifact), evidence);
        return new Detection(new ArrayList<>(new TreeSet<>(texts.keySet())), declaredRange, fits, candidates,
                namespace, evidence);
    }

    private static Fit fit(String version, Iterable<String> ranges, List<String> evidence) {
        boolean any = false;
        boolean uncertain = false;
        boolean matched = false;
        for (String range : ranges) {
            any = true;
            VersionRange.Match match = VersionRange.evaluate(range, version);
            evidence.add("range-check version=" + version + " range=" + range + " verdict=" + match);
            if (match == VersionRange.Match.MATCHES) {
                matched = true;
            } else if (match == VersionRange.Match.UNCERTAIN) {
                uncertain = true;
            }
        }
        if (!any) {
            return Fit.UNCONSTRAINED;
        }
        if (matched) {
            return Fit.IN_RANGE;
        }
        return uncertain ? Fit.UNCERTAIN : Fit.OUT_OF_RANGE;
    }

    private static Map<String, String> declaredRanges(Map<String, String> texts, List<String> evidence)
            throws IOException {
        Map<String, String> ranges = new LinkedHashMap<>();
        for (String name : DESCRIPTORS) {
            if (texts.containsKey(name)) {
                String text = texts.get(name);
                evidence.add("descriptor=" + name + " bytes=" + text.length());
                declaredRange(name, text).ifPresentOrElse(
                        range -> {
                            ranges.put(name, range);
                            evidence.add("declared " + name + " → " + range);
                        },
                        () -> evidence.add("declared " + name + ": 没有 MC 版本键（未声明，不是读不懂）"));
            } else {
                evidence.add("descriptor=" + name + ": 制品里没有这份描述符（该族未声明，不是读不懂）");
            }
        }
        return ranges;
    }

    /** 制品里的描述符原文：只认 {@link #DESCRIPTORS} 里的名字，按条目名取；缺哪份就是哪份不在，不填默认值。 */
    private static Map<String, String> descriptorTexts(Path artifact) throws IOException {
        Map<String, String> texts = new LinkedHashMap<>();
        try (ZipFile jar = new ZipFile(artifact.toFile())) {
            for (Enumeration<? extends ZipEntry> entries = jar.entries(); entries.hasMoreElements(); ) {
                ZipEntry entry = entries.nextElement();
                if (DESCRIPTORS.contains(entry.getName())) {
                    try (InputStream stream = jar.getInputStream(entry)) {
                        texts.put(entry.getName(), new String(stream.readAllBytes(), StandardCharsets.UTF_8));
                    }
                }
            }
        }
        return texts;
    }

    /** 一份描述符里的 MC 区间原文：{@code fabric.mod.json} 取 {@code depends.minecraft}，其余按 TOML 的版本键取。 */
    private static Optional<String> declaredRange(String name, String text) throws IOException {
        if ("fabric.mod.json".equals(name)) {
            return fabricMinecraftRange(text);
        }
        return DescriptorVersion.minecraftRange(text);
    }

    /**
     * {@code fabric.mod.json} 的 {@code depends.minecraft}：可以是字符串，也可以是字符串数组。
     *
     * <p>只做「取原文」这件事，不判断语义——语义归 {@link VersionRange}。
     */
    private static Optional<String> fabricMinecraftRange(String json) throws IOException {
        JsonNode minecraft = new ObjectMapper().readTree(json).path("depends").get("minecraft");
        List<String> parts = new ArrayList<>();
        Optional.ofNullable(minecraft).ifPresent(node -> {
            if (node.isArray()) {
                node.forEach(child -> parts.add(child.asText()));
            } else if (node.isTextual()) {
                parts.add(node.asText());
            }
        });
        return parts.isEmpty() ? Optional.empty() : Optional.of(String.join(", ", parts));
    }

    /**
     * 命名空间推断：只数 **{@code net/minecraft/} 下的类引用**，按占多数的名字形态判档。
     *
     * <p>三条口径，每条都是被真语料改出来的（matrix 上八件制品的计数在证据行里）：
     *
     * <ol>
     *   <li><b>只数 MC 包的引用</b>：库类才是噪音源。sodium 的 intermediary 件里官方名引用有 1324 条、
     *       {@code class_N} 只有 794 条——那 1324 条几乎全来自 {@code com.mojang.*} 与自带依赖，
     *       把「类名首字母大写」当官方名计数，一件 intermediary 制品会被判成 mojmap，然后它每一条
     *       引用都报「不存在」。收窄到 {@code net/minecraft/} 之后，同一件是 794 比 0；</li>
     *   <li><b>占多数，而不是「命中即赢」</b>：1.21 的 NeoForge 制品（lithium 0.15.4）里夹着 3 条
     *       {@code method_N} 残留，命中即赢会把整件判成 intermediary；改判后是 0 比 1620；</li>
     *   <li><b>制品自己的类不算</b>：它们永远是人写的名字，算进去同样是给官方名刷票。</li>
     * </ol>
     *
     * <p>四格计数全部写进证据行；打平或全零时答 {@code unknown}，不默认成官方名——默认成官方名会让
     * 所有 intermediary 制品被判成「每一条引用都不存在」。
     */
    private static String inferNamespace(ArtifactScan.Result scan, List<String> evidence) {
        int intermediaryClasses = 0;
        int officialClasses = 0;
        int intermediaryMembers = 0;
        int srgMembers = 0;
        for (ArtifactScan.Ref ref : scan.refs()) {
            String owner = ref.owner();
            if (owner != null && owner.startsWith(MINECRAFT_PACKAGE) && !scan.ownClasses().contains(owner)) {
                String simple = owner.substring(owner.lastIndexOf('/') + 1);
                if (INTERMEDIARY_CLASS.matcher(simple).matches()) {
                    intermediaryClasses++;
                } else if (!simple.isEmpty() && Character.isUpperCase(simple.charAt(0))) {
                    officialClasses++;
                }
            }
            String member = ref.member();
            if (member != null && INTERMEDIARY_MEMBER.matcher(member).matches()) {
                intermediaryMembers++;
            }
            if (member != null && SRG_MEMBER.matcher(member).matches()) {
                srgMembers++;
            }
        }
        evidence.add("namespace-signals mc.class.intermediary=" + intermediaryClasses
                + " mc.class.official=" + officialClasses
                + " intermediary.member=" + intermediaryMembers
                + " srg.member=" + srgMembers
                + " own.classes=" + scan.ownClasses().size());
        if (srgMembers > 0 && srgMembers > intermediaryMembers) {
            return "srg";
        }
        if (intermediaryClasses > officialClasses) {
            return "intermediary";
        }
        if (officialClasses > intermediaryClasses) {
            return "mojmap";
        }
        if (intermediaryMembers > srgMembers) {
            return "intermediary";
        }
        if (srgMembers > 0) {
            return "srg";
        }
        return "unknown";
    }

    /**
     * 加载器约束：{@code [[dependencies.<modid>]]} 里指向 {@code neoforge} / {@code forge} 的版本要求。
     *
     * <p>它<b>不</b>回答「该打哪张表」：这条约束写的是加载器版本号，换算成 MC 版本要一张
     * 「加载器号 → MC 版本」的映射表，而那张表还没进 {@link VersionTables}。所以只把原文记成证据行，
     * 让「没有 MC 约束」与「约束写在加载器那一侧」在报表里分得开——不换算出候选版本，也不因为换算不了
     * 就说不兼容。
     */
    private static void loaderConstraints(Map<String, String> texts, List<String> evidence) {
        for (String name : DESCRIPTORS) {
            if (texts.containsKey(name) && name.endsWith(".toml")) {
                for (String loader : List.of("neoforge", "forge")) {
                    DescriptorVersion.loaderDependency(texts.get(name), loader)
                            .ifPresent(dependency -> evidence.add("loader-constraint descriptor=" + name
                                    + " modId=" + dependency.modId() + " versionRange="
                                    + dependency.versionRange() + " unmapped=loader-version（加载器版本，不是 MC 版本；"
                                    + "映射表未提供，不换算候选版本）"));
                }
            }
        }
    }

    /** 报表用的一行汇总：结论 + 最有力的那几条证据。 */
    public static String summary(Detection detection) {
        TreeSet<String> counts = new TreeSet<>();
        for (Fit fit : detection.fits().values()) {
            counts.add(fit.name());
        }
        List<String> signals = new ArrayList<>();
        for (String line : detection.evidence()) {
            if (line.startsWith("namespace-signals") || line.startsWith("loader-constraint")) {
                signals.add(line);
            }
        }
        return "detect descriptors=" + detection.descriptors()
                + " range=" + (detection.declaredRange() == null ? "(未声明)" : detection.declaredRange())
                + " namespace=" + detection.namespace()
                + " candidates=" + detection.candidates()
                + " fits=" + counts
                + " signals=" + signals;
    }
}
