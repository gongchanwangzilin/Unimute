package dev.unimute.symtab;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.GZIPInputStream;

/**
 * 一个版本的符号集合：这类在不在、这个成员（名字 + 描述符）在不在。
 *
 * <h2>它是什么，不是什么</h2>
 *
 * <p>它是一份**数据**的读取器。版本不是代码里的一个分支，是一份表：加一个版本就是加一份数据，
 * 这里一行代码都不用动。表按内容寻址——文件名带内容 sha256 的前 12 位，读到指纹不符必须拒绝，
 * 因为「拿一份被换掉的表当基准」会让结论集体指向模组，而模组是对的。
 *
 * <h2>两个名字一个成员</h2>
 *
 * <p>上游映射表会在同一个成员上登记两个名字（记录组件的 {@code comp_NNNN} 与方法名 {@code method_NNNN}，
 * 或多条接口各登记一个）。表里主名只有一份，另一个名字作为**别名**记录；查任何一个名字都算「有这个成员」。
 * 少了这一层，同一份 jar 的两种正确投影会互相判成缺席。
 *
 * <h2>为什么成员必须名字 + 描述符</h2>
 *
 * <p>intermediary 只给上游正式登记的成员起名，同描述符的另一个（私有助手、合成 lambda 体）保持混淆名；
 * 同一个类里同名不同描述符的重载遍地都是。只按名字或只按描述符定位成员，命中的会是另一条。
 *
 * <p>本类不做继承查找：表里记的是**这个类自己声明的**成员。`@Shadow` 一类「沿父类找」的语义由消费方决定，
 * 索引不替它推断——「类存在」推不出「成员存在」。
 */
public final class SymbolTable {

    /** 规范文本的表头。读的时候逐字比对，不同就是另一套格式，不许猜着读。 */
    static final String FORMAT = "unimute-symtab/1";

    private static final int HEADER_LINES = 6;

    private final String namespace;
    private final String contentSha256;
    private final long aliasCount;
    private final Map<String, ClassEntry> classes;

    /** 一个类自己声明的成员，加上「同一成员的其他登记名」。 */
    record ClassEntry(Set<Member> methods, Set<Member> fields, Set<Alias> aliases) {

        public ClassEntry {
            methods = Set.copyOf(methods);
            fields = Set.copyOf(fields);
            aliases = Set.copyOf(aliases);
        }

        /** 这个名字 + 描述符是否是这个类的成员（主名或别名都算）。 */
        boolean declares(SymbolKind kind, String name, String descriptor) {
            Set<Member> bucket = kind == SymbolKind.METHOD ? methods : fields;
            return bucket.contains(new Member(name, descriptor)) || aliases.contains(new Alias(kind, name, descriptor));
        }
    }

    /** 同一成员的另一个登记名。种类要一起存：同名的字段与方法不是同一个东西。 */
    record Alias(SymbolKind kind, String name, String descriptor) {

        public Alias {
            Objects.requireNonNull(kind, "alias kind");
            Objects.requireNonNull(name, "alias name");
            Objects.requireNonNull(descriptor, "alias descriptor");
        }
    }

    /** 成员的身份：名字 + 描述符，缺一不可。 */
    record Member(String name, String descriptor) {

        public Member {
            Objects.requireNonNull(name, "member name");
            Objects.requireNonNull(descriptor, "member descriptor");
            if (name.isEmpty() || descriptor.isEmpty()) {
                throw new IllegalArgumentException("成员名与描述符都不许为空：name=「" + name + "」 descriptor=「" + descriptor + "」");
            }
        }
    }

    private SymbolTable(String namespace, String contentSha256, long aliasCount, Map<String, ClassEntry> classes) {
        this.namespace = namespace;
        this.contentSha256 = contentSha256;
        this.aliasCount = aliasCount;
        this.classes = Map.copyOf(classes);
    }

    public String namespace() {
        return namespace;
    }

    public String contentSha256() {
        return contentSha256;
    }

    public long classCount() {
        return classes.size();
    }

    public long memberCount() {
        return classes.values().stream().mapToLong(entry -> entry.methods().size() + entry.fields().size()).sum();
    }

    public long aliasCount() {
        return aliasCount;
    }

    public boolean hasClass(String internalName) {
        return classes.containsKey(internalName);
    }

    public boolean hasMember(SymbolKind kind, String owner, String name, String descriptor) {
        ClassEntry entry = classes.get(owner);
        if (entry == null) {
            return false;
        }
        return entry.declares(kind, name, descriptor);
    }

    /**
     * 从一份 {@code <version>--<sha12>.symtab.gz} 读出一张表。
     *
     * <p>三道闸门按顺序过：文件名与内容的指纹、表头声明的版本、正文与表头声明的条数。任何一道不符都
     * 带码抛出，不返回「空表」——空表会让下游读到「这个版本什么都没有」，那是最坏的假答案。
     */
    public static SymbolTable load(Path file) throws IOException {
        String fileName = file.getFileName().toString();
        String stem = fileName.endsWith(".symtab.gz")
                ? fileName.substring(0, fileName.length() - ".symtab.gz".length())
                : "";
        if (stem.isEmpty()) {
            throw new IOException(SymtabCodes.TABLE_CORRUPT + ": 文件名不是 <version>--<sha12>.symtab.gz：" + fileName);
        }
        int separator = stem.lastIndexOf("--");
        if (separator <= 0 || stem.length() - separator - 2 != 12) {
            throw new IOException(SymtabCodes.TABLE_CORRUPT + ": 文件名不带 --<sha12> 内容指纹：" + fileName);
        }
        String expectedVersion = stem.substring(0, separator);
        String expectedSha = stem.substring(separator + 2);

        byte[] payload = inflate(Files.readAllBytes(file), fileName);
        String actualSha = sha256(payload);
        if (!actualSha.startsWith(expectedSha)) {
            throw new IOException(SymtabCodes.CONTENT_FINGERPRINT_MISMATCH
                    + ": " + fileName + " 文件名说 " + expectedSha + "，内容是 " + actualSha.substring(0, 12));
        }
        return parse(payload, expectedVersion, actualSha);
    }

    /** 同 {@link #load(Path)}，但内容来自一条流（用于从 classpath 资源读随包发布的表）。 */
    public static SymbolTable load(String resourceName, InputStream stream) throws IOException {
        String fileName = resourceName.substring(resourceName.lastIndexOf('/') + 1);
        String stem = fileName.endsWith(".symtab.gz")
                ? fileName.substring(0, fileName.length() - ".symtab.gz".length())
                : "";
        int separator = stem.lastIndexOf("--");
        if (stem.isEmpty() || separator <= 0 || stem.length() - separator - 2 != 12) {
            throw new IOException(SymtabCodes.TABLE_CORRUPT + ": 资源名不是 <version>--<sha12>.symtab.gz：" + resourceName);
        }
        byte[] payload = inflate(stream.readAllBytes(), resourceName);
        String actualSha = sha256(payload);
        if (!actualSha.startsWith(stem.substring(separator + 2))) {
            throw new IOException(SymtabCodes.CONTENT_FINGERPRINT_MISMATCH
                    + ": " + resourceName + " 资源名说 " + stem.substring(separator + 2) + "，内容是 " + actualSha.substring(0, 12));
        }
        return parse(payload, stem.substring(0, separator), actualSha);
    }

    private static SymbolTable parse(byte[] payload, String expectedVersion, String contentSha256) throws IOException {
        List<String> lines = new ArrayList<>(List.of(new String(payload, StandardCharsets.UTF_8).split("\n", -1)));
        while (!lines.isEmpty() && lines.get(lines.size() - 1).isEmpty()) {
            lines.remove(lines.size() - 1);
        }
        if (lines.size() < HEADER_LINES) {
            throw new IOException(SymtabCodes.TABLE_CORRUPT + ": 只有 " + lines.size() + " 行，连表头都不够");
        }
        if (!FORMAT.equals(lines.get(0))) {
            throw new IOException(SymtabCodes.TABLE_CORRUPT + ": 表头是「" + lines.get(0) + "」，不是 " + FORMAT);
        }
        Map<String, String> header = new LinkedHashMap<>();
        for (int index = 1; index < HEADER_LINES; index++) {
            String line = lines.get(index);
            int equals = line.indexOf('=');
            if (equals <= 0) {
                throw new IOException(SymtabCodes.TABLE_CORRUPT + ": 表头第 " + (index + 1) + " 行不是 key=value：「" + line + "」");
            }
            header.put(line.substring(0, equals), line.substring(equals + 1));
        }
        String version = require(header, "version");
        if (!version.equals(expectedVersion)) {
            throw new IOException(SymtabCodes.VERSION_MISMATCH
                    + ": 文件名说版本 " + expectedVersion + "，表里写的是 " + version);
        }
        long declaredClasses = requireCount(header, "classes");
        long declaredMembers = requireCount(header, "members");
        long declaredAliases = requireCount(header, "aliases");

        Map<String, Set<Member>> methods = new LinkedHashMap<>();
        Map<String, Set<Member>> fields = new LinkedHashMap<>();
        Map<String, Set<Alias>> aliases = new LinkedHashMap<>();
        long members = 0;
        long aliasRows = 0;
        for (int index = HEADER_LINES; index < lines.size(); index++) {
            String line = lines.get(index);
            String[] parts = line.split("\t", -1);
            switch (parts[0]) {
                case "C" -> {
                    if (parts.length != 2) {
                        throw new IOException(SymtabCodes.TABLE_CORRUPT + ": 第 " + (index + 1) + " 行的类行列数不对：" + line);
                    }
                    methods.put(parts[1], new TreeSet<>(java.util.Comparator.comparing(Member::name).thenComparing(Member::descriptor)));
                    fields.put(parts[1], new TreeSet<>(java.util.Comparator.comparing(Member::name).thenComparing(Member::descriptor)));
                    aliases.put(parts[1], new LinkedHashSet<>());
                }
                case "M", "F" -> {
                    if (parts.length != 4) {
                        throw new IOException(SymtabCodes.TABLE_CORRUPT + ": 第 " + (index + 1) + " 行的成员行列数不对：" + line);
                    }
                    requireDeclaredClass(methods, parts[1], line, index);
                    Member member = new Member(parts[2], parts[3]);
                    if (parts[0].equals("M")) {
                        methods.get(parts[1]).add(member);
                    } else {
                        fields.get(parts[1]).add(member);
                    }
                    members++;
                }
                case "A" -> {
                    if (parts.length != 5) {
                        throw new IOException(SymtabCodes.TABLE_CORRUPT + ": 第 " + (index + 1) + " 行的别名行列数不对：" + line);
                    }
                    requireDeclaredClass(methods, parts[2], line, index);
                    aliases.get(parts[2]).add(new Alias(SymbolKind.fromRow(parts[1].charAt(0)), parts[3], parts[4]));
                    aliasRows++;
                }
                default -> throw new IOException(
                        SymtabCodes.TABLE_CORRUPT + ": 第 " + (index + 1) + " 行不认识的行类型「" + parts[0] + "」");
            }
        }
        if (declaredClasses != methods.size()) {
            throw new IOException(SymtabCodes.TABLE_CORRUPT + ": 表头说 classes=" + declaredClasses + "，正文是 " + methods.size());
        }
        if (declaredMembers != members) {
            throw new IOException(SymtabCodes.TABLE_CORRUPT + ": 表头说 members=" + declaredMembers + "，正文是 " + members);
        }
        if (declaredAliases != aliasRows) {
            throw new IOException(SymtabCodes.TABLE_CORRUPT + ": 表头说 aliases=" + declaredAliases + "，正文是 " + aliasRows);
        }

        Map<String, ClassEntry> classes = new LinkedHashMap<>();
        for (String owner : methods.keySet()) {
            classes.put(owner, new ClassEntry(methods.get(owner), fields.get(owner), aliases.get(owner)));
        }
        return new SymbolTable(require(header, "namespace"), contentSha256, aliasRows, classes);
    }

    private static void requireDeclaredClass(Map<String, Set<Member>> methods, String owner, String line, int index)
            throws IOException {
        if (!methods.containsKey(owner)) {
            throw new IOException(SymtabCodes.TABLE_CORRUPT
                    + ": 第 " + (index + 1) + " 行引用了一个还没声明过的类 " + owner + "（行：" + line + "）");
        }
    }

    private static String require(Map<String, String> header, String key) throws IOException {
        String value = header.get(key);
        if (value == null || value.isBlank()) {
            throw new IOException(SymtabCodes.TABLE_CORRUPT + ": 表头缺 key=" + key);
        }
        return value;
    }

    private static long requireCount(Map<String, String> header, String key) throws IOException {
        String value = require(header, key);
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException error) {
            throw new IOException(SymtabCodes.TABLE_CORRUPT + ": 表头的 " + key + " 不是整数：「" + value + "」", error);
        }
    }

    private static byte[] inflate(byte[] compressed, String where) throws IOException {
        try (InputStream stream = new GZIPInputStream(new java.io.ByteArrayInputStream(compressed))) {
            return stream.readAllBytes();
        } catch (IOException error) {
            throw new IOException(SymtabCodes.TABLE_CORRUPT + ": " + where + " 不是有效的 gzip 内容", error);
        }
    }

    private static String sha256(byte[] payload) throws IOException {
        try {
            return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(payload));
        } catch (NoSuchAlgorithmException error) {
            throw new IOException(SymtabCodes.TABLE_CORRUPT + ": 这个 JVM 没有 SHA-256", error);
        }
    }
}
