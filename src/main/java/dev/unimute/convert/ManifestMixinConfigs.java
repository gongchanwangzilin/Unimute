package dev.unimute.convert;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 从 {@code META-INF/MANIFEST.MF} 读 {@code MixinConfigs} 声明。
 *
 * <p>为什么必须有这条路径：Forge / NeoForge 生态里最主流的 Mixin 声明位置就是 manifest 的
 * {@code MixinConfigs:} 头，而不是 {@code mods.toml} 的 {@code [[mixins]]} 表。只读 toml 会让这类制品的
 * 全部注入声明被静默丢弃、同时报「干净」——审查员的对照实验（Jade 原件 vs 只在 toml 追加一行
 * {@code [[mixins]]} 的变体）证明这两条路径必须合并成同一张声明集，否则同一批 Mixin 会一边通过一边报缺口。
 *
 * <p>{@code MANIFEST.MF} 是 RFC 822 头块：{@code 名称: 值}，以单个空格开头的行是上一行的续行（折行）。
 * 值按逗号分隔，允许前后空白与引号。这里只做搬运，不做猜测：解析不了的形态由调用方转成显式拒绝。
 */
public final class ManifestMixinConfigs {

    public static final String MANIFEST_ENTRY = "META-INF/MANIFEST.MF";

    /** 一条声明的来源指针，用于 Origin 与拒绝证据。 */
    public static final String POINTER = MANIFEST_ENTRY + "#MixinConfigs";

    /**
     * 解析结果。
     *
     * @param configs 去重后的配置路径，保持 manifest 内的出现顺序
     */
    public record Declared(List<String> configs) {
        public Declared {
            configs = List.copyOf(configs);
        }
    }

    /** manifest 形态错误：调用方必须把它变成一条带码的拒绝，不许静默跳过。 */
    public static final class Malformed extends RuntimeException {
        private static final long serialVersionUID = 1L;

        private final transient List<String> evidence;

        Malformed(String detail, List<String> evidence) {
            super(detail);
            this.evidence = List.copyOf(evidence);
        }

        public List<String> evidence() {
            return evidence;
        }
    }

    private ManifestMixinConfigs() {}

    /** 读一个制品的 manifest 声明；没有 manifest 或没有 {@code MixinConfigs} 头时返回空列表。 */
    public static Declared read(SourceJar jar) {
        if (!jar.has(MANIFEST_ENTRY)) {
            return new Declared(List.of());
        }
        String text = new String(jar.requireEntry(MANIFEST_ENTRY), StandardCharsets.UTF_8);
        String value = headerValue(text);
        if (value == null) {
            return new Declared(List.of());
        }
        return new Declared(splitConfigs(value));
    }

    /**
     * 取 {@code MixinConfigs} 头的逻辑值（已合并续行）。名字大小写不敏感（RFC 822），
     * 头块结束于第一个空行。
     */
    private static String headerValue(String text) {
        String[] lines = text.split("\r\n|\n|\r", -1);
        String currentName = null;
        StringBuilder currentValue = null;
        String found = null;
        for (int index = 0; index < lines.length; index++) {
            String line = lines[index];
            if (line.isEmpty()) {
                break;
            }
            if (line.charAt(0) == ' ') {
                if (currentName == null) {
                    throw new Malformed(
                            "MANIFEST.MF 第 " + (index + 1) + " 行是续行，但它前面没有可续的头",
                            List.of(MANIFEST_ENTRY + "#line " + (index + 1)));
                }
                currentValue.append(line, 1, line.length());
                continue;
            }
            if (currentName != null && "MixinConfigs".equalsIgnoreCase(currentName) && found == null) {
                found = currentValue.toString();
            }
            int colon = line.indexOf(':');
            if (colon <= 0) {
                throw new Malformed(
                        "MANIFEST.MF 第 " + (index + 1) + " 行不是「名称: 值」形态的头",
                        List.of(MANIFEST_ENTRY + "#line " + (index + 1)));
            }
            currentName = line.substring(0, colon).trim();
            currentValue = new StringBuilder(line.substring(colon + 1).trim());
        }
        if (currentName != null && "MixinConfigs".equalsIgnoreCase(currentName) && found == null) {
            found = currentValue.toString();
        }
        return found;
    }

    /** 逗号分隔、去引号、去空白；同一路径重复出现只算一条。空段（如结尾多余的逗号）不产生声明。 */
    private static List<String> splitConfigs(String value) {
        Set<String> unique = new LinkedHashSet<>();
        for (String raw : value.split(",")) {
            String candidate = unquote(raw.trim());
            if (candidate.isEmpty()) {
                continue;
            }
            if (!candidate.toLowerCase(Locale.ROOT).endsWith(".json")
                    || candidate.indexOf('\\') >= 0
                    || candidate.startsWith("/")
                    || candidate.contains("..")) {
                throw new Malformed(
                        "MANIFEST.MF 的 MixinConfigs 声明了不可能成立的配置路径 \"" + candidate
                                + "\"（必须是制品内的 .json 相对路径，不得逃出制品根目录）",
                        List.of(POINTER));
            }
            unique.add(candidate);
        }
        return new ArrayList<>(unique);
    }

    private static String unquote(String value) {
        if (value.length() >= 2) {
            char first = value.charAt(0);
            char last = value.charAt(value.length() - 1);
            if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                return value.substring(1, value.length() - 1).trim();
            }
        }
        return value;
    }
}
