package dev.unimute.convert;

import dev.unimute.depend.LoaderVersionLine;
import dev.unimute.depend.VersionRange;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Locale;

/**
 * 目标版本闸门：一个制品到底是不是给 1.20.1 的。
 *
 * <p><b>拒绝对不上与「读不到描述符」是两种结论</b>：本类只在<b>已经读到描述符</b>之后才被调用，
 * 详情里一律带上读的是哪一个描述符条目（{@code META-INF/mods.toml} /
 * {@code META-INF/neoforge.mods.toml} / {@code fabric.mod.json}）。描述符本身缺失由各转换器
 * 用 {@code NOT_A_*_MOD_ARTIFACT} 判，两者的码不同、归责不同：前者是「你装了别的版本」，
 * 后者是「我们没读到你的声明」。
 *
 * <p>判据只看制品自己写了什么，不靠猜：
 *
 * <ol>
 *   <li>声明了 {@code minecraft} 版本范围 → 直接求值 1.20.1 是否落在范围内，不在就
 *       {@link Mismatch}（码 {@code TARGET_VERSION_MISMATCH}）；</li>
 *   <li>没声明 MC，但声明了加载器版本 → 用已知映射推：{@code forge 47.x} 对应 1.20.1；
 *       {@code neoforge 21.x} 起对应 1.21.x，一律判不匹配。这是**正面证据**才拒；</li>
 *   <li>两者都没有 → {@link Undeclared}：我们无法证明它不匹配，不许靠猜拒绝
 *       （验收口径是记一条缺口，不是拒绝）。</li>
 * </ol>
 *
 * <p>范围解析不了时不做判断：解析失败已经在依赖校验阶段按 {@code DEPENDENCY_RANGE_UNPARSEABLE}
 * 记账，这里再拒一次会把同一件事报两遍。
 */
public sealed interface TargetVersion {

    /** 目标 MC 版本：整个加载器只服务这一个版本。 */
    String TARGET_MINECRAFT = "1.20.1";

    /** 目标版本对得上。 */
    record Accept() implements TargetVersion {}

    /** 目标版本对不上：带上是哪条证据判的。 */
    record Mismatch(String detail) implements TargetVersion {}

    /** 制品没声明 MC 版本，也没有可用的加载器版本映射：无法判定，不许拒。 */
    record Undeclared(String detail) implements TargetVersion {}

    /**
     * 制品<b>声明了</b> MC 版本范围，但语法本身坏了（缺右括号、字母、空端点）：这不是「我们没实现」，
     * 是制品写了坏值，归 {@code MOD_DEFECT} 并拒绝——原文必须贴出来，否则复查者不知道改哪一行。
     *
     * <p>与 {@link Undeclared} 的区别是判据的核心：一个是「制品没写」，一个是「制品写坏了」。
     * 两者在报表上是两栏，混成一个数会让「我们没实现区间」永远归不了零。
     *
     * @param raw     制品写的原文
     * @param clauses <b>解析不了的那几条</b>子句（不是全部子句）：贴进理由，指出坏在哪一段。
     *                「某条子句读不懂、但另一条也不满足」与「整串都读不懂」在复查时是两件事，
     *                只说「原文不合法」会把复查者引向改一条没坏的子句。
     */
    record Unparseable(String raw, List<String> clauses) implements TargetVersion {

        public Unparseable {
            clauses = List.copyOf(clauses);
        }
    }

    /**
     * 制品只声明了加载器版本，而那条编号指向<b>我们编号表里没有、且比表里最新一代还新</b>的版本线。
     *
     * <p>与 {@link Undeclared} 的区别就是「我们认不出这个编号线」与「制品什么都没声明」：
     * 前者是制品<b>给了</b>正面证据、证据指向一代我们没有的编号，按「不确定默认拒绝」拒绝；
     * 后者是制品没提要求，没有任何可违反的东西，记一行观察放行。
     * 与 {@link Mismatch} 的区别是证据强度：{@code Mismatch} 能说出「它要 X、我们是 Y」，
     * 这一档只能说「它要的那一代我们不认识」——所以 detail 必须贴原文与已知的编号线，别替作者翻译成 MC 版本。
     *
     * <p>只在制品<b>没有</b>声明 MC 版本区间时产生：声明了区间就以区间为准（区间满足即放行，
     * 由 {@link #decide(List, String, List, String)} 的两道闸门保证），不许拿编号线去否决一条已经满足的区间声明。
     *
     * @param detail 证据位置 + 原文 + 已知编号线，玩家与复查者据此判断是换制品还是等我们补表
     */
    record UnknownLine(String detail) implements TargetVersion {}

    /**
     * 一条加载器版本证据：{@code source} 写明它出自描述符的哪一处，{@code range} 是原文。
     *
     * <p><b>为什么要多条</b>：NeoForge 的顶层 {@code loaderVersion} 常写成 {@code "[1,)"}——它恒真，
     * 反推不出 MC 版本线；真正携带版本线的是 {@code [[dependencies.<modid>]] modId = "neoforge"}
     * 那一行的 {@code versionRange}（例如 {@code "[21.0.110-beta,)"} 就是 1.21 线）。
     * 只读前者，这类制品会以「判不了」的样子进来。
     *
     * <p>证据按可信度排序，第一条能反推出 MC 版本线的作数。
     */
    record LoaderVersion(String source, String range) {}

    /**
     * 判定一次。
     *
     * @param minecraftRange 制品声明的 MC 版本范围，没有就 {@code null}
     * @param loaderName     来源加载器（{@code fabric} / {@code forge} / {@code neoforge}），用于选映射
     * @param loaderRange    对加载器本身的版本要求，没有就 {@code null}
     */
    static TargetVersion decide(
            String minecraftRange, String loaderName, String loaderRange, String descriptor) {
        return decide(
                minecraftRange == null || minecraftRange.isBlank() ? List.of() : List.of(minecraftRange),
                loaderName,
                loaderVersions(loaderRange, descriptor),
                descriptor);
    }

    /** 单条加载器版本范围 → 证据列表；空值给空列表。 */
    static List<LoaderVersion> loaderVersions(String loaderRange, String descriptor) {
        String from = descriptor == null || descriptor.isBlank() ? "描述符（未指明条目）" : descriptor;
        return Optional.ofNullable(loaderRange)
                .map(String::strip)
                .filter(range -> !range.isEmpty())
                .map(range -> List.of(new LoaderVersion(from + "#loaderVersion", range)))
                .orElse(List.of());
    }

    /**
     * 判定一次，MC 版本可以写成多条子句（{@code fabric.mod.json} 允许 {@code depends.minecraft} 是子句数组，
     * 语义是「任一子句成立即可」）。
     *
     * <p>子句数组必须逐条求值：只看第一条会把 {@code ["1.21","1.21.1"]} 当成「读不到」，
     * 于是 1.21.1 的制品以「没声明版本」的样子通过闸门——这是最坏的一种误放。
     *
     * @param minecraftRanges 制品声明的 MC 版本子句，空表示没声明
     * @param descriptor      读到这些声明的描述符条目（如 {@code META-INF/neoforge.mods.toml}）；
     *                        写进详情，验收据此区分「制品写了别的版本」与「我们没读到描述符」
     */
    static TargetVersion decide(
            List<String> minecraftRanges, String loaderName, String loaderRange, String descriptor) {
        return decide(minecraftRanges, loaderName, loaderVersions(loaderRange, descriptor), descriptor);
    }

    /**
     * 判定一次，加载器版本可以是多条证据（顶层 {@code loaderVersion} 与加载器依赖行）。
     *
     * <p><b>两道闸门是独立的</b>：MC 版本区间命中也<em>不</em>直接放行。{@code minecraftVersion = "[1,)"}
     * 对任何版本都成立，过了它并不说明制品是给 1.20.1 编的；版本线还得看加载器版本证据。
     * 只有加载器证据<b>正面</b>指出「指向比我们新的 MC」才拒——这正是
     * {@code cloth-config-15.0.140-neoforge}（{@code loaderVersion="[1,)"}、依赖
     * {@code neoforge "[21.0.110-beta,)"}）该被拒的理由，而不是「我们看不懂区间」。
     */
    static TargetVersion decide(
            List<String> minecraftRanges,
            String loaderName,
            List<LoaderVersion> loaderVersions,
            String descriptor) {
        String from = descriptor == null || descriptor.isBlank() ? "描述符（未指明条目）" : descriptor;
        if (!minecraftRanges.isEmpty()) {
            List<String> unreadable = new ArrayList<>();
            for (String clause : minecraftRanges) {
                Boolean matches = VersionRange.matchesOrNull(clause, TARGET_MINECRAFT);
                if (matches == null) {
                    unreadable.add(clause);
                } else if (matches) {
                    TargetVersion line = fromLoader(loaderName, loaderVersions, from);
                    return line instanceof Mismatch ? line : new Accept();
                }
            }
            if (unreadable.isEmpty()) {
                return new Mismatch(from + " 声明 minecraft " + minecraftRanges + "（modId=minecraft 的依赖行），目标版本 "
                        + TARGET_MINECRAFT + " 不在该范围内");
            }
            // 子句之间是「任一成立即可」，所以只要有一条读不懂就不能判「不满足」：
            // 那一条可能正是唯一成立的那条。整串拒绝，并把读不懂的子句逐条交出去。
            return new Unparseable(String.join(",", minecraftRanges), unreadable);
        }
        if (loaderVersions.isEmpty()) {
            return new Undeclared(from + " 读到了，但既没有 minecraft 版本声明，也没有加载器版本声明："
                    + "这是「制品没写版本」，不是「我们没读到描述符」");
        }
        return fromLoader(loaderName, loaderVersions, from);
    }

    /**
     * 加载器版本 → 目标 MC 的映射，<b>只认一张有据可查的表</b>。
     *
     * <p>表里没有的写法一律 {@link Undeclared}：<b>不许按数字大小猜</b>。曾经这里把
     * {@code neoforge [4,)} 读成「主版本 4 → 1.21 以后」——那是个编出来的对应关系，
     * 模组完全合规却被判不匹配，正是「假缺口」的形状。判不了就说「判不了」，记缺口放行。
     *
     * <table>
     *   <caption>已知对应（来源：各版本线的实际编号）</caption>
     *   <tr><th>加载器</th><th>版本段</th><th>对应 MC</th></tr>
     *   <tr><td>forge</td><td>47.x</td><td>1.20.1</td></tr>
     *   <tr><td>neoforge</td><td>20.4 / 20.6</td><td>1.20.x</td></tr>
     * </table>
     */
    /**
     * 一条证据与它反推出的 MC 版本线。
     *
     * <p>接口里不能有 private 的嵌套类型，所以它是接口成员；语义上只服务于
     * {@link #fromLoader}，外部不应构造它。
     */
    record Inferred(LoaderVersion evidence, String minecraft) {}

    private static TargetVersion fromLoader(
            String loaderName, List<LoaderVersion> loaderVersions, String descriptor) {
        String loader = loaderName == null ? "" : loaderName.toLowerCase(Locale.ROOT);
        Optional<TargetVersion> inferred = loaderVersions.stream()
                .map(entry -> inference(loader, entry))
                .flatMap(Optional::stream)
                .findFirst()
                .map(inferredLine -> verdictOf(inferredLine, loader));
        if (inferred.isPresent()) {
            return inferred.get();
        }
        // 反推不出来有两种性质，必须分开：编号指向表里没有、还比最新一代更新的线 ⇒ 我们认不出，拒；
        // 其余（家族认识只是次版本没见过、下限比已知都老、只写恒真下限）⇒ 记观察放行。
        for (LoaderVersion entry : loaderVersions) {
            if (LoaderVersionLine.declaresUnrecognizedNewerLine(loader, entry.range())) {
                return new UnknownLine(entry.source() + " 的 " + loader + " 版本 \"" + entry.range()
                        + "\" 指向一条我们没有的编号线（已知编号只到 " + LoaderVersionLine.knownLines(loader)
                        + "）：认不出这一代，按「不确定默认拒绝」不进运行期；"
                        + "本加载器只服务 " + TARGET_MINECRAFT);
            }
        }
        return new Undeclared(descriptor + " 里 " + loader + " 的加载器版本证据（"
                + described(loaderVersions) + "）都反推不出 MC 版本线（不在已知编号表里）："
                + "判不了就记观察，不许猜一个版本号拒绝");
    }

    /** 一条证据能反推出什么：反推不出就是空，由调用方接着看下一条。 */
    private static Optional<Inferred> inference(String loader, LoaderVersion evidence) {
        return Optional.ofNullable(evidence)
                .map(LoaderVersion::range)
                .flatMap(range -> LoaderVersionLine.mcVersionOf(loader, range))
                .map(minecraft -> new Inferred(evidence, minecraft));
    }

    private static TargetVersion verdictOf(Inferred inferred, String loader) {
        String wanted = inferred.minecraft();
        int order = compare(wanted, TARGET_MINECRAFT);
        if (order > 0) {
            // 加载器版本反推出的 MC 版本比我们新：这是硬证据——制品是给别的版本编的，不是我们没实现。
            LoaderVersion evidence = inferred.evidence();
            return new Mismatch(evidence.source() + " 的 " + loader + " 版本 \"" + evidence.range() + "\" 指向 MC "
                    + wanted + "，而本加载器只服务 " + TARGET_MINECRAFT + "（制品目标版本不符）");
        }
        // 相等是正对上，比我们老只是下限更低、可能仍然兼容：两种都放行。
        return new Accept();
    }

    /** 把证据原文串成一行，供「反推不出来」的观察写清读到了什么。 */
    private static String described(List<LoaderVersion> loaderVersions) {
        return loaderVersions.stream()
                .map(entry -> entry.source() + " \"" + entry.range() + "\"")
                .reduce((left, right) -> left + "、" + right)
                .orElse("（空）");
    }

    /** 点分版本比较：左侧新给正、相等给 0、更老给负；缺段补 0。 */
    private static int compare(String left, String right) {
        List<Integer> leftSegments = segmentsOf(left);
        List<Integer> rightSegments = segmentsOf(right);
        int length = Math.max(leftSegments.size(), rightSegments.size());
        for (int index = 0; index < length; index++) {
            int l = index < leftSegments.size() ? leftSegments.get(index) : 0;
            int r = index < rightSegments.size() ? rightSegments.get(index) : 0;
            if (l != r) {
                return Integer.compare(l, r);
            }
        }
        return 0;
    }

    private static List<Integer> segmentsOf(String version) {
        List<Integer> segments = new java.util.ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (int index = 0; index < version.length(); index++) {
            char character = version.charAt(index);
            if (Character.isDigit(character)) {
                current.append(character);
            } else if (current.length() > 0) {
                segments.add(Integer.valueOf(current.toString()));
                current.setLength(0);
            }
        }
        if (current.length() > 0) {
            segments.add(Integer.valueOf(current.toString()));
        }
        return segments;
    }

    /** 便于日志与验收打印的一行结论。 */
    static String describe(TargetVersion verdict) {
        return switch (verdict) {
            case Accept accept -> "目标版本匹配 " + TARGET_MINECRAFT;
            case Mismatch mismatch -> "目标版本不匹配：" + mismatch.detail();
            case Undeclared undeclared -> "目标版本未声明：" + undeclared.detail();
            case Unparseable unparseable -> "MC 版本范围语法不合法：" + unparseable.raw();
            case UnknownLine unknown -> "加载器编号线不认识（拒绝）：" + unknown.detail();
            // 不许补 default：穷尽性由编译器守，sealed 加子类型时这里必须编译失败。
            // SC007 目前把接口里的 LoaderVersion/Inferred（非子类型的嵌套 record）当成叶子，
            // 是本判据的假阳性，由主在检查器侧按真实子类型枚举修；这里不为过闸拆掉保护。
        };
    }

    /** 供调用方遍历的结论种类名，避免用 instanceof 串起长链。 */
    static List<String> kinds() {
        return List.of("accept", "mismatch", "undeclared", "unparseable", "unknown-line");
    }
}
