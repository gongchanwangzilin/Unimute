package net.minecraftforge.common.data;

import java.io.File;
import java.io.FileNotFoundException;
import java.nio.file.Path;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import net.minecraft.class_2960;
import net.minecraft.class_3264;
import net.minecraft.class_3298;
import net.minecraft.class_3300;

/**
 * 数据生成期「这个资源存在吗」的查询器（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.common.data.ExistingFileHelper}）。
 *
 * <p>模组在 {@code GatherDataEvent} 里拿到它、传给 provider，供 provider 在引用别的模组资源时做一致性检查。
 *
 * <p><b>谁读它</b>：provider 的 {@code exists(...)} 决定它是否把一个引用写成
 * {@code {"model": "<ns>:block/foo"}} 还是标记缺失；{@code trackGenerated(...)} 是「我承诺会生成这个文件」的
 * 登记，后写的 provider 查前一个 provider 的产物靠它。所以 {@code exists} 的两条来源（已登记 + 资源包里有）
 * 必须都查，只查一条会把「同一次 datagen 里先写后读」判成缺资源。
 *
 * <p><b>构造器两条</b>：
 * <ul>
 *   <li>宿主面 {@link #ExistingFileHelper(class_3300, class_3300, boolean)}：直接拿两个
 *       {@code ResourceManager}。这一条是本仓自己的接线口，负责 datagen 的装配方用它。</li>
 *   <li>上游面 {@code (Collection<Path>, Set<String>, boolean, String, File)}：**保留签名、明确拒绝**。
 *       它要把路径拼成原版包（{@code class_3245 MultiPackResourceManager}、{@code class_3250 FilePackResources}、
 *       {@code class_3284 ServerPacksSource}、客户端侧的 {@code class_3256 ClientPackSource}），
 *       这四个类我们的宿主索引里没有——不是「用不到」，是**没进索引**。抛
 *       {@link UnsupportedOperationException} 而不是造一个空资源管理器：空管理器会让 {@code exists} 恒假，
 *       模组把自己写对的数据判成缺资源，比直接说「我们做不到」更坏。</li>
 * </ul>
 *
 * <p><b>关于 {@code RESOURCE_PACK}</b>：它不是本类的成员。上游那一串引用是
 * {@code PackOutput.Target.RESOURCE_PACK}（原版 {@code net.minecraft.data.PackOutput$Target}，intermediary
 * {@code net.minecraft.class_7784.class_7490}），对我们的树来说是**原版类**，运行时由宿主加载器提供，
 * 不需要垫片，也不许在这里再造一个同名常量——两处各写一份就是下一个「同名不等于同一个」。
 */
public final class ExistingFileHelper {

    /**
     * 一类资源在包里的位置规则：包类型 + 目录前缀 + 后缀。
     *
     * <p>上游用它把 {@code (namespace, path)} 拼成 {@code assets/<ns>/<prefix>/<path><suffix>} 这种形态。
     */
    public interface IResourceType {

        /** 这份资源属于资源包（{@code class_3264.field_14190}）还是数据包（{@code field_14188}）。 */
        net.minecraft.class_3264 getPackType();

        /** 文件后缀（例如 {@code .json}、{@code .png}）。 */
        String getSuffix();

        /** 目录前缀（例如 {@code models/}、{@code textures/}）。 */
        String getPrefix();
    }

    /** 上游 {@code ResourceType}：把「包类型 + 后缀 + 前缀」三件事装成一个不可变值。 */
    public static class ResourceType implements IResourceType {

        final net.minecraft.class_3264 packType;

        final String suffix;

        final String prefix;

        public ResourceType(net.minecraft.class_3264 type, String suffix, String prefix) {
            this.packType = Objects.requireNonNull(type, "type");
            this.suffix = Objects.requireNonNull(suffix, "suffix");
            this.prefix = Objects.requireNonNull(prefix, "prefix");
        }

        @Override
        public net.minecraft.class_3264 getPackType() {
            return packType;
        }

        @Override
        public String getSuffix() {
            return suffix;
        }

        @Override
        public String getPrefix() {
            return prefix;
        }
    }

    private final class_3300 clientResources;

    private final class_3300 serverData;

    private final boolean enable;

    /** 已登记「稍后会生成」的资源，按包类型分桶。上游用 Guava 的 {@code HashMultimap}，语义相同。 */
    private final Map<class_3264, Set<class_2960>> generated =
            new EnumMap<>(class_3264.class);

    /**
     * 宿主面构造器：两个包管理器由装配方给。
     *
     * @param clientResources 资源包（{@code CLIENT_RESOURCES}）侧的管理器
     * @param serverData 数据包（{@code SERVER_DATA}）侧的管理器
     * @param enable {@code false} 时 {@link #exists(class_2960, class_3264)} 恒真（上游的「关掉校验」语义）
     */
    public ExistingFileHelper(class_3300 clientResources, class_3300 serverData, boolean enable) {
        this.clientResources = Objects.requireNonNull(clientResources, "clientResources");
        this.serverData = Objects.requireNonNull(serverData, "serverData");
        this.enable = enable;
        for (class_3264 packType : class_3264.values()) {
            generated.put(packType, new HashSet<>());
        }
    }

    /**
     * 上游构造器签名，我们**做不到**的那一条。
     *
     * <p>它需要把 {@code existingPacks} 的每个路径变成 {@code PackResources}（目录侧 {@code class_3255}
     * 有、压缩包侧 {@code class_3250} 没有），再把所有包塞进 {@code class_3245 MultiPackResourceManager}——
     * 后者与 {@code class_3284 ServerPacksSource}、{@code class_3256 ClientPackSource} 都不在宿主索引里。
     *
     * @throws UnsupportedOperationException 恒定抛出，消息里写明缺哪几个类
     */
    public ExistingFileHelper(Collection<Path> existingPacks, Set<String> existingMods, boolean enable,
            String assetIndex, File assetsDir) {
        throw new UnsupportedOperationException(
                "ExistingFileHelper(packs, mods, enable, assetIndex, assetsDir) 需要原版包装配："
                        + "class_3245(MultiPackResourceManager) / class_3250(FilePackResources) / "
                        + "class_3284(ServerPacksSource) / class_3256(ClientPackSource) 都不在宿主索引里；"
                        + "装配方请改用 ExistingFileHelper(ResourceManager, ResourceManager, boolean)。"
                        + " requests=" + Objects.requireNonNull(existingPacks, "existingPacks").size()
                        + " mods=" + Objects.requireNonNull(existingMods, "existingMods").size()
                        + " assetIndex=" + assetIndex
                        + " assetsDir=" + (assetsDir == null ? "<null>" : assetsDir.getAbsolutePath()));
    }

    private class_3300 getManager(class_3264 packType) {
        return packType == class_3264.field_14190 ? clientResources : serverData;
    }

    /**
     * 由基位置拼出带前后缀的新位置。
     *
     * <p>命名空间与路径都从 {@code toString()} 里拆，而不是调 {@code getNamespace()}/{@code getPath()} 被映射后的名字：
     * {@code toString()} 不依赖任何被映射的访问器名，在 official / intermediary / yarn 三种视图下都成立。
     * {@code toString()} 对 {@code minecraft} 命名空间会省略前缀，所以拆的时候要把缺省命名空间补回
     * ——否则 {@code minecraft:block/stone} 会被当成命名空间 {@code block}。
     */
    private class_2960 getLocation(class_2960 base, String suffix, String prefix) {
        String text = base.toString();
        int colon = text.indexOf(':');
        String namespace = colon < 0 ? "minecraft" : text.substring(0, colon);
        String path = colon < 0 ? text : text.substring(colon + 1);
        return new class_2960(namespace, prefix + "/" + path + suffix);
    }

    /**
     * 资源存不存在：先看本次 datagen 已经登记过的产物，再看资源包。
     *
     * <p>两条都要查——只查资源包会把「同一次 datagen 里先写后读」判成缺资源。
     *
     * @param loc 完整位置，例如 {@code "minecraft:textures/block/stone.png"}
     * @param packType 查哪个包
     */
    public boolean exists(class_2960 loc, class_3264 packType) {
        if (!enable) {
            return true;
        }
        return generated.get(packType).contains(loc)
                || getManager(packType).method_14486(loc).isPresent();
    }

    /**
     * {@link #exists(class_2960, class_3264)} 的便捷重载：用 {@link IResourceType} 拼前缀与后缀。
     *
     * @param loc 基础位置，例如 {@code "minecraft:block/stone"}
     */
    public boolean exists(class_2960 loc, IResourceType type) {
        return exists(getLocation(loc, type.getSuffix(), type.getPrefix()), type.getPackType());
    }

    /**
     * {@link #exists(class_2960, class_3264)} 的便捷重载：前后缀直接给。
     *
     * @param pathSuffix 追加在路径之后的串，例如 {@code ".json"}
     * @param pathPrefix 加在路径之前、带斜杠的目录，例如 {@code "models"}
     */
    public boolean exists(class_2960 loc, class_3264 packType, String pathSuffix, String pathPrefix) {
        return exists(getLocation(loc, pathSuffix, pathPrefix), packType);
    }

    /**
     * 登记「稍后会生成这个文件」。
     *
     * <p>provider 应在构建筑器时就调用，而不是在 {@code run} 里：后跑的 provider 依赖前一个的产物时，
     * 那条依赖在本次 datagen 结束前根本不在磁盘上，只有这条登记能让 {@code exists} 回答真。
     */
    public void trackGenerated(class_2960 loc, IResourceType type) {
        this.generated.get(type.getPackType()).add(getLocation(loc, type.getSuffix(), type.getPrefix()));
    }

    /** {@link #trackGenerated(class_2960, IResourceType)} 的便捷重载：前后缀直接给。 */
    public void trackGenerated(class_2960 loc, class_3264 packType, String pathSuffix, String pathPrefix) {
        this.generated.get(packType).add(getLocation(loc, pathSuffix, pathPrefix));
    }

    /**
     * 取一份资源，取不到抛 {@link FileNotFoundException}（上游 {@code @VisibleForTesting}）。
     *
     * @throws FileNotFoundException 资源在任何已知包里都不存在
     */
    public class_3298 getResource(class_2960 loc, class_3264 packType, String pathSuffix, String pathPrefix)
            throws FileNotFoundException {
        return getResource(getLocation(loc, pathSuffix, pathPrefix), packType);
    }

    /**
     * 取一份资源，取不到抛 {@link FileNotFoundException}（上游 {@code @VisibleForTesting}）。
     *
     * @throws FileNotFoundException 资源在任何已知包里都不存在
     */
    public class_3298 getResource(class_2960 loc, class_3264 packType) throws FileNotFoundException {
        return getManager(packType).getResourceOrThrow(loc);
    }

    /** 取同名资源在所有包里的那一叠（上层包在前），上游用来做覆盖关系的检查。 */
    public List<class_3298> getResourceStack(class_2960 loc, class_3264 packType) {
        return getManager(packType).method_14489(loc);
    }

    /** 校验是否开着。关着时 {@code exists} 恒真，datagen 不因缺资源失败。 */
    public boolean isEnabled() {
        return enable;
    }
}
