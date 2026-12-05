package dev.unimute.inject.arg;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 实参族这一侧的 {@code @At} 元素词表：共同部分读 {@link AtElements#COMMON}，不另写一份。
 *
 * <p>与 {@code dev.unimute.inject.AtElementVocabularyTest}（注入点族那一侧）打同一种输入：
 * 两族都不认识的元素 {@code wibble} 必须被两条解析路径同样拒掉、且理由点名它。此前两份白名单各写一份，
 * 加元素时改一处忘另一处，症状是「同一个 {@code @At} 在两条路径下判得不一样」——两边单独跑都绿。
 */
class ArgAtElementVocabularyTest {

    private static final String UNKNOWN_ELEMENT = "wibble";

    @Test
    void aSharedElementIsAcceptedWhileAnUnknownOneIsNot() {
        // 共同词表里的 ordinal 必须被解释（不产生「元素未被解释」的拒绝）……
        ArgParseResult shared = new ArgInjectionParser().parse(ArgFixture.mixin("com.example.mixin.ArgSharedElementMixin")
                .targets("bench.Host")
                .handler("onArg", "(I)I", ArgFixture.MODIFY_ARG,
                        elements -> elements.selectors("tick()V").atElement("INVOKE", "ordinal", 0))
                .build());
        assertTrue(sharedRefusals(shared).isEmpty(),
                "ordinal 在共同词表里，实参族必须解释它而不是当成未知元素: " + shared);

        // ……而词表外的元素必须被拒并点名：两条判据的唯一变量是元素名。
        ArgParseResult unknown = new ArgInjectionParser().parse(ArgFixture.mixin("com.example.mixin.ArgVocabularyMixin")
                .targets("bench.Host")
                .handler("onArg", "(I)I", ArgFixture.MODIFY_ARG,
                        elements -> elements.selectors("tick()V").atElement("HEAD", "wibble", 1))
                .build());
        assertFalse(sharedRefusals(unknown).isEmpty(), "词表外的元素必须被拒: " + unknown);
    }

    private static java.util.List<String> sharedRefusals(ArgParseResult result) {
        if (!(result instanceof ArgParseResult.Rejected rejected)) {
            return java.util.List.of();
        }
        return rejected.refusals().stream()
                .filter(refusal -> refusal.code() == ArgRefusalCode.AT_ELEMENT_UNSUPPORTED)
                .map(ArgRefusal::reason)
                .toList();
    }

    @Test
    void anElementTheArgFamilyDoesNotKnowIsRefusedAndNamed() {
        ArgParseResult result = new ArgInjectionParser().parse(ArgFixture.mixin("com.example.mixin.ArgVocabularyMixin")
                .targets("bench.Host")
                .handler("onArg", "(I)I", ArgFixture.MODIFY_ARG,
                        elements -> elements.selectors("tick()V").at("HEAD").number(UNKNOWN_ELEMENT, 1))
                .build());

        List<String> reasons = ((ArgParseResult.Rejected) result).refusals().stream()
                .filter(refusal -> refusal.code() == ArgRefusalCode.AT_ELEMENT_UNSUPPORTED)
                .map(ArgRefusal::reason)
                .toList();

        assertFalse(reasons.isEmpty(), "实参族必须拒掉不认识的元素，而不是默默忽略: " + result);
        assertTrue(reasons.get(0).contains(UNKNOWN_ELEMENT),
                "理由要点名是哪个元素，否则读日志的人不知道该改哪一行: " + reasons.get(0));
    }
}
