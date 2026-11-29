package dev.unimute.inject.upstream;

import dev.unimute.inject.InjectionEngine;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * conformance 矩阵的一行：一条上游形态 + 上游期望 + 我们仓里对应的判据位置。
 *
 * <p>矩阵的价值在「上游怎么做」与「我们怎么做」的差，所以一条记录必须能同时回答四件事：
 *
 * <ol>
 *   <li>{@link #shape()} / {@link #annotation()}：形态是什么（注解原文照抄，不自己发明写法）；</li>
 *   <li>{@link #upstream()}：上游的结局，以及 {@link #evidence()} 里 {@code 仓库路径:行} 的出处；</li>
 *   <li>{@link #fixture()}：能跑出我们结局的夹具（宿主字节 + Mixin 字节）；</li>
 *   <li>{@link #ourSite()}：我们仓里做出这个判定的位置（{@code 文件:行}），不写「大概」。 </li>
 * </ol>
 *
 * <p>「我们结局」这一栏不写在这里：它由 {@link ConformanceRunner} 真跑一遍得到，写死在这里就成了猜。
 */
record ConformanceCase(
        String id,
        String family,
        String shape,
        String annotation,
        Upstream upstream,
        Supplier<Fixture> fixture,
        String ourSite,
        String evidence) {

    ConformanceCase {
        if (id == null || id.isBlank() || family == null || shape == null || annotation == null
                || upstream == null || fixture == null || ourSite == null || evidence == null) {
            throw new IllegalArgumentException("矩阵行字段不许为空: " + id);
        }
    }

    /** 上游结局的种类：注入落地几处 / 硬失败 / 不报错。 */
    enum UpstreamKind {

        /** 上游把这几次匹配都注入，{@link Upstream#count()} 是上游会插入的回调数。 */
        APPLIED,

        /** 上游抛异常中止（{@code InjectionError}/{@code InvalidInjectionException}/{@code InvalidMixinException}）。 */
        FAIL,

        /** 上游不报错：零匹配也算通过（{@code require=0}、可选目标、{@code expect} 未开启调试）。 */
        PASS
    }

    /**
     * 上游期望。
     *
     * @param count 上游会插入的回调数（只对 {@link UpstreamKind#APPLIED} 有意义）
     * @param order 上游的注入次序（只对 priority 类用例有意义，形如 {@code "onLow,onHigh"}），否则 null
     * @param note  上游结局的一句话说明（含报错原文要点）
     */
    record Upstream(UpstreamKind kind, int count, String order, String note) {

        static Upstream applied(int count, String note) {
            return new Upstream(UpstreamKind.APPLIED, count, null, note);
        }

        static Upstream appliedInOrder(int count, String order, String note) {
            return new Upstream(UpstreamKind.APPLIED, count, order, note);
        }

        static Upstream fails(String note) {
            return new Upstream(UpstreamKind.FAIL, 0, null, note);
        }

        static Upstream passes(String note) {
            return new Upstream(UpstreamKind.PASS, 0, null, note);
        }
    }

    /** 偏差类别：矩阵的第三栏就是它，只有三档，不许扩。 */
    enum Delta {

        /** 做了且与上游一致。 */
        ALIGNED("对齐"),

        /** 做了但语义/结果不同（含我们比上游更宽、更严、或崩了）。 */
        DEVIATES("偏"),

        /** 上游做了，我们没做（能力缺口或拒绝）。 */
        MISSING("缺");

        private final String label;

        Delta(String label) {
            this.label = label;
        }

        String label() {
            return label;
        }
    }

    /** 注入点落下去之后，要数哪一个成员的调用次数。 */
    record Watch(String method, String descriptor, List<Handler> handlers) {

        record Handler(String name, String descriptor) {}

        static Watch of(String member, String handlerName, String handlerDescriptor) {
            int parenthesis = member.indexOf('(');
            return new Watch(member.substring(0, parenthesis), member.substring(parenthesis),
                    List.of(new Handler(handlerName, handlerDescriptor)));
        }

        static Watch of(String member, List<Handler> handlers) {
            int parenthesis = member.indexOf('(');
            return new Watch(member.substring(0, parenthesis), member.substring(parenthesis), List.copyOf(handlers));
        }
    }

    /** 一组夹具：宿主字节 + 参评的 Mixin 类 + 落地后要数的那条成员。 */
    record Fixture(Map<String, byte[]> hosts, List<InjectionEngine.MixinSource> mixins, Watch watch) {

        Fixture {
            hosts = Map.copyOf(hosts);
            mixins = List.copyOf(mixins);
        }

        static Fixture of(Map<String, byte[]> hosts, Watch watch, InjectionEngine.MixinSource... mixins) {
            return new Fixture(hosts, List.of(mixins), watch);
        }
    }
}
