package dev.unimute.host.arbitration;

import dev.unimute.failure.LoadRefusal;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;

/**
 * 启动前仲裁的唯一入口：读数据 → 判 → 有存的就自动应用、没存的就留给玩家选。
 *
 * <h2>这一层为什么单独存在</h2>
 *
 * <p>判据（{@link Arbitrator}）、持久化（{@link ArbitrationChoices}）、移文件（{@link DisabledMods}）、
 * 界面（{@link LaunchChoiceModel} + 外部的 {@code LaunchChoice}）各自独立，把它们串成「一次启动前流程」的只有这里一个点。
 * 接线只有一处，L5/L6 拿到的是 {@link Prepared}：谁要问玩家、谁已经自动处理完、哪些判据这次没生效。
 *
 * <h2>「没做选择之前一律不装载」怎么落实</h2>
 *
 * <p>{@link Prepared#toAsk()} 非空时，调用方必须在装载任何模组之前把界面推出来并停下。
 * {@link Prepared#blocked()} 就是这一句的机器可读形式——把它写成布尔而不是注释，是因为
 * 「先跑起来再说」这类退化每次都是写在注释里然后被下一步忘掉的。
 */
public final class LaunchArbitration {

    /** 选择文件的固定名字（在 {@code config/unimute/} 下）。 */
    public static final String CHOICES_FILE = "conflict-choices.json";

    /**
     * 一次启动用到的外部数据位置。
     *
     * @param choicesFile 玩家的选择文件；文件不在是正常形态
     */
    public record Inputs(
            Path modsRoot,
            Path rules,
            Path overlapScope,
            Path injectionSurface,
            Path domainLedger,
            Path choicesFile) {}

    /**
     * 一次启动前仲裁的结果。
     *
     * @param result  全部结论与观测
     * @param toAsk   没做过选择、必须问玩家的结论（非空即拦启动）
     * @param applied 命中已存选择、已自动应用的结论
     * @param notes   读取过程的留痕（缺文件、坏行、版本门未求值……）
     */
    public record Prepared(
            Arbitrator.Result result,
            List<ArbitrationFinding> toAsk,
            List<Applied> applied,
            List<String> notes) {
        public Prepared {
            toAsk = List.copyOf(toAsk);
            applied = List.copyOf(applied);
            notes = List.copyOf(notes);
        }

        /** 现在能不能继续装载。 */
        public boolean blocked() {
            return !toAsk.isEmpty() || result.findings().stream()
                    .anyMatch(finding -> finding.options() == ArbitrationFinding.Options.BLOCKED);
        }

        /** 摘要行：{@code arbitration ask=N applied=M blocking=… findings=…}。 */
        public String summaryLine() {
            return "arbitration ask=" + toAsk.size() + " applied=" + applied.size()
                    + " blocking=" + result.blockingFindings().size() + " findings=" + result.findings().size()
                    + " choices=" + (toAsk.isEmpty() ? "resolved" : "pending");
        }
    }

    /** 一次自动应用：哪条结论、按哪条选择、移动结果如何。 */
    public record Applied(ArbitrationFinding finding, ArbitrationChoices.Choice choice, DisabledMods.Outcome outcome) {}

    private LaunchArbitration() {}

    /**
     * 跑完整个启动前流程。
     *
     * @param inputs    外部数据位置
     * @param artifacts 本次要加载的制品（{@link ArbitrationArtifact#fromIr}）
     * @param refusals  {@code DependencyGraph} 已有的求值结果
     * @param now       时间戳来源，注入是为了测试可重放
     */
    public static Prepared prepare(
            Inputs inputs, List<ArbitrationArtifact> artifacts, List<LoadRefusal> refusals, Instant now) {
        List<String> notes = new ArrayList<>();
        CompatFamilies.Rules rules = CompatFamilies.load(inputs.rules());
        DomainLedger.Ledger ledger = DomainLedger.load(inputs.domainLedger());
        InjectionSurface.Scope scope = InjectionSurface.Scope.load(inputs.overlapScope(), notes);
        Map<String, InjectionSurface.Surface> surfaces = InjectionSurface.load(inputs.injectionSurface(), notes);
        ArbitrationChoices.Loaded stored = ArbitrationChoices.load(inputs.choicesFile());
        notes.addAll(stored.problems());

        Arbitrator.Result result = Arbitrator.evaluate(new Arbitrator.Case(
                artifacts, rules, surfaces, scope, ledger, refusals));

        List<ArbitrationFinding> toAsk = new ArrayList<>();
        List<Applied> applied = new ArrayList<>();
        for (ArbitrationFinding finding : result.findings()) {
            if (!finding.blocking()) {
                continue;
            }
            if (finding.options() == ArbitrationFinding.Options.BLOCKED) {
                continue;
            }
            Optional<ArbitrationChoices.Choice> remembered = stored.find(finding.fingerprint());
            if (remembered.isEmpty()) {
                toAsk.add(finding);
                continue;
            }
            applied.add(applyRemembered(inputs, finding, remembered.get(), artifacts, now, notes));
        }
        toAsk.sort(Comparator.comparing(finding -> finding.kind().name()));
        return new Prepared(result, toAsk, applied, notes);
    }

    private static Applied applyRemembered(
            Inputs inputs,
            ArbitrationFinding finding,
            ArbitrationChoices.Choice choice,
            List<ArbitrationArtifact> artifacts,
            Instant now,
            List<String> notes) {
        Map<String, String> shaByArtifact = shaByArtifact(artifacts);
        List<DisabledMods.Request> requests = new ArrayList<>();
        for (String disabled : choice.disabledArtifacts()) {
            String sha = shaByArtifact.get(disabled);
            if (sha == null) {
                // 选择记着的文件这次没出现在加载集合里：可能是玩家自己移走了。记一行，不假装移动过。
                notes.add("auto-apply-skip artifact=" + disabled + "：本次加载集合里没有它（已存选择仍然有效）");
                continue;
            }
            requests.add(new DisabledMods.Request(disabled, sha, choice.kind() + "/" + choice.chose()));
        }
        DisabledMods.Outcome outcome = DisabledMods.disable(inputs.modsRoot(), requests, now);
        notes.add("conflict-choice applied kind=" + choice.kind() + " subject=" + choice.subject()
                + " chose=" + choice.chose() + " " + outcome.summaryLine());
        return new Applied(finding, choice, outcome);
    }

    /**
     * 玩家的决定：先落盘、再移文件，两次都成功才算应用。
     *
     * <p>顺序不能反：先移文件再存选择，写盘失败就会变成「文件移走了、下次还会再问」；
     * 先存选择再移文件，移动失败时调用方会拿到异常并带码拒绝，玩家看到的是「选择记住了但文件没动」。
     */
    public static Applied decide(
            Inputs inputs,
            ArbitrationFinding finding,
            ArbitrationDecision decision,
            String rulesFingerprint,
            List<ArbitrationArtifact> artifacts,
            Instant now) {
        // 两个清单同一次落盘：文件名给玩家去目录里找，modId 给计划阶段判「Y 的依赖被禁了」。
        // 对应关系此刻就在手上（artifacts 是仲裁那一份制品表），取不到就是我们的归属逻辑算错，写盘前抛。
        List<String> disabledModIds = disabledModIdsOf(artifacts, decision.disabledArtifacts());
        ArbitrationChoices.Choice choice = new ArbitrationChoices.Choice(
                decision.fingerprint(),
                decision.kind().name(),
                decision.subject(),
                decision.chose(),
                decision.label(),
                rulesFingerprint,
                now.toString(),
                decision.disabledArtifacts(),
                disabledModIds);
        try {
            ArbitrationChoices.record(inputs.choicesFile(), choice);
        } catch (IOException failed) {
            throw new IllegalStateException(
                    "选择存不下来（" + inputs.choicesFile() + "）：" + failed.getMessage()
                            + "——文件不会被移动，否则下次启动会再问一遍而玩家以为已经选过了",
                    failed);
        }
        Map<String, String> shaByArtifact = shaByArtifact(artifacts);
        List<DisabledMods.Request> requests = new ArrayList<>();
        for (String disabled : decision.disabledArtifacts()) {
            // 只处理本次真的在加载集合里的制品：选择里记着的孤儿文件名不该被当成一次移动
            java.util.Optional.ofNullable(shaByArtifact.get(disabled))
                    .ifPresent(sha -> requests.add(new DisabledMods.Request(
                            disabled, sha, decision.kind().name() + "/" + decision.chose())));
        }
        return new Applied(finding, choice, DisabledMods.disable(inputs.modsRoot(), requests, now));
    }

    /**
     * 被禁用的那些制品声明了哪几个 modId：对应关系只在仲裁这一刻成立（文件搬走之后，
     * 装载集合里就没有它了），所以必须在这里取、随选择一起落盘。
     *
     * <p><b>取不到就抛</b>：这一步手里有 {@code artifacts}，一个 modId 都查不到只可能是我们自己的
     * 归属逻辑算错，不是模组没声明。写一份缺这一栏的记录，等于让计划阶段的判据永远吃空集——
     * 「有产出点、永不产出」那一栏，比一次带码拒绝贵得多。
     *
     * <p>排序去重：写盘内容不许随声明顺序或线程调度漂移（同一发两次运行给同一份文件）。
     */
    private static List<String> disabledModIdsOf(
            List<ArbitrationArtifact> artifacts, List<String> disabledArtifacts) {
        if (disabledArtifacts.isEmpty()) {
            return List.of();
        }
        java.util.TreeSet<String> ids = new java.util.TreeSet<>();
        for (String artifact : disabledArtifacts) {
            List<String> modIds = new ArrayList<>();
            for (ArbitrationArtifact candidate : artifacts) {
                if (candidate.fileName().equals(artifact)) {
                    candidate.members().forEach(member -> modIds.add(member.modId()));
                    break;
                }
            }
            if (modIds.isEmpty()) {
                throw new IllegalStateException(
                        "被禁用的制品 " + artifact + " 在本次仲裁的制品表里一个 modId 都查不到："
                                + "写盘那一刻手里有 members()，取不到只可能是我们自己的归属逻辑算错，不是模组没声明"
                                + "——这一条不写进选择文件，计划阶段就只能把它记成「依赖没装」");
            }
            ids.addAll(modIds);
        }
        return List.copyOf(ids);
    }

    /** 一键恢复：把上一次移出去的文件搬回来。 */
    public static int restore(Path modsRoot) throws IOException {
        return DisabledMods.latestManifest(modsRoot)
                .map(manifest -> {
                    try {
                        return DisabledMods.restore(manifest);
                    } catch (IOException failed) {
                        throw new IllegalStateException(
                                "清单在但恢复失败（" + manifest + "）：" + failed.getMessage(), failed);
                    }
                })
                .orElse(0);
    }

    private static Map<String, String> shaByArtifact(List<ArbitrationArtifact> artifacts) {
        Map<String, String> map = new LinkedHashMap<>();
        artifacts.forEach(artifact -> map.put(artifact.fileName(), artifact.sha256()));
        return map;
    }

    /** 摘要行集合：报告与启动日志共用一份，避免两处各写一段话。 */
    public static List<String> reportLines(Prepared prepared) {
        List<String> lines = new ArrayList<>(ArbitrationSummary.reportLines(prepared.result()));
        lines.add(prepared.summaryLine());
        prepared.applied.forEach(applied -> lines.add("applied " + applied.finding().subject()
                + " chose=" + applied.choice().chose() + " " + applied.outcome().summaryLine()));
        prepared.notes().forEach(note -> lines.add("note " + note));
        return List.copyOf(lines);
    }

    /** 参与本次仲裁的制品名，界面与报告共用一个来源。 */
    public static List<String> artifactNames(List<ArbitrationArtifact> artifacts) {
        TreeSet<String> names = new TreeSet<>();
        artifacts.forEach(artifact -> names.add(artifact.fileName()));
        return List.copyOf(names);
    }
}
