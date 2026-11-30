package net.minecraftforge.client.model.generators;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import java.util.function.Function;
import net.minecraft.class_2405;
import net.minecraft.class_2960;
import net.minecraft.class_7403;
import net.minecraft.class_7784;
import net.minecraftforge.common.data.ExistingFileHelper;

/**
 * 模型提供器基类（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.client.model.generators.ModelProvider<T extends ModelBuilder<T>>}）。
 *
 * <p>上游 javap 原文：{@code public abstract class ModelProvider<T …> implements net.minecraft.data.DataProvider}，
 * 并且 {@code BlockModelProvider extends ModelProvider<BlockModelBuilder>}、
 * {@code ItemModelProvider extends ModelProvider<ItemModelBuilder>}。
 * **这两条继承关系必须照抄**：模组字节里 {@code withExistingParent}/{@code getBuilder} 的调用点
 * {@code invokevirtual} 的属主就是 {@code ModelProvider}——类型不存在或方法挂错层，运行期是
 * {@code NoClassDefFoundError} / {@code NoSuchMethodError}，而不是「少一个便利方法」。
 *
 * <p><b>实现范围</b>：把声明收进 {@link #generatedModels} 的那几个常用方法
 * （{@link #getBuilder(String)}、{@link #withExistingParent(String, class_2960)} 及其字符串重载、
 * {@link #modLoc}/{@link #mcLoc}）。**不写任何文件**——我们没有数据生成器的输出端。
 *
 * <p><b>{@code run} 为什么抛</b>：上游在数据生成时由它写出一整批 json；我们没有这条链路，
 * 返回一个已完成的 future 就是「假装写了」。按既定口径，未实现的成员宁可抛
 * {@link UnsupportedOperationException} 并带码，也不返回假值——抛出时读的人知道发生了什么，
 * 假值会让数据生成器安静地生成一堆空文件。
 */
public abstract class ModelProvider<T extends ModelBuilder<T>> implements class_2405 {

    /** 上游的 {@code BLOCK_FOLDER} / {@code ITEM_FOLDER}：模型的资源目录名，也是默认的 {@code folder}。 */
    public static final String BLOCK_FOLDER = "block";

    public static final String ITEM_FOLDER = "item";

    /**
     * 「这个成员我们没实现」的码：字面值只在 {@code dev.unimute.failure.HostCodes} 定义一次。
     *
     * <p>这里一度自己持有一份字面量（{@code DATAGEN_OUTPUT_UNSUPPORTED}），与码表的登记名分叉——报表按码聚合时
     * 那批抛出会被算成「未登记码」，一条真实的放弃凭空消失。垫片只留引用。
     */
    public static final String DATAGEN_UNSUPPORTED = dev.unimute.failure.HostCodes.DATAGEN_PROVIDERS_UNSUPPORTED;

    protected final class_7784 output;

    protected final String modid;

    protected final String folder;

    protected final Function<class_2960, T> factory;

    public final Map<class_2960, T> generatedModels = new LinkedHashMap<>();

    public final ExistingFileHelper existingFileHelper;

    protected ModelProvider(class_7784 output, String modid, String folder, Function<class_2960, T> factory,
            ExistingFileHelper existingFileHelper) {
        this.output = Objects.requireNonNull(output, "output");
        this.modid = Objects.requireNonNull(modid, "modid");
        this.folder = Objects.requireNonNull(folder, "folder");
        this.factory = Objects.requireNonNull(factory, "factory");
        this.existingFileHelper = Objects.requireNonNull(existingFileHelper, "existingFileHelper");
    }

    /** 上游的第二个构造器：工厂要拿 {@code ExistingFileHelper} 才能造构建器，这里折成第一个重载。 */
    protected ModelProvider(class_7784 output, String modid, String folder,
            BiFunction<class_2960, ExistingFileHelper, T> factory, ExistingFileHelper existingFileHelper) {
        this(output, modid, folder, location -> factory.apply(location, existingFileHelper), existingFileHelper);
    }

    /** 子类在这里声明自己生成的模型；本类不调用它（数据生成不是我们的链路）。 */
    protected abstract void registerModels();

    /** 一个尚未登记的新构建器，位置是 {@code <modid>:<folder>/<path>}。 */
    public T getBuilder(String path) {
        Objects.requireNonNull(path, "path");
        return factory.apply(modLoc(folder + "/" + path));
    }

    /** 本模组命名空间下的资源位置。 */
    public class_2960 modLoc(String name) {
        return new class_2960(modid + ":" + name);
    }

    /** 原版命名空间下的资源位置。 */
    public class_2960 mcLoc(String name) {
        return new class_2960("minecraft:" + name);
    }

    /** 引用已有父模型的构建器，父模型按位置给。 */
    public T withExistingParent(String name, class_2960 parent) {
        Objects.requireNonNull(parent, "parent");
        T builder = getBuilder(name);
        builder.parent(parent);
        generatedModels.put(builder.getLocation(), builder);
        return builder;
    }

    /** 引用已有父模型的构建器，父模型按字符串给（上游把 {@code minecraft:block/cube_all} 这类直接写）。 */
    public T withExistingParent(String name, String parent) {
        Objects.requireNonNull(parent, "parent");
        return withExistingParent(name, new class_2960(parent));
    }

    /** 六个面同一张纹理的模型（上游 {@code ModelProvider#cubeAll}：父模型 {@code minecraft:block/cube_all}）。 */
    public T cubeAll(String name, class_2960 texture) {
        Objects.requireNonNull(texture, "texture");
        T builder = withExistingParent(name, new class_2960("minecraft:block/cube_all"));
        builder.texture("all", texture);
        return builder;
    }

    /** 单张纹理的模型，纹理挂在模组自己的 {@code block/<name>} 上（上游 {@code singleTexture} 的常用重载）。 */
    public T singleTexture(String name, class_2960 parent, class_2960 texture) {
        return singleTexture(name, parent, "all", texture);
    }

    /** 单张纹理的模型，槽位由调用方给（上游同名重载）。 */
    public T singleTexture(String name, class_2960 parent, String slot, class_2960 texture) {
        Objects.requireNonNull(slot, "slot");
        Objects.requireNonNull(texture, "texture");
        T builder = withExistingParent(name, parent);
        builder.texture(slot, texture);
        return builder;
    }

    /**
     * 数据生成的入口：上游在这里把整批 json 写出去。
     *
     * @throws UnsupportedOperationException 我们没有数据生成的输出端（{@link #DATAGEN_UNSUPPORTED}）
     */
    @Override
    public CompletableFuture<?> method_10319(class_7403 cache) {
        throw new UnsupportedOperationException(DATAGEN_UNSUPPORTED + ": " + method_10321()
                + " 不写文件——本加载器没有数据生成的输出端；这条调用不该被走到（数据生成不在启动链路上）");
    }

    /** 数据生成器报表里用的名字：模组 + 目录，与上游同一套来源，不另造一份。 */
    @Override
    public String method_10321() {
        return modid + " model provider (" + folder + ")";
    }
}
