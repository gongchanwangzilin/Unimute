package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.preflight.InjectionTargetRegistry;
import dev.unimute.preflight.host.HostClassView;
import org.junit.jupiter.api.Test;

/**
 * 「我们视野没覆盖到」这一档必须自报三样，不许写成「目标不存在」。
 *
 * <p>三样是：索引覆盖了多少类、被查的名字、以及为什么无法区分「它不存在」与「我们没索引到」。
 * 少一样，这条记录与「目标缺失」在读的人眼里就分不开——这正是本仓库反复打回的归因反转形态。
 *
 * <p>码：缺口表里的 {@code MIXIN_TARGET_COVERAGE_UNPROVEN}（归我方债）。本分支的 {@code failure/**}
 * 还没有这个常量（它在 {@code round19/integration} 的 {@code 06abbad8} 里），所以此刻借的是
 * {@code MIXIN_TARGET_INHERITED_UNSUPPORTED}，detail 里用 {@code coverage=} 前缀把形态说清；
 * 换码时断言那两处一起改，别只换码不动前缀。
 */
class ViewTargetCoverageUnprovenTest {

    private static final String CLASS_UNPROVEN = "coverage=CLASS_UNPROVEN";

    @Test
    void uncoveredClassSaysHowMuchWeCoveredAndWhyWeCannotDecide() {
        InjectionTargetRegistry registry =
                ViewTargetRegistry.over(HostClassView.empty("索引未建：本机没有 1.20.1 客户端 jar"));
        InjectionTargetRegistry.Resolution resolution =
                registry.resolve("net.minecraft.client.MinecraftClient", "method_1574()V");

        InjectionTargetRegistry.Resolution.Unresolved unresolved =
                assertInstanceOf(InjectionTargetRegistry.Resolution.Unresolved.class, resolution,
                        "视野外的名字不许答成「可解析」");
        assertEquals("MIXIN_TARGET_INHERITED_UNSUPPORTED", unresolved.refusal().code(),
                "本分支缺 MIXIN_TARGET_COVERAGE_UNPROVEN 常量，暂时借这个码；换码时这条一起改");
        String detail = unresolved.refusal().detail();
        assertTrue(detail.contains(CLASS_UNPROVEN), detail);
        assertTrue(detail.contains("视图类数=0"), "索引覆盖了多少类必须写出来: " + detail);
        assertTrue(detail.contains("索引未建"), "为什么无法区分「不存在」与「没索引」必须写出来: " + detail);
        assertTrue(detail.contains("不按模组缺陷记"), "归因方向必须写出来: " + detail);
    }

    @Test
    void uncoveredClassKeepsTheRequestedName() {
        InjectionTargetRegistry registry = ViewTargetRegistry.over(HostClassView.empty("索引来自客户端 jar"));
        InjectionTargetRegistry.Resolution resolution = registry.resolve("com/example/Missing", "run()V");
        InjectionTargetRegistry.Resolution.Unresolved unresolved =
                assertInstanceOf(InjectionTargetRegistry.Resolution.Unresolved.class, resolution);
        assertEquals("com/example/Missing#run()V", unresolved.refusal().subject(),
                "被查的名字必须原样出现在 subject 里");
    }

    /** 机器可读前缀：类级没覆盖与成员链没探查到是两种债，报表要能分开数。 */
    @Test
    void machineReadablePrefixIsStable() {
        InjectionTargetRegistry registry = ViewTargetRegistry.over(HostClassView.empty("索引未建"));
        InjectionTargetRegistry.Resolution resolution = registry.resolve("net/minecraft/class_310", "tick()V");
        InjectionTargetRegistry.Resolution.Unresolved unresolved =
                assertInstanceOf(InjectionTargetRegistry.Resolution.Unresolved.class, resolution);
        assertTrue(unresolved.refusal().detail().startsWith(CLASS_UNPROVEN),
                "前缀必须在 detail 开头，报表按前缀聚合: " + unresolved.refusal().detail());
    }
}
