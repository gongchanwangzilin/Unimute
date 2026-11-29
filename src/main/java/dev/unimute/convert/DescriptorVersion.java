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
     * {@code [[dependencies.<modid>]]} 里 {@code modId = "minecraft"} 那条的版本范围。
     *
     * @param toml 描述符全文（{@code META-INF/mods.toml} 或 {@code META-INF/neoforge.mods.toml}）
     * @return 版本范围原文；没声明就是空
     */
    public static Optional<String> minecraftRange(String toml) {
        boolean inDependencies = false;
        String modId = "";
        String range = "";
        for (String rawLine : toml.split("\n", -1)) {
            String line = stripComment(rawLine).trim();
            if (line.isEmpty()) {
                continue;
            }
            if (line.startsWith("[")) {
                Optional<String> found = minecraftRangeOf(inDependencies, modId, range);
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
        return minecraftRangeOf(inDependencies, modId, range);
    }

    /** 一个已结束（或正在结束）的依赖块里，modId 是 minecraft 时它的范围。 */
    private static Optional<String> minecraftRangeOf(boolean inDependencies, String modId, String range) {
        if (inDependencies && modId.equals("minecraft") && !range.isEmpty()) {
            return Optional.of(range);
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
