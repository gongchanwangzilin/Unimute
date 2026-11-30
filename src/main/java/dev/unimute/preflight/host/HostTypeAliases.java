package dev.unimute.preflight.host;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Properties;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 索引 jar 里那张「同一类型的两个名字」对照表的<b>读方</b>。
 *
 * <p>为什么要有读方：写方（{@link HostIndexJarBuilder}）证明的是「我把 N 行写进了产物」，
 * 而消费方关心的是「我用这几个名字查得到」。两者之间隔着一次写-读往返，写方自述的 N 不能代替
 * 读方看到的行数——本项目已经在这条缝上翻过车（自述 {@code widened=264}、读方一格没变）。
 * 所以本类把「读到的行数」与产物自述的 {@code type.alias.rows} 一起带出来，两边不等就是产品缺陷。
 *
 * <p>两张表<b>分开存</b>，不许合并：mojmap 表与 yarn 表来自不同上游、不同版本，混成一张以后
 * 就分不清某条别名是「官方映射说的」还是「yarn 版本猜的」。
 *
 * <p>只做单向：{@code 别名 → intermediary}。反方向（intermediary → 别名）不是一一对应——实测
 * {@code GlStateManager$BlendState}（mojmap）与 {@code GlStateManager$BlendFuncState}（yarn）都指向
 * {@code GlStateManager$class_1017}，反着推就必须在两者里挑一个，而挑错会让下游按错名字判成员。
 * 需要反方向时走 {@link HostMemberProjection}，那里有多表联立的判据。
 */
public final class HostTypeAliases {

    /** 一条都没读到的空表：索引 jar 是旧版（没有别名表）时用它，不当作错误。 */
    private static final HostTypeAliases EMPTY = new HostTypeAliases(
            Map.of(), Map.of(), 0, 0, 0, 0, 0, 0, OptionalInt.empty(), OptionalInt.empty());

    private final Map<String, String> mojmap;
    private final Map<String, String> yarn;
    private final int malformed;
    private final int identity;
    private final int duplicateSource;
    private final int yarnMalformed;
    private final int yarnIdentity;
    private final int yarnDuplicateSource;
    private final OptionalInt declaredMojmapRows;
    private final OptionalInt declaredYarnRows;

    private HostTypeAliases(
            Map<String, String> mojmap,
            Map<String, String> yarn,
            int malformed,
            int identity,
            int duplicateSource,
            int yarnMalformed,
            int yarnIdentity,
            int yarnDuplicateSource,
            OptionalInt declaredMojmapRows,
            OptionalInt declaredYarnRows) {
        this.mojmap = mojmap;
        this.yarn = yarn;
        this.malformed = malformed;
        this.identity = identity;
        this.duplicateSource = duplicateSource;
        this.yarnMalformed = yarnMalformed;
        this.yarnIdentity = yarnIdentity;
        this.yarnDuplicateSource = yarnDuplicateSource;
        this.declaredMojmapRows = declaredMojmapRows;
        this.declaredYarnRows = declaredYarnRows;
    }

    public static HostTypeAliases empty() {
        return EMPTY;
    }

    /**
     * 从索引入口读两张表。缺条目不是错误：旧产物没有别名表，读到 0 行即可，但会体现在
     * {@link #describe()} 里（{@code mojmap=absent}），消费方据此知道「查不到」是该去查别处还是查表。
     */
    public static HostTypeAliases ofJar(Path indexJar) throws IOException {
        Objects.requireNonNull(indexJar, "索引 jar 路径不得为空");
        try (ZipFile zip = new ZipFile(indexJar.toFile(), StandardCharsets.UTF_8)) {
            Table mojmapTable = readTable(zip, HostIndexJarBuilder.TYPE_ALIAS_ENTRY);
            Table yarnTable = readTable(zip, HostIndexJarBuilder.YARN_ALIAS_ENTRY);
            Properties provenance = readProvenance(zip);
            return new HostTypeAliases(
                    mojmapTable.forward(),
                    yarnTable.forward(),
                    mojmapTable.malformed(),
                    mojmapTable.identity(),
                    mojmapTable.duplicateSource(),
                    yarnTable.malformed(),
                    yarnTable.identity(),
                    yarnTable.duplicateSource(),
                    declared(provenance, "type.alias.rows"),
                    declared(provenance, "type.alias.yarn.rows"));
        }
    }

    /** 从独立的 TSV 文件读 mojmap 表（表被单独落盘时用；yarn 表仍只从索引 jar 读）。 */
    public static HostTypeAliases ofMojmapTsv(Path tsv) throws IOException {
        Objects.requireNonNull(tsv, "别名表路径不得为空");
        Table table;
        try (BufferedReader reader = Files.newBufferedReader(tsv, StandardCharsets.UTF_8)) {
            table = parse(reader);
        }
        return new HostTypeAliases(
                table.forward(), Map.of(),
                table.malformed(), table.identity(), table.duplicateSource(),
                0, 0, 0,
                OptionalInt.empty(), OptionalInt.empty());
    }

    /** mojmap 写法（内部名）→ intermediary 写法（内部名）。 */
    public Map<String, String> mojmap() {
        return mojmap;
    }

    /** yarn 写法（内部名）→ intermediary 写法（内部名）。 */
    public Map<String, String> yarn() {
        return yarn;
    }

    public int malformed() {
        return malformed;
    }

    public int yarnMalformed() {
        return yarnMalformed;
    }

    /** 两张表都读完但一条别名也没有（旧产物或空表）。 */
    public boolean isEmpty() {
        return mojmap.isEmpty() && yarn.isEmpty();
    }

    /** 产物自述的行数与本方读到的行数不一致：写方统计或读方解析有一方错，必须先查这里。 */
    public boolean declaresMismatch() {
        return declaredMojmapRows.isPresent() && declaredMojmapRows.getAsInt() != mojmap.size()
                || declaredYarnRows.isPresent() && declaredYarnRows.getAsInt() != yarn.size();
    }

    /**
     * 自证行：读到的行数、被丢弃的形态、以及产物自述行数。
     *
     * <p>0 条也要说 0，且要说清是「表里就 0 行」还是「表缺席」——两者对下游的含义完全不同。
     */
    public String describe() {
        return "type.alias.read mojmap=" + mojmap.size()
                + " yarn=" + yarn.size()
                + " declared=" + declaredMojmapRows.orElse(-1)
                + "/" + declaredYarnRows.orElse(-1)
                + " skipped malformed=" + (malformed + yarnMalformed)
                + " identity=" + (identity + yarnIdentity)
                + " duplicate.source=" + (duplicateSource + yarnDuplicateSource);
    }

    private static OptionalInt declared(Properties provenance, String key) {
        String raw = provenance.getProperty(key);
        if (raw == null || raw.isBlank()) {
            return OptionalInt.empty();
        }
        try {
            return OptionalInt.of(Integer.parseInt(raw.trim()));
        } catch (NumberFormatException notANumber) {
            throw new IllegalStateException(
                    "索引入口的 " + key + " 不是整数：" + raw + "；产物的自述行不可解析，拒绝把它当 0", notANumber);
        }
    }

    private static Properties readProvenance(ZipFile zip) throws IOException {
        Properties properties = new Properties();
        ZipEntry entry = zip.getEntry(HostIndexJarBuilder.PROVENANCE_ENTRY);
        if (entry == null) {
            return properties;
        }
        try (InputStream in = zip.getInputStream(entry)) {
            properties.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
        return properties;
    }

    private static Table readTable(ZipFile zip, String entryName) throws IOException {
        ZipEntry entry = zip.getEntry(entryName);
        if (entry == null) {
            return Table.absent();
        }
        try (BufferedReader reader =
                new BufferedReader(new InputStreamReader(zip.getInputStream(entry), StandardCharsets.UTF_8))) {
            return parse(reader);
        }
    }

    private static Table parse(BufferedReader reader) throws IOException {
        Map<String, String> forward = new TreeMap<>();
        int malformed = 0;
        int identity = 0;
        int duplicateSource = 0;
        String line;
        while ((line = reader.readLine()) != null) {
            String row = line.endsWith("\r") ? line.substring(0, line.length() - 1) : line;
            if (row.isEmpty()) {
                continue;
            }
            int tab = row.indexOf('\t');
            if (tab <= 0 || tab == row.length() - 1 || row.indexOf('\t', tab + 1) >= 0) {
                malformed++;
                continue;
            }
            String source = row.substring(0, tab);
            String target = row.substring(tab + 1);
            if (source.equals(target)) {
                identity++;
                continue;
            }
            String previous = forward.put(source, target);
            if (previous != null && !previous.equals(target)) {
                duplicateSource++;
                forward.put(source, previous);
            }
        }
        return new Table(Collections.unmodifiableMap(forward), malformed, identity, duplicateSource);
    }

    private record Table(Map<String, String> forward, int malformed, int identity, int duplicateSource) {

        static Table absent() {
            return new Table(Map.of(), 0, 0, 0);
        }
    }
}
