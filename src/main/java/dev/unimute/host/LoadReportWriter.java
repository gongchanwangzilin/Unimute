package dev.unimute.host;

import dev.unimute.failure.Attribution;
import dev.unimute.failure.CapabilityGapCodes;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.LoadReport;
import dev.unimute.inject.InjectionDetails;
import dev.unimute.inject.InjectionEngine;
import dev.unimute.ir.UmIr;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

/**
 * 启动结束时把本次加载报告落到 {@code <gameDir>/unimute-report.json}。
 *
 * <p>这是 {@link LoadReport} 的第二个出口（第一个是启动摘要里「本次加载我们放弃了什么」那一节）：
 * 摘要会滚出屏幕，文件不会。L6 的 Mods 屏读的是同一个对象、同一个 shape，不许各自再数一遍。
 *
 * <p>四件事写死在这里，各只有一份实现：
 *
 * <ol>
 *   <li><b>制品行的 {@code name} 是模组 id</b>（{@code create}、{@code sodium}），不是 jar 文件名——
 *       报表是给玩家看的，文件名（{@code create-1.20.1-0.5.1.f.jar}）读不出「哪个模组」。
 *       进运行期那一侧取 {@code UmIr.Identity#id()}（schema 保证非空）；被拒那一侧取
 *       {@link Attribution.SingleModArtifact#modId()}（元数据缺失时它本身就是制品标识），
 *       两者都拿不到时用 {@code 未声明 id（<jar 文件名>）}，不许留空、不许编一个。</li>
 *   <li><b>{@code REFUSED} 严格等于「没进运行期」</b>：写 {@code REFUSED} 而该制品其实被交给了加载器，
 *       就直接抛（{@link #write} 里的不变式）。反过来，被拒的制品必须占一行——报表里缺席等于把拒绝藏起来。</li>
 *   <li><b>写不出来不阻断启动</b>：报告是游戏跑完之后给人读的辅助产物，拿一次成功启动换一份文件是拿大换小。
 *       但绝不静默：码、路径、原因一起进台账（{@link HostFailure#REPORT_WRITE_FAILED}）。</li>
 *   <li><b>拿不到 gameDir 就不写</b>：只按透传参数取 {@code --gameDir}，与
 *       {@code dev.unimute.boot.UnimuteEntry} 同一取法，不替玩家猜目录。</li>
 * </ol>
 *
 * <p>依赖方向：本类只读 {@code failure/**} 的模型与注入层的装配结果，反向不成立。
 */
public final class LoadReportWriter {

    /** 报告文件名：放在游戏目录根下，玩家反馈时直接附加。 */
    public static final String FILE_NAME = "unimute-report.json";

    /** 启动参数里游戏目录的旗标：原版 profile 与 {@code UnimuteEntry} 用的是同一个拼写。 */
    public static final String GAME_DIR_FLAG = "--gameDir";

    /** 取不到模组 id 时的可读形态前缀，完整形态见 {@link #undeclaredId(String)}。 */
    public static final String UNDECLARED_ID_PREFIX = "未声明 id";

    /** 来源格式标识：与三个转换器写进 {@code UmIr.Mod#sourceLoader()} 的那三个串一致。 */
    private static final String LOADER_FABRIC = "fabric";
    private static final String LOADER_FORGE = "forge";
    private static final String LOADER_NEOFORGE = "neoforge";

    private LoadReportWriter() {}

    /**
     * 从透传的启动参数里取 {@code --gameDir}。
     *
     * <p>取法与 {@code UnimuteEntry#valueAfter} 逐字一致：第一个出现处紧随的一项。旗标缺席、
     * 后面没有值、值是空白，都算缺席——不猜 {@code "."}，也不替玩家造一个目录。
     *
     * @param gameArgs 原样透传给游戏主类的参数
     * @return 游戏目录；取不到时为空
     */
    public static Optional<Path> gameDirOf(List<String> gameArgs) {
        Objects.requireNonNull(gameArgs, "gameArgs");
        int index = gameArgs.indexOf(GAME_DIR_FLAG);
        if (index < 0 || index + 1 >= gameArgs.size()) {
            return Optional.empty();
        }
        String value = gameArgs.get(index + 1);
        if (value.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(Path.of(value));
    }

    /**
     * 已经进入运行期的制品 → 每件制品一行。
     *
     * <p>逐条明细来自三处、各按制品分：注入台账（按 Mixin 声明类归到声明它的制品）、
     * 它真的执行过的入口点、以及宿主没有承载的声明（{@link HostRunner.Gap}）。注入那一栏复用
     * {@link InjectionDetails}，状态映射与「空台账等于未观察」都在那边，这里不写第二份判据。
     *
     * @param mods             这次真的交给加载器的制品（预检放行的全部）
     * @param injectionLedger  注入台账原样：宿主自有注入源（{@code TitleScreenHook}/{@code BootstrapHook}）
     *                         不属于任何模组，不占制品行，它们的状态在启动摘要的 {@code injection} 行里
     * @param entrypointsByMod 模组 id → 真的执行过的入口点（{@code 类#方法描述符}）
     * @param entrypoints      每个入口点的结局（{@link PendingEntrypoints#outcomesSnapshot()}）：
     *                         跑过、跑败带它自己的码、登记了没跑三档由登记簿定，
     *                         报表不另算一遍
     * @param gaps             宿主没有承载的声明
     */
    public static LoadReport delivered(
            List<UmIr.Mod> mods,
            List<InjectionEngine.LedgerEntry> injectionLedger,
            List<PendingEntrypoints.EntrypointOutcome> entrypoints,
            List<HostRunner.Gap> gaps) {
        Objects.requireNonNull(mods, "mods");
        Objects.requireNonNull(injectionLedger, "injectionLedger");
        Objects.requireNonNull(entrypoints, "entrypoints");
        Objects.requireNonNull(gaps, "gaps");
        Map<String, String> artifactOfMixin = new LinkedHashMap<>();
        for (UmIr.Mod mod : mods) {
            for (UmIr.MixinConfig config : mod.mixins()) {
                for (UmIr.MixinClass mixin : config.mixins()) {
                    artifactOfMixin.put(mixin.className(), artifactNameOf(mod));
                }
            }
        }
        Map<String, List<InjectionEngine.LedgerEntry>> injectionByArtifact = new LinkedHashMap<>();
        for (InjectionEngine.LedgerEntry entry : injectionLedger) {
            String artifact = artifactOfMixin.get(entry.mixinClass());
            if (artifact != null) {
                injectionByArtifact
                        .computeIfAbsent(artifact, unused -> new ArrayList<>())
                        .add(entry);
            }
        }
        List<LoadReport.Artifact> artifacts = new ArrayList<>();
        for (UmIr.Mod mod : mods) {
            String name = artifactNameOf(mod);
            List<LoadReport.Detail> details = new ArrayList<>();
            try {
                addDetailsOf(mod, name, injectionByArtifact, entrypoints, gaps, details);
                artifacts.add(artifactOf(name, loaderOf(mod.sourceLoader()), details, identityOf(mod)));
            } catch (RuntimeException broken) {
                // 「描述这次加载」失败，不许等于「这次加载不发生」。
                // 真实事故：台账里一条配置级拒绝（`targetClass` 为空）让 Detail 的不变式抛出来，
                // 于是整次启动被归成 INTERNAL_DEFECT，玩家看到游戏起不来——真因是一行报表没拼出来。
                // 这一件留下自证，其余制品照旧出报表；台账本身不合规由产出侧修，两边都要有。
                //
                // **已经拼出来的明细不许丢**：此前这里整份替换成「报表缺陷」一行，于是台账里一条未登记的码
                // 就把这一件其余所有注入明细一起吞掉（sodium 那 30 条拒绝、refused=60 全落进这个洞）。
                // 现在把缺陷行**追加**在已拼出的明细之后：能读的照旧能读，坏掉的那一条自己占一行。
                details.add(reportDefect(name, broken));
                artifacts.add(new LoadReport.Artifact(
                        name,
                        loaderOf(mod.sourceLoader()),
                        LoadReport.Verdict.PARTIALLY_EFFECTIVE,
                        List.copyOf(details)));
            }
        }
        return new LoadReport(artifacts);
    }

    /** 一件制品的明细：注入台账、入口点结局、宿主缺口，三档分开落账。 */
    private static void addDetailsOf(
            UmIr.Mod mod,
            String name,
            Map<String, List<InjectionEngine.LedgerEntry>> injectionByArtifact,
            List<PendingEntrypoints.EntrypointOutcome> entrypoints,
            List<HostRunner.Gap> gaps,
            List<LoadReport.Detail> details) {
            int declaredMixinClasses = 0;
            for (UmIr.MixinConfig config : mod.mixins()) {
                declaredMixinClasses += config.mixins().size();
            }
            details.addAll(InjectionDetails.of(
                    new InjectionEngine.Outcome(Map.of(), injectionByArtifact.getOrDefault(name, List.of())),
                    declaredMixinClasses));
            // 入口点这一维：声明的逐个落账——执行过是正例，没声明是「不适用」（正面事实），
            // 声明了却没执行必须带码记成负例。三档分开的理由与注入那一维完全相同：
            // 「没声明」与「我们没跑到」混一个值，读者会去查一个并不存在的缺口。
            // 对齐用的键两侧必须是同一个拼法：这里早先按「类#方法」建声明键、结局那边带着描述符，
            // 于是跑成功的入口点同时落一条 APPLIED 与一条「没跑到」的假债，健康制品被判成部分生效。
            List<PendingEntrypoints.EntrypointOutcome> modOutcomes = new ArrayList<>();
            for (PendingEntrypoints.EntrypointOutcome outcome : entrypoints) {
                if (outcome.modId().equals(mod.mod().id())) {
                    modOutcomes.add(outcome);
                }
            }
            Set<String> declaredEntrypoints = new LinkedHashSet<>();
            for (UmIr.Entrypoint entrypoint : mod.entrypoints()) {
                declaredEntrypoints.add(entrypointKey(entrypoint));
            }
            Set<String> reportedEntrypoints = new LinkedHashSet<>();
            for (PendingEntrypoints.EntrypointOutcome outcome : modOutcomes) {
                reportedEntrypoints.add(outcome.entrypoint());
                details.add(entrypointDetail(outcome));
            }
            for (String declared : declaredEntrypoints) {
                if (!reportedEntrypoints.contains(declared)) {
                    details.add(new LoadReport.Detail(
                            LoadReport.Kind.ENTRYPOINT,
                            "入口点 " + declared,
                            LoadReport.StepStatus.NOT_DISPATCHED,
                            dev.unimute.failure.Refusals.ENTRYPOINT_NOT_REACHED,
                            "这件制品声明了这个入口点，本次启动连登记都没到它；码只陈述这个事实，原因由同一制品上更具体的明细去说"));
                }
            }
            if (declaredEntrypoints.isEmpty() && modOutcomes.isEmpty()) {
                details.add(new LoadReport.Detail(
                        LoadReport.Kind.ENTRYPOINT,
                        "（本制品未声明入口点）",
                        LoadReport.StepStatus.NOT_APPLICABLE,
                        null,
                        "本制品没有声明任何入口点，这一维对它不适用（不是「我们没跑到」）"));
            }
            for (HostRunner.Gap gap : gaps) {
                if (gap.modId().equals(mod.mod().id())) {
                    details.add(new LoadReport.Detail(
                            LoadReport.Kind.GAP,
                            gap.declaration(),
                            LoadReport.StepStatus.GAP,
                            gap.code(),
                            "宿主没有承载这条声明，它对这个模组的那部分功能没有生效"));
                }
            }
    }

    /**
     * 报表装配自身失败的那一行：归**加载器缺陷**，并且必须自己出现在报表与「放弃了什么」那一节里。
     *
     * <p>名字取 {@code reportDefect} 是刻意的：它是静态检查认的失败汇，所以这里既不是空 catch、
     * 也不是「降级为默认值」——失败留下了一条带码的明细。
     */
    private static LoadReport.Detail reportDefect(String artifact, RuntimeException broken) {
        StackTraceElement[] frames = broken.getStackTrace();
        return new LoadReport.Detail(
                LoadReport.Kind.INJECTION,
                "（报表装配失败）",
                LoadReport.StepStatus.GAP,
                dev.unimute.failure.CrashDiagnostic.CODE,
                artifact + " 的报表行拼不出来：" + broken + "；首帧 "
                        + (frames.length == 0 ? "?" : frames[0])
                        + "。台账已经产出、加载照常进行，失败的只是把它写成一行报表");
    }

    /**
     * 组模式：**已放行的制品只占一行**，被逐条拒绝的声明并进同一行的明细里。
     *
     * <p>真机 A 组实测的缺陷：两件附属 + 本体一次加载，绑定阶段有逐条失败，装配时先把放行的那几件
     * 出了一遍行（{@link #delivered}），再走整批拒绝那一路（{@link #refused}）——而后者按「每一件都被拒」
     * 给**所有** jar 都开了一行，于是同一件制品在一份报表里出现两次，
     * {@code LoadReport} 的不变式直接抛 {@code IllegalArgumentException}，整份报表退回
     * 「每件一行 INTERNAL_DEFECT」的托底。这不是冲突，是我们自己的记账 bug。
     *
     * <p>处置按两条轴分开：这件制品**已经进了运行期**（它在 {@code delivered} 里），所以它的拒绝明细记
     * {@code GAP}——{@code REFUSED} 严格等于「没进运行期」，并把那一行折成
     * {@code PARTIALLY_EFFECTIVE}；真正没进运行期的那些（报表里没有同名行）照旧各占一行 {@code REFUSED}。
     * 一条都归不到任何制品的拒绝不许丢：它们合成一行「未归属」，条数与首条原文都写在里面。
     *
     * @param delivered 已经出好的、放行制品的报表
     * @param refusals  组模式里逐条被拒的声明（这些制品**已放行**）
     */
    public static LoadReport withPartialRefusals(LoadReport delivered, List<LoadRefusal> refusals) {
        Objects.requireNonNull(delivered, "delivered");
        Objects.requireNonNull(refusals, "refusals");
        Map<String, List<LoadReport.Detail>> merge = new LinkedHashMap<>();
        Map<String, LoadReport.Loader> loaders = new LinkedHashMap<>();
        for (LoadReport.Artifact artifact : delivered.artifacts()) {
            loaders.put(artifact.name(), artifact.loader());
        }
        List<LoadRefusal> unplaced = new ArrayList<>();
        for (LoadRefusal refusal : refusals) {
            List<String> hits = identitiesOf(refusal).stream().filter(loaders::containsKey).toList();
            if (hits.isEmpty()) {
                unplaced.add(refusal);
                continue;
            }
            for (String hit : hits) {
                merge.computeIfAbsent(hit, unused -> new ArrayList<>()).add(partialRefusalDetail(refusal));
            }
        }
        List<LoadReport.Artifact> artifacts = new ArrayList<>();
        for (LoadReport.Artifact artifact : delivered.artifacts()) {
            List<LoadReport.Detail> extra = merge.get(artifact.name());
            if (extra == null || extra.isEmpty()) {
                artifacts.add(artifact);
                continue;
            }
            List<LoadReport.Detail> details = new ArrayList<>(artifact.details());
            details.addAll(extra);
            artifacts.add(new LoadReport.Artifact(artifact.name(), artifact.loader(),
                    LoadReport.Artifact.deriveDelivered(details), List.copyOf(details)));
        }
        if (!unplaced.isEmpty()) {
            List<LoadReport.Detail> details = new ArrayList<>();
            for (LoadRefusal refusal : unplaced) {
                details.add(new LoadReport.Detail(
                        LoadReport.Kind.ARTIFACT,
                        dev.unimute.failure.RefusalLine.fields()
                                .clause(refusal.clause()).subject(refusal.subject()).render(),
                        LoadReport.StepStatus.NOT_DISPATCHED,
                        refusal.code(),
                        refusal.detail()));
            }
            artifacts.add(new LoadReport.Artifact(
                    "（未归属的逐条拒绝）" + unplaced.size() + " 条",
                    LoadReport.Loader.UNKNOWN,
                    LoadReport.Verdict.REFUSED,
                    List.copyOf(details)));
        }
        return new LoadReport(artifacts);
    }

    /** 一条「已放行的制品里被拒的声明」：记 GAP，不记 REFUSED——REFUSED 严格等于没进运行期。 */
    private static LoadReport.Detail partialRefusalDetail(LoadRefusal refusal) {
        return new LoadReport.Detail(
                LoadReport.Kind.ARTIFACT,
                dev.unimute.failure.RefusalLine.fields()
                        .clause(refusal.clause()).subject(refusal.subject()).render(),
                LoadReport.StepStatus.GAP,
                refusal.code(),
                refusal.detail() + "（制品已放行：这条声明没有落地，其余照常加载）");
    }

    /**
     * 一件制品的报表行拼不出来时它占的那一行：制品仍在报表里，不许缺席。
     *
     * <p>结论写死 {@code PARTIALLY_EFFECTIVE}，不许由明细推：这一件**已经进了运行期**（它在
     * {@code delivered} 名单里），只是账算不出来。推出来的结论会是 {@code REFUSED}，而
     * {@code REFUSED} 严格等于「没进运行期」——那样写盘那一步的不变式会立刻抛，等于换个地方把启动打死。
     */
    private static LoadReport.Artifact unassembledArtifact(UmIr.Mod mod, LoadReport.Detail defect) {
        return new LoadReport.Artifact(
                artifactNameOf(mod),
                loaderOf(mod.sourceLoader()),
                LoadReport.Verdict.PARTIALLY_EFFECTIVE,
                List.of(defect));
    }

    /**
     * 整份报表都装配不出来时的托底：**每件制品仍占一行**，各带一条报表侧自证。
     *
     * <p>只在 {@code delivered} 的逐件兜底也失效时才会走到这里（例如报表模型构造本身拒绝）。
     * 它存在的理由只有一个：报告拼不出来是我们自己的缺陷，不该让玩家连游戏都进不去。
     */
    public static LoadReport reportDefect(RuntimeException broken, List<UmIr.Mod> mods) {
        List<LoadReport.Artifact> artifacts = new ArrayList<>();
        for (UmIr.Mod mod : mods) {
            artifacts.add(unassembledArtifact(mod, reportDefect(artifactNameOf(mod), broken)));
        }
        return new LoadReport(artifacts);
    }

    /** 入口点的唯一键：{@code 类名#方法名+描述符}。两侧照这一个拼法，才不会一半带描述符、一半不带。 */
    static String entrypointKey(UmIr.Entrypoint entrypoint) {
        return entrypoint.className() + "#" + entrypoint.methodName() + entrypoint.descriptor();
    }

    /**
     * 一条入口点结局 → 一行明细。
     *
     * <p>失败那一档带的是<b>它自己的码</b>（{@code ENTRYPOINT_UNEXPECTED_FAILURE} 之类），不是笼统的
     * 「没跑到」：码是玩家与我们唯一能据以判断「为什么少了功能」的东西，报表里把它换成一句通用话，
     * 等于把那次失败的原因丢在日志里、报表上留个坑。
     */
    private static LoadReport.Detail entrypointDetail(PendingEntrypoints.EntrypointOutcome outcome) {
        return switch (outcome.state()) {
            case RAN -> new LoadReport.Detail(
                    LoadReport.Kind.ENTRYPOINT,
                    "入口点 " + outcome.entrypoint(),
                    LoadReport.StepStatus.APPLIED,
                    null,
                    "登记后由原版引导的返回点触发，真的执行过（slot=" + outcome.slot() + "）");
            case FAILED -> new LoadReport.Detail(
                    LoadReport.Kind.ENTRYPOINT,
                    "入口点 " + outcome.entrypoint(),
                    LoadReport.StepStatus.NOT_DISPATCHED,
                    outcome.code(),
                    "这个入口点执行时失败，码是它自己的失败形态（slot=" + outcome.slot() + "）");
            case DEFERRED -> new LoadReport.Detail(
                    LoadReport.Kind.ENTRYPOINT,
                    "入口点 " + outcome.entrypoint(),
                    LoadReport.StepStatus.NOT_DISPATCHED,
                    dev.unimute.failure.Refusals.ENTRYPOINT_NOT_REACHED,
                    "登记了但本次没有执行（同一制品前面有入口点失败就停下来了，slot=" + outcome.slot() + "）");
        };
    }

    /**
     * 被卡在加载之前的制品 → 每件一行 {@code REFUSED}。
     *
     * <p>行来自「这次到底被要求加载了什么」而不是「拒绝记录里写了什么」：拒绝记录的 subject 形态太杂
     * （制品名、模组 id、{@code "a,b"} 最小冲突集、{@code "mod -> dep"}），拿它直接当制品身份会造出
     * 不存在的制品。所以先按制品建行，再用每条拒绝记录自己的归因（{@link Attribution}）去找它该挂在哪一行：
     *
     * <ul>
     *   <li>{@link Attribution.SingleModArtifact}：挂在它的 {@code modId} 那一行；</li>
     *   <li>{@link Attribution.ConflictWitness}：冲突是双向的，挂在最小冲突集的每一行；</li>
     *   <li>{@link Attribution.LoaderInternal}：按 subject 找行（{@code refuseIncompleteConversion}
     *       之类把制品文件名写在 subject 里），找不到就落进「随整批被拒」那一行。</li>
     * </ul>
     *
     * <p>没有一条拒绝记录点名、而确实没进运行期的制品，仍然占一行：码
     * {@link HostFailure#ARTIFACT_REFUSED_WITH_LOAD}，写明这是「不部分加载」口径造成的结局。
     *
     * @param refusals  加载被拒绝时的全部记录（定序）
     * @param converted 已经转换成功的制品（转换阶段就失败时为空）：用来把制品文件名对回模组 id
     * @param modJars   这次被要求加载的制品：报表的行集合由它定，不由拒绝记录定
     */
    public static LoadReport refused(List<LoadRefusal> refusals, List<UmIr.Mod> converted, List<Path> modJars) {
        Objects.requireNonNull(refusals, "refusals");
        if (refusals.isEmpty()) {
            // 空集合不是一次拒绝。走这一路会把每一件都盖上 REFUSED + 「本次加载整体拒绝」，
            // 而事实是「一件都没被交给加载器」——那是两件不同的事，混起来就是项目明令禁止的
            // 「没跑起来记成被拒绝」。那种结局走 {@link #nothingAssembled}。
            throw new IllegalArgumentException(
                    "空拒绝集合不是一次拒绝：一件都没装配出来时走 nothingAssembled(code, detail)，"
                            + "不许把空集合摊成「每件都拒」");
        }
        Objects.requireNonNull(converted, "converted");
        Objects.requireNonNull(modJars, "modJars");
        Rows rows = rowsOf(converted, modJars);
        Map<String, List<LoadReport.Detail>> detailRows =
                detailsOfRow(refusals, rows, LoadReport.Kind.ARTIFACT, LoadReport.StepStatus.REFUSED);
        List<LoadReport.Artifact> artifacts = new ArrayList<>();
        for (Map.Entry<String, LoadReport.Loader> row : rows.loaders().entrySet()) {
            List<LoadReport.Detail> details = detailRows.getOrDefault(row.getKey(), List.of());
            if (details.isEmpty()) {
                details = List.of(new LoadReport.Detail(
                        LoadReport.Kind.ARTIFACT,
                        row.getKey(),
                        LoadReport.StepStatus.REFUSED,
                        HostFailure.ARTIFACT_REFUSED_WITH_LOAD,
                        "本次加载整体拒绝（CLS-006：转换要么完整要么拒绝，不部分加载），这一件没有单独的责任记录；"
                                + firstRefusalLine(refusals)));
            }
            // 结论由明细推出，不是在这里填一个字面量：填值的人可以填错，推导不会。
            // 这一路每一件都没进运行期，所以推出 REFUSED 是唯一合法的结果；推出别的值说明
            // 明细里混进了「生效」的记录，那份报表自相矛盾——自相矛盾的报表比没有报表更糟。
            LoadReport.Verdict verdict = LoadReport.Artifact.deriveVerdict(details);
            if (verdict != LoadReport.Verdict.REFUSED) {
                throw new IllegalStateException("整批拒绝时报到 " + row.getKey() + " 的结论是 " + verdict
                        + "：这一路每一件都没进运行期，明细只能推出 REFUSED；"
                        + "推出别的值说明明细里混进了「生效」的记录（L1 的不变式：REFUSED 严格等于没进运行期）");
            }
            artifacts.add(new LoadReport.Artifact(row.getKey(), row.getValue(), verdict, details));
        }
        return new LoadReport(artifacts);
    }

    /**
     * 绑定阶段的失败（{@code game-binding}：同模组重复注册 / 重复订阅 / 重复客户端钩子）挂到**已经进运行期**的那一行上。
     *
     * <p><b>为什么它们不能走 {@link #refused}</b>：那条通道的每一行都是 {@code REFUSED}，而不变式
     * 「{@code REFUSED} 严格等于没进运行期」（见 {@link #requireRefusedNotDelivered}）会在第一份报告写盘前直接抛——
     * 任何有重复注册的模组都会把整场启动打成 {@code EXIT=3}「加载器崩了」，而真因只是模组自己写重了一条。
     * 这些制品的类加载器早就建好、入口点也早就登记了，它们是**已交付**的。
     *
     * <p>所以结论按两条轴记：落地程度是 {@code PARTIALLY_EFFECTIVE}（这一项没生效，其余照跑），
     * 明细是 {@link LoadReport.Kind#GAP} + {@link LoadReport.StepStatus#GAP}（进缺口台账）。
     * 一条明细三处出口：启动摘要的 {@code abandoned} 一节、{@code unimute-report.json}、Mods 屏，
     * 三处读的是同一个 {@link LoadReport.Detail}，所以「玩家会看到什么」不需要另写一份文案。
     *
     * <p>挂不上任何一行的失败**不吞**：它们原样交回调用方去打（{@code unattached}）。
     * 编一行制品、或塞进别人的行，都会让报表说出不存在的事实。
     *
     * @param delivered 已经按「进运行期」装配好的报表
     * @param refusals  绑定阶段失败（{@code HostRunner.GameBinding#failures()}）
     * @return 合并后的报表 + 没能挂到任何制品行的失败
     */
    public static BindFailures bindingFailures(
            LoadReport delivered, List<LoadRefusal> refusals, List<UmIr.Mod> converted, List<Path> modJars) {
        Objects.requireNonNull(delivered, "delivered");
        Objects.requireNonNull(refusals, "refusals");
        Objects.requireNonNull(converted, "converted");
        Objects.requireNonNull(modJars, "modJars");
        if (refusals.isEmpty()) {
            return new BindFailures(delivered, List.of());
        }
        Rows rows = rowsOf(converted, modJars);
        Map<String, List<LoadReport.Detail>> extra =
                detailsOfRow(refusals, rows, LoadReport.Kind.GAP, LoadReport.StepStatus.GAP);
        Map<String, List<LoadReport.Detail>> detailsByName = new LinkedHashMap<>();
        for (LoadReport.Artifact artifact : delivered.artifacts()) {
            detailsByName.put(artifact.name(), new ArrayList<>(artifact.details()));
        }
        // 挂不上的（这条拒绝点的制品不在这份报表里）不在这里编一行，也不塞给别人：交给调用方去打。
        Set<String> touched = new LinkedHashSet<>();
        for (Map.Entry<String, List<LoadReport.Detail>> addition : extra.entrySet()) {
            List<LoadReport.Detail> details = detailsByName.get(addition.getKey());
            if (details != null) {
                details.addAll(addition.getValue());
                touched.add(addition.getKey());
            }
        }
        List<LoadReport.Artifact> merged = new ArrayList<>();
        for (LoadReport.Artifact artifact : delivered.artifacts()) {
            List<LoadReport.Detail> details = detailsByName.get(artifact.name());
            merged.add(touched.contains(artifact.name())
                    ? new LoadReport.Artifact(
                            artifact.name(),
                            artifact.loader(),
                            LoadReport.Artifact.deriveDelivered(details),
                            details,
                            artifact.identity())
                    : artifact);
        }
        List<LoadRefusal> unattached = new ArrayList<>();
        for (LoadRefusal refusal : refusals) {
            boolean attached = identitiesOf(refusal).stream().anyMatch(touched::contains);
            if (!attached) {
                unattached.add(refusal);
            }
        }
        return new BindFailures(new LoadReport(merged), List.copyOf(unattached));
    }

    /**
     * 一次 {@link #bindingFailures} 的结果：合并后的报表，以及没能挂到任何制品行的失败。
     *
     * @param report     合并后的报表（被挂上的那几件结论变成 {@code PARTIALLY_EFFECTIVE}）
     * @param unattached 没有对应制品行的失败：调用方必须自己打出来，不许静默丢掉
     */
    public record BindFailures(LoadReport report, List<LoadRefusal> unattached) {

        public BindFailures {
            Objects.requireNonNull(report, "bindFailures.report");
            unattached = List.copyOf(Objects.requireNonNull(unattached, "bindFailures.unattached"));
        }
    }

    /** 拒绝记录的身份 → 制品行：{@link #refused} 与 {@link #bindingFailures} 共用同一套映射，不各写一份。 */
    private record Rows(Map<String, LoadReport.Loader> loaders, Map<String, String> rowOf) {}

    private static Rows rowsOf(List<UmIr.Mod> converted, List<Path> modJars) {
        Map<String, UmIr.Mod> convertedByFile = new LinkedHashMap<>();
        for (UmIr.Mod mod : converted) {
            convertedByFile.put(mod.artifact().fileName(), mod);
        }
        Map<String, LoadReport.Loader> loaders = new LinkedHashMap<>();
        Map<String, String> rowOf = new LinkedHashMap<>();
        for (Path jar : modJars) {
            String fileName = jar.getFileName().toString();
            UmIr.Mod mod = convertedByFile.get(fileName);
            String name = mod == null ? undeclaredId(fileName) : artifactNameOf(mod);
            loaders.putIfAbsent(name, mod == null ? LoadReport.Loader.UNKNOWN : loaderOf(mod.sourceLoader()));
            rowOf.put(fileName, name);
            rowOf.put(undeclaredId(fileName), name);
            if (mod != null) {
                rowOf.put(mod.mod().id(), name);
            }
        }
        return new Rows(loaders, rowOf);
    }

    /** 每条拒绝记录按归因找到它该挂的行，并写成一条明细；状态由调用方定（拒绝那一路是 REFUSED，绑定那一路是 GAP）。 */
    private static Map<String, List<LoadReport.Detail>> detailsOfRow(
            List<LoadRefusal> refusals,
            Rows rows,
            LoadReport.Kind kind,
            LoadReport.StepStatus status) {
        Map<String, List<LoadReport.Detail>> detailsOfRow = new LinkedHashMap<>();
        for (LoadRefusal refusal : refusals) {
            Set<String> hit = new LinkedHashSet<>();
            for (String identity : identitiesOf(refusal)) {
                String row = rows.rowOf().get(identity);
                if (row != null) {
                    hit.add(row);
                }
            }
            for (String row : hit) {
                detailsOfRow
                        .computeIfAbsent(row, unused -> new ArrayList<>())
                        .add(new LoadReport.Detail(
                                kind,
                                dev.unimute.failure.RefusalLine.fields()
                                        .clause(refusal.clause()).subject(refusal.subject()).render(),
                                status,
                                refusal.code(),
                                refusal.detail()));
            }
        }
        return detailsOfRow;
    }

    /**
     * 本次**没有装配出任何制品**：没有制品行，一条整体状态（触发它的码 + 原因）。
     *
     * <p>与 {@link #refused} 的分界：那个方法管「装配被拒、且我们知道拒绝记录」；这一条管
     * 「装配根本没走到产物那一步」——启动死在自己的前提上（例如 `HOST_LOADER_UNRESOLVED`）、
     * 或者报告在装配完成前就被取走。这两种情形下，任何一件制品都**没有被交给加载器**，
     * 所以它们不占 REFUSED 那一栏：那会把我们的错误记到每一件模组头上。
     */
    public static LoadReport nothingAssembled(String code, String detail) {
        return new LoadReport(List.of(), java.util.Optional.of(new LoadReport.NothingAssembled(code, detail)));
    }

    /**
     * 写盘。
     *
     * <p><b>不变式先过，再落盘</b>：{@code REFUSED} 严格等于「没进运行期」，所以被写进
     * {@code delivered} 的制品不许以 {@code REFUSED} 出现。不一致直接抛——抛是让错误无处可写，
     * 比加一个给人看的布尔可靠。
     *
     * <p>写盘失败（目录不可建、磁盘不可写、路径被占用）只记一行台账并返回空，不抛：
     * 这份报告发生在游戏已经跑完之后，让它换一次启动失败是拿大换小。码与路径、原因都在那一行里，
     * 所以「这次没有报表」在日志上看得见，不是静默。
     *
     * @param report    本次报表
     * @param delivered 真的被交给加载器的制品名（与报表行的 {@code name} 同一套写法）
     * @param gameDir   游戏目录（{@link #gameDirOf} 的结果）
     * @param ledger    台账行落点（生产是 {@code System.out}，夹具收进列表）
     * @return 落盘的报告路径；写盘失败时为空
     * @throws IllegalStateException 一条 {@code REFUSED} 制品其实被交给了加载器
     */
    /** 不带 phase 的调用点按「主循环已结束」写：这是这条接口出现之前的唯一时刻。 */
    public static Optional<Path> write(
            LoadReport report, Set<String> delivered, Path gameDir, Consumer<String> ledger) {
        return write(report, delivered, gameDir, ledger, Phase.EXITED, null);
    }

    /** 不带摘要的调用点：文件里不写 {@code path}/{@code landing}，读的人看得出这一份没带上它们。 */
    public static Optional<Path> write(
            LoadReport report, Set<String> delivered, Path gameDir, Consumer<String> ledger, Phase phase) {
        return write(report, delivered, gameDir, ledger, phase, null);
    }

    public static Optional<Path> write(
            LoadReport report,
            Set<String> delivered,
            Path gameDir,
            Consumer<String> ledger,
            Phase phase,
            RegistryBridge.Summary survey) {
        Objects.requireNonNull(report, "report");
        Objects.requireNonNull(delivered, "delivered");
        Objects.requireNonNull(gameDir, "gameDir");
        Objects.requireNonNull(ledger, "ledger");
        Objects.requireNonNull(phase, "phase");
        requireRefusedNotDelivered(report, delivered);
        Path target = gameDir.resolve(FILE_NAME);
        try {
            writeWithPhase(report, target, phase, survey);
        } catch (IOException unwritable) {
            reportDefect(
                    HostFailure.REPORT_WRITE_FAILED,
                    "path=" + target.toAbsolutePath() + " reason=" + unwritable,
                    ledger);
            return Optional.empty();
        }
        ledger.accept("report-write ok path=" + target.toAbsolutePath()
                + " artifacts=" + report.artifacts().size() + " phase=" + phase.text());
        return Optional.of(target);
    }

    /**
     * 这份文件是在哪一刻写的：玩家关窗口、强杀、崩在中途时，看这个字段就知道读到的是哪一段。
     *
     * <p>{@code loaded} = 加载阶段已结束、主循环还没开始（此时入口点计数与落地数可能还是 0，那是实情）；
     * {@code exited} = 主循环正常返回，计数补全；{@code shutdown} = 进程结束钩子里补写的最后一份。
     */
    public enum Phase {
        LOADED("loaded"),
        EXITED("exited"),
        SHUTDOWN("shutdown");

        private final String text;

        Phase(String text) {
            this.text = text;
        }

        /** JSON 里的取值；固定小写，不随语言环境变。 */
        public String text() {
            return text;
        }
    }

    /**
     * 写文件：正文仍由 {@link LoadReport#toJson()} 独占（那是明细的唯一来源），本方法只在外面加一个
     * {@code phase} 字段。**不加时间戳**——输出要保持可比，同一份输入必须给出同一个文件。
     */
    private static void writeWithPhase(
            LoadReport report, Path target, Phase phase, RegistryBridge.Summary survey) throws IOException {
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        com.fasterxml.jackson.databind.node.ObjectNode root = report.toJson();
        root.put("phase", phase.text());
        // 条款表取不到时的登记：没有这一栏，读的人分不清「每条 refusal 的 clause 都核对过」与「一条都没核对」。
        // 空数组 = 我们查过、没有缺口；整栏缺席 = 没人问过。两者必须能分开，所以无缺口时也写。
        root.set(
                "clauseGaps",
                new com.fasterxml.jackson.databind.ObjectMapper()
                        .valueToTree(dev.unimute.contract.ClauseRegistry.unavailableGaps()));
        // 同一对象的两处投影：日志那一行里的 path/landing 必须在文件里也读得到，
        // 否则「界面/文件说 X、日志说 Y」这种裂缝又回来了。
        if (survey != null) {
            root.put("path", survey.route().text());
            root.put("landing", survey.landing().text());
        }
        String body = new com.fasterxml.jackson.databind.ObjectMapper()
                .writerWithDefaultPrettyPrinter().writeValueAsString(root);
        // 先写同目录的临时文件再原子替换：`Files.writeString` 直接写目标，进程被强杀（点关闭、强杀、崩溃）
        // 就会在盘上留下半截 JSON，而读方（L6 的启动屏）只能在「读不出来」那一侧容忍——每次强杀都再生产一个坏文件，
        // 容忍永远追不上。临时文件必须在 finally 里删掉：失败路径不该把 .tmp 留在玩家的游戏目录里。
        Path temporary = target.resolveSibling(target.getFileName() + ".tmp");
        try {
            Files.writeString(temporary, body, StandardCharsets.UTF_8);
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    /** 不变式：写了 {@code REFUSED} 的制品必须确实没被交给加载器。 */
    private static void requireRefusedNotDelivered(LoadReport report, Set<String> delivered) {
        for (LoadReport.Artifact artifact : report.artifacts()) {
            if (artifact.verdict() == LoadReport.Verdict.REFUSED && delivered.contains(artifact.name())) {
                throw new IllegalStateException("报表把 " + artifact.name()
                        + " 写成 REFUSED，但它的类加载器已经建好、入口点也已经交给加载器执行："
                        + "REFUSED 严格等于「没进运行期」，写 REFUSED 的制品必须确实没被交给加载器");
            }
        }
    }

    /**
     * 已经进运行期的制品的结论：<b>这里不可能出现 {@code REFUSED}</b>。
     *
     * <p>用 L1 的「已交付」推导（{@link LoadReport.Artifact#deriveDelivered}）拿到结论。
     * 这里曾经是「推导出 REFUSED 就折成 UNKNOWN」：那个折法的代价是实测里 cloth_config 那种
     * 「入口点因缺垫片失败、游戏继续」被报表说成「算不清」——**它算得清，是把轴记错了**：
     * 进了运行期又有缺口是 {@code PARTIALLY_EFFECTIVE}，不是 {@code UNKNOWN}。
     */
    static LoadReport.Verdict verdictFor(List<LoadReport.Detail> details) {
        return LoadReport.Artifact.deriveDelivered(details);
    }

    /** 按已进运行期的语义建一行：{@code REFUSED} 永远不出现在这里，出现就补一行理由判成未知。 */
    /**
     * 报告里的身份三栏：id 与版本取转换结果（UMIR），**不回头再解析 jar**——那是第二个产出方。
     *
     * <p>作者与 id、版本同一个产地：IR 的 {@code Identity}（L2 把 Forge 的 authors 从「展示性留痕」
     * 移进了承载面）。三栏都从转换结果来，所以这里不带缺口码——只有真的缺字段时才该带。
     */
    private static LoadReport.Identity identityOf(UmIr.Mod mod) {
        return new LoadReport.Identity(
                mod.mod().id(),
                mod.mod().version(),
                mod.mod().authors(),
                null);
    }

    private static LoadReport.Artifact artifactOf(
            String name, LoadReport.Loader loader, List<LoadReport.Detail> details,
            LoadReport.Identity identity) {
        LoadReport.Verdict verdict = verdictFor(details);
        List<LoadReport.Detail> reported = new ArrayList<>(details);
        if (verdict == LoadReport.Verdict.UNKNOWN
                && details.stream().noneMatch(item -> item.status() == LoadReport.StepStatus.UNKNOWN)) {
            reported.add(new LoadReport.Detail(
                    LoadReport.Kind.ARTIFACT,
                    name,
                    LoadReport.StepStatus.UNKNOWN,
                    null,
                    "已交给加载器，但没有任何一条注入或入口点落到生效状态（明细里全是「有意跳过」），"
                            + "所以不能判它生效"));
        }
        return new LoadReport.Artifact(name, loader, verdict, reported, identity);
    }

    /** 制品行的名字：模组 id（schema 保证非空），不是 jar 文件名。 */
    private static String artifactNameOf(UmIr.Mod mod) {
        return mod.mod().id();
    }

    /** 取不到模组 id 时的可读形态：{@code 未声明 id（<jar 文件名>）}。 */
    static String undeclaredId(String fileName) {
        return UNDECLARED_ID_PREFIX + "（" + fileName + "）";
    }

    /** 来源格式 → 报表口径的加载器。判不出来就是 {@code UNKNOWN}，不猜。 */
    static LoadReport.Loader loaderOf(String sourceLoader) {
        return switch (sourceLoader.toLowerCase(Locale.ROOT)) {
            case LOADER_FABRIC -> LoadReport.Loader.FABRIC;
            case LOADER_FORGE -> LoadReport.Loader.FORGE;
            case LOADER_NEOFORGE -> LoadReport.Loader.NEOFORGE;
            default -> LoadReport.Loader.UNKNOWN;
        };
    }

    /**
     * 一条拒绝记录能指向哪些制品身份。
     *
     * <p>归因是 L1 的唯一证据形态，不在这里另判：单制品归因给它的模组标识，冲突归因给最小冲突集，
     * 加载器内部归因没有制品语义，退回 subject 去对行。
     */
    private static List<String> identitiesOf(LoadRefusal refusal) {
        return switch (refusal.attribution()) {
            case Attribution.SingleModArtifact single -> List.of(single.modId());
            case Attribution.ConflictWitness conflict -> conflict.minimalConflictSet();
            case Attribution.LoaderInternal internal -> List.of(refusal.subject());
        };
    }

    /** 首条拒绝的一行摘要：码 + 条款 + 条数，够人从报表跳到日志去对。 */
    private static String firstRefusalLine(List<LoadRefusal> refusals) {
        if (refusals.isEmpty()) {
            return "拒绝记录为空";
        }
        LoadRefusal first = refusals.get(0);
        return "首条 " + first.code() + " clause=" + first.clause() + "（共 " + refusals.size() + " 条）";
    }

    /**
     * 报告写不出来：一行台账（码 + 路径 + 原因），然后继续。
     *
     * <p>归 {@code LOADER_DEFECT}（{@link HostFailure#REPORT_WRITE_FAILED}）：写盘路径与序列化都是我们
     * 自己的装配，模组没参与这一步。写不出不报错，但绝不静默——这一行是「本次没有报表」的唯一证据。
     */
    private static void reportDefect(String code, String detail, Consumer<String> ledger) {
        ledger.accept("report-write FAILED code=" + code + " " + detail);
    }
}
