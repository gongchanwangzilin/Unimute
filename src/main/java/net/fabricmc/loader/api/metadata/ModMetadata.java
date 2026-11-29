package net.fabricmc.loader.api.metadata;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import net.fabricmc.loader.api.Version;

/**
 * 上游 {@code fabric-loader 0.20.1} 的 {@code ModMetadata} 面（类型由我们提供）。
 *
 * <p>逐条实现情况由宿主实现类决定（清单见 {@code dev.unimute.host.FabricModIndex}）：能答的只有
 * id / name / version / environment / type / contact / license / icon。其余（依赖、作者、描述、自定义值、
 * provides）我们还没接到元数据面，实现类**抛 {@link UnsupportedOperationException}**。
 *
 * <p>为什么抛而不是返回空集合：空集合的含义是「这个模组没有依赖/没有作者」，那是把一次未承载
 * 说成一次事实——模组按它分支，玩家看到的却是少功能且日志无声。
 */
public interface ModMetadata {

    String getType();

    String getId();

    Collection<String> getProvides();

    Version getVersion();

    ModEnvironment getEnvironment();

    Collection<ModDependency> getDependencies();

    default Collection<ModDependency> getDepends() {
        return filter(ModDependency.Kind.DEPENDS);
    }

    default Collection<ModDependency> getRecommends() {
        return filter(ModDependency.Kind.RECOMMENDS);
    }

    default Collection<ModDependency> getSuggests() {
        return filter(ModDependency.Kind.SUGGESTS);
    }

    default Collection<ModDependency> getConflicts() {
        return filter(ModDependency.Kind.CONFLICTS);
    }

    default Collection<ModDependency> getBreaks() {
        return filter(ModDependency.Kind.BREAKS);
    }

    String getName();

    String getDescription();

    Collection<Person> getAuthors();

    Collection<Person> getContributors();

    ContactInformation getContact();

    Collection<String> getLicense();

    Optional<String> getIconPath(int size);

    boolean containsCustomValue(String key);

    CustomValue getCustomValue(String key);

    Map<String, CustomValue> getCustomValues();

    boolean containsCustomElement(String key);

    private Collection<ModDependency> filter(ModDependency.Kind kind) {
        return getDependencies().stream().filter(dependency -> dependency.getKind() == kind).toList();
    }
}
