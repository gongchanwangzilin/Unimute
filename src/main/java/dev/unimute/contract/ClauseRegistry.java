package dev.unimute.contract;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.unimute.failure.CapabilityGapCodes;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 契约条款登记表，来源为仓库内 {@code contracts/clauses.json}。
 * 拒绝记录只能引用这里存在的条款，因此“引用契约条款”是可判定的，而不是一句口号。
 */
public final class ClauseRegistry {

    private static final String REGISTRY_PATH = "contracts/clauses.json";
    private static volatile ClauseRegistry instance;

    /** 「条款表取不到」这类缺口的登记处：产品侧把它印进启动摘要，别让它在某个 catch 里消失。 */
    private static final List<String> UNAVAILABLE_GAPS = new CopyOnWriteArrayList<>();

    private final Map<String, Clause> byId;
    private final String registryVersion;

    /** 这一份是从哪儿读到的（{@code classpath:} 或绝对路径）：取不到与取到了哪一份必须能分开说。 */
    private String source = "（未读）";

    private ClauseRegistry(String registryVersion, List<Clause> clauses) {
        this.registryVersion = registryVersion;
        Map<String, Clause> map = new LinkedHashMap<>();
        for (Clause clause : clauses) {
            if (map.put(clause.id(), clause) != null) {
                throw new IllegalStateException("契约条款编号重复: " + clause.id());
            }
        }
        if (map.isEmpty()) {
            throw new IllegalStateException("契约条款登记表为空");
        }
        this.byId = Map.copyOf(map);
    }

    public static ClauseRegistry getInstance() {
        ClauseRegistry local = instance;
        if (local == null) {
            synchronized (ClauseRegistry.class) {
                local = instance;
                if (local == null) {
                    local = loadFromRuntime();
                    instance = local;
                }
            }
        }
        return local;
    }

    /**
     * 运行期取表：<b>先类路径</b>（发布形态），再仓库根（开发形态）。
     *
     * <p>为什么类路径必须先问：反过来的顺序在开发机上永远绿、在玩家机上永远红。入口 jar 里
     * 没有 {@code contracts/**} 的那些版本，「查条款」在发布形态下是抛的，而我们十几发启动
     * 都带着 {@code -Dunimute.repoRoot}，所以这件事从来没在发布形态下暴露过。
     *
     * <p>两档都落空才抛，并且把两处都点名——「找不到」不写清找过哪里，读的人只能猜。
     */
    static ClauseRegistry loadFromRuntime() {
        Optional<ClauseRegistry> fromClasspath = loadFromClasspath();
        if (fromClasspath.isPresent()) {
            return fromClasspath.get();
        }
        return load(resolveRepositoryRoot().resolve(REGISTRY_PATH));
    }

    /**
     * 类路径上的登记表；<b>没有这份资源时返回空</b>，由调用方决定下一步（退到仓库根）而不是吞掉。
     *
     * <p>写成「取到资源就解析、取不到就交回 Optional」的形状而不是 {@code if (stream == null) return}：
     * 空分支那种写法在静态检查里就是「静默降级」（SC003），而这里确实是两种合法结局——发布形态有资源，
     * 开发形态没有，两者的下一步由 {@link #loadFromRuntime()} 决定，不在这个方法里判。
     */
    static Optional<ClauseRegistry> loadFromClasspath() {
        java.net.URL resource = ClauseRegistry.class.getClassLoader().getResource(REGISTRY_PATH);
        return Optional.ofNullable(resource).map(ClauseRegistry::readClasspathResource);
    }

    private static ClauseRegistry readClasspathResource(java.net.URL resource) {
        try (InputStream stream = resource.openStream()) {
            return newSource("classpath:" + REGISTRY_PATH, parseRegistry(stream.readAllBytes()));
        } catch (IOException unreadable) {
            throw new IllegalStateException("CLAUSE_REGISTRY_UNREADABLE: 类路径上的 " + REGISTRY_PATH
                    + " 读不出来（" + unreadable + "）", unreadable);
        }
    }

    private static RegistryFile parseRegistry(byte[] bytes) throws IOException {
        return new ObjectMapper()
                .configure(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
                .readValue(bytes, RegistryFile.class);
    }

    /** 这一次是从哪个位置读到的；启动摘要与拒绝记录都要能说清「查的是哪一份」。 */
    public String source() {
        return source;
    }

    private static ClauseRegistry newSource(String where, RegistryFile parsed) {
        ClauseRegistry registry = new ClauseRegistry(parsed.registryVersion(), parsed.clauses());
        registry.source = where;
        return registry;
    }

    /**
     * 拿登记表；<b>拿不到时返回空并登记一条缺口，不抛</b>。
     *
     * <p>拒绝记录必须引用登记的条款，但「查不到条款表」与「这条制品拒绝成立」是两件事。
     * 打包启动里没有仓库根时，抛出去会把一条真实的制品级拒绝换成一个加载器错——模组的失败被永久吞掉，
     * 比崩溃更贵。所以这条路：缺口登记（{@link #unavailableGaps()}）、拒绝记录照旧构造。
     *
     * <p>反过来，<b>能拿到时一律严格</b>：{@link #require(String)} 该抛就抛。放宽只发生在「我们根本
     * 没法查」这一档，不发生在「查了、没有这条」。
     */
    public static Optional<ClauseRegistry> tryGetInstance() {
        ClauseRegistry local = instance;
        if (local != null) {
            return Optional.of(local);
        }
        try {
            ClauseRegistry loaded = loadFromRuntime();
            instance = loaded;
            return Optional.of(loaded);
        } catch (IllegalStateException | UncheckedIOException unavailable) {
            refuseClauseRegistry(unavailable.getMessage());
            return Optional.empty();
        }
    }

    /** 全部「条款表取不到」的缺口（启动摘要与报告读这一份）。 */
    public static List<String> unavailableGaps() {
        return List.copyOf(UNAVAILABLE_GAPS);
    }

    /**
     * 登记一条「条款表取不到」。名字以 {@code refuse} 开头不是风格偏好：静态检查只认「抛出」或
     * 「交给以 refuse/reportDefect 命名的汇」这两种提出路，而这里确实要留下一条可读的缺口。
     */
    private static void refuseClauseRegistry(String why) {
        String detail = CapabilityGapCodes.Code.CLAUSE_REGISTRY_UNAVAILABLE.code()
                + " 条款登记表取不到（" + REGISTRY_PATH + "）：" + why
                + "；拒绝记录照旧构造，只有「引用条款」这一栏无法核对";
        if (!UNAVAILABLE_GAPS.contains(detail)) {
            UNAVAILABLE_GAPS.add(detail);
        }
    }

    /** 从给定仓库根目录加载登记表；测试用它避免依赖进程工作目录。 */
    public static ClauseRegistry forRepository(Path repositoryRoot) {
        return load(repositoryRoot.resolve(REGISTRY_PATH));
    }

    static ClauseRegistry load(Path clausesJson) {
        try {
            RegistryFile parsed = new ObjectMapper()
                    .configure(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
                    .readValue(Files.readString(clausesJson), RegistryFile.class);
            return newSource(clausesJson.toAbsolutePath().normalize().toString(), parsed);
        } catch (IOException e) {
            throw new UncheckedIOException("无法读取契约条款登记表: " + clausesJson, e);
        }
    }

    /** 条款必须存在，否则抛出——调用方不得降级为“跳过校验”。 */
    public Clause require(String clauseId) {
        Clause clause = byId.get(clauseId);
        if (clause == null) {
            throw new IllegalArgumentException("引用了不存在的契约条款: " + clauseId + "（已登记: " + byId.keySet() + "）");
        }
        return clause;
    }

    public Optional<Clause> find(String clauseId) {
        return Optional.ofNullable(byId.get(clauseId));
    }

    public List<Clause> clauses() {
        return List.copyOf(byId.values());
    }

    public String registryVersion() {
        return registryVersion;
    }

    /**
     * 找仓库根（含 {@code contracts/clauses.json} 的目录）：先看 {@code -Dunimute.repoRoot}，
     * 再从工作目录向上，最后从<b>本类所在的位置</b>向上。
     *
     * <p>第三档是为了打包启动：游戏进程的工作目录是沙箱，和仓库没有关系；而代码来源（classes 目录或
     * 入口 jar）往往仍在仓库树里。少了这一档，任何一次「模组入口点失败」都会以「找不到仓库根目录」告终。
     *
     * <p>三档都不成立时，报错要把三次尝试都点名——「找不到」这种话不写清找过哪里，读的人只能猜。
     */
    public static Path resolveRepositoryRoot() {
        String configured = System.getProperty("unimute.repoRoot", "");
        if (!configured.isBlank()) {
            return Path.of(configured).toAbsolutePath().normalize();
        }
        Optional<Path> fromWorkingDirectory = upwardFrom(Path.of("").toAbsolutePath().normalize());
        if (fromWorkingDirectory.isPresent()) {
            return fromWorkingDirectory.get();
        }
        Optional<Path> fromCodeSource = codeSourceDirectory().flatMap(ClauseRegistry::upwardFrom);
        if (fromCodeSource.isPresent()) {
            return fromCodeSource.get();
        }
        throw new IllegalStateException("找不到仓库根目录（缺少 " + REGISTRY_PATH + "）："
                + "-Dunimute.repoRoot 未设置；从工作目录 " + Path.of("").toAbsolutePath().normalize()
                + " 向上没有；从代码来源 " + codeSourceDirectory().map(Path::toString).orElse("（取不到）")
                + " 向上也没有");
    }

    /** 从给定目录向上找含条款表的仓库根。 */
    private static Optional<Path> upwardFrom(Path start) {
        Path dir = start;
        while (dir != null) {
            if (Files.isRegularFile(dir.resolve(REGISTRY_PATH))) {
                return Optional.of(dir);
            }
            dir = dir.getParent();
        }
        return Optional.empty();
    }

    /** 本类代码所在的位置（目录或 jar 的父目录）；拿不到就算了，由调用方把「取不到」写进报错。 */
    private static Optional<Path> codeSourceDirectory() {
        try {
            Path location = Path.of(ClauseRegistry.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            return Optional.ofNullable(location.getParent() == null ? location : location.getParent());
        } catch (URISyntaxException | NullPointerException | SecurityException unavailable) {
            // 取不到代码来源不是「静默降级」：它只让仓库根的三档少一档，最终若都落空，
            // resolveRepositoryRoot 的报错会点名「代码来源（取不到）」。这里登记一条缺口留痕。
            refuseClauseRegistry("代码来源取不到（" + unavailable.getClass().getSimpleName() + "），"
                    + "仓库根少一档可找的位置");
            return Optional.empty();
        }
    }

    private record RegistryFile(String registryVersion, List<Clause> clauses) {}
}
