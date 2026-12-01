package dev.unimute.symtab;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 版本谱系：哪些版本有表，以及它们谁先谁后。
 *
 * <p><b>先后顺序只从这里读。</b>版本号是不透明标识，不是能拆开比较的数——Minecraft 26.x 起换了编号方式，
 * 任何「按点号切分」或「按字典序比较」的代码都会在那之前失效：{@code "1.20.1".compareTo("1.21.1")} 恰好对，
 * 而 {@code "26.3".compareTo("1.20.1")} 会把 26.3 判成更早。所以本类只回答「在数组里谁前谁后」，
 * 没有任何一个方法做字符串比较。
 *
 * <p>谱系与随包的表必须一一对应：谱系说有、表却没有，或表在、谱系没登记，都带码拒绝。
 * 少了这一条，「这份表没覆盖这个版本」与「这个版本里没有这个符号」就会混成同一个答案。
 */
public final class VersionLineage {

    /** 谱系文件的格式标记。 */
    static final String FORMAT = "unimute-version-lineage/1";

    private static final String RESOURCE = "/symtab/lineage.json";

    /** 版本标识 → 它在谱系里的位置。用插入顺序的 Map 保证迭代顺序与文件一致。 */
    private final Map<String, Integer> order;

    /** 版本标识 → 表文件名（含内容指纹）。谱系说有表、这里却查不到，等于「有版本没数据」，必须拒。 */
    private final Map<String, String> tables;

    private VersionLineage(Map<String, Integer> order, Map<String, String> tables) {
        this.order = Collections.unmodifiableMap(order);
        this.tables = Collections.unmodifiableMap(tables);
    }

    /** 从 classpath 上的 {@code /symtab/lineage.json} 读谱系。 */
    public static VersionLineage fromClasspath() throws IOException {
        try (InputStream stream = VersionLineage.class.getResourceAsStream(RESOURCE)) {
            if (stream == null) {
                throw new IOException(SymtabCodes.LINEAGE_MALFORMED + ": classpath 上没有 " + RESOURCE);
            }
            return parse(stream.readAllBytes(), RESOURCE);
        }
    }

    /** 从目录里的 {@code lineage.json} 读谱系。 */
    public static VersionLineage fromDirectory(Path directory) throws IOException {
        Path file = directory.resolve("lineage.json");
        if (!Files.isRegularFile(file)) {
            throw new IOException(SymtabCodes.LINEAGE_MALFORMED + ": 没有谱系文件 " + file.toAbsolutePath());
        }
        return parse(Files.readAllBytes(file), file.toString());
    }

    private static VersionLineage parse(byte[] raw, String where) throws IOException {
        JsonNode root;
        try {
            root = new ObjectMapper().readTree(raw);
        } catch (IOException error) {
            throw new IOException(SymtabCodes.LINEAGE_MALFORMED + ": " + where + " 不是合法 JSON", error);
        }
        JsonNode format = root.get("format");
        if (format == null || !FORMAT.equals(format.asText())) {
            throw new IOException(SymtabCodes.LINEAGE_MALFORMED + ": " + where + " 的 format 不是 " + FORMAT);
        }
        JsonNode versions = root.get("versions");
        if (versions == null || !versions.isArray() || versions.isEmpty()) {
            throw new IOException(SymtabCodes.LINEAGE_MALFORMED + ": " + where + " 的 versions 必须是非空数组");
        }
        Map<String, Integer> order = new LinkedHashMap<>();
        for (JsonNode node : versions) {
            String version = node.asText();
            if (version.isBlank()) {
                throw new IOException(SymtabCodes.LINEAGE_MALFORMED + ": " + where + " 的 versions 里有空标识");
            }
            if (version.contains("--")) {
                throw new IOException(SymtabCodes.LINEAGE_MALFORMED
                        + ": " + where + " 里版本标识「" + version + "」含 --，与表文件名的分隔符撞车");
            }
            if (order.put(version, order.size()) != null) {
                throw new IOException(SymtabCodes.LINEAGE_MALFORMED
                        + ": " + where + " 里版本 " + version + " 出现了两次——同一个版本标识只能有一个位置");
            }
        }
        JsonNode tableNodes = root.get("tables");
        if (tableNodes == null || !tableNodes.isObject()) {
            throw new IOException(SymtabCodes.LINEAGE_MALFORMED + ": " + where + " 缺 tables（版本 → 表文件名）");
        }
        Map<String, String> tables = new LinkedHashMap<>();
        for (String version : order.keySet()) {
            JsonNode table = tableNodes.get(version);
            if (table == null || table.asText().isBlank()) {
                throw new IOException(SymtabCodes.LINEAGE_MALFORMED
                        + ": " + where + " 声明了版本 " + version + "，却没有给它表文件名");
            }
            String file = table.asText();
            // 谱系把 1.21.1 指向 1.20.1 的表，是一条能一路走到底的错：表自己的版本校验比的是**文件名里的**版本，
            // 而查询用的是**谱系里的**版本。两者不一致时，下游会拿着 1.20.1 的数据回答「1.21.1 里有没有」——
            // 每个 1.21.1 才有的符号都会被答成「没有」。所以这条必须在读谱系时就拒。
            if (!file.startsWith(version + "--")) {
                throw new IOException(SymtabCodes.LINEAGE_MALFORMED
                        + ": " + where + " 把版本 " + version + " 指向了 " + file
                        + "，文件名开头不是「" + version + "--」——这条目的表属于别的版本");
            }
            tables.put(version, file);
        }
        for (var entry : tableNodes.properties()) {
            if (!order.containsKey(entry.getKey())) {
                throw new IOException(SymtabCodes.LINEAGE_MALFORMED
                        + ": " + where + " 给了版本 " + entry.getKey() + " 一张表，但 versions 数组里没有它");
            }
        }
        return new VersionLineage(order, tables);
    }

    /** 谱系声明的全部版本，按**声明顺序**返回（不是按名字排序）。 */
    public List<String> versions() {
        return List.copyOf(order.keySet());
    }

    /** 这个版本的表文件名（含内容指纹）。不覆盖的版本返回空串。 */
    public String tableFile(String version) {
        String file = tables.get(version);
        return file == null ? "" : file;
    }

    public boolean covers(String version) {
        return order.containsKey(version);
    }

    /** 这个版本在谱系里的位置；不覆盖就返回 -1（调用方必须自己决定这算不算错误，本类不替它返回假值）。 */
    public int position(String version) {
        Integer index = order.get(version);
        return index == null ? -1 : index;
    }

    /**
     * 比 {@code version} 更早、且谱系里确实有表的版本，**由近到远**。
     *
     * <p>只按声明顺序取，不比较版本号字符串。不覆盖的版本返回空列表——调用方据此回答「没覆盖」，
     * 而不是「没有更早的版本」。
     */
    public List<String> earlierVersions(String version) {
        int index = position(version);
        if (index < 0) {
            return List.of();
        }
        List<String> earlier = new ArrayList<>(index);
        for (String candidate : order.keySet()) {
            if (order.get(candidate) < index) {
                earlier.add(candidate);
            }
        }
        Collections.reverse(earlier);
        return List.copyOf(earlier);
    }
}
