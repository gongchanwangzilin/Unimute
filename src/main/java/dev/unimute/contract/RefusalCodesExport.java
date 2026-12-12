package dev.unimute.contract;

import dev.unimute.failure.CapabilityGapCodes;
import dev.unimute.failure.CodeLabels;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * {@code docs/refusal-codes.json} 的唯一生成点：机器可读码表。
 *
 * <p>为什么要有它：IDE 侧与启动器要按「码表版本」显示中文提示，而码的中文文案只存在一处——
 * {@link CodeLabels} 那张表。任何第二份词表都会与它分叉，分叉之后同一条拒绝在界面上是一种说法、
 * 在日志里是另一种说法，读的人无从判断谁是对的。所以这份 JSON <b>只从表生成</b>，不手写、不抄。
 *
 * <p><b>两向可核对</b>：{@code RefusalCodesExportTest} 同时钉住两个方向——
 * 表里每个码都出现在 JSON 里、JSON 里每个码都能在表里查到；再用「生成结果与仓内文件逐字节相同」
 * 把第三条路堵死（改了表却忘了重新生成，构建就红）。
 *
 * <p><b>记账事件码不进这张表</b>：{@code EventCodes} 不是拒绝，它进统计会把通过率的分母判死
 * （见 {@code EventCodes} 类注释）。它由 {@code EventCodes} 自己那条线承载，这里只声明这条边界。
 *
 * <p>字段：{@code code} 稳定码名、{@code kind} 取 {@code refusal}（拒绝/缺陷/冲突/环境）或
 * {@code gap}（能力缺口，属于我方债）、{@code category} 取 {@link CodeLabels.Owner} 的枚举名、
 * {@code clause} 契约条款号、{@code zh_hint} 给玩家的一句话（与日志里那句同源）。
 * 顺序按 {@code code} 升序，输出只由表的内容决定——同一张表两次生成必然逐字节相同。
 */
public final class RefusalCodesExport {

    /** 产物路径（相对仓库根）：release 打包按这个路径收进发行包。 */
    public static final String PATH = "docs/refusal-codes.json";

    /** 表头说明：IDE 侧靠它判断这份文件的翻译从哪来、边界在哪。 */
    static final String NOTE =
            "由 CodeLabels 单一来源生成；翻译取 zh_hint，不许在别处另写一套。记账事件码（EventCodes）不进本表。";

    /**
     * 本表只收**拒绝码**：判据是「这个名字有声明处」（{@code Refusals.declaredCodes()} ∪
     * {@code CapabilityGapCodes.all()}），可判定、不需要名单。
     *
     * <p>为什么要有这一道：事件码与装配期崩溃标记**不产出拒绝判决**，它们一旦出现在按码聚合的拒绝表里，
     * 读的人会把一次崩溃算成一次拒绝——那是「exit=1 与拒绝同形」的第二版。判据写成结构式的（有没有声明处），
     * 而不是「不许出现某某名字」的黑名单：名单半年后没人敢删，而「有没有声明处」永远查得出来。
     *
     * <p>越界即抛：不在两张码表里的名字出现在 {@code CodeLabels} 里，说明有人在表外造了词，本该在登记那一步就炸。
     */
    private static void requireRefusalCode(Set<String> refusalCodes, String code) {
        if (!refusalCodes.contains(code)) {
            throw new IllegalStateException(
                    "码表里出现了不属于拒绝码的名字：" + code
                            + "——本表只导出拒绝码/缺口码（有声明处的那些），事件码与崩溃标记不许进按码聚合的拒绝表");
        }
    }

    private RefusalCodesExport() {}

    /** 生成整份 JSON 文本（UTF-8 文本，LF 换行，末尾带一个换行）。 */
    public static String json() {
        Set<String> gaps = new HashSet<>();
        for (CapabilityGapCodes.Code code : CapabilityGapCodes.Code.values()) {
            gaps.add(code.code());
        }
        List<CodeLabels.Label> labels = new ArrayList<>();
        Set<String> refusalCodes = new HashSet<>(dev.unimute.failure.Refusals.declaredCodes());
        // 缺口码的声明处是枚举本身：`all()` 已排除了「不算缺口」的那几个（它们仍是枚举成员、仍有拒绝文案）。
        for (CapabilityGapCodes.Code code : CapabilityGapCodes.Code.values()) {
            refusalCodes.add(code.code());
        }
        for (String code : CodeLabels.all()) {
            requireRefusalCode(refusalCodes, code);
            labels.add(CodeLabels.require(code));
        }
        labels.sort(Comparator.comparing(CodeLabels.Label::code));

        StringBuilder out = new StringBuilder();
        out.append("{\n");
        out.append("  \"reportVersion\": 1,\n");
        out.append("  \"table\": \"dev.unimute.failure.CodeLabels\",\n");
        out.append("  \"note\": ").append(quote(NOTE)).append(",\n");
        out.append("  \"entries\": [\n");
        for (int index = 0; index < labels.size(); index++) {
            CodeLabels.Label label = labels.get(index);
            out.append("    {\"code\": ").append(quote(label.code()));
            out.append(", \"kind\": ").append(quote(gaps.contains(label.code()) ? "gap" : "refusal"));
            out.append(", \"category\": ").append(quote(label.owner().name()));
            out.append(", \"clause\": ").append(quote(label.clause()));
            out.append(", \"zh_hint\": ").append(quote(label.player()));
            out.append('}');
            out.append(index + 1 < labels.size() ? ",\n" : "\n");
        }
        out.append("  ]\n");
        out.append("}\n");
        return out.toString();
    }

    /** JSON 字符串字面量。非 ASCII 原样输出（文件本身就是 UTF-8），只转义引号、反斜杠与控制字符。 */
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
                        out.append(String.format("\\u%04x", (int) character));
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
