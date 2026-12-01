package dev.unimute.preflight.version;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import org.objectweb.asm.Opcodes;

/**
 * 三个判定：在一件制品的字节码事实与一张版本符号表之间下结论。**这里没有任何版本分支**——
 * 目标版本只以「取到哪张表」的形式出现，判定逻辑对 1.20.1、1.21.1、26.1 完全同一份。
 *
 * <ol>
 *   <li><b>CALLS</b>：它的每一处对外引用（类、方法、字段，name+descriptor）在目标版本里查得到吗。
 *       查不到 → 「碰了不存在的东西」里属于<b>调用</b>的那一半；</li>
 *   <li><b>MODIFIES</b>：它有没有覆写宿主方法、有没有往宿主成员里注入。两条都算「修改既有 API」——
 *       前者是 Java 覆写，后者是 Mixin 改写语义；只新增自己的类型与成员不算；</li>
 *   <li><b>TARGETS</b>：它声明的每个目标（{@code @Mixin} 指向的类、注入点成员、{@code @Shadow} 成员）在目标版本里存在吗。
 *       这是「碰了不存在的东西」里属于<b>声明</b>的那一半——「注解目标不存在」就在这里落地。</li>
 * </ol>
 *
 * <p>为什么 CALLS 与 TARGETS 要分开而不是合成一个「不存在」桶：两者对制品作者的动作不同。
 * CALLS 的缺失是**编译期就该发现**的（对着不存在的方法编译不过），TARGETS 的缺失是**只在我们这一侧才看得见**的
 * （Mixin 的 {@code targets} 是字符串，编译期没有任何人检查）。合成一桶，报表就分不出「这件制品本身坏」与
 * 「它瞄的宿主形态变了」——而这两类在跨版本里正好是相反的两件事。
 *
 * <p>视野与码是两条轴：每一条 {@code ABSENT} 只在 {@link ViewCoverage} 的 {@code checked} 那一档里产生，
 * {@code unchecked}/{@code uncovered} 只让结论带上「未证」，绝不产生否定结论。
 */
public final class CompatibilityJudge {

    /** 三个判定各自的 id。 */
    public static final String JUDGEMENT_CALLS = "CALLS";

    public static final String JUDGEMENT_MODIFIES = "MODIFIES";

    public static final String JUDGEMENT_TARGETS = "TARGETS";

    /** 一条证据：码 + 哪个符号 + 在制品哪儿 + 我们查了哪张表的哪一格。 */
    public record Finding(String code, String symbol, String where, String evidence) {
        public Finding {
            Objects.requireNonNull(code, "code");
            Objects.requireNonNull(symbol, "symbol");
            Objects.requireNonNull(where, "where");
            Objects.requireNonNull(evidence, "evidence");
        }
    }

    /**
     * 一个判定的结论：码 + 视野 + 证据行 + 跳过计数。
     *
     * @param skipped 按定义不参与判定的引用（制品自己的类、JDK、兼容垫片），按理由计数。
     *                「0 条跳过」也要写出来——自证行没有跳过计数，读者分不清「没有可跳过的」与「我们没数」。
     */
    public record Judgement(String id, String verdict, ViewCoverage view, List<Finding> findings,
            Map<String, Integer> skipped) {
        public Judgement {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(verdict, "verdict");
            Objects.requireNonNull(view, "view");
            findings = List.copyOf(findings);
            skipped = Map.copyOf(skipped);
        }

        /** 这个判定的结论是否可以写进结论栏（有否定证据，或确实看完了）。 */
        public boolean decisive() {
            return !XVersionCodes.isUnproven(verdict);
        }
    }

    private final SymbolTable table;

    public CompatibilityJudge(SymbolTable table) {
        this.table = Objects.requireNonNull(table, "table");
    }

    /** 三个判定一次跑完；返回顺序固定为 CALLS / MODIFIES / TARGETS，报表与用例都按这个顺序读。 */
    public List<Judgement> judge(ArtifactScan.Result artifact) {
        Objects.requireNonNull(artifact, "artifact");
        List<Judgement> judgements = new ArrayList<>();
        judgements.add(calls(artifact));
        judgements.add(modifies(artifact));
        judgements.add(targets(artifact));
        return List.copyOf(judgements);
    }

    // ---------------------------------------------------------------- 判定 1

    private Judgement calls(ArtifactScan.Result artifact) {
        ViewCoverage.Counter view = new ViewCoverage.Counter();
        Map<String, Finding> findings = new LinkedHashMap<>();
        Map<String, Integer> skipped = new LinkedHashMap<>();
        for (ArtifactScan.Ref ref : artifact.refs()) {
            String owner = elementOf(ref.owner());
            if (owner.isEmpty()) {
                skipped.merge("primitive-array", 1, Integer::sum);
                continue;
            }
            if (artifact.ownClasses().contains(owner)) {
                skipped.merge("self", 1, Integer::sum);
                continue;
            }
            if (SymbolTable.outOfScope(owner)) {
                skipped.merge("jdk-or-shim", 1, Integer::sum);
                continue;
            }
            if (ArtifactScan.KIND_CLASS.equals(ref.kind())) {
                judgeClassReference(ref, owner, view, findings);
            } else {
                judgeMemberReference(ref, view, findings);
            }
        }
        return finish(JUDGEMENT_CALLS, findings, view, XVersionCodes.CALLS_ABSENT_SYMBOL,
                XVersionCodes.CALLS_NO_ABSENT_UNPROVEN, XVersionCodes.CALLS_EXISTING_ONLY, skipped, true);
    }

    /**
     * 数组描述符取到元素类型：{@code [Lnet/minecraft/class_310;} → {@code net/minecraft/class_310}，
     * 基本类型数组（{@code [B} / {@code [F} / {@code [I}）返回空串表示「不是版本的事」。
     *
     * <p>不处理这一层时，真语料的 uncovered 里会混着成百上千条 {@code [B}：那是 JVM 的基本类型数组，
     * 与 Minecraft 版本无关，却会把每件制品都压成「未证」——**全表都是未证的报表和不报表一样没用**，
     * 而它看上去很谨慎。
     */
    private static String elementOf(String owner) {
        String name = owner;
        while (name.startsWith("[")) {
            name = name.substring(1);
        }
        if (name.length() == 1) {
            return "";
        }
        return name.startsWith("L") && name.endsWith(";") ? name.substring(1, name.length() - 1) : name;
    }

    private void judgeClassReference(ArtifactScan.Ref ref, String owner, ViewCoverage.Counter view,
            Map<String, Finding> findings) {
        SymbolTable.ClassStatus status = table.classStatus(table.canonicalClass(owner));
        if (status instanceof SymbolTable.ClassStatus.Present) {
            view.checked();
        } else if (status instanceof SymbolTable.ClassStatus.Absent absent) {
            view.checked();
            findings.putIfAbsent(XVersionCodes.CALL_CLASS_ABSENT + ref.symbol(), new Finding(
                    XVersionCodes.CALL_CLASS_ABSENT, ref.symbol(), ref.where(),
                    "类 " + absent.owner() + " 在 " + tableName() + " 的类表里查不到（该前缀类名完整）"
                            + sameSimpleNameNote(absent.owner())));
        } else if (status instanceof SymbolTable.ClassStatus.Uncovered uncovered) {
            view.uncovered("包前缀不在表的覆盖范围内: " + uncovered.owner());
        }
    }

    private void judgeMemberReference(ArtifactScan.Ref ref, ViewCoverage.Counter view, Map<String, Finding> findings) {
        SymbolTable.ClassStatus ownerStatus = table.classStatus(table.canonicalClass(ref.owner()));
        if (ownerStatus instanceof SymbolTable.ClassStatus.Absent absent) {
            view.checked();
            findings.putIfAbsent(XVersionCodes.CALL_CLASS_ABSENT + ref.symbol(), new Finding(
                    XVersionCodes.CALL_CLASS_ABSENT, ref.symbol(), ref.where(),
                    "成员所属的类 " + absent.owner() + " 在 " + tableName() + " 里查不到"
                            + sameSimpleNameNote(absent.owner())));
        } else if (ownerStatus instanceof SymbolTable.ClassStatus.Uncovered uncovered) {
            view.uncovered("包前缀不在表的覆盖范围内: " + uncovered.owner());
        } else {
            judgeMemberOfPresentClass(ref, table.canonicalClass(ref.owner()), view, findings);
        }
    }

    private void judgeMemberOfPresentClass(ArtifactScan.Ref ref, String owner, ViewCoverage.Counter view,
            Map<String, Finding> findings) {
        SymbolTable.MemberStatus status =
                table.memberStatus(ref.kind(), owner, ref.member(), ref.descriptor());
        if (status instanceof SymbolTable.MemberStatus.Present) {
            view.checked();
        } else if (status instanceof SymbolTable.MemberStatus.Absent absent) {
            view.checked();
            findings.putIfAbsent(XVersionCodes.CALL_MEMBER_ABSENT + ref.symbol(), new Finding(
                    XVersionCodes.CALL_MEMBER_ABSENT, ref.symbol(), ref.where(),
                    ref.kind() + " " + absent.owner() + "#" + ref.member() + ref.descriptor()
                            + " 在 " + tableName() + " 里沿 super/interfaces 查不到"
                            + renamedMemberNote(ref)));
        } else if (status instanceof SymbolTable.MemberStatus.Unchecked unchecked) {
            view.unchecked(unchecked.reason());
        } else if (status instanceof SymbolTable.MemberStatus.Uncovered uncovered) {
            view.uncovered("包前缀不在表的覆盖范围内: " + uncovered.firstUncovered());
        }
    }

    // ---------------------------------------------------------------- 判定 2

    private Judgement modifies(ArtifactScan.Result artifact) {
        ViewCoverage.Counter view = new ViewCoverage.Counter();
        Map<String, Finding> findings = new LinkedHashMap<>();
        for (ArtifactScan.ClassDecl declared : artifact.classes()) {
            probeOverrides(artifact, declared, view, findings);
        }
        Set<String> mixinKeys = new LinkedHashSet<>();
        for (ArtifactScan.Target target : artifact.targets()) {
            if (ArtifactScan.KIND_CLASS.equals(target.kind())) {
                continue;
            }
            String key = target.targetClass() + "#" + target.member() + target.descriptor();
            if (!mixinKeys.add(key)) {
                continue;
            }
            SymbolTable.MemberStatus status =
                    table.memberStatus(target.kind(), target.targetClass(), target.member(), target.descriptor());
            if (status instanceof SymbolTable.MemberStatus.Present present) {
                view.checked();
                findings.putIfAbsent(XVersionCodes.MIXIN_MODIFIES_HOST + key, new Finding(
                        XVersionCodes.MIXIN_MODIFIES_HOST, key, target.mixinClass(),
                        target.annotation() + " 改写 " + present.declaredIn() + " 的成员（目标在 " + tableName() + " 里存在）"));
            } else if (status instanceof SymbolTable.MemberStatus.Absent) {
                view.checked();
            } else if (status instanceof SymbolTable.MemberStatus.Unchecked unchecked) {
                view.unchecked(unchecked.reason());
            } else if (status instanceof SymbolTable.MemberStatus.Uncovered uncovered) {
                view.uncovered("包前缀不在表的覆盖范围内: " + uncovered.firstUncovered());
            }
        }
        return finish(JUDGEMENT_MODIFIES, findings, view, XVersionCodes.MODIFIES_HOST_API,
                XVersionCodes.NO_MODIFICATION_UNPROVEN, XVersionCodes.NO_HOST_MODIFICATION, Map.of(), false);
    }

    /** 覆写：非 static、非 private，且直接超类型里确有同 name+descriptor 的成员。 */
    private void probeOverrides(ArtifactScan.Result artifact, ArtifactScan.ClassDecl declared,
            ViewCoverage.Counter view, Map<String, Finding> findings) {
        List<String> supers = new ArrayList<>();
        if (declared.superName() != null) {
            supers.add(declared.superName());
        }
        supers.addAll(declared.interfaces());
        List<String> hostSupers = new ArrayList<>();
        for (String superName : supers) {
            if (!artifact.ownClasses().contains(superName) && !SymbolTable.outOfScope(superName)) {
                hostSupers.add(superName);
            }
        }
        if (hostSupers.isEmpty()) {
            return;
        }
        for (ArtifactScan.MethodDecl method : artifact.methods()) {
            if (!method.owner().equals(declared.owner())) {
                continue;
            }
            boolean overridable = (method.access() & (Opcodes.ACC_STATIC | Opcodes.ACC_PRIVATE)) == 0;
            if (!overridable) {
                continue;
            }
            for (String hostSuper : hostSupers) {
                SymbolTable.MemberStatus status =
                        table.memberStatus(ArtifactScan.KIND_METHOD, hostSuper, method.name(), method.descriptor());
                String key = hostSuper + "#" + method.name() + method.descriptor();
                if (status instanceof SymbolTable.MemberStatus.Present present) {
                    view.checked();
                    findings.putIfAbsent(XVersionCodes.OVERRIDES_HOST_METHOD + key, new Finding(
                            XVersionCodes.OVERRIDES_HOST_METHOD, key,
                            declared.owner() + "#" + method.name() + method.descriptor(),
                            "覆写了 " + present.declaredIn() + " 的方法（目标在 " + tableName() + " 里存在）"));
                } else if (status instanceof SymbolTable.MemberStatus.Absent) {
                    view.checked();
                } else if (status instanceof SymbolTable.MemberStatus.Unchecked unchecked) {
                    view.unchecked(unchecked.reason());
                } else if (status instanceof SymbolTable.MemberStatus.Uncovered uncovered) {
                    view.uncovered("包前缀不在表的覆盖范围内: " + uncovered.firstUncovered());
                }
            }
        }
    }

    // ---------------------------------------------------------------- 判定 3

    private Judgement targets(ArtifactScan.Result artifact) {
        ViewCoverage.Counter view = new ViewCoverage.Counter();
        Map<String, Finding> findings = new LinkedHashMap<>();
        for (ArtifactScan.Target target : artifact.targets()) {
            judgeTarget(target, view, findings);
        }
        for (ArtifactScan.Unresolved unresolved : artifact.unresolved()) {
            view.unchecked(unresolved.annotation() + " 未解析：" + unresolved.detail());
        }
        return finish(JUDGEMENT_TARGETS, findings, view, XVersionCodes.TOUCHES_ABSENT_TARGET,
                XVersionCodes.TARGETS_NO_ABSENT_UNPROVEN, XVersionCodes.NO_ABSENT_TARGET, Map.of(), true);
    }

    private void judgeTarget(ArtifactScan.Target target, ViewCoverage.Counter view, Map<String, Finding> findings) {
        SymbolTable.ClassStatus classStatus = table.classStatus(table.canonicalClass(target.targetClass()));
        if (classStatus instanceof SymbolTable.ClassStatus.Absent absent) {
            view.checked();
            findings.putIfAbsent(XVersionCodes.TARGET_CLASS_ABSENT + absent.owner(), new Finding(
                    XVersionCodes.TARGET_CLASS_ABSENT, absent.owner(), target.mixinClass(),
                    target.annotation() + " 指向的类在 " + tableName() + " 的类表里查不到（该前缀类名完整）"
                            + sameSimpleNameNote(absent.owner())));
        } else if (classStatus instanceof SymbolTable.ClassStatus.Uncovered uncovered) {
            view.uncovered("包前缀不在表的覆盖范围内: " + uncovered.owner());
        } else if (ArtifactScan.KIND_CLASS.equals(target.kind())) {
            view.checked();
        } else {
            judgeTargetMember(target, view, findings);
        }
    }

    private void judgeTargetMember(ArtifactScan.Target target, ViewCoverage.Counter view,
            Map<String, Finding> findings) {
        SymbolTable.MemberStatus status = table.memberStatus(
                target.kind(), table.canonicalClass(target.targetClass()), target.member(), target.descriptor());
        if (status instanceof SymbolTable.MemberStatus.Present) {
            view.checked();
        } else if (status instanceof SymbolTable.MemberStatus.Absent absent) {
            view.checked();
            findings.putIfAbsent(XVersionCodes.TARGET_MEMBER_ABSENT + target.symbol(), new Finding(
                    XVersionCodes.TARGET_MEMBER_ABSENT, target.symbol(), target.mixinClass(),
                    target.annotation() + " 指向的成员在 " + tableName() + " 里沿 super/interfaces 查不到"
                            + "（目标类 " + absent.owner() + " 存在）"
                            + renamedMemberNote(target.kind(), target.targetClass(), target.descriptor())));
        } else if (status instanceof SymbolTable.MemberStatus.Unchecked unchecked) {
            view.unchecked(unchecked.reason());
        } else if (status instanceof SymbolTable.MemberStatus.Uncovered uncovered) {
            view.uncovered("包前缀不在表的覆盖范围内: " + uncovered.firstUncovered());
        }
    }

    /**
     * 「改名了」与「没了」是两种结论，证据形态也不同：一个缺席能指认出同一格里那个**别的名字**，
     * 就不是消失。指认不出来就明说指认不出来——不许写「大概改了个名字」。
     */
    private String renamedMemberNote(ArtifactScan.Ref ref) {
        return renamedMemberNote(ref.kind(), ref.owner(), ref.descriptor());
    }

    private String renamedMemberNote(String kind, String owner, String descriptor) {
        java.util.Optional<String> renamed =
                table.memberNameWithDescriptor(kind, table.canonicalClass(owner), descriptor);
        return renamed.map(name -> "；同一描述符的成员在表里叫 `" + name + "`（改名或换了位置，不是消失）")
                .orElse("；表里没有任何同描述符的成员（这一版里没有再出现）");
    }

    private String sameSimpleNameNote(String owner) {
        java.util.Optional<String> same = table.classWithSameSimpleName(table.canonicalClass(owner));
        return same.map(name -> "；表里有同简单名的 " + name + "（换了包，不是没了）")
                .orElse("；表里没有同简单名的类（消失，或整个改了名字）");
    }

    // ---------------------------------------------------------------- 收尾

    /**
     * 结论的取值规则，写在一处：
     *
     * <ol>
     *   <li>有否定证据 → 否定结论（{@code absentVerdict}）；</li>
     *   <li>没有否定证据、但<b>一条都没真正核对过</b>且这条判定需要证据 → {@link XVersionCodes#UNPROVEN}；
     *       「没看」不是「通过」；</li>
     *   <li>没有否定证据、看过一部分、<b>但没看完</b> → {@code unprovenVerdict}（半肯定）；
     *       肯定结论说的是「它碰的东西都在」，这句话要有<b>全部</b>引用作凭据，缺一条就是没证完；</li>
     *   <li>没有否定证据且视野完整 → 肯定结论（{@code okVerdict}）。</li>
     * </ol>
     *
     * <p>第 3 条是后补的，起因是真语料：视野 {@code checked=909 uncovered=637} 时，前三条规则里的第 4 条
     * 直接给出「它调用的东西在这个版本里都存在」。909 条确实都在，637 条根本没被查过——这句话在
     * <b>这件制品这个版本能不能用</b>这个位置上，正是玩家唯一会看的那一行。
     */
    private Judgement finish(String id, Map<String, Finding> findings, ViewCoverage.Counter view,
            String absentVerdict, String unprovenVerdict, String okVerdict, Map<String, Integer> skipped,
            boolean needsEvidence) {
        ViewCoverage coverage = view.freeze();
        List<Finding> recorded = List.copyOf(findings.values());
        if (!recorded.isEmpty()) {
            return new Judgement(id, absentVerdict, coverage, recorded, skipped);
        }
        if (needsEvidence && coverage.checked() == 0) {
            return new Judgement(id, XVersionCodes.UNPROVEN, coverage, List.of(), skipped);
        }
        if (coverage.completeness() == ViewCoverage.Completeness.INCOMPLETE) {
            return new Judgement(id, unprovenVerdict, coverage, List.of(), skipped);
        }
        return new Judgement(id, okVerdict, coverage, List.of(), skipped);
    }

    private String tableName() {
        SymbolTable.Identity identity = table.identity();
        return identity.version() + "/" + identity.namespace() + "@" + identity.sha256().substring(0, 8);
    }

    /** 全部证据码，按名字排序：报表按码聚合时用，也让「登记了就有产出点」可对账。 */
    public static Set<String> producedCodes(List<Judgement> judgements) {
        Set<String> codes = new TreeSet<>();
        judgements.forEach(judgement -> {
            codes.add(judgement.verdict());
            judgement.findings().forEach(finding -> codes.add(finding.code()));
        });
        return codes;
    }
}
