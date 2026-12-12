package dev.unimute.report;

import dev.unimute.failure.CodeLabels;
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
import java.util.Map;
import java.util.TreeMap;

/**
 * 对外码表契约（{@code docs/codes-contract.json}）：IDE 与文档读的那一份。
 *
 * <p>为什么另有一份、而不是直接读 {@code docs/refusal-codes.json}：那一份是**内部**产物（含 kind/clause 等
 * 给加载器自己聚合用的列），而且它的读者是报表与验收脚本；对外只需要四栏——码、类别、玩家文案、一句话修法。
 * 两拨读者的字段面不同，混在一份里就会出现「给 IDE 的说明跟着内部字段一起漂」。
 *
 * <p><b>单一来源</b>：本类只读 {@link CodeLabels}（模组与加载器的码都登记在那张表里），不手写任何一条文案。
 * 手写的对外码表在第一次与 {@code CodeLabels} 分叉之后就会变成第二套词表，而玩家看到的是错的中文。
 *
 * <p><b>版本 + 内容哈希</b>：内容的 sha256 由四栏逐条拼出来算（排序固定 = 按码升序）。改任意一条措辞，
 * 哈希就变；此时必须同时把 {@link #VERSION} 加一并把旧的一对 (version, sha256) 追加进 {@link #HISTORY}
 * ——否则 {@link #validate} 会报「同一版本号下内容变了」。这条闸门由 {@code CodesContractTest} 执行。
 */
public final class CodesContractExport {

    /** 产物路径（相对仓库根）。 */
    public static final String PATH = "docs/codes-contract.json";

    /** 对外契约版本：**内容一改就必须加一**，并把旧的一对追加进 {@link #HISTORY}。 */
    public static final int VERSION = 5;

    /** 内容哈希的规范化算法：下游照这句话就能自己重算，不必读我们的实现。 */
    public static final String CANONICAL =
            "entries sorted by code ascending; each line = code\\tcategory\\tplayer\\tfix; "
                    + "lines joined by \\n with a trailing \\n; UTF-8";

    /** 已发布的 (version → 内容 sha256)。只许向后追加；旧条目一条不删也不改。 */
    public static final List<History> HISTORY = List.of(
            new History(1, "4811aadcfec33bb5ffb98ad68edaf4d296dd0e252e8864d56e7bc42d7c636806"),
            new History(2, "0b3fd517e16a0269e0f4a4f2ed92908dc689d97430233428865184a362846869"),
            new History(3, "ce2ab3e3c5ebdfa20f9d33a1bdd5865011ed04261dab5b9246ebb925c52c4212"),
            new History(4, "e527a7cc3c554c5279c4852a0635305db261e6311e059f9eca8b3a7d3ed9eb31"),
            new History(5, "36b6bc90c8a95d20426428a31ca5b4fd16bb17a3198dffb31e5e073857b4e365"));

    /** 一条历史发布：版本号 + 该版本内容的 sha256。 */
    public record History(int version, String sha256) {
        public History {
            if (version <= 0) {
                throw new IllegalArgumentException("history.version 必须为正: " + version);
            }
            if (sha256 == null || !(sha256.matches("[0-9a-f]{64}"))) {
                throw new IllegalArgumentException("history.sha256 必须是 64 位小写十六进制（初始落地前为 PENDING）");
            }
        }
    }

    private CodesContractExport() {}

    /**
     * 生成整份 JSON 文本（UTF-8、LF、末尾一个换行）。输出只由表的内容与本类的版本常量决定 ——
     * 同一张表两次生成必然逐字节相同。
     */
    public static String json() {
        List<CodeLabels.Label> labels = sortedLabels();
        String contentSha = contentSha256(labels);
        StringBuilder out = new StringBuilder();
        out.append("{\n");
        out.append("  \"reportVersion\": 1,\n");
        out.append("  \"canonical\": ").append(quote(CANONICAL)).append(",\n");
        out.append("  \"table\": \"dev.unimute.failure.CodeLabels\",\n");
        out.append("  \"note\": ").append(quote("由 CodeLabels 单一来源生成；四栏：code / category / player / fix。"
                + "字段语义：player=给玩家的一句、fix=给玩家的一句修法、owner/tracking=内部跟进（不面向玩家，IDE 可选择不显示）。"
                + "version 是人工 bump 的发布意图，sha256 是内容派生——消费方判缓存是否过期只看 sha256，不看 version；"
                + "改任意一条文案必须 bump version，并把旧的一对 (version, sha256) 追加进 history。"
                + "本契约只增减字段、不改既有字段形状：将来要写多步修法就加 fixSteps 数组，不改 fix 的形状。"
                + "net/fabricmc、net/minecraftforge、org/spongepowered 三个原生包码是 provisional：等 P7b 有产出点后才登记，"
                + "IDE 侧在那之前继续标 provisional=true。"
                + "本文件不在冻结根：守它的是 CodesContractTest 的 committedFileIsExactlyTheGeneratedText、"
                + "committedContractMatchesCurrentLabelsAndHistory 与 canonicalShaMatchesTheDocumentedAlgorithm 三条用例。")).append(",\n");
        out.append("  \"version\": ").append(VERSION).append(",\n");
        out.append("  \"sha256\": ").append(quote(contentSha)).append(",\n");
        out.append("  \"history\": [\n");
        for (int index = 0; index < HISTORY.size(); index++) {
            History entry = HISTORY.get(index);
            out.append("    {\"version\": ").append(entry.version())
                    .append(", \"sha256\": ").append(quote(entry.sha256())).append('}')
                    .append(index + 1 < HISTORY.size() ? ",\n" : "\n");
        }
        out.append("  ],\n");
        out.append("  \"entries\": [\n");
        for (int index = 0; index < labels.size(); index++) {
            CodeLabels.Label label = labels.get(index);
            out.append("    {\"code\": ").append(quote(label.code()));
            out.append(", \"category\": ").append(quote(label.owner().name()));
            out.append(", \"player\": ").append(quote(label.player()));
            out.append(", \"fix\": ").append(quote(label.fix()));
            out.append(", \"owner\": ").append(quote(label.owner().name()));
            out.append(", \"tracking\": ").append(quote(label.clause()));
            out.append('}');
            out.append(index + 1 < labels.size() ? ",\n" : "\n");
        }
        out.append("  ]\n");
        out.append("}\n");
        return out.toString();
    }

    /**
     * 仓库里唯一跟踪的那一行（{@code docs/codes-contract.sha256}）：{@code <sha256>  <version>}。
     *
     * <p>全文是内容派生的产物，仓库只留这一行指纹——IDE 从 artifact / 发布件取全文，按这里核对。
     */
    public static String stamp() {
        return contentSha256(sortedLabels()) + "  " + VERSION + "\n";
    }

    /** 四栏内容的 sha256：按码升序，每行 {@code code TAB category TAB player TAB fix}，UTF-8。 */
    public static String contentSha256(List<CodeLabels.Label> labels) {
        StringBuilder canonical = new StringBuilder();
        for (CodeLabels.Label label : List.copyOf(labels).stream()
                .sorted(Comparator.comparing(CodeLabels.Label::code))
                .toList()) {
            canonical.append(label.code()).append('\t')
                    .append(label.owner().name()).append('\t')
                    .append(label.player()).append('\t')
                    .append(label.fix()).append('\n');
        }
        return sha256Hex(canonical.toString());
    }

    /**
     * 校验一组标签与声明的 (version, history) 是否自洽。
     *
     * <p>三条不变量，缺一条这份对外表就不可信：
     * <ol>
     *   <li>声明的版本号必须等于本类的 {@link #VERSION}（文件与代码同一个版本）;</li>
     *   <li>history 里必须有本版本这一条，且它的 sha256 等于当前内容的 sha256 —— 否则就是
     *       「改了文案但版本号没 bump」;</li>
     *   <li>更早版本的 sha256 不许与当前内容相同 —— 内容没变却 bump 版本，会让 IDE 白做一次迁移。</li>
     * </ol>
     *
     * @return 问题清单；空表示自洽
     */
    public static List<String> validate(int version, List<History> history, List<CodeLabels.Label> labels) {
        List<String> problems = new ArrayList<>();
        String actual = contentSha256(labels);
        if (version != VERSION) {
            problems.add("文件 version=" + version + " 与代码 VERSION=" + VERSION + " 不一致");
        }
        Map<Integer, String> declared = new TreeMap<>();
        for (History entry : history) {
            declared.put(entry.version(), entry.sha256());
        }
        String declaredCurrent = declared.get(version);
        if (declaredCurrent == null) {
            problems.add("history 里没有 version=" + version + " 这一条：发布过的版本必须留在 history 里");
        } else if (!declaredCurrent.equals(actual)) {
            problems.add("version=" + version + " 的内容变了但版本号没 bump（history 记 "
                    + declaredCurrent + "，实际 " + actual + "）");
        }
        for (Map.Entry<Integer, String> entry : declared.entrySet()) {
            if (entry.getKey() < version && entry.getValue().equals(actual)) {
                problems.add("version=" + entry.getKey() + " 的 sha256 与当前内容相同：内容没变却 bump 了版本");
            }
        }
        return problems;
    }

    /** 读回已提交的文件并在**当前**标签上校验；文件缺失或不是 JSON 也是问题（不返回空单）。 */
    public static List<String> validateCommitted(Path file, List<CodeLabels.Label> labels) throws IOException {
        if (!Files.isRegularFile(file)) {
            return List.of("缺少 " + file + "：对外码表是契约产物，release 打包要收它");
        }
        com.fasterxml.jackson.databind.JsonNode root =
                com.fasterxml.jackson.databind.json.JsonMapper.builder().build()
                        .readTree(Files.readString(file, StandardCharsets.UTF_8));
        com.fasterxml.jackson.databind.JsonNode historyNode = root.path("history");
        List<History> history = new ArrayList<>();
        for (com.fasterxml.jackson.databind.JsonNode entry : historyNode) {
            history.add(new History(entry.path("version").asInt(), entry.path("sha256").asText()));
        }
        return validate(root.path("version").asInt(), history, labels);
    }

    private static List<CodeLabels.Label> sortedLabels() {
        List<CodeLabels.Label> labels = new ArrayList<>();
        for (String code : CodeLabels.all()) {
            labels.add(CodeLabels.require(code));
        }
        labels.sort(Comparator.comparing(CodeLabels.Label::code));
        return labels;
    }

    static String sha256Hex(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte value : hash) {
                hex.append(String.format(Locale.ROOT, "%02x", value));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException missing) {
            // SHA-256 是 JDK 必备算法；这里拿不到说明运行环境坏了，不能静默返回一个假哈希。
            throw new IllegalStateException("当前 JVM 没有 SHA-256", missing);
        }
    }

    /** JSON 字符串字面量：非 ASCII 原样输出（文件就是 UTF-8），只转义引号、反斜杠与控制字符。 */
    static String quote(String value) {
        StringBuilder out = new StringBuilder(value.length() + 2);
        out.append('"');
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            switch (character) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (character < 0x20) {
                        out.append(String.format(Locale.ROOT, "\\u%04x", (int) character));
                    } else {
                        out.append(character);
                    }
                }
            }
        }
        out.append('"');
        return out.toString();
    }
}
