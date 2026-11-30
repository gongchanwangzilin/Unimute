package dev.unimute.host;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 单份 trace 的校验器：schema 只能描述形态，**语义约束必须由代码强制**（第十轮）。
 *
 * <p>审查员用仓库自带的 {@code JsonSchemaLite} 对 14 种篡改（registry 顺序反转、ticks 跳号、ticks 重复、
 * {@code phases=[DISCOVER,SHUTDOWN]}、events 交换、subject 任意改、ticks 清空）全部通过——
 * 因为那些约束只写在 schema 的 description 里。这里把它们变成可执行判定：
 *
 * <ol>
 *   <li>阶段序列必须从 DISCOVER 起、按契约表逐阶段推进、TICK 的条数与 ticks 条数一致；</li>
 *   <li>拒绝的 trace 必须停在做出判断的阶段（CONVERT 或 PREFLIGHT），且 REFUSED 事件与 refusals 一一对应；</li>
 *   <li>ticks 序号必须 0 起连号，digest 必须能由该 tick 实际分发出去的条目重算出来；</li>
 *   <li>注册表必须按 (slot, modId) 升序且无重复；inputs 必须按 modId 升序、哈希形态正确、文件名不含路径分隔符。</li>
 * </ol>
 */
public final class TraceValidator {

    /** JiJ 嵌套制品的名字分隔符；{@link ArtifactSources#NESTED_SEPARATOR} 命名同一形态。 */
    private static final String NESTED_SEPARATOR = "!/";

    private TraceValidator() {}

    /** 返回问题列表；空表示这份 trace 自洽。 */
    public static List<String> problems(LoadTrace trace) {
        return problems(trace, true);
    }

    /**
     * 带「本次是否本应有制品」的校验。
     *
     * @param artifactsExpected 零模组启动（只给宿主 jar）时传 {@code false}：「inputs 不能为空」这条判据
     *     讲的是「放行的 trace 必须能说出加载了哪些制品」，而零制品时空 inputs 正是事实本身，
     *     不是我们说不出来。其余判据（顺序、哈希形态、文件名不含路径）照旧适用。
     */
    public static List<String> problems(LoadTrace trace, boolean artifactsExpected) {
        List<String> problems = new ArrayList<>();
        checkVersion(trace, problems);
        checkInputs(trace, artifactsExpected, problems);
        checkPhases(trace, problems);
        checkEvents(trace, problems);
        checkRegistry(trace, problems);
        checkTicks(trace, problems);
        return List.copyOf(problems);
    }

    private static void checkVersion(LoadTrace trace, List<String> problems) {
        if (!LoadTrace.TRACE_VERSION.equals(trace.traceVersion())) {
            problems.add("traceVersion 必须是 " + LoadTrace.TRACE_VERSION + "，实际 " + trace.traceVersion());
        }
    }

    private static void checkInputs(LoadTrace trace, boolean artifactsExpected, List<String> problems) {
        if (artifactsExpected && trace.inputs().isEmpty()) {
            problems.add("inputs 不能为空：放行的 trace 必须能说出加载了哪些制品");
        }
        String previous = "";
        for (LoadTrace.TraceInputs input : trace.inputs()) {
            if (!input.sha256().matches("[0-9a-f]{64}")) {
                problems.add("inputs 的 sha256 必须是 64 位小写十六进制: " + input.fileName());
            }
            if (input.sizeBytes() <= 0) {
                problems.add("inputs 的 sizeBytes 必须为正数: " + input.fileName());
            }
            requireFileNameOnly(input.fileName(), problems);
            if (!previous.isEmpty() && previous.compareTo(input.modId()) > 0) {
                problems.add("inputs 必须按 modId 升序: " + previous + " > " + input.modId());
            }
            previous = input.modId();
        }
    }

    /**
     * {@code inputs.fileName} 只允许「文件名」与「{@code 外层!/内层}」这一种嵌套形态。
     *
     * <p>为什么不能一律禁 {@code /}：JiJ 嵌套制品天生叫 {@code outer.jar!/inner.jar}
     * （{@code convert/NestedModules} 就是这么命名的），而它是**正常制品**。旧判据把 11 件真实制品
     * 判成 {@code INTERNAL_DEFECT} 并 {@code EXIT=3}——转换与预检全 PASS、{@code gaps=0} 之后被我们自己的
     * 校验器打死，这是最贵的那一类误杀（玩家看到的是「加载器崩了」）。
     *
     * <p>仍然要拦的：绝对路径、盘符、反斜杠、任何一段是 {@code .} / {@code ..}、以及 {@code !/} 之外的 {@code /}。
     * 拦的理由不变——这三个形态说明名字来自路径而不是制品条目，而路径会让 trace 不可比。
     */
    private static void requireFileNameOnly(String fileName, List<String> problems) {
        boolean absolute = fileName.startsWith("/") || fileName.startsWith("\\")
                || fileName.matches("^[A-Za-z]:.*");
        if (absolute || fileName.contains("\\") || fileName.isBlank()) {
            problems.add("inputs 的 fileName 不得是路径（绝对路径、盘符、反斜杠都不许）: " + fileName);
            return;
        }
        String[] segments = fileName.split(NESTED_SEPARATOR, -1);
        // 最外层必须是**一个文件名**：制品条目名不会是 `sub/dir/x.jar`，带 `sub/` 说明这个名字来自路径。
        if (segments.length == 0 || !plainEntry(segments[0]) || segments[0].contains("/")) {
            problems.add("inputs 的 fileName 最外层只能是一个文件名: " + fileName);
            return;
        }
        // 往里的每一段是**嵌套 jar 里的条目路径**（`META-INF/jarjar/kotlin-stdlib.jar`），
        // 所以 `/` 合法；不合法的是空段、`.`、`..` 与绝对形态。
        for (int index = 1; index < segments.length; index++) {
            String entry = segments[index];
            if (entry.startsWith("/") || !plainEntry(entry)) {
                problems.add("inputs 的 fileName 第 " + (index + 1) + " 段不是制品内的条目路径: " + fileName);
                return;
            }
        }
    }

    /** 这一段是不是「制品内的条目路径」：非空、不以 {@code .} / {@code ..} 段开头、没有 {@code ..} 段。 */
    private static boolean plainEntry(String segment) {
        if (segment.isEmpty()) {
            return false;
        }
        for (String piece : segment.split("/", -1)) {
            if (piece.isEmpty() || piece.equals(".") || piece.equals("..")) {
                return false;
            }
        }
        return true;
    }

    private static void checkPhases(LoadTrace trace, List<String> problems) {
        List<String> phases = trace.phases();
        if (phases.isEmpty()) {
            problems.add("phases 不能为空：至少要有 DISCOVER");
            return;
        }
        if (!Phase.FIRST.name().equals(phases.get(0))) {
            problems.add("phases 必须从 " + Phase.FIRST + " 开始，实际是 " + phases.get(0));
        }
        Phase previous = Phase.FIRST;
        for (int index = 0; index < phases.size(); index++) {
            String name = phases.get(index);
            Phase phase = parse(name);
            if (phase == null) {
                problems.add("phases 里出现未定义的阶段名: " + name);
                return;
            }
            if (index > 0 && !phase.allowedPredecessors().contains(previous)) {
                problems.add("phases 违反阶段转移表: 不允许从 " + previous + " 进入 " + phase
                        + "（" + previous + " 的合法后继是 " + previous.allowedSuccessors() + "）");
                return;
            }
            previous = phase;
        }
        boolean refused = !trace.refusals().isEmpty();
        Phase last = previous;
        if (refused) {
            if (last != Phase.CONVERT && last != Phase.PREFLIGHT) {
                problems.add("有拒绝记录的 trace 必须停在 CONVERT 或 PREFLIGHT，实际停在 " + last);
            }
        } else if (last != Phase.SHUTDOWN) {
            problems.add("放行的 trace 必须走完 SHUTDOWN，实际停在 " + last);
        }
    }

    private static void checkEvents(LoadTrace trace, List<String> problems) {
        Set<Phase> entered = new HashSet<>();
        trace.phases().forEach(name -> {
            Phase phase = parse(name);
            if (phase != null) {
                entered.add(phase);
            }
        });
        int refusedEvents = 0;
        int previousOrdinal = -1;
        for (LoadTrace.TraceEvent event : trace.events()) {
            Phase phase = parse(event.phase());
            if (phase == null || !entered.contains(phase)) {
                problems.add("事件发生在没有进入过的阶段: " + event.render());
                continue;
            }
            if (phase.ordinal() < previousOrdinal) {
                problems.add("事件序列必须按阶段顺序推进，出现回退: " + event.render());
            }
            previousOrdinal = phase.ordinal();
            if ("REFUSED".equals(event.kind())) {
                refusedEvents++;
            }
        }
        if (refusedEvents != trace.refusals().size()) {
            problems.add("REFUSED 事件数（" + refusedEvents + "）与 refusals 条数（" + trace.refusals().size()
                    + "）必须一一对应");
        }
        if (refusedEvents > 0) {
            LoadTrace.TraceEvent lastEvent = trace.events().get(trace.events().size() - 1);
            if (!"REFUSED".equals(lastEvent.kind())) {
                problems.add("有拒绝时最后一条事件必须是 REFUSED，实际是 " + lastEvent.render());
            }
        }
        int dispatched = (int) trace.events().stream().filter(event -> "DISPATCH".equals(event.kind())).count();
        int expected = trace.registry().size() * trace.ticks().size();
        if (dispatched != expected) {
            problems.add("DISPATCH 事件数（" + dispatched + "）必须等于 注册表条目数 × tick 数（" + expected + "）");
        }
    }

    private static void checkRegistry(LoadTrace trace, List<String> problems) {
        String previous = null;
        LoadTrace.RegistryEntry previousEntry = null;
        for (LoadTrace.RegistryEntry entry : trace.registry()) {
            String key = entry.key();
            if (previous != null && previous.compareTo(key) > 0) {
                problems.add("registry 必须按身份键（slot|modId|declaredBy|member|strategy|origin）升序: "
                        + previous + " > " + key);
            }
            if (previousEntry != null && previousEntry.key().equals(key)) {
                // 这道检查校验的是我们自己的记账有没有记重，不是判定模组冲突：
                // 同一条计划（同声明者、同成员、同策略、同注解来源）被记了两次才是重复。
                problems.add("registry 里出现重复条目: 同一条注入计划被记录了两次：declaredBy="
                        + entry.declaredBy() + " member=" + entry.member() + " strategy=" + entry.strategy()
                        + " origin=" + entry.origin());
            }
            previous = key;
            previousEntry = entry;
        }
    }

    private static void checkTicks(LoadTrace trace, List<String> problems) {
        List<String> dispatchedPerTick = new ArrayList<>();
        int perTick = trace.registry().size();
        List<String> subjects = trace.events().stream()
                .filter(event -> "DISPATCH".equals(event.kind()))
                .map(LoadTrace.TraceEvent::subject)
                .toList();
        for (LoadTrace.TickDigest digest : trace.ticks()) {
            if (digest.tick() != dispatchedPerTick.size()) {
                problems.add("ticks 序号必须从 0 连号递增：第 " + (dispatchedPerTick.size() + 1) + " 条写的是 "
                        + digest.tick());
                return;
            }
            int from = digest.tick() * perTick;
            int to = Math.min(from + perTick, subjects.size());
            List<String> slice = from <= subjects.size() ? subjects.subList(from, to) : List.of();
            String expected = RuntimeKernel.tickDigest(digest.tick(), slice);
            if (!expected.equals(digest.digest())) {
                problems.add("tick " + digest.tick() + " 的 digest 与它实际分发出去的条目不符：期望 "
                        + expected + "，实际 " + digest.digest());
            }
            dispatchedPerTick.add(digest.digest());
        }
    }

    private static Phase parse(String name) {
        for (Phase phase : Phase.values()) {
            if (phase.name().equals(name)) {
                return phase;
            }
        }
        return null;
    }
}
