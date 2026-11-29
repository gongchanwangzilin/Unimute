package dev.unimute.host;

import dev.unimute.failure.LoadRefusal;
import dev.unimute.ir.UmIr;
import dev.unimute.preflight.InjectionTargetRegistry;
import dev.unimute.preflight.MixinPreflight;
import dev.unimute.preflight.host.HostClassView;
import dev.unimute.preflight.host.JarInjectionTargetRegistry;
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

    private final LoaderPipeline pipeline = new LoaderPipeline();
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
        return new RuntimeKernel().runOn(modJars, host, ticks);
    }

    /**
     * 收类视图的重载：本次加载的类集合只有一份，{@link ViewTargetRegistry} 把它搬运成注册表。
     *
     * <p>测试与生产由此走同一条路——同一个 {@link dev.unimute.preflight.host.HostClassView} 既喂 pipeline
     * 的预检，也喂这个内核。测试另有入口时，验的那条路不是跑的那条，绿了也不说明运行期成立。
     */
    public static Outcome run(List<Path> modJars, HostClassView host, int ticks) throws IOException {
        return new RuntimeKernel().runOn(modJars, ViewTargetRegistry.over(host), ticks);
    }

    /**
     * 只给「手上只有一个宿主 jar 路径」的调用方（测试夹具）用：它自己用 {@code fromHostJar} 建一份索引。
     *
     * <p><b>这条路要删。</b>自建索引与 pipeline 那份是两个对象，同一个目标能得出两个答案，而分叉的方向是
     * 把正常模组判死。改用 {@link #run(List, HostClassView, int)}，把已经建好的视图传进来。
     */
    @Deprecated
    public static Outcome run(List<Path> modJars, Path hostJar, int ticks) throws IOException {
        return new RuntimeKernel().runOn(modJars, JarInjectionTargetRegistry.fromHostJar(hostJar), ticks);
    }

    /**
     * 驱动一次完整运行。一个内核实例只跑一次：第二次调用会在 DISCOVER 上抛出非法阶段转移，
     * 而不是在已有 trace 上继续追加（那会让两次运行的结果互相污染）。
     */
    public Outcome runOn(List<Path> modJars, InjectionTargetRegistry host, int ticks) throws IOException {
        if (ticks < 0) {
            throw new IllegalArgumentException("tick 次数不得为负: " + ticks);
        }
        List<Path> ordered = LoaderPipeline.ordered(modJars);

        machine.enter(Phase.DISCOVER);
        for (Path jar : ordered) {
            events.add(new LoadTrace.TraceEvent(Phase.DISCOVER.name(), "ARTIFACT", jar.getFileName().toString()));
        }

        machine.enter(Phase.CONVERT);
        LoaderPipeline.Stage converted = pipeline.convert(ordered);
        if (converted instanceof LoaderPipeline.Stage.Refused refused) {
            return refuse(refused.refusals());
        }
        if (!(converted instanceof LoaderPipeline.Stage.Converted convertedMods)) {
            throw new IllegalStateException("CONVERT 阶段返回了未登记的结果类型: " + converted);
        }
        List<UmIr.Mod> mods = convertedMods.mods();
        List<UmIr.Mod> sortedMods = new ArrayList<>(mods);
        sortedMods.sort((left, right) -> left.mod().id().compareTo(right.mod().id()));
        for (UmIr.Mod mod : sortedMods) {
            events.add(new LoadTrace.TraceEvent(Phase.CONVERT.name(), "UMIR", mod.mod().id()));
        }

        machine.enter(Phase.PREFLIGHT);
        LoaderPipeline.Stage planned = pipeline.preflight(mods, host);
        if (planned instanceof LoaderPipeline.Stage.Refused refused) {
            return refuse(refused.refusals());
        }
        if (!(planned instanceof LoaderPipeline.Stage.Planned accepted)) {
            throw new IllegalStateException("PREFLIGHT 阶段返回了未登记的结果类型: " + planned);
        }
        List<String> modIds = sortedMods.stream().map(mod -> mod.mod().id()).toList();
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
