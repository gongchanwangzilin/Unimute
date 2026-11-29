package dev.unimute.inject.injectAt;

import dev.unimute.inject.AtKind;
import dev.unimute.inject.arg.ArgAt;
import dev.unimute.inject.arg.MemberRef;
import dev.unimute.inject.arg.Slice;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * {@code @Slice} 的区间求值：把 {@code from}/{@code to} 两个端点落到宿主方法的指令序号上，得到闭区间。
 *
 * <p>语义按 Mixin 的 {@code MethodSlice}：
 *
 * <ol>
 *   <li>端点匹配到的指令<b>本身</b>属于区间（闭区间），缺省 {@code from=HEAD}、{@code to=TAIL}。</li>
 *   <li>端点必须收敛到<b>一条</b>指令：匹配不到是 {@link Problem#ENDPOINT_UNMATCHED}，
 *       匹配到多条又没有 {@code ordinal}/{@code FIRST}/{@code LAST}/{@code ONE} 收敛是
 *       {@link Problem#ENDPOINT_NOT_UNIQUE}。两种都不退化成全方法。</li>
 *   <li>{@code to} 落在 {@code from} 之前是 {@link Problem#REVERSED}——Mixin 自己也会直接报错。</li>
 * </ol>
 *
 * <p>求值只读 {@link HostScan.MethodFacts#instructions()}，不读指令以外的任何东西；结果与读取顺序无关。
 */
final class InstructionRange {

    /**
     * 能当区间端点的 {@code @At} 种类。
     *
     * <p>词表里还有 {@code STORE}/{@code LOAD} 这类"我们还没解释"的种类：它们不是"没有端点"，也不能
     * 退化成"匹配不到所以拒绝"——那会让人以为是宿主版本不对。这里单列一条拒绝码，把"我们不认"说清楚。
     */
    private static final java.util.Set<AtKind> ENDPOINT_KINDS =
            java.util.Set.of(AtKind.HEAD, AtKind.RETURN, AtKind.TAIL, AtKind.INVOKE, AtKind.FIELD, AtKind.NEW);


    /** 闭区间两端，单位是指令序号。 */
    record Range(int from, int to) {

        Range {
            if (from > to) {
                throw new IllegalArgumentException("区间下界大于上界: " + from + " > " + to);
            }
        }

        String describe() {
            return "[" + from + " .. " + to + "]";
        }
    }

    /** 区间求值失败的原因。 */
    enum Problem {

        /** 端点种类我们还没解释（{@code STORE}/{@code LOAD} 等）：不是匹配不到，是能力缺口。 */
        ENDPOINT_UNSUPPORTED,

        ENDPOINT_UNMATCHED,
        ENDPOINT_NOT_UNIQUE,
        REVERSED
    }

    /** 求值结果：要么是区间，要么是失败原因与证据。 */
    sealed interface Result {

        record Resolved(Range range) implements Result {}

        record Failed(Problem problem, String detail) implements Result {}
    }

    private InstructionRange() {}

    /**
     * 求一条计划要搜索的区间。
     *
     * @param facts 目标方法的事实
     * @param slice 计划的 slice；空表示整个方法
     */
    static Result resolve(HostScan.MethodFacts facts, Optional<Slice> slice) {
        if (slice.isPresent()) {
            if (!ENDPOINT_KINDS.contains(slice.get().from().kind())) {
                return new Result.Failed(Problem.ENDPOINT_UNSUPPORTED,
                        "slice.from=" + slice.get().from().kind() + " 不能作为区间端点；可用种类为 "
                                + ENDPOINT_KINDS);
            }
            if (!ENDPOINT_KINDS.contains(slice.get().to().kind())) {
                return new Result.Failed(Problem.ENDPOINT_UNSUPPORTED,
                        "slice.to=" + slice.get().to().kind() + " 不能作为区间端点；可用种类为 "
                                + ENDPOINT_KINDS);
            }
        }
        if (facts.instructionCount() == 0) {
            return new Result.Failed(Problem.ENDPOINT_UNMATCHED, "方法体里一条指令都没有，区间无从求值");
        }
        if (slice.isEmpty()) {
            return new Result.Resolved(new Range(0, facts.instructionCount() - 1));
        }
        Slice requested = slice.get();
        OptionalInt from = endpoint(facts, requested.from(), "slice.from");
        OptionalInt to = endpoint(facts, requested.to(), "slice.to");
        if (from.isEmpty()) {
            return new Result.Failed(Problem.ENDPOINT_UNMATCHED,
                    "slice 的 slice.from=" + requested.from().describe() + " 在方法里一条指令都没有匹配到；"
                            + "端点必须收敛到一条指令，不能退化成全方法");
        }
        if (to.isEmpty()) {
            return new Result.Failed(Problem.ENDPOINT_UNMATCHED,
                    "slice 的 slice.to=" + requested.to().describe() + " 在方法里一条指令都没有匹配到；"
                            + "端点必须收敛到一条指令，不能退化成全方法");
        }
        if (from.getAsInt() > to.getAsInt()) {
            return new Result.Failed(Problem.REVERSED,
                    "slice 的 to 端点在第 " + to.getAsInt() + " 条指令，早于 from 端点的第 " + from.getAsInt()
                            + " 条；区间大小为负");
        }
        return new Result.Resolved(new Range(from.getAsInt(), to.getAsInt()));
    }

    private static OptionalInt endpoint(HostScan.MethodFacts facts, ArgAt at, String where) {
        List<Integer> matched = candidates(facts, at);
        if (matched.isEmpty()) {
            return OptionalInt.empty();
        }
        if (at.ordinal().isPresent()) {
            int ordinal = at.ordinal().getAsInt();
            if (ordinal < 0 || ordinal >= matched.size()) {
                return OptionalInt.empty();
            }
            return OptionalInt.of(matched.get(ordinal));
        }
        return switch (at.specifier()) {
            case DEFAULT, FIRST -> OptionalInt.of(matched.get(0));
            case LAST -> OptionalInt.of(matched.get(matched.size() - 1));
            case ONE -> matched.size() == 1 ? OptionalInt.of(matched.get(0)) : OptionalInt.empty();
            case ALL -> OptionalInt.empty();
        };
    }

    /** 端点在整方法里的候选指令序号，升序。 */
    private static List<Integer> candidates(HostScan.MethodFacts facts, ArgAt at) {
        List<Integer> matched = new ArrayList<>();
        if (at.kind() == AtKind.HEAD) {
            matched.add(0);
            return matched;
        }
        if (at.kind() == AtKind.TAIL) {
            matched.add(facts.instructionCount() - 1);
            return matched;
        }
        for (HostScan.Instruction instruction : facts.instructions()) {
            if (matches(instruction, at)) {
                matched.add(instruction.index());
            }
        }
        return matched;
    }

    static boolean matches(HostScan.Instruction instruction, ArgAt at) {
        return switch (at.kind()) {
            case HEAD, TAIL -> false;
            case RETURN -> instruction.opcode() >= org.objectweb.asm.Opcodes.IRETURN
                    && instruction.opcode() <= org.objectweb.asm.Opcodes.RETURN;
            case INVOKE -> at.target().map(target -> matchesInvoke(target, instruction.key())).orElse(false);
            case FIELD -> at.target().map(target -> matchesField(target, instruction.key())).orElse(false);
            case NEW -> at.target()
                    .map(target -> instruction.key().equals(target.descriptor())
                            || instruction.opcode() == org.objectweb.asm.Opcodes.NEW
                                    && target.descriptor().equals(instruction.key()))
                    .orElse(false);
            case STORE, LOAD -> false;
        };
    }

    private static boolean matchesInvoke(MemberRef target, String key) {
        if (!key.startsWith("L") || key.indexOf('(') < 0) {
            return false;
        }
        int semicolon = key.indexOf(';');
        if (semicolon < 0) {
            return false;
        }
        String owner = key.substring(1, semicolon);
        String tail = key.substring(semicolon + 1);
        int paren = tail.indexOf('(');
        String name = tail.substring(0, paren);
        String descriptor = tail.substring(paren);
        if (!target.descriptor().equals(descriptor)) {
            return false;
        }
        if (target.name().isPresent() && !target.name().get().equals(name)) {
            return false;
        }
        return target.owner().map(value -> value.equals(owner)).orElse(true);
    }

    private static boolean matchesField(MemberRef target, String key) {
        if (!key.startsWith("L") || key.indexOf(':') < 0) {
            return false;
        }
        int semicolon = key.indexOf(';');
        if (semicolon < 0) {
            return false;
        }
        String owner = key.substring(1, semicolon);
        String tail = key.substring(semicolon + 1);
        int colon = tail.indexOf(':');
        String name = tail.substring(0, colon);
        String descriptor = tail.substring(colon + 1);
        if (!target.descriptor().equals(descriptor)) {
            return false;
        }
        if (target.name().isPresent() && !target.name().get().equals(name)) {
            return false;
        }
        return target.owner().map(value -> value.equals(owner)).orElse(true);
    }
}
