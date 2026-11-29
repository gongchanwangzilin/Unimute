package dev.unimute.depend;

/**
 * 版本区间的一个端点：<b>有版本、无界、读不懂</b>三种身份。
 *
 * <p><b>为什么必须分成三种</b>：{@code [1.20,)} 的右侧空着是合法语义（上界不限），而 {@code [garbage]}
 * 是制品写坏了值。把两者折成同一个「解析不了」，前者会被当成制品缺陷拒掉——而它恰恰是 1.20.1 的
 * Forge 制品最常见的写法（geckolib / Placebo / architectury 都用它）。
 *
 * <p><b>为什么单独一个文件</b>：它要出现在 {@code switch} 的 case 标签里（{@code case Value v ->}），
 * 而仓库的 SC007 只能把「包名 + 声明文本」或「导入名」解析到类型；嵌在 {@link VersionRange}
 * 里面的 {@code Endpoint} 写出来是 {@code Endpoint.Value}，解析不到，等于让闸门对一个正确的穷尽 switch
 * 报错。放到同包的顶层类型后，标签文本 {@code VersionEndpoint.Value} 能被解析成全名，判据与实际一致。
 *
 * @param version 一个可比较的版本
 */
sealed interface VersionEndpoint
        permits VersionEndpoint.Value, VersionEndpoint.Unbounded, VersionEndpoint.Malformed {

    /** 端点是一个可比较的版本。 */
    record Value(VersionRange.Version version) implements VersionEndpoint {}

    /** 那一侧没写（{@code [1.20,)} 的上界、{@code (,1.21]} 的下界）或写成 {@code *}。 */
    record Unbounded() implements VersionEndpoint {}

    /** 端点写了但读不懂：不是点分数字版本号。 */
    record Malformed(String raw) implements VersionEndpoint {}
}
