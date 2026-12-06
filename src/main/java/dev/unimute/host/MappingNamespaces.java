package dev.unimute.host;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 命名空间的<b>唯一</b>解析点：我们的产品词汇（{@code official} / {@code intermediary} / {@code srg}）→ 这张
 * tiny 表 header 里实际的那一列。
 *
 * <p>为什么必须有这一处：产品口径一律说「官方名（official）」，而 tiny 表头里那一列可能叫 {@code mojmap}
 * （我们自己的 1.20.1 表就是 {@code tiny 2 0 mojmap intermediary}）。把 {@code official} 直接当列名喂给
 * tiny-remapper 的后果不是「名字翻译得不好」，而是整份重写当场抛
 * {@code RuntimeException: invalid new source ns official: not in [intermediary] or mojmap}——一次启动在
 * 重写第一步就停住，而真实原因是**我们拿产品词汇当表词汇**。
 *
 * <p>为什么不把调用点的常量改成 {@code "mojmap"}：那只是把产品词汇换成某一张表的词汇。下一份表（yarn 的
 * {@code named}、SRG 的 {@code searge}、上游的 {@code official}）还会再撞一次，而 {@code official} 对外
 * （文档、诊断、IDE 的 api-map）本来就是对的名字，改它会连累一串读者。
 *
 * <p>解析不出来时**带码拒绝并列出表里实际有哪些列**——「表里没有这一列」与「我们没取到表」是两件事，
 * 前者只有把 header 原样贴出来才核得动。
 */
final class MappingNamespaces {

    /**
     * 产品词汇。这三个词是**我们**的规范身份，不随表头变；表头怎么拼由本类翻译。
     */
    static final String OFFICIAL = "official";

    static final String INTERMEDIARY = "intermediary";

    static final String SRG = "srg";

    /**
     * 每套规范身份在 tiny 表头里的可能写法，按优先顺序排列。
     *
     * <p>{@code official} 一栏里 {@code official} 排在最前：同一张表同时有 {@code official} 与 {@code mojmap}
     * 时取前者——那是上游 Fabric 的规范写法，{@code mojmap} 是我们自己那批表的叫法。两个都在时**不许**靠
     * 「谁在前取谁」，列序是排版不是语义。
     */
    private static final Map<String, List<String>> ALIASES = Map.of(
            OFFICIAL, List.of("official", "mojmap", "obf", "obfuscated", "notch"),
            INTERMEDIARY, List.of("intermediary"),
            SRG, List.of("srg", "searge"));

    /**
     * 本次重写/投影取不到可用的映射表：表在，但 header 里没有我们要的那一列（或 header 根本读不出来）。
     *
     * <p>码取自我的映射表那一族（{@code MOD_MAPPINGS_ABSENT}，{@code LOADER_DEBT}）——事实是「这张表不能用做
     * 这次投影」，归我方债，不归模组。**待办**：这一族里 `缺表` 与 `表里没有这一列` 是两个事实，规矩要求一码
     * 一事实；专用码（建议 {@code MAPPING_NAMESPACE_COLUMN_ABSENT}）登记在 {@code failure/**}（L1 的路径）之后，
     * 把下面这个常量换掉即可，判据与话术都不用动。
     */
    static final String NAMESPACE_COLUMN_ABSENT =
            dev.unimute.failure.CapabilityGapCodes.Code.MOD_MAPPINGS_ABSENT.code();

    private MappingNamespaces() {}

    /** 一张 tiny v2 表的表头：原样行 + 列名（不含 {@code tiny}/{@code 2}/{@code 0} 这三格）。 */
    record Table(Path file, String headerLine, List<String> columns) {

        boolean has(String actualColumn) {
            return columns.contains(actualColumn);
        }
    }

    /** 命名空间解析失败。带上码，而不是让调用方从文本里猜。 */
    static final class NamespaceRefused extends IllegalStateException {

        private static final long serialVersionUID = 1L;

        private final String code;

        NamespaceRefused(String code, String message) {
            super(message);
            this.code = code;
        }

        String code() {
            return code;
        }
    }

    /**
     * 读表头。tiny v2 的头行是 {@code tiny <major> <minor> <ns>…}，其后每行按 {@code c}/{@code m}/{@code f}
     * 起始、名字按列序排。
     *
     * @throws NamespaceRefused 文件读不出来、或头行不是 tiny v2（那样连「有哪些列」都答不出，必须当场拒）
     */
    static Table tableOf(Path mappings) {
        List<String> lines;
        try {
            lines = Files.readAllLines(mappings, StandardCharsets.UTF_8);
        } catch (IOException failed) {
            throw new NamespaceRefused(NAMESPACE_COLUMN_ABSENT,
                    NAMESPACE_COLUMN_ABSENT + " 映射表读不出来，本次无法确定命名空间列：file=" + mappings
                            + " reason=" + failed.getMessage());
        }
        String header = lines.isEmpty() ? "" : lines.get(0);
        String[] cells = header.split("\t", -1);
        if (cells.length < 4 || !"tiny".equals(cells[0])) {
            throw new NamespaceRefused(NAMESPACE_COLUMN_ABSENT,
                    NAMESPACE_COLUMN_ABSENT + " 映射表头不是 tiny v2（它必须说明自己有哪些命名空间列）：file="
                            + mappings + " header=" + header.replace('\t', ' ')
                            + "（tiny v2 的头形如 `tiny 2 0 mojmap intermediary`）");
        }
        List<String> columns = new ArrayList<>();
        for (int index = 3; index < cells.length; index++) {
            if (!cells[index].isEmpty()) {
                columns.add(cells[index]);
            }
        }
        return new Table(mappings, header, List.copyOf(columns));
    }

    /**
     * 产品词汇 → 这张表头里实际的那一列名。
     *
     * @throws NamespaceRefused 表里没有该身份的任何一个写法；拒绝理由里列出**实际列**与 header 原文
     */
    static String columnFor(Table table, String productNamespace) {
        List<String> aliases = aliasesOf(productNamespace);
        for (String alias : aliases) {
            if (table.has(alias)) {
                return alias;
            }
        }
        throw new NamespaceRefused(NAMESPACE_COLUMN_ABSENT,
                NAMESPACE_COLUMN_ABSENT + " 映射表里没有「" + describe(productNamespace) + "」对应的命名空间列："
                        + "missing-namespace=" + productNamespace
                        + " accepted=" + aliases
                        + " columns=" + table.columns()
                        + " header=" + table.headerLine().replace('\t', ' ')
                        + " file=" + table.file().getFileName()
                        + "（产品词汇与表头不是同一个词：同一身份在不同表里可能写作 " + aliases + "；"
                        + "这张表只有上面这些列）");
    }

    /**
     * 整份重写专用：源列必须是**字面写着 {@code official}** 的那一列，别名不算。
     *
     * <p>为什么这里不许走别名：{@link #columnFor} 允许 {@code official} 命中 {@code mojmap} 列，因为投影与
     * 读名字那几条路上「两列都指官方名」是成立的。但**重写**面对的是原版客户端 jar，里面是混淆名
     * （{@code acs}），而 `tiny 2 0 mojmap intermediary` 那张表的头一列是 mojmap 名——拿它去重写
     * 官方名 jar，一个类都改不了名，而 {@code missing} 这一栏对空转免疫（产出保留原名 ⇒ 两个条件同时为假）。
     * 真机代价：原版 jar 7436 个类一个没改名，症状跑到很远的地方（{@code BOOTSTRAP_FALLBACK_UNRESOLVED}）。
     *
     * <p>所以重写只接受一种表：{@code tiny 2 0 official mojmap intermediary}（一行三格，第一列是混淆名）。
     * **只有一份表、没有挑表这一步**——两份表就是同一次事故的下一次机会。
     *
     * @throws NamespaceRefused 表头第一列不是字面的 {@code official}
     */
    static String officialColumnOf(Table table) {
        if (table.columns().isEmpty() || !OFFICIAL.equals(table.columns().get(0))) {
            throw new NamespaceRefused(NAMESPACE_COLUMN_ABSENT,
                    NAMESPACE_COLUMN_ABSENT + " 整份重写只接受 `tiny 2 0 official mojmap intermediary` 形态的表"
                            + "（第一列必须是字面的 official：它描述的是原版客户端 jar 里的混淆名），"
                            + "而这件的表头是 " + table.headerLine().replace('	', ' ')
                            + " columns=" + table.columns()
                            + " file=" + table.file().getFileName()
                            + "（别名列不算：`mojmap intermediary` 这张表的两列都不是混淆名，"
                            + "拿它重写官方名 jar 会一个类都不改名，而 missing 对这一形态免疫）");
        }
        return OFFICIAL;
    }

    /**
     * 该身份在 {@code c}/{@code m}/{@code f} 行里的单元列号：tiny v2 的第一格是行类型，名字从第二格起按列序排。
     */
    static int nameCellIndex(Table table, String productNamespace) {
        String actual = columnFor(table, productNamespace);
        return 1 + table.columns().indexOf(actual);
    }

    private static List<String> aliasesOf(String productNamespace) {
        List<String> aliases = ALIASES.get(productNamespace);
        if (aliases == null) {
            throw new IllegalArgumentException("未知的产品命名空间词汇: " + productNamespace
                    + "（本类只翻译 " + ALIASES.keySet() + "；新增一套命名空间要同时给出它在表头里的写法）");
        }
        return aliases;
    }

    private static String describe(String productNamespace) {
        return switch (productNamespace) {
            case OFFICIAL -> "官方名（official）";
            case INTERMEDIARY -> "中介名（intermediary）";
            case SRG -> "SRG 名（srg）";
            default -> productNamespace;
        };
    }
}
