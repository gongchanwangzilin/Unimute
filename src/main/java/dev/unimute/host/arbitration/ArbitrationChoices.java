package dev.unimute.host.arbitration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;

/**
 * 玩家的仲裁选择：指纹、持久化、下次自动应用。
 *
 * <h2>指纹绑什么（用户 2026-11-30）</h2>
 *
 * <p>「键 = domain + 两组实现的身份指纹（modId@version + 文件 sha256 前 12）」，加两条：
 *
 * <ul>
 *   <li><b>规则集指纹</b>：家族成员增删之后，同一条选择可能已经指错人，必须重新问；</li>
 *   <li><b>重叠面指纹</b>（GLOBAL_IMPACT）：装了一个新模组却沿用旧选择，等于替玩家做了他没做过的决定。</li>
 * </ul>
 *
 * <p>指纹变了就不算同一个选择——这是「下次自动应用」的安全性所在：自动应用的代价是玩家不再看见界面，
 * 所以只有<b>完全相同</b>的现场才能自动应用。
 *
 * <h2>存不下来时不许假装存下来了</h2>
 *
 * <p>写盘失败（目录只读、磁盘满）会把异常抛出去，由调用方带码拒绝并告诉玩家「这次选择不会被记住」。
 * 静默吞掉会让玩家下次启动时再被问一遍，而他以为已经选过了。
 */
public final class ArbitrationChoices {

    /** 当前文件版本。读老版本时按「没有记录」处理，并留一行说明。 */
    public static final int VERSION = 1;

    /**
     * 一条选择。{@code chose} 是 {@code a}/{@code b}/…/{@code it}/{@code gameplay}/{@code none}。
     *
     * <h2>两个清单为什么要一起记</h2>
     *
     * <p>{@code disabledArtifacts} 是<b>文件名</b>，玩家能照它去目录里找；{@code disabledModIds} 是这些文件
     * 在<b>仲裁那一刻</b>声明过的 modId，计划阶段判「Y 的必需依赖被玩家禁了」要靠它。只记文件名不够：
     * 被禁的那件已经不在装载集合里，计划阶段没有「文件名 → 它声明了哪几个 modId」的映射，
     * 于是那份判据只能永远吃空集——「定义了但从不产出」换一个位置复发。
     *
     * <p>对应关系在写盘那一刻手里就有（{@code ArbitrationArtifact#members()}），所以由写入方
     * （{@code LaunchArbitration#decide}）保证「禁用了 K 件 ⇒ 这 K 件声明的全部 modId 都在」，取不到就抛。
     * 这层判定不放进这里：旧格式的文件本来就没有这一栏，序列化器要能逐字节照读，不许因为它缺就崩。
     */
    public record Choice(
            String fingerprint,
            String kind,
            String subject,
            String chose,
            String label,
            String rulesFingerprint,
            String decidedAt,
            List<String> disabledArtifacts,
            List<String> disabledModIds) {
        public Choice {
            if (fingerprint == null || fingerprint.isBlank()) {
                throw new IllegalArgumentException("choice.fingerprint 不得为空");
            }
            if (chose == null || chose.isBlank()) {
                throw new IllegalArgumentException("choice.chose 不得为空");
            }
            disabledArtifacts = List.copyOf(disabledArtifacts);
            disabledModIds = List.copyOf(disabledModIds);
        }

        /**
         * 旧格式（盘上没有 {@code disabledModIds} 这一栏）的便捷构造：禁用集合读成空。
         *
         * <p>留着它是为了让只关心「选了哪边」的构件用例不必每次编两个清单；写盘走这条路会得到一份
         * 缺这一栏的记录，读回来时按「旧格式」留一行 note——不是静默，也不是新写的形态。
         */
        public Choice(
                String fingerprint,
                String kind,
                String subject,
                String chose,
                String label,
                String rulesFingerprint,
                String decidedAt,
                List<String> disabledArtifacts) {
            this(fingerprint, kind, subject, chose, label, rulesFingerprint, decidedAt, disabledArtifacts, List.of());
        }
    }

    /**
     * 读盘结果。
     *
     * @param choices  读到的选择
     * @param problems 坏行、版本不认识、文件损坏等事实，一条一行；空列表 = 一条都没有
     */
    public record Loaded(List<Choice> choices, List<String> problems) {
        public Loaded {
            choices = List.copyOf(choices);
            problems = List.copyOf(problems);
        }

        public Optional<Choice> find(String fingerprint) {
            return choices.stream().filter(choice -> choice.fingerprint().equals(fingerprint)).findFirst();
        }
    }

    private static final ObjectMapper JSON = new ObjectMapper();

    private ArbitrationChoices() {}

    /**
     * 算一条结论的选择指纹。
     *
     * @param identities        两侧全部身份（{@code modId@version#sha12}），内部会排序
     * @param rulesFingerprint  规则集指纹
     * @param overlapFingerprint 重叠面指纹；不适用时传 {@code ""}
     */
    public static String fingerprintOf(
            ArbitrationFinding.Kind kind,
            String subject,
            String rulesFingerprint,
            List<String> identities,
            String overlapFingerprint) {
        StringBuilder canonical = new StringBuilder()
                .append(kind.name()).append('|').append(subject).append('|')
                .append(rulesFingerprint).append('|').append(overlapFingerprint).append('|');
        new TreeSet<>(identities).forEach(identity -> canonical.append(identity).append(','));
        return CompatFamilies.sha256Hex(canonical.toString()).substring(0, 16);
    }

    /** 重叠面指纹：受影响制品集合的哈希；集合为空时是空串（「没有重叠面」不是「重叠面为空集」）。 */
    public static String overlapFingerprint(java.util.Collection<String> affectedArtifacts) {
        if (affectedArtifacts.isEmpty()) {
            return "";
        }
        return CompatFamilies.sha256Hex(String.join(",", new TreeSet<>(affectedArtifacts))).substring(0, 16);
    }

    /**
     * 读选择文件。文件不在 = 空选择（正常形态）。
     *
     * <p><b>文件坏了直接抛</b>，不吞：坏掉的 JSON 说明这份文件不是我们写的，或者写到一半断电了。
     * 静默按「没选过」处理会让玩家在下一次启动时被重问一遍，而他记得自己选过；抛出去带码说明
     * 「把 config/unimute/conflict-choices.json 删掉再启动」比假装无事发生诚实。
     */
    public static Loaded load(Path file) {
        List<String> problems = new ArrayList<>();
        if (!Files.isRegularFile(file)) {
            return new Loaded(List.of(), problems);
        }
        JsonNode root = readJsonOrThrow(file);
        int version = root.path("version").asInt(-1);
        if (version != VERSION) {
            problems.add("choices-unknown-version path=" + file + " version=" + version + " expected=" + VERSION
                    + "：按「没有选择」处理，本次会重新问");
            return new Loaded(List.of(), problems);
        }
        List<Choice> choices = new ArrayList<>();
        for (JsonNode node : root.path("choices")) {
            String fingerprint = node.path("fingerprint").asText("");
            String chose = node.path("chose").asText("");
            if (fingerprint.isBlank() || chose.isBlank()) {
                problems.add("choices-bad-row fingerprint=" + (fingerprint.isBlank() ? "<none>" : fingerprint)
                        + "：缺 fingerprint 或 chose（这一行不生效）");
                continue;
            }
            List<String> disabled = new ArrayList<>();
            node.path("disabled").forEach(entry -> disabled.add(entry.asText()));
            List<String> disabledModIds = new ArrayList<>();
            node.path("disabledModIds").forEach(entry -> disabledModIds.add(entry.asText()));
            if (!disabled.isEmpty() && !node.has("disabledModIds")) {
                // 旧格式（本版本之前写的没有这一栏）：禁用集合读成空，但要留痕——「旧文件」缺这一栏
                // 与「我们写了个空集」是两种形态，前者要印一行，后者是写入方的事（那边写不全就抛）。
                problems.add("choices note disabledModIds 缺（本版本新增），本次按空集 path=" + file
                        + " fingerprint=" + fingerprint);
            }
            choices.add(new Choice(
                    fingerprint,
                    node.path("kind").asText(""),
                    node.path("subject").asText(""),
                    chose,
                    node.path("label").asText(""),
                    node.path("rulesFingerprint").asText(""),
                    node.path("decidedAt").asText(""),
                    disabled,
                    disabledModIds));
        }
        choices.sort(Comparator.comparing(Choice::fingerprint));
        return new Loaded(choices, problems);
    }

    /**
     * 记一条选择并落盘：同指纹的旧记录被替换，其余保留。
     *
     * <p>写盘走「临时文件 + 原子移动」：半截的 JSON 比没有更糟——下次启动会读坏，然后把玩家丢回界面，
     * 而玩家记得自己选过。
     */
    public static void record(Path file, Choice choice) throws IOException {
        Loaded loaded = load(file);
        List<Choice> merged = new ArrayList<>();
        loaded.choices().stream()
                .filter(existing -> !existing.fingerprint().equals(choice.fingerprint()))
                .forEach(merged::add);
        merged.add(choice);
        merged.sort(Comparator.comparing(Choice::fingerprint));

        ObjectNode root = JSON.createObjectNode();
        root.put("version", VERSION);
        ArrayNode array = root.putArray("choices");
        for (Choice entry : merged) {
            ObjectNode node = array.addObject();
            node.put("fingerprint", entry.fingerprint());
            node.put("kind", entry.kind());
            node.put("subject", entry.subject());
            node.put("chose", entry.chose());
            node.put("label", entry.label());
            node.put("rulesFingerprint", entry.rulesFingerprint());
            node.put("decidedAt", entry.decidedAt());
            ArrayNode disabled = node.putArray("disabled");
            entry.disabledArtifacts().forEach(disabled::add);
            ArrayNode disabledModIds = node.putArray("disabledModIds");
            entry.disabledModIds().forEach(disabledModIds::add);
        }
        Files.createDirectories(file.getParent());
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(temp, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(root), StandardCharsets.UTF_8);
        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    private static JsonNode readJsonOrThrow(Path file) {
        String text;
        try {
            text = Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException unreadable) {
            throw new IllegalStateException(
                    "选择文件读不出来（" + file + "）：" + unreadable.getMessage()
                            + "——删掉这个文件后启动，会重新问你一次",
                    unreadable);
        }
        try {
            return JSON.readTree(text);
        } catch (IOException broken) {
            throw new IllegalStateException(
                    "选择文件不是合法 JSON（" + file + "）：" + broken.getMessage()
                            + "——删掉这个文件后启动，会重新问你一次",
                    broken);
        }
    }

    /** 用「现在」造一条选择，{@code decidedAt} 取 UTC ISO-8601（报告里能直接和日志对齐）。 */
    public static Choice decide(
            ArbitrationFinding finding, String chose, String label, List<String> disabledArtifacts, Instant at) {
        return decide(finding, chose, label, disabledArtifacts, List.of(), at);
    }

    /**
     * 记一条选择，连「被禁的件声明了哪几个 modId」一起记。
     *
     * <p>{@code disabledModIds} 由写入方在手里有 {@code ArbitrationArtifact#members()} 的那一刻填：
     * 计划阶段读回它才能判「Y 的必需依赖被玩家禁了」，否则那份判据只能吃空集。
     */
    public static Choice decide(
            ArbitrationFinding finding,
            String chose,
            String label,
            List<String> disabledArtifacts,
            List<String> disabledModIds,
            Instant at) {
        return new Choice(
                finding.fingerprint(),
                finding.kind().name(),
                finding.subject(),
                chose,
                label,
                "",
                at.toString(),
                disabledArtifacts,
                disabledModIds);
    }
}
