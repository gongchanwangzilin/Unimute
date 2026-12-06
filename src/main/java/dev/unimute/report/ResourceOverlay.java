package dev.unimute.report;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;

/**
 * 资源与数据包的叠放报告：<b>谁说，不是谁不许装</b>。
 *
 * <h2>为什么这一页是报告而不是闸</h2>
 *
 * <p>主流加载器把每一件被接受的模组 jar 整份当作资源包与数据包读进来，按
 * 「原版 &lt; 模组 &lt; 玩家资源包」叠放，同名文件由高优先级的那一份胜出；只有
 * {@code data/<ns>/tags/**} 与语言文件是<b>合并</b>的。若我们按资源名冲突去拒绝加载，
 * 几乎没有任何整合包能启动——那不是严格，是把严格用错了地方。
 *
 * <p>所以本类不判放行，只把发生过的事说清：<b>哪个文件、谁赢、谁被盖住、是合并还是替换</b>。
 * 语义冲突（模组 id 重名、注册项重名、依赖不满足）照旧显式拒绝，那在别的路径上。
 *
 * <h2>三条判据</h2>
 *
 * <ol>
 *   <li><b>不静默</b>：每一处同名都要有一行，哪怕赢家是原版；被盖住的那一份永远写出来；</li>
 *   <li><b>玩家包参与时要给出选择</b>：不是替他改文件，而是告诉他「你这份包盖住了模组的同名文件」，</li>
 *   <li><b>合并与替换分开</b>：两者对玩家的后果不同——合并是两边都还在（可能互相覆盖单个键），
 *       替换是另一份整个不见了。</li>
 * </ol>
 */
public final class ResourceOverlay {

    /**
     * 某个包声明的 {@code pack_format} 与运行版本不符：主流加载器只报警，我们也只报警。
     *
     * <p><b>这个码不是本层新定的。</b>同一个概念（包声明格式与运行版本不符）已经有一枚登记过的码
     * {@code RESOURCE_PACK_FORMAT_INCOMPATIBLE}（UNIM-104 那条，缺口码、不阻断）。两个名字指一件事，
     * 正是码表要防的病：报表按码聚合时会分成两栏，而它们本来是同一栏。所以这里只引用那个名字，
     * 由 {@code subject} 区分「模组包 / 玩家资源包」——同一个码，两个来源说清楚就够。
     */
    public static final String CODE_RESOURCE_PACK_FORMAT_INCOMPATIBLE = "RESOURCE_PACK_FORMAT_INCOMPATIBLE";

    /** 叠放层。枚举顺序就是叠放顺序：后一层的同名文件盖住前一层。 */
    public enum Layer {
        VANILLA("原版"),
        MOD("模组"),
        PLAYER_PACK("玩家资源包");

        private final String label;

        Layer(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /**
     * 一个来源：一件模组 jar、原版，或玩家的一个资源包。
     *
     * @param name       显示名（模组 id 或资源包文件名）
     * @param layer      叠放层
     * @param packFormat 声明的 {@code pack_format}；不知道时是 {@code -1}（不等于「匹配」）
     * @param entries    jar 内条目名（正斜杠分隔）；只看 {@code assets/} 与 {@code data/} 开头的
     */
    public record Source(String name, Layer layer, int packFormat, List<String> entries) {
        public Source {
            requireText(name, "source.name");
            Objects.requireNonNull(layer, "source.layer");
            Objects.requireNonNull(entries, "source.entries");
            entries = List.copyOf(entries);
        }
    }

    /** 一件来源贡献了什么：两个根各多少条、涉及哪些命名空间。 */
    public record Contribution(String source, Layer layer, int assets, int data, List<String> namespaces) {
        public Contribution {
            namespaces = List.copyOf(namespaces);
        }

        /** 报表里那一行：{@code sodium（模组）：assets 412 条 / data 3 条，命名空间 minecraft,sodium}。 */
        public String line() {
            return source + "（" + layer.label() + "）：assets " + assets + " 条 / data " + data + " 条，命名空间 "
                    + (namespaces.isEmpty() ? "-" : String.join(",", namespaces));
        }
    }

    /** 同一份内容在两处以上出现时，谁赢、怎么赢。 */
    public enum Resolution {
        /** 两边都还在：{@code data/<ns>/tags/**} 与语言文件按上游语义合并。 */
        MERGED("合并"),
        /** 高优先级那一份整个胜出，别的那几份这一条内容不存在了。 */
        REPLACED("替换");

        private final String label;

        Resolution(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /**
     * 一处同名。
     *
     * @param path        jar 内路径
     * @param winner      胜出的来源名
     * @param overridden  被盖住的来源名（按叠放顺序，低优先级在前）
     * @param resolution  合并还是替换
     * @param playerPack  涉及玩家资源包（赢家或输家），需要玩家自己决定
     * @param playerSource 参与这处同名的玩家资源包名；没参与时是空串。**「你的资源包」这句话必须点名是哪个**，
     *                     否则报告会写成「你的资源包与它自己撞名了」
     */
    public record Collision(
            String path,
            String winner,
            List<String> overridden,
            Resolution resolution,
            boolean playerPack,
            String playerSource) {
        public Collision {
            requireText(path, "collision.path");
            requireText(winner, "collision.winner");
            overridden = List.copyOf(overridden);
            Objects.requireNonNull(resolution, "collision.resolution");
            Objects.requireNonNull(playerSource, "collision.playerSource（不参与就传空串）");
            if (overridden.isEmpty()) {
                throw new IllegalArgumentException("同名冲突至少要有一个被覆盖者: " + path);
            }
            if (playerPack && playerSource.isBlank()) {
                throw new IllegalArgumentException("说了涉及玩家资源包，就必须点出是哪一个: " + path);
            }
        }

        /** 报表里那一行。 */
        public String line() {
            return path + " ← 胜出 " + winner + "，被覆盖 " + String.join(",", overridden)
                    + "（" + resolution.label() + "）";
        }

        /**
         * 「需要你决定」那一行：说清是谁盖住了谁。
         *
         * <p>两种形态的句子不同——玩家包赢与被玩家包盖住，动作正好相反（删自己那份 / 把自己那份往前挪）。
         */
        public String choiceLine() {
            String covered = String.join(",", overridden);
            if (playerSource.equals(winner)) {
                return path + "：你的资源包 " + playerSource + " 盖住了 " + covered + " 的同名文件。"
                        + "想用模组那一份，就把它从你的资源包里删掉，或在资源包列表里把它调到模组前面。";
            }
            return path + "：模组的 " + winner + " 提供的这一份被你的资源包 " + playerSource + " 盖住了（"
                    + covered + " 那一侧）。想用模组那一份，同上的做法。";
        }
    }

    /**
     * 一次叠放的结论。
     *
     * @param contributions 逐来源贡献，顺序与输入一致
     * @param collisions    逐处同名，按路径字典序（确定性：同一份输入两次运行给同一份报告）
     * @param warnings      提醒（例如 pack_format 不匹配），一条一行
     */
    public record Report(
            List<Contribution> contributions, List<Collision> collisions, List<String> warnings) {
        public Report {
            contributions = List.copyOf(contributions);
            collisions = List.copyOf(collisions);
            warnings = List.copyOf(warnings);
        }

        /** 涉及玩家资源包的冲突：这些才是玩家需要做决定的地方。 */
        public List<Collision> playerChoices() {
            return collisions.stream().filter(Collision::playerPack).toList();
        }
    }

    private ResourceOverlay() {}

    /**
     * 算出叠放报告。
     *
     * @param sources          按叠放顺序给出（原版在前，玩家包在后）；顺序即优先级
     * @param expectedPackFormat 本次游戏接受的 {@code pack_format}；{@code -1} 表示不知道，此时不报不匹配
     */
    public static Report report(List<Source> sources, int expectedPackFormat) {
        Objects.requireNonNull(sources, "sources");
        List<Contribution> contributions = new ArrayList<>();
        Map<String, List<Integer>> holders = new LinkedHashMap<>();
        List<String> warnings = new ArrayList<>();
        for (int index = 0; index < sources.size(); index++) {
            Source source = sources.get(index);
            int assets = 0;
            int data = 0;
            TreeSet<String> namespaces = new TreeSet<>();
            for (String entry : source.entries()) {
                if (entry.startsWith("assets/")) {
                    assets++;
                } else if (entry.startsWith("data/")) {
                    data++;
                } else {
                    continue;
                }
                namespaces.add(namespaceOf(entry));
                holders.computeIfAbsent(entry, key -> new ArrayList<>()).add(index);
            }
            contributions.add(new Contribution(
                    source.name(), source.layer(), assets, data, List.copyOf(namespaces)));
            if (expectedPackFormat > 0 && source.packFormat() > 0 && source.packFormat() != expectedPackFormat) {
                String subject = source.layer() == Layer.PLAYER_PACK ? "player-pack" : "mod-pack";
                warnings.add("subject=" + subject + " source=" + source.name() + " 声明的格式是 "
                        + source.packFormat() + "，本次游戏接受的是 " + expectedPackFormat
                        + "：按上游口径只提醒、不拦（码 " + CODE_RESOURCE_PACK_FORMAT_INCOMPATIBLE + "）");
            }
        }
        List<Collision> collisions = new ArrayList<>();
        for (Map.Entry<String, List<Integer>> entry : holders.entrySet()) {
            if (entry.getValue().size() < 2) {
                continue;
            }
            List<Integer> ordered = new ArrayList<>(entry.getValue());
            ordered.sort(Comparator.naturalOrder());
            int winnerIndex = ordered.get(ordered.size() - 1);
            List<String> overridden = new ArrayList<>();
            String playerSource = sources.get(winnerIndex).layer() == Layer.PLAYER_PACK
                    ? sources.get(winnerIndex).name()
                    : "";
            for (int index : ordered.subList(0, ordered.size() - 1)) {
                overridden.add(sources.get(index).name());
                if (playerSource.isEmpty() && sources.get(index).layer() == Layer.PLAYER_PACK) {
                    playerSource = sources.get(index).name();
                }
            }
            collisions.add(new Collision(
                    entry.getKey(),
                    sources.get(winnerIndex).name(),
                    overridden,
                    resolutionOf(entry.getKey()),
                    !playerSource.isEmpty(),
                    playerSource));
        }
        collisions.sort(Comparator.comparing(Collision::path));
        return new Report(contributions, collisions, warnings);
    }

    /**
     * 这条路径在上游是合并还是替换。
     *
     * <p>只有两族是合并的：{@code data/<ns>/tags/**}（标签内容是各数据包并集）与语言文件
     * （{@code assets/<ns>/lang/*.json}，按键合并、后者覆盖同键）。其余一律替换——
     * 把替换说成合并会让玩家以为两份贴图都还在。
     */
    static Resolution resolutionOf(String path) {
        if (path.startsWith("data/") && path.contains("/tags/")) {
            return Resolution.MERGED;
        }
        if (path.startsWith("assets/") && path.contains("/lang/") && path.endsWith(".json")) {
            return Resolution.MERGED;
        }
        return Resolution.REPLACED;
    }

    private static String namespaceOf(String entry) {
        String[] parts = entry.split("/", 3);
        return parts.length >= 2 ? parts[1] : "-";
    }

    /** 整页文本：叠放顺序、逐来源贡献、逐处同名、玩家可选项、提醒。 */
    public static String text(Report report) {
        List<String> lines = new ArrayList<>();
        lines.add("Unimute 资源与数据包叠放 · 本次启动");
        lines.add("叠放顺序（后者盖住前者）：原版 < 模组 < 玩家资源包");
        lines.add("-".repeat(96));
        lines.add("一、每件贡献了什么");
        for (Contribution contribution : report.contributions()) {
            lines.add("  " + contribution.line());
        }
        lines.add("-".repeat(96));
        lines.add("二、同名文件 " + report.collisions().size() + " 处（逐条列出，没有静默的先到者胜）");
        if (report.collisions().isEmpty()) {
            lines.add("  没有同名文件");
        }
        for (Collision collision : report.collisions()) {
            lines.add("  " + collision.line());
        }
        lines.add("-".repeat(96));
        lines.add("三、需要你决定的地方（你自己的资源包参与了的）");
        if (report.playerChoices().isEmpty()) {
            lines.add("  没有：这次的同名文件都发生在模组与模组、模组与原版之间，加载器按叠放顺序处理并逐条列出。");
        }
        for (Collision collision : report.playerChoices()) {
            lines.add("  " + collision.choiceLine());
        }
        lines.add("-".repeat(96));
        lines.add("四、提醒");
        if (report.warnings().isEmpty()) {
            lines.add("  没有");
        }
        for (String warning : report.warnings()) {
            lines.add("  " + warning);
        }
        return String.join("\n", lines) + "\n";
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("叠放报告字段不得为空: " + field);
        }
    }
}
