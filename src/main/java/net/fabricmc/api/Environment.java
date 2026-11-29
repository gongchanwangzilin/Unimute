package net.fabricmc.api;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 侧别声明注解（上游 fabric-loader 的 {@code net.fabricmc.api.Environment}）。
 *
 * <p><b>上游 0.20.1 {@code javap -v} 原文</b>：{@code @Retention(CLASS)}，
 * {@code @Target({TYPE, METHOD, FIELD, CONSTRUCTOR, PACKAGE})}，唯一成员 {@code EnvType value()}。
 * 保留策略是 {@code CLASS} 而不是 {@code RUNTIME}——fabric-loader 在**装载期**按它剥离另一侧的类与方法，
 * 运行期读不到；我们做同样的事（按侧别跳过），所以这里也必须是 {@code CLASS}。
 *
 * <p>此前这个类型是运行期用 ASM 生成的，且保留策略写成 {@code RUNTIME}、{@code @Target} 只写了 {@code TYPE}。
 * 两者都不对：{@code RUNTIME} 会让模组在运行期读到上游读不到的注解，而少写的 target 会让
 * 「打在方法上的 {@code @Environment}」在反射与校验里被判成位置非法。
 *
 * <p><b>已实现</b>：注解本体与元注解。<b>未实现</b>：无（上游这个注解没有别的成员）。
 */
@Retention(RetentionPolicy.CLASS)
@Target({
    ElementType.TYPE,
    ElementType.METHOD,
    ElementType.FIELD,
    ElementType.CONSTRUCTOR,
    ElementType.PACKAGE
})
public @interface Environment {

    /** 这个元素属于哪一侧。 */
    EnvType value();
}
