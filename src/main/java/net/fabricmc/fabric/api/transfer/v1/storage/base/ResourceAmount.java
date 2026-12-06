package net.fabricmc.fabric.api.transfer.v1.storage.base;

/**
 * 上游 {@code fabric-transfer-api-v1}（Minecraft 1.20.1 的 {@code fabric-api 0.92.2} 里嵌套的
 * {@code fabric-transfer-api-v1-0.92.2.jar}）的 {@code ResourceAmount}：一个 {@code record}。
 *
 * <p><b>依据</b>：该 jar 的 {@code javap -p -s}——{@code final class ... extends java.lang.Record}，
 * 两个 {@code private final} 字段 {@code resource}、{@code amount}，规范的 {@code equals/hashCode/toString}
 * 与两个访问器 {@code resource()}、{@code amount()}。上游源码是
 * {@code public record ResourceAmount<T>(T resource, long amount)}，没有任何额外校验——照抄，
 * 不在这里补 null 判据：上游允许它承载 null 资源（「没有」也是一种取值），我们加了判据就会把
 * 一条上游合法路径变成异常。
 *
 * <p>实现情况：record 全部成员由语言生成，与上游一致；未实现成员：无。
 *
 * @param <T> 资源的类型
 */
public record ResourceAmount<T>(T resource, long amount) {
}
