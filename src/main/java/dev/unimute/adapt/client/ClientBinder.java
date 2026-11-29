package dev.unimute.adapt.client;

import dev.unimute.failure.HostCodes;
import dev.unimute.host.ClientHooks;
import dev.unimute.host.HostFailure;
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

    public record Applied(List<ClientHooks.Binding> bound, List<HostFailure> failures) {

        public Applied {
            bound = List.copyOf(bound);
            failures = List.copyOf(failures);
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
        for (String modId : mods) {
            for (ClientScanResult<ClientRegistration> scan : scansByMod.get(modId)) {
                for (UnmappedClientDeclaration unmapped : scan.unmapped()) {
                    failures.add(HostFailure.refuseLoaderGap(
                            "client-adapter",
                            "CLIENT_UNMAPPED",
                            "CLS-006",
                            modId,
                            "模组 " + modId + " 的客户端声明无法规范化，拒绝部分加载: " + unmapped.message()));
                }
                for (ClientRegistration registration : scan.mapped()) {
                    ClientHook hook = registration.hook();
                    HostFailure unsupported = unsupportedPoint(modId, hook, registration);
                    if (unsupported != null) {
                        failures.add(unsupported);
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
                                "CLIENT_DUPLICATE_HOOK",
                                "CLS-022",
                                "模组 " + modId + " 重复登记了同一条客户端钩子：" + duplicate.existing().point()
                                        + " <- " + duplicate.existing().listener() + "（"
                                        + registration.sourceRef() + "）",
                                List.of(registration.sourceRef())));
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
        return new Applied(bound, failures);
    }

    /** 注册点/锚点不在白名单：扫描器已经保证映射出来的都合法，因此这里只覆盖绑定期的防御分支。 */
    private static HostFailure unsupportedPoint(String modId, ClientHook hook, ClientRegistration registration) {
        if (hook.supportsPoint(registration.point())) {
            return null;
        }
        return HostFailure.refuseLoaderGap(
                "client-adapter",
                HostCodes.CLIENT_HOOK_UNSUPPORTED,
                "CLS-004",
                modId,
                "注册点 " + hook.key() + " 上宿主没有锚点 " + registration.point()
                        + "（" + registration.sourceRef() + "）");
    }
}
