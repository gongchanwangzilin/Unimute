package dev.unimute.preflight.host;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 产出 {@code srg → obf} 的成员级表：给「上游起了 srg 名、intermediary 没起名」的那批成员补最后一条路。
 *
 * <p>为什么需要它：这类成员在 {@code srg → intermediary} 表里查不到（上游就没给 intermediary 名），
 * 但它们在客户端 jar 里真实存在，只是名字仍是混淆名。而 <b>intermediary 不给某个成员起名时，用它重映射客户端 jar
 * 不会改这个成员的名字</b>——宿主索引里它就叫混淆名。于是 {@code srg → obf} 的目标名，恰好是「intermediary 世界」里
 * 该成员的存储名，这一跳落得下。
 *
 * <p><b>它只能是最后一跳。</b>这条映射对<b>任何</b> srg 名都成立，包括那些已经有 intermediary 名的成员：
 * 先走这一跳会把 {@code class_3542.m_216439_} 翻成 {@code a}/{@code b}，调用打到同名同伴或根本找不到，而且不报错。
 * 消费方若在第四跳命中了一个本可以被第二跳命中的成员，那是一条 bug，不是优化。
 *
 * <p>覆盖范围刻意收窄：只收 {@code members.universe} 里「intermediary 没给名」且「srg 名 ≠ 混淆名」的成员。
 * 恒等的那批（srg 名就是混淆名）不收费、也不需要这一跳，收进来只会让表变大。
 *
 * <p>每一条都核「该混淆成员在客户端 jar 里真实存在」：方法按 {@code (名, 描述符)} 精确比，字段按
 * 「该类里同名字段唯一」定描述符——tsrg 的字段行不带描述符，字段描述符取自客户端 jar。
 * 核不到的、与同名多条判不清的，一律不写进表并单独计数，不猜。
 */
public final class SrgObfTableMain {

    private static final String TINY_HEADER = "tiny\t2\t0\tsrg\tobf";

    private SrgObfTableMain() {}

    public static void main(String[] args) throws IOException {
        if (args.length == 0) {
            throw new IllegalArgumentException(
                    "用法: build --srg <joined.tsrg> --intermediary <mappings.tiny> --client <客户端.jar> --out <dir>"
                            + " [--host <宿主索引.jar>]");
        }
        Map<String, List<String>> options = options(args);
        if (!"build".equals(args[0])) {
            throw new IllegalArgumentException("不认识的子命令: " + args[0]);
        }
        build(options);
    }

    private static void build(Map<String, List<String>> options) throws IOException {
        Path tsrg = single(options, "srg");
        Path tiny = single(options, "intermediary");
        Path clientJar = single(options, "client");
        Path out = single(options, "out");
        Path hostJar = options.getOrDefault("host", List.of()).isEmpty()
                ? null : single(options, "host");

        Map<String, String> interClassOfObf = new TreeMap<>();
        Map<String, Map<String, TreeSet<String>>> interFields = new TreeMap<>();
        Map<String, Map<String, TreeSet<String>>> interMethods = new TreeMap<>();
        readIntermediary(tiny, interClassOfObf, interFields, interMethods);

        Map<String, String> srgClassOfObf = new TreeMap<>();
        Map<String, Map<String, TreeSet<String>>> srgFields = new TreeMap<>();
        Map<String, Map<String, TreeSet<String>>> srgMethods = new TreeMap<>();
        readTsrg(tsrg, srgClassOfObf, srgFields, srgMethods);

        List<Skipped> skipped = new ArrayList<>();
        collectSkipped("f", srgFields, interFields, srgClassOfObf, skipped);
        collectSkipped("m", srgMethods, interMethods, srgClassOfObf, skipped);

        TreeSet<String> involved = new TreeSet<>();
        for (Skipped member : skipped) {
            involved.add(member.obfClass());
        }
        JarMembers client = readMembers(clientJar, involved);
        Map<String, Members> clientTables = client.tables();

        int identity = 0;
        int unverified = 0;
        int ambiguous = 0;
        int untranslated = 0;
        TreeMap<String, TreeMap<String, Row>> byClass = new TreeMap<>();
        TreeMap<String, String> obfClassOfSrg = new TreeMap<>();
        List<Row> rows = new ArrayList<>();
        for (Skipped member : skipped) {
            Members members = clientTables.get(member.obfClass());
            if (members == null) {
                unverified++;
                continue;
            }
            String obfDescriptor;
            if ("m".equals(member.tag())) {
                if (!members.methods().contains(member.name() + "\t" + member.descriptor())) {
                    unverified++;
                    continue;
                }
                obfDescriptor = member.descriptor();
            } else {
                List<String> descriptors = members.fieldDescriptors(member.name());
                if (descriptors.size() != 1) {
                    ambiguous++;
                    continue;
                }
                obfDescriptor = descriptors.get(0);
            }
            if (member.srgName().equals(member.name())) {
                identity++;
                continue;
            }
            String srgDescriptor = SrgIntermediaryTableMain.translate(obfDescriptor, srgClassOfObf);
            if (srgDescriptor == null) {
                untranslated++;
                continue;
            }
            String srgClass = srgClassOfObf.get(member.obfClass());
            String previous = obfClassOfSrg.putIfAbsent(srgClass, member.obfClass());
            if (previous != null && !previous.equals(member.obfClass())) {
                throw new IllegalStateException("同一个 srg 类名对应了两个混淆类（" + srgClass + "）："
                        + previous + " 与 " + member.obfClass());
            }
            Row row = new Row(member.tag(), srgDescriptor, member.srgName(), member.name(), obfDescriptor,
                    member.obfClass());
            byClass.computeIfAbsent(srgClass, ignored -> new TreeMap<>()).put(row.lineKey(), row);
            rows.add(row);
        }

        StringBuilder text = new StringBuilder(TINY_HEADER).append('\n');
        for (Map.Entry<String, TreeMap<String, Row>> entry : byClass.entrySet()) {
            text.append("c\t").append(entry.getKey()).append('\t')
                    .append(obfClassOfSrg.get(entry.getKey())).append('\n');
            for (Row row : entry.getValue().values()) {
                text.append('\t').append(row.tag())
                        .append('\t').append(row.srgDescriptor())
                        .append('\t').append(row.srgName())
                        .append('\t').append(row.obfName())
                        .append('\n');
            }
        }
        byte[] bytes = text.toString().getBytes(StandardCharsets.UTF_8);
        String sha = sha256(bytes);
        Files.createDirectories(out);
        Path tablePath = out.resolve("srg-obf-" + sha.substring(0, 8) + ".tiny");
        Files.write(tablePath, bytes);

        TinyTableShape shape = TinyTableShape.of(TINY_HEADER);
        int fieldRows = 0;
        int methodRows = 0;
        for (TreeMap<String, Row> classRows : byClass.values()) {
            for (Row row : classRows.values()) {
                if ("f".equals(row.tag())) {
                    fieldRows++;
                } else {
                    methodRows++;
                }
            }
        }

        String landing;
        if (hostJar == null) {
            landing = "landed.in.host.index=not.measured";
        } else {
            landing = landing(hostJar, rows, interClassOfObf, interFields, interMethods);
        }

        String provenance = String.join(
                "\n",
                "table=" + tablePath.getFileName(),
                "table.sha256=" + sha,
                "format=tiny-v2",
                "direction=srg->obf",
                "namespaces=" + shape.namespaceList(),
                "member.descriptor.namespace=" + shape.memberDescriptorNamespace(),
                "member.columns=srg-desc+srg-name+obf-name",
                "scope=only.members.without.intermediary.name.and.with.srg.name",
                "members.universe=" + skipped.size(),
                "members.identity.skipped=" + identity,
                "members.in.table=" + rows.size(),
                "verified.in.client=" + (skipped.size() - unverified),
                "unverified.in.client=" + unverified,
                "field.ambiguous=" + ambiguous,
                "skipped.descriptor.srg-untranslated=" + untranslated,
                "table.classes=" + byClass.size(),
                "table.fields=" + fieldRows,
                "table.methods=" + methodRows,
                "source.srg.name=" + tsrg.getFileName(),
                "source.srg.sha256=" + sha256(Files.readAllBytes(tsrg)),
                "source.intermediary.name=" + tiny.getFileName(),
                "source.intermediary.sha256=" + sha256(Files.readAllBytes(tiny)),
                "source.clientjar.name=" + clientJar.getFileName(),
                "source.clientjar.sha256=" + sha256(Files.readAllBytes(clientJar)),
                "source.clientjar.classes=" + client.classEntries(),
                "source.clientjar.classes.parsed=" + clientTables.size(),
                "generator=" + SrgObfTableMain.class.getName(),
                "generator.class.sha256=" + generatorSha(),
                landing,
                "usage=last.hop.only; a.member.that.has.an.intermediary.name.must.never.be.remapped.through.this.table",
                "");
        Path provenancePath = out.resolve(tablePath.getFileName().toString().replace(".tiny", ".properties"));
        ProvenancePaths.requireNoAbsolutePaths(provenance, tablePath.getFileName().toString());
        Files.write(provenancePath, provenance.getBytes(StandardCharsets.UTF_8));
        System.out.println("table " + tablePath);
        for (String line : provenance.split("\n")) {
            if (!line.isBlank()) {
                System.out.println("  " + line);
            }
        }
    }

    /**
     * 落地实测：{@code srg → obf} 之后，按 {@code (混淆名, intermediary 拼写的描述符)} 在宿主索引里找不找得到。
     *
     * <p>这一个数是这张表有没有用的唯一直接证据——「表写得合法」不等于「消费方查得到」。
     */
    private static String landing(
            Path hostJar,
            List<Row> rows,
            Map<String, String> interClassOfObf,
            Map<String, Map<String, TreeSet<String>>> interFields,
            Map<String, Map<String, TreeSet<String>>> interMethods) throws IOException {
        TreeSet<String> wanted = new TreeSet<>();
        for (Row row : rows) {
            String interClass = interClassOfObf.get(row.obfClass());
            if (interClass == null) {
                throw new IllegalStateException("这条记录的混淆类在 intermediary 表里没有类对："
                        + row.obfClass() + "（改名之前的落点就无从确定，表不该收它）");
            }
            wanted.add(interClass);
        }
        JarMembers host = readMembers(hostJar, wanted);
        int landed = 0;
        int missingClass = 0;
        int missingMember = 0;
        for (Row row : rows) {
            String interClass = interClassOfObf.get(row.obfClass());
            Members members = host.tables().get(interClass);
            if (members == null) {
                missingClass++;
                continue;
            }
            String interDescriptor = SrgIntermediaryTableMain.translate(row.obfDescriptor(), interClassOfObf);
            if (interDescriptor == null) {
                throw new IllegalStateException("混淆描述符翻不到 intermediary 拼写，落地判据无从判：" + row.obfDescriptor());
            }
            boolean found = "m".equals(row.tag())
                    ? members.methods().contains(row.obfName() + "\t" + interDescriptor)
                    : members.fieldDescriptors(row.obfName()).contains(interDescriptor);
            if (found) {
                landed++;
            } else {
                missingMember++;
            }
        }
        return String.join(
                "\n",
                "landed.in.host.index=" + landed,
                "not.landed=" + (missingClass + missingMember),
                "not.landed.host.class.absent=" + missingClass,
                "not.landed.host.member.absent=" + missingMember,
                "source.host.index.name=" + hostJar.getFileName(),
                "source.host.index.sha256=" + sha256(Files.readAllBytes(hostJar)),
                "source.host.index.classes=" + host.classEntries(),
                "source.host.index.classes.parsed=" + host.tables().size());
    }

    private static void readIntermediary(
            Path tiny,
            Map<String, String> interClassOfObf,
            Map<String, Map<String, TreeSet<String>>> interFields,
            Map<String, Map<String, TreeSet<String>>> interMethods) throws IOException {
        String current = null;
        for (String line : Files.readAllLines(tiny, StandardCharsets.UTF_8)) {
            if (line.startsWith("tiny\t")) {
                continue;
            }
            if (line.startsWith("c\t")) {
                String[] cells = line.split("\t", -1);
                current = cells[1];
                interClassOfObf.put(cells[1], cells[2]);
                continue;
            }
            if (!line.startsWith("\t")) {
                throw new IllegalStateException("intermediary 表里出现既不是头行、也不是 c 行、也不是成员行的内容："
                        + line);
            }
            if (current == null) {
                throw new IllegalStateException("intermediary 表的成员行出现在任何 c 行之前，源文件坏了：" + line);
            }
            String[] cells = line.split("\t", -1);
            if (cells.length < 5) {
                throw new IllegalStateException("intermediary 表的成员行字段不足（应为 tag/desc/两列名字）：" + line);
            }
            boolean field = "f".equals(cells[1]);
            String key = field ? cells[3] : cells[3] + "\t" + cells[2];
            (field ? interFields : interMethods)
                    .computeIfAbsent(current, ignored -> new TreeMap<>())
                    .computeIfAbsent(key, ignored -> new TreeSet<>())
                    .add(field ? cells[2] + "\t" + cells[4] : cells[4]);
        }
    }

    private static void readTsrg(
            Path tsrg,
            Map<String, String> srgClassOfObf,
            Map<String, Map<String, TreeSet<String>>> srgFields,
            Map<String, Map<String, TreeSet<String>>> srgMethods) throws IOException {
        List<String> lines = Files.readAllLines(tsrg, StandardCharsets.UTF_8);
        String current = null;
        for (String line : lines.subList(1, lines.size())) {
            if (line.isBlank()) {
                continue;
            }
            if (line.startsWith("\t\t")) {
                // 参数/局部变量子段（\t\tstatic、\t\t0 <左> <右>）：三个格子，按列数会被当成字段行。
                continue;
            }
            String[] cells = line.trim().split("\\s+");
            if (line.startsWith("\t")) {
                if (current == null) {
                    throw new IllegalStateException("tsrg 的成员行出现在任何类行之前，源文件坏了：" + line);
                }
                if (cells.length < 3) {
                    continue;
                }
                if (cells.length == 3) {
                    srgFields
                            .computeIfAbsent(current, ignored -> new TreeMap<>())
                            .computeIfAbsent(cells[0], ignored -> new TreeSet<>())
                            .add(cells[1]);
                } else {
                    srgMethods
                            .computeIfAbsent(current, ignored -> new TreeMap<>())
                            .computeIfAbsent(cells[0] + "\t" + cells[1], ignored -> new TreeSet<>())
                            .add(cells[cells.length - 2]);
                }
                continue;
            }
            current = cells[0];
            if (cells.length >= 2) {
                srgClassOfObf.put(current, cells[1]);
            }
        }
    }

    private static void collectSkipped(
            String tag,
            Map<String, Map<String, TreeSet<String>>> srgSide,
            Map<String, Map<String, TreeSet<String>>> interSide,
            Map<String, String> srgClassOfObf,
            List<Skipped> skipped) {
        for (Map.Entry<String, Map<String, TreeSet<String>>> entry : srgSide.entrySet()) {
            if (!srgClassOfObf.containsKey(entry.getKey())) {
                throw new IllegalStateException("tsrg 的成员行挂在没有类行的类下：" + entry.getKey()
                        + "（这张表的范围是「类对齐全但成员缺名」，类对缺失是另一件事）");
            }
            Map<String, TreeSet<String>> candidates = interSide.getOrDefault(entry.getKey(), Map.of());
            for (Map.Entry<String, TreeSet<String>> key : entry.getValue().entrySet()) {
                if (candidates.containsKey(key.getKey())) {
                    continue;
                }
                for (String srgName : key.getValue()) {
                    if ("m".equals(tag)) {
                        int split = key.getKey().indexOf('\t');
                        skipped.add(new Skipped(tag, entry.getKey(), key.getKey().substring(0, split),
                                key.getKey().substring(split + 1), srgName));
                    } else {
                        skipped.add(new Skipped(tag, entry.getKey(), key.getKey(), null, srgName));
                    }
                }
            }
        }
    }

    private static JarMembers readMembers(Path jar, TreeSet<String> wanted) throws IOException {
        Map<String, Members> tables = new TreeMap<>();
        int classEntries = 0;
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            java.util.Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (!name.endsWith(".class")) {
                    continue;
                }
                classEntries++;
                String internal = name.substring(0, name.length() - ".class".length());
                if (!wanted.contains(internal)) {
                    continue;
                }
                byte[] bytes = zip.getInputStream(entry).readAllBytes();
                MemberCollector collector = new MemberCollector();
                new org.objectweb.asm.ClassReader(bytes).accept(
                        collector, org.objectweb.asm.ClassReader.SKIP_DEBUG | org.objectweb.asm.ClassReader.SKIP_FRAMES);
                tables.put(internal, collector.toMembers());
            }
        }
        // 「想要的类在 jar 里没有」是真正的跳过：它会静默变成「这个类没有成员」，
        // 而那正是假缺口的入口。0 条也要说出来。
        TreeSet<String> missing = new TreeSet<>(wanted);
        missing.removeAll(tables.keySet());
        System.out.println("members " + jar.getFileName() + ": wanted=" + wanted.size()
                + " found=" + tables.size() + " skipped=" + missing.size()
                + " reasons:class-absent-from-jar"
                + (missing.isEmpty() ? "" : " first=" + missing.first()));
        return new JarMembers(tables, classEntries);
    }

    /** jar 里的类条目总数与「按需解析出成员表的那些类」——两个数必须分开报，并成一个会让人以为全解析了。 */
    private record JarMembers(Map<String, Members> tables, int classEntries) {}

    private static final class MemberCollector extends org.objectweb.asm.ClassVisitor {

        private final List<String> fields = new ArrayList<>();
        private final List<String> methods = new ArrayList<>();

        MemberCollector() {
            super(org.objectweb.asm.Opcodes.ASM9);
        }

        @Override
        public org.objectweb.asm.FieldVisitor visitField(
                int access, String name, String descriptor, String signature, Object value) {
            fields.add(name + "\t" + descriptor);
            return null;
        }

        @Override
        public org.objectweb.asm.MethodVisitor visitMethod(
                int access, String name, String descriptor, String signature, String[] exceptions) {
            methods.add(name + "\t" + descriptor);
            return null;
        }

        Members toMembers() {
            return new Members(List.copyOf(fields), List.copyOf(methods));
        }
    }

    private record Members(List<String> fields, List<String> methods) {

        List<String> fieldDescriptors(String name) {
            List<String> found = new ArrayList<>(1);
            for (String field : fields) {
                int split = field.indexOf('\t');
                if (field.substring(0, split).equals(name)) {
                    found.add(field.substring(split + 1));
                }
            }
            return found;
        }
    }

    /** 一条「intermediary 没给名」的 tsrg 成员；字段的混淆描述符要到客户端 jar 里才定得下来。 */
    private record Skipped(String tag, String obfClass, String name, String descriptor, String srgName) {}

    private record Row(String tag, String srgDescriptor, String srgName, String obfName, String obfDescriptor,
            String obfClass) {

        String lineKey() {
            return tag + "\t" + srgName + "\t" + srgDescriptor;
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

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException missing) {
            throw new IllegalStateException("JVM 没有 SHA-256", missing);
        }
    }

    private static String generatorSha() {
        java.net.URL location = SrgObfTableMain.class.getResource("SrgObfTableMain.class");
        if (location == null) {
            throw new IllegalStateException("拿不到生成器类文件位置");
        }
        try {
            return sha256(Files.readAllBytes(Path.of(location.toURI())));
        } catch (java.net.URISyntaxException | IOException broken) {
            throw new IllegalStateException("生成器类文件指纹算不出来: " + location, broken);
        }
    }
}
