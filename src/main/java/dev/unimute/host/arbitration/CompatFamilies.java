package dev.unimute.host.arbitration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

/**
 * 「哪几族模组不能一起装」这张表。<b>表是数据，不是代码</b>（用户 2026-11-30 明令）：
 * 家族、成员、是否互斥、严重度、版本门全部来自 {@code rules/compat-families.json}，
 * 代码里不许出现任何 mod 名字符串。
 *
 * <h2>schema 来自普查线程（{@code handoffs/compat-families.json}）</h2>
 *
 * <pre>
 * family:  render-backend / shader-loader / light-engine / …
 * kind:    conflict（互斥，CRITICAL，必须选）
 *        | coexist-hint（可共存，WARNING，只报告不拦）
 *        | dependency（走「依赖未满足」，<b>不许走冲突码</b>）
 * exclusive / severity / why / members[{mod_id, package_prefix, prefix_verified, …}]
 * </pre>
 *
 * <p>{@code kind} 是判据分界：把它读成 {@code exclusive} 的别名，等于让「iris 硬依赖 sodium」
 * 变成「iris 和 sodium 互斥」——那是把模组作者写明的依赖关系判成冲突，玩家会看到一句完全不成立的错。
 *
 * <h2>版本门</h2>
 *
 * <p>上游用版本门表达不兼容（{@code sodium breaks iris<1.7.6}、{@code indium<1.0.36}）：
 * 那是「旧版不许」，不是永久互斥。规则可带 {@code version_gate: {member, range}}；
 * 求值器不在本包（{@code depend/VersionRange} 是包内可见），所以带门的规则在拿到求值结果前
 * <b>按「门不成立」处理并留一行</b>——安全侧的偏置：宁可多问一次，也不许把该拦的放过去。
 *
 * <h2>为什么要指纹</h2>
 *
 * <p>玩家存下来的选择绑在「这一族、这几个身份」上。规则表增删成员之后同一条选择可能已经指错人，
 * 所以规则集本身也进指纹，变了就重新问。
 */
public final class CompatFamilies {

    /** 判据分界，见类注释。 */
    public enum Kind {
        /** 互斥：必须选一个或都不启用。 */
        CONFLICT,
        /** 可共存：只报告不拦。 */
        COEXIST_HINT,
        /** 依赖关系：交给「依赖未满足」那条路，不出冲突结论。 */
        DEPENDENCY
    }

    /** 严重度。{@code CRITICAL} 会拦住启动直到玩家做出选择；{@code WARNING} 只进清单。 */
    public enum Severity {
        CRITICAL,
        WARNING
    }

    /** 玩家能做的动作；判据机械可执行。 */
    public enum Action {
        /** 选一个，或都不启用。 */
        ASK_ONE,
        /** 只提示。 */
        WARN_ONLY,
        /** 留它 / 留玩法——只有两个选项。 */
        KEEP_IT_OR_GAMEPLAY
    }

    /**
     * 版本门：{@code member} 的版本落在 {@code range} 里时这条规则才成立。
     *
     * <p>{@code range} 是上游原文（{@code <1.7.6}、{@code [0,1.0.36)}），我们只搬运不求值。
     */
    public record VersionGate(String member, String range) {
        public VersionGate {
            if (member == null || member.isBlank() || range == null || range.isBlank()) {
                throw new IllegalArgumentException("version_gate 必须同时写 member 与 range");
            }
        }
    }

    /**
     * 一条家族规则。
     *
     * @param family  家族名
     * @param kind    判据分界
     * @param label   人话标签（普查表里是中文，只进本地面板，不进早期 ASCII 屏幕）
     * @param members 认这个成员的 modId 集合；排序后进指纹
     * @param why     给玩家的解释原文（同样只进本地化文案）
     * @param evidence 普查线程给的事实，进报告
     * @param gate    版本门；无门时为空列表
     */
    public record Rule(
            String family,
            Kind kind,
            String label,
            boolean exclusive,
            Severity severity,
            List<String> members,
            String why,
            List<String> evidence,
            List<VersionGate> gate) {

        public Rule {
            if (family == null || family.isBlank()) {
                throw new IllegalArgumentException("rule.family 不得为空");
            }
            members = List.copyOf(new TreeSet<>(members));
            evidence = List.copyOf(evidence);
            gate = List.copyOf(gate);
            if (members.isEmpty()) {
                throw new IllegalArgumentException("家族 " + family + " 一个成员都没有");
            }
            if (kind == null || severity == null) {
                throw new IllegalArgumentException("家族 " + family + " 必须写清 kind 与 severity");
            }
            if (kind == Kind.CONFLICT && !exclusive) {
                throw new IllegalArgumentException(
                        "家族 " + family + " 的 kind=conflict 但 exclusive=false：两份判据必须一致");
            }
            if (kind != Kind.CONFLICT && exclusive) {
                throw new IllegalArgumentException(
                        "家族 " + family + " 的 exclusive=true 但 kind=" + kind + "：可共存的族不许标互斥");
            }
        }

        /** 这条规则给玩家的动作。{@code dependency} 不出动作（走依赖判定）。 */
        public Action action() {
            return switch (kind) {
                case CONFLICT -> Action.ASK_ONE;
                case COEXIST_HINT -> Action.WARN_ONLY;
                case DEPENDENCY -> Action.WARN_ONLY;
            };
        }

        public boolean hasGate() {
            return !gate.isEmpty();
        }
    }

    /** 全局影响那一档的阈值与严重度，同样来自数据。 */
    public record GlobalImpact(int threshold, Severity severity) {
        public GlobalImpact {
            if (threshold < 2) {
                throw new IllegalArgumentException("GLOBAL_IMPACT 阈值必须 ≥ 2，实际 " + threshold);
            }
        }
    }

    /**
     * 规则集。
     *
     * @param fingerprint 规范化后的 sha256（前 16 位）
     * @param problems    读表时发现的问题，一条一行；空列表 = 一条都没有
     */
    public record Rules(List<Rule> families, GlobalImpact globalImpact, String fingerprint, List<String> problems) {
        public Rules {
            families = List.copyOf(families);
            problems = List.copyOf(problems);
        }

        public static Rules empty(String why) {
            return new Rules(List.of(), new GlobalImpact(5, Severity.CRITICAL), "", List.of(why));
        }
    }

    private static final ObjectMapper JSON = new ObjectMapper();

    /** 默认阈值：普查表里没有 globalImpact 段时用 5（用户建议值），并在 problems 里说一声。 */
    private static final int DEFAULT_THRESHOLD = 5;

    private CompatFamilies() {}

    /** 读规则表。文件不在 = 空表 + 一行问题（观测，不是缺陷）。 */
    public static Rules load(Path json) {
        List<String> problems = new ArrayList<>();
        if (!Files.isRegularFile(json)) {
            problems.add("rules-absent path=" + json + "：本次没有任何家族互斥判据，撞不了车不代表没有车");
            return Rules.empty(String.join("; ", problems));
        }
        JsonNode root;
        try {
            root = JSON.readTree(Files.readString(json, StandardCharsets.UTF_8));
        } catch (IOException broken) {
            throw new IllegalStateException("规则表读不出来（" + json + "）：" + broken.getMessage(), broken);
        }
        List<Rule> rules = new ArrayList<>();
        for (JsonNode family : root.path("families")) {
            Rule rule = ruleOf(family, problems);
            if (rule != null) {
                rules.add(rule);
            }
        }
        GlobalImpact impact = impactOf(root.path("globalImpact"), problems);
        rules.sort(Comparator.comparing(Rule::family));
        return new Rules(rules, impact, fingerprintOf(rules, impact), problems);
    }

    private static Rule ruleOf(JsonNode node, List<String> problems) {
        String family = node.path("family").asText("");
        String kindText = node.path("kind").asText("coexist-hint");
        Kind kind = kindOf(kindText).orElseGet(() -> {
            problems.add("family=" + family + " kind=" + kindText + " 不认识，按 coexist-hint 处理");
            return Kind.COEXIST_HINT;
        });
        List<String> members = new ArrayList<>();
        for (JsonNode member : node.path("members")) {
            String modId = member.isTextual() ? member.asText() : member.path("mod_id").asText("");
            if (modId.isBlank()) {
                problems.add("family=" + family + " 有一条成员没有 mod_id：跳过（这一条不进白名单）");
                continue;
            }
            members.add(modId.toLowerCase(Locale.ROOT));
        }
        List<String> evidence = new ArrayList<>();
        node.path("evidence").forEach(line -> evidence.add(line.asText()));
        List<VersionGate> gates = new ArrayList<>();
        for (JsonNode gate : node.path("version_gate")) {
            String member = gate.path("member").asText("");
            String range = gate.path("range").asText("");
            if (member.isBlank() || range.isBlank()) {
                problems.add("family=" + family + " version_gate 缺 member 或 range：" + gate + "（这一条门不生效）");
                continue;
            }
            gates.add(new VersionGate(member, range));
        }
        String severityText = node.path("severity").asText("WARNING");
        Severity severity = severityOf(severityText).orElseGet(() -> {
            problems.add("family=" + family + " severity=" + severityText + " 不是 CRITICAL/WARNING，按 WARNING 处理");
            return Severity.WARNING;
        });
        if (members.isEmpty()) {
            problems.add("family=" + family + " 一个成员都没有（不进白名单）");
            return null;
        }
        boolean exclusive = node.path("exclusive").asBoolean(false);
        if (kind == Kind.CONFLICT && !exclusive) {
            problems.add("family=" + family + " 的 kind=conflict 但 exclusive=false：两份判据必须一致，这一族被拒");
            return null;
        }
        if (kind != Kind.CONFLICT && exclusive) {
            problems.add("family=" + family + " 的 exclusive=true 但 kind=" + kind + "：可共存的族不许标互斥，这一族被拒");
            return null;
        }
        return new Rule(
                family,
                kind,
                node.path("label").asText(""),
                exclusive,
                severity,
                members,
                node.path("why").asText(""),
                evidence,
                gates);
    }

    /** 三种 kind 的名字里有一个连字符，枚举里没有：映射写成显式表，不用 catch 兜。 */
    private static java.util.Optional<Kind> kindOf(String text) {
        String normalized = text == null ? "" : text.toUpperCase(Locale.ROOT).replace('-', '_');
        for (Kind candidate : Kind.values()) {
            if (candidate.name().equals(normalized)) {
                return java.util.Optional.of(candidate);
            }
        }
        return java.util.Optional.empty();
    }

    private static java.util.Optional<Severity> severityOf(String text) {
        String normalized = text == null ? "" : text.toUpperCase(Locale.ROOT);
        for (Severity candidate : Severity.values()) {
            if (candidate.name().equals(normalized)) {
                return java.util.Optional.of(candidate);
            }
        }
        return java.util.Optional.empty();
    }

    private static GlobalImpact impactOf(JsonNode node, List<String> problems) {
        if (node.isMissingNode() || node.isNull()) {
            problems.add("globalImpact 段不在规则表里：按阈值 " + DEFAULT_THRESHOLD + " 判（用户建议值），要改请改数据");
            return new GlobalImpact(DEFAULT_THRESHOLD, Severity.CRITICAL);
        }
        int threshold = node.path("threshold").asInt(DEFAULT_THRESHOLD);
        String severityText = node.path("severity").asText("CRITICAL");
        Severity severity = severityOf(severityText).orElseGet(() -> {
            problems.add("globalImpact.severity=" + severityText + " 不认识，按 CRITICAL 处理");
            return Severity.CRITICAL;
        });
        if (threshold < 2) {
            problems.add("globalImpact.threshold=" + threshold + " 小于 2，按 " + DEFAULT_THRESHOLD + " 处理");
            return new GlobalImpact(DEFAULT_THRESHOLD, severity);
        }
        return new GlobalImpact(threshold, severity);
    }

    /** 规则集的规范化指纹：家族/成员/严重度/门/阈值全部进哈希，顺序无关。 */
    public static String fingerprintOf(List<Rule> rules, GlobalImpact impact) {
        StringBuilder canonical = new StringBuilder("globalthreshold=").append(impact.threshold())
                .append('/').append(impact.severity()).append('\n');
        rules.stream()
                .sorted(Comparator.comparing(Rule::family))
                .forEach(rule -> canonical.append(rule.family())
                        .append('|').append(rule.kind())
                        .append('|').append(rule.severity())
                        .append('|').append(String.join(",", rule.members()))
                        .append('|')
                        .append(String.join(",", rule.gate().stream()
                                .map(gate -> gate.member() + gate.range())
                                .sorted()
                                .toList()))
                        .append('\n'));
        return sha256Hex(canonical.toString()).substring(0, 16);
    }

    static String sha256Hex(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte value : hash) {
                hex.append(Character.forDigit((value >> 4) & 0xF, 16)).append(Character.forDigit(value & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException absent) {
            throw new IllegalStateException("运行 JDK 里没有 SHA-256：这不是制品的问题，是环境坏了", absent);
        }
    }
}
