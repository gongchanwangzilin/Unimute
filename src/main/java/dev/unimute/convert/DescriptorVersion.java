package dev.unimute.convert;

import java.util.Optional;

/**
 * 描述符里的版本声明读取：让目标版本闸门能跑在<b>任何内容转换之前</b>。
 *
 * <h2>为什么单独抽出来</h2>
 *
 * <p>闸门原先读的是「已经转换出来的依赖表」。那意味着一个 1.21.1 的制品要先走完 access widener、
 * mixin 配置、入口点解析才会被判版本——实测代价是 ferritecore-7.0.3-fabric 在闸门前就崩在
 * {@code convertAccessWidener} 里，外部脚本读到的结论从「你装了别的版本」变成「加载器崩了」。
 * 版本是制品对外的第一条声明，必须最先判。
 *
 * <p>所以这里只做一件事：从描述符文本里读出 {@code modId = "minecraft"} 那条依赖的
 * {@code versionRange}。Forge 与 NeoForge 用同一种 {@code [[dependencies.<modid>]]} 形态，一份读取器够用；
 * Legacy Forge 的 {@code Minecraft-Version} manifest 属性不在本类范围内（v1 不做 legacy）。
 *
 * <p>确定性：顺序扫描，取第一个 {@code modId = "minecraft"} 的块，不做任何猜测与合并。
 */
public final class DescriptorVersion {

    private DescriptorVersion() {}

    /**
     * 制品声明的 MC 版本范围：<b>顶层 {@code minecraftVersion} 优先</b>，其次才是
     * {@code [[dependencies.<modid>]]} 里 {@code modId = "minecraft"} 那条。
     *
     * <p>为什么必须读顶层键：NeoForge 在这一代把 MC 版本写在 {@code minecraftVersion = "[1,)"}，
     * 只读依赖块会把它判成「没声明 MC 版本」，再退到加载器版本映射——而 {@code [1,)} 根本不该走那条路，
     * 它是合法的 Maven 区间，1.20.1 明确满足。丢掉这条声明等于把「我们没读」说成「模组没写」。
     *
     * @param toml 描述符全文（{@code META-INF/mods.toml} 或 {@code META-INF/neoforge.mods.toml}）
     * @return 版本范围原文；没声明就是空
     */
    public static Optional<String> minecraftRange(String toml) {
        Optional<String> topLevel = topLevelScalar(toml, "minecraftVersion");
        if (topLevel.isPresent()) {
            return topLevel;
        }
        return dependencyRangeOf(toml, "minecraft").map(Dependency::versionRange);
    }

    /**
     * 制品对<b>加载器自己</b>的版本要求：{@code [[dependencies.<modid>]]} 里 {@code modId} 等于加载器
     * （{@code neoforge} / {@code forge}）那条的 {@code versionRange}。
     *
     * <p>为什么目标版本闸门要读它：NeoForge 这一代的 {@code loaderVersion} 常常写成 {@code "[1,)"} 这种
     * 恒真的下限，而真正编码了 MC 版本线的是加载器依赖行——{@code versionRange = "[21.0.110-beta,)"}
     * 明说「要 1.21 线的 NeoForge」。只读 {@code loaderVersion} 会把这类制品当成「判不了」放进来。
     *
     * @param toml        描述符全文
     * @param loaderModId 加载器在依赖表里的 modId（{@code neoforge} / {@code forge}）
     * @return 那条依赖；没声明就是空
     */
    public static Optional<Dependency> loaderDependency(String toml, String loaderModId) {
        return dependencyRangeOf(toml, loaderModId);
    }

    /**
     * 一条依赖声明：{@code modId} 与它的 {@code versionRange}。
     *
     * @param modId        依赖的模组标识
     * @param versionRange 依赖要求的版本范围原文
     */
    public record Dependency(String modId, String versionRange) {}

    /** 描述符里 {@code modId} 等于给定标识的第一条依赖块的范围。 */
    private static Optional<Dependency> dependencyRangeOf(String toml, String wanted) {
        boolean inDependencies = false;
        String modId = "";
        String range = "";
        for (String rawLine : toml.split("\n", -1)) {
            String line = stripComment(rawLine).trim();
            if (line.isEmpty()) {
                continue;
            }
            if (line.startsWith("[")) {
                Optional<Dependency> found = dependencyOf(inDependencies, modId, range, wanted);
                if (found.isPresent()) {
                    return found;
                }
                inDependencies = line.startsWith("[[dependencies.");
                modId = "";
                range = "";
                continue;
            }
            if (!inDependencies) {
                continue;
            }
            int equals = line.indexOf('=');
            if (equals < 0) {
                continue;
            }
            String key = line.substring(0, equals).trim();
            String value = unquote(line.substring(equals + 1).trim());
            if (key.equals("modId")) {
                modId = value;
            } else if (key.equals("versionRange")) {
                range = value;
            }
        }
        return dependencyOf(inDependencies, modId, range, wanted);
    }

    /**
     * 顶层（不属于任何 {@code [[...]]} 表）的标量键，如 {@code minecraftVersion = "..."}、
     * {@code loaderVersion = "..."}。
     *
     * <p>只认表头之前的顶层段：依赖块里的同名字段属于那一块，不能混作制品的顶层声明。
     */
    public static Optional<String> topLevelScalar(String toml, String key) {
        for (String rawLine : toml.split("\n", -1)) {
            String line = stripComment(rawLine).trim();
            if (line.isEmpty()) {
                continue;
            }
            if (line.startsWith("[")) {
                // 进了表块：顶层的键到这儿就结束了。
                return Optional.empty();
            }
            int equals = line.indexOf('=');
            if (equals < 0) {
                continue;
            }
            if (!line.substring(0, equals).trim().equals(key)) {
                continue;
            }
            String value = unquote(line.substring(equals + 1).trim());
            if (!value.isEmpty()) {
                return Optional.of(value);
            }
        }
        return Optional.empty();
    }

    /** 一个已结束（或正在结束）的依赖块里，modId 命中时它的声明。 */
    private static Optional<Dependency> dependencyOf(
            boolean inDependencies, String modId, String range, String wanted) {
        if (inDependencies && modId.equals(wanted) && !range.isEmpty()) {
            return Optional.of(new Dependency(modId, range));
        }
        return Optional.empty();
    }

    private static String stripComment(String line) {
        int hash = line.indexOf('#');
        return hash < 0 ? line : line.substring(0, hash);
    }

    private static String unquote(String value) {
        if (value.length() >= 2
                && (value.charAt(0) == '"' || value.charAt(0) == '\'')
                && value.charAt(value.length() - 1) == value.charAt(0)) {
            return value.substring(1, value.length() - 1);
        }
        return value;
    }
}
