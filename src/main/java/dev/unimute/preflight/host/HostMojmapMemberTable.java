package dev.unimute.preflight.host;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 读 {@code mojmap-intermediary-*.tiny} 这份<b>内容寻址</b>的成员级对照表：{@code (owner, mojmapName, mojmapDesc)}
 * → {@code (intermediaryOwner, intermediaryName, intermediaryDesc)}。
 *
 * <h2>它只回答查表，不做判定</h2>
 *
 * <p>哪一行算 mapped、哪一行算 identity 是<b>表自己的事实</b>（两列名字相同即 identity），本类照抄不重算；
 * 「查不到该判什么」是消费方的决定。所以这里没有 `Reason` 枚举、没有降级开关——加一个就是第二次发明判据。
 *
 * <p>唯一消费者是 L4 注入侧的 {@code TargetNameTranslation} 适配器（mojmap 成员名 → intermediary）。
 * 预检/转换那边走 {@link HostMemberProjection}（它从三份源映射联结，盯的是 obf 那一列，结构不同，不是重复入口）。
 *
 * <h2>只答「这个类自己声明的那一行」</h2>
 *
 * <p>表是按声明逐行产的，不铺继承：{@code Level#getBlockState} 查不到，因为那一行属于 {@code BlockGetter}。
 * 向上走父类/接口是**另一件事**，已经由 {@link HostMemberProjection#resolve} 与 {@link HostClassIndex} 负责；
 * 在这里再走一遍，就会出现「两个地方都能答，答案不一致」的第二次实现。
 *
 * <h2>内容寻址与 provenance</h2>
 *
 * <p>产物文件名带内容 sha8，旁边的 {@code .properties} 记 {@code table.sha256} 与行列数。装载时两者都核：
 * 文件名里的 sha8 与字节不符、properties 里的 sha 或行数与字节不符，一律抛——「最新版」这种语义在
 * 这类产物上不合法，它只有内容。properties 缺席时不算不符，但要能在 {@link #provenancePresent()} 上看出来，
 * 免得「我们没有 provenance」被读成「provenance 对上了」。
 */
public final class HostMojmapMemberTable {

    private static final String TINY_HEADER = "tiny\t2\t0\tmojmap\tintermediary";
    private static final Pattern ADDRESS = Pattern.compile("-(\\p{XDigit}{8})\\.tiny$");
    private static final Pattern CLASS_TOKEN = Pattern.compile("L([^;]+);");

    /** 成员名这一维的两档：换了名、本来就是这个名。查不到是 {@link Optional#empty()}，不是第三档。 */
    public enum Tier {
        MAPPED,
        IDENTITY
    }

    /** 一个成员条目。描述符已经是 intermediary 命名空间（表里存的是 mojmap 描述符，装载时逐段翻过）。 */
    public record Entry(
            String intermediaryOwner, String intermediaryName, String intermediaryDescriptor, Tier tier) {}

    private record Key(String owner, String name, String descriptor, boolean method) {}

    private final String sha256;
    private final Map<String, String> classes;
    private final Map<Key, Entry> members;
    private final Map<String, String> provenance;
    private final int identityMembers;
    private final int descriptorClassesUnknown;

    private HostMojmapMemberTable(
            String sha256,
            Map<String, String> classes,
            Map<Key, Entry> members,
            Map<String, String> provenance,
            int identityMembers,
            int descriptorClassesUnknown) {
        this.sha256 = sha256;
        this.classes = Map.copyOf(classes);
        this.members = Map.copyOf(members);
        this.provenance = Map.copyOf(provenance);
        this.identityMembers = identityMembers;
        this.descriptorClassesUnknown = descriptorClassesUnknown;
    }

    public static HostMojmapMemberTable fromTinyV2(Path table) throws IOException {
        Objects.requireNonNull(table, "表路径不得为空");
        byte[] bytes = Files.readAllBytes(table);
        String sha = sha256(bytes);
        requireContentAddress(table, sha);
        Map<String, String> provenance = readProvenance(table, sha);
        return parse(table, bytes, sha, provenance);
    }

    private static Map<String, String> readProvenance(Path table, String sha) throws IOException {
        String name = table.getFileName().toString();
        Path properties = table.resolveSibling(name.substring(0, name.length() - ".tiny".length()) + ".properties");
        if (!Files.isRegularFile(properties)) {
            return Map.of();
        }
        Map<String, String> read = new LinkedHashMap<>();
        for (String line : Files.readAllLines(properties, StandardCharsets.UTF_8)) {
            int split = line.indexOf('=');
            if (split > 0) {
                read.put(line.substring(0, split), line.substring(split + 1));
            }
        }
        String recorded = read.get("table.sha256");
        if (recorded == null) {
            throw new IllegalStateException("provenance 里没有 table.sha256，无法核对表内容: " + properties);
        }
        if (!recorded.equals(sha)) {
            throw new IllegalStateException("provenance 记的 table.sha256=" + recorded + " 与表内容 sha256=" + sha
                    + " 不一致，这份 .properties 属于另一份表: " + table);
        }
        return read;
    }

    private static void requireContentAddress(Path table, String sha) {
        Matcher address = ADDRESS.matcher(table.getFileName().toString());
        if (!address.find()) {
            return;
        }
        if (!sha.startsWith(address.group(1))) {
            throw new IllegalStateException("文件名里的内容 sha8=" + address.group(1) + " 与表内容 sha256=" + sha
                    + " 前八位不符，这份产物被人改过或名字是手写的: " + table);
        }
    }

    private static HostMojmapMemberTable parse(
            Path table, byte[] bytes, String sha, Map<String, String> provenance) {
        String[] lines = new String(bytes, StandardCharsets.UTF_8).split("\n");
        if (lines.length == 0 || !TINY_HEADER.equals(lines[0].strip())) {
            throw new IllegalArgumentException("不是 mojmap→intermediary 的 tiny v2 表（头应为 "
                    + TINY_HEADER.replace('\t', ' ') + "）: " + table);
        }
        Map<String, String> classes = new TreeMap<>();
        Map<Key, String[]> raw = new HashMap<>();
        String owner = null;
        for (int index = 1; index < lines.length; index++) {
            String line = lines[index];
            if (line.isBlank()) {
                continue;
            }
            String[] cells = (line.startsWith("\t") ? line.substring(1) : line).split("\t", -1);
            switch (cells[0]) {
                case "c" -> {
                    if (cells.length < 3) {
                        throw new IllegalStateException("类行少于三列（" + index + "）: " + line);
                    }
                    owner = cells[1];
                    classes.put(cells[1], cells[2]);
                }
                case "m", "f" -> {
                    if (owner == null) {
                        throw new IllegalStateException("成员行出现在任何 c 行之前（" + index + "）: " + line);
                    }
                    if (cells.length < 4) {
                        throw new IllegalStateException("成员行少于四列（" + index + "）: " + line);
                    }
                    boolean method = "m".equals(cells[0]);
                    raw.put(new Key(owner, cells[2], cells[1], method),
                            new String[] {owner, cells[3]});
                }
                default -> throw new IllegalStateException("表里出现既不是 c 行也不是 m/f 行的内容（" + index + "）: "
                        + line);
            }
        }
        if (classes.isEmpty()) {
            throw new IllegalStateException("表里一条类行都没有: " + table);
        }
        HostMojmapMemberTable empty = new HostMojmapMemberTable(sha, classes, Map.of(), provenance, 0, 0);
        Map<Key, Entry> members = new HashMap<>();
        int identity = 0;
        int unknownInDescriptor = 0;
        for (Map.Entry<Key, String[]> entry : raw.entrySet()) {
            Key key = entry.getKey();
            String intermediaryOwner = classes.getOrDefault(key.owner(), key.owner());
            String intermediaryName = entry.getValue()[1];
            String intermediaryDescriptor = empty.intermediaryDescriptor(key.descriptor());
            unknownInDescriptor += empty.unknownIn(key.descriptor());
            if (intermediaryName.equals(key.name())) {
                identity++;
            }
            members.put(key, new Entry(intermediaryOwner, intermediaryName, intermediaryDescriptor,
                    intermediaryName.equals(key.name()) ? Tier.IDENTITY : Tier.MAPPED));
        }
        requireRecordedCounts(provenance, classes.size(), members.size(), table);
        return new HostMojmapMemberTable(sha, classes, members, provenance, identity, unknownInDescriptor);
    }

    private static void requireRecordedCounts(
            Map<String, String> provenance, int classes, int members, Path table) {
        require(provenance, "table.classes", classes, table);
        require(provenance, "table.members", members, table);
    }

    private static void require(Map<String, String> provenance, String key, int actual, Path table) {
        // .properties 里没有这个键 = 这份表没带指纹，没有可核对的声明，也就没有可违反的约定；
        // 写了就必须对上。用 Optional 链表达「缺席即不核对」，因为这里缺席是合法状态，
        // 不是一个需要用默认值遮住的分支（与 provenance=absent 那行的口径一致）。
        Optional.ofNullable(provenance.get(key)).ifPresent(recorded -> {
            if (!recorded.equals(Integer.toString(actual))) {
                throw new IllegalStateException("provenance 记的 " + key + "=" + recorded + "，而表里实际有 " + actual
                        + " 行——这份 .properties 与表不是同一版: " + table);
            }
        });
    }

    /** 描述符里没在类表里的类型个数：按 <b>mojmap</b> 写法数，翻完之后再去数会把每个类型都数成未知。 */
    private int unknownIn(String descriptor) {
        int unknown = 0;
        Matcher token = CLASS_TOKEN.matcher(descriptor);
        while (token.find()) {
            if (!classes.containsKey(token.group(1))) {
                unknown++;
            }
        }
        return unknown;
    }

    /**
     * 归因行里属于这张表的**整段**，一次取完：{@code mojmap-member-table=sha256:… provenance=absent classes=…}。
     *
     * <p>为什么是一段而不是三个取值器：这条信息唯一的用途是「当我们把责任推给模组时，同时说明我们的视野是从哪儿来的」，
     * 它必须与 {@code coverage}/{@code libs}/{@code source} 出现在<b>同一行</b>。分成几个调用，迟早有人只印其中两个，
     * 于是那行看起来像证据、实际自相矛盾。provenance 缺席就写 {@code provenance=absent}，不许省略这一段——
     * 「没有指纹」与「指纹对上了」在归因行上必须是两个值。
     */
    public String attribution() {
        StringBuilder line = new StringBuilder("mojmap-member-table=sha256:").append(sha256);
        line.append(" provenance=").append(provenancePresent() ? "present" : "absent");
        if (provenancePresent()) {
            generatorFingerprint().ifPresent(fingerprint -> line.append(" generator=").append(fingerprint));
        }
        return line.append(" classes=").append(classes.size())
                .append(" members=").append(members.size())
                .append(" identity.members=").append(identityMembers)
                .append(" desc.classes.unknown=").append(descriptorClassesUnknown)
                .toString();
    }

    /** 这份表的内容 sha256。消费方拿它跟自己记的不一致就当换了一份基准。 */
    public String sha256() {
        return sha256;
    }

    /** 旁边的 {@code .properties} 在不在：不在时指纹为空，「没有 provenance」与「provenance 对上了」必须分得开。 */
    public boolean provenancePresent() {
        return !provenance.isEmpty();
    }

    /** 产出这份表的生成器指纹（{@code generator.class.sha256}）；provenance 缺席时为空。 */
    public Optional<String> generatorFingerprint() {
        return Optional.ofNullable(provenance.get("generator.class.sha256"));
    }

    public int classCount() {
        return classes.size();
    }

    public int memberCount() {
        return members.size();
    }

    public int identityMemberCount() {
        return identityMembers;
    }

    /** 成员描述符里没在类表里查到的类型个数：模组自有类不算错，但要让调用方看得见。 */
    public int descriptorClassesUnknown() {
        return descriptorClassesUnknown;
    }

    /** mojmap 内部名（也接点号写法）→ intermediary 内部名。同名类在表里也有行，所以 identity 不求值也不落空。 */
    public Optional<String> intermediaryClass(String mojmapInternalName) {
        Objects.requireNonNull(mojmapInternalName, "类名不得为空");
        return Optional.ofNullable(classes.get(normalize(mojmapInternalName)));
    }

    /** 成员查询：键是 mojmap 那一列的 {@code owner + name + 描述符}，三样缺一不可。 */
    public Optional<Entry> member(
            String mojmapOwner, String mojmapName, String mojmapDescriptor, boolean method) {
        Objects.requireNonNull(mojmapOwner, "owner 不得为空");
        Objects.requireNonNull(mojmapName, "成员名不得为空");
        Objects.requireNonNull(mojmapDescriptor, "描述符不得为空");
        return Optional.ofNullable(members.get(new Key(normalize(mojmapOwner), mojmapName, mojmapDescriptor, method)));
    }

    /** mojmap 描述符 → intermediary 描述符；类表里没有的类型（模组自有、JDK）原样保留。 */
    public String intermediaryDescriptor(String mojmapDescriptor) {
        Matcher token = CLASS_TOKEN.matcher(mojmapDescriptor);
        StringBuilder text = new StringBuilder();
        while (token.find()) {
            token.appendReplacement(text, Matcher.quoteReplacement(
                    "L" + classes.getOrDefault(token.group(1), token.group(1)) + ";"));
        }
        token.appendTail(text);
        return text.toString();
    }

    private static String normalize(String internalName) {
        return internalName.replace('.', '/');
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException unsupported) {
            throw new IllegalStateException("JVM 必须提供 SHA-256", unsupported);
        }
    }
}
