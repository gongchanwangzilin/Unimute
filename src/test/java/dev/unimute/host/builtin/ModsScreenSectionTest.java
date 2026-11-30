package dev.unimute.host.builtin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 详情分节的归桶与段序：纯函数，喂得动、算得清，所以必须有用例钉住。
 *
 * <p>为什么值得钉：一件 create 的详情实测 1384 行，分节是玩家能不能读到东西的关键；
 * 而归桶与段序错了不会崩、不会报错——只会让「入口点」那一段跑到「其它」里去。
 * 这种错只能在用例里被发现。
 */
class ModsScreenSectionTest {

    private static final String ENTRYPOINT = "ENTRYPOINT_NOT_REACHED：入口点 com/simibubi/create/…";
    private static final String MIXIN = "MIXIN_TARGET_METHOD_ABSENT：目标方法不存在";
    private static final String REGISTRY = "REGISTRY_SLOT_UNSUPPORTED：注册槽位不支持";
    private static final String GAP = "GAP_ANNOTATION_UNSUPPORTED：注解不支持";
    private static final String NO_CODE = "无码：某条没有码的明细";

    @Test
    void codesGoToTheirOwnSection() {
        assertEquals("入口点", ModsScreen.sectionOf(ENTRYPOINT));
        assertEquals("注入", ModsScreen.sectionOf(MIXIN));
        assertEquals("注册与事件", ModsScreen.sectionOf(REGISTRY));
        assertEquals("能力缺口", ModsScreen.sectionOf(GAP));
        assertEquals("其它", ModsScreen.sectionOf(NO_CODE), "没有码的那条不许被塞进任何一个能力节");
        assertEquals("其它", ModsScreen.sectionOf("SOMETHING_ELSE：不在任何族里"));
    }

    @Test
    void sectionOrderFollowsTheRuleTableNotTheInputOrder() {
        List<String> order = ModsScreen.sectionOrder(
                List.of(GAP, MIXIN, ENTRYPOINT, NO_CODE, REGISTRY));

        assertEquals(List.of("入口点", "注入", "注册与事件", "能力缺口", "其它"), order);
    }

    @Test
    void theSameInputGivesTheSameOrderEveryTime() {
        List<String> losses = List.of(REGISTRY, ENTRYPOINT, GAP, MIXIN);

        assertEquals(ModsScreen.sectionOrder(losses), ModsScreen.sectionOrder(losses),
                "同一输入两次调用必须给出同一顺序（确定性是判据，不是排版偏好）");
    }

    @Test
    void emptyLossesProduceNoSection() {
        assertTrue(ModsScreen.sectionOrder(List.of()).isEmpty(), "没有缺口就不出节——不出节也是判据");
    }

    @Test
    void aSectionAppearsOnceEvenWithManyEntries() {
        List<String> order = ModsScreen.sectionOrder(List.of(MIXIN, MIXIN, ENTRYPOINT, MIXIN));

        assertEquals(List.of("入口点", "注入"), order, "同一族的多条只该出一节，不是每条一节");
    }
}
