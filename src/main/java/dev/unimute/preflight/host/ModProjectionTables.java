package dev.unimute.preflight.host;

import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 模组字节投影要用的**成套**表：类与描述符那一半（{@code mojmap → intermediary}）之外，
 * 还必须带上成员名那一半（{@code srg → intermediary}）与拼写那一半（{@code mojmap → srg}）。
 *
 * <h2>为什么成套取，而不是只取启动命令行给的那一张</h2>
 *
 * <p>Forge / NeoForge 制品在运行期用的是「官方类名 + SRG 成员名」这套混合写法：类名 {@code Registries}
 * 是可以投的，成员名 {@code f_279569_} 只有 SRG 表认识。启动行只给一张
 * {@code official-mojmap-intermediary-*.tiny} 时，类名与描述符都换过去了、字段名留在 SRG，
 * 运行期就是 {@code NoSuchFieldError: Class net.minecraft.class_7924 does not have member field
 * 'net.minecraft.class_5321 f_279569_'}——**一半投影**比完全不投更难查，因为报错指向模组。
 *
 * <p>而另一半数据本来就在手上：加载器 jar 里随仓带着 {@code META-INF/unimute/maps/srg-intermediary-*.tiny}
 * 与 {@code mojmap-srg-*.tiny}，此前没有任何代码读它们。
 *
 * <h2>从哪儿取</h2>
 *
 * <ol>
 *   <li>启动行给的那张表所在目录里的同名成套表（{@code srg-intermediary-*.tiny}、{@code mojmap-srg-*.tiny}）；</li>
 *   <li>取不到就取加载器自己 jar 里的 {@code META-INF/unimute/maps/}（同一份数据，另一种包装）。</li>
 * </ol>
 *
 * <p>两处都按**内容寻址的文件名**取：同前缀出现多份时不是「挑最新」，而是带码拒绝——映射表没有「最新」，
 * 只有「这一份」；猜一份的后果是成员被投到另一个命名空间，运行期不报错、只走错分支。
 *
 * <h2>取不到时必须说出来</h2>
 *
 * <p>缺哪一张都落一条 {@code notes} 行（带查过哪些位置）。它不等于静默：成员名留在 SRG 会在链接期炸，
 * 而 {@code notes} 是启动摘要里「本次加载我们缺了什么」的证据。
 */
public final class ModProjectionTables {

    /** 加载器 jar 里随仓映射表的目录（jar 条目用 {@code /}，与平台无关）。 */
    static final String MAPS_RESOURCE = "META-INF/unimute/maps/";

    /** 成员名那一半：{@code srg → intermediary}。 */
    static final String MEMBER_PREFIX = "srg-intermediary-";

    /** 拼写那一半：{@code mojmap → srg}，给 {@code desc-srg} 那一格把描述符翻成 SRG 写法。 */
    static final String SPELLING_PREFIX = "mojmap-srg-";

    private static final String MOJMAP = "mojmap";

    private static final String SRG = "srg";

    private static final String INTERMEDIARY = "intermediary";

    private ModProjectionTables() {
    }

    /**
     * 一次装配的结果。
     *
     * @param projectionTables 按查找顺序排列：先 {@code mojmap → intermediary}，再 {@code srg → intermediary}
     * @param spelling         拼写表（{@code mojmap → srg}）；缺它是缺一张表，不是「不需要」
     * @param notes            缺了哪一张、查过哪些位置——0 条不印也算一种说法，这里如实给空表
     */
    public record Assembled(
            List<HostNameMappings> projectionTables, Optional<HostNameMappings> spelling, List<String> notes) {

        public Assembled {
            projectionTables = List.copyOf(projectionTables);
            notes = List.copyOf(notes);
        }
    }

    /**
     * 给出一张启动行里的映射表，组装出整套投影表。
     *
     * @throws IOException 给定的表读不出来（那是我们自己的数据问题，不许降级成「没有表」）
     */
    public static Assembled assemble(Path mappingsTiny) throws IOException {
        List<String> notes = new ArrayList<>();
        List<String> namespaces = headerNamespaces(mappingsTiny);
        HostNameMappings primary = HostNameMappings.fromTinyV2AllPairs(mappingsTiny)
                .pair(MOJMAP, INTERMEDIARY)
                .orElse(null);
        boolean primaryIsSrg = !namespaces.isEmpty() && SRG.equals(namespaces.get(0));
        if (primary == null) {
            // 老口径：第一列做键、目标 intermediary。二列表（srg → intermediary）走到这里仍然正确，
            // 三列表没命中 mojmap 对时这就是唯一还能用的读法——但它自己会被 notes 记下来。
            primary = HostNameMappings.fromTinyV2(INTERMEDIARY, mappingsTiny);
            notes.add("primary pair=" + MOJMAP + "->" + INTERMEDIARY + " absent namespaces=" + namespaces
                    + " fallback=first-column->" + INTERMEDIARY);
        }
        List<HostNameMappings> tables = new ArrayList<>();
        tables.add(primary);
        Optional<HostNameMappings> memberTable = primaryIsSrg
                // 启动行给的本来就是 SRG 表：成员名那一半已经在 tables 里，别装第二份。
                ? Optional.empty()
                : companion(mappingsTiny, MEMBER_PREFIX, SRG, INTERMEDIARY, notes);
        memberTable.ifPresent(tables::add);
        Optional<HostNameMappings> spelling = companion(mappingsTiny, SPELLING_PREFIX, MOJMAP, SRG, notes);
        return new Assembled(tables, spelling, notes);
    }

    /**
     * 取一张成套表：先看启动行那张表旁边的文件，再看加载器 jar 里的资源。
     *
     * @param sourceNamespace 这张表的**源列**必须是什么命名空间（{@code srg} 或 {@code mojmap}）
     * @param targetNamespace 解析时取哪一列当目标（成员名表是 {@code intermediary}，拼写表是 {@code srg}）；
     *                        方向对不上就带码拒——拿方向错表去查，成员名会整批翻不到而看起来「表已装上」
     */
    private static Optional<HostNameMappings> companion(
            Path mappingsTiny, String prefix, String sourceNamespace, String targetNamespace, List<String> notes)
            throws IOException {
        List<Path> siblings = siblings(mappingsTiny, prefix);
        if (siblings.size() > 1) {
            throw new IllegalStateException("映射表成套文件不唯一：" + siblings
                    + " —— 文件名按内容寻址，没有「最新那一份」；请只留一份 " + prefix + "*.tiny");
        }
        if (siblings.size() == 1) {
            Path file = siblings.get(0);
            requireDirection(headerNamespaces(file), sourceNamespace, file.toString());
            return Optional.of(HostNameMappings.fromTinyV2(targetNamespace, file));
        }
        Optional<Packaged> packaged = packaged(prefix);
        if (packaged.isPresent()) {
            Packaged found = packaged.get();
            requireDirection(namespacesOf(found.text()), sourceNamespace, found.label());
            return Optional.of(HostNameMappings.fromTinyV2(targetNamespace, found.text(), found.label()));
        }
        notes.add(prefix + "*=absent searched=" + directoryOf(mappingsTiny).map(Path::toString).orElse("none")
                + "," + MAPS_RESOURCE
                + " —— 缺这一张时模组字节里的"
                + (SRG.equals(sourceNamespace) ? " SRG 成员名" : " mojmap 描述符拼写")
                + "翻不过去，运行期会以 NoSuchFieldError/NoSuchMethodError 出现在模组身上");
        return Optional.empty();
    }

    /** 同一目录下同前缀的表；同前缀多份不猜。 */
    private static List<Path> siblings(Path mappingsTiny, String prefix) throws IOException {
        List<Path> matches = new ArrayList<>();
        List<Path> directories = directoryOf(mappingsTiny).stream().filter(Files::isDirectory).toList();
        for (Path directory : directories) {
            listMatching(directory, prefix, matches);
        }
        matches.sort(Comparator.comparing(Path::toString));
        return matches;
    }

    /** 启动行那张表所在的目录；没有父目录时为空（那也是「第二个位置不在这里」的一个值）。 */
    private static Optional<Path> directoryOf(Path mappingsTiny) {
        return Optional.ofNullable(mappingsTiny.toAbsolutePath().getParent());
    }

    /** 目录里同前缀的 {@code *.tiny}；路径是数据、条数是事实，按文件名排序保证确定性。 */
    private static void listMatching(Path directory, String prefix, List<Path> into) throws IOException {
        try (java.util.stream.Stream<Path> listing = Files.list(directory)) {
            listing.filter(Files::isRegularFile)
                    .filter(candidate -> {
                        String name = candidate.getFileName().toString();
                        return name.startsWith(prefix) && name.endsWith(".tiny");
                    })
                    .forEach(into::add);
        }
    }

    /** 加载器 jar（或开发目录）里的随仓映射表；同前缀多份不猜。 */
    private static Optional<Packaged> packaged(String prefix) throws IOException {
        Optional<Path> source = codeSource();
        List<Path> directories = source.stream()
                .map(base -> base.resolve(MAPS_RESOURCE))
                .filter(Files::isDirectory)
                .toList();
        List<Path> matches = new ArrayList<>();
        for (Path directory : directories) {
            listMatching(directory, prefix, matches);
        }
        matches.sort(Comparator.comparing(Path::toString));
        if (matches.size() > 1) {
            throw new IllegalStateException("加载器目录里的成套表不唯一：" + matches + "（前缀 " + prefix + "）");
        }
        List<Packaged> fromDirectories = new ArrayList<>();
        for (Path match : matches) {
            fromDirectories.add(new Packaged(match.toString(), Files.readString(match, StandardCharsets.UTF_8)));
        }
        List<Path> jars = source.stream().filter(Files::isRegularFile).toList();
        List<Packaged> found = new ArrayList<>(fromDirectories);
        for (Path jar : jars) {
            found.addAll(readFromJar(jar, prefix));
        }
        return found.stream().findFirst();
    }

    /** 从加载器 jar 里取一张随仓表；同前缀多份不猜。 */
    private static List<Packaged> readFromJar(Path jar, String prefix) throws IOException {
        List<Packaged> found = new ArrayList<>();
        try (ZipFile zip = new ZipFile(jar.toFile(), StandardCharsets.UTF_8)) {
            List<String> names = new ArrayList<>();
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (entry.isDirectory() || !name.startsWith(MAPS_RESOURCE)) {
                    continue;
                }
                String local = name.substring(MAPS_RESOURCE.length());
                if (local.startsWith(prefix) && local.endsWith(".tiny")) {
                    names.add(name);
                }
            }
            names.sort(Comparator.naturalOrder());
            if (names.size() > 1) {
                throw new IllegalStateException("加载器 jar 里的成套表不唯一：" + names + "（前缀 " + prefix + "）");
            }
            for (String name : names) {
                try (InputStream stream = zip.getInputStream(zip.getEntry(name))) {
                    found.add(new Packaged(jar + "!" + name,
                            new String(stream.readAllBytes(), StandardCharsets.UTF_8)));
                }
            }
        }
        return found;
    }

    private record Packaged(String label, String text) {}

    /**
     * 本类所在的代码来源（开发目录或加载器 jar）；没有代码来源时为空，那是「第二个位置不存在」的值。
     *
     * <p>位置读不出来（URL 不是文件系统路径）**不许**降级成「没有表」：随仓映射表就在这个位置的
     * {@code META-INF/unimute/maps/} 下，说不清位置与没有表在日志上必须能分开。
     */
    private static Optional<Path> codeSource() {
        return Optional.ofNullable(ModProjectionTables.class.getProtectionDomain().getCodeSource())
                .flatMap(source -> pathOf(source.getLocation()));
    }

    private static Optional<Path> pathOf(java.net.URL location) {
        try {
            return Optional.of(Path.of(location.toURI()));
        } catch (URISyntaxException | IllegalArgumentException unusable) {
            throw new IllegalStateException("加载器自身的位置读不出来（" + location + "）：" + unusable
                    + "；随仓映射表在 " + MAPS_RESOURCE + " 下，位置说不清不等于没有表，带码拒而不是继续");
        }
    }

    /** 一张表的命名空间列表（第一个是源、最后一个是目标）；读不出来就是坏表，显式失败。 */
    static List<String> headerNamespaces(Path table) throws IOException {
        return namespacesOf(Files.readString(table, StandardCharsets.UTF_8));
    }

    private static List<String> namespacesOf(String text) {
        Optional<String> header = text.lines().findFirst();
        if (header.isEmpty()) {
            throw new IllegalArgumentException("映射表是空的：没有任何行，连表头都没有");
        }
        String[] cells = header.get().split("\t", -1);
        if (cells.length < 5 || !"tiny".equals(cells[0]) || !"2".equals(cells[1])) {
            throw new IllegalArgumentException("不是 tiny v2 表头（需为 tiny\\t2\\t0\\t<命名空间>…）: "
                    + header.get().replace('\t', '|'));
        }
        List<String> namespaces = new ArrayList<>();
        for (int index = 3; index < cells.length; index++) {
            namespaces.add(cells[index]);
        }
        return List.copyOf(namespaces);
    }

    /**
     * 方向判据：成员名表必须以 {@code srg} 起头（这样 refmap/字节里的 SRG 名才是键），
     * 拼写表必须以 {@code mojmap} 起头。方向错了名字会整批翻不到——而日志上看起来「表已装上」。
     */
    private static void requireDirection(List<String> namespaces, String sourceNamespace, String label) {
        if (namespaces.isEmpty() || !sourceNamespace.equals(namespaces.get(0))) {
            throw new IllegalStateException("映射表方向不对：" + label + " 的命名空间是 " + namespaces
                    + "，这张位置要的是源列 = " + sourceNamespace + "（表头形如 tiny\\t2\\t0\\t"
                    + sourceNamespace + "\\tintermediary）");
        }
    }
}
