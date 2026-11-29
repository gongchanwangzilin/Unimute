package dev.unimute.convert;

import dev.unimute.depend.VersionRange;
import java.util.List;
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
                loaderRange,
                descriptor);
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
        String from = descriptor == null || descriptor.isBlank() ? "描述符（未指明条目）" : descriptor;
        if (!minecraftRanges.isEmpty()) {
            boolean anyUnparseable = false;
            for (String clause : minecraftRanges) {
                Boolean matches = VersionRange.matchesOrNull(clause, TARGET_MINECRAFT);
                if (matches == null) {
                    anyUnparseable = true;
                } else if (matches) {
                    return new Accept();
                }
            }
            if (!anyUnparseable) {
                return new Mismatch(from + " 声明 minecraft " + minecraftRanges + "（modId=minecraft 的依赖行），目标版本 "
                        + TARGET_MINECRAFT + " 不在该范围内");
            }
            return new Undeclared(from + " 的 MC 版本范围 " + minecraftRanges
                    + " 里有本加载器无法解析的子句，无法判定目标版本（描述符读到了，是范围写法不认）");
        }
        if (loaderRange == null || loaderRange.isBlank()) {
            return new Undeclared(from + " 读到了，但既没有 minecraft 版本声明，也没有加载器版本声明："
                    + "这是「制品没写版本」，不是「我们没读到描述符」");
        }
        return fromLoader(loaderName, loaderRange, from);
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
    private static TargetVersion fromLoader(String loaderName, String loaderRange, String descriptor) {
        String loader = loaderName == null ? "" : loaderName.toLowerCase(Locale.ROOT);
        Integer major = firstMajor(loaderRange);
        if (major == null) {
            return new Undeclared(descriptor + " 的加载器版本 \"" + loaderRange
                    + "\" 里没有可读的主版本号，无法判定目标版本");
        }
        if (loader.equals("forge")) {
            if (major >= 47 && major < 48) {
                return new Accept();
            }
            return new Undeclared(descriptor + " 的 Forge 加载器版本 \"" + loaderRange + "\"（主版本 " + major
                    + "）不在已知映射表里，无法判定目标版本");
        }
        if (loader.equals("neoforge")) {
            Integer minor = secondSegment(loaderRange);
            if (major == 20 && minor != null && (minor == 4 || minor == 6)) {
                return new Accept();
            }
            return new Undeclared(descriptor + " 的 NeoForge 加载器版本 \"" + loaderRange
                    + "\" 不在已知映射表里，无法判定目标版本");
        }
        return new Undeclared(descriptor + " 的来源加载器 " + loader + " 没有已知的版本映射，无法判定目标版本");
    }

    /** 取第二段数字（{@code 20.4.80} → 4）；没有第二段返回 {@code null}。 */
    private static Integer secondSegment(String range) {
        String trimmed = range.trim();
        int dot = trimmed.indexOf('.');
        if (dot < 0) {
            return null;
        }
        StringBuilder digits = new StringBuilder();
        for (int index = dot + 1; index < trimmed.length(); index++) {
            char current = trimmed.charAt(index);
            if (Character.isDigit(current)) {
                digits.append(current);
            } else {
                break;
            }
        }
        return digits.isEmpty() ? null : Integer.valueOf(digits.toString());
    }

    /** 从范围文本里取第一个数字段（{@code [21.0.110-beta,)} → 21）。 */
    private static Integer firstMajor(String range) {
        StringBuilder digits = new StringBuilder();
        boolean started = false;
        for (int index = 0; index < range.length(); index++) {
            char current = range.charAt(index);
            if (Character.isDigit(current)) {
                started = true;
                digits.append(current);
            } else if (started) {
                break;
            }
        }
        if (digits.isEmpty()) {
            return null;
        }
        return Integer.valueOf(digits.toString());
    }

    /** 便于日志与验收打印的一行结论。 */
    static String describe(TargetVersion verdict) {
        return switch (verdict) {
            case Accept accept -> "目标版本匹配 " + TARGET_MINECRAFT;
            case Mismatch mismatch -> "目标版本不匹配：" + mismatch.detail();
            case Undeclared undeclared -> "目标版本未声明：" + undeclared.detail();
        };
    }

    /** 供调用方遍历的结论种类名，避免用 instanceof 串起长链。 */
    static List<String> kinds() {
        return List.of("accept", "mismatch", "undeclared");
    }
}
