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
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 从 yarn 的 tiny v2 生成「yarn 成员名 → intermediary 成员名」别名表。
 *
 * <p>为什么必须有它：`YarnAliasTableMain` 只出**类级**行（6941 条），而我们手上真实语料里有 165 条
 * 声明写的是 yarn 成员名——类我们知道（`class_known_spelling`），成员名我们一张表都没有，
 * 于是那 165 条只能记成「成员不存在」。类级表补不了成员级，这是两个层级。
 *
 * <p><b>硬规矩</b>：只从 yarn 官方发布物来，方向写死为 tiny 里的 {@code intermediary → named}；
 * 不许从 mojmap 反推，也不许拿「名字看起来像」来补行。
 *
 * <p>产物 {@code yarn-member-alias-<sha8>.tsv}，四列、无表头、按整行升序：
 * {@code namedOwner \t namedMember \t descriptor \t intermediaryMember}。
 * 描述符一律取 tiny 里的原始写法（intermediary 侧），因为 tiny 只给一份。
 * 旁附 {@code .properties}：源 jar 名与 sha256、类行数、成员行数、表自身 sha256、跳过计数与原因。
 *
 * <p>失败一律以未捕获异常结束（非零退出），不做「打印一句然后继续」。
 */
public final class YarnMemberAliasTableMain {

    private YarnMemberAliasTableMain() {}

    public static void main(String[] args) throws IOException {
        if (args.length != 3) {
            System.err.println("用法: YarnMemberAliasTableMain <yarn-v2.jar|mappings.tiny> <源 jar 名> <输出目录>");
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
        String headerLine = lines.isEmpty() ? "" : lines.get(0);
        String[] header = headerLine.split("\t");
        if (header.length < 5 || !"tiny".equals(header[0]) || !"2".equals(header[1])) {
            throw new IllegalStateException("不是 tiny v2 表: " + headerLine);
        }
        if (!"intermediary".equals(header[3]) || !"named".equals(header[4])) {
            throw new IllegalStateException("yarn 表的命名空间对不是 intermediary→named，而是 "
                    + header[3] + "→" + header[4] + "，方向与预期不符: " + source);
        }

        TreeSet<String> rows = new TreeSet<>();
        int classes = 0;
        int skippedAnonymous = 0;
        String namedOwner = null;
        for (String line : lines) {
            if (line.startsWith("#") || line.isBlank()) {
                continue;
            }
            String[] columns = line.split("\t", -1);
            if ("c".equals(columns[0])) {
                // c <intermediary> <named>
                classes++;
                namedOwner = columns.length > 2 ? columns[2] : null;
                continue;
            }
            if (!line.startsWith("\t")) {
                continue;
            }
            if (namedOwner == null) {
                // tiny v2 保证成员行一定跟在它所属的类行之后：成员行先出现说明表本身坏了。
                // 不是跳过，是这张表我们读不懂——静默跳过会让整张表少一批行而没人知道。
                throw new IllegalStateException("yarn 成员别名表在类行之前出现成员行：表本身坏了: " + source);
            }
            // 成员行：\t<m|f>\t<descriptor>\t<intermediaryName>\t<namedName>
            String[] member = line.substring(1).split("\t", -1);
            if (member.length < 4) {
                skippedAnonymous++;
                continue;
            }
            String kind = member[0];
            if (!"m".equals(kind) && !"f".equals(kind)) {
                skippedAnonymous++;
                continue;
            }
            String named = member[3];
            if (named.isBlank()) {
                // 未命名的成员（yarn 没给它名字）不是缺口，跳过要计数。
                skippedAnonymous++;
                continue;
            }
            rows.add(namedOwner + "\t" + named + "\t" + member[1] + "\t" + member[2]);
        }
        if (rows.isEmpty()) {
            throw new IllegalStateException("yarn 表里一条成员行都没取到: " + source);
        }

        StringBuilder text = new StringBuilder();
        for (String row : rows) {
            text.append(row).append('\n');
        }
        byte[] bytes = text.toString().getBytes(StandardCharsets.UTF_8);
        String sha = sha256(bytes);
        Path table = directory.resolve("yarn-member-alias-" + sha.substring(0, 8) + ".tsv");
        Files.write(table, bytes);
        String provenance = String.join("\n",
                "table=" + table.getFileName(),
                "table.sha256=" + sha,
                "format=tsv",
                "columns=namedOwner,namedMember,descriptor,intermediaryMember",
                "namespaces=named->intermediary",
                "source=" + sourceName,
                "source.sha256=" + sha256(Files.readAllBytes(source)),
                "source.class.rows=" + classes,
                "rows=" + rows.size(),
                "skipped.unnamed=" + skippedAnonymous,
                "generator=" + YarnMemberAliasTableMain.class.getName(),
                "");
        Path properties = directory.resolve(table.getFileName().toString().replace(".tsv", ".properties"));
        Files.write(properties, provenance.getBytes(StandardCharsets.UTF_8));
        System.out.println("yarn member alias rows=" + rows.size() + " classes=" + classes
                + " skipped.unnamed=" + skippedAnonymous);
        System.out.println("table " + table);
        System.out.println("properties " + properties);
    }

    private static List<String> readTinyLines(Path source) throws IOException {
        if (source.getFileName().toString().endsWith(".jar")) {
            try (ZipFile zip = new ZipFile(source.toFile())) {
                for (ZipEntry entry : java.util.Collections.list(zip.entries())) {
                    if (!entry.getName().endsWith(".tiny")) {
                        continue;
                    }
                    return new ArrayList<>(new String(zip.getInputStream(entry).readAllBytes(),
                            StandardCharsets.UTF_8).lines().toList());
                }
            }
            throw new IllegalStateException("jar 里没有 .tiny 表: " + source);
        }
        return new ArrayList<>(Files.readAllLines(source, StandardCharsets.UTF_8));
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException missing) {
            throw new IllegalStateException("JVM 不含 SHA-256", missing);
        }
    }
}
