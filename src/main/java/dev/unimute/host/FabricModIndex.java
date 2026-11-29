package dev.unimute.host;

import dev.unimute.ir.UmIr;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.SemanticVersion;
import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.api.VersionParsingException;
import net.fabricmc.loader.api.metadata.ContactInformation;
import net.fabricmc.loader.api.metadata.CustomValue;
import net.fabricmc.loader.api.metadata.ModEnvironment;
import net.fabricmc.loader.api.metadata.ModMetadata;
import net.fabricmc.loader.api.metadata.ModOrigin;

/**
 * 上游加载器身份查询的**唯一数据源**：{@code net.fabricmc.loader.api.FabricLoader} 这一族垫片只从这里取答案。
 *
 * <p>为什么要有这一层：模组按「装没装某个模组」分支（{@code isModLoaded("fabric-api")} 是最常见的一条），
 * 而这个答案只有宿主知道——它是我们把 UMIR 交给运行期时的那张表。垫片自己攒一份就成了第二个判据，
 * 两份一旦不一致，玩家看到的是「模组说没装、我们却加载了它」。
 *
 * <p>承载范围：只有我们真的有的东西（id、版本、名称、制品路径、环境、侧别）。**没有的东西抛
 * {@link UnsupportedOperationException}**，不返回空集合——空集合的含义是「这个模组没有依赖」，
 * 那会直接把一次未承载说成一次事实。
 */
public final class FabricModIndex {

    private static final Object LOCK = new Object();

    /** 本次运行装载的模组；{@code null} 表示还没装配（没跑过加载期绑定）。 */
    private static Map<String, ModContainer> current;

    /** 启动目录：{@code FabricLoader.getGameDir()} 与配置目录都由它派生，只记这一份。 */
    private static Path gameDir;

    /** 模组之间共享的取放表（{@code ObjectShare}）：进程级、本次加载有效。 */
    private static final java.util.concurrent.ConcurrentHashMap<String, Object> SHARED =
            new java.util.concurrent.ConcurrentHashMap<>();

    private FabricModIndex() {
    }

    /**
     * 装配本次运行的模组表。
     *
     * <p>由加载期绑定调用（命令行路径与游戏内路径同一处），因此 {@code FabricLoader} 的答案与
     * 注册摘要行里的模组集合是同一批，不另算。
     */
    public static void install(List<UmIr.Mod> mods, Map<String, Path> jarsByFileName, Path runningGameDir) {
        Map<String, ModContainer> containers = new LinkedHashMap<>();
        for (UmIr.Mod mod : mods) {
            containers.put(mod.mod().id(), new Container(mod,
                    ArtifactSources.outerPath(jarsByFileName, mod.artifact().fileName()).orElse(null)));
        }
        synchronized (LOCK) {
            current = Map.copyOf(containers);
            gameDir = runningGameDir;
        }
    }

    /**
     * 启动目录：加载期绑定记下的那一个。
     *
     * <p>没有记录时抛——编一个默认目录等于把模组的配置写到别的地方去，那比拒绝更糟。
     */
    public static Path gameDir() {
        synchronized (LOCK) {
            if (gameDir == null) {
                throw new IllegalStateException("宿主还没有记录启动目录：FabricLoader 在加载期绑定之前被调用了");
            }
            return gameDir;
        }
    }

    /** 模组间共享表的唯一实例：{@code FabricLoader.getObjectShare()} 与它读的是同一张。 */
    public static net.fabricmc.loader.api.ObjectShare objectShare() {
        return new SharedObjectShare();
    }

    /** 本次运行的模组表；没装配过时为空（调用方按 {@link Optional} 处理，不当成「零个模组」）。 */
    public static Optional<Collection<ModContainer>> containers() {
        synchronized (LOCK) {
            return current == null ? Optional.empty() : Optional.of(current.values());
        }
    }

    public static Optional<ModContainer> container(String modId) {
        synchronized (LOCK) {
            return current == null ? Optional.empty() : Optional.ofNullable(current.get(modId));
        }
    }

    /** 本次运行结束：清掉静态表，下一次加载从干净状态开始。 */
    public static void reset() {
        synchronized (LOCK) {
            current = null;
            gameDir = null;
            SHARED.clear();
        }
    }

    /** 共享表的实现：put 返回旧值（上游语义），缺键返回 null。 */
    private static final class SharedObjectShare implements net.fabricmc.loader.api.ObjectShare {

        @Override
        public Object get(String key) {
            return SHARED.get(key);
        }

        @Override
        public void whenAvailable(String key, java.util.function.BiConsumer<String, Object> consumer) {
            throw new UnsupportedOperationException(
                    "「等某个共享值出现」还没有承载（key=" + key + "）：我们只在值已在时直接给");
        }

        @Override
        public Object put(String key, Object value) {
            return SHARED.put(key, value);
        }

        @Override
        public Object putIfAbsent(String key, Object value) {
            return SHARED.putIfAbsent(key, value);
        }

        @Override
        public Object remove(String key) {
            return SHARED.remove(key);
        }
    }

    /**
     * 版本串解析：{@code Version.parse} 与 {@code SemanticVersion.parse} 的唯一实现。
     *
     * <p>只认「数字段 + 可选预发布 + 可选构建」：解析不了抛 {@link VersionParsingException}，
     * 不返回一个近似值——模组会拿它做版本门槛判断。
     */
    public static SemanticVersion parseVersion(String text) throws VersionParsingException {
        return SemanticVersionValue.parse(text);
    }

    /** 一个模组的上游视图：元数据 + 制品路径。 */
    private static final class Container implements ModContainer {

        private final UmIr.Mod mod;
        private final Path jar;
        private final Metadata metadata;

        Container(UmIr.Mod mod, Path jar) {
            this.mod = mod;
            this.jar = jar;
            this.metadata = new Metadata(mod);
        }

        @Override
        public ModMetadata getMetadata() {
            return metadata;
        }

        @Override
        public List<Path> getRootPaths() {
            return jar == null ? List.of() : List.of(jar);
        }

        @Override
        public ModOrigin getOrigin() {
            return new Origin(jar);
        }

        @Override
        public Optional<ModContainer> getContainingMod() {
            return Optional.empty();
        }

        @Override
        public Collection<ModContainer> getContainedMods() {
            return List.of();
        }

        @Override
        public Path getRootPath() {
            return jar;
        }

        @Override
        public Path getPath(String file) {
            throw new UnsupportedOperationException(
                    "制品的嵌套路径解析还没有承载（模组 " + mod.mod().id() + " 请求了 " + file + "）");
        }
    }

    /** 元数据：只答我们真的有的字段，其余抛。 */
    private static final class Metadata implements ModMetadata {

        private final UmIr.Mod mod;

        Metadata(UmIr.Mod mod) {
            this.mod = mod;
        }

        @Override
        public String getType() {
            return "fabric";
        }

        @Override
        public String getId() {
            return mod.mod().id();
        }

        @Override
        public Collection<String> getProvides() {
            throw new UnsupportedOperationException("provides 声明还没有承载: " + mod.mod().id());
        }

        @Override
        public Version getVersion() {
            try {
                return SemanticVersionValue.parse(mod.mod().version());
            } catch (VersionParsingException unparsable) {
                throw new IllegalStateException(
                        "制品版本不是可解析的版本串: " + mod.mod().id() + " version=" + mod.mod().version(),
                        unparsable);
            }
        }

        @Override
        public ModEnvironment getEnvironment() {
            return switch (mod.side()) {
                case CLIENT -> ModEnvironment.CLIENT;
                case SERVER -> ModEnvironment.SERVER;
                case BOTH -> ModEnvironment.UNIVERSAL;
            };
        }

        @Override
        public Collection<net.fabricmc.loader.api.metadata.ModDependency> getDependencies() {
            throw new UnsupportedOperationException("依赖声明还没有接到元数据面: " + mod.mod().id());
        }

        @Override
        public String getName() {
            return mod.mod().name();
        }

        @Override
        public String getDescription() {
            throw new UnsupportedOperationException("描述还没有接到元数据面: " + mod.mod().id());
        }

        @Override
        public Collection<net.fabricmc.loader.api.metadata.Person> getAuthors() {
            throw new UnsupportedOperationException("作者还没有接到元数据面: " + mod.mod().id());
        }

        @Override
        public Collection<net.fabricmc.loader.api.metadata.Person> getContributors() {
            throw new UnsupportedOperationException("贡献者还没有接到元数据面: " + mod.mod().id());
        }

        @Override
        public ContactInformation getContact() {
            return ContactInformation.EMPTY;
        }

        @Override
        public Collection<String> getLicense() {
            return List.of();
        }

        @Override
        public Optional<String> getIconPath(int size) {
            return Optional.empty();
        }

        @Override
        public boolean containsCustomValue(String key) {
            return false;
        }

        @Override
        public CustomValue getCustomValue(String key) {
            throw new UnsupportedOperationException("自定义值还没有接到元数据面: " + mod.mod().id() + " key=" + key);
        }

        @Override
        public Map<String, CustomValue> getCustomValues() {
            throw new UnsupportedOperationException("自定义值还没有接到元数据面: " + mod.mod().id());
        }

        @Override
        public boolean containsCustomElement(String key) {
            return false;
        }
    }

    /** 制品来源：本次只有「从某个 jar 直接读」这一种（嵌套制品还没有承载）。 */
    private record Origin(Path jar) implements ModOrigin {

        @Override
        public Kind getKind() {
            return Kind.PATH;
        }

        @Override
        public List<Path> getPaths() {
            return jar == null ? List.of() : List.of(jar);
        }

        @Override
        public String getParentModId() {
            throw new UnsupportedOperationException("嵌套制品还没有承载，来源没有父模组");
        }

        @Override
        public String getParentSubLocation() {
            throw new UnsupportedOperationException("嵌套制品还没有承载，来源没有父位置");
        }
    }

    /** 语义版本：数字段 + 可选 {@code -预发布} + 可选 {@code +构建}。 */
    private record SemanticVersionValue(String friendly, List<Integer> components, Optional<String> prerelease,
            Optional<String> build) implements SemanticVersion {

        static SemanticVersionValue parse(String text) throws VersionParsingException {
            Objects.requireNonNull(text, "version");
            String trimmed = text.trim();
            if (trimmed.isEmpty()) {
                throw new VersionParsingException("版本串为空");
            }
            String core = trimmed;
            Optional<String> build = Optional.empty();
            int plus = core.indexOf('+');
            if (plus >= 0) {
                build = Optional.of(core.substring(plus + 1));
                core = core.substring(0, plus);
            }
            Optional<String> prerelease = Optional.empty();
            int dash = core.indexOf('-');
            if (dash >= 0) {
                prerelease = Optional.of(core.substring(dash + 1));
                core = core.substring(0, dash);
            }
            List<Integer> components = new ArrayList<>();
            for (String part : core.split("\\.", -1)) {
                if (part.isEmpty()) {
                    throw new VersionParsingException("版本串里有空段: " + trimmed);
                }
                if ("x".equalsIgnoreCase(part) || "*".equals(part)) {
                    components.add(SemanticVersion.COMPONENT_WILDCARD);
                    continue;
                }
                try {
                    components.add(Integer.parseInt(part));
                } catch (NumberFormatException notNumber) {
                    throw new VersionParsingException("版本段不是数字: " + part + " (整串 " + trimmed + ")",
                            notNumber);
                }
            }
            return new SemanticVersionValue(trimmed, List.copyOf(components), prerelease, build);
        }

        @Override
        public String getFriendlyString() {
            return friendly;
        }

        @Override
        public int getVersionComponentCount() {
            return components.size();
        }

        @Override
        public int getVersionComponent(int position) {
            if (position < 0 || position >= components.size()) {
                throw new IndexOutOfBoundsException("版本段越界: " + position + " (段数 " + components.size() + ")");
            }
            return components.get(position);
        }

        @Override
        public Optional<String> getPrereleaseKey() {
            return prerelease;
        }

        @Override
        public Optional<String> getBuildKey() {
            return build;
        }

        @Override
        public boolean hasWildcard() {
            return components.stream().anyMatch(c -> c == SemanticVersion.COMPONENT_WILDCARD);
        }

        @Override
        public int compareTo(Version other) {
            if (!(other instanceof SemanticVersionValue theirs)) {
                return friendly.compareTo(other.getFriendlyString());
            }
            int shared = Math.min(components.size(), theirs.components.size());
            for (int i = 0; i < shared; i++) {
                int comparison = Integer.compare(components.get(i), theirs.components.get(i));
                if (comparison != 0) {
                    return comparison;
                }
            }
            if (components.size() != theirs.components.size()) {
                return Integer.compare(components.size(), theirs.components.size());
            }
            boolean mine = prerelease.isPresent();
            boolean yours = theirs.prerelease.isPresent();
            if (mine != yours) {
                // 上游口径：没有预发布键的那个更新（1.0.0 > 1.0.0-beta）。
                return mine ? -1 : 1;
            }
            return prerelease.orElse("").compareTo(theirs.prerelease.orElse(""));
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof SemanticVersionValue theirs && friendly.equals(theirs.friendly);
        }

        @Override
        public int hashCode() {
            return friendly.hashCode();
        }

        @Override
        public String toString() {
            return friendly;
        }
    }
}
