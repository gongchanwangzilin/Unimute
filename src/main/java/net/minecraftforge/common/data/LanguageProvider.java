package net.minecraftforge.common.data;

import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

import com.google.gson.JsonObject;

import net.minecraft.class_1291;
import net.minecraft.class_1299;
import net.minecraft.class_1792;
import net.minecraft.class_1799;
import net.minecraft.class_1887;
import net.minecraft.class_2248;
import net.minecraft.class_2405;
import net.minecraft.class_7403;
import net.minecraft.class_7784;

/**
 * 数据生成期的语言文件产出器（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.common.data.LanguageProvider}）。
 *
 * <p>模组的 {@code GatherDataEvent} 里 new 一个子类、实现 {@link #addTranslations()}，Forge 的数据生成器
 * 会把翻译键与译文写成 {@code assets/<modid>/lang/<locale>.json}。本垫片保留上游的公开面与语义，
 * 一个成员都没少，也没有返回假值的成员。
 *
 * <p><b>谁读它</b>：模组自己的 provider 子类调 {@code addBlock/addItem/addEffect/...} 登记译文，
 * 我们的数据生成驱动调 {@link #method_10319(class_7403)} 让它落盘。因此这些成员在仓内没有直接调用点是正常的。
 *
 * <p><b>语义对齐点</b>（上游 47.4.28 原文，逐条照搬，不自行简化）：
 * <ul>
 *   <li>键用 {@link TreeMap}：上游就是 {@code new TreeMap<>()}，输出文件的键序必须稳定，否则每次生成都改文件；</li>
 *   <li>重复键抛 {@link IllegalStateException}，不是后者覆盖前者——上游用 {@code put} 的返回值判重复；</li>
 *   <li>{@code data} 为空时返回 {@code CompletableFuture.allOf()} 而**不写文件**，避免留下空 json；</li>
 *   <li>落盘走 {@code class_2405.method_10320}（上游 {@code DataProvider.saveStable}），由它负责哈希与缓存。</li>
 *   <li>输出目录用 {@code class_7784.method_45971}（上游 {@code PackOutput#getOutputFolder()}，取根输出目录）
 *       再接 {@code assets}，等价于上游的 {@code getOutputFolder(PackOutput.Target.RESOURCE_PACK)}：
 *       而 {@code RESOURCE_PACK} 的目标目录名就是 {@code assets}，所以改写这一处，**目录结果与上游逐字节相同**。
 *       <b>为什么不直接写上游那条路径</b>：编译类路径上排在最前的是加宽视图
 *       （{@code build.gradle:66-69}，{@code atViewJarFile} 先于 {@code libs/} 索引 jar），
 *       那份 `class_7784` 副本里没有嵌套类型 {@code class_7784$class_7490}，于是 CI 报
 *       {@code cannot find symbol: class class_7784$class_7490}——**不是 jar 里没有这个类**
 *       （{@code libs/} 那份里 `class_7784$class_7490.class` 是在的），是编译器看不到落到的那一份。
 *       加宽视图丢成员/丢嵌套类是独立缺陷，已登记在 `handoffs/patch-view-blockers.md` 第六节。</li>
 * </ul>
 *
 * <p><b>未实现</b>：无。上游该类的 6 个 {@code add(Supplier, String)} 便捷重载、6 个 {@code add(实体, String)}
 * 重载、{@code add(String, String)}、{@link #addTranslations()}、两处 {@code DataProvider} 实现全部在此。
 *
 * <p><b>未移植的上游注释</b>：上游源码里 {@code addBiome} 两个重载是被注释掉的代码，本类同样不提供。
 *
 * <p>继承判定：上游父类型 {@code class_2405}（{@code net.minecraft.data.DataProvider}）是**接口**、
 * 本类不继承任何原版类，所以不涉及 {@code final} 类或私有构造器的加宽问题。
 */
public abstract class LanguageProvider implements class_2405 {

    private final Map<String, String> data = new TreeMap<>();

    private final class_7784 output;

    private final String modid;

    private final String locale;

    public LanguageProvider(class_7784 output, String modid, String locale) {
        this.output = output;
        this.modid = modid;
        this.locale = locale;
    }

    protected abstract void addTranslations();

    @Override
    public CompletableFuture<?> method_10319(class_7403 cache) {
        addTranslations();

        if (data.isEmpty()) {
            return CompletableFuture.allOf();
        }

        Path directory = this.output
                .method_45971()
                .resolve("assets")
                .resolve(this.modid)
                .resolve("lang");
        return save(cache, directory.resolve(this.locale + ".json"));
    }

    @Override
    public String method_10321() {
        return "Languages: " + this.locale;
    }

    private CompletableFuture<?> save(class_7403 cache, Path target) {
        JsonObject json = new JsonObject();
        this.data.forEach(json::addProperty);
        return class_2405.method_10320(cache, json, target);
    }

    public void addBlock(Supplier<? extends class_2248> key, String name) {
        add(key.get(), name);
    }

    public void add(class_2248 key, String name) {
        add(key.method_9539(), name);
    }

    public void addItem(Supplier<? extends class_1792> key, String name) {
        add(key.get(), name);
    }

    public void add(class_1792 key, String name) {
        add(key.method_7876(), name);
    }

    public void addItemStack(Supplier<class_1799> key, String name) {
        add(key.get(), name);
    }

    public void add(class_1799 key, String name) {
        add(key.method_7922(), name);
    }

    public void addEnchantment(Supplier<? extends class_1887> key, String name) {
        add(key.get(), name);
    }

    public void add(class_1887 key, String name) {
        add(key.method_8184(), name);
    }

    public void addEffect(Supplier<? extends class_1291> key, String name) {
        add(key.get(), name);
    }

    public void add(class_1291 key, String name) {
        add(key.method_5567(), name);
    }

    public void addEntityType(Supplier<? extends class_1299<?>> key, String name) {
        add(key.get(), name);
    }

    public void add(class_1299<?> key, String name) {
        add(key.method_5882(), name);
    }

    public void add(String key, String value) {
        if (this.data.put(key, value) != null) {
            throw new IllegalStateException("Duplicate translation key " + key);
        }
    }
}
