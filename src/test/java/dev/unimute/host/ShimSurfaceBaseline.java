package dev.unimute.host;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 垫片面的**上游基准**：我们对外提供的每一个上游类型，上游 jar 里它的成员集。
 *
 * <h2>为什么是这个形态</h2>
 *
 * <p>基准由 {@code tools/shim-surface/shim-surface.py} 从版本清单
 * （{@code libs/version-json/1.20.1-47.4.28.json}）逐件 jar 读出来，投影到 intermediary 之后落盘成
 * {@code libs/shim-upstream-surface-<sha8>.tsv.gz}。为什么不在这里现读 jar：
 *
 * <ol>
 *   <li>上游是 **mojmap 类名 + SRG 成员名**，我们是 intermediary。投影必须走我们自己的
 *       {@code libs/maps/**}，而这一步已经在生成器里做过、并把两张表的 sha 写进清单——读的时候
 *       不能再抄一遍名字（{@code method_7953_} 尾随下划线、把 SRG 名当 intermediary，两次事故都是抄出来的）。</li>
 *   <li>基准要能被 CI 与任意平台复核，而 {@code D:/Minecraft/meta/libraries} 只有这台机器有。</li>
 * </ol>
 *
 * <h2>自证</h2>
 *
 * <p>基准文件按**内容**寻址：文件名带 {@code surface.sha256} 的前 8 位，清单里的哈希就是解压后正文的
 * 哈希。{@link #read} 逐条核：文件名与内容哈希一致、类/成员条数与清单一致、两张映射表的 sha 与
 * {@code libs/maps/**} 现在的字节一致。任何一条不符就抛——**换过映射表却不重算基准，等于拿过期基准
 * 去判「上游有没有这个成员」，那种结论会集体指向模组**。
 */
final class ShimSurfaceBaseline {

    /** 我们对外提供的上游包名前缀（与「上游包名前缀的垫片」那条既定口径一致）。 */
    static final List<String> PREFIXES =
            List.of("net/minecraftforge/", "net/fabricmc/", "org/spongepowered/", "com/electronwill/", "cpw/mods/");

    static final String SURFACE_PROPERTY = "surface";

    static final String SURFACE_SHA_PROPERTY = "surface.sha256";

    private static final String NAMESPACE = "intermediary";

    private ShimSurfaceBaseline() {
    }

    /** 一个成员的身份：种类（字段/方法）+ 名字 + 描述符。三者一起才是身份，任取其二都会撞上同形的另一条。 */
    record Member(String kind, String name, String descriptor) implements Comparable<Member> {

        static final String FIELD = "F";

        static final String METHOD = "M";

        /** 上游清单里一列是 {@code F}/{@code M}，另一列是名字——分不清种类就会把同名的字段与方法算成一条。 */
        static String ofKind(String kind) {
            return switch (kind) {
                case FIELD, METHOD -> kind;
                default -> throw new IllegalArgumentException("成员种类只有 F/M 两种: " + kind);
            };
        }

        String declaration() {
            return (FIELD.equals(kind) ? "field " : "method ") + name + " " + descriptor;
        }

        @Override
        public int compareTo(Member other) {
            int byKind = kind.compareTo(other.kind);
            if (byKind != 0) {
                return byKind;
            }
            int byName = name.compareTo(other.name);
            return byName != 0 ? byName : descriptor.compareTo(other.descriptor);
        }
    }

    /** 读出来的基准：上游类 → 成员 → asm access，以及清单里的 provenance。 */
    record Baseline(Map<String, Map<Member, Integer>> members, Map<String, String> upstreamClass,
            Properties provenance, String fileLabel) {

        Set<String> classes() {
            return members.keySet();
        }

        Set<Member> visibleMembersOf(String owner) {
            Map<Member, Integer> byMember = members.get(owner);
            return byMember == null ? Set.of() : new TreeSet<>(ShimSurfaceDiff.visible(byMember));
        }

        int visibleMemberCount() {
            return members.values().stream().mapToInt(byMember -> ShimSurfaceDiff.visible(byMember).size()).sum();
        }
    }

    /** 仓库根：构建系统转发的 {@code -Dunimute.repoRoot} 优先，其次是工作目录（{@code ./gradlew check} 就在树根）。 */
    static Path repoRoot() {
        String configured = System.getProperty("unimute.repoRoot");
        Path root = configured == null || configured.isBlank() ? Path.of("") : Path.of(configured);
        if (!Files.isDirectory(root.resolve("libs"))) {
            throw new IllegalStateException("找不到仓库根（" + root.toAbsolutePath()
                    + " 下没有 libs/）：构建系统应当转发 -Dunimute.repoRoot=<worktree>");
        }
        return root;
    }

    /** 唯一的基准文件：同前缀多份不猜——文件名按内容寻址，「最新那一份」在这个位置没有意义。 */
    static Path surfaceFile(Path repo) {
        Path libs = repo.resolve("libs");
        List<Path> found;
        try (Stream<Path> entries = Files.list(libs)) {
            found = entries
                    .filter(path -> path.getFileName().toString().startsWith("shim-upstream-surface-"))
                    .filter(path -> path.getFileName().toString().endsWith(".tsv.gz"))
                    .sorted()
                    .toList();
        } catch (IOException unreadable) {
            throw new UncheckedIOException(new IOException("读不到 " + libs + "：上游基准就在那里", unreadable));
        }
        if (found.size() != 1) {
            throw new IllegalStateException("上游基准必须恰好一份（libs/shim-upstream-surface-*.tsv.gz），实际 "
                    + found.size() + " 份: " + found.stream().map(path -> path.getFileName().toString()).toList()
                    + "——文件名按内容寻址，请只留生成器刚产出的一份");
        }
        return found.get(0);
    }

    static Baseline read(Path repo) {
        Path surface = surfaceFile(repo);
        String label = surface.getFileName().toString();
        byte[] text;
        try (InputStream stream = new GZIPInputStream(Files.newInputStream(surface))) {
            text = stream.readAllBytes();
        } catch (IOException unreadable) {
            throw new UncheckedIOException(new IOException("读不到上游基准 " + surface, unreadable));
        }
        Properties provenance = propertiesFor(repo, surface);
        requireProvenance(repo, label, text, provenance);

        Map<String, Map<Member, Integer>> members = new TreeMap<>();
        Map<String, String> upstreamClass = new TreeMap<>();
        int classRows = 0;
        int memberRows = 0;
        for (String line : new String(text, StandardCharsets.UTF_8).lines().toList()) {
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            String[] columns = line.split("\t", -1);
            switch (columns[0]) {
                case "CLASS" -> {
                    if (columns.length != 10) {
                        throw new IllegalStateException("上游基准的类行必须是 10 列: " + line);
                    }
                    members.computeIfAbsent(columns[1], owner -> new TreeMap<>());
                    upstreamClass.put(columns[1], columns[6]);
                    classRows++;
                }
                case "MEMBER" -> {
                    if (columns.length != 10) {
                        throw new IllegalStateException("上游基准的成员行必须是 10 列: " + line);
                    }
                    members.computeIfAbsent(columns[1], owner -> new TreeMap<>())
                            .put(new Member(Member.ofKind(columns[2]), columns[3], columns[4]),
                                    Integer.parseInt(columns[5]));
                    upstreamClass.putIfAbsent(columns[1], columns[6]);
                    memberRows++;
                }
                default -> throw new IllegalStateException("上游基准出现未知行类型 " + columns[0] + ": " + line);
            }
        }
        requireRowCount("classes", classRows, provenance);
        requireRowCount("members", memberRows, provenance);
        return new Baseline(members, upstreamClass, provenance, label);
    }

    private static void requireRowCount(String key, int actual, Properties provenance) {
        String expected = provenance.getProperty(key);
        if (expected == null) {
            throw new IllegalStateException("上游基准的清单里没有 " + key + " 这一行：清单不完整就无法判断基准是哪一版");
        }
        int pinned = Integer.parseInt(expected.strip());
        if (pinned != actual) {
            throw new IllegalStateException("上游基准 " + key + "=" + actual + "，而清单写的是 " + pinned
                    + "：文件与清单不是同一版");
        }
    }

    private static Properties propertiesFor(Path repo, Path surface) {
        Path file = surface.resolveSibling(surface.getFileName().toString().replace(".tsv.gz", ".properties"));
        Properties properties = new Properties();
        if (!Files.isRegularFile(file)) {
            throw new IllegalStateException("上游基准 " + surface.getFileName() + " 没有配套的 provenance 清单 " + file
                    + "：没有清单就分不清「这一版基准」是哪几件 jar、哪张映射表产出的");
        }
        try (InputStream stream = Files.newInputStream(file)) {
            properties.load(new java.io.InputStreamReader(stream, StandardCharsets.UTF_8));
        } catch (IOException unreadable) {
            throw new UncheckedIOException(new IOException("读不到基准清单 " + file, unreadable));
        }
        return properties;
    }

    /**
     * 三条硬核对：内容哈希、映射表字节、命名空间。
     *
     * <p>映射表那两条不是形式主义：表被换掉之后基准里每个 SRG 名字都可能是错的，而症状出现在模组身上。
     */
    private static void requireProvenance(Path repo, String label, byte[] text, Properties provenance) {
        String declared = provenance.getProperty(SURFACE_PROPERTY);
        if (declared == null || !declared.equals(label)) {
            throw new IllegalStateException("上游基准文件名与清单不符：文件名 " + label + "，清单写 " + declared);
        }
        String pinnedSha = provenance.getProperty(SURFACE_SHA_PROPERTY);
        String actualSha = sha256(text);
        if (pinnedSha == null || !pinnedSha.strip().equalsIgnoreCase(actualSha)) {
            throw new IllegalStateException("上游基准的内容哈希是 " + actualSha + "，清单写的是 " + pinnedSha
                    + "：基准被改过，或生成之后又动过文件");
        }
        if (!NAMESPACE.equals(provenance.getProperty("namespace", ""))) {
            throw new IllegalStateException("上游基准必须落在 " + NAMESPACE + " 命名空间，清单写的是 "
                    + provenance.getProperty("namespace"));
        }
        requireTable(repo, provenance, "mappings.class");
        requireTable(repo, provenance, "mappings.member");
    }

    private static void requireTable(Path repo, Properties provenance, String key) {
        String fileName = provenance.getProperty(key);
        String expected = provenance.getProperty(key + ".sha256");
        if (fileName == null || expected == null) {
            throw new IllegalStateException("基准清单缺 " + key + " / " + key + ".sha256：无法判断它用的是哪张映射表");
        }
        Path table = repo.resolve("libs").resolve("maps").resolve(fileName.strip());
        if (!Files.isRegularFile(table)) {
            throw new IllegalStateException("基准清单指向的映射表 " + table + " 不在树里");
        }
        String actual;
        try {
            actual = sha256(Files.readAllBytes(table));
        } catch (IOException unreadable) {
            throw new UncheckedIOException(new IOException("读不到映射表 " + table, unreadable));
        }
        if (!expected.strip().equalsIgnoreCase(actual)) {
            throw new IllegalStateException("映射表 " + fileName + " 现在的 sha256=" + actual + "，基准生成时是 "
                    + expected.strip() + "：换过表就要重跑 tools/shim-surface/shim-surface.py，否则基准里的名字是旧投影");
        }
    }

    /**
     * 我们自己的垫片类：从**产品类的 code source** 读，而不是从源码目录——
     * 判的是「发出去的那份 jar 里有什么」，与读者看到的一致。
     */
    static Map<String, Map<Member, Integer>> ourClasses() {
        return classesIn(productCodeSource());
    }

    /** 同一个读法的目录/ jar 入口：反例用例用它读自己造的替身类，走的是产品这条路。 */
    static Map<String, Map<Member, Integer>> classesIn(Path codeSource) {
        Map<String, Map<Member, Integer>> classes = new TreeMap<>();
        try {
            if (Files.isDirectory(codeSource)) {
                try (Stream<Path> files = Files.walk(codeSource)) {
                    for (Path file : files.filter(path -> path.toString().endsWith(".class")).toList()) {
                        String internal = codeSource.relativize(file).toString().replace('\\', '/');
                        readInto(Files.readAllBytes(file), internal.substring(0, internal.length() - ".class".length()), classes);
                    }
                }
            } else {
                try (JarFile jar = new JarFile(codeSource.toFile())) {
                    List<JarEntry> entries = jar.stream()
                            .filter(entry -> entry.getName().endsWith(".class"))
                            .sorted((left, right) -> left.getName().compareTo(right.getName()))
                            .toList();
                    for (JarEntry entry : entries) {
                        try (InputStream stream = jar.getInputStream(entry)) {
                            String internal = entry.getName().substring(0, entry.getName().length() - ".class".length());
                            readInto(stream.readAllBytes(), internal, classes);
                        }
                    }
                }
            }
        } catch (IOException unreadable) {
            throw new UncheckedIOException(new IOException("读不到我们自己的类（code source=" + codeSource + "）", unreadable));
        }
        Map<String, Map<Member, Integer>> shims = new TreeMap<>();
        for (Map.Entry<String, Map<Member, Integer>> entry : classes.entrySet()) {
            if (PREFIXES.stream().anyMatch(entry.getKey()::startsWith)) {
                shims.put(entry.getKey(), entry.getValue());
            }
        }
        return shims;
    }

    private static void readInto(byte[] bytes, String expectedInternal, Map<String, Map<Member, Integer>> into) {
        Map<Member, Integer> members = new LinkedHashMap<>();
        ClassReader reader = new ClassReader(bytes);
        reader.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
                members.put(new Member(Member.FIELD, name, descriptor), access);
                return null;
            }

            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor, String signature,
                    String[] exceptions) {
                members.put(new Member(Member.METHOD, name, descriptor), access);
                return null;
            }
        }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        if (!reader.getClassName().equals(expectedInternal)) {
            throw new IllegalStateException("类文件的内部名 " + reader.getClassName() + " 与所在路径 " + expectedInternal
                    + " 不一致：位置与身份对不上时，「这个类在不在」就无从判断");
        }
        into.put(reader.getClassName(), members);
    }

    /** 产品类的 code source：发行物里是加载器 jar，测试里是 {@code build/classes/java/main}。 */
    static Path productCodeSource() {
        try {
            URI location = InjectionWiring.class.getProtectionDomain().getCodeSource().getLocation().toURI();
            return Path.of(location);
        } catch (URISyntaxException | NullPointerException unreadable) {
            throw new IllegalStateException("产品类的 code source 取不到，判不了「我们发出去的那份里有什么」"
                    + "（只读观测，不是可恢复的错误）: " + unreadable);
        }
    }

    static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("这个 JVM 没有 SHA-256： " + impossible);
        }
    }

    /** 只用于诊断：把成员集贴成一行，反例用例与失败消息都靠它点名。 */
    static List<String> describe(Set<Member> members) {
        return members.stream().map(Member::declaration).sorted().toList();
    }
}
