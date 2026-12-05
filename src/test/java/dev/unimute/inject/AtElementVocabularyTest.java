package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;

/**
 * 注入点族这一侧的 {@code @At} 元素词表：共同部分读 {@link AtElements#COMMON}，扩展写在本族。
 *
 * <p>此前注入点族与实参族各写一份白名单，今天一致是因为写的人还记得；加一个新元素时改一处忘另一处，
 * 症状是「同一个 {@code @At} 在两条解析路径下判得不一样」——两边单独跑都绿，合起来才现形。
 *
 * <p>两侧各有一条同形用例打同一种输入（两族都不认识的元素 {@code wibble}）：注入点族在本类，
 * 实参族在 {@code arg/ArgAtElementVocabularyTest}（那一族的夹具是包内可见的，跨包读不到）。
 */
class AtElementVocabularyTest {

    private static final String INJECT = "Lorg/spongepowered/asm/mixin/injection/Inject;";
    private static final String UNKNOWN_ELEMENT = "wibble";

    @Test
    void theSharedVocabularyIsTheSixElementsBothFamiliesExplain() {
        assertEquals(Set.of("value", "target", "ordinal", "shift", "remap", "args"), AtElements.COMMON,
                "共同词表就是两族都解释的那六个元素：改这里必须同时想过两条解析路径");
    }

    @Test
    void anElementTheInjectFamilyDoesNotKnowIsRefusedAndNamed() {
        InjectionPlanResult result = new InjectionPlanParser().parse(
                MixinFixture.of("com.example.mixin.VocabularyMixin")
                        .targets("bench.Host")
                        .handler("onTick", "()V", Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, INJECT,
                                elements -> elements.selectors("tick()V").at("HEAD").number(UNKNOWN_ELEMENT, 1))
                        .build(),
                TargetMethodInventory.of(Map.of("bench.Host", Set.of("tick()V"))));

        List<InjectionRejection> rejections = result instanceof InjectionPlanResult.Rejected rejected
                ? rejected.rejections()
                : ((InjectionPlanResult.Accepted) result).rejections();
        List<String> reasons = rejections.stream()
                .filter(rejection -> rejection.code() == InjectionRejectionCode.AT_ELEMENT_UNSUPPORTED)
                .map(InjectionRejection::reason)
                .toList();

        assertFalse(reasons.isEmpty(), "注入点族必须拒掉不认识的元素，而不是默默忽略: " + result);
        assertTrue(reasons.get(0).contains(UNKNOWN_ELEMENT),
                "理由要点名是哪个元素，否则读日志的人不知道该改哪一行: " + reasons.get(0));
    }
}
