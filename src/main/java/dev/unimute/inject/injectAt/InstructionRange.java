package dev.unimute.inject.injectAt;

import dev.unimute.inject.AtKind;
import dev.unimute.inject.arg.ArgAt;
import dev.unimute.inject.arg.MemberRef;
import dev.unimute.inject.arg.Slice;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.TreeMap;

/**
 * {@code @Slice} 的区间求值：把 {@code from}/{@code to} 两个端点落到宿主方法的指令序号上，得到闭区间。
 *
 * <p>语义按 Mixin 的 {@code MethodSlice}：
 *
 * <ol>
 *   <li>端点匹配到的指令<b>本身</b>属于区间（闭区间），缺省 {@code from=HEAD}、{@code to=TAIL}。</li>
 *   <li>端点必须收敛到<b>一条</b>指令：匹配不到是 {@link Problem#ENDPOINT_UNMATCHED}。
 *       匹配到多条时按上游 {@code Selector} 收敛：缺省（{@link ArgAt.Specifier#DEFAULT}）与
 *       {@code FIRST} 取<b>第一条</b>，{@code LAST} 取最后一条；{@code ONE} 与 {@code ALL}
 *       是模组明确要求「唯一/全部」，多条命中就是 {@link Problem#ENDPOINT_NOT_UNIQUE}，不猜。
 *       取第一条这条路**必须记下选了哪条**（见 {@link Range#selection()}），否则玩家少的那段区间无从追溯。</li>
 *   <li>{@code to} 落在 {@code from} 之前是 {@link Problem#REVERSED}——Mixin 自己也会直接报错。</li>
 * </ol>
 *
 * <p>求值只读 {@link HostScan.MethodFacts#instructions()}，不读指令以外的任何东西；结果与读取顺序无关。
 *
 * <p>可见性说明：本类是 {@code inject} 包里<b>唯一</b>的 slice 端点求值实现，{@link dev.unimute.inject.injectAt.InjectTransform}（{@code @Inject} 族）与
 * {@link dev.unimute.inject.redirect.RedirectTransform}（{@code @Redirect}，支持 slice 后从中取搜索窗口）共同消费它。
 * 放开到 {@code public} 是为了让两边共用同一份端点判据——不是为某个注解族另开的入口；新增消费方时请沿用 {#resolve}，不要自写端点匹配。
 */
public final class InstructionRange {



    /**
     * 闭区间两端，单位是指令序号。
     *
     * @param selection 端点有多条候选时我们做了什么选择的可读说明；没有选择时为空串。
     *                  区间边界只能是一条指令，所以这里必然要选；选了就必须说出来——静默选一条与静默少注入
     *                  是同一种毛病：玩家看不到、日志里也没有。
     */
    public record Range(int from, int to, String selection) {

        public Range {
            if (from > to) {
                throw new IllegalArgumentException("区间下界大于上界: " + from + " > " + to);
            }
            selection = selection == null ? "" : selection;
        }

        Range(int from, int to) {
            this(from, to, "");
        }

        String describe() {
            return "[" + from + " .. " + to + "]";
        }
    }

    /** 区间求值失败的原因。 */
    public enum Problem {

        /** 端点种类我们还没解释（{@code STORE}/{@code LOAD} 等）：不是匹配不到，是能力缺口。 */
        ENDPOINT_UNSUPPORTED,

        ENDPOINT_UNMATCHED,
        ENDPOINT_NOT_UNIQUE,
        REVERSED
    }

    /** 求值结果：要么是区间，要么是失败原因与证据。 */
    public sealed interface Result {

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
    public static Result resolve(HostScan.MethodFacts facts, Optional<Slice> slice) {
        if (slice.isPresent() && slice.get().hasUnrecognized()) {
            return new Result.Failed(Problem.ENDPOINT_UNSUPPORTED, slice.get().describeUnrecognized());
        }
        if (facts.instructionCount() == 0) {
            return new Result.Failed(Problem.ENDPOINT_UNMATCHED, "方法体里一条指令都没有，区间无从求值");
        }
        if (slice.isEmpty()) {
            return new Result.Resolved(new Range(0, facts.instructionCount() - 1));
        }
        Slice requested = slice.get();
        EndpointChoice from = endpoint(facts, requested.from());
        if (from instanceof EndpointChoice.Unmatched) {
            return new Result.Failed(Problem.ENDPOINT_UNMATCHED,
                    "slice 的 slice.from=" + requested.from().describe() + " 在方法里一条指令都没有匹配到；"
                            + "端点必须收敛到一条指令，不能退化成全方法");
        }
        if (from instanceof EndpointChoice.NotUnique notUnique) {
            return new Result.Failed(Problem.ENDPOINT_NOT_UNIQUE,
                    "slice 的 slice.from=" + requested.from().describe() + " 匹配到 "
                            + notUnique.candidates().size() + " 条指令而没有收敛：" + describeCandidates(notUnique)
                            + "；不知道是哪一段就不注入，避免把注入悄悄写进错误的一段");
        }
        EndpointChoice to = endpoint(facts, requested.to());
        if (to instanceof EndpointChoice.Unmatched) {
            return new Result.Failed(Problem.ENDPOINT_UNMATCHED,
                    "slice 的 slice.to=" + requested.to().describe() + " 在方法里一条指令都没有匹配到；"
                            + "端点必须收敛到一条指令，不能退化成全方法");
        }
        if (to instanceof EndpointChoice.NotUnique notUnique) {
            return new Result.Failed(Problem.ENDPOINT_NOT_UNIQUE,
                    "slice 的 slice.to=" + requested.to().describe() + " 匹配到 "
                            + notUnique.candidates().size() + " 条指令而没有收敛：" + describeCandidates(notUnique)
                            + "；不知道是哪一段就不注入，避免把注入悄悄写进错误的一段");
        }
        int fromIndex = ((EndpointChoice.Chosen) from).index();
        int toIndex = ((EndpointChoice.Chosen) to).index();
        String selection = selectionNote(facts, requested, fromIndex, toIndex);
        if (fromIndex > toIndex) {
            return new Result.Failed(Problem.REVERSED,
                    "slice 的 to 端点在第 " + toIndex + " 条指令，早于 from 端点的第 " + fromIndex
                            + " 条；区间大小为负");
        }
        return new Result.Resolved(new Range(fromIndex, toIndex, selection));
    }

    /** 端点有多条候选时，写清"匹配到几条、用了第几条（序号 + 操作码 + 描述）"；只有一条时为空。 */
    private static String selectionNote(HostScan.MethodFacts facts, Slice requested, int fromIndex, int toIndex) {
        StringBuilder note = new StringBuilder();
        appendEndpointNote(note, facts, "slice.from", requested.from(), fromIndex);
        appendEndpointNote(note, facts, "slice.to", requested.to(), toIndex);
        return note.toString();
    }

    private static void appendEndpointNote(
            StringBuilder note, HostScan.MethodFacts facts, String label, ArgAt at, int chosen) {
        List<Integer> matched = candidates(facts, at);
        if (matched.size() <= 1) {
            return;
        }
        if (note.length() > 0) {
            note.append("；");
        }
        note.append(label).append('=').append(at.describe()).append(" 匹配到 ").append(matched.size())
                .append(" 条，选用第 ").append(matched.indexOf(chosen)).append(" 条（序号 ").append(chosen);
        for (HostScan.Instruction instruction : facts.instructions()) {
            if (instruction.index() == chosen) {
                note.append("，操作码 ").append(instruction.opcode()).append(' ').append(instruction.key());
            }
        }
        note.append('）');
    }

    /** 候选指令的证据文本：序号 + 操作码 + 那条指令的描述。 */
    private static String describeCandidates(EndpointChoice.NotUnique notUnique) {
        StringBuilder text = new StringBuilder();
        for (int index : notUnique.candidates()) {
            if (text.length() > 0) {
                text.append("，");
            }
            text.append('[').append(index).append("] 操作码 ").append(notUnique.opcodes().get(index))
                    .append(' ').append(notUnique.keys().get(index));
        }
        return text.toString();
    }

    /**
     * 端点的三种去向：收敛到一条、一条都没有、匹配到多条却没收敛。
     *
     * <p>"匹配不到"与"匹配到多条"必须分开：前者是目标不存在（宿主里没有这条指令），后者是我们不知道该选哪一段。
     * 把后者当成前者会让台账写出错误的理由，把后者当成"随便挑一条"会把注入写进错误的一段。
     */
    private sealed interface EndpointChoice {

        record Chosen(int index) implements EndpointChoice {}

        record Unmatched() implements EndpointChoice {}

        record NotUnique(List<Integer> candidates, java.util.Map<Integer, Integer> opcodes,
                java.util.Map<Integer, String> keys) implements EndpointChoice {

            public NotUnique {
                candidates = List.copyOf(candidates);
                opcodes = java.util.Map.copyOf(opcodes);
                keys = java.util.Map.copyOf(keys);
            }
        }
    }

    private static EndpointChoice endpoint(HostScan.MethodFacts facts, ArgAt at) {
        List<Integer> matched = candidates(facts, at);
        if (matched.isEmpty()) {
            return new EndpointChoice.Unmatched();
        }
        if (at.ordinal().isPresent()) {
            int ordinal = at.ordinal().getAsInt();
            if (ordinal < 0 || ordinal >= matched.size()) {
                return new EndpointChoice.Unmatched();
            }
            return new EndpointChoice.Chosen(matched.get(ordinal));
        }
        OptionalInt chosen = switch (at.specifier()) {
            case DEFAULT, FIRST -> OptionalInt.of(matched.get(0));
            case LAST -> OptionalInt.of(matched.get(matched.size() - 1));
            case ONE -> matched.size() == 1 ? OptionalInt.of(matched.get(0)) : OptionalInt.empty();
            case ALL -> OptionalInt.empty();
        };
        if (chosen.isPresent()) {
            return new EndpointChoice.Chosen(chosen.getAsInt());
        }
        Map<Integer, Integer> opcodes = new TreeMap<>();
        Map<Integer, String> keys = new TreeMap<>();
        for (int index : matched) {
            for (HostScan.Instruction instruction : facts.instructions()) {
                if (instruction.index() == index) {
                    opcodes.put(index, instruction.opcode());
                    keys.put(index, instruction.key());
                }
            }
        }
        return new EndpointChoice.NotUnique(matched, opcodes, keys);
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
            case CONSTANT -> at.constant()
                    .flatMap(probe -> instruction.constant().filter(probe::matches))
                    .isPresent();
            // 上游这三种注入点这条求解器还没有对应语义：匹配不到，由解析层带
            // AT_KIND_UNSUPPORTED 说明「我们没实现」，不在这里悄悄当成命中。
            case STORE, LOAD, INVOKE_STRING, JUMP, INVOKE_ASSIGN -> false;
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
