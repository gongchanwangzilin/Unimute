package dev.unimute.report;

import dev.unimute.failure.CodeLabels;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * 对外码表契约的生成器：四栏（{@code code / category / player / fix}）+ 内容哈希 + 规范化算法说明。
 *
 * <p><b>仓库里不保留任何内容派生的契约快照。</b>全文由本类生成，CI 在每次构建时产出并按 commit 上传 artifact；
 * 发布件里带一份。这样「别人往码表里加一个码」不会再让谁去 bump 一个写在代码里的版本号——
 * 版本的唯一来源是**产生这份文件的构建**（commit sha），它写在指纹行里，仅供人读。
 *
 * <p><b>过期判定只看 sha256</b>：{@code version} 是不可比较的构建标识，下游不许拿它做大小/先后判断。
 *
 * <p><b>单一来源</b>：只读 {@link CodeLabels}，不手写任何一条文案。
 */
public final class CodesContractExport {

    /**
     * 内容哈希的规范化算法：下游照这句话就能自己重算，不必读我们的实现。
     */
    public static final String CANONICAL =
            "entries sorted by code ascending; each line = code\\tcategory\\tplayer\\tfix; "
                    + "lines joined by \\n with a trailing \\n; UTF-8";

    private static final com.fasterxml.jackson.databind.ObjectMapper MAPPER =
            new com.fasterxml.jackson.databind.ObjectMapper();

    private CodesContractExport() {}

    /** 生成整份 JSON 文本（UTF-8、LF、末尾一个换行）：只由码表内容决定，不含时间/版本/路径。 */
    public static String json() {
        List<CodeLabels.Label> labels = sortedLabels();
        StringBuilder out = new StringBuilder();
        out.append("{\n");
        out.append("  \"reportVersion\": 1,\n");
        out.append("  \"table\": \"dev.unimute.failure.CodeLabels\",\n");
        out.append("  \"canonical\": ").append(quote(CANONICAL)).append(",\n");
        out.append("  \"sha256\": ").append(quote(contentSha256(labels))).append(",\n");
        out.append("  \"note\": ").append(quote("由 CodeLabels 单一来源生成；四栏：code / category / player / fix。"
                + "字段语义：player=给玩家的一句、fix=给玩家的一句修法、owner/tracking=内部跟进（不面向玩家，IDE 可选择不显示）。"
                + "判过期只看 sha256；version（在指纹行里，由构建写入）仅供人读，不是可比较的序号。"
                + "本契约只增减字段、不改既有字段形状：将来要写多步修法就加 fixSteps 数组，不改 fix 的形状。"
                + "net/fabricmc、net/minecraftforge、org/spongepowered 三个原生包码是 provisional：等 P7b 有产出点后才登记，"
                + "IDE 侧在那之前继续标 provisional=true。")).append(",\n");
        out.append("  \"entries\": [\n");
        List<CodeLabels.Label> labelsFinal = labels;
        for (int index = 0; index < labelsFinal.size(); index++) {
            CodeLabels.Label label = labelsFinal.get(index);
            out.append("    {\"code\": ").append(quote(label.code()));
            out.append(", \"category\": ").append(quote(label.owner().name()));
            out.append(", \"player\": ").append(quote(label.player()));
            out.append(", \"fix\": ").append(quote(label.fix()));
            out.append(", \"owner\": ").append(quote(label.owner().name()));
            out.append(", \"tracking\": ").append(quote(label.clause()));
            out.append('}');
            out.append(index + 1 < labelsFinal.size() ? ",\n" : "\n");
        }
        out.append("  ]\n");
        out.append("}\n");
        return out.toString();
    }

    /**
     * 指纹行（{@code codes-contract.sha256}）：{@code <sha256>  <version>}。
     *
     * @param version 产生这份文件的构建标识（commit sha 或构建号）；只供人读，下游判过期只看 sha256
     */
    public static String stamp(String version) {
        String label = version == null || version.isBlank() ? "dev" : version.trim();
        return contentSha256(sortedLabels()) + "  " + label + "\n";
    }

    /** 四栏内容的 sha256：按码升序，每行 {@code code TAB category TAB player TAB fix}，UTF-8。 */
    public static String contentSha256(List<CodeLabels.Label> labels) {
        StringBuilder canonical = new StringBuilder();
        for (CodeLabels.Label label : sorted(labels)) {
            canonical.append(label.code()).append('\t')
                    .append(label.owner().name()).append('\t')
                    .append(label.player()).append('\t')
                    .append(label.fix()).append('\n');
        }
        return sha256Hex(canonical.toString());
    }

    /** 码表里的全部标签，按码升序。 */
    public static List<CodeLabels.Label> sortedLabels() {
        List<CodeLabels.Label> labels = new ArrayList<>();
        for (String code : CodeLabels.all()) {
            labels.add(CodeLabels.require(code));
        }
        return sorted(labels);
    }

    private static List<CodeLabels.Label> sorted(List<CodeLabels.Label> labels) {
        List<CodeLabels.Label> copy = new ArrayList<>(labels);
        copy.sort(Comparator.comparing(CodeLabels.Label::code));
        return copy;
    }

    /** 读回一份生成好的 JSON（CI 产物与仓库里的东西逐字节比对用）。 */
    public static com.fasterxml.jackson.databind.JsonNode parse(String text) throws java.io.IOException {
        return MAPPER.readTree(text);
    }

    static String sha256Hex(String text) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte value : hash) {
                hex.append(String.format(Locale.ROOT, "%02x", value));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException missing) {
            // SHA-256 是 JDK 必备算法；拿不到说明运行环境坏了，不能静默返回一个假哈希。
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
