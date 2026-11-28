package dev.unimute.host;

import dev.unimute.failure.LoadRefusal;
import dev.unimute.ir.UmIr;
import dev.unimute.preflight.InjectionTargetRegistry;
import dev.unimute.preflight.MixinPreflight;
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

        record Refused(List<LoadRefusal> refusals) implements Outcome {}
    }

    private final LoaderPipeline pipeline = new LoaderPipeline();
    private final PhaseMachine machine = new PhaseMachine();
    private final List<LoadTrace.TraceEvent> events = new ArrayList<>();
    private final List<LoadTrace.TickDigest> tickDigests = new ArrayList<>();
    private List<LoadTrace.RegistryEntry> registry = List.of();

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
            return new Outcome.Refused(refused.refusals());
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
            return new Outcome.Refused(refused.refusals());
        }
        if (!(planned instanceof LoaderPipeline.Stage.Planned accepted)) {
            throw new IllegalStateException("PREFLIGHT 阶段返回了未登记的结果类型: " + planned);
        }

        machine.enter(Phase.PLAN);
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
            for (LoadTrace.RegistryEntry entry : registry) {
                events.add(new LoadTrace.TraceEvent(Phase.TICK.name(), "DISPATCH", entry.key()));
            }
            tickDigests.add(new LoadTrace.TickDigest(tick, stateDigest(tick)));
        }

        machine.enter(Phase.SHUTDOWN);
        events.add(new LoadTrace.TraceEvent(Phase.SHUTDOWN.name(), "CLOSE", "registry=" + registry.size()));

        List<String> modIds = sortedMods.stream().map(mod -> mod.mod().id()).toList();
        return new Outcome.Traced(trace(), modIds);
    }

    /** 静态计划 → 注册表快照：插槽按名称排序，同一插槽的占用按 modId 排序。 */
    private static List<LoadTrace.RegistryEntry> freezePlan(MixinPreflight.Plan plan) {
        List<LoadTrace.RegistryEntry> entries = new ArrayList<>();
        Map<String, List<MixinPreflight.SlotClaim>> bySlot = new TreeMap<>(plan.bySlot());
        for (Map.Entry<String, List<MixinPreflight.SlotClaim>> slot : bySlot.entrySet()) {
            List<MixinPreflight.SlotClaim> claims = new ArrayList<>(slot.getValue());
            claims.sort((left, right) -> left.modId().compareTo(right.modId()));
            for (MixinPreflight.SlotClaim claim : claims) {
                entries.add(new LoadTrace.RegistryEntry(
                        slot.getKey(), claim.modId(), claim.member(), claim.strategy().name()));
            }
        }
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
     * tick 后的状态摘要：由「tick 序号 + 当前注册表 + 本 tick 分发条数」算出，不含时间与随机数，
     * 同一状态必然得到同一摘要；状态变了摘要必然变。
     */
    private String stateDigest(int tick) {
        StringBuilder state = new StringBuilder();
        state.append(tick).append('|');
        for (LoadTrace.RegistryEntry entry : registry) {
            state.append(entry.render()).append('|');
        }
        state.append("dispatched=").append(registry.size());
        return LoadTrace.sha256(state.toString());
    }

    private LoadTrace trace() {
        List<String> phases = machine.entered().stream().map(Phase::name).toList();
        return new LoadTrace(LoadTrace.TRACE_VERSION, phases, events, registry, tickDigests);
    }
}
