package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * 宿主 {@code ClassLoader} 的交付：注入期拿到的是引擎收到的<b>那一个</b>，不是包装过的、也不是上下文 loader。
 *
 * <p>为什么要钉引用相等：宿主自有注入源拿这个 loader 做 {@code Class.forName(..., false, hostLoader)}
 * 取宿主类型。一旦中间任何一层换了 loader，取到的可能是我们自己类路径上的同名类——在开发机上静默成功、
 * 到真实客户端再失败，那是最难查的一类缺陷。
 */
class HostLoaderDeliveryTest {

    @Test
    void sinkReceivesTheExactSameLoaderInstance() {
        ClassLoader hostLoader = new ClassLoader(getClass().getClassLoader()) {};
        AtomicReference<ClassLoader> delivered = new AtomicReference<>();
        AtomicReference<Boolean> called = new AtomicReference<>(false);

        InjectionEngine.apply(List.of(), InjectionEngine.Targets.ofHosts(Map.of(), hostLoader), loader -> {
            called.set(true);
            delivered.set(loader);
        });

        assertTrue(called.get(), "注入源必须被交付一次宿主 loader");
        assertSame(hostLoader, delivered.get(), "交付的必须是引擎收到的同一个 loader 实例");
    }

    @Test
    void absentLoaderIsDeliveredAsNullAndNotReplacedByTheContextLoader() {
        AtomicReference<ClassLoader> delivered = new AtomicReference<>();
        AtomicReference<Boolean> called = new AtomicReference<>(false);

        InjectionEngine.apply(
                List.of(), InjectionEngine.Targets.ofHosts(Map.of()), loader -> {
                    called.set(true);
                    delivered.set(loader);
                });

        assertTrue(called.get(), "没给 loader 也要经过 sink：下游要能显式拒绝，而不是永远等不到回调");
        assertNull(delivered.get(), "没给就是没给，不许塞上下文 loader 顶替");
    }

    @Test
    void targetsWithoutLoaderSaySoInsteadOfPretending() {
        InjectionEngine.Targets targets = new InjectionEngine.Targets(Map.of(), Map.of());

        assertTrue(targets.hostLoaderOption().isEmpty(), "旧构造是「没给」，必须能被查出来");
        assertFalse(targets.withHostLoader(getClass().getClassLoader()).hostLoaderOption().isEmpty());
    }
}
