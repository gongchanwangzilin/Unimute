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

/**
 * 产出 {@code srg → intermediary} 表，并把覆盖率打出来。
 *
 * <p>为什么需要它：真实 Forge 制品的成员引用 79–88% 是 SRG 形（{@code m_xxxxx_}/{@code f_xxxxx_}），
 * 而 {@code mojmap → intermediary} 表只认 mojmap 名。SRG 名由 MCP 侧分配，<b>与 mojmap 名没有可推导关系</b>，
 * 必须有上游 tsrg 才能建。
 *
 * <p><b>成员行按 tiny v2 的语法写：一个描述符（属于命名空间 a，也就是 srg）+ 两个名字</b>：
 * {@code \t<tag> <srg 描述符> <srg 名> <intermediary 名>}。
 *
 * <p>为什么描述符必须是 <b>srg</b> 那一份：tiny v2 的语法里成员只有 {@code field-desc-a}/{@code method-desc-a}
 * 一个描述符栏（{@code mapping-io} 的 {@code Tiny2FileReader} 先读一个描述符、再读 dstNsCount 个名字），
 * 写两个描述符会把名字整体右移一列——实测第二列描述符会被当成源名字。而写单个 intermediary 描述符时，
 * 消费方按「srg 名 + srg 描述符」查成员永远查不到（模组字节码引用的是 srg 描述符），名字映射整条丢失，
 * 运行期报 {@code NoSuchMethodError}（flywheel 的 {@code class_3542.m_216439_(Supplier)}）。
 *
 * <p><b>join 规则：同一个 obf 名在两侧都唯一时才收，不按声明顺序配对。</b>
 * tsrg2 是 joined（client+server 合并）、我们的 toolchain 是 client，实测每类成员数普遍不等，
 * 顺序配对会静默产出错名字。方法额外用描述符做键：描述符两侧都是<b>上游给的</b>，不是我们猜的——
 * 只是 tsrg 那份在 obf 命名空间里，按 intermediary 的 obf→class_ 类表逐类翻译后再比较。
 * 字段在字节码里不按描述符重载，按名字即唯一，两侧都不带多余的比较条件。
 */
public final class SrgIntermediaryTableMain {

    private static final String TINY_HEADER = "tiny\t2\t0\tsrg\tintermediary";

    private SrgIntermediaryTableMain() {}

    public static void main(String[] args) throws IOException {
        if (args.length == 0) {
            throw new IllegalArgumentException(
                    "用法: build --srg <joined.tsrg> --intermediary <mappings.tiny> --out <dir>\n"
                            + "      measure --srg-table <srg-intermediary-*.tiny> --mojmap-table <mojmap-intermediary-*.tiny>"
                            + " --host <宿主.jar> --jar <制品.jar> [--jar …]");
        }
        Map<String, List<String>> options = options(args);
        switch (args[0]) {
            case "build" -> build(options);
            case "measure" -> measure(options);
            default -> throw new IllegalArgumentException("不认识的子命令: " + args[0]);
        }
    }

    private static void build(Map<String, List<String>> options) throws IOException {
        Path tsrg = single(options, "srg");
        Path tiny = single(options, "intermediary");
        Path out = single(options, "out");

        Map<String, String> interClassOfObf = new TreeMap<>();
        Map<String, Map<String, TreeSet<String>>> interFields = new TreeMap<>();
        Map<String, Map<String, TreeSet<String>>> interMethods = new TreeMap<>();
        String current = null;
        for (String line : Files.readAllLines(tiny, StandardCharsets.UTF_8)) {
            if (line.startsWith("c\t")) {
                String[] cells = line.split("\t", -1);
                current = cells[1];
                interClassOfObf.put(cells[1], cells[2]);
                continue;
            }
            if (line.startsWith("tiny\t")) {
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
                throw new IllegalStateException("intermediary 表的成员行字段不足（应为 tag/desc/两列名字）："
                        + line);
            }
            boolean field = "f".equals(cells[1]);
            String key = field ? cells[3] : cells[3] + "\t" + cells[2];
            (field ? interFields : interMethods)
                    .computeIfAbsent(current, ignored -> new TreeMap<>())
                    .computeIfAbsent(key, ignored -> new TreeSet<>())
                    .add(field ? cells[2] + "\t" + cells[4] : cells[4]);
        }

        Map<String, String> srgClassOfObf = new TreeMap<>();
        Map<String, Map<String, TreeSet<String>>> srgFields = new TreeMap<>();
        Map<String, Map<String, TreeSet<String>>> srgMethods = new TreeMap<>();
        List<String> lines = Files.readAllLines(tsrg, StandardCharsets.UTF_8);
        current = null;
        for (String line : lines.subList(1, lines.size())) {
            if (line.isBlank()) {
                continue;
            }
            if (line.startsWith("\t\t")) {
                // 参数/局部变量子段（\t\tstatic、\t\t0 <左> <右>）：三个格子，按列数会被当成字段行，
                // 于是每个参数都变成一条「tiny 里没有」的假跳过，把跳过计数灌成真值的四倍多。
                continue;
            }
            String[] cells = line.trim().split("\s+");
            if (line.startsWith("\t")) {
                if (current == null) {
                    throw new IllegalStateException("tsrg 的成员行出现在任何类行之前，源文件坏了：" + line);
                }
                if (cells.length < 3) {
                    continue;
                }
                String srgName = cells[cells.length - 2];
                if (cells.length == 3) {
                    srgFields
                            .computeIfAbsent(current, ignored -> new TreeMap<>())
                            .computeIfAbsent(cells[0], ignored -> new TreeSet<>())
                            .add(srgName);
                } else {
                    srgMethods
                            .computeIfAbsent(current, ignored -> new TreeMap<>())
                            .computeIfAbsent(cells[0] + "\t" + cells[1],
                                    ignored -> new TreeSet<>())
                            .add(srgName);
                }
                continue;
            }
            current = cells[0];
            if (cells.length >= 2) {
                srgClassOfObf.put(current, cells[1]);
            }
        }

        TreeMap<String, String> classPairs = new TreeMap<>();
        for (Map.Entry<String, String> entry : srgClassOfObf.entrySet()) {
            String interClass = interClassOfObf.get(entry.getKey());
            if (interClass != null) {
                classPairs.put(entry.getValue(), interClass);
            }
        }

        TreeMap<String, TreeMap<String, MemberRow>> members = new TreeMap<>();
        int[] counts = new int[6];
        join("f", srgFields, interFields, srgClassOfObf, members, counts);
        join("m", srgMethods, interMethods, srgClassOfObf, members, counts);
        write(out, classPairs, members, tsrg, tiny, counts);
    }

    private static void join(
            String tag,
            Map<String, Map<String, TreeSet<String>>> srgSide,
            Map<String, Map<String, TreeSet<String>>> interSide,
            Map<String, String> srgClassOfObf,
            TreeMap<String, TreeMap<String, MemberRow>> members,
            int[] counts) {
        for (Map.Entry<String, Map<String, TreeSet<String>>> entry : srgSide.entrySet()) {
            String srgClass = srgClassOfObf.get(entry.getKey());
            if (srgClass == null) {
                counts[4]++;
                continue;
            }
            Map<String, TreeSet<String>> candidates = interSide.getOrDefault(entry.getKey(), Map.of());
            for (Map.Entry<String, TreeSet<String>> key : entry.getValue().entrySet()) {
                TreeSet<String> srgNames = key.getValue();
                TreeSet<String> targets = candidates.getOrDefault(key.getKey(), new TreeSet<>());
                // 两种跳过必须分开计：上游根本没给这个名字起 intermediary 名（它的形态，不是我们的债），
                // 与两侧都给了但同键多条、我们不敢配（我们的债）。混成一个数会让前者看起来像后者。
                if (targets.isEmpty()) {
                    counts[5] += srgNames.size();
                    continue;
                }
                if (srgNames.size() != 1 || targets.size() != 1) {
                    counts[3] += srgNames.size();
                    continue;
                }
                String obfDescriptor;
                String interName;
                if ("f".equals(tag)) {
                    String[] target = targets.first().split("\t", 2);
                    obfDescriptor = target[0];
                    interName = target[1];
                } else {
                    obfDescriptor = key.getKey().substring(key.getKey().indexOf('\t') + 1);
                    interName = targets.first();
                }
                String srgDescriptor = translate(obfDescriptor, srgClassOfObf);
                if (srgDescriptor == null) {
                    counts[2]++;
                    continue;
                }
                MemberRow row = new MemberRow(tag, srgDescriptor, srgNames.first(), interName);
                members.computeIfAbsent(srgClass, ignored -> new TreeMap<>()).put(row.lineKey(), row);
                counts["f".equals(tag) ? 0 : 1]++;
            }
        }
    }

    private record MemberRow(String tag, String descriptor, String srgName, String intermediaryName) {
        String lineKey() {
            return tag + "\t" + descriptor + "\t" + srgName;
        }
    }

    private static void write(
            Path out,
            TreeMap<String, String> classPairs,
            TreeMap<String, TreeMap<String, MemberRow>> members,
            Path tsrg,
            Path tiny,
            int[] counts)
            throws IOException {
        StringBuilder text = new StringBuilder(TINY_HEADER).append('\n');
        for (Map.Entry<String, String> entry : classPairs.entrySet()) {
            text.append("c\t").append(entry.getKey()).append('\t').append(entry.getValue()).append('\n');
            for (MemberRow row : members.getOrDefault(entry.getKey(), new TreeMap<>()).values()) {
                text.append('\t').append(row.tag())
                        .append('\t').append(row.descriptor())
                        .append('\t').append(row.srgName())
                        .append('\t').append(row.intermediaryName())
                        .append('\n');
            }
        }
        byte[] bytes = text.toString().getBytes(StandardCharsets.UTF_8);
        String sha = sha256(bytes);
        Files.createDirectories(out);
        Path tablePath = out.resolve("srg-intermediary-" + sha.substring(0, 8) + ".tiny");
        Files.write(tablePath, bytes);
        String provenance = String.join(
                "\n",
                "table=" + tablePath.getFileName(),
                "table.sha256=" + sha,
                "format=tiny-v2",
                "source.srg.name=" + tsrg.getFileName(),
                "source.srg.sha256=" + sha256(Files.readAllBytes(tsrg)),
                "source.intermediary.name=" + tiny.getFileName(),
                "source.intermediary.sha256=" + sha256(Files.readAllBytes(tiny)),
                "generator=" + SrgIntermediaryTableMain.class.getName(),
                "generator.class.sha256=" + generatorSha(),
                "join.rule=obf-name-and-descriptor-unique-on-both-sides",
                "namespaces=" + TinyTableShape.of(TINY_HEADER).namespaceList(),
                "member.descriptor.namespace=" + TinyTableShape.of(TINY_HEADER).memberDescriptorNamespace(),
                "member.columns=srg-desc+srg-name+intermediary-name",
                "table.classes=" + classPairs.size(),
                "table.fields=" + counts[0],
                "table.methods=" + counts[1],
                "skipped.member.no.intermediary.name=" + counts[5],
                "skipped.member.ambiguous=" + counts[3],
                "skipped.classes.no.intermediary=" + counts[4],
                "skipped.descriptor.srg-untranslated=" + counts[2],
                "");
        ProvenancePaths.requireNoAbsolutePaths(provenance, tablePath.getFileName().toString());
        Files.write(
                out.resolve(tablePath.getFileName().toString().replace(".tiny", ".properties")),
                provenance.getBytes(StandardCharsets.UTF_8));
        System.out.println("table " + tablePath);
        for (String line : provenance.split("\n")) {
            if (!line.isBlank()) {
                System.out.println("  " + line);
            }
        }
    }

    private static void measure(Map<String, List<String>> options) throws IOException {
        Map<String, String> interOfMojmap = new TreeMap<>();
        for (String line : Files.readAllLines(single(options, "mojmap-table"), StandardCharsets.UTF_8)) {
            if (line.startsWith("c\t")) {
                String[] cells = line.split("\t", -1);
                interOfMojmap.put(cells[1], cells[2]);
            }
        }
        Map<String, String> srgClassOfInter = new TreeMap<>();
        Map<String, TreeSet<String>> srgMembers = new TreeMap<>();
        String current = null;
        for (String line : Files.readAllLines(single(options, "srg-table"), StandardCharsets.UTF_8)) {
            if (line.startsWith("c\t")) {
                String[] cells = line.split("\t", -1);
                current = cells[1];
                srgClassOfInter.put(cells[2], cells[1]);
                continue;
            }
            if (line.startsWith("tiny\t")) {
                continue;
            }
            if (!line.startsWith("\t")) {
                throw new IllegalStateException("表里出现既不是头行、也不是 c 行、也不是成员行的内容：" + line);
            }
            if (current == null) {
                throw new IllegalStateException("表的成员行出现在任何 c 行之前：" + line);
            }
            String[] cells = line.split("\t", -1);
            if (cells.length < 5) {
                throw new IllegalStateException("表的成员行字段不足（应为 tag/描述符/两列名字）：" + line);
            }
            srgMembers.computeIfAbsent(current, ignored -> new TreeSet<>()).add(cells[3]);
        }
        TreeSet<String> upstreamSrgNames = new TreeSet<>();
        Map<String, TreeSet<String>> srgNamesAnywhere = new TreeMap<>();
        for (String line : Files.readAllLines(single(options, "srg-source"), StandardCharsets.UTF_8)) {
            if (!line.startsWith("	")) {
                continue;
            }
            String[] cells = line.trim().split("\s+");
            if (cells.length < 3) {
                continue;
            }
            upstreamSrgNames.add(cells[cells.length - 2]);
        }
        for (Map.Entry<String, TreeSet<String>> entry : srgMembers.entrySet()) {
            for (String name : entry.getValue()) {
                srgNamesAnywhere.computeIfAbsent(name, ignored -> new TreeSet<>()).add(entry.getKey());
            }
        }
        TreeSet<String> hostNames = new TreeSet<>();
        for (String host : options.getOrDefault("host", List.of())) {
            try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(Path.of(host).toFile())) {
                zip.stream()
                        .map(java.util.zip.ZipEntry::getName)
                        .filter(name -> name.endsWith(".class"))
                        .forEach(name -> hostNames.add(name.substring(0, name.length() - ".class".length())));
            }
        }
        for (String jar : options.getOrDefault("jar", List.of())) {
            MojmapIntermediaryTableMain.Scan scan = MojmapIntermediaryTableMain.scanJar(Path.of(jar));
            int srgRefs = 0;
            int covered = 0;
            TreeSet<String> elsewhere = new TreeSet<>();
            TreeSet<String> skipped = new TreeSet<>();
            TreeSet<String> notUpstream = new TreeSet<>();
            TreeSet<String> noMojmap = new TreeSet<>();
            TreeSet<String> noClassPair = new TreeSet<>();
            TreeSet<String> notInHost = new TreeSet<>();
            TreeSet<String> distinct = new TreeSet<>();
            int mojmapRefs = 0;
            int distinctCovered = 0;
            for (String member : scan.members()) {
                String owner = member.substring(0, member.indexOf('#'));
                String name = member.substring(member.indexOf('#') + 1);
                if (!owner.startsWith("net/minecraft/") || name.equals("<init>") || name.equals("<clinit>")) {
                    continue;
                }
                boolean srg = name.startsWith("m_") || name.startsWith("f_")
                        || name.startsWith("method_") || name.startsWith("field_");
                if (!srg) {
                    mojmapRefs++;
                    continue;
                }
                srgRefs++;
                distinct.add(member);
                String interClass = interOfMojmap.get(owner);
                if (interClass == null) {
                    noMojmap.add(owner + "#" + name);
                    continue;
                }
                String srgClass = srgClassOfInter.get(interClass);
                if (srgClass == null) {
                    noClassPair.add(owner + "#" + name);
                    continue;
                }
                if (srgMembers.getOrDefault(srgClass, new TreeSet<>()).contains(name)) {
                    covered++;
                    distinctCovered++;
                } else if (!hostNames.contains(interClass)) {
                    notInHost.add(owner + "#" + name);
                } else if (srgNamesAnywhere.containsKey(name)) {
                    elsewhere.add(owner + "#" + name);
                } else if (upstreamSrgNames.contains(name)) {
                    skipped.add(owner + "#" + name);
                } else {
                    notUpstream.add(owner + "#" + name);
                }
            }
            System.out.println(Path.of(jar).getFileName() + ": SRG-REFS=" + srgRefs
                    + " covered=" + covered
                    + " unresolved=" + (srgRefs - covered)
                    + " mojmap-shaped=" + mojmapRefs
                    + " miss.no-mojmap-class=" + noMojmap.size()
                    + " miss.no-class-pair=" + noClassPair.size()
                    + " miss.class-outside-host=" + notInHost.size()
                    + " distinct=" + distinct.size() + " distinct-miss=" + (distinct.size() - distinctCovered));
            System.out.println("    miss.declared-elsewhere=" + elsewhere.size()
                    + " miss.skipped-ambiguous=" + skipped.size()
                    + " miss.not-upstream=" + notUpstream.size());
            int shown = 0;
            for (String member : notUpstream) {
                if (shown++ >= 5) {
                    System.out.println("    （其余 " + (notUpstream.size() - 5) + " 个略）");
                    break;
                }
                System.out.println("    NOT-UPSTREAM-SRG " + member);
            }
        }
    }

    /**
     * 把 obf 描述符里的类型翻到给定命名空间。
     *
     * <p>翻不出来、又看着就是 obf 名字（不含 {@code /}）的整行返回 {@code null}，由调用方记一笔再跳过：
     * 把没翻的 obf 名字留在描述符栏里，产出的就是一张错的表，而错表与对的表形态一模一样。库类和 JDK 类在 obf
     * 命名空间里本身就带 {@code /}，原样保留。
     */
    static String translate(String descriptor, Map<String, String> classOfObf) {
        StringBuilder translated = new StringBuilder(descriptor.length() + 16);
        int index = 0;
        while (index < descriptor.length()) {
            char symbol = descriptor.charAt(index);
            if (symbol != 'L') {
                translated.append(symbol);
                index++;
                continue;
            }
            int end = descriptor.indexOf(';', index);
            if (end < 0) {
                throw new IllegalStateException("描述符没有闭合的类型: " + descriptor);
            }
            String obf = descriptor.substring(index + 1, end);
            String mapped = classOfObf.get(obf);
            if (mapped == null) {
                if (!obf.contains("/")) {
                    return null;
                }
                mapped = obf;
            }
            translated.append('L').append(mapped).append(';');
            index = end + 1;
        }
        return translated.toString();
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
        java.net.URL location = SrgIntermediaryTableMain.class.getResource("SrgIntermediaryTableMain.class");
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
