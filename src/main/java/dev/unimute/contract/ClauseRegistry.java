package dev.unimute.contract;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 契约条款登记表，来源为仓库内 {@code contracts/clauses.json}。
 * 拒绝记录只能引用这里存在的条款，因此“引用契约条款”是可判定的，而不是一句口号。
 */
public final class ClauseRegistry {

    private static final String REGISTRY_PATH = "contracts/clauses.json";
    private static volatile ClauseRegistry instance;

    private final Map<String, Clause> byId;
    private final String registryVersion;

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
                    local = load(resolveRepositoryRoot().resolve(REGISTRY_PATH));
                    instance = local;
                }
            }
        }
        return local;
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
            return new ClauseRegistry(parsed.registryVersion(), parsed.clauses());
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

    /** 从工作目录向上查找仓库根（含 contracts/clauses.json 的目录）。 */
    public static Path resolveRepositoryRoot() {
        String configured = System.getProperty("unimute.repoRoot", "");
        if (!configured.isBlank()) {
            return Path.of(configured).toAbsolutePath().normalize();
        }
        Path dir = Path.of("").toAbsolutePath().normalize();
        while (dir != null) {
            if (Files.isRegularFile(dir.resolve(REGISTRY_PATH))) {
                return dir;
            }
            dir = dir.getParent();
        }
        throw new IllegalStateException("找不到仓库根目录（缺少 " + REGISTRY_PATH + "），请设置 -Dunimute.repoRoot");
    }

    private record RegistryFile(String registryVersion, List<Clause> clauses) {}
}
