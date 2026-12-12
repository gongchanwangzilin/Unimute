package dev.unimute.depend;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * 加载器版本号 → 它对应的 Minecraft 版本线。
 *
 * <p>为什么需要一条独立判据：模组作者经常把 {@code minecraftVersion} 写成 {@code "[1,)"}（等于没写），
 * 光靠 MC 版本区间会把 1.21 的制品放进来；而加载器版本号是编码了 MC 版本的，反推它比读作者的手写字段更硬。
 *
 * <table>
 *   <caption>已知编码（来源：各加载器实际发行编号，不是推测）</caption>
 *   <tr><th>加载器</th><th>版本下限</th><th>对应 MC</th></tr>
 *   <tr><td>forge</td><td>43.x / 44.x / 45.x / 46.x / 47.x</td><td>1.19.2 / 1.19.3 / 1.19.4 / 1.20 / 1.20.1</td></tr>
 *   <tr><td>neoforge</td><td>47.1.x</td><td>1.20.1（从 Forge 47.x 分叉）</td></tr>
 *   <tr><td>neoforge</td><td>20.2 / 20.4 / 20.6 / 21.0 / 21.1</td><td>1.20.2 / 1.20.4 / 1.20.6 / 1.21 / 1.21.1</td></tr>
 * </table>
 *
 * <p><b>取的是区间下限</b>：{@code [46,)} 表示「至少 46」，它的确是给 1.20 线及以后的制品，不是给 1.21 的。
 * 拿下限和我们的目标比，只拒「下限已经比我们新」的制品——那是硬证据；下限更老的制品可能仍然兼容，
 * 不许拒。
 *
 * <p>判不出来就给 {@link Optional#empty()}，由调用方按「无法判定」处理：<b>猜一个版本号比判不了更贵</b>，
 * 猜错会让我们把正常模组判成版本不符。
 */
public final class LoaderVersionLine {

    /** Forge 主版本 → MC 版本（只列有据可查的几条）。 */
    private static final List<Mapping> FORGE = List.of(
            new Mapping(43, 0, "1.19.2"),
            new Mapping(44, 0, "1.19.3"),
            new Mapping(45, 0, "1.19.4"),
            new Mapping(46, 0, "1.20"),
            new Mapping(47, 1, "1.20.1"));

    /** NeoForge：1.20.1 线是从 Forge 47.x 分叉出来的 47.1.x；1.20.2 起才改成 20.x / 21.x 编号。 */
    private static final List<Mapping> NEOFORGE = List.of(
            new Mapping(47, 1, "1.20.1"),
            new Mapping(20, 2, "1.20.2"),
            new Mapping(20, 4, "1.20.4"),
            new Mapping(20, 6, "1.20.6"),
            new Mapping(21, 0, "1.21"),
            new Mapping(21, 1, "1.21.1"));

    /** 一条对应关系：主版本、次版本（0 表示不区分）、对应 MC 版本。 */
    private record Mapping(int major, int minor, String mcVersion) {}

    private LoaderVersionLine() {}

    /**
     * 按制品的加载器版本范围反推它要的 MC 版本。
     *
     * @param loader 来源加载器（{@code forge} / {@code neoforge} / {@code fabric}）
     * @param range  制品声明的加载器版本范围原文
     * @return 反推出的 MC 版本；反推不出来就是空
     */
    public static Optional<String> mcVersionOf(String loader, String range) {
        String name = loader == null ? "" : loader.toLowerCase(Locale.ROOT);
        return lowerBound(range).<String>flatMap(lower -> switch (name) {
            case "forge" -> lookup(FORGE, lower.major(), lower.minor(), false);
            case "neoforge" -> lookup(NEOFORGE, lower.major(), lower.minor(), true);
            // Fabric loader 的版本号不含 MC 线；Fabric 制品的 MC 版本由 depends.minecraft 声明，这里不猜。
            default -> Optional.empty();
        });
    }

    /**
     * 这条加载器编号是不是指向一条我们<b>完全不认识、而且比已知表里最新的那条还新</b>的编号线。
     *
     * <p>它回答的是「不是因为模组写错、而是我们的编号表缺了这一代」。三种形态必须分开，混起来就会误杀：
     *
     * <ol>
     *   <li>下限落在已知的主版本家族里、只是次版本没见过（{@code neoforge "[47,)"}）→ <b>不是</b>新线：
     *       家族认识，判不了具体次版本，由调用方记观察；</li>
     *   <li>下限比已知最早的线还老（{@code neoforge "[1,)"}）→ <b>不是</b>新线：那是作者写的恒真下限，
     *       同样记观察；</li>
     *   <li>下限既不落在任何已知家族里、又比表里最新的那一代还大（{@code forge "[62,)"}、
     *       {@code neoforge "[26.0,)"}）→ <b>是</b>新线：我们认不出这一代，按「不确定默认拒绝」拒。</li>
     * </ol>
     *
     * <p>「最新」由表自己算（MC 版本号最大的那一条），不在代码里写数字——表一加行，判据自动跟上。
     * Fabric loader 的编号不含 MC 线（见 {@link #mcVersionOf}），对它恒 false，不许拿它拒任何 Fabric 制品。
     *
     * @param loader 来源加载器（{@code forge} / {@code neoforge}）
     * @param range  制品声明的加载器版本范围原文
     */
    public static boolean declaresUnrecognizedNewerLine(String loader, String range) {
        String name = loader == null ? "" : loader.toLowerCase(Locale.ROOT);
        List<Mapping> table = switch (name) {
            case "forge" -> FORGE;
            case "neoforge" -> NEOFORGE;
            default -> List.of();
        };
        if (table.isEmpty()) {
            return false;
        }
        int newestMajor = majorOfNewestLine(table);
        return lowerBound(range)
                .filter(lower -> table.stream().noneMatch(mapping -> mapping.major() == lower.major()))
                .filter(lower -> lower.major() > newestMajor)
                .isPresent();
    }

    /**
     * 我们认得的那几代编号，写成一行给人读（拒绝理由用）。
     *
     * <p>同一张表生成，不许在文案里另抄一份：抄的那份过期之后，拒绝理由会指着一代我们其实已经不在用的编号。
     */
    public static String knownLines(String loader) {
        String name = loader == null ? "" : loader.toLowerCase(Locale.ROOT);
        List<Mapping> table = switch (name) {
            case "forge" -> FORGE;
            case "neoforge" -> NEOFORGE;
            default -> List.of();
        };
        if (table.isEmpty()) {
            return "（" + name + " 的编号不编码 MC 版本，没有编号线可列）";
        }
        StringBuilder out = new StringBuilder(name).append(' ');
        for (int index = 0; index < table.size(); index++) {
            Mapping mapping = table.get(index);
            if (index > 0) {
                out.append('、');
            }
            out.append(mapping.major());
            if (mapping.minor() != 0) {
                out.append('.').append(mapping.minor());
            }
        }
        return out.toString();
    }

    /** 表里 MC 版本最大的那一条的主版本号——「最新一代」的编号（不在代码里写数字）。 */
    private static int majorOfNewestLine(List<Mapping> table) {
        Mapping newest = null;
        for (Mapping mapping : table) {
            if (newest == null
                    || compareSegments(segments(mapping.mcVersion()), segments(newest.mcVersion())) > 0) {
                newest = mapping;
            }
        }
        return newest.major();
    }

    private static int compareSegments(List<Integer> left, List<Integer> right) {
        int length = Math.max(left.size(), right.size());
        for (int index = 0; index < length; index++) {
            int l = index < left.size() ? left.get(index) : 0;
            int r = index < right.size() ? right.get(index) : 0;
            if (l != r) {
                return Integer.compare(l, r);
            }
        }
        return 0;
    }

    /** 一条范围的下限：主版本 + 次版本（次版本缺省为 0）。 */
    private record Lower(int major, int minor) {}

    /**
     * 区间下限的主/次版本号：{@code [46,)}、{@code [47.1.0,)}、{@code (47.2,48)}、{@code 47.4.28} 都认。
     *
     * <p>只读第一个数字段：右端点不参与「下限」判断，上界另由调用方处理。
     */
    private static Optional<Lower> lowerBound(String range) {
        return Optional.ofNullable(range)
                .map(String::strip)
                .filter(text -> !text.isEmpty())
                .flatMap(LoaderVersionLine::lowerBoundOf);
    }

    private static Optional<Lower> lowerBoundOf(String text) {
        String body = text.startsWith("[") || text.startsWith("(") ? text.substring(1) : text;
        int end = body.length();
        for (int candidate : new int[] {body.indexOf(','), body.indexOf(']'), body.indexOf(')')}) {
            if (candidate >= 0 && candidate < end) {
                end = candidate;
            }
        }
        List<Integer> segments = segments(body.substring(0, end));
        return segments.isEmpty()
                ? Optional.empty()
                : Optional.of(new Lower(segments.get(0), segments.size() > 1 ? segments.get(1) : 0));
    }

    /** 点分数字段；遇到字母就停（{@code 47.1.0-beta} 取到 47.1.0）。 */
    private static List<Integer> segments(String text) {
        List<Integer> segments = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (int index = 0; index < text.length(); index++) {
            char character = text.charAt(index);
            if (Character.isDigit(character)) {
                current.append(character);
                continue;
            }
            if (character == '.') {
                if (current.length() > 0) {
                    segments.add(Integer.valueOf(current.toString()));
                    current.setLength(0);
                }
                continue;
            }
            break;
        }
        if (current.length() > 0) {
            segments.add(Integer.valueOf(current.toString()));
        }
        return segments;
    }

    /**
     * 在映射表里找：主版本必须相等；带次版本的表项要求次版本也相等。
     *
     * <p>NeoForge 的两个时代共用主子号空间之外的写法差别就在这里：{@code 47.1} 是 1.20.1，
     * 而 {@code 20.2}/{@code 20.4}/{@code 20.6} 与 {@code 21.0}/{@code 21.1} 各有各的线。
     */
    private static Optional<String> lookup(List<Mapping> table, int major, int minor, boolean exactMinor) {
        for (Mapping mapping : table) {
            if (mapping.major() != major) {
                continue;
            }
            if (exactMinor && mapping.minor() != minor) {
                continue;
            }
            return Optional.of(mapping.mcVersion());
        }
        return Optional.empty();
    }
}
