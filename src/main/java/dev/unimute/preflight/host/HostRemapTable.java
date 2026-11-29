package dev.unimute.preflight.host;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * {@code 混淆名(official) ↔ intermediary} 的**预编译**映射表：给宿主类加载器在重映射原版 jar 时用。
 *
 * <h2>为什么需要它</h2>
 *
 * <p>运行期宿主是原版 jar（混淆名），而注入产物与模组字节码全是 intermediary 名。重映射 jar 不能当宿主
 * （只改接口侧不改实现侧会 {@code AbstractMethodError}），所以名字转换必须发生在加载期，而且必须是
 * **同一个版本、同一份表**里的转换。
 *
 * <h2>为什么预编译</h2>
 *
 * <p>让加载器每次启动解析 tiny v2 文本既慢又容易错（制表符、缺列、层级缩进）。这里把表压成定长头 +
 * 排序条目的二进制，读一次装进哈希表，之后**每个类查 1 次、每个成员查 1 次**。
 *
 * <h2>格式</h2>
 *
 * <pre>
 * magic    8 字节   "UMIRMAP1"
 * int      版本号
 * int      类条目数
 *   UTF     混淆类名（内部名，a/b/C）
 *   UTF     intermediary 类名
 * int      成员条目数
 *   UTF     混淆所属类（内部名）
 *   UTF     混淆成员名
 *   UTF     混淆描述符
 *   UTF     intermediary 成员名
 * byte     0 = 方法、1 = 字段
 * </pre>
 *
 * <p>条目按 (类, 成员名, 描述符) 排序写出，两次导出同一份映射得到逐字节相同的结果。
 */
public final class HostRemapTable {

    private static final byte[] MAGIC = "UMIRMAP2".getBytes(StandardCharsets.US_ASCII);
    private static final int FORMAT_VERSION = 2;
    /** 头部方向标记：1 = 键是混淆名（official），值是 intermediary 名。写死在文件里，消费方读不错方向。 */
    private static final byte KEY_IS_OFFICIAL = 1;
    private static final byte KIND_METHOD = 0;
    private static final byte KIND_FIELD = 1;

    private final Map<String, String> classes;
    private final Map<String, String> members;

    private HostRemapTable(Map<String, String> classes, Map<String, String> members) {
        this.classes = Map.copyOf(classes);
        this.members = Map.copyOf(members);
    }

    /**
     * 从 {@code official → intermediary} 这一侧的映射文档采集。
     *
     * @throws IllegalArgumentException 传入的不是 {@code official → intermediary} 方向时
     */
    public static HostRemapTable capture(HostNameMappings officialToIntermediary) {
        Objects.requireNonNull(officialToIntermediary, "映射文档不得为空");
        Map<String, String> classes = new TreeMap<>();
        Map<String, String> members = new TreeMap<>();
        for (HostNameMappings.MemberEntry entry : officialToIntermediary.memberEntries()) {
            String obfOwner = entry.owner().replace('.', '/');
            String intermediaryOwner = officialToIntermediary.classNameOrSame(entry.owner()).replace('.', '/');
            // 恒等映射的类也写进去：成员段的 owner 必须**每一条**都能在类段里找到。
            // 少写恒等项会留下「成员挂在类段没有的类上」这种看不出真假的缺口（实测 10 个：Main$1、
            // ClientBrandRetriever 这类混淆名与 intermediary 名相同的类）。
            classes.put(obfOwner, intermediaryOwner);
            members.put(memberKey(obfOwner, entry.name(), entry.descriptor()), entry.mappedName());
        }
        // 有类级映射但没有成员条目的类也要写：只靠成员反推会漏掉 1025 个（抽象类、空壳接口这类），
        // 消费方遇到「表里没有」就分不清「不需要改」还是「我们漏了」。
        for (String obfClass : officialToIntermediary.sourceClassNames()) {
            classes.putIfAbsent(obfClass, officialToIntermediary.classNameOrSame(obfClass));
        }
        return new HostRemapTable(classes, members);
    }

    /**
     * 补全表里缺的类：索引里每个类都必须在表里有一条（自己映射到自己也算）。
     *
     * <p>为什么必须补：不补的话「表里没有这个类」有三种含义——不需要改名、我们漏了、这个类压根不在
     * 本版本客户端里——消费方分不清就会把缺口当成恒等。<b>「表里没有」和「不需要改」混起来，就是假缺口。</b>
     * 补全之后只剩一种含义：这个类不在本版本的客户端 jar 里。
     *
     * @param officialIndex 原版（混淆名）jar 的索引
     * @return 补全后的表（原表不变）
     */
    public HostRemapTable completedWith(HostClassIndex officialIndex) {
        Objects.requireNonNull(officialIndex, "原版索引不得为空");
        Map<String, String> merged = new TreeMap<>(classes);
        for (String dotted : officialIndex.classNames()) {
            String internal = dotted.replace('.', '/');
            merged.putIfAbsent(internal, internal);
        }
        return new HostRemapTable(merged, members);
    }

    /** 表里「自己映射到自己」的类条数：这些类不需要改名，但**在表里**。 */
    public int identityClassCount() {
        int identity = 0;
        for (Map.Entry<String, String> entry : classes.entrySet()) {
            if (entry.getKey().equals(entry.getValue())) {
                identity++;
            }
        }
        return identity;
    }

    /** 类名：混淆内部名 → intermediary 内部名；未混淆的类（JDK、libraries）恒等返回。 */
    public String intermediaryClassName(String obfInternalName) {
        String name = normalize(obfInternalName);
        return classes.getOrDefault(name, name);
    }

    /**
     * 成员名：混淆名 → intermediary 名。查不到时返回空 Optional——**不返回原名**，
     * 因为「表里没有」和「不需要改」是两件事，混在一起会让漏项看起来像恒等。
     */
    public Optional<String> intermediaryMemberName(String obfOwner, String obfName, String obfDescriptor) {
        return Optional.ofNullable(members.get(memberKey(normalize(obfOwner), obfName, obfDescriptor)));
    }

    public int classCount() {
        return classes.size();
    }

    public int memberCount() {
        return members.size();
    }

    /** 加载一个类的重映射要查多少次：1 次类名 + 每个成员 1 次。 */
    public String lookupCost(int membersInClass) {
        return "类名 1 次 + 成员 " + membersInClass + " 次 = " + (membersInClass + 1) + " 次哈希查表（无文本解析）";
    }

    public void write(Path target) throws IOException {
        Path parent = target.toAbsolutePath().normalize().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        try (DataOutputStream out =
                new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(target)))) {
            out.write(MAGIC);
            out.writeInt(FORMAT_VERSION);
            out.writeByte(KEY_IS_OFFICIAL);
            out.writeInt(classes.size());
            for (Map.Entry<String, String> entry : new TreeMap<>(classes).entrySet()) {
                out.writeUTF(entry.getKey());
                out.writeUTF(entry.getValue());
            }
            out.writeInt(members.size());
            for (Map.Entry<String, String> entry : new TreeMap<>(members).entrySet()) {
                int split = entry.getKey().indexOf('|');
                out.writeUTF(entry.getKey().substring(0, split));
                out.writeUTF(entry.getKey().substring(split + 1));
                out.writeUTF(entry.getValue());
            }
        }
    }

    public static HostRemapTable read(Path source) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(source)))) {
            byte[] magic = new byte[MAGIC.length];
            in.readFully(magic);
            for (int index = 0; index < MAGIC.length; index++) {
                if (magic[index] != MAGIC[index]) {
                    throw new IllegalArgumentException("不是 UMIR 重映射表文件: " + source.getFileName());
                }
            }
            int version = in.readInt();
            if (version != FORMAT_VERSION) {
                throw new IllegalArgumentException(
                        "重映射表格式版本不支持: " + version + "，本实现只读 " + FORMAT_VERSION);
            }
            byte keyDirection = in.readByte();
            if (keyDirection != KEY_IS_OFFICIAL) {
                throw new IllegalArgumentException("重映射表方向标记不认识: " + keyDirection
                        + "（只认 1 = 键是混淆名）；读错方向会让每个类都查成空");
            }
            Map<String, String> classes = new TreeMap<>();
            int classCount = in.readInt();
            for (int index = 0; index < classCount; index++) {
                String obf = in.readUTF();
                classes.put(obf, in.readUTF());
            }
            Map<String, String> members = new TreeMap<>();
            int memberCount = in.readInt();
            for (int index = 0; index < memberCount; index++) {
                String owner = in.readUTF();
                String nameAndDescriptor = in.readUTF();
                members.put(owner + "|" + nameAndDescriptor, in.readUTF());
            }
            return new HostRemapTable(classes, members);
        }
    }

    /**
     * 一致性自检：**哪些实现类在重映射后会与接口脱节**。
     *
     * <p>判据：类 {@code C} 直接或间接实现接口 {@code I}，{@code I} 声明了方法 {@code m(desc)}，
     * {@code C} 也声明了同签名的方法，而表里只有 {@code I} 的这一条、没有 {@code C} 的那一条。
     * 重映射后接口方法改名、实现类不变名 → 运行期 {@code AbstractMethodError}。
     *
     * <p>这是**表完整性**检查，不需要对方字节码，所以能在加载之前跑：不通过就报码，不要让错误拖到
     * 第一次调用才炸。
     *
     * @param officialIndex 原版（混淆名）jar 的索引
     * @return 违规清单，{@code 类#接口#方法} 形态，升序；空表示没有可检出的脱节
     */
    public List<String> unmappedImplementations(HostClassIndex officialIndex) {
        Objects.requireNonNull(officialIndex, "原版索引不得为空");
        TreeSet<String> violations = new TreeSet<>();
        // 用快照遍历而不是 classNames() + facts()：快照里每个类都有事实，省掉「查了又查不到」的空分支，
        // 那种空分支写出来只能靠弃权注解解释，不写就成了一条谁也不明白的静默 continue。
        for (Map.Entry<String, HostClassIndex.ClassFacts> declared : officialIndex.snapshot().entrySet()) {
            String className = declared.getKey();
            HostClassIndex.ClassFacts facts = declared.getValue();
            String obfOwner = className.replace('.', '/');
            List<String> interfaces = new ArrayList<>();
            for (String superType : officialIndex.superTypes(className).orElse(new TreeSet<>())) {
                Optional<HostClassIndex.ClassFacts> superFacts = officialIndex.facts(superType);
                if (superFacts.isPresent() && !superType.equals(facts.superClassName().orElse(""))) {
                    interfaces.add(superType);
                }
            }
            for (String declaredInterface : interfaces) {
                for (String interfaceMethod : officialIndex
                        .declaredMethods(declaredInterface)
                        .orElse(new TreeSet<>())) {
                    if (!facts.methods().contains(interfaceMethod)) {
                        continue;
                    }
                    int split = splitMember(interfaceMethod);
                    String name = interfaceMethod.substring(0, split);
                    String descriptor = interfaceMethod.substring(split);
                    String interfaceOwner = declaredInterface.replace('.', '/');
                    boolean interfaceMapped =
                            members.containsKey(memberKey(interfaceOwner, name, descriptor));
                    boolean implementorMapped = members.containsKey(memberKey(obfOwner, name, descriptor));
                    if (interfaceMapped && !implementorMapped) {
                        violations.add(className + "#" + declaredInterface + "#" + name + descriptor);
                    }
                }
            }
        }
        return List.copyOf(violations);
    }

    /**
     * 三项自检的结果。消费方拿到表之后先跑一遍，三项都为 0/空才算可消费——
     * 这份表是二进制的，方向错一位，症状是「每个类都查成空」，很难从现象倒推回原因。
     *
     * @param bidirectionalMismatches 抽样反查与原查不一致的条数（方向或覆盖不对就会出现）
     * @param orphanMemberOwners      成员段 owner 在类段找不到的条数（两段不同源就会出现）
     * @param missingKnownTruths      已知真值（intermediary 类 → 必须存在的 intermediary 成员）里缺的项
     */
    public record SelfCheck(
            int bidirectionalMismatches, int orphanMemberOwners, List<String> missingKnownTruths) {

        public SelfCheck {
            missingKnownTruths = List.copyOf(missingKnownTruths);
        }

        public boolean clean() {
            return bidirectionalMismatches == 0 && orphanMemberOwners == 0 && missingKnownTruths.isEmpty();
        }
    }

    /**
     * 跑三项自检。
     *
     * @param sampleSize  双向抽样条数（从类段按固定步长取，结果与遍历顺序无关）
     * @param knownTruths intermediary 类名 → 该类上必须存在的 intermediary 成员名
     */
    public SelfCheck selfCheck(int sampleSize, Map<String, List<String>> knownTruths) {
        Map<String, String> inverse = new TreeMap<>();
        for (Map.Entry<String, String> entry : new TreeMap<>(classes).entrySet()) {
            inverse.putIfAbsent(entry.getValue(), entry.getKey());
        }
        int mismatches = 0;
        int step = Math.max(1, classes.size() / Math.max(1, sampleSize));
        int visited = 0;
        for (Map.Entry<String, String> entry : new TreeMap<>(classes).entrySet()) {
            if (visited++ % step != 0) {
                continue;
            }
            String back = inverse.get(entry.getValue());
            if (back == null || !back.equals(entry.getKey())) {
                mismatches++;
            }
        }
        int orphans = 0;
        for (String key : members.keySet()) {
            String owner = key.substring(0, key.indexOf('|'));
            if (!classes.containsKey(owner)) {
                orphans++;
            }
        }
        Map<String, Set<String>> reached = new TreeMap<>();
        for (Map.Entry<String, String> entry : members.entrySet()) {
            String key = entry.getKey();
            String owner = key.substring(0, key.indexOf('|'));
            String intermediaryOwner = classes.getOrDefault(owner, owner);
            reached.computeIfAbsent(intermediaryOwner, ignored -> new TreeSet<>()).add(entry.getValue());
        }
        List<String> missing = new ArrayList<>();
        for (Map.Entry<String, List<String>> truth : new TreeMap<>(knownTruths).entrySet()) {
            Set<String> present = reached.getOrDefault(truth.getKey(), new TreeSet<>());
            for (String member : truth.getValue()) {
                if (!present.contains(member)) {
                    missing.add(truth.getKey() + "#" + member);
                }
            }
        }
        return new SelfCheck(mismatches, orphans, missing);
    }

    /** 违规清单的形状说明，给宿主贴日志用。 */
    public static Map<String, String> violationCodes() {
        Map<String, String> codes = new LinkedHashMap<>();
        codes.put(
                "REMAP_INTERFACE_METHOD_UNIMPLEMENTED",
                "接口方法在表里有对照、实现类的同签名方法没有：重映射后接口改名而实现类不变名，调用时会 AbstractMethodError");
        return Map.copyOf(codes);
    }

    private static int splitMember(String memberText) {
        int open = memberText.indexOf('(');
        if (open >= 0) {
            return open;
        }
        int colon = memberText.indexOf(':');
        return colon >= 0 ? colon : memberText.length();
    }

    private static String memberKey(String obfOwner, String obfName, String obfDescriptor) {
        return obfOwner + "|" + obfName + obfDescriptor;
    }

    private static String normalize(String internalName) {
        String name = internalName.trim().replace('.', '/');
        if (name.isEmpty()) {
            throw new IllegalArgumentException("类名不得为空");
        }
        return name;
    }
}
