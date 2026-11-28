package dev.unimute.host;

import java.util.List;
import java.util.Optional;

/**
 * trace 比对器：只做两件事——序列相等、快照相等；不等时给出**第一处分歧**的定位
 * （哪个部分 + 第几条 + 双方的值）。
 *
 * <p>为什么只做两件事：接真实 Minecraft 之后，失败形态是「起来了但功能不工作」，没有离散码可判。
 * 判据必须是「同输入必有同 trace」与「trace 不同则指出在哪一处分叉」——这两件事在最小内核上成立后，
 * 换成真实的阶段/事件/注册表内容时比对器不需要改（CLS-021）。
 *
 * <p>比较顺序固定：traceVersion → inputs → phases → events → refusals → registry → ticks。同一处输入差异往往会在后面多个部分留下痕迹，
 * 只报最靠前的一处，避免用一堆下游噪声掩盖根因。
 */
public final class TraceDiffer {

    /** 缺少一侧条目时的占位；两端都存在的条目直接给出原值。 */
    public static final String ABSENT = "<缺失>";

    /** 一处分歧：部分名、条目序号（0 起）、期望值、实际值。 */
    public record Divergence(String section, int index, String expected, String actual) {

        public String describe() {
            return "第一处分歧：部分 " + section + " 第 " + (index + 1) + " 条；期望 " + expected + "，实际 " + actual;
        }
    }

    private TraceDiffer() {}

    /** 逐字节相同（规范化文本相等）。 */
    public static boolean identical(LoadTrace expected, LoadTrace actual) {
        return expected.canonicalJson().equals(actual.canonicalJson());
    }

    /** 第一处分歧；两份 trace 完全相同时返回空。 */
    public static Optional<Divergence> firstDivergence(LoadTrace expected, LoadTrace actual) {
        if (!expected.traceVersion().equals(actual.traceVersion())) {
            return Optional.of(new Divergence(
                    "traceVersion", 0, expected.traceVersion(), actual.traceVersion()));
        }
        Optional<Divergence> inputs = firstListDivergence(
                "inputs",
                expected.inputs().stream().map(LoadTrace.TraceInputs::render).toList(),
                actual.inputs().stream().map(LoadTrace.TraceInputs::render).toList());
        if (inputs.isPresent()) {
            return inputs;
        }
        Optional<Divergence> phases = firstListDivergence("phases", expected.phases(), actual.phases());
        if (phases.isPresent()) {
            return phases;
        }
        Optional<Divergence> events = firstListDivergence(
                "events",
                expected.events().stream().map(LoadTrace.TraceEvent::render).toList(),
                actual.events().stream().map(LoadTrace.TraceEvent::render).toList());
        if (events.isPresent()) {
            return events;
        }
        Optional<Divergence> refusals = firstListDivergence(
                "refusals",
                expected.refusals().stream().map(LoadTrace.RefusalEntry::render).toList(),
                actual.refusals().stream().map(LoadTrace.RefusalEntry::render).toList());
        if (refusals.isPresent()) {
            return refusals;
        }
        Optional<Divergence> registry = firstListDivergence(
                "registry",
                expected.registry().stream().map(LoadTrace.RegistryEntry::render).toList(),
                actual.registry().stream().map(LoadTrace.RegistryEntry::render).toList());
        if (registry.isPresent()) {
            return registry;
        }
        return firstListDivergence(
                "ticks",
                expected.ticks().stream().map(LoadTrace.TickDigest::render).toList(),
                actual.ticks().stream().map(LoadTrace.TickDigest::render).toList());
    }

    private static Optional<Divergence> firstListDivergence(
            String section, List<String> expected, List<String> actual) {
        int common = Math.min(expected.size(), actual.size());
        for (int index = 0; index < common; index++) {
            String left = expected.get(index);
            String right = actual.get(index);
            if (!left.equals(right)) {
                return Optional.of(new Divergence(section, index, left, right));
            }
        }
        if (expected.size() == actual.size()) {
            return Optional.empty();
        }
        return Optional.of(new Divergence(
                section,
                common,
                common < expected.size() ? expected.get(common) : ABSENT,
                common < actual.size() ? actual.get(common) : ABSENT));
    }
}
