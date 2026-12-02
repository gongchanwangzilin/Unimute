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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

    private VersionDetect() {}

    /**
     * 检测一件制品：哪些版本是候选、凭什么。
     *
     * @param artifact 制品
     * @param tables   表集合（候选版本只在它的 lineage 里挑——表没有的版本我们答不了）
     */
    public static Detection detect(Path artifact, VersionTables tables) throws IOException {
        List<String> evidence = new ArrayList<>();
        Map<String, String> declared = declaredRanges(artifact, evidence);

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
        return new Detection(new ArrayList<>(declared.keySet()), declaredRange, fits, candidates, namespace, evidence);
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

    /** 描述符条目 → 声明里的 MC 区间原文。多份都读，不做「挑一份」的裁决。 */
    private static Map<String, String> declaredRanges(Path artifact, List<String> evidence) throws IOException {
        Map<String, String> ranges = new LinkedHashMap<>();
        try (ZipFile jar = new ZipFile(artifact.toFile())) {
            String fabric = entryText(jar, "fabric.mod.json");
            if (fabric != null) {
                evidence.add("descriptor=fabric.mod.json bytes=" + fabric.length());
                String range = fabricMinecraftRange(fabric);
                if (range != null) {
                    ranges.put("fabric.mod.json", range);
                    evidence.add("declared fabric.mod.json depends.minecraft=" + range);
                } else {
                    evidence.add("declared fabric.mod.json: 没有 depends.minecraft（未声明，不是读不懂）");
                }
            }
            for (String name : List.of("META-INF/neoforge.mods.toml", "META-INF/mods.toml")) {
                String toml = entryText(jar, name);
                if (toml == null) {
                    continue;
                }
                evidence.add("descriptor=" + name + " bytes=" + toml.length());
                String range = DescriptorVersion.minecraftRange(toml).orElse(null);
                if (range != null) {
                    ranges.put(name, range);
                    evidence.add("declared " + name + " minecraft=" + range);
                } else {
                    evidence.add("declared " + name + ": 没有 minecraft 版本键（未声明，不是读不懂）");
                }
            }
        }
        return ranges;
    }

    /**
     * {@code fabric.mod.json} 的 {@code depends.minecraft}：可以是字符串，也可以是字符串数组。
     *
     * <p>只做「取原文」这件事，不判断语义——语义归 {@link VersionRange}。
     */
    private static String fabricMinecraftRange(String json) throws IOException {
        JsonNode root = new ObjectMapper().readTree(json);
        JsonNode depends = root.path("depends");
        JsonNode minecraft = depends.get("minecraft");
        if (minecraft == null) {
            return null;
        }
        if (minecraft.isTextual()) {
            return minecraft.asText();
        }
        List<String> parts = new ArrayList<>();
        if (minecraft.isArray()) {
            for (JsonNode node : minecraft) {
                parts.add(node.asText());
            }
        }
        return parts.isEmpty() ? null : String.join(", ", parts);
    }

    private static String entryText(ZipFile jar, String name) throws IOException {
        ZipEntry entry = jar.getEntry(name);
        if (entry == null) {
            return null;
        }
        try (InputStream stream = jar.getInputStream(entry)) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /**
     * 命名空间推断：按**字节码里出现的名字形态**计数，取最有力的那一档。
     *
     * <p>三档互斥且都写进证据行：intermediary 类名 {@code class_N}、SRG 成员 {@code m_N_}、
     * 其余按官方名。计数不到任何一格时记「没有可判证据」，不默认成官方名——
     * 默认成官方名会让所有 intermediary 制品被判成「每一条引用都不存在」。
     */
    private static String inferNamespace(ArtifactScan.Result scan, List<String> evidence) {
        int intermediaryClasses = 0;
        int intermediaryMembers = 0;
        int srgMembers = 0;
        int officialClasses = 0;
        for (ArtifactScan.Ref ref : scan.refs()) {
            String owner = ref.owner();
            if (owner != null && INTERMEDIARY_CLASS.matcher(owner.substring(owner.lastIndexOf('/') + 1)).matches()) {
                intermediaryClasses++;
            } else if (owner != null && owner.indexOf('/') > 0 && Character.isUpperCase(
                    owner.charAt(owner.lastIndexOf('/') + 1))) {
                officialClasses++;
            }
            String member = ref.member();
            if (member != null && INTERMEDIARY_MEMBER.matcher(member).matches()) {
                intermediaryMembers++;
            }
            if (member != null && SRG_MEMBER.matcher(member).matches()) {
                srgMembers++;
            }
        }
        evidence.add("namespace-signals intermediary.class=" + intermediaryClasses
                + " intermediary.member=" + intermediaryMembers
                + " srg.member=" + srgMembers
                + " official.class=" + officialClasses);
        if (intermediaryClasses > 0 || intermediaryMembers > 0) {
            return "intermediary";
        }
        if (srgMembers > 0) {
            return "srg";
        }
        if (officialClasses > 0) {
            return "mojmap";
        }
        return "unknown";
    }

    /** 报表用的一行汇总：结论 + 最有力的那几条证据。 */
    public static String summary(Detection detection) {
        TreeSet<String> counts = new TreeSet<>();
        for (Fit fit : detection.fits().values()) {
            counts.add(fit.name());
        }
        return "detect descriptors=" + detection.descriptors()
                + " range=" + (detection.declaredRange() == null ? "(未声明)" : detection.declaredRange())
                + " namespace=" + detection.namespace()
                + " candidates=" + detection.candidates()
                + " fits=" + counts;
    }
}
