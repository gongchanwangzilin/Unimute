package dev.unimute.preflight.host;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.TreeSet;

/**
 * 从 yarn 的 tiny v2 生成「yarn → intermediary」别名表。
 *
 * <p>为什么单独一个入口：yarn 的发布物本身是 {@code tiny 2 0 intermediary named}，它的方向是
 * intermediary → named，而消费方手里拿的是 **yarn 名**（模组字节码与 mixin 选择器里写的是
 * {@code net/minecraft/server/world/ServerWorld}），要的是它对应的 intermediary 名
 * （{@code net/minecraft/class_3218}）。方向反着读，所以不复用 {@code HostNameMappings.fromTinyV2}
 * 的「源→目标」口径，而是直接把行方向写死在这里。
 *
 * <p><b>硬规矩：不许从 mojmap 反推 yarn 名。</b>两个独立的人读命名体系，反推只会造出第三种名字。
 * 这份表只从 yarn 官方发布物来，且按内容寻址保存，版本由 build 号锚定（{@code 1.20.1+build.10}）。
 *
 * <p>产物两个文件，落在同一目录：
 * <ul>
 *   <li>{@code yarn-alias-<sha8>.tsv}：每行 {@code yarn 内部名\tyarn 对应的 intermediary 内部名}，升序，无表头；</li>
 *   <li>{@code yarn-alias-<sha8>.properties}：源 jar 名、源 jar sha256、tiny 头里的命名空间对、类行数、表自身 sha256。</li>
 * </ul>
 *
 * <p>失败一律以未捕获异常结束（非零退出），不做「打印一句然后继续」。
 */
public final class YarnAliasTableMain {

    private YarnAliasTableMain() {}

    public static void main(String[] args) throws IOException {
        if (args.length != 3) {
            System.err.println("REFUSED/USAGE: 需要 3 个参数 —— 用法: YarnAliasTableMain"
                    + " <yarn-v2.jar|mappings.tiny> <源 jar 名> <输出目录>");
            System.exit(2);
            return;
        }
        Path source = Path.of(args[0]);
        String sourceName = args[1];
        Path directory = Path.of(args[2]);
        if (!Files.isRegularFile(source)) {
            throw new IllegalArgumentException("找不到 yarn 表: " + source);
        }
        Files.createDirectories(directory);

        List<String> lines = readTinyLines(source);
        List<String> header = firstLine(lines);
        if (header.size() < 5 || !"tiny".equals(header.get(0)) || !"2".equals(header.get(1))) {
            throw new IllegalStateException("不是 tiny v2 表: " + String.join(" ", header));
        }
        String sourceNamespace = header.get(3);
        String targetNamespace = header.get(4);
        if (!"intermediary".equals(sourceNamespace) || !"named".equals(targetNamespace)) {
            throw new IllegalStateException("yarn 表的命名空间对不是 intermediary→named，而是 "
                    + sourceNamespace + "→" + targetNamespace + "，方向与预期不符: " + source);
        }

        TreeSet<String> rows = new TreeSet<>();
        for (String line : lines) {
            if (line.startsWith("#") || line.isBlank()) {
                continue;
            }
            String[] columns = line.split("\t");
            // 只取类行：c <intermediary> <named>。成员行以制表符开头（\tm …），不会命中这里。
            // 与 mojmap 别名表同一条规矩：只有两边名字**不同**才写行（同名是 identity）。
            if (columns.length >= 3 && "c".equals(columns[0]) && !columns[2].equals(columns[1])) {
                rows.add(columns[2] + "\t" + columns[1]);
            }
        }
        if (rows.isEmpty()) {
            throw new IllegalStateException("yarn 表里一个类行都没有，方向或格式判断有误: " + source);
        }

        String sha256 = sha256(source);
        String text = String.join("\n", rows) + "\n";
        Path table = directory.resolve("yarn-alias-" + sha256.substring(0, 8) + ".tsv");
        Files.writeString(table, text, StandardCharsets.UTF_8);
        Properties provenance = new Properties();
        provenance.add("table", table.getFileName().toString());
        provenance.add("table.sha256", sha256OfText(text));
        provenance.add("format", "tsv");
        provenance.add("columns", "named\tintermediary");
        provenance.add("namespaces", sourceNamespace + "," + targetNamespace);
        provenance.add("source.jar", sourceName);
        provenance.add("source.jar.sha256", sha256);
        provenance.add("classes", Integer.toString(rows.size()));
        provenance.add("generator", "dev.unimute.preflight.host.YarnAliasTableMain");
        Path properties = directory.resolve("yarn-alias-" + sha256.substring(0, 8) + ".properties");
        Files.writeString(properties, provenance.text(), StandardCharsets.UTF_8);
        System.out.println("table=" + table);
        System.out.println("properties=" + properties);
        System.out.println("classes=" + rows.size());
        System.out.println("source.jar.sha256=" + sha256);
    }

    /** 读 tiny 表：入口可以是 jar（取 {@code mappings/mappings.tiny}）也可以是裸 tiny 文件。 */
    private static List<String> readTinyLines(Path source) throws IOException {
        if (source.getFileName().toString().endsWith(".jar")) {
            try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(source.toFile())) {
                java.util.zip.ZipEntry entry = zip.getEntry("mappings/mappings.tiny");
                if (entry == null) {
                    throw new IllegalStateException("yarn jar 里没有 mappings/mappings.tiny: " + source);
                }
                try (java.io.InputStream stream = zip.getInputStream(entry)) {
                    return new String(stream.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
                }
            }
        }
        return Files.readAllLines(source, StandardCharsets.UTF_8);
    }

    private static List<String> firstLine(List<String> lines) {
        for (String line : lines) {
            if (!line.startsWith("#") && !line.isBlank()) {
                return List.of(line.split("\t"));
            }
        }
        return List.of();
    }

    private static String sha256(Path file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(Files.readAllBytes(file)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("JVM 不支持 SHA-256", exception);
        }
    }

    private static String sha256OfText(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("JVM 不支持 SHA-256", exception);
        }
    }

    /** 有序的 key=value 行，与索引 provenance 同一个口味（不写时间戳、不写绝对路径）。 */
    private record Properties(List<String> lines) {

        Properties() {
            this(new ArrayList<>());
        }

        void add(String key, String value) {
            lines.add(key + "=" + value);
        }

        String text() {
            return String.join("\n", lines) + "\n";
        }
    }
}
