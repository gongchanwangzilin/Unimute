package net.fabricmc.fabric.api.tag.convention.v1;

import net.minecraft.class_3611;
import net.minecraft.class_2378;
import net.minecraft.class_2960;
import net.minecraft.class_5321;
import net.minecraft.class_6862;
import net.minecraft.class_7924;

/**
 * 流体标签（对标 Fabric API 0.92.12 的 {@code net.fabricmc.fabric.api.tag.convention.v1.ConventionalFluidTags}）。
 *
 * <p><b>取值来源</b>：字段名与标签路径逐条从真实制品
 * {@code fabric-api-0.92.12+1.20.1.jar} 内 {@code META-INF/jars/fabric-convention-tags-v1-0.92.12.jar}
 * 的 {@code <clinit>} 抄出——每条都是 {@code ldc "<path>"} → {@code register(String)}
 * → {@code putstatic 字段}，机读得到。链式别名（{@code getstatic A; putstatic B}）
 * 也按同一条字节码读成 {@code B = A}，不靠记忆。
 *
 * <p><b>为什么必须是真值</b>：这些常量在模组的 {@code <clinit>} 里被读进字段、
 * 被 {@code ==} 比较、被当集合键。{@code null} 会让模组类初始化当场 NPE；
 * 每次 {@code new} 会让 {@code ==} 永假——两种都表现成「模组默默不生效」。
 *
 * <p><b>命名空间</b>：流体标签是 {@code c:} 命名空间（上游 {@code register} 里就是
 * {@code new Identifier("c", path)}）。注册表键取原版 {@code class_7924} 的静态字段（同一个对象）。
 */
public final class ConventionalFluidTags {

    private ConventionalFluidTags() {}

    /** {@code c:<path>} 的标签键；注册表键由调用方给（上游每个类各写一遍，收处一处）。 */
    private static <T> class_6862<T> register(class_5321<? extends class_2378<T>> registry, String path) {
        return class_6862.method_40092(registry, new class_2960("c", path));
    }

    public static final class_6862<class_3611> LAVA = register(class_7924.field_41270, "lava");

    public static final class_6862<class_3611> WATER = register(class_7924.field_41270, "water");

    public static final class_6862<class_3611> MILK = register(class_7924.field_41270, "milk");

    public static final class_6862<class_3611> HONEY = register(class_7924.field_41270, "honey");

}
