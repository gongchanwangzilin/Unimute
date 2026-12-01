package dev.unimute.preflight.version;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * 用例夹具：按契约现造一个版本符号表目录（manifest + 一张表）。
 *
 * <p>它存在的理由与 {@link FixtureJars} 相同：用例要能在读代码时当场核对「表里到底有什么」，
 * 而不是相信一个二进制产物。sha256 由本夹具按字节算，所以「自述与实物一致」这件事在用例里是真的，
 * 不是写死的一串常量。
 */
final class TestTables {

    /** 一行表。{@code coverage} 取 {@code full} 或 {@code names-only}。 */
    record Row(String kind, String owner, String member, String descriptor, String superName,
            String interfaces, int access, String coverage) {

        static Row type(String owner) {
            return new Row("CLASS", owner, "-", "-", "java/lang/Object", "-", 1, "full");
        }

        static Row classWith(String owner, String superName, String interfaces) {
            return new Row("CLASS", owner, "-", "-", superName, interfaces, 1, "full");
        }

        static Row method(String owner, String name, String descriptor, int access) {
            return new Row("METHOD", owner, name, descriptor, "-", "-", access, "full");
        }

        static Row field(String owner, String name, String descriptor, int access) {
            return new Row("FIELD", owner, name, descriptor, "-", "-", access, "full");
        }

        static Row namesOnly(String owner) {
            return new Row("CLASS", owner, "-", "-", "java/lang/Object", "-", 1, "names-only");
        }
    }

    private TestTables() {}

    /** 写一个只有一个版本的集合：返回目录。 */
    static Path single(Path directory, String version, List<Row> rows, String... coveredPrefixes)
            throws IOException {
        ObjectNode manifest = manifest();
        lineage(manifest, version);
        ArrayNode tables = manifest.putArray("tables");
        tables.add(tableEntry(directory, version, rows, coveredPrefixes));
        writeManifest(directory, manifest);
        return directory;
    }

    /**
     * 写一个「只记每个类自己声明的成员、没有父子链」的集合（manifest 里 {@code hierarchy: false}）。
     *
     * <p>真实来源是随包发布的 {@code unimute-symtab/1} 表：它记「某版本有哪些符号」，没有 super 链。
     * 这种表下「查不到」不等于「不存在」，用例要能把它与真的缺席分开。
     */
    static Path singleWithoutHierarchy(Path directory, String version, List<Row> rows, String... coveredPrefixes)
            throws IOException {
        ObjectNode manifest = manifest();
        lineage(manifest, version);
        ObjectNode entry = tableEntry(directory, version, rows, coveredPrefixes);
        entry.put("hierarchy", false);
        manifest.putArray("tables").add(entry);
        writeManifest(directory, manifest);
        return directory;
    }

    /** manifest 的骨架：lineage 由 {@link #lineage(ObjectNode, String...)} 补。 */
    static ObjectNode manifest() {
        ObjectNode manifest = new ObjectMapper().createObjectNode();
        manifest.put("formatVersion", 1);
        return manifest;
    }

    static void lineage(ObjectNode manifest, String... versions) {
        ArrayNode lineage = manifest.putArray("lineage");
        for (String version : versions) {
            lineage.add(version);
        }
    }

    /** 造一条表条目（含写文件与算 sha256），并把它加到 manifest 的 tables 里。 */
    static ObjectNode tableEntry(Path directory, String version, List<Row> rows, String... coveredPrefixes)
            throws IOException {
        StringBuilder text = new StringBuilder("# version-table v1\n");
        rows.stream()
                .sorted((left, right) -> {
                    int byKind = left.kind().compareTo(right.kind());
                    if (byKind != 0) {
                        return byKind;
                    }
                    int byOwner = left.owner().compareTo(right.owner());
                    return byOwner != 0 ? byOwner : left.descriptor().compareTo(right.descriptor());
                })
                .forEach(row -> text
                        .append(row.kind()).append('\t')
                        .append(row.owner()).append('\t')
                        .append(row.member()).append('\t')
                        .append(row.descriptor()).append('\t')
                        .append(row.superName()).append('\t')
                        .append(row.interfaces()).append('\t')
                        .append(row.access()).append('\t')
                        .append(row.coverage()).append('\n'));
        byte[] bytes = text.toString().getBytes(StandardCharsets.UTF_8);
        String sha = VersionTables.sha256(bytes);
        String fileName = version + "-intermediary-" + sha.substring(0, 8) + ".tsv";
        Files.createDirectories(directory);
        Files.write(directory.resolve(fileName), bytes);

        ObjectNode entry = new ObjectMapper().createObjectNode();
        entry.put("version", version);
        entry.put("namespace", "intermediary");
        entry.put("path", fileName);
        entry.put("sha256", sha);
        entry.put("rows", rows.size());
        entry.put("classes", rows.stream().filter(row -> row.kind().equals("CLASS")).count());
        entry.put("members", rows.stream().filter(row -> !row.kind().equals("CLASS")).count());
        ArrayNode coverage = entry.putArray("coverage");
        for (String prefix : coveredPrefixes) {
            ObjectNode node = coverage.addObject();
            node.put("prefix", prefix);
            node.put("members", prefix.startsWith("net/minecraft/"));
        }
        ObjectNode source = entry.putObject("source");
        source.put("client.jar", "fixture-" + version);
        source.put("client.jar.sha256", "0".repeat(64));
        source.put("client.classes", rows.size());
        entry.put("generator", "dev.unimute.preflight.version.TestTables");
        entry.put("generator.version", "1");
        return entry;
    }

    static void writeManifest(Path directory, ObjectNode manifest) throws IOException {
        Files.createDirectories(directory);
        ObjectMapper mapper = new ObjectMapper();
        Files.writeString(directory.resolve("manifest.json"),
                mapper.writerWithDefaultPrettyPrinter().writeValueAsString(manifest) + "\n",
                StandardCharsets.UTF_8);
    }

    /** 把 manifest 里第一张表的 sha256 改坏：用来验证「自述与实物不符就中止」。 */
    static void corruptFirstSha(Path directory) throws IOException {
        ObjectMapper mapper = new ObjectMapper();
        ObjectNode manifest = (ObjectNode) mapper.readTree(Files.readString(directory.resolve("manifest.json")));
        ((ObjectNode) manifest.withArray("tables").get(0)).put("sha256", "0".repeat(64));
        writeManifest(directory, manifest);
    }
}
