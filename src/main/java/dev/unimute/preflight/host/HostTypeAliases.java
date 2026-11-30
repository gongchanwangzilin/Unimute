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
import java.util.Properties;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 索引 jar 里「同一类型的多个名字」三张表的<b>读方</b>。
 *
 * <p>为什么要有读方：写方（{@link HostIndexJarBuilder}）证明的是「我把 N 行写进了产物」，
 * 而消费方关心的是「我用这几个名字查得到」。两者之间隔着一次写-读往返，写方自述的 N 不能代替
 * 读方看到的行数——本项目已经在这条缝上翻过车（自述 {@code widened=264}、读方一格没变）。
 * 所以本类把「读到的行数」与产物自述的 {@code type.alias.rows} / {@code name.index.rows} 一起带出来，
 * 两边不等就是产品缺陷，由 {@link #declaresMismatch()} 判定。
 *
 * <p>三张表<b>分开存</b>，不许合并，因为它们回答的问题不同：
 * <ul>
 *   <li>{@link HostIndexJarBuilder#NAME_INDEX_ENTRY}：建索引时<b>生成</b>的名字表，完整性由构造保证，消费方首选；</li>
 *   <li>{@link HostIndexJarBuilder#TYPE_ALIAS_ENTRY}：旧表，拿条目名去映射表里问一次，问不到就没有行（有洞）；</li>
 *   <li>{@link HostIndexJarBuilder#YARN_ALIAS_ENTRY}：yarn 一跳表，来自 yarn 版本而非 Mojang，单独记账。</li>
 * </ul>
 *
 * <p>只做单向：{@code 别名 → 规范键}。反方向不是一一对应——实测 {@code class_1017} 同时对应
 * {@code BlendState}（mojmap）与 {@code BlendFuncState}（yarn），反推要挑一个，挑错会让下游按错名字判成员。
 * 需要反方向时走 {@link HostMemberProjection}，那里有多表联立的判据。
 */
public final class HostTypeAliases {

    /** 一条都没读到的空表：索引 jar 是旧版（三张表都没有）时用它，不当作错误。 */
    private static final HostTypeAliases EMPTY = new HostTypeAliases(
            Map.of(), Map.of(), Map.of(), 0, 0, 0, 0, 0, 0, 0, 0, 0,
            null, null, null);

    private final Map<String, String> mojmap;
    private final Map<String, String> yarn;
    private final Map<String, String> nameIndex;
    private final int malformed;
    private final int identity;
    private final int duplicateSource;
    private final int yarnMalformed;
    private final int yarnIdentity;
    private final int yarnDuplicateSource;
    private final int nameMalformed;
    private final int nameIdentity;
    private final int nameDuplicateSource;
    private final Integer declaredMojmapRows;
    private final Integer declaredYarnRows;
    private final Integer declaredNameRows;

    private HostTypeAliases(
            Map<String, String> mojmap,
            Map<String, String> yarn,
            Map<String, String> nameIndex,
            int malformed,
            int identity,
            int duplicateSource,
            int yarnMalformed,
            int yarnIdentity,
            int yarnDuplicateSource,
            int nameMalformed,
            int nameIdentity,
            int nameDuplicateSource,
            Integer declaredMojmapRows,
            Integer declaredYarnRows,
            Integer declaredNameRows) {
        this.mojmap = mojmap;
        this.yarn = yarn;
        this.nameIndex = nameIndex;
        this.malformed = malformed;
        this.identity = identity;
        this.duplicateSource = duplicateSource;
        this.yarnMalformed = yarnMalformed;
        this.yarnIdentity = yarnIdentity;
        this.yarnDuplicateSource = yarnDuplicateSource;
        this.nameMalformed = nameMalformed;
        this.nameIdentity = nameIdentity;
        this.nameDuplicateSource = nameDuplicateSource;
        this.declaredMojmapRows = declaredMojmapRows;
        this.declaredYarnRows = declaredYarnRows;
        this.declaredNameRows = declaredNameRows;
    }

    public static HostTypeAliases empty() {
        return EMPTY;
    }

    /**
     * 从索引入口读三张表。缺条目不是错误：旧产物没有这些表，读到 0 行即可，但会体现在
     * {@link #describe()} 里（{@code declared=-1}），消费方据此知道「查不到」是该去查别处还是查表。
     */
    public static HostTypeAliases ofJar(Path indexJar) throws IOException {
        Objects.requireNonNull(indexJar, "索引 jar 路径不得为空");
        try (ZipFile zip = new ZipFile(indexJar.toFile(), StandardCharsets.UTF_8)) {
            Table mojmapTable = readTable(zip, HostIndexJarBuilder.TYPE_ALIAS_ENTRY);
            Table yarnTable = readTable(zip, HostIndexJarBuilder.YARN_ALIAS_ENTRY);
            Table nameTable = readTable(zip, HostIndexJarBuilder.NAME_INDEX_ENTRY);
            Properties provenance = readProvenance(zip);
            return new HostTypeAliases(
                    mojmapTable.forward(),
                    yarnTable.forward(),
                    nameTable.forward(),
                    mojmapTable.malformed(),
                    mojmapTable.identity(),
                    mojmapTable.duplicateSource(),
                    yarnTable.malformed(),
                    yarnTable.identity(),
                    yarnTable.duplicateSource(),
                    nameTable.malformed(),
                    nameTable.identity(),
                    nameTable.duplicateSource(),
                    declared(provenance, "type.alias.rows"),
                    declared(provenance, "type.alias.yarn.rows"),
                    declared(provenance, "name.index.rows"));
        }
    }

    /** 从独立的 TSV 文件读一张表（当作 mojmap 表；表被单独落盘或做对照时用）。 */
    public static HostTypeAliases ofMojmapTsv(Path tsv) throws IOException {
        Objects.requireNonNull(tsv, "别名表路径不得为空");
        Table table;
        try (BufferedReader reader = Files.newBufferedReader(tsv, StandardCharsets.UTF_8)) {
            table = parse(reader);
        }
        return new HostTypeAliases(
                table.forward(), Map.of(), Map.of(),
                table.malformed(), table.identity(), table.duplicateSource(),
                0, 0, 0,
                0, 0, 0,
                null, null, null);
    }

    /** mojmap 写法（内部名）→ 规范键（内部名）。旧表。 */
    public Map<String, String> mojmap() {
        return mojmap;
    }

    /** yarn 写法（内部名）→ 规范键（内部名）。 */
    public Map<String, String> yarn() {
        return yarn;
    }

    /**
     * 名字表：任意已知写法（mojmap / yarn）→ 规范键。
     *
     * <p>它优先于上面两张表：那两张是「拿条目名去问一次」的产物，有洞（实测 7413 个有条目的类里
     * 5992 个没有行）；这张在建索引时生成，完整性由构造保证。
     */
    public Map<String, String> nameIndex() {
        return nameIndex;
    }

    public int malformed() {
        return malformed + yarnMalformed + nameMalformed;
    }

    /** 三张表都读完但一条别名也没有（旧产物或空表）。 */
    public boolean isEmpty() {
        return mojmap.isEmpty() && yarn.isEmpty() && nameIndex.isEmpty();
    }

    /** 产物自述的行数与本方读到的行数不一致：写方统计或读方解析有一方错，必须先查这里。 */
    public boolean declaresMismatch() {
        return declaredMojmapRows != null && declaredMojmapRows != mojmap.size()
                || declaredYarnRows != null && declaredYarnRows != yarn.size()
                || declaredNameRows != null && declaredNameRows != nameIndex.size();
    }

    /**
     * 自证行：读到的行数、被丢弃的形态、以及产物自述行数。
     *
     * <p>0 条也要说 0，且要说清是「表里就 0 行」还是「表缺席」（{@code declared=-1}）——两者对下游的含义完全不同。
     */
    public String describe() {
        return "type.alias.read mojmap=" + mojmap.size()
                + " yarn=" + yarn.size()
                + " nameIndex=" + nameIndex.size()
                + " declared=" + declareOrAbsent(declaredMojmapRows)
                + "/" + declareOrAbsent(declaredYarnRows)
                + "/" + declareOrAbsent(declaredNameRows)
                + " skipped malformed=" + malformed()
                + " identity=" + (identity + yarnIdentity + nameIdentity)
                + " duplicate.source=" + (duplicateSource + yarnDuplicateSource + nameDuplicateSource);
    }

    /** 产物没自述这个数时印 {@code ?}，与「自述为 0」分开。 */
    private static String declareOrAbsent(Integer declared) {
        return declared == null ? "?" : declared.toString();
    }

    /**
     * 读产物自述的行数：{@code null} = 产物没写这一项（{@code none} 或缺键），与「写了 0 行」不同。
     *
     * <p>不用 {@code OptionalInt}：这是数据模型的一部分，进不进序列化边界都不该依赖 JDK 的 Optional 系列。
     */
    private static Integer declared(Properties provenance, String key) {
        // 缺席（缺键 / none / 空串）用 Optional 链表达成空，而不是一个 null 守卫：
        // 守卫会把「产物没自述」与「解析失败」写成同一个出口，前者是事实，后者是缺陷。
        return java.util.Optional.ofNullable(provenance.getProperty(key))
                .map(String::trim)
                .filter(raw -> !raw.isEmpty() && !"none".equals(raw))
                .map(raw -> parseDeclaredRows(raw, key))
                .orElse(null);
    }

    private static Integer parseDeclaredRows(String raw, String key) {
        try {
            return Integer.valueOf(raw);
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
            if (row.isEmpty() || row.startsWith("#")) {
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
