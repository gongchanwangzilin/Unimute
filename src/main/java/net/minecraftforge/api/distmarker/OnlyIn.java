package net.minecraftforge.api.distmarker;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 侧别标注（对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.api.distmarker.OnlyIn}）。
 *
 * <p>上游语义：标在类、方法、字段上，{@code value} 是 {@link Dist}；它<b>只是声明</b>，
 * 是否生效由加载器在运行期决定（Forge 会在错误的侧别上把被标注的成员剔除）。
 *
 * <p>本垫片目前只提供类型与属性：我们的分支还没有「按侧别剔除成员」这一步，
 * 所以被标注的成员在两侧都会存在——这是<b>已知边界</b>，写在这里而不是让读的人猜。
 * 标注本身必须存在：模组字节的注解属性里带着它的描述符，缺它时读取注解的一方会拿到
 * {@code TypeNotPresentException}，而症状看起来像模组自己的注解写错了。
 *
 * <p>保留策略照上游：{@code RUNTIME}（模组与我们都要能读到）。
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD, ElementType.FIELD})
public @interface OnlyIn {

    /** 这个成员只在哪一侧有效。 */
    Dist value();
}
