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
 * 随仓映射表（{@code *.tiny}）的**唯一读取口**：先 classpath，文件系统只在显式开发开关下才用。
 *
 * <h2>为什么必须只有一条路</h2>
 *
 * <p>发行物里映射表在加载器 jar 的 {@value #MAPS_RESOURCE} 下，而开发树里它们在 {@code libs/maps/}。
 * 过去每个消费方各自从文件系统「从 CWD 往上找 6 层」，于是出现了一个很难发现的事实：
 * **表跟着发行物发出去了、产品路径却一次也没读过它**——脚本扫描把它报成 UNREAD。
 * 读不到表时成员名留在另一个命名空间，症状是运行期 {@code NoSuchFieldError}，报错指向模组。
 *
 * <p>所以这里把「从哪儿读」收成一处，顺序写死：
 *
 * <ol>
 *   <li>{@code -Dunimute.mapsJar=<jar>}：显式指定的表 jar（测试与对照用）；</li>
 *   <li>加载器自身的 code source，当它是一个 jar 时——**这就是发行物的真实形态**；</li>
 *   <li>{@code -Dunimute.mapsDir=<dir>}（或环境变量 {@code UNIMUTE_MAPS_DIR}）：显式开发开关；</li>
 *   <li>{@code -Dunimute.repoRoot=<root>}：构建/测试转发进来的仓库根，读 {@code <root>/libs/maps}；</li>
 *   <li>都没有 ⇒ {@link Resolution.Absent}，带码 {@value #ABSENT_CODE} 与查过的位置。</li>
 * </ol>
 *
 * <p>「查不到」与「没有表」不许混：{@link #find} 回一个带码的空值，调用方据此记缺口；
 * {@link #require} 给「这一步没有表就走不下去」的调用方用，直接抛带码异常。
 *
 * <p>每次成功解析都会把来源记进 {@link #source()}，供启动摘要打一行
 * {@code maps-source=classpath|filesystem|none}——「表从哪来」必须是可读的事实，不是读者去猜。
 */
public final class MappingTables {

    /** 加载器 jar 里随仓映射表的目录（jar 条目用 {@code /}，与平台无关）。 */
    public static final String MAPS_RESOURCE = "META-INF/unimute/maps/";

    /** 表取不到时的码：我方债（表是我们发行物的一部分）。 */
    public static final String ABSENT_CODE = "MAPPING_TABLE_ABSENT";

    /** 显式指定表 jar（开发/测试/对照）。 */
    static final String JAR_PROPERTY = "unimute.mapsJar";

    /** 显式指定表目录（开发开关）。 */
    static final String DIR_PROPERTY = "unimute.mapsDir";

    /** 显式指定表目录（环境变量形态）。 */
    static final String DIR_ENVIRONMENT = "UNIMUTE_MAPS_DIR";

    /** 构建系统转发的仓库根（{@code build.gradle} 的 test 任务会给）。 */
    static final String REPO_ROOT_PROPERTY = "unimute.repoRoot";

    private static final String SUFFIX = ".tiny";

    /** 最近一次成功解析的来源；{@code none} 表示这次启动一次也没读到表。 */
    private static volatile String lastSource = "none";

    private MappingTables() {
    }

    /** 一张表的内容与出处；{@code label} 只用于诊断（路径或 jar 条目名）。 */
    public record Found(String label, String text, String source) {}

    /** 取表的两态：命中（带出处）或缺失（带码 + 查过的位置）。 */
    public sealed interface Resolution {

        record Hit(Found found) implements Resolution {}

        record Absent(String code, String detail) implements Resolution {}
    }

    /** 「这一步没有表就走不下去」：带码、带查过的位置。 */
    public static final class MissingTableException extends IllegalStateException {

        private final String code;

        MissingTableException(String code, String detail) {
            super(code + ": " + detail);
            this.code = code;
        }

        public String code() {
            return code;
        }
    }

    /** 本次启动读到表的来源：{@code classpath} / {@code filesystem} / {@code none}。 */
    public static String source() {
        return lastSource;
    }

    /** 测试复位：来源与「上一次读到哪儿」都是进程内状态，两向用例必须各自从干净状态起跑。 */
    public static void resetForTest() {
        lastSource = "none";
    }

    /**
     * 取一张表：classpath 优先，文件系统只在显式开关下。
     *
     * @param prefix 内容寻址的文件名前缀，例如 {@code srg-intermediary-}
     */
    public static Resolution find(String prefix) throws IOException {
        List<Found> fromJars = new ArrayList<>();
        for (Path jar : jarSources()) {
            fromJars.addAll(readJar(jar, prefix));
        }
        requireUnique(fromJars, prefix);
        Optional<Found> jarHit = fromJars.stream().findFirst();
        if (jarHit.isPresent()) {
            lastSource = jarHit.get().source();
            return new Resolution.Hit(jarHit.get());
        }
        List<Found> fromDirectories = new ArrayList<>();
        for (Path directory : mapDirectories()) {
            fromDirectories.addAll(readDirectory(directory, prefix));
        }
        requireUnique(fromDirectories, prefix);
        Optional<Found> directoryHit = fromDirectories.stream().findFirst();
        if (directoryHit.isPresent()) {
            lastSource = directoryHit.get().source();
            return new Resolution.Hit(directoryHit.get());
        }
        return new Resolution.Absent(ABSENT_CODE,
                "没有 " + prefix + "*" + SUFFIX + "：查过 jar=" + jarSources()
                        + " 与目录=" + mapDirectories()
                        + "（classpath 是发行物的真实形态；文件系统只在 -D" + DIR_PROPERTY
                        + " / -D" + REPO_ROOT_PROPERTY + " 下才用）");
    }

    /** 同 {@link #find}，但取不到就抛带码异常：需要这张表才能继续的地方用它。 */
    public static Found require(String prefix) throws IOException {
        Resolution resolution = find(prefix);
        return resolution instanceof Resolution.Hit hit
                ? hit.found()
                : fail((Resolution.Absent) resolution);
    }

    private static Found fail(Resolution.Absent absent) {
        throw new MissingTableException(absent.code(), absent.detail());
    }

    /** 同前缀多份不猜：文件名按内容寻址，「最新那一份」在这个位置没有意义。 */
    private static void requireUnique(List<Found> found, String prefix) {
        List<String> distinct = found.stream().map(Found::label).distinct().toList();
        if (distinct.size() > 1) {
            throw new IllegalStateException("映射表不唯一：" + distinct + "（前缀 " + prefix
                    + "）—— 文件名按内容寻址，没有「最新那一份」，请只留一份");
        }
    }

    /** 表 jar：显式属性优先，其次是加载器自身的 code source（发行物形态）。 */
    private static List<Path> jarSources() {
        List<Path> jars = new ArrayList<>();
        String configured = System.getProperty(JAR_PROPERTY);
        if (configured != null && !configured.isBlank()) {
            jars.add(Path.of(configured));
        }
        codeSource().filter(Files::isRegularFile).ifPresent(jars::add);
        return jars.stream().distinct().toList();
    }

    /** 表目录：只在显式开关下才看文件系统。 */
    private static List<Path> mapDirectories() {
        List<Path> directories = new ArrayList<>();
        String configured = System.getProperty(DIR_PROPERTY);
        if (configured != null && !configured.isBlank()) {
            directories.add(Path.of(configured));
        }
        String environment = System.getenv(DIR_ENVIRONMENT);
        if (environment != null && !environment.isBlank()) {
            directories.add(Path.of(environment));
        }
        String repoRoot = System.getProperty(REPO_ROOT_PROPERTY);
        if (repoRoot != null && !repoRoot.isBlank()) {
            directories.add(Path.of(repoRoot).resolve(Path.of("libs", "maps")));
        }
        return directories.stream().filter(Files::isDirectory).toList();
    }

    private static List<Found> readDirectory(Path directory, String prefix) throws IOException {
        List<Path> matches = new ArrayList<>();
        try (java.util.stream.Stream<Path> listing = Files.list(directory)) {
            listing.filter(Files::isRegularFile)
                    .filter(candidate -> matches(candidate.getFileName().toString(), prefix))
                    .forEach(matches::add);
        }
        matches.sort(Comparator.comparing(Path::toString));
        List<Found> found = new ArrayList<>();
        for (Path match : matches) {
            found.add(new Found(match.toString(), Files.readString(match, StandardCharsets.UTF_8), "filesystem"));
        }
        return found;
    }

    private static List<Found> readJar(Path jar, String prefix) throws IOException {
        List<Found> found = new ArrayList<>();
        try (ZipFile zip = new ZipFile(jar.toFile(), StandardCharsets.UTF_8)) {
            List<String> names = new ArrayList<>();
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (entry.isDirectory() || !name.startsWith(MAPS_RESOURCE)) {
                    continue;
                }
                if (matches(name.substring(MAPS_RESOURCE.length()), prefix)) {
                    names.add(name);
                }
            }
            names.sort(Comparator.naturalOrder());
            for (String name : names) {
                try (InputStream stream = zip.getInputStream(zip.getEntry(name))) {
                    found.add(new Found(jar + "!" + name,
                            new String(stream.readAllBytes(), StandardCharsets.UTF_8), "classpath"));
                }
            }
        }
        return found;
    }

    private static boolean matches(String fileName, String prefix) {
        return fileName.startsWith(prefix) && fileName.endsWith(SUFFIX);
    }

    /**
     * 本类所在的代码来源；没有代码来源时为空（那是「没有 jar 可读」的值，不是缺陷）。
     *
     * <p>位置读不出来（URL 不是文件系统路径）时**不许**降级成「没有表」：升级器/自定义类加载器下
     * 这两种情况必须分得开，所以这里带证据抛出。
     */
    private static Optional<Path> codeSource() {
        return Optional.ofNullable(MappingTables.class.getProtectionDomain().getCodeSource())
                .flatMap(source -> pathOf(source.getLocation()));
    }

    private static Optional<Path> pathOf(java.net.URL location) {
        try {
            return Optional.of(Path.of(location.toURI()));
        } catch (URISyntaxException | IllegalArgumentException unusable) {
            throw new IllegalStateException("加载器自身的位置读不出来（" + location + "）：" + unusable
                    + "；随仓映射表在 " + MAPS_RESOURCE + " 下，位置说不清不等于没有表");
        }
    }
}
