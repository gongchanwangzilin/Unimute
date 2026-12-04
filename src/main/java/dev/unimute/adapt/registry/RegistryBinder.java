package dev.unimute.adapt.registry;

import dev.unimute.host.HostFailure;
import dev.unimute.host.HostRunner;
import dev.unimute.host.HostRegistry;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 把注册扫描结果落到宿主注册表：扫描器回答「声明了什么」，这里负责「真的注册进去」。
 *
 * <p>三条口径：
 * <ul>
 *   <li>未映射的调用不跳过：它们逐条变成拒绝记录（CLS-006：不可完整转换即拒绝），
 *       码 {@code REGISTRY_UNMAPPED}，理由保留规则编号、形态与来源位置；</li>
 *   <li>同模组内重复注册 → {@code MOD_DEFECT}（它自己的两份声明撞了，证据在制品内部）；</li>
 *   <li>跨模组重复 → 只有**真的**逐个复跑单元素子集、并确认各自单独注册无冲突之后，
 *       才以 {@link HostFailure#confirmedConflict} 给出最小碰撞见证；拿不出见证就退回
 *       LOADER_DEFECT（CLS-004：证据不足不猜），不靠「两个都在场」推断冲突。</li>
 * </ul>
 *
 * <p>{@link Applied#registered()} 按 (注册表键, 标识符) 升序，与模组输入顺序无关。
 */
public final class RegistryBinder {

    private RegistryBinder() {}

    /** 一次绑定结果：真的落表的条目与全部失败记录。 */
    /**
     * 一次绑定结果：落表的条目、真的拒绝（模组缺陷/冲突）、以及**能力缺口**（我们认不出的形态）。
     *
     * <p>缺口与拒绝是两件事：认不出的注册调用是「适配面不全」（我方债），默认继续加载并留痕；
     * 只有冲突/重名/畸形声明才是拒绝。把前者写成拒绝，等于把我们的债算成模组的罪。
     */
    public record Applied(
            List<HostRegistry.Registration> registered,
            List<HostFailure> failures,
            List<HostRunner.Gap> gaps) {

        public Applied {
            registered = List.copyOf(registered);
            failures = List.copyOf(failures);
            gaps = List.copyOf(gaps);
        }

        /** 只关心落表与拒绝的老调用点：缺口按空处理。 */
        public Applied(List<HostRegistry.Registration> registered, List<HostFailure> failures) {
            this(registered, failures, List.of());
        }

        public boolean clean() {
            return failures.isEmpty();
        }
    }

    /**
     * 把每个模组的扫描结果登记进宿主注册表。
     *
     * @param registry   宿主注册表（调用方负责它的生命周期；本方法只往里写）
     * @param scansByMod 模组标识 → 该模组的全部扫描结果（一个模组可能有多份源码文件）
     */
    public static Applied bind(HostRegistry registry, Map<String, List<RegistryScanResult>> scansByMod) {
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(scansByMod, "scansByMod");
        List<String> mods = new ArrayList<>(scansByMod.keySet());
        mods.sort(Comparator.naturalOrder());

        Map<String, List<RegistryCall>> callsByMod = new LinkedHashMap<>();
        Map<String, Boolean> singletonVerdict = new LinkedHashMap<>();
        List<HostFailure> failures = new ArrayList<>();
        List<HostRunner.Gap> gaps = new ArrayList<>();
        for (String modId : mods) {
            List<RegistryCall> calls = new ArrayList<>();
            for (RegistryScanResult scan : scansByMod.get(modId)) {
                // 没扫过的结果不许当成「扫了、里面没有」：那正是空输入给出合法结论的形态。
                if (!scan.scanned()) {
                    throw new IllegalStateException(
                            "把没扫过的注册扫描结果交给了绑定: modId=" + modId);
                }
                for (UnmappedRegistryCall unmapped : scan.unmapped()) {
                    // 认不出的注册调用 = 我们适配面不全，不是模组声明非法：记缺口、继续加载，
                    // --strict 下由装配层把缺口当拒绝（那一条在 LoaderMain 里）。
                    gaps.add(new HostRunner.Gap(
                            dev.unimute.failure.CapabilityGapCodes.Code.REGISTRY_UNMAPPED.code(),
                            modId,
                            "注册调用形态认不出（适配面缺口）: " + unmapped.message()));
                }
                calls.addAll(scan.calls());
            }
            callsByMod.put(modId, List.copyOf(calls));
            List<HostFailure> ownDuplicates = ownDuplicates(modId, calls);
            failures.addAll(ownDuplicates);
            singletonVerdict.put(modId, ownDuplicates.isEmpty());
        }

        List<HostRegistry.Registration> registered = new ArrayList<>();
        for (String modId : mods) {
            for (RegistryCall call : callsByMod.get(modId)) {
                RegistryKind kind = RegistryKind.byKey().get(call.registryKey());
                HostRegistry.Result result = registry.register(modId, kind, call.identifier(), call.className());
                if (result instanceof HostRegistry.Result.Registered done) {
                    registered.add(done.registration());
                    continue;
                }
                if (result instanceof HostRegistry.Result.Duplicate duplicate) {
                    // 同模组重复已由单元素复跑报出，这里只为跨模组撞名定责。
                    if (!duplicate.existing().modId().equals(modId)) {
                        failures.add(duplicateFailure(modId, duplicate.existing(), call, singletonVerdict));
                    }
                    continue;
                }
                HostRegistry.Result.Rejected rejected = (HostRegistry.Result.Rejected) result;
                failures.add(rejected.failure());
            }
        }
        registered.sort(Comparator.comparing((HostRegistry.Registration registration) -> registration.kind().key())
                .thenComparing(HostRegistry.Registration::identifier));
        return new Applied(registered, failures, gaps);
    }

    /**
     * 单元素子集的独立判定：把该模组自己的调用单独跑进一份空注册表。
     * 这既是同模组重复的定责依据，也是跨模组冲突见证里「各自单独通过」那条证据的来源。
     * 非重复的拒绝由 apply 阶段统一报出，这里只收集「同一个模组自己撞自己」这一种证据。
     */
    private static List<HostFailure> ownDuplicates(String modId, List<RegistryCall> calls) {
        HostRegistry scratch = new HostRegistry();
        List<HostFailure> failures = new ArrayList<>();
        for (RegistryCall call : calls) {
            RegistryKind kind = RegistryKind.byKey().get(call.registryKey());
            HostRegistry.Result result = scratch.register(modId, kind, call.identifier(), call.className());
            if (result instanceof HostRegistry.Result.Duplicate duplicate) {
                failures.add(HostFailure.refuseModDefect(
                        modId,
                        dev.unimute.failure.Refusals.REGISTRY_DUPLICATE,
                        "CLS-022",
                        "模组 " + modId + " 自己把 " + duplicate.existing().kind().key() + " 的 "
                                + duplicate.existing().identifier() + " 注册了两次：后一处来自 " + call.sourceRef(),
                        List.of(call.sourceRef())));
            }
        }
        return failures;
    }

    private static HostFailure duplicateFailure(
            String modId,
            HostRegistry.Registration existing,
            RegistryCall call,
            Map<String, Boolean> singletonVerdict) {
        String detail = "模组 " + modId + " 与 " + existing.modId() + " 都注册了 " + existing.kind().key() + " 的 "
                + existing.identifier() + "（后一处来自 " + call.sourceRef() + "）";
        boolean bothCleanAlone = Boolean.TRUE.equals(singletonVerdict.get(existing.modId()))
                && Boolean.TRUE.equals(singletonVerdict.get(modId));
        if (!bothCleanAlone) {
            return HostFailure.refuseLoaderGap(
                    "registry-adapter",
                    dev.unimute.failure.Refusals.REGISTRY_DUPLICATE,
                    "CLS-004",
                    modId,
                    detail + "；但至少一方自己的声明里已有重复，最小碰撞见证不成立，"
                            + "因此不按模组间冲突定责（CLS-004：证据不足默认归加载器缺陷）");
        }
        return HostFailure.refuseConflict(
                "REGISTRY_DUPLICATE",
                "CLS-022",
                detail + "；两个模组单独加载时都不冲突，同场加载即撞名",
                List.of(existing.modId(), modId));
    }
}
