package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.inject.arg.ArgFixture;
import dev.unimute.inject.arg.ArgInjectionParser;
import dev.unimute.inject.arg.ArgParseResult;
import dev.unimute.inject.arg.ArgRefusal;
import dev.unimute.inject.arg.ArgRefusalCode;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;

/**
 * {@code @At} 的元素词表：两族解析器共享的那一部分只有一份（{@link AtElements#COMMON}）。
 *
 * <p>此前注入点族与实参族各写一份白名单，今天一致是因为写的人还记得；加一个新元素时改一处忘另一处，
 * 症状是「同一个 {@code @At} 在两条解析路径下判得不一样」——两边单独跑都绿，合起来才现形。
 * 这条用例从两侧各打一发同样的输入（一个两族都不认识的元素），把「同源」钉成行为而不是钉成注释。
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
    void anElementNeitherFamilyKnowsIsRefusedByBothPathsWithTheSameFact() {
        List<String> injectReasons = injectPathRefusals();
        assertFalse(injectReasons.isEmpty(), "注入点族必须拒掉不认识的元素，而不是默默忽略");
        assertTrue(injectReasons.get(0).contains(UNKNOWN_ELEMENT),
                "理由要点名是哪个元素，否则读日志的人不知道该改哪一行: " + injectReasons.get(0));

        List<String> argReasons = argPathRefusals();
        assertFalse(argReasons.isEmpty(), "实参族必须拒掉不认识的元素，而不是默默忽略");
        assertTrue(argReasons.get(0).contains(UNKNOWN_ELEMENT),
                "理由要点名是哪个元素: " + argReasons.get(0));
    }

    private static List<String> injectPathRefusals() {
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
        return rejections.stream()
                .filter(rejection -> rejection.code() == InjectionRejectionCode.AT_ELEMENT_UNSUPPORTED)
                .map(InjectionRejection::reason)
                .toList();
    }

    private static List<String> argPathRefusals() {
        ArgParseResult result = new ArgInjectionParser().parse(ArgFixture.mixin("com.example.mixin.ArgVocabularyMixin")
                .targets("bench.Host")
                .handler("onArg", "(I)I", ArgFixture.MODIFY_ARG,
                        elements -> elements.selectors("tick()V").at("HEAD").number(UNKNOWN_ELEMENT, 1))
                .build());

        return ((ArgParseResult.Rejected) result).refusals().stream()
                .filter(refusal -> refusal.code() == ArgRefusalCode.AT_ELEMENT_UNSUPPORTED)
                .map(ArgRefusal::reason)
                .toList();
    }
}
