package dev.unimute.inject.arg;

import java.util.OptionalInt;

/**
 * 计数判据的<b>唯一实现</b>：{@code require} 是下界、{@code allow} 是上界、{@code expect} 是「恰好这么多处」。
 *
 * <p>注入点族（{@code InjectionEngine}）、实参族（{@link ArgPointResolver}）与实参族的落地闸都必须从这里取判定。
 * 今天这一处漂过一次：解析期与落地期各算一份，{@code expect = 0} 在一处被当成「许可」、在另一处被当成「至多 0 处」，
 * 同一个声明、同一份输入得到相反结论，结局取决于哪一份后跑。判据只许有一份。
 *
 * <p><b>语义表</b>（每条都能在注解上写出来，所以两种「没有要求」必须分开）：
 *
 * <table>
 *   <caption>三个元素各自的含义</caption>
 *   <tr><th>取值</th><th>含义</th><th>会不会因匹配数失败</th></tr>
 *   <tr><td>{@code require} 写了 N</td><td>至少 N 处</td><td>不足 N 失败</td></tr>
 *   <tr><td>{@code expect < 0}</td><td>没写（上游缺省 -1）</td><td>永不</td></tr>
 *   <tr><td>{@code expect == 0}</td><td>恰好 0 处，即「此处不该有匹配」</td><td>匹配到任何一处都失败</td></tr>
 *   <tr><td>{@code expect > 0}</td><td>恰好 N 处（精确相等，不是下界）</td><td>不等于 N 失败</td></tr>
 *   <tr><td>{@code allow} 写了 N</td><td>至多 N 处</td><td>超过 N 失败</td></tr>
 *   <tr><td>三者都没写</td><td>用配置的 {@code defaultRequire}</td><td>下游按配置判</td></tr>
 * </table>
 *
 * <p>{@code expect = 0} 是<b>真实取值</b>而不是「没写」：上游注解的缺省值是 {@code -1}，
 * 所以作者写 {@code 0} 就是在要求「这条注入一处都不许匹配」。把 0 读成「随便」，等于把玩家的明确要求扔了。
 */
public final class CountRequirement {

    private CountRequirement() {}

    /**
     * 返回 {@code [下界, 上界]}，上界为 {@code -1} 表示不限。
     *
     * @param defaultRequire 配置级下界；调用方不知道配置时传 0（上游缺省，含义是「没有计数要求」）
     */
    public static int[] bounds(
            OptionalInt require, OptionalInt expect, OptionalInt allow, int defaultRequire) {
        int least;
        if (require.isPresent()) {
            least = require.getAsInt();
        } else if (!expect.isEmpty() && expect.getAsInt() >= 0) {
            // expect 是一次精确断言，下界就是它本身；expect < 0 是「没写」，让位给配置级下界。
            least = expect.getAsInt();
        } else {
            least = defaultRequire;
        }
        int most;
        if (!allow.isEmpty() && allow.getAsInt() >= 0) {
            most = allow.getAsInt();
        } else if (require.isEmpty() && !expect.isEmpty() && expect.getAsInt() >= 0) {
            most = expect.getAsInt();
        } else {
            most = -1;
        }
        return new int[] {least, most};
    }
}
