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
import java.util.Optional;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 产出 {@code mojmap → srg} 表：把「官方拼写的描述符 / 官方成员名」翻成 {@code srg} 那一套拼写。
 *
 * <p>为什么需要第三张表：{@code srg → intermediary} 表的成员行描述符必须是 <b>srg</b> 拼写
 * （{@code Lnet/minecraft/src/C_197_$C_212981;}），而 Forge 制品字节码里给的是<b>官方</b>拼写
 * （{@code Lnet/minecraft/util/StringRepresentable$EnumCodec;}）。消费方只有把官方拼写先翻成 srg 拼写，
 * 才能用 {@code (srg 类名, srg 成员名, srg 描述符)} 三元组在那张表里查到成员。
 *
 * <p><b>方向固定为 {@code mojmap → srg}</b>：源命名空间（tiny v2 的 a）是官方名，目标命名空间是 srg 名。
 * 反过来那一份（{@code srg → mojmap}）对消费方没有用处，而「方向写反」与「根本没有这张表」症状完全相同
 * （全 miss），所以方向既写进头行也写进 provenance。
 *
 * <p>产物规矩与另两张表同一套：文件名带内容 sha8，旁边的 {@code .properties} 写清两个源的指纹、
 * 生成者类指纹与各档跳过计数；{@code source.srg.sha256} 必须与同批 {@code srg-intermediary} 表一致。
 */
public final class MojmapSrgTableMain {

    private static final String TINY_HEADER = "tiny\t2\t0\tmojmap\tsrg";

    private MojmapSrgTableMain() {}

    public static void main(String[] args) throws IOException {
        if (args.length == 0) {
            throw new IllegalArgumentException(
                    "用法: build --mojmap <client-mappings.txt> --srg <joined.tsrg> --out <dir>");
        }
        switch (args[0]) {
            case "build" -> build(options(args));
            default -> throw new IllegalArgumentException("不认识的子命令: " + args[0]);
        }
    }

    private static void build(Map<String, List<String>> options) throws IOException {
        Path proguard = single(options, "mojmap");
        Path tsrg = single(options, "srg");
        Path out = single(options, "out");

        HostNameMappings toMojmap = HostNameMappings.fromProguardText("mojmap", proguard);
        HostNameMappings toSrg = HostNameMappings.fromTsrg("srg", tsrg);

        TreeMap<String, String> classes = new TreeMap<>();
        int classesWithoutMojmap = 0;
        int classesAlreadySame = 0;
        for (String obf : toSrg.sourceClassNames()) {
            if (!toMojmap.covers(obf)) {
                classesWithoutMojmap++;
                continue;
            }
            String mojmapName = toMojmap.classNameOrSame(obf);
            String srgName = toSrg.classNameOrSame(obf);
            // 同名也要写一行：上游从未混淆的那批类（`X -> X:`，1.20.1 上是 10 个：两端 `Main`、
            // `MinecraftServer` 及其匿名内部类）在两个命名空间里同名。跳过它等于让消费方「查不到这一行」，
            // 而查不到只能被当成「不需要映射」——顺带把它整批成员行也丢掉（成员名两侧并不相同）。
            if (mojmapName.equals(srgName)) {
                classesAlreadySame++;
            }
            classes.put(mojmapName, srgName);
        }

        TreeMap<String, TreeSet<String>> members = new TreeMap<>();
        int joinedMembers = 0;
        int membersWithoutSrg = 0;
        int membersOwnerUnknown = 0;
        for (HostNameMappings.MemberEntry entry : toMojmap.memberEntries()) {
            String mojmapOwner = toMojmap.classNameOrSame(entry.owner());
            if (!classes.containsKey(mojmapOwner)) {
                membersOwnerUnknown++;
                continue;
            }
            Optional<String> srgName =
                    toSrg.mappedMember(entry.owner(), entry.name(), entry.descriptor(), entry.kind());
            if (srgName.isEmpty()) {
                membersWithoutSrg++;
                continue;
            }
            joinedMembers++;
            String marker = entry.kind() == HostNameMappings.MemberKind.METHOD ? "m" : "f";
            members.computeIfAbsent(mojmapOwner, ignored -> new TreeSet<>())
                    .add(marker + "\t" + toMojmap.remapDescriptor(entry.descriptor()) + "\t" + entry.mappedName()
                            + "\t" + srgName.get());
        }

        StringBuilder text = new StringBuilder(TINY_HEADER).append('\n');
        int methodLines = 0;
        int fieldLines = 0;
        for (Map.Entry<String, String> entry : classes.entrySet()) {
            text.append("c\t").append(entry.getKey()).append('\t').append(entry.getValue()).append('\n');
            for (String member : members.getOrDefault(entry.getKey(), new TreeSet<>())) {
                if (member.startsWith("m\t")) {
                    methodLines++;
                } else {
                    fieldLines++;
                }
                text.append('\t').append(member).append('\n');
            }
        }
        byte[] bytes = text.toString().getBytes(StandardCharsets.UTF_8);
        String sha = sha256(bytes);
        Files.createDirectories(out);
        Path table = out.resolve("mojmap-srg-" + sha.substring(0, 8) + ".tiny");
        Files.write(table, bytes);
        String provenance = String.join(
                "\n",
                "table=" + table.getFileName(),
                "table.sha256=" + sha,
                "format=tiny-v2",
                "direction=mojmap->srg",
                "namespaces=" + TinyTableShape.of(TINY_HEADER).namespaceList(),
                "member.descriptor.namespace=" + TinyTableShape.of(TINY_HEADER).memberDescriptorNamespace(),
                "member.columns=mojmap-desc+mojmap-name+srg-name",
                "source.mojmap.name=" + proguard.getFileName(),
                "source.mojmap.sha256=" + sha256(Files.readAllBytes(proguard)),
                "source.mojmap.classes=" + toMojmap.classCount(),
                "source.srg.name=" + tsrg.getFileName(),
                "source.srg.sha256=" + sha256(Files.readAllBytes(tsrg)),
                "source.srg.classes=" + toSrg.classCount(),
                "generator=" + MojmapSrgTableMain.class.getName(),
                "generator.class.sha256=" + generatorSha(),
                "table.classes=" + classes.size(),
                "table.classes.identity=" + classesAlreadySame,
                "table.fields=" + fieldLines,
                "table.methods=" + methodLines,
                "members.joined=" + joinedMembers,
                "members.without.srg.name=" + membersWithoutSrg,
                "members.owner.not.in.table=" + membersOwnerUnknown,
                "skipped.rows=" + (membersOwnerUnknown + membersWithoutSrg)
                        + " reasons:owner-not-in-table,no-srg-name",
                "classes.without.mojmap.name=" + classesWithoutMojmap,
                "");
        Path properties = out.resolve(table.getFileName().toString().replace(".tiny", ".properties"));
        ProvenancePaths.requireNoAbsolutePaths(provenance, table.getFileName().toString());
        Files.write(properties, provenance.getBytes(StandardCharsets.UTF_8));
        System.out.println("table " + table);
        for (String line : provenance.split("\n")) {
            if (!line.isBlank()) {
                System.out.println("  " + line);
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

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException missing) {
            throw new IllegalStateException("JVM 没有 SHA-256", missing);
        }
    }

    private static String generatorSha() throws IOException {
        java.net.URL location = MojmapSrgTableMain.class.getResource("MojmapSrgTableMain.class");
        if (location == null) {
            throw new IllegalStateException("拿不到生成器类文件位置");
        }
        try {
            return sha256(Files.readAllBytes(Path.of(location.toURI())));
        } catch (java.net.URISyntaxException broken) {
            throw new IllegalStateException("生成器类文件指纹算不出来: " + location, broken);
        }
    }
}
