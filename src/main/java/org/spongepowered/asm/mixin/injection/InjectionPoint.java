package org.spongepowered.asm.mixin.injection;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.List;
import org.objectweb.asm.tree.AnnotationNode;

/**
 * 机械移植自 Mixin 0.8.5 的 {@code org.spongepowered.asm.mixin.injection.InjectionPoint} 声明面：
 * 一种「注入点种类」（{@code HEAD}、{@code INVOKE}、{@code FIELD}…）的基类，模组可以注册自己的。
 *
 * <p>语料 23 个制品引用它，其中 19 个制品调用无参构造器（自定义注入点），3 个调用
 * {@code register(Class, String)} 登记自己的码。
 *
 * <p><b>已实现</b>：无参构造器与 {@link #getSlice()}／{@link #getId()} 的取值（只是字段承载）；
 * 嵌套 {@link AtCode} 注解（上游的「注入点码」标记，成员与保留期逐字一致）。
 * <b>未实现、调用即抛</b>：带上下文的两参/三参构造器与静态 {@code register}——
 * 注入点的匹配语义在 {@code dev.unimute.inject/**}，登记表也在那边，垫片里再造一份会分叉。
 */
public abstract class InjectionPoint {

    /** 上游: 注入点的码命名空间。 */
    private final String slice;

    /** 上游: 注入点 id。 */
    private final String id;

    protected InjectionPoint() {
        this("", Specifier.DEFAULT, "");
    }

    /**
     * Mixin <b>0.8.7</b> 的形制：`javap -p -s` 原文
     * {@code public InjectionPoint(java.lang.String, org.spongepowered.asm.mixin.injection.InjectionPoint$Specifier, java.lang.String)}
     * （同一份里还有四参与五参重载）。
     *
     * <p>0.8.5 的对应形制是 {@code (String, InjectionPoint$Selector, String)}，两者**必须都在**：
     * 0.8.7 编的模组按 {@code Specifier} 链接（语料里真有），0.8.5 编的按 {@code Selector} 链接。
     * 只答一个，另一版编出来的自定义注入点会在运行期 {@code NoSuchMethodError}——所以这一条在
     * {@code handoffs/shim-surface-gaps.tsv} 里登记为 {@code intentional-dual}（上游有两个形制、我们都答），
     * 不是「多写的成员」。
     */
    protected InjectionPoint(String slice, Specifier specifier, String id) {
        this.slice = slice;
        this.id = id;
    }

    /** 上游: 注册自定义注入点。未实现：见类注释。 */
    public static void register(Class<? extends InjectionPoint> pointClass, String code) {
        throw new UnsupportedOperationException("unimute 垫片未实现 InjectionPoint.register(Class, String)："
                + "注入点登记表与匹配语义属注入引擎（dev.unimute.inject/**）");
    }

    /** 上游: 注册自定义注入点（带注解句柄的重载）。未实现：见类注释。 */
    public static void register(Class<? extends InjectionPoint> pointClass, String code, AnnotationNode annotation) {
        throw new UnsupportedOperationException("unimute 垫片未实现 InjectionPoint.register(Class, String, AnnotationNode)："
                + "注入点登记表与匹配语义属注入引擎（dev.unimute.inject/**）");
    }

    /** 上游: 这条注入点所属的切片 id。 */
    public String getSlice() {
        return this.slice;
    }

    /** 上游: 注入点 id。 */
    public String getId() {
        return this.id;
    }

    /** 上游: 注入点种类（旧版 API 的判据；模组仍按它分支）。 */
    public enum Specifier {

        ALL,

        FIRST,

        LAST,

        ONE,

        DEFAULT
    }

    /**
     * 机械移植自 Mixin 0.8.5 的 {@code InjectionPoint.AtCode}：打在自定义注入点类上的「码」标记。
     *
     * <p>上游成员：{@code namespace()}（缺省用所属配置的命名空间）、{@code value()}（注入点码）。
     * 保留期上游是 {@code RUNTIME}——注入器在运行期按它登记，写成 CLASS 就注册不上。
     */
    @Retention(RetentionPolicy.RUNTIME)
    public @interface AtCode {

        /** 上游: 码的命名空间（空表示沿用所属配置的）。 */
        String namespace() default "";

        /** 上游: 注入点码。 */
        String value();
    }

    /** 上游: 解析 {@code @At} 得到选择器；未实现（见类注释）。 */
    public static InjectionPoint parse(InjectionPointDataHolder data) {
        throw new UnsupportedOperationException("unimute 垫片未实现 InjectionPoint.parse："
                + "选择器解析属注入引擎（dev.unimute.inject/**）");
    }

    /** 解析入参的占位类型（上游这里收 {@code InjectionPointData}，见 {@code parse} 的未实现说明）。 */
    public interface InjectionPointDataHolder {

        /** 目标选择器原文。 */
        String getTarget();

        /** 要解析出的注入点种类列表。 */
        List<String> getAtCodes();
    }
}
