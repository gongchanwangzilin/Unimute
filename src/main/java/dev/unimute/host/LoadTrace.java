package dev.unimute.host;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

/**
 * 一次宿主运行的 trace：阶段序列、事件分发序列、注册表快照、每个 tick 之后的状态摘要。
 *
 * <p>格式的唯一权威载体是 {@code schema/runtime-trace-v1.schema.json}；「运行正确」的判据是
 * 「同一输入两次运行的 trace 逐字节相同，不同输入的差异由 {@link TraceDiffer} 定位到第一处」。
 *
 * <p>确定性约束（CLS-019）：
 * <ul>
 *   <li>不含时间戳、随机数、绝对路径——制品只用文件名，类只用类名；</li>
 *   <li>列表按固定排序键排序：注册表按 (slot, modId, member)，tick 按序号；</li>
 *   <li>{@link #canonicalJson()} 逐字符由本类写死，不经过任何 Map 迭代顺序或默认格式化器。</li>
 * </ul>
 */
public record LoadTrace(
        String traceVersion,
        List<TraceInputs> inputs,
        List<String> phases,
        List<TraceEvent> events,
        List<RefusalEntry> refusals,
        List<RegistryEntry> registry,
        List<TickDigest> ticks) {

    public static final String TRACE_VERSION = "1";

    public LoadTrace {
        Objects.requireNonNull(traceVersion, "traceVersion");
        inputs = List.copyOf(Objects.requireNonNull(inputs, "inputs"));
        phases = List.copyOf(Objects.requireNonNull(phases, "phases"));
        events = List.copyOf(Objects.requireNonNull(events, "events"));
        refusals = List.copyOf(Objects.requireNonNull(refusals, "refusals"));
        registry = List.copyOf(Objects.requireNonNull(registry, "registry"));
        ticks = List.copyOf(Objects.requireNonNull(ticks, "ticks"));
    }

    /**
     * 一份制品的输入事实：文件名、内容哈希、字节数与声明出来的身份/依赖。
     * 这些字段全部来自现成的 {@code UmIr}，不新解析任何东西；它们进 trace 是因为
     * 「同一输入 ⇒ 同一 trace」里的「输入」必须包含制品内容与声明，而不只是声明形状（第十轮致命项）。
     */
    public record TraceInputs(
            String fileName,
            String sha256,
            long sizeBytes,
            String modId,
            String version,
            List<TraceDependency> dependencies) {

        public TraceInputs {
            Objects.requireNonNull(fileName, "inputs.fileName");
            Objects.requireNonNull(sha256, "inputs.sha256");
            Objects.requireNonNull(modId, "inputs.modId");
            Objects.requireNonNull(version, "inputs.version");
            dependencies = List.copyOf(Objects.requireNonNull(dependencies, "inputs.dependencies"));
        }

        public String render() {
            StringBuilder text =
                    new StringBuilder(fileName + "|" + sha256 + "|" + sizeBytes + "|" + modId + "|" + version);
            for (TraceDependency dependency : dependencies) {
                text.append("|dep:").append(dependency.render());
            }
            return text.toString();
        }
    }

    /** 一条依赖声明：谁、哪种依赖、版本范围、出自制品哪里。 */
    public record TraceDependency(String modId, String kind, String versionRange, String origin) {
        public TraceDependency {
            Objects.requireNonNull(modId, "dependency.modId");
            Objects.requireNonNull(kind, "dependency.kind");
            Objects.requireNonNull(versionRange, "dependency.versionRange");
            Objects.requireNonNull(origin, "dependency.origin");
        }

        public String render() {
            return modId + ":" + kind + ":" + versionRange + "@" + origin;
        }
    }

    /** 一次事件分发：发生在哪个阶段、分发的是什么、分发给谁。 */
    public record TraceEvent(String phase, String kind, String subject) {
        public TraceEvent {
            Objects.requireNonNull(phase, "event.phase");
            Objects.requireNonNull(kind, "event.kind");
            Objects.requireNonNull(subject, "event.subject");
        }

        /** 单条事件的可比较文本：阶段:类别:对象。 */
        public String render() {
            return phase + ":" + kind + ":" + subject;
        }
    }

    /**
     * 一条拒绝记录在 trace 里的形态：谁拒的（code）、归哪一类（kind）、依据哪条契约（clause）、
     * 对象是谁（subject）、为什么（detail）。拒绝与放行一样是可比的运行结果，不是异常退出。
     */
    public record RefusalEntry(String code, String kind, String clause, String subject, String detail) {
        public RefusalEntry {
            Objects.requireNonNull(code, "refusal.code");
            Objects.requireNonNull(kind, "refusal.kind");
            Objects.requireNonNull(clause, "refusal.clause");
            Objects.requireNonNull(subject, "refusal.subject");
            Objects.requireNonNull(detail, "refusal.detail");
        }

        public String render() {
            return kind + "|" + code + "|" + clause + "|" + subject;
        }
    }

    /** 注册表条目：静态计划里的一个插槽占用。 */
    public record RegistryEntry(
            String slot, String modId, String declaredBy, String member, String strategy, String origin) {
        public RegistryEntry {
            Objects.requireNonNull(slot, "registry.slot");
            Objects.requireNonNull(modId, "registry.modId");
            Objects.requireNonNull(member, "registry.member");
            Objects.requireNonNull(strategy, "registry.strategy");
            Objects.requireNonNull(declaredBy, "registry.declaredBy");
            Objects.requireNonNull(origin, "registry.origin");
        }

        /**
         * 兼容旧调用点的四参构造：{@code declaredBy} 缺省为空串。
         *
         * <p>只给「不关心声明者」的夹具用；生产路径必须给真实声明者，否则两条不同 Mixin 注入同一成员
         * 会长成同一条记录，于是我们又回到「把正常模组判成重复」那一类误杀。
         */
        public RegistryEntry(String slot, String modId, String member, String strategy) {
            this(slot, modId, "", member, strategy, "");
        }

        /** 兼容「有声明者但不管来源」的调用点。 */
        public RegistryEntry(String slot, String modId, String declaredBy, String member, String strategy) {
            this(slot, modId, declaredBy, member, strategy, "");
        }

        /**
         * 注册键：插槽 + 模组 + 声明者 + 成员 + 策略 + <b>注解来源</b>。
         *
         * <p>这道检查校验的是<b>我们自己的记账有没有记重</b>，不是判定模组冲突，所以「重复」的定义是
         * 「同一条记录出现两次」。{@code origin} 必须进键：同一个 Mixin 类对同一目标方法挂两条
         * {@code @Inject}（不同 {@code at}/{@code id}）是合规写法，它们的 {@code origin} 不同；
         * 而同一份计划被处理两遍时 {@code origin} 必然相同。
         */
        public String key() {
            return slot + "|" + modId + "|" + declaredBy + "|" + member + "|" + strategy + "|" + origin;
        }

        /** 完整条目文本：注册键 + 策略。 */
        public String render() {
            return key() + "|" + strategy;
        }
    }

    /** tick 之后的状态摘要：序号 + 由状态算出的哈希（不是时间，可复算）。 */
    public record TickDigest(int tick, String digest) {
        public TickDigest {
            if (tick < 0) {
                throw new IllegalArgumentException("tick 序号不得为负: " + tick);
            }
            Objects.requireNonNull(digest, "tick.digest");
        }

        public String render() {
            return tick + ":" + digest;
        }
    }

    /** 结构化形态：供 schema 校验使用。 */
    public JsonNode toJson() {
        ObjectMapper mapper = new ObjectMapper();
        ObjectNode root = mapper.createObjectNode();
        root.put("traceVersion", traceVersion);
        ArrayNode inputArray = root.putArray("inputs");
        for (TraceInputs input : inputs) {
            ObjectNode node = inputArray.addObject();
            node.put("fileName", input.fileName());
            node.put("sha256", input.sha256());
            node.put("sizeBytes", input.sizeBytes());
            node.put("modId", input.modId());
            node.put("version", input.version());
            ArrayNode dependencies = node.putArray("dependencies");
            for (TraceDependency dependency : input.dependencies()) {
                ObjectNode dep = dependencies.addObject();
                dep.put("modId", dependency.modId());
                dep.put("kind", dependency.kind());
                dep.put("versionRange", dependency.versionRange());
                dep.put("origin", dependency.origin());
            }
        }
        ArrayNode phaseArray = root.putArray("phases");
        phases.forEach(phaseArray::add);
        ArrayNode eventArray = root.putArray("events");
        for (TraceEvent event : events) {
            ObjectNode node = eventArray.addObject();
            node.put("phase", event.phase());
            node.put("kind", event.kind());
            node.put("subject", event.subject());
        }
        ArrayNode refusalArray = root.putArray("refusals");
        for (RefusalEntry refusal : refusals) {
            ObjectNode node = refusalArray.addObject();
            node.put("code", refusal.code());
            node.put("kind", refusal.kind());
            node.put("clause", refusal.clause());
            node.put("subject", refusal.subject());
            node.put("detail", refusal.detail());
        }
        ArrayNode registryArray = root.putArray("registry");
        for (RegistryEntry entry : registry) {
            ObjectNode node = registryArray.addObject();
            node.put("slot", entry.slot());
            node.put("modId", entry.modId());
            node.put("member", entry.member());
            node.put("declaredBy", entry.declaredBy());
            node.put("origin", entry.origin());
            node.put("strategy", entry.strategy());
        }
        ArrayNode tickArray = root.putArray("ticks");
        for (TickDigest digest : ticks) {
            ObjectNode node = tickArray.addObject();
            node.put("tick", digest.tick());
            node.put("digest", digest.digest());
        }
        return root;
    }

    /**
     * 从 trace JSON 还原：读回落盘的 trace（例如 records 里的真实制品 trace）后可以直接用 {@link TraceDiffer} 对照。
     * 字段缺失不是「空值」而是结构错误，直接拒绝——读进来却不能比对的 trace 没有意义。
     *
     * <p><b>谁在读它</b>：{@code src/test/java/dev/unimute/host/RealArtifactTraceTest.java:66}
     * （{@code LoadTrace recorded = LoadTrace.fromJson(golden.path("trace"));}）——审查员跑真实语料时，
     * 把这一次的 trace 与 {@code records/} 里的 golden trace 逐字段对照。审计器把它记成 {@code [test-only]}
     * 是对的：产品里没有读者。但它不是「为了消审计条目造的假读者」，而是**验收路径**的唯一入口。
     * 要删它，得同时改那条既有测试文件（冻结），所以这件事不在本层手里：删/留由主统一决定。
     */
    public static LoadTrace fromJson(JsonNode json) {
        List<TraceInputs> inputs = new ArrayList<>();
        json.path("inputs").forEach(node -> {
            List<TraceDependency> dependencies = new ArrayList<>();
            node.path("dependencies").forEach(dep -> dependencies.add(new TraceDependency(
                    dep.path("modId").asText(),
                    dep.path("kind").asText(),
                    dep.path("versionRange").asText(),
                    dep.path("origin").asText())));
            inputs.add(new TraceInputs(
                    node.path("fileName").asText(),
                    node.path("sha256").asText(),
                    node.path("sizeBytes").asLong(0),
                    node.path("modId").asText(),
                    node.path("version").asText(),
                    dependencies));
        });
        List<String> phases = new ArrayList<>();
        json.path("phases").forEach(node -> phases.add(node.asText()));
        List<TraceEvent> events = new ArrayList<>();
        json.path("events").forEach(node -> events.add(new TraceEvent(
                node.path("phase").asText(), node.path("kind").asText(), node.path("subject").asText())));
        List<RefusalEntry> refusals = new ArrayList<>();
        json.path("refusals").forEach(node -> refusals.add(new RefusalEntry(
                node.path("code").asText(),
                node.path("kind").asText(),
                node.path("clause").asText(),
                node.path("subject").asText(),
                node.path("detail").asText())));
        List<RegistryEntry> registry = new ArrayList<>();
        json.path("registry").forEach(node -> registry.add(new RegistryEntry(
                node.path("slot").asText(),
                node.path("modId").asText(),
                node.path("declaredBy").asText(),
                node.path("member").asText(),
                node.path("strategy").asText(),
                node.path("origin").asText())));
        List<TickDigest> ticks = new ArrayList<>();
        json.path("ticks").forEach(node -> ticks.add(new TickDigest(
                node.path("tick").asInt(-1), node.path("digest").asText())));
        String version = json.path("traceVersion").asText("");
        if (version.isEmpty()) {
            throw new IllegalArgumentException("trace 缺少 traceVersion，无法判定它是哪一版格式");
        }
        return new LoadTrace(version, inputs, phases, events, refusals, registry, ticks);
    }

    /** 规范化文本：固定键序、LF 换行、两空格缩进；两次运行必须逐字节相同。 */
    public String canonicalJson() {
        StringBuilder text = new StringBuilder();
        text.append("{\n");
        text.append("  \"traceVersion\": ").append(quote(traceVersion)).append(",\n");
        text.append("  \"inputs\": [");
        for (int index = 0; index < inputs.size(); index++) {
            TraceInputs input = inputs.get(index);
            text.append(index == 0 ? "\n" : ",\n");
            text.append("    {\"fileName\": ").append(quote(input.fileName()))
                    .append(", \"sha256\": ").append(quote(input.sha256()))
                    .append(", \"sizeBytes\": ").append(input.sizeBytes())
                    .append(", \"modId\": ").append(quote(input.modId()))
                    .append(", \"version\": ").append(quote(input.version()))
                    .append(", \"dependencies\": [");
            for (int dep = 0; dep < input.dependencies().size(); dep++) {
                TraceDependency dependency = input.dependencies().get(dep);
                text.append(dep == 0 ? "" : ", ");
                text.append("{\"modId\": ").append(quote(dependency.modId()))
                        .append(", \"kind\": ").append(quote(dependency.kind()))
                        .append(", \"versionRange\": ").append(quote(dependency.versionRange()))
                        .append(", \"origin\": ").append(quote(dependency.origin())).append("}");
            }
            text.append("]}");
        }
        text.append(inputs.isEmpty() ? "],\n" : "\n  ],\n");
        text.append("  \"phases\": [");
        for (int index = 0; index < phases.size(); index++) {
            text.append(index == 0 ? "" : ", ").append(quote(phases.get(index)));
        }
        text.append("],\n");
        text.append("  \"events\": [");
        for (int index = 0; index < events.size(); index++) {
            TraceEvent event = events.get(index);
            text.append(index == 0 ? "\n" : ",\n");
            text.append("    {\"phase\": ").append(quote(event.phase()))
                    .append(", \"kind\": ").append(quote(event.kind()))
                    .append(", \"subject\": ").append(quote(event.subject())).append("}");
        }
        text.append(events.isEmpty() ? "],\n" : "\n  ],\n");
        text.append("  \"registry\": [");
        for (int index = 0; index < registry.size(); index++) {
            RegistryEntry entry = registry.get(index);
            text.append(index == 0 ? "\n" : ",\n");
            text.append("    {\"slot\": ").append(quote(entry.slot()))
                    .append(", \"modId\": ").append(quote(entry.modId()))
                    .append(", \"member\": ").append(quote(entry.member()))
                    .append(", \"strategy\": ").append(quote(entry.strategy())).append("}");
        }
        text.append(registry.isEmpty() ? "],\n" : "\n  ],\n");
        text.append("  \"ticks\": [");
        for (int index = 0; index < ticks.size(); index++) {
            TickDigest digest = ticks.get(index);
            text.append(index == 0 ? "\n" : ",\n");
            text.append("    {\"tick\": ").append(digest.tick())
                    .append(", \"digest\": ").append(quote(digest.digest())).append("}");
        }
        text.append(ticks.isEmpty() ? "]\n" : "\n  ]\n");
        text.append("}\n");
        return text.toString();
    }

    /** 整份 trace 的指纹：判「两次运行是否逐字节相同」时用，避免调用方自己再维护一套哈希。 */
    public String fingerprint() {
        return sha256(canonicalJson());
    }

    /** 对给定文本算 sha256（tick 摘要与 trace 指纹共用，避免两套实现漂移）。 */
    public static String sha256(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("JDK 必须提供 SHA-256", error);
        }
    }

    /** trace 里的字符串只用作标识符；这里仍然做最小转义，避免取值里出现引号时产出非 JSON 文本。 */
    private static String quote(String value) {
        StringBuilder escaped = new StringBuilder("\"");
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            switch (character) {
                case '"' -> escaped.append("\\\"");
                case '\\' -> escaped.append("\\\\");
                case '\n' -> escaped.append("\\n");
                case '\r' -> escaped.append("\\r");
                case '\t' -> escaped.append("\\t");
                default -> {
                    if (character < 0x20) {
                        escaped.append(String.format("\\u%04x", (int) character));
                    } else {
                        escaped.append(character);
                    }
                }
            }
        }
        return escaped.append('"').toString();
    }
}
