package dev.unimute.preflight.version;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 冲突：一件制品的类级引用**没有任何一个候选版本能同时满足**。
 *
 * <p>先把定义写死，再谈检测——否则「冲突」会变成「找不到就都算冲突」：
 *
 * <ol>
 *   <li>一件制品引用了一批 {@code net/minecraft/} 下的类（类级引用；成员级缺席不算证据，见下）；</li>
 *   <li>每个候选版本的表对每个类给出三态之一：<b>存在</b>、<b>不存在</b>、<b>未覆盖</b>；</li>
 *   <li>某个候选版本「满足」= 它把**每一个判过的类**都记为存在。缺席是证据，「未覆盖」不是证据——
 *       所以有未覆盖的版本不进满足集，宁可答「未证」也不答「满足」；</li>
 *   <li><b>冲突只在两种形态下成立</b>：
 *     <ul>
 *       <li>{@link #KIND_SYMBOL_SPAN}：没有版本能满足，且**存在跨版本分裂的类**——某个类在 V1 存在、
 *           V2 里不存在，另一个类反过来。也就是说这件制品要的是**几个版本的并集**，任何单个版本都装不下它；</li>
 *       <li>{@link #KIND_DECLARED_MISMATCH}：有版本能满足，但**它自己声明的候选版本里一个都满足不了**
 *           ——声明说的版本线与它实际用的符号对不上，两个证据互相矛盾。</li>
 *     </ul>
 *   </li>
 *   <li>每个版本都缺**同一批**类时不是冲突：那是普通缺失（缺的是同一个符号，不是「各版本分裂」），
 *       记 {@link #KIND_UNPROVEN} 并在理由里说清「各版本缺的是同一批，不构成跨版本冲突」。</li>
 * </ol>
 *
 * <p>为什么成员级不进冲突判据：成员缺席可能是补丁面新增或我们的投影缺口，与类级缺席不同——类级在
 * 覆盖完整时是硬事实，成员级不是。拿成员级判冲突会把「我们没索引到」说成「模组自相矛盾」，
 * 这正是本项目最贵的一类误判。
 *
 * <p>确定性与可重算：见证按类名排序，版本列表按 lineage 顺序，结果是类名与版本键的纯函数。
 */
public final class ConflictScan {

    /** 没有冲突：至少一个候选版本能满足全部判过的类。 */
    public static final String KIND_NONE = "NONE";

    /** 跨版本分裂：没有任何版本能满足，而制品要的是几个版本的并集。 */
    public static final String KIND_SYMBOL_SPAN = "SYMBOL_SPAN";

    /** 声明与符号互相矛盾：能用的版本都在它自己声明的候选之外。 */
    public static final String KIND_DECLARED_MISMATCH = "DECLARED_MISMATCH";

    /** 判不了：只有一张表、或判过的类在各版本缺的是同一批（普通缺失，不是冲突）。 */
    public static final String KIND_UNPROVEN = "UNPROVEN";

    private static final String MINECRAFT_PACKAGE = "net/minecraft/";

    /**
     * 最小见证：某个类在哪几个候选版本里存在、在哪几个里不存在。
     *
     * <p>它必须**可重算**：拿这两列版本键回去查同一批表，就能复现这条结论；不含任何推断。
     */
    public record Witness(String className, List<String> presentIn, List<String> absentIn) {
        public Witness {
            presentIn = List.copyOf(presentIn);
            absentIn = List.copyOf(absentIn);
        }
    }

    /**
     * 一次冲突扫描的结论。
     *
     * @param judgedVersions      这次真的查到表的候选版本（lineage 顺序）
     * @param satisfying          能同时满足全部判过类的版本
     * @param witnesses           跨版本分裂的类（按类名排序）
     * @param declaredCandidates  制品自己声明的候选版本（来自 {@link VersionDetect}）
     * @param kind                {@link #KIND_NONE} / {@link #KIND_SYMBOL_SPAN} /
     *                            {@link #KIND_DECLARED_MISMATCH} / {@link #KIND_UNPROVEN}
     * @param classesJudged       至少在一个版本里有三态之一的类数
     * @param classesUncovered    所有版本都没覆盖到的类数（它们不进判断，只报数）
     * @param spanningClasses     跨版本分裂的类数（无论有没有判成冲突都记下来；成不成冲突由 {@code kind} 说）
     */
    public record Result(String artifact, String namespace, List<String> judgedVersions, List<String> satisfying,
            List<Witness> witnesses, List<String> declaredCandidates, String kind, int classesJudged,
            int classesUncovered, int spanningClasses) {
        public Result {
            judgedVersions = List.copyOf(judgedVersions);
            satisfying = List.copyOf(satisfying);
            witnesses = List.copyOf(witnesses);
            declaredCandidates = List.copyOf(declaredCandidates);
        }

        public boolean conflict() {
            return KIND_SYMBOL_SPAN.equals(kind) || KIND_DECLARED_MISMATCH.equals(kind);
        }
    }

    private ConflictScan() {}

    /**
     * 扫一件制品：它引用的类，能不能被某一个候选版本同时满足。
     *
     * @param artifact           制品
     * @param tables             表集合
     * @param declaredCandidates 制品自己声明的候选版本（{@link VersionDetect#detect} 的 candidates）
     * @param namespace          制品字节码的命名空间
     */
    public static Result scan(Path artifact, VersionTables tables, List<String> declaredCandidates, String namespace)
            throws IOException {
        ArtifactScan.Result scan = ArtifactScan.scan(artifact);
        List<String> versions = new ArrayList<>();
        for (String version : tables.lineage()) {
            if (tables.hasTable(version, namespace)) {
                versions.add(version);
            }
        }
        Map<String, SymbolTable> byVersion = new LinkedHashMap<>();
        for (String version : versions) {
            byVersion.put(version, tables.table(version, namespace).table());
        }

        Set<String> classes = new TreeSet<>();
        for (ArtifactScan.Ref ref : scan.refs()) {
            String owner = ref.owner();
            if (ArtifactScan.KIND_CLASS.equals(ref.kind()) && owner != null && owner.startsWith(MINECRAFT_PACKAGE)
                    && !scan.ownClasses().contains(owner)) {
                classes.add(owner);
            }
        }

        List<String> satisfying = new ArrayList<>(versions);
        List<Witness> spanning = new ArrayList<>();
        int judged = 0;
        int uncovered = 0;
        for (String className : classes) {
            List<String> presentIn = new ArrayList<>();
            List<String> absentIn = new ArrayList<>();
            for (String version : versions) {
                SymbolTable.ClassStatus status = byVersion.get(version).classStatus(className);
                if (status instanceof SymbolTable.ClassStatus.Present) {
                    presentIn.add(version);
                } else if (status instanceof SymbolTable.ClassStatus.Absent) {
                    absentIn.add(version);
                }
            }
            if (presentIn.isEmpty() && absentIn.isEmpty()) {
                uncovered++;
                continue;
            }
            judged++;
            Set<String> notSatisfying = new LinkedHashSet<>(versions);
            notSatisfying.removeAll(presentIn);
            satisfying.removeAll(notSatisfying);
            if (!presentIn.isEmpty() && !absentIn.isEmpty()) {
                spanning.add(new Witness(className, presentIn, absentIn));
            }
        }

        String kind;
        if (versions.size() < 2) {
            kind = KIND_UNPROVEN;
        } else if (!satisfying.isEmpty()) {
            kind = declaredCandidates.isEmpty() || intersects(declaredCandidates, satisfying)
                    ? KIND_NONE
                    : KIND_DECLARED_MISMATCH;
        } else if (!spanning.isEmpty()) {
            kind = KIND_SYMBOL_SPAN;
        } else {
            kind = KIND_UNPROVEN;
        }
        boolean conflict = KIND_SYMBOL_SPAN.equals(kind) || KIND_DECLARED_MISMATCH.equals(kind);
        return new Result(artifact.getFileName().toString(), namespace, versions, satisfying,
                conflict ? List.copyOf(spanning) : List.of(), declaredCandidates, kind, judged, uncovered,
                spanning.size());
    }

    private static boolean intersects(List<String> left, List<String> right) {
        for (String value : left) {
            if (right.contains(value)) {
                return true;
            }
        }
        return false;
    }

    /** 报表用的一行汇总：结论 + 三组版本 + 见证条数。 */
    public static String summary(Result result) {
        return "conflict-summary artifact=" + result.artifact()
                + " namespace=" + result.namespace()
                + " kind=" + result.kind()
                + " versions=" + result.judgedVersions()
                + " satisfying=" + result.satisfying()
                + " declared=" + result.declaredCandidates()
                + " classes-judged=" + result.classesJudged()
                + " classes-uncovered=" + result.classesUncovered()
                + " spanning-classes=" + result.spanningClasses()
                + " witnesses=" + result.witnesses().size();
    }

    /** 逐条见证：每条都能拿版本键回去重算。没有见证就说 0，不省略。 */
    public static List<String> witnessLines(Result result) {
        List<String> lines = new ArrayList<>();
        for (Witness witness : result.witnesses()) {
            lines.add("conflict-witness class=" + witness.className()
                    + " present-in=" + witness.presentIn()
                    + " absent-in=" + witness.absentIn());
        }
        return lines;
    }

    /** 结论为什么是这个结论：一句话，写在汇总行之后，供人复核而不是靠猜。 */
    public static String reason(Result result) {
        return switch (result.kind()) {
            case KIND_NONE -> "至少一个候选版本能满足全部判过的类：" + result.satisfying()
                    + "（另有 " + result.spanningClasses() + " 个类跨版本分裂，但有版本能全部装下，不构成冲突）";
            case KIND_SYMBOL_SPAN -> "没有任何候选版本能同时满足：制品要的是几个版本的并集（见见证行）";
            case KIND_DECLARED_MISMATCH -> "能用的版本 " + result.satisfying()
                    + " 不在制品自己声明的候选 " + result.declaredCandidates() + " 里";
            default -> "判不了：候选版本少于两个，或各版本缺的是同一批类（那不算冲突）";
        };
    }
}
