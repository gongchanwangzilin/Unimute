package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * 注入点族的计数元素：{@code require}/{@code expect} 的 {@code -1} 是「按配置来」，{@code allow} 上
 * 小于 1 的值是「忽略」。
 *
 * <p>口径取自上游注解自己（{@code org/spongepowered/asm/mixin/injection/Inject.java}，Mixin master）：
 *
 * <ul>
 *   <li>{@code require() default -1} ——「default specified by the containing config」；</li>
 *   <li>{@code expect() default 1}，javadoc「Like {@code require()}」，所以 {@code -1} 与 {@code require} 同义；</li>
 *   <li>{@code allow() default -1}，javadoc「Setting any value 1 or greater is allowed. Values less than 1 or
 *       less than {@code require} are ignored.」——{@code allow = 0} 与 {@code allow = -2} 都被忽略。</li>
 * </ul>
 *
 * <p>此前这三处各写一条 {@code < 0} 判断、一律拒成 {@code ELEMENT_UNSUPPORTED}：模组显式写 {@code -1}
 * （等于没写、完全合法）会被整类拒掉。这类误杀在这一栏最贵——玩家看到「加载器报错」，模组作者什么都没写错。
 *
 * <p>用例按元素两向：写 {@code -1}（或 {@code allow} 的 0 / -2）与不写结局相同；只有 {@code require}/
 * {@code expect} 上小于 {@code -1} 的值仍被拒。
 */
class InjectCountElementsTest {

    private static final String HOST = "net.minecraft.client.MinecraftClient";
    private static final TargetMethodInventory INVENTORY =
            TargetMethodInventory.of(Map.of(HOST, Set.of("tick()V", "getMouseX()D")));

    private static InjectionPlanResult parse(String element, int value) {
        return new InjectionPlanParser().parse(
                MixinFixture.of("com.example.mixin.CountMixin")
                        .targets(HOST)
                        .handler("onTick", "()V", MixinFixture.INJECT,
                                elements -> elements.selectors("tick()V").at("HEAD").number(element, value))
                        .build(),
                INVENTORY);
    }

    private static InjectionPlanResult parseWithout(String element) {
        return new InjectionPlanParser().parse(
                MixinFixture.of("com.example.mixin.CountMixin")
                        .targets(HOST)
                        .handler("onTick", "()V", MixinFixture.INJECT,
                                elements -> elements.selectors("tick()V").at("HEAD"))
                        .build(),
                INVENTORY);
    }

    private static List<InjectionPlan> plans(InjectionPlanResult result) {
        return assertInstanceOf(InjectionPlanResult.Accepted.class, result,
                "这几条声明都必须被承载，不该出现拒绝；实际: " + result).plans();
    }

    @Test
    void requireMinusOneMeansUseTheConfigAndIsAccepted() {
        InjectionPlan plan = plans(parse("require", -1)).get(0);

        assertTrue(plan.require().isEmpty(),
                "require = -1 是「按配置来」，计划里这一维必须是空的；实际: " + plan.require());
        assertEquals(plans(parseWithout("require")).size(), 1, "基准：不写 require 也要承载");
    }

    @Test
    void expectMinusOneMeansUseTheConfigAndIsAccepted() {
        InjectionPlan plan = plans(parse("expect", -1)).get(0);

        assertTrue(plan.expect().isEmpty(),
                "expect = -1 与 require 同义（按配置），计划里这一维必须是空的；实际: " + plan.expect());
    }

    @Test
    void allowBelowOneIsIgnoredInsteadOfBeingAnUpperBound() {
        assertTrue(plans(parse("allow", 0)).get(0).allow().isEmpty(),
                "上游口径：allow 上小于 1 的值被忽略——0 不是「至多 0 处」");
        assertTrue(plans(parse("allow", -2)).get(0).allow().isEmpty(),
                "allow = -2 同样被忽略，不是错误");
    }

    @Test
    void requireBelowMinusOneIsStillRefused() {
        InjectionPlanResult result = parse("require", -2);

        // 一条声明被拒时这条结果既可能是 `Rejected`、也可能是「承载了别的声明、这一条进 rejections」的
        // `Accepted`——两种形态都合法，判据只看「有没有一条拒绝、码与理由对不对」。
        List<InjectionRejection> rejections = switch (result) {
            case InjectionPlanResult.Accepted accepted -> accepted.rejections();
            case InjectionPlanResult.Rejected rejected -> rejected.rejections();
        };
        assertEquals(1, rejections.size(),
                "require = -2 上游没有定义，按「不确定就拒绝」处理；实际: " + result);
        assertEquals(InjectionRejectionCode.ELEMENT_UNSUPPORTED, rejections.get(0).code(),
                "拒绝码要指向「这个形态我们不承载」；实际: " + rejections);
        assertTrue(rejections.get(0).reason().contains("小于 -1"),
                "理由里要写出边界是 -1，而不是笼统说「负值没有定义」；实际: " + rejections.get(0).reason());
    }

    @Test
    void oneElementWithARealValueStillProducesItsBound() {
        InjectionPlan plan = plans(parse("require", 2)).get(0);

        assertEquals(2, plan.require().orElseThrow(),
                "非负值照旧进计划，不被这次的「-1 归一」带偏");
    }
}
