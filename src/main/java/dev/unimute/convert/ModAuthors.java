package dev.unimute.convert;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;

/**
 * 读制品的作者声明，<b>只读不猜</b>。
 *
 * <p>这是全仓唯一取作者的地方：转换器把结果写进 {@code UmIr.Identity.authors}，
 * 报告与模组屏只读 IR，不许任何一处再解析 jar。两边的形态差得很远，所以判据写在这里一份：
 *
 * <table>
 *   <caption>两种描述符的作者形态</caption>
 *   <tr><th>来源</th><th>形态</th><th>取什么</th></tr>
 *   <tr><td>Fabric</td><td>{@code authors: ["a", "b"]}</td><td>每个字符串一条</td></tr>
 *   <tr><td>Fabric</td><td>{@code authors: [{"name": …, "contact": {…}}]}</td>
 *       <td>只取 {@code name}：{@code contact} 是联系方式，不是作者名</td></tr>
 *   <tr><td>Forge / NeoForge</td><td>{@code authors = "a, b"}</td>
 *       <td><b>整串一条</b>，不按逗号拆——拆开会把 {@code "Smith, John"} 这种名字改坏，
 *           而且上游本来就把这一栏当自由文本展示</td></tr>
 * </table>
 *
 * <p><b>缺失是空列表，不是缺口</b>：模组没写作者，我们没有可丢的东西。而<b>写坏</b>
 * （{@code authors: 42}、对象里没有 {@code name}、数组里混进非字符串）必须交出一条问题给调用方
 * 变成 {@code MOD_METADATA_INVALID}，不许静默当空——「读完是空」与「读的时候出了错」在数据上必须是两回事。
 */
public final class ModAuthors {

    /**
     * 一次读取的结果：作者列表，或一条必须变成拒绝的问题（两者不会同时有意义）。
     *
     * @param authors 作者名，按制品声明顺序；缺失时为空列表
     * @param problem 形态问题的原文（调用方补上与键名一起的定位指针）；没有问题时为 {@code null}
     */
    public record Read(List<String> authors, String problem) {

        public Read {
            authors = List.copyOf(authors);
        }

        static Read empty() {
            return new Read(List.of(), null);
        }

        static Read broken(String problem) {
            return new Read(List.of(), problem);
        }

        public boolean ok() {
            return problem == null;
        }
    }

    private ModAuthors() {}

    /**
     * Fabric 的 {@code authors}：字符串数组或 {@code {name, contact}} 对象数组。
     *
     * @param declared {@code fabric.mod.json} 的 {@code authors} 节点，可以是 {@code null}（键不存在）
     */
    public static Read fabric(JsonNode declared) {
        if (declared == null || declared.isNull() || declared.isMissingNode()) {
            return Read.empty();
        }
        if (!declared.isArray()) {
            return Read.broken("authors 必须是数组（字符串数组，或带 name 的对象数组），实际是 "
                    + declared.getNodeType());
        }
        List<String> authors = new ArrayList<>();
        for (JsonNode item : declared) {
            if (item.isTextual() && !item.asText().isBlank()) {
                authors.add(item.asText());
                continue;
            }
            if (item.isObject()) {
                JsonNode name = item.get("name");
                if (name != null && name.isTextual() && !name.asText().isBlank()) {
                    authors.add(name.asText());
                    continue;
                }
                return Read.broken("authors 的对象形态缺非空字符串字段 name（contact 是联系方式，不能当名字用）："
                        + item);
            }
            return Read.broken("authors 的每一项必须是非空字符串或带 name 的对象，实际是 " + item.getNodeType()
                    + "：" + item);
        }
        return new Read(authors, null);
    }

    /**
     * Forge / NeoForge 的 {@code authors}：TOML 里的自由文本，整串一个元素。
     *
     * <p>非字符串形态（布尔、数组）在这之前就被结构扫描按「字段要求字符串」记成
     * {@code FORGE_MOD_METADATA_INVALID} 或键缺口了，所以这里只会拿到文本或没写——
     * 两条路径都不静默：写坏的进问题栏，没写的进空列表。
     *
     * @param declared 字段原文（已去掉引号）；{@code null} 或空白表示没写
     */
    public static List<String> toml(String declared) {
        return declared == null || declared.isBlank() ? List.of() : List.of(declared);
    }
}
