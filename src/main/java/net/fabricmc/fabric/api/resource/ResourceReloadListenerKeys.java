package net.fabricmc.fabric.api.resource;

import net.minecraft.class_2960;

/**
 * 上游 {@code fabric-resource-loader-v0 0.92.2}（Minecraft 1.20.1）的 {@code ResourceReloadListenerKeys}。
 *
 * <h2>对齐情况</h2>
 *
 * <p>十个 {@code public static final class_2960} 常量加一个私有构造器，逐字取自
 * {@code javap -p -s}；每个常量的<b>值</b>取自该类静态初始化字节码里的 {@code ldc} 字面量
 * （{@code minecraft:sounds} … {@code minecraft:loot_tables}），不是按名字猜的。
 * 字段声明顺序与上游一致。
 *
 * <h2>行为</h2>
 *
 * <p>这些是原版自带的重新加载监听器的身份，供模组在 {@code getFabricDependencies()} 里指名
 * 「我必须在原版的某一项之后执行」。值是常量标识，不可变；我们不在这里做任何注册或校验。
 *
 * <h2>与上游的差异</h2>
 *
 * <ul>
 *   <li>无。</li>
 * </ul>
 */
public final class ResourceReloadListenerKeys {

    public static final class_2960 SOUNDS = new class_2960("minecraft:sounds");
    public static final class_2960 FONTS = new class_2960("minecraft:fonts");
    public static final class_2960 MODELS = new class_2960("minecraft:models");
    public static final class_2960 LANGUAGES = new class_2960("minecraft:languages");
    public static final class_2960 TEXTURES = new class_2960("minecraft:textures");
    public static final class_2960 TAGS = new class_2960("minecraft:tags");
    public static final class_2960 RECIPES = new class_2960("minecraft:recipes");
    public static final class_2960 ADVANCEMENTS = new class_2960("minecraft:advancements");
    public static final class_2960 FUNCTIONS = new class_2960("minecraft:functions");
    public static final class_2960 LOOT_TABLES = new class_2960("minecraft:loot_tables");

    private ResourceReloadListenerKeys() {
    }
}
