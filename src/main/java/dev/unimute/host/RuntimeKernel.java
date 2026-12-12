package dev.unimute.host;

import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.ViewEvidence;
import dev.unimute.ir.UmIr;
import dev.unimute.preflight.InjectionTargetRegistry;
import dev.unimute.preflight.MixinPreflight;
import dev.unimute.preflight.host.HostClassView;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 运行层最小内核：按 {@code docs/runtime-contract-v1.md} 的阶段表驱动一次宿主运行，
 * 产出可比的 trace（CLS-018 / CLS-019 / CLS-020）。
 *
 * <p>这一层只做三件事：推进阶段、按确定顺序分发事件、在每步之后记状态摘要。
 * <b>不碰真实 Minecraft</b>：没有类加载、没有字节码改写、没有加载器的事件总线语义——
 * 那要等判据在最小内核上成立之后。
 *
 * <p>确定性来自三处：制品按文件名排序、注册表按 (slot, modId, member) 排序、tick 按序号递增；
 * 任何一处不满足都会让「同一输入两次运行 trace 逐字节相同」失败。
 */
public final class RuntimeKernel {

    private static final List<UmIr.Slot> INIT_SLOTS =
            List.of(UmIr.Slot.PRE_LAUNCH, UmIr.Slot.INIT, UmIr.Slot.CLIENT_INIT, UmIr.Slot.SERVER_INIT);

    /** 一次运行的结果：要么是 trace，要么是该阶段给出的拒绝记录（不返回部分 trace）。 */
    public sealed interface Outcome {
        record Traced(LoadTrace trace, List<String> modIds) implements Outcome {}

        /**
         * 拒绝也是运行结果：trace 里保留到「做出拒绝判断的那一步」为止的阶段序列、之前的全部事件，
         * 末尾追加一条 REFUSED 事件与结构化拒绝记录——不是异常退出，也不是空 trace。
         */
        record Refused(List<LoadRefusal> refusals, LoadTrace trace) implements Outcome {}
    }

    private final PhaseMachine machine = new PhaseMachine();
    private final List<LoadTrace.TraceEvent> events = new ArrayList<>();
    private final List<LoadTrace.TickDigest> tickDigests = new ArrayList<>();
    private final List<LoadTrace.RefusalEntry> refusals = new ArrayList<>();
    private List<LoadTrace.TraceInputs> inputs = List.of();
    private List<LoadTrace.RegistryEntry> registry = List.of();

    /**
     * 用<b>调用方已经建好的</b>宿主索引跑一次运行。
     *
     * <p>内核不许自己再建一份索引：一次运行里出现两份索引，就是「同一件事两个判据」，
     * 而它们分叉的方向是把正常模组判死（本方法曾经自己用 {@code fromHostJar} 重建混淆名索引，
     * 于是 pipeline 判 Planned 的制品在命令行下被 9 条 MIXIN_TARGET_CLASS_UNRESOLVED 拒绝）。
     */
    public static Outcome run(List<Path> modJars, InjectionTargetRegistry host, int ticks) throws IOException {
        return runWithPipeline(new LoaderPipeline(), modJars, host, ticks);
    }

    /**
     * 收类视图的重载：本次加载的类集合只有一份，{@link ViewTargetRegistry} 把它搬运成注册表。
     *
     * <p>测试与生产由此走同一条路——同一个 {@link dev.unimute.preflight.host.HostClassView} 既喂 pipeline
     * 的预检，也喂这个内核。测试另有入口时，验的那条路不是跑的那条，绿了也不说明运行期成立。
     *
     * <p>这条入口<b>拿不到索引的覆盖证据</b>（视图接口只答「有没有」，不答「看全没看全」），所以显式传
     * {@link ViewEvidence#unknown()}：宁可把「宿主里没有某物」记成我方未证，也不替索引猜一个「完整」。
     * 手上真有覆盖证据的调用方走 {@link #run(List, HostClassView, ViewEvidence, int)}。
     */
    public static Outcome run(List<Path> modJars, HostClassView host, int ticks) throws IOException {
        return run(modJars, host, ViewEvidence.unknown(), ticks);
    }

    /**
     * 带视野证据的重载：{@code MIXIN_TARGET_CLASS_UNRESOLVED} / {@code MIXIN_TARGET_MEMBER_UNRESOLVED}
     * 记谁的债全看这份证据（完整 ⇒ 模组，不完整 ⇒ 我方并换码留痕）。
     *
     * @param evidence 本次索引对宿主内容的覆盖与来源；不许在这里写死「完整」
     */
    public static Outcome run(List<Path> modJars, HostClassView host, ViewEvidence evidence, int ticks)
            throws IOException {
        return runWithPipeline(new LoaderPipeline(), modJars, ViewTargetRegistry.over(host, evidence), ticks);
    }

    /**
     * 判决已经由调用方算出来时走这里：<b>一次运行只有一次判决</b>，内核不再重跑转换与预检。
     *
     * <p>为什么必须能这样调用：入口先用自己的 pipeline 算出判决（带目标类名归位、带依赖视野），
     * 再把「加载了哪些制品」逐行打印给玩家；内核若另建一份 pipeline 重判一次，两份判据的配置未必相同
     * （投影表、缺口降级轮次），而分叉的方向是把 pipeline 已判放行的正常模组整次拒掉——日志里 PASS 一行、
     * 判决里 REFUSED 一行，玩家看到的是「加载器自己跟自己打架」。同一次判决贯穿到 trace，才不会各说一套。
     *
     * @param unmappedDebts 同一次判决产生的「放弃：…」记录，进 trace 的 DEBT 事件（不由内核另算）
     */
    public static Outcome run(
            LoaderPipeline.Verdict verdict, List<String> unmappedDebts, List<Path> modJars, int ticks) {
        return new RuntimeKernel().traceRun(verdict, unmappedDebts, LoaderPipeline.ordered(modJars), ticks);
    }

    private static Outcome runWithPipeline(
            LoaderPipeline pipeline, List<Path> modJars, InjectionTargetRegistry host, int ticks)
            throws IOException {
        List<Path> ordered = LoaderPipeline.ordered(modJars);
        return new RuntimeKernel().traceRun(pipeline.load(ordered, host), pipeline.unmappedDebts(), ordered, ticks);
    }

    /**
     * 驱动一次完整运行。一个内核实例只跑一次：第二次调用会在 DISCOVER 上抛出非法阶段转移，
     * 而不是在已有 trace 上继续追加（那会让两次运行的结果互相污染）。
     */
    private Outcome traceRun(
            LoaderPipeline.Verdict verdict, List<String> unmappedDebts, List<Path> ordered, int ticks) {
        if (ticks < 0) {
            throw new IllegalArgumentException("tick 次数不得为负: " + ticks);
        }

        machine.enter(Phase.DISCOVER);
        for (Path jar : ordered) {
            events.add(new LoadTrace.TraceEvent(Phase.DISCOVER.name(), "ARTIFACT", jar.getFileName().toString()));
        }

        machine.enter(Phase.CONVERT);
        // 判决由调用方给（或由 runWithPipeline 用同一份 pipeline 算出来），内核只负责按判决推进阶段。
        // 内核此前自己调 convert()/preflight()，把能力缺口的降级那一圈整个绕过去了——于是「缺口默认继续加载」
        // 这条对外承诺在 --execute 这条真实启动路径上完全失效：带一个缺口的正常模组会被整次拒绝（exit 1），
        // 而日志里那几行「放弃」还印得好好的，自述与判决相反。
        if (verdict instanceof LoaderPipeline.Verdict.Refused refused) {
            return refuse(refused.refusals());
        }
        Accepted accepted = acceptedOf(verdict);
        List<UmIr.Mod> mods = accepted.mods();
        List<UmIr.Mod> sortedMods = new ArrayList<>(mods);
        sortedMods.sort((left, right) -> left.mod().id().compareTo(right.mod().id()));
        for (UmIr.Mod mod : sortedMods) {
            events.add(new LoadTrace.TraceEvent(Phase.CONVERT.name(), "UMIR", mod.mod().id()));
        }

        machine.enter(Phase.PREFLIGHT);
        // 逐件被拒的制品（部分放行）：进 trace 的是**制品级事实**，不是「本次运行被拒绝」。
        // 因此不进 refusals 列表——那份列表的语义是「这次运行停在拒绝上」，TraceValidator 也据此
        // 要求 trace 停在 CONVERT/PREFLIGHT 并逐条对应 REFUSED 事件；把部分拒绝塞进去，
        // 一份完整跑到 SHUTDOWN 的 trace 会被自己的校验器判成不自洽，玩家看到的是加载器崩溃。
        for (LoadRefusal partial : accepted.refusals()) {
            events.add(new LoadTrace.TraceEvent(
                    Phase.PREFLIGHT.name(),
                    "PARTIAL_REFUSED",
                    partial.code() + "|" + partial.subject()));
        }
        // 降级记录进 trace：每一条「我们放弃了什么」都来自同一次判决（调用方传进来的那份记录），
        // 于是「日志说放弃」与「判决说放行」不可能再各说一套。
        for (String debt : unmappedDebts) {
            events.add(new LoadTrace.TraceEvent(Phase.PREFLIGHT.name(), "DEBT", debt));
        }
        List<String> modIds = accepted.modIds();
        // 到这里为止放行；下面的阶段不会再产生拒绝，计划一旦冻结就是确定的。

        machine.enter(Phase.PLAN);
        inputs = collectInputs(sortedMods);
        registry = freezePlan(accepted.plan());
        for (LoadTrace.RegistryEntry entry : registry) {
            events.add(new LoadTrace.TraceEvent(Phase.PLAN.name(), "SLOT_FROZEN", entry.slot()));
        }

        machine.enter(Phase.REGISTER);
        for (LoadTrace.RegistryEntry entry : registry) {
            events.add(new LoadTrace.TraceEvent(Phase.REGISTER.name(), "LISTENER", entry.key()));
        }

        machine.enter(Phase.INIT);
        for (String entrypoint : initEntrypoints(sortedMods)) {
            events.add(new LoadTrace.TraceEvent(Phase.INIT.name(), "ENTRYPOINT", entrypoint));
        }

        for (int tick = 0; tick < ticks; tick++) {
            machine.enter(Phase.TICK);
            List<String> dispatched = new ArrayList<>();
            for (LoadTrace.RegistryEntry entry : registry) {
                events.add(new LoadTrace.TraceEvent(Phase.TICK.name(), "DISPATCH", entry.key()));
                dispatched.add(entry.key());
            }
            tickDigests.add(new LoadTrace.TickDigest(tick, tickDigest(tick, dispatched)));
        }

        machine.enter(Phase.SHUTDOWN);
        events.add(new LoadTrace.TraceEvent(Phase.SHUTDOWN.name(), "CLOSE", "registry=" + registry.size()));

        return new Outcome.Traced(trace(), modIds);
    }

    /**
     * 输入事实：制品名/哈希/字节数 + 模组身份 + 依赖声明，全部取自现成的 UMIR。
     * 排序固定（modId → 依赖 modId → 依赖种类 → 版本范围），保证同一输入两次运行的次序一致。
     */
    private static List<LoadTrace.TraceInputs> collectInputs(List<UmIr.Mod> sortedMods) {
        List<LoadTrace.TraceInputs> collected = new ArrayList<>();
        for (UmIr.Mod mod : sortedMods) {
            List<UmIr.Dependency> dependencies = new ArrayList<>(mod.dependencies());
            dependencies.sort((left, right) -> {
                int byId = left.modId().compareTo(right.modId());
                if (byId != 0) {
                    return byId;
                }
                int byKind = left.kind().compareTo(right.kind());
                return byKind != 0 ? byKind : left.versionRange().compareTo(right.versionRange());
            });
            List<LoadTrace.TraceDependency> rendered = new ArrayList<>();
            for (UmIr.Dependency dependency : dependencies) {
                rendered.add(new LoadTrace.TraceDependency(
                        dependency.modId(),
                        dependency.kind().name(),
                        dependency.versionRange(),
                        dependency.origin().path() + "#" + dependency.origin().pointer()));
            }
            collected.add(new LoadTrace.TraceInputs(
                    mod.artifact().fileName(),
                    mod.artifact().sha256(),
                    mod.artifact().sizeBytes(),
                    mod.mod().id(),
                    mod.mod().version(),
                    rendered));
        }
        return List.copyOf(collected);
    }

    /** 静态计划 → 注册表快照：插槽按名称排序，同一插槽的占用按 modId 排序。 */
    private static List<LoadTrace.RegistryEntry> freezePlan(MixinPreflight.Plan plan) {
        List<LoadTrace.RegistryEntry> entries = new ArrayList<>();
        Map<String, List<MixinPreflight.SlotClaim>> bySlot = new TreeMap<>(plan.bySlot());
        for (Map.Entry<String, List<MixinPreflight.SlotClaim>> slot : bySlot.entrySet()) {
            List<MixinPreflight.SlotClaim> claims = new ArrayList<>(slot.getValue());
            // 顺序由下面「按身份键排序」统一决定，这里不再另立一个比较器：
            // 两处各写一个比较器，就是「同一件事两个判据」的经典形态。

            for (MixinPreflight.SlotClaim claim : claims) {
                entries.add(new LoadTrace.RegistryEntry(
                        slot.getKey(), claim.modId(), claim.declaredBy(), claim.member(),
                        claim.strategy().name(), claim.origin().pointer()));
            }
        }
        // 排序键 = 身份键：校验器的升序判据用的是同一个字符串，两处不可能分叉。
        entries.sort(java.util.Comparator.comparing(LoadTrace.RegistryEntry::key));
        return List.copyOf(entries);
    }

    /** 入口点分发顺序：模组标识 → 插槽 → 类名 → 方法名，四层都固定。 */
    private static List<String> initEntrypoints(List<UmIr.Mod> sortedMods) {
        List<String> entrypoints = new ArrayList<>();
        for (UmIr.Mod mod : sortedMods) {
            List<UmIr.Entrypoint> declared = new ArrayList<>(mod.entrypoints().stream()
                    .filter(entrypoint -> INIT_SLOTS.contains(entrypoint.slot()))
                    .toList());
            declared.sort((left, right) -> {
                int bySlot = left.slot().compareTo(right.slot());
                if (bySlot != 0) {
                    return bySlot;
                }
                int byClass = left.className().compareTo(right.className());
                return byClass != 0 ? byClass : left.methodName().compareTo(right.methodName());
            });
            for (UmIr.Entrypoint entrypoint : declared) {
                entrypoints.add(mod.mod().id() + "@" + entrypoint.slot().name() + ":" + entrypoint.className()
                        + "#" + entrypoint.methodName() + entrypoint.descriptor());
            }
        }
        return List.copyOf(entrypoints);
    }

    /**
     * tick 摘要：吸收**本 tick 实际分发出去的条目**（而不是注册表快照的纯函数），
     * 因此分发顺序、条数、成员任何一处变化都会改变摘要；不含时间与随机数。
     */
    static String tickDigest(int tick, List<String> dispatchedThisTick) {
        return LoadTrace.sha256("tick=" + tick + "|" + String.join(",", dispatchedThisTick));
    }

    /**
     * {@link LoaderPipeline#load} 的两种放行结局在这一点上是同一件事：计划、放行的 UMIR、模组 id。
     * 差别只有「有没有逐件被拒的制品」，那一份由 {@code refusals()} 单独带走。
     *
     * <p>写成一处而不是在两处各解一次：内核只关心「放行了什么」，不关心放行的形状。
     */
    private record Accepted(
            List<String> modIds, MixinPreflight.Plan plan, List<UmIr.Mod> mods, List<LoadRefusal> refusals) {

        private Accepted {
            modIds = List.copyOf(modIds);
            mods = List.copyOf(mods);
            refusals = List.copyOf(refusals);
        }
    }

    private static Accepted acceptedOf(LoaderPipeline.Verdict verdict) {
        if (verdict instanceof LoaderPipeline.Verdict.Planned planned) {
            return new Accepted(planned.modIds(), planned.plan(), planned.mods(), List.of());
        }
        if (verdict instanceof LoaderPipeline.Verdict.PartiallyRefused partial) {
            return new Accepted(partial.modIds(), partial.plan(), partial.mods(), partial.refusals());
        }
        throw new IllegalStateException("放行路径上出现了未登记的判决形态: " + verdict);
    }

    /** 把一次拒绝变成可比的运行结果：一条 REFUSED 事件 + 结构化记录，阶段序列停在当前阶段。 */
    private Outcome refuse(List<LoadRefusal> loadRefusals) {
        for (LoadRefusal refusal : loadRefusals) {
            refusals.add(new LoadTrace.RefusalEntry(
                    refusal.code(),
                    refusal.attribution().kind().name(),
                    refusal.clause(),
                    refusal.subject(),
                    refusal.detail()));
            events.add(new LoadTrace.TraceEvent(machine.current().name(), "REFUSED", refusal.code()));
        }
        return new Outcome.Refused(loadRefusals, trace());
    }

    private LoadTrace trace() {
        List<String> phases = machine.entered().stream().map(Phase::name).toList();
        return new LoadTrace(LoadTrace.TRACE_VERSION, inputs, phases, events, refusals, registry, tickDigests);
    }
}
