package dev.unimute.adapt.client;

import dev.unimute.failure.HostCodes;
import dev.unimute.host.ClientHooks;
import dev.unimute.host.HostFailure;
import dev.unimute.host.HostRunner;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 把客户端注册扫描结果绑到宿主钩子骨架：{@code resource_reload} 与 {@code tick} 两个注册点。
 *
 * <p>没有客户端声明的模组是合法的，什么都不发生；未映射的声明逐条变成 {@code CLIENT_UNMAPPED}
 * 拒绝记录（CLS-006），因为「宿主没实现这个注册点」必须让调用方看见，而不是当成没有这条声明。
 */
public final class ClientBinder {

    private ClientBinder() {}

    /** 一次绑定结果：钩子、真的拒绝、以及能力缺口（宿主没有这个锚点 / 认不出的声明形态）。 */
    public record Applied(
            List<ClientHooks.Binding> bound,
            List<HostFailure> failures,
            List<HostRunner.Gap> gaps) {

        public Applied {
            bound = List.copyOf(bound);
            failures = List.copyOf(failures);
            gaps = List.copyOf(gaps);
        }

        /** 只关心钩子与拒绝的老调用点：缺口按空处理。 */
        public Applied(List<ClientHooks.Binding> bound, List<HostFailure> failures) {
            this(bound, failures, List.of());
        }

        public boolean clean() {
            return failures.isEmpty();
        }
    }

    /**
     * @param hooks      宿主钩子骨架（调用方持有；本方法只往里登记）
     * @param scansByMod 模组标识 → 该模组的客户端注册扫描结果
     */
    public static Applied bind(
            ClientHooks hooks, Map<String, List<ClientScanResult<ClientRegistration>>> scansByMod) {
        Objects.requireNonNull(hooks, "hooks");
        Objects.requireNonNull(scansByMod, "scansByMod");
        List<String> mods = new ArrayList<>(scansByMod.keySet());
        mods.sort(Comparator.naturalOrder());
        List<ClientHooks.Binding> bound = new ArrayList<>();
        List<HostFailure> failures = new ArrayList<>();
        List<HostRunner.Gap> gaps = new ArrayList<>();
        for (String modId : mods) {
            for (ClientScanResult<ClientRegistration> scan : scansByMod.get(modId)) {
                // 没扫过的结果不许当成「扫了、里面没有声明」。
                if (!scan.scanned()) {
                    throw new IllegalStateException("把没扫过的客户端扫描结果交给了绑定: modId=" + modId);
                }
                for (UnmappedClientDeclaration unmapped : scan.unmapped()) {
                    // 认不出的客户端声明是适配面不全（我方债）：记缺口继续加载，--strict 下才中止。
                    gaps.add(new HostRunner.Gap(
                            dev.unimute.failure.CapabilityGapCodes.Code.CLIENT_UNMAPPED.code(),
                            modId,
                            "客户端声明形态认不出（适配面缺口）: " + unmapped.message()));
                }
                for (ClientRegistration registration : scan.mapped()) {
                    ClientHook hook = registration.hook();
                    HostRunner.Gap unsupported = unsupportedPoint(modId, hook, registration);
                    if (unsupported != null) {
                        gaps.add(unsupported);
                        continue;
                    }
                    ClientHooks.Result result =
                            hooks.bind(modId, hook, registration.point(), registration.listener());
                    if (result instanceof ClientHooks.Result.Bound done) {
                        bound.add(done.binding());
                        continue;
                    }
                    if (result instanceof ClientHooks.Result.Duplicate duplicate) {
                        failures.add(HostFailure.refuseModDefect(
                                modId,
                                dev.unimute.failure.Refusals.CLIENT_DUPLICATE_HOOK,
                                "CLS-022",
                                "模组 " + modId + " 重复登记了同一条客户端钩子：" + duplicate.existing().point()
                                        + " <- " + duplicate.existing().listener() + "（"
                                        + registration.sourceRef() + "）",
                                List.of(registration.sourceRef())));
                        continue;
                    }
                    if (result instanceof ClientHooks.Result.Gap gap) {
                        gaps.add(gap.gap());
                        continue;
                    }
                    ClientHooks.Result.Rejected rejected = (ClientHooks.Result.Rejected) result;
                    failures.add(rejected.failure());
                }
            }
        }
        bound.sort(Comparator.comparing((ClientHooks.Binding binding) -> binding.hook().key())
                .thenComparing(ClientHooks.Binding::point)
                .thenComparing(ClientHooks.Binding::modId)
                .thenComparing(ClientHooks.Binding::listener));
        return new Applied(bound, failures, gaps);
    }

    /**
     * 宿主在这个钩子类型上没有该锚点：**缺口**，不是拒绝。
     *
     * <p>模组声明的锚点我们不认识，那是我们没接上（{@code CLIENT_HOOK_UNSUPPORTED}），
     * 整件拒绝会让一个只用到一处新锚点的模组整体消失，而其余功能本来是可用的。
     */
    private static HostRunner.Gap unsupportedPoint(String modId, ClientHook hook, ClientRegistration registration) {
        if (hook.supportsPoint(registration.point())) {
            return null;
        }
        return new HostRunner.Gap(
                HostCodes.CLIENT_HOOK_UNSUPPORTED,
                modId,
                "注册点 " + hook.key() + " 上宿主没有锚点 " + registration.point()
                        + "（" + registration.sourceRef() + "）");
    }
}
