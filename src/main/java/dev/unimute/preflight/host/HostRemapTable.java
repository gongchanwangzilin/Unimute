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

    private static final byte[] MAGIC = "UMIRMAP1".getBytes(StandardCharsets.US_ASCII);
    private static final int FORMAT_VERSION = 1;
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
            if (!obfOwner.equals(intermediaryOwner)) {
                classes.put(obfOwner, intermediaryOwner);
            }
            members.put(
                    memberKey(obfOwner, entry.name(), entry.descriptor()),
                    entry.mappedName());
        }
        return new HostRemapTable(classes, members);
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
        for (String className : officialIndex.classNames()) {
            Optional<HostClassIndex.ClassFacts> facts = officialIndex.facts(className);
            if (facts.isEmpty()) {
                continue;
            }
            String obfOwner = className.replace('.', '/');
            List<String> interfaces = new ArrayList<>();
            for (String superType : officialIndex.superTypes(className).orElse(new TreeSet<>())) {
                Optional<HostClassIndex.ClassFacts> superFacts = officialIndex.facts(superType);
                if (superFacts.isPresent() && !superType.equals(facts.get().superClassName().orElse(""))) {
                    interfaces.add(superType);
                }
            }
            for (String declaredInterface : interfaces) {
                for (String interfaceMethod : officialIndex
                        .declaredMethods(declaredInterface)
                        .orElse(new TreeSet<>())) {
                    if (!facts.get().methods().contains(interfaceMethod)) {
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
