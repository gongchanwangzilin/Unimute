package dev.unimute.boot.watchdog;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * {@code Watchdog} 上所有 {@code public static final String STAGE_*} 常量都必须是**阶段 id**。
 *
 * <h2>修的是什么</h2>
 *
 * <p>宿主侧（`host/**`）的阶段表自证按名字前缀读常量：凡 {@code STAGE_*} 就当阶段 id，逐条比对
 * {@link Watchdog#STAGE_ORDER}。r29 真机上这条自检报了一条真实的自我不一致：
 *
 * <pre>
 * WATCHDOG_STAGE_ORDER_DIFF constant=STAGE_BUDGET_PROPERTY_PREFIX id=unimute.watchdog.stageBudget. 不在 STAGE_ORDER 里
 * </pre>
 *
 * <p>那不是看门狗坏了，是**名字把一条属性前缀伪装成了阶段 id**。修法有两个方向：给自检加排除名单，
 * 或者把名字改对。这里选后者——前缀本身就是那道自检的判据，加排除名单等于让判据开始认名字以外的例外，
 * 下一次再来一个 {@code STAGE_TIMEOUT_LABEL} 之类又得再加一条。
 *
 * <h2>这条用例钉什么</h2>
 *
 * <p>「{@code STAGE_} 开头 = 阶段 id」这件事从口头约定变成一个可执行的断言：新加常量时，
 * 要么它是阶段 id（值在 {@code STAGE_ORDER} 里），要么它不叫 {@code STAGE_} 开头。
 */
class WatchdogStageConstantsTest {

    @Test
    void everyStageConstantIsARealStageId() {
        List<String> violations = new ArrayList<>();
        for (Field field : Watchdog.class.getFields()) {
            int modifiers = field.getModifiers();
            if (field.getType() != String.class
                    || !Modifier.isPublic(modifiers)
                    || !Modifier.isStatic(modifiers)
                    || !Modifier.isFinal(modifiers)) {
                continue;
            }
            if (!field.getName().startsWith("STAGE_") || "STAGE_ORDER".equals(field.getName())) {
                continue;
            }
            Object value;
            try {
                value = field.get(null);
            } catch (IllegalAccessException unreadable) {
                violations.add(field.getName() + " 读不出来: " + unreadable);
                continue;
            }
            if (!Watchdog.STAGE_ORDER.contains(value)) {
                violations.add(field.getName() + " = " + value + " 不在 STAGE_ORDER 里");
            }
        }
        assertTrue(violations.isEmpty(),
                "STAGE_* 常量必须是阶段 id（否则宿主侧阶段表自证会报 WATCHDOG_STAGE_ORDER_DIFF）：" + violations);
    }

    /** 反例那一侧：预算覆盖的属性前缀**不许**叫 {@code STAGE_} 开头——它管的是时长，不是阶段。 */
    @Test
    void theStageBudgetPropertyPrefixIsNotNamedLikeAStageId() {
        boolean namedLikeAStage = false;
        for (Field field : Watchdog.class.getFields()) {
            if (field.getName().startsWith("STAGE_") && "unimute.watchdog.stageBudget.".equals(valueOf(field))) {
                namedLikeAStage = true;
            }
        }
        assertTrue(!namedLikeAStage,
                "属性前缀常量不许用 STAGE_ 前缀：阶段表自证按名字认阶段 id，会把它当成一个不存在的阶段");
    }

    private static String valueOf(Field field) {
        try {
            Object value = field.get(null);
            return value instanceof String text ? text : "";
        } catch (IllegalAccessException unreadable) {
            return "";
        }
    }
}
