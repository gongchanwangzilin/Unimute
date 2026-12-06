package dev.unimute.preflight.host;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 产出 {@code mojmap → intermediary} 的 tiny v2 表：类级 + 成员级，按内容寻址，带 provenance。
 *
 * <p>为什么必须有这张表：Forge 制品字节里用的是 <b>mojmap 类名</b>（{@code net.minecraft.client.gui.screens.Screen}），
 * 而我们宿主只定义 {@code net/minecraft/class_*}。没有这一步投影，按 mojmap 编的 Forge 模组一个都加载不起来，
 * 入口点执行前就 {@code MOD_CLASS_UNRESOLVED}。
 *
 * <p>两条源都是「官方混淆名 → 目标名」：{@code client-mappings-1.20.1.txt}（proguard，→ mojmap）与
 * {@code mappings.tiny}（tiny v2，→ intermediary）。所以 join 只在<b>官方混淆名</b>上做一次，
 * 描述符要在两种写法之间翻译——这正是 {@link HostNameMappings} 已有的能力，不在这里重写一份。
 *
 * <p>产物规矩（与索引 jar 同一套）：文件名带内容 sha8；旁边的 {@code .properties} 写清
 * 「从哪两个源、各多少类多少成员、生成者类指纹」，消费方读到指纹不符要拒，不许拿过期表当基准。
 */
public final class MojmapIntermediaryTableMain {

    private static final String TINY_HEADER = "tiny\t2\t0\tmojmap\tintermediary";

    private static final Pattern CONTENT_ADDRESS = Pattern.compile("-(\\p{XDigit}{8})\\.tiny$");

    private MojmapIntermediaryTableMain() {}

    public static void main(String[] args) throws IOException {
        if (args.length == 0) {
            throw new IllegalArgumentException(
                    "用法: build --mojmap <client-mappings.txt> --intermediary <mappings.tiny> --out <dir>\n"
                            + "      check --table <mojmap-intermediary-*.tiny> --jar <制品.jar> [--jar …]");
        }
        switch (args[0]) {
            case "build" -> build(options(args));
            case "check" -> check(options(args));
            default -> throw new IllegalArgumentException("不认识的子命令: " + args[0]);
        }
    }

    private static void build(Map<String, List<String>> options) throws IOException {
        Path proguard = single(options, "mojmap");
        Path tiny = single(options, "intermediary");
        Path out = single(options, "out");
        HostNameMappings toMojmap = HostNameMappings.fromProguardText("mojmap", proguard);
        HostNameMappings toIntermediary = HostNameMappings.fromTinyV2("intermediary", tiny);

        TreeMap<String, String> classes = new TreeMap<>();
        TreeSet<String> identityClasses = new TreeSet<>();
        // 官方名（内部写法）→ 表里的类键。成员行必须挂在**这个**键上：tiny 的一列是官方名、
        // proguard 的类头也按官方名索引（内部写法），而表里的键是 mojmap 名——三者拼写不同，
        // 按其中一个去找另一个，命中的是「查不到」，于是整类成员行静默消失（MinecraftServer 的 276 条）。
        TreeMap<String, String> tableKeyByOfficial = new TreeMap<>();
        for (String official : toIntermediary.sourceClassNames()) {
            String mojmapName = toMojmap.classNameOrSame(official);
            String intermediaryName = toIntermediary.classNameOrSame(official);
            // 同名也要写一行：上游有一批类从未被混淆（`X -> X:`，10 个：客户端/服务端 `Main`、
            // `MinecraftServer` 及其匿名内部类等），它们在两个命名空间里同名。
            // 「同名 = 不需要一行」是错的判据——消费方查不到这一行，只能把「查不到」当成「不需要映射」，
            // 于是这类类的**成员行整批丢失**（MinecraftServer 就丢了 276 条，`nextTickTime` 因此加宽不了）。
            // 现在 identity 照样进表，并且计数写进 provenance，让「同名」与「表里没有」在数据上分得开。
            if (mojmapName.equals(intermediaryName)) {
                identityClasses.add(mojmapName);
            }
            classes.put(mojmapName, intermediaryName);
            tableKeyByOfficial.put(official.replace('.', '/'), mojmapName);
        }
        if (identityClasses.isEmpty()) {
            throw new IllegalStateException(
                    "两源里一条同名类都没有：这不正常（1.20.1 上是 10 个），先查两份源是不是同一版");
        }
        TreeMap<String, TreeSet<String>> members = new TreeMap<>();
        int mappedMembers = 0;
        int unmappedMembers = 0;
        int membersOwnerUnknown = 0;
        for (HostNameMappings.MemberEntry entry : toIntermediary.memberEntries()) {
            // 成员行的 owner 一律按**内部写法**去两张表里查：tiny 的类名与 proguard 的类头都归一到这一种，
            // 而写回表里的键再换回类的键。混着拼写比对，命中的永远是「查不到」，而那是我们的视野缺口，
            // 不该表现成「这个类的成员名没被映射」。
            String officialInternal = entry.owner().replace('.', '/');
            String ownerKey = tableKeyByOfficial.get(officialInternal);
            if (ownerKey == null) {
                membersOwnerUnknown++;
                continue;
            }
            Optional<String> mojmapName =
                    toMojmap.mappedMember(officialInternal, entry.name(), entry.descriptor(), entry.kind());
            if (mojmapName.isEmpty()) {
                unmappedMembers++;
                continue;
            }
            mappedMembers++;
            String marker = entry.kind() == HostNameMappings.MemberKind.METHOD ? "m" : "f";
            members.computeIfAbsent(ownerKey, ignored -> new TreeSet<>())
                    .add(marker + "\t" + toMojmap.remapDescriptor(entry.descriptor()) + "\t" + mojmapName.get()
                            + "\t" + entry.mappedName());
        }

        StringBuilder text = new StringBuilder(TINY_HEADER).append('\n');
        for (Map.Entry<String, String> entry : classes.entrySet()) {
            text.append("c\t").append(entry.getKey()).append('\t').append(entry.getValue()).append('\n');
            for (String member : members.getOrDefault(entry.getKey(), new TreeSet<>())) {
                text.append('\t').append(member).append('\n');
            }
        }
        byte[] bytes = text.toString().getBytes(StandardCharsets.UTF_8);
        String sha = sha256(bytes);
        Files.createDirectories(out);
        Path table = out.resolve("mojmap-intermediary-" + sha.substring(0, 8) + ".tiny");
        Files.write(table, bytes);
        int memberLines = members.values().stream().mapToInt(TreeSet::size).sum();
        String provenance = String.join(
                "\n",
                "table=" + table.getFileName(),
                "table.sha256=" + sha,
                "format=" + "tiny-v2",
                "namespaces=" + TinyTableShape.of(TINY_HEADER).namespaceList(),
                "member.descriptor.namespace=" + TinyTableShape.of(TINY_HEADER).memberDescriptorNamespace(),
                "member.columns=mojmap-desc+mojmap-name+intermediary-name",
                "source.mojmap.name=" + proguard.getFileName(),
                "source.mojmap.sha256=" + sha256(Files.readAllBytes(proguard)),
                "source.mojmap.classes=" + toMojmap.classCount(),
                "source.intermediary.name=" + tiny.getFileName(),
                "source.intermediary.sha256=" + sha256(Files.readAllBytes(tiny)),
                "source.intermediary.classes=" + toIntermediary.classCount(),
                "generator=" + MojmapIntermediaryTableMain.class.getName(),
                "generator.class.sha256=" + generatorSha(),
                "table.classes=" + classes.size(),
                "table.classes.renamed=" + (classes.size() - identityClasses.size()),
                "table.classes.identity=" + identityClasses.size(),
                "table.members.identity.classes=" + identityClasses.stream()
                        .mapToInt(name -> members.getOrDefault(name, new TreeSet<>()).size())
                        .sum(),
                "identity.classes.names=" + String.join(",", identityClasses),
                "table.members=" + memberLines,
                "members.without.mojmap.name=" + unmappedMembers,
                "members.owner.not.in.table=" + membersOwnerUnknown,
                "skipped.rows=" + (membersOwnerUnknown + unmappedMembers)
                        + " reasons:owner-not-in-table,no-mojmap-name",
                "members.joined=" + mappedMembers,
                "");
        Path properties = out.resolve(table.getFileName().toString().replace(".tiny", ".properties"));
        ProvenancePaths.requireNoAbsolutePaths(provenance, table.getFileName().toString());
        Files.write(properties, provenance.getBytes(StandardCharsets.UTF_8));
        System.out.println("table " + table);
        System.out.println("properties " + properties);
        for (String line : provenance.split("\n")) {
            if (!line.isBlank()) {
                System.out.println("  " + line);
            }
        }
    }

    private static void check(Map<String, List<String>> options) throws IOException {
        Path table = single(options, "table");
        byte[] tableBytes = Files.readAllBytes(table);
        String tableSha = sha256(tableBytes);
        requireTableContentAddress(table, tableSha);
        Map<String, String> provenance = readTableProvenance(table, tableSha);
        Map<String, String> classes = new TreeMap<>();
        Map<String, TreeSet<String>> memberNames = new TreeMap<>();
        String currentOwner = null;
        int memberRows = 0;
        for (String line : new String(tableBytes, StandardCharsets.UTF_8).split("\n")) {
            if (line.startsWith("c\t")) {
                String[] cells = line.split("\t", -1);
                currentOwner = cells[1];
                classes.put(cells[1], cells[2]);
                continue;
            }
            if (line.startsWith("tiny\t")) {
                continue;
            }
            if (!line.startsWith("\t")) {
                throw new IllegalStateException("表里出现既不是头行、也不是 c 行、也不是成员行的内容：" + line);
            }
            if (currentOwner == null) {
                throw new IllegalStateException("表的成员行出现在任何 c 行之前：" + line);
            }
            String[] cells = line.split("\t", -1);
            if (cells.length >= 5 && (cells[1].equals("m") || cells[1].equals("f"))) {
                memberNames.computeIfAbsent(currentOwner, ignored -> new TreeSet<>()).add(cells[3]);
                memberRows++;
            }
        }
        // 表也是产物：名字里的内容 sha8、旁边 .properties 的指纹与行列数，读之前先核一遍。
        // 「最新版」在这种产物上没有意义，它只有内容——拿一份名字对不上内容的表去判制品，结论会集体失真。
        requireRecordedCount(provenance, "table.classes", classes.size(), table);
        requireRecordedCount(provenance, "table.members", memberRows, table);
        System.out.println("table: " + table.getFileName() + " sha256=" + tableSha
                + " content.address=" + (contentAddress(table) == null ? "none" : "verified")
                + " provenance=" + (provenance.isEmpty() ? "absent" : "present")
                + " classes=" + classes.size() + " members=" + memberRows);
        java.util.Set<String> hostNames = new java.util.HashSet<>();
        for (String host : options.getOrDefault("host", List.of())) {
            try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(Path.of(host).toFile())) {
                zip.stream().map(java.util.zip.ZipEntry::getName)
                        .filter(name -> name.endsWith(".class"))
                        .forEach(name -> hostNames.add(name.substring(0, name.length() - ".class".length())));
            }
        }
        TreeSet<String> identityClasses = new TreeSet<>();
        TreeSet<String> unresolvedClasses = new TreeSet<>();
        TreeSet<String> unresolvedMembers = new TreeSet<>();
        TreeSet<String> srgShaped = new TreeSet<>();
        int referencedClasses = 0;
        int referencedMembers = 0;
        for (String jar : options.getOrDefault("jar", List.of())) {
            Scan scan = scanJar(Path.of(jar));
            // 跳过要留痕：非 class 条目（META-INF/、assets/ 之类）既不是类也不是成员，
            // 「扫过了没算」与「压根没扫」在报表上长得一模一样，所以 0 也要自己说出来。
            System.out.println("scan " + jar + ": entries.class=" + scan.classes().size()
                    + " entries.skipped=" + scan.skippedEntries() + " reasons:not-a-class");
            for (String name : scan.classes()) {
                if (!name.startsWith("net/minecraft/")) {
                    continue;
                }
                referencedClasses++;
                if (classes.containsKey(name)) {
                    continue;
                }
                if (hostNames.contains(name)) {
                    identityClasses.add(name);
                    continue;
                }
                unresolvedClasses.add(name);
            }
            for (String member : scan.members()) {
                String owner = member.substring(0, member.indexOf('#'));
                String name = member.substring(member.indexOf('#') + 1);
                if (!owner.startsWith("net/minecraft/")) {
                    continue;
                }
                if (name.equals("<init>") || name.equals("<clinit>")) {
                    referencedMembers++;
                    continue;
                }
                referencedMembers++;
                boolean srg = name.startsWith("m_") || name.startsWith("f_") || name.startsWith("method_") || name.startsWith("field_");
                if (srg) {
                    srgShaped.add(owner + "#" + name);
                    continue;
                }
                if (!memberNames.getOrDefault(owner, new TreeSet<>()).contains(name)) {
                    unresolvedMembers.add(owner + "#" + name);
                }
            }
        }
        System.out.println("表: " + table.getFileName() + "，宿主 jar 类索引 " + hostNames.size());
        System.out.println("表里类 " + classes.size() + "，带成员名的类 " + memberNames.size());
        System.out.println("CLASS-REFS=" + referencedClasses
                + " mapped=" + (referencedClasses - unresolvedClasses.size() - identityClasses.size())
                + " identity=" + identityClasses.size()
                + " unresolved=" + unresolvedClasses.size());
        for (String name : unresolvedClasses) {
            System.out.println("  MISS-CLASS " + name);
        }
        System.out.println("MEMBER-REFS=" + referencedMembers
                + " srg-shaped=" + srgShaped.size()
                + " unresolved=" + unresolvedMembers.size());
        int shown = 0;
        for (String member : unresolvedMembers) {
            if (shown++ >= 40) {
                System.out.println("  …（其余 " + (unresolvedMembers.size() - 40) + " 个略）");
                break;
            }
            System.out.println("  MISS-MEMBER " + member);
        }
        shown = 0;
        for (String member : srgShaped) {
            if (shown++ >= 10) {
                System.out.println("  …（SRG 形其余 " + (srgShaped.size() - 10) + " 个略）");
                break;
            }
            System.out.println("  SRG-SHAPED " + member);
        }
    }

    record Scan(TreeSet<String> classes, TreeSet<String> members, int skippedEntries) {}

    static Scan scanJar(Path jar) throws IOException {
        TreeSet<String> classes = new TreeSet<>();
        TreeSet<String> members = new TreeSet<>();
        int skipped = 0;
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(jar.toFile())) {
            java.util.Enumeration<? extends java.util.zip.ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                java.util.zip.ZipEntry entry = entries.nextElement();
                if (!entry.getName().endsWith(".class")) {
                    skipped++;
                    continue;
                }
                byte[] bytes = zip.getInputStream(entry).readAllBytes();
                new org.objectweb.asm.ClassReader(bytes).accept(new ReferenceCollector(classes, members, entry.getName()),
                        org.objectweb.asm.ClassReader.SKIP_DEBUG | org.objectweb.asm.ClassReader.SKIP_FRAMES);
            }
        }
        return new Scan(classes, members, skipped);
    }

    private static final class ReferenceCollector extends org.objectweb.asm.ClassVisitor {

        private final TreeSet<String> classes;
        private final TreeSet<String> members;

        ReferenceCollector(TreeSet<String> classes, TreeSet<String> members, String entry) {
            super(org.objectweb.asm.Opcodes.ASM9);
            this.classes = classes;
            this.members = members;
        }

        @Override
        public void visit(
                int version, int access, String name, String signature, String superName, String[] interfaces) {
            addType(org.objectweb.asm.Type.getObjectType(superName));
            if (interfaces != null) {
                for (String anInterface : interfaces) {
                    addType(org.objectweb.asm.Type.getObjectType(anInterface));
                }
            }
        }

        @Override
        public org.objectweb.asm.FieldVisitor visitField(
                int access, String name, String descriptor, String signature, Object value) {
            addDescriptor(descriptor);
            return null;
        }

        @Override
        public org.objectweb.asm.MethodVisitor visitMethod(
                int access, String name, String descriptor, String signature, String[] exceptions) {
            addDescriptor(descriptor);
            return new org.objectweb.asm.MethodVisitor(org.objectweb.asm.Opcodes.ASM9) {
                @Override
                public void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean itf) {
                    addInsn(owner, name);
                    addDescriptor(descriptor);
                }

                @Override
                public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
                    addInsn(owner, name);
                    addDescriptor(descriptor);
                }

                @Override
                public void visitTypeInsn(int opcode, String type) {
                    addType(org.objectweb.asm.Type.getObjectType(type));
                }

                @Override
                public void visitLdcInsn(Object value) {
                    if (value instanceof org.objectweb.asm.Type type) {
                        addType(type);
                    }
                    if (value instanceof org.objectweb.asm.Handle handle) {
                        addInsn(handle.getOwner(), handle.getName());
                        addDescriptor(handle.getDesc());
                    }
                }
            };
        }

        private void addInsn(String owner, String name) {
            if (owner != null && owner.startsWith("net/minecraft/")) {
                members.add(owner + "#" + name);
            }
            addType(org.objectweb.asm.Type.getObjectType(owner));
        }

        private void addDescriptor(String descriptor) {
            if (descriptor == null) {
                throw new IllegalStateException("ASM 给了 null 描述符：这是我们自己的归属逻辑算错了，不是制品的问题");
            }
            if (descriptor.startsWith("(")) {
                org.objectweb.asm.Type method = org.objectweb.asm.Type.getMethodType(descriptor);
                for (org.objectweb.asm.Type argument : method.getArgumentTypes()) {
                    addType(argument);
                }
                addType(method.getReturnType());
                return;
            }
            addType(org.objectweb.asm.Type.getType(descriptor));
        }

        private void addType(org.objectweb.asm.Type type) {
            if (type == null) {
                throw new IllegalStateException("归属逻辑算出了 null Type：空值只能是我们自己的错，不能当「这个类型不存在」");
            }
            while (type.getSort() == org.objectweb.asm.Type.ARRAY) {
                type = type.getElementType();
            }
            if (type.getSort() == org.objectweb.asm.Type.OBJECT) {
                classes.add(type.getInternalName());
            }
        }
    }

    private static Map<String, List<String>> options(String[] args) {
        Map<String, List<String>> parsed = new LinkedHashMap<>();
        String key = null;
        for (int index = 1; index < args.length; index++) {
            String argument = args[index];
            if (argument.startsWith("--")) {
                key = argument.substring(2).toLowerCase(Locale.ROOT);
                parsed.computeIfAbsent(key, ignored -> new ArrayList<>());
                continue;
            }
            if (key == null) {
                throw new IllegalArgumentException("参数 " + argument + " 前面没有 --键");
            }
            parsed.get(key).add(argument);
        }
        return parsed;
    }

    private static Path single(Map<String, List<String>> options, String key) {
        List<String> values = options.getOrDefault(key, List.of());
        if (values.size() != 1) {
            throw new IllegalArgumentException("--" + key + " 必须给且只能给一次，实际 " + values.size() + " 次");
        }
        return Path.of(values.get(0));
    }

    /** 文件名里的内容 sha8，没有就是 null（手写的表名）。 */
    private static String contentAddress(Path table) {
        Matcher address = CONTENT_ADDRESS.matcher(table.getFileName().toString());
        return address.find() ? address.group(1) : null;
    }

    /** 名字里的 sha8 与字节不符 ⇒ 这份表被人改过，或者名字是手写的。 */
    private static void requireTableContentAddress(Path table, String sha) {
        String address = contentAddress(table);
        if (address != null && !sha.startsWith(address)) {
            throw new IllegalStateException("文件名里的内容 sha8=" + address + " 与表内容 sha256=" + sha
                    + " 前八位不符: " + table);
        }
    }

    /**
     * 旁边的 .properties：缺席不算不符，但输出里必须写成 {@code provenance=absent}。
     * 「没有指纹」与「指纹对上了」是两个结论，省略掉前者会让后者凭空成立。
     */
    private static Map<String, String> readTableProvenance(Path table, String sha) throws IOException {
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

    private static void requireRecordedCount(Map<String, String> provenance, String key, int actual, Path table) {
        String recorded = provenance.get(key);
        if (recorded != null && !recorded.equals(Integer.toString(actual))) {
            throw new IllegalStateException("provenance 记的 " + key + "=" + recorded + "，而表里实际有 " + actual
                    + " 行——这份 .properties 与表不是同一版: " + table);
        }
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException missing) {
            throw new IllegalStateException("JVM 没有 SHA-256，产物无法按内容寻址", missing);
        }
    }

    /** 生成者本体的指纹：消费方据此分辨「这张表是这一版生成器产的吗」。 */
    private static String generatorSha() {
        try {
            return sha256(Files.readAllBytes(generatorBytes()));
        } catch (IOException failed) {
            throw new UncheckedIOException("读不到生成器自身的类文件指纹", failed);
        }
    }

    private static Path generatorBytes() {
        String resource = MojmapIntermediaryTableMain.class.getSimpleName() + ".class";
        java.net.URL location = MojmapIntermediaryTableMain.class.getResource(resource);
        if (location == null) {
            throw new IllegalStateException("拿不到 " + resource + " 的位置，生成者指纹无从算起");
        }
        try {
            return Path.of(location.toURI());
        } catch (java.net.URISyntaxException broken) {
            throw new IllegalStateException("生成器类文件位置不是合法 URI: " + location, broken);
        }
    }

    private static final Comparator<String> BY_NAME = Comparator.naturalOrder();
}
