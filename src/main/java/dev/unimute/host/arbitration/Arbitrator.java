package dev.unimute.host.arbitration;

import dev.unimute.depend.DependencyGraph;
import dev.unimute.failure.Attribution;
import dev.unimute.failure.AttributionTable;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.host.ModIdScopes;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * 启动前仲裁引擎：把「谁和谁能一起装」变成玩家能选的几组，而不是一句「加载失败」。
 *
 * <h2>判据全部来自数据</h2>
 *
 * <ul>
 *   <li>家族互斥 / 可共存提示：{@code rules/compat-families.json}（{@link CompatFamilies}）；</li>
 *   <li>领域双权威：{@code contracts/domain-ledgers.json}（{@link DomainLedger}），我们桥接不了的才出选择；</li>
 *   <li>全局影响：L4 的 {@code injection-surface.json}（{@link InjectionSurface}）算重叠面，阈值来自规则表；</li>
 *   <li>同一 modId 两份文件：制品事实本身，不用额外判据；</li>
 *   <li>依赖问题：直接消费 {@link DependencyGraph} 已有的求值结果，<b>不在这里重算版本</b>。</li>
 * </ul>
 *
 * <h2>安全优先于兼容</h2>
 *
 * <p>没做出选择之前，该领域的冲突制品一律不装载（由加载期按 {@link Result#blocking()} 拦住），
 * 不许「先跑起来再说」。{@link Options#WARN_ONLY} 那一档是唯一的例外，且它从一开始就是可共存的形态
 * （JEI/REI/EMI 这类），不是我们替玩家降低了标准。
 */
public final class Arbitrator {

    /**
     * 一次仲裁的输入。
     *
     * @param artifacts          本次要加载的制品（{@link ArbitrationArtifact#fromIr} 的结果）
     * @param rules              家族规则
     * @param surfaces           制品名 → 注入面；空表示 L4 这次没产出，GLOBAL_IMPACT 不判
     * @param ledger             领域账本；{@code present=false} 时这一路不判，并留一行
     * @param scope              重叠面作用域（哪些包前缀是 vendored 库，不参与重叠）
     * @param dependencyRefusals {@link DependencyGraph#evaluate} 的拒绝记录（只要有，就一定有求值）
     */
    public record Case(
            List<ArbitrationArtifact> artifacts,
            CompatFamilies.Rules rules,
            Map<String, InjectionSurface.Surface> surfaces,
            InjectionSurface.Scope scope,
            DomainLedger.Ledger ledger,
            List<LoadRefusal> dependencyRefusals) {

        public Case {
            artifacts = List.copyOf(artifacts);
            surfaces = Map.copyOf(surfaces);
            dependencyRefusals = List.copyOf(dependencyRefusals);
        }
    }

    /**
     * 一次仲裁的结果。
     *
     * @param findings     要展示给玩家的结论，确定性排序
     * @param observations 「这次没判」与「判了但不需要玩家选」的事实，一条一行——空列表就是一条都没有
     */
    public record Result(List<ArbitrationFinding> findings, List<String> observations) {
        public Result {
            findings = List.copyOf(findings);
            observations = List.copyOf(observations);
        }

        public boolean blocking() {
            return findings.stream().anyMatch(ArbitrationFinding::blocking);
        }

        public List<ArbitrationFinding> blockingFindings() {
            return findings.stream().filter(ArbitrationFinding::blocking).toList();
        }

        public List<ArbitrationFinding> warnings() {
            return findings.stream().filter(finding -> !finding.blocking()).toList();
        }
    }

    private Arbitrator() {}

    /** 对一组制品求值。纯函数：同样的输入两次给出同样的输出（指纹稳定是自动应用的前提）。 */
    public static Result evaluate(Case input) {
        List<ArbitrationFinding> findings = new ArrayList<>();
        List<String> observations = new ArrayList<>(input.rules().problems());
        observations.addAll(input.ledger().problems());

        findings.addAll(duplicateModIds(input, observations));
        noteNonConflictFamilies(input, observations);
        findings.addAll(domainConflicts(input));
        findings.addAll(declaredBreaks(input));
        findings.addAll(familyConflicts(input));
        findings.addAll(globalImpacts(input, observations));
        findings.addAll(dependencyProblems(input));

        findings.sort(Comparator.comparing((ArbitrationFinding finding) -> finding.severity().name())
                .thenComparing(finding -> finding.kind().name())
                .thenComparing(ArbitrationFinding::subject));
        return new Result(findings, observations);
    }

    /**
     * 两类不产出结论、但必须留痕的事实：{@code kind=dependency} 的族、以及带版本门的族。
     *
     * <p>静默跳过会让报表看起来「家族全判完了」，而实际是「这一族我们没判」。
     */
    private static void noteNonConflictFamilies(Case input, List<String> observations) {
        for (CompatFamilies.Rule rule : input.rules().families()) {
            if (rule.kind() == CompatFamilies.Kind.DEPENDENCY) {
                observations.add("family-kind=dependency family=" + rule.family()
                        + "：走「依赖未满足」那条路，不按冲突判（成员 " + String.join(",", rule.members()) + "）");
            }
            if (rule.hasGate()) {
                observations.add("version-gate-unchecked family=" + rule.family()
                        + " gates=" + String.join(",", rule.gate().stream()
                                .map(gate -> gate.member() + gate.range())
                                .toList())
                        + "：版本求值器未接进仲裁，本族按「门不成立」处理");
            }
        }
    }

    // ---------------------------------------------------------------- 同一 modId 两份文件

    /**
     * 同名判定**不在这里定义**：判据只有 {@link ModIdScopes} 一份，这里只把结论翻译成仲裁结论。
     *
     * <p>此前这里按 id 归组、任何 ≥2 就出 {@code MOD_ID_DUPLICATE}，于是两个父制品各自打进来的
     * 同一个库（{@code mixinextras}、{@code fabric-api-base}…）会把整批算成冲突。同一事实的第二份判据
     * 不只是重复，它还会与装载期那份漂移——一边放、一边拦，玩家看到的是「同一批文件有时能开有时不能」。
     * 所以装载期拒什么，这里就只报什么。
     */
    private static List<ArbitrationFinding> duplicateModIds(Case input, List<String> observations) {
        List<ModIdScopes.Claim> claims = new ArrayList<>();
        for (ArbitrationArtifact artifact : input.artifacts()) {
            if (artifact.nested() != artifact.fileName().contains(ModIdScopes.NESTED_SEPARATOR)) {
                throw new IllegalStateException("制品 " + artifact.fileName() + " 的 nested 标记与来源写法不一致"
                        + "（nested=" + artifact.nested() + "）：作用域靠这两个值算，必须同时是对的");
            }
            for (ArbitrationArtifact.Member member : artifact.members()) {
                claims.add(new ModIdScopes.Claim(artifact.fileName(), member.modId(), member.version()));
            }
        }
        List<ArbitrationFinding> findings = new ArrayList<>();
        for (ModIdScopes.Collision collision : ModIdScopes.classify(claims)) {
            if (collision instanceof ModIdScopes.Collision.Duplicate duplicate) {
                List<ArbitrationArtifact> holders = holdersOf(duplicate, input.artifacts());
                findings.add(duplicateFinding(duplicate.modId(), holders, input));
                observations.add("mod-id-duplicate id=" + duplicate.modId() + " artifacts=" + holders.size());
            } else if (collision instanceof ModIdScopes.Collision.Isolateless isolateless) {
                List<String> sources = new ArrayList<>();
                for (ModIdScopes.Claim claim : isolateless.claims()) {
                    sources.add(claim.describe());
                }
                observations.add("mod-id-scope-isolateless id=" + isolateless.modId()
                        + " parents=" + String.join(",", isolateless.parents())
                        + " sources=" + String.join(",", sources)
                        + "：两个父制品各带一份同名库，运行期未隔离；不是制品的问题，不产生冲突结论");
            } else {
                throw new IllegalStateException("未登记的作用域碰撞结论 " + collision.getClass().getName()
                        + "（id=" + collision.modId() + "）");
            }
        }
        return findings;
    }

    /** 结论里的来源制品，按声明顺序——仲裁结论要能指着文件名让人把哪一个移出去。 */
    private static List<ArbitrationArtifact> holdersOf(
            ModIdScopes.Collision.Duplicate duplicate, List<ArbitrationArtifact> artifacts) {
        List<ArbitrationArtifact> holders = new ArrayList<>();
        for (ModIdScopes.Claim claim : duplicate.claims()) {
            for (ArbitrationArtifact artifact : artifacts) {
                if (artifact.fileName().equals(claim.artifact()) && !holders.contains(artifact)) {
                    holders.add(artifact);
                }
            }
        }
        return List.copyOf(holders);
    }

    private static ArbitrationFinding duplicateFinding(
            String modId, List<ArbitrationArtifact> holders, Case input) {
        List<ArbitrationFinding.Side> sides = new ArrayList<>();
        List<String> identities = new ArrayList<>();
        List<String> evidence = new ArrayList<>();
        char id = 'a';
        for (ArbitrationArtifact holder : holders) {
            List<String> closureRoots = List.copyOf(holder.modIds());
            sides.add(new ArbitrationFinding.Side(
                    String.valueOf(id++),
                    holder.fileName(),
                    closureRoots,
                    List.of(holder.fileName()),
                    DependencyClosure.dependents(closureRoots, input.artifacts())));
            holder.members().stream()
                    .filter(member -> member.modId().equalsIgnoreCase(modId))
                    .forEach(member -> identities.add(holder.identityOf(member)));
            evidence.add("artifact=" + holder.fileName() + " sha256=" + holder.sha256().substring(0, 12)
                    + " declares=" + String.join(",", holder.modIds()));
        }
        String fingerprint = ArbitrationChoices.fingerprintOf(
                ArbitrationFinding.Kind.MOD_ID_DUPLICATE, modId, input.rules().fingerprint(), identities, "");
        return new ArbitrationFinding(
                ArbitrationFinding.Kind.MOD_ID_DUPLICATE,
                CompatFamilies.Severity.CRITICAL,
                modId,
                "Two jars both declare the mod id \"" + modId + "\".",
                "Two sources of one identity can never be loaded together: whichever one registered first would win, "
                        + "and the other mod would behave as if it were the winner.",
                evidence,
                "Keep one jar, move the other out of the mods folder. If one of them belongs to a different "
                        + "Minecraft version, remove that one.",
                AttributionTable.Debt.MOD_CONFLICT,
                sides,
                ArbitrationFinding.Options.CHOOSE_ONE,
                fingerprint);
    }

    // ---------------------------------------------------------------- 领域双权威

    private static List<ArbitrationFinding> domainConflicts(Case input) {
        List<ArbitrationFinding> findings = new ArrayList<>();
        for (DomainLedger.Domain domain : input.ledger().domains()) {
            List<DomainLedger.Authority> inUse = DomainLedger.inUseAuthorities(domain, input.artifacts());
            if (inUse.size() < 2) {
                continue;
            }
            if (domain.bridgeable()) {
                continue;
            }
            findings.add(domainFinding(domain, inUse, input));
        }
        return findings;
    }

    private static ArbitrationFinding domainFinding(
            DomainLedger.Domain domain, List<DomainLedger.Authority> authorities, Case input) {
        List<ArbitrationFinding.Side> sides = new ArrayList<>();
        List<String> identities = new ArrayList<>();
        List<String> evidence = new ArrayList<>();
        char id = 'a';
        for (DomainLedger.Authority authority : authorities) {
            List<String> artifacts = artifactsProviding(authority.modIds(), input.artifacts());
            identities.addAll(identitiesOf(artifacts, authority.modIds(), input.artifacts()));
            sides.add(new ArbitrationFinding.Side(
                    String.valueOf(id++),
                    authority.id(),
                    authority.modIds(),
                    artifacts,
                    DependencyClosure.dependents(authority.modIds(), input.artifacts())));
            evidence.add("authority=" + authority.id() + " modIds=" + String.join(",", authority.modIds())
                    + " classes=" + String.join(",", authority.classes()) + " artifacts=" + artifacts.size());
        }
        String subject = domain.domain().toLowerCase(Locale.ROOT);
        String fingerprint = ArbitrationChoices.fingerprintOf(
                ArbitrationFinding.Kind.DOMAIN_CONFLICT, subject, input.rules().fingerprint(), identities, "");
        return new ArbitrationFinding(
                ArbitrationFinding.Kind.DOMAIN_CONFLICT,
                CompatFamilies.Severity.CRITICAL,
                subject,
                "Two mods both claim to be the " + subject + " implementation, and they cannot share one ledger.",
                "Mods that use " + subject + " would write to two separate accounts at once: nothing crashes, "
                        + "energy/items silently duplicate or vanish. We cannot bridge the two, so only one may stay.",
                evidence,
                "Pick the implementation your other mods expect; the other one (and the mods that need it) "
                        + "are moved to mods/unimute-disabled and can be restored from its manifest.",
                AttributionTable.Debt.MOD_CONFLICT,
                sides,
                ArbitrationFinding.Options.CHOOSE_ONE,
                fingerprint);
    }

    // ---------------------------------------------------------------- 家族互斥 / 可共存

    private static List<ArbitrationFinding> familyConflicts(Case input) {
        List<ArbitrationFinding> findings = new ArrayList<>();
        for (CompatFamilies.Rule rule : input.rules().families()) {
            if (rule.kind() == CompatFamilies.Kind.DEPENDENCY) {
                // 「iris 硬依赖 sodium」不是互斥：判据走「依赖未满足」，这里一个结论都不出
                continue;
            }
            List<String> present = presentMembers(rule, input.artifacts());
            if (present.size() < 2) {
                continue;
            }
            findings.add(familyFinding(rule, present, input));
        }
        return findings;
    }

    private static List<String> presentMembers(CompatFamilies.Rule rule, List<ArbitrationArtifact> artifacts) {
        Set<String> present = new TreeSet<>();
        for (ArbitrationArtifact artifact : artifacts) {
            for (String modId : artifact.modIds()) {
                String lowered = modId.toLowerCase(Locale.ROOT);
                if (rule.members().contains(lowered)) {
                    present.add(lowered);
                }
            }
        }
        return List.copyOf(present);
    }

    /**
     * 一条家族规则 → 一条结论。
     *
     * <p>三种 {@code kind} 必须走出不同形状：{@code conflict} 出选择，{@code coexist-hint} 只提示，
     * {@code dependency} <b>不出结论</b>——「iris 硬依赖 sodium」不是互斥，写成互斥就是替模组作者改了话。
     */
    private static ArbitrationFinding familyFinding(
            CompatFamilies.Rule rule, List<String> present, Case input) {
        List<ArbitrationFinding.Side> sides = new ArrayList<>();
        List<String> identities = new ArrayList<>();
        List<String> evidence = new ArrayList<>();
        char id = 'a';
        // 一个 jar 声明多个成员时只算一侧：`embeddium` 的 jar 同时声明 `rubidium`，
        // 按 modId 分侧会给玩家一个「留 embeddium、去掉 rubidium」的选项，而那是同一个文件，做不出来。
        for (List<String> group : groupByArtifact(present, input.artifacts())) {
            List<String> artifacts = artifactsProviding(group, input.artifacts());
            identities.addAll(identitiesOf(artifacts, group, input.artifacts()));
            sides.add(new ArbitrationFinding.Side(
                    String.valueOf(id++),
                    String.join("+", group),
                    group,
                    artifacts,
                    DependencyClosure.dependents(group, input.artifacts())));
            evidence.add("member=" + String.join("+", group) + " artifacts=" + String.join(",", artifacts));
        }
        evidence.add("family=" + rule.family() + " kind=" + rule.kind()
                + " rules=" + input.rules().fingerprint());
        rule.evidence().forEach(line -> evidence.add("census " + line));
        boolean exclusive = rule.kind() == CompatFamilies.Kind.CONFLICT;
        String fingerprint = ArbitrationChoices.fingerprintOf(
                exclusive ? ArbitrationFinding.Kind.FAMILY_EXCLUSIVE : ArbitrationFinding.Kind.FAMILY_WARNING,
                rule.family(),
                input.rules().fingerprint(),
                identities,
                "");
        if (!exclusive) {
            return new ArbitrationFinding(
                    ArbitrationFinding.Kind.FAMILY_WARNING,
                    rule.severity(),
                    rule.family(),
                    "These are all " + rule.family().replace('-', ' ') + " mods: " + String.join(", ", present) + ".",
                    "They can load together, but they do the same job twice: duplicated screens, duplicated data, "
                            + "or one of them silently doing nothing.",
                    evidence,
                    "Nothing has to be removed. Keep them all if you want; this line is here so you know why you "
                            + "see duplicates in game.",
                    AttributionTable.Debt.MOD_CONFLICT,
                    sides,
                    ArbitrationFinding.Options.WARN_ONLY,
                    fingerprint);
        }
        return new ArbitrationFinding(
                ArbitrationFinding.Kind.FAMILY_EXCLUSIVE,
                rule.severity(),
                rule.family(),
                "Only one " + rule.family().replace('-', ' ') + " can load: " + String.join(", ", present) + ".",
                "Each of them replaces the same part of the game. With two installed, one overwrites the other's "
                        + "classes and the survivor behaves wrongly instead of failing cleanly.",
                evidence,
                "Choose the one you want to keep. The others, and the mods that require them, are moved to "
                        + "mods/unimute-disabled with a restore manifest.",
                AttributionTable.Debt.MOD_CONFLICT,
                sides,
                ArbitrationFinding.Options.CHOOSE_ONE,
                fingerprint);
    }

    // ---------------------------------------------------------------- 制品自己声明的 breaks

    /**
     * 描述符里的 {@code breaks} / {@code CONFLICTS}：模组作者写下的不兼容，证据等级最高。
     *
     * <p>版本条件按「不去求值、只留痕」处理：求值器在 {@code depend/} 包内，仲裁拿不到；
     * 拿不到的结论不许写成「一定冲突」，所以每一条都带一行 {@code version-condition-unchecked}。
     */
    private static List<ArbitrationFinding> declaredBreaks(Case input) {
        List<ArbitrationFinding> findings = new ArrayList<>();
        for (ArbitrationArtifact artifact : input.artifacts()) {
            for (ArbitrationArtifact.Member member : artifact.members()) {
                for (ArbitrationArtifact.Break declared : member.breaks()) {
                    List<String> targets = artifactsProviding(List.of(declared.modId()), input.artifacts());
                    if (targets.isEmpty()) {
                        continue;
                    }
                    findings.add(breaksFinding(member, artifact, declared, targets, input));
                }
            }
        }
        return findings;
    }

    private static ArbitrationFinding breaksFinding(
            ArbitrationArtifact.Member member,
            ArbitrationArtifact artifact,
            ArbitrationArtifact.Break declared,
            List<String> targets,
            Case input) {
        List<String> targetModIds = new ArrayList<>();
        for (String target : targets) {
            targetModIds.addAll(findArtifact(target, input.artifacts()).modIds());
        }
        List<ArbitrationFinding.Side> sides = List.of(
                new ArbitrationFinding.Side(
                        "a",
                        member.modId(),
                        List.of(member.modId()),
                        List.of(artifact.fileName()),
                        DependencyClosure.dependents(List.of(member.modId()), input.artifacts())),
                new ArbitrationFinding.Side(
                        "b",
                        String.join(",", targetModIds),
                        targetModIds,
                        targets,
                        DependencyClosure.dependents(targetModIds, input.artifacts())));
        List<String> identities = new ArrayList<>();
        identities.add(artifact.identityOf(member));
        identities.addAll(identitiesOf(targets, targetModIds, input.artifacts()));
        String condition = declared.versionRange().isBlank() ? "none" : declared.versionRange();
        List<String> evidence = List.of(
                "declared_by=" + artifact.fileName(),
                "declares_breaks=" + declared.modId() + " range=" + condition
                        + (declared.source().isEmpty() ? "" : " source=" + declared.source()),
                "present=" + String.join(",", targets),
                "version-condition-unchecked range=" + condition
                        + "：版本求值器未接进仲裁，本行只陈述「谁声明了和谁不兼容」");
        String fingerprint = ArbitrationChoices.fingerprintOf(
                ArbitrationFinding.Kind.BREAKS_DECLARED, member.modId(), input.rules().fingerprint(), identities, "");
        return new ArbitrationFinding(
                ArbitrationFinding.Kind.BREAKS_DECLARED,
                CompatFamilies.Severity.CRITICAL,
                member.modId() + " -> " + declared.modId(),
                artifact.fileName() + " declares that it breaks " + declared.modId()
                        + (declared.versionRange().isBlank() ? "." : " (" + declared.versionRange() + ")."),
                "This is the mod author's own declaration, not our guess. Loading both means the author's own "
                        + "compatibility statement is ignored.",
                evidence,
                "Keep one side. The other one, and the mods that require it, are moved to mods/unimute-disabled.",
                AttributionTable.Debt.MOD_CONFLICT,
                sides,
                ArbitrationFinding.Options.CHOOSE_ONE,
                fingerprint);
    }

    // ---------------------------------------------------------------- 全局影响

    private static List<ArbitrationFinding> globalImpacts(Case input, List<String> observations) {
        if (input.surfaces().isEmpty()) {
            observations.add("global-impact-unchecked reason=no-injection-surface：这一路判据本次不生效");
            return List.of();
        }
        InjectionSurface.Overlap overlap = InjectionSurface.overlap(input.surfaces(), input.scope());
        observations.addAll(overlap.notes());
        if (!overlap.referencesAvailable()) {
            observations.add("global-impact-basis=rewrites-only：引用面缺失，「被波及的模组」只覆盖互相改写同一处的情形");
        }
        int threshold = input.rules().globalImpact().threshold();
        Set<String> inBatch = new TreeSet<>();
        input.artifacts().forEach(artifact -> inBatch.add(artifact.fileName()));
        List<ArbitrationFinding> findings = new ArrayList<>();
        List<String> artifacts = new ArrayList<>(overlap.affectedByArtifact().keySet());
        artifacts.sort(Comparator.naturalOrder());
        for (String artifact : artifacts) {
            if (!inBatch.contains(artifact)) {
                observations.add("global-impact-outside-batch artifact=" + artifact
                        + "：注入面里有它，本次启动没装它——移不走的制品不进这一问");
                continue;
            }
            Set<String> affected = new TreeSet<>();
            for (String other : overlap.affectedBy(artifact)) {
                if (inBatch.contains(other)) {
                    affected.add(other);
                } else {
                    observations.add("global-impact-outside-batch artifact=" + other + " victim-of=" + artifact
                            + "：本次没装它，不计入弹片数");
                }
            }
            if (affected.isEmpty()) {
                continue;
            }
            Set<String> blast = new TreeSet<>();
            for (String other : affected) {
                Optional<String> pairing = expectedPairing(artifact, other, input);
                if (pairing.isPresent()) {
                    observations.add("global-impact-expected-pairing artifact=" + artifact + " other=" + other
                            + " reason=" + pairing.get()
                            + "：这一对本来就是配着用的（依赖或同族），共享目标不是「弹片」");
                    continue;
                }
                blast.add(other);
            }
            observations.add("global-impact artifact=" + artifact + " blast=" + blast.size()
                    + " shared=" + affected.size() + " excluded=" + (affected.size() - blast.size())
                    + " threshold=" + threshold + " basis=" + overlap.basis());
            if (blast.size() < threshold) {
                continue;
            }
            findings.add(globalImpactFinding(artifact, blast, overlap, input));
        }
        return findings;
    }

    /**
     * 「这一对本来就是配着用的」：依赖（任一方向，经本批制品可达）或同一互斥家族。
     *
     * <p>为什么要剔掉：iris 按设计就会往 sodium 的类里注入（{@code iris} 还硬依赖 {@code sodium}），
     * 两者共享 26 个目标是<b>设计如此</b>，不是弹片。把这种也算进「留它 / 留玩法」，
     * 玩家会看到一句「在 sodium 和 iris 里选一个」——而那正是唯一正确的装法。
     *
     * <p>同族同理：互斥家族的成员共享目标早就由家族规则判过，再判一次就是同一件事两个结论。
     */
    private static Optional<String> expectedPairing(String ownerFile, String otherFile, Case input) {
        Set<String> ownerMods = findArtifact(ownerFile, input.artifacts()).modIds();
        Set<String> otherMods = findArtifact(otherFile, input.artifacts()).modIds();
        if (dependsOnAny(ownerMods, otherMods, input.artifacts())) {
            return Optional.of("dependency");
        }
        if (dependsOnAny(otherMods, ownerMods, input.artifacts())) {
            return Optional.of("dependency-reverse");
        }
        for (CompatFamilies.Rule rule : input.rules().families()) {
            if (rule.kind() != CompatFamilies.Kind.CONFLICT || !rule.exclusive()) {
                continue;
            }
            if (intersects(ownerMods, rule.members()) && intersects(otherMods, rule.members())) {
                return Optional.of("same-family:" + rule.family());
            }
        }
        return Optional.empty();
    }

    /** {@code from} 里有没有哪个 mod（沿本批制品的 {@code requires} 边、可传递）最终依赖到 {@code targets}。 */
    private static boolean dependsOnAny(Set<String> from, Set<String> targets, List<ArbitrationArtifact> artifacts) {
        Map<String, Set<String>> edges = new HashMap<>();
        for (ArbitrationArtifact artifact : artifacts) {
            for (ArbitrationArtifact.Member member : artifact.members()) {
                edges.computeIfAbsent(member.modId(), key -> new TreeSet<>()).addAll(member.requires());
            }
        }
        Deque<String> queue = new ArrayDeque<>(from);
        Set<String> seen = new HashSet<>(from);
        while (!queue.isEmpty()) {
            String current = queue.poll();
            for (String next : edges.getOrDefault(current, Set.of())) {
                if (targets.contains(next)) {
                    return true;
                }
                if (seen.add(next)) {
                    queue.add(next);
                }
            }
        }
        return false;
    }

    private static boolean intersects(Set<String> one, List<String> other) {
        for (String candidate : other) {
            if (one.contains(candidate)) {
                return true;
            }
        }
        return false;
    }

    private static ArbitrationFinding globalImpactFinding(
            String artifact, Set<String> affected, InjectionSurface.Overlap overlap, Case input) {
        ArbitrationArtifact owner = findArtifact(artifact, input.artifacts());
        List<String> ownerModIds = List.copyOf(owner.modIds());
        List<String> affectedModIds = new ArrayList<>();
        for (String other : affected) {
            affectedModIds.addAll(findArtifact(other, input.artifacts()).modIds());
        }
        List<ArbitrationFinding.Side> sides = List.of(
                new ArbitrationFinding.Side(
                        "it",
                        ownerModIds.isEmpty() ? artifact : String.join(",", ownerModIds),
                        ownerModIds,
                        List.of(artifact),
                        DependencyClosure.dependents(ownerModIds, input.artifacts())),
                new ArbitrationFinding.Side(
                        "gameplay",
                        "affected mods (" + affected.size() + ")",
                        List.copyOf(new TreeSet<>(affectedModIds)),
                        List.copyOf(new TreeSet<>(affected)),
                        DependencyClosure.dependents(affectedModIds, input.artifacts())));
        List<String> identities = new ArrayList<>();
        identities.addAll(identitiesOf(List.of(artifact), ownerModIds, input.artifacts()));
        identities.addAll(identitiesOf(List.copyOf(affected), affectedModIds, input.artifacts()));
        List<String> evidence = new ArrayList<>();
        evidence.add("rewrites=" + InjectionSurface.rewriteCount(input.surfaces(), artifact)
                + " affected=" + affected.size() + " basis=" + overlap.basis()
                + " threshold=" + input.rules().globalImpact().threshold());
        evidence.add("affected=" + String.join(",", new TreeSet<>(affected)));
        String fingerprint = ArbitrationChoices.fingerprintOf(
                ArbitrationFinding.Kind.GLOBAL_IMPACT,
                artifact,
                input.rules().fingerprint(),
                identities,
                ArbitrationChoices.overlapFingerprint(affected));
        return new ArbitrationFinding(
                ArbitrationFinding.Kind.GLOBAL_IMPACT,
                input.rules().globalImpact().severity(),
                artifact,
                artifact + " rewrites " + InjectionSurface.rewriteCount(input.surfaces(), artifact)
                        + " shared target(s) that " + affected.size() + " other mods depend on.",
                "This is not a duplicate feature, it is blast radius: everything that touches those targets is "
                        + "rewritten under its feet and usually fails later with an unrelated-looking crash.",
                evidence,
                "Keep it and the " + affected.size() + " affected mods are moved out; keep your gameplay and this "
                        + "one is moved out. There is no third option on purpose.",
                AttributionTable.Debt.MOD_CONFLICT,
                sides,
                ArbitrationFinding.Options.KEEP_IT_OR_GAMEPLAY,
                fingerprint);
    }

    // ---------------------------------------------------------------- 依赖问题

    private static List<ArbitrationFinding> dependencyProblems(Case input) {
        List<ArbitrationFinding> findings = new ArrayList<>();
        for (LoadRefusal refusal : input.dependencyRefusals()) {
            findings.add(dependencyFinding(refusal, input));
        }
        return findings;
    }

    private static ArbitrationFinding dependencyFinding(LoadRefusal refusal, Case input) {
        List<String> participants = switch (refusal.attribution()) {
            case Attribution.ConflictWitness witness -> witness.minimalConflictSet();
            case Attribution.SingleModArtifact single -> List.of(single.modId());
            case Attribution.LoaderInternal internal ->
                List.of(internal.loaderComponent());
        };
        List<ArbitrationFinding.Side> sides = new ArrayList<>();
        char id = 'a';
        for (String participant : participants) {
            List<String> artifacts = artifactsProviding(List.of(participant), input.artifacts());
            sides.add(new ArbitrationFinding.Side(
                    String.valueOf(id++),
                    participant,
                    List.of(participant),
                    artifacts,
                    DependencyClosure.dependents(List.of(participant), input.artifacts())));
        }
        String what;
        String remedy;
        switch (refusal.code()) {
            case DependencyGraph.CODE_DEPENDENCY_MISSING -> {
                what = "A required dependency is not installed: " + refusal.subject() + ".";
                remedy = "Install the missing mod, or remove the mod that requires it.";
            }
            case DependencyGraph.CODE_DEPENDENCY_CONFLICT -> {
                what = "Two mods declare each other incompatible: " + refusal.subject() + ".";
                remedy = "Keep one of them; the pair cannot be loaded together.";
            }
            case DependencyGraph.CODE_DEPENDENCY_CYCLE -> {
                what = "Required dependencies form a cycle: " + refusal.subject() + ".";
                remedy = "Remove one mod from the cycle; none of them can load first.";
            }
            case DependencyGraph.CODE_PROVIDES_IMPERSONATES -> {
                what = "One mod claims another mod's real id: " + refusal.subject() + ".";
                remedy = "Remove one of the two; both are registered under the same identity.";
            }
            default -> {
                what = "A dependency declaration cannot be satisfied: " + refusal.subject() + ".";
                remedy = "Use a version that matches the declared range, or remove the mod that requires it.";
            }
        }
        return new ArbitrationFinding(
                ArbitrationFinding.Kind.DEPENDENCY_PROBLEM,
                CompatFamilies.Severity.CRITICAL,
                refusal.subject(),
                what,
                "Loading anyway would hand the mod a missing or wrong version; it would fail later, far from the cause.",
                List.of(dev.unimute.failure.RefusalLine.fields()
                        .code(refusal.code()).clause(refusal.clause()).detail(refusal.detail()).render()),
                remedy,
                AttributionTable.Debt.MOD_CONFLICT,
                sides,
                ArbitrationFinding.Options.BLOCKED,
                "");
    }

    // ---------------------------------------------------------------- 共用小工具

    /** 把命中的成员按所在制品归组：同一份文件里的成员合成一侧，顺序确定。 */
    private static List<List<String>> groupByArtifact(List<String> present, List<ArbitrationArtifact> artifacts) {
        java.util.LinkedHashMap<String, List<String>> byArtifact = new java.util.LinkedHashMap<>();
        for (String modId : present) {
            for (ArbitrationArtifact artifact : artifacts) {
                if (artifact.modIds().stream().anyMatch(id -> id.equalsIgnoreCase(modId))) {
                    byArtifact.computeIfAbsent(artifact.fileName(), key -> new ArrayList<>()).add(modId);
                }
            }
        }
        List<List<String>> groups = new ArrayList<>();
        for (List<String> group : byArtifact.values()) {
            group.sort(Comparator.naturalOrder());
            groups.add(List.copyOf(group));
        }
        return List.copyOf(groups);
    }

    private static List<String> artifactsProviding(List<String> modIds, List<ArbitrationArtifact> artifacts) {
        Set<String> wanted = new TreeSet<>();
        modIds.forEach(modId -> wanted.add(modId.toLowerCase(Locale.ROOT)));
        List<String> found = new ArrayList<>();
        for (ArbitrationArtifact artifact : artifacts) {
            for (String modId : artifact.modIds()) {
                if (wanted.contains(modId.toLowerCase(Locale.ROOT))) {
                    found.add(artifact.fileName());
                    break;
                }
            }
        }
        found.sort(Comparator.naturalOrder());
        return List.copyOf(found);
    }

    private static List<String> identitiesOf(
            List<String> artifactNames, List<String> modIds, List<ArbitrationArtifact> artifacts) {
        Set<String> wanted = new TreeSet<>();
        modIds.forEach(modId -> wanted.add(modId.toLowerCase(Locale.ROOT)));
        List<String> identities = new ArrayList<>();
        for (String name : artifactNames) {
            ArbitrationArtifact artifact = findArtifact(name, artifacts);
            for (ArbitrationArtifact.Member member : artifact.members()) {
                if (wanted.isEmpty() || wanted.contains(member.modId().toLowerCase(Locale.ROOT))) {
                    identities.add(artifact.identityOf(member));
                }
            }
        }
        return List.copyOf(identities);
    }

    private static ArbitrationArtifact findArtifact(String fileName, List<ArbitrationArtifact> artifacts) {
        return artifacts.stream()
                .filter(artifact -> artifact.fileName().equals(fileName))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException(
                        "仲裁输入里没有制品 " + fileName + "：能算出结论却找不到文件，那是接线错，不是模组的问题"));
    }

    /** 参与本次仲裁的全部身份（报告与指纹复核用）。 */
    public static Set<String> identities(Case input) {
        Set<String> identities = new TreeSet<>();
        input.artifacts().forEach(artifact -> identities.addAll(artifact.identities()));
        return identities;
    }

}
