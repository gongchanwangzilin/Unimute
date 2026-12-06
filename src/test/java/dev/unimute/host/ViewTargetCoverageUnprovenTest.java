package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.ViewEvidence;
import dev.unimute.preflight.InjectionTargetRegistry;
import dev.unimute.preflight.host.HostClassView;
import org.junit.jupiter.api.Test;

/**
 * 「我们视野没覆盖到」这一档必须自报三样，不许写成「目标不存在」。
 *
 * <p>三样是：索引覆盖了多少类、被查的名字、以及为什么无法区分「它不存在」与「我们没索引到」。
 * 少一样，这条记录与「目标缺失」在读的人眼里就分不开——这正是本仓库反复打回的归因反转形态。
 *
 * <p>码：缺口表里的 {@code MIXIN_TARGET_COVERAGE_UNPROVEN}（归我方债），detail 里用 {@code coverage=}
 * 前缀把形态说清。此前这个常量还没落在 {@code failure/**}，本用例借的是
 * {@code MIXIN_TARGET_INHERITED_UNSUPPORTED}（意思是「继承形态我们不支持」，归因方向相反）；
 * 常量落地后两处一起换成专用码，前缀不动。
 *
 * <p>视图证据这里显式传 {@code ViewEvidence.unknown()}：这些夹具的索引根本是空的，
 * 我们没有任何「看全了」的凭据，不许替它猜一个完整。
 */
class ViewTargetCoverageUnprovenTest {

    private static final String CLASS_UNPROVEN = "coverage=CLASS_UNPROVEN";

    @Test
    void uncoveredClassSaysHowMuchWeCoveredAndWhyWeCannotDecide() {
        InjectionTargetRegistry registry =
                ViewTargetRegistry.over(HostClassView.empty("索引未建：本机没有 1.20.1 客户端 jar"), ViewEvidence.unknown());
        InjectionTargetRegistry.Resolution resolution =
                registry.resolve("net.minecraft.client.MinecraftClient", "method_1574()V");

        InjectionTargetRegistry.Resolution.Unresolved unresolved =
                assertInstanceOf(InjectionTargetRegistry.Resolution.Unresolved.class, resolution,
                        "视野外的名字不许答成「可解析」");
        assertEquals("MIXIN_TARGET_COVERAGE_UNPROVEN", unresolved.refusal().code(),
                "「没覆盖到」必须用自己的码：借继承那一档会把视野没到数成继承不支持");
        String detail = unresolved.refusal().detail();
        assertTrue(detail.contains(CLASS_UNPROVEN), detail);
        assertTrue(detail.contains("视图类数=0"), "索引覆盖了多少类必须写出来: " + detail);
        assertTrue(detail.contains("索引未建"), "为什么无法区分「不存在」与「没索引」必须写出来: " + detail);
        assertTrue(detail.contains("不按模组缺陷记"), "归因方向必须写出来: " + detail);
    }

    @Test
    void uncoveredClassKeepsTheRequestedName() {
        InjectionTargetRegistry registry = ViewTargetRegistry.over(HostClassView.empty("索引来自客户端 jar"), ViewEvidence.unknown());
        InjectionTargetRegistry.Resolution resolution = registry.resolve("com/example/Missing", "run()V");
        InjectionTargetRegistry.Resolution.Unresolved unresolved =
                assertInstanceOf(InjectionTargetRegistry.Resolution.Unresolved.class, resolution);
        assertEquals("com/example/Missing#run()V", unresolved.refusal().subject(),
                "被查的名字必须原样出现在 subject 里");
    }

    /** 机器可读前缀：类级没覆盖与成员链没探查到是两种债，报表要能分开数。 */
    @Test
    void machineReadablePrefixIsStable() {
        InjectionTargetRegistry registry = ViewTargetRegistry.over(HostClassView.empty("索引未建"), ViewEvidence.unknown());
        InjectionTargetRegistry.Resolution resolution = registry.resolve("net/minecraft/class_310", "tick()V");
        InjectionTargetRegistry.Resolution.Unresolved unresolved =
                assertInstanceOf(InjectionTargetRegistry.Resolution.Unresolved.class, resolution);
        assertTrue(unresolved.refusal().detail().startsWith(CLASS_UNPROVEN),
                "前缀必须在 detail 开头，报表按前缀聚合: " + unresolved.refusal().detail());
    }
}
