package dev.unimute.inject.arg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/**
 * {@code @ModifyVariable} 的 {@code @At("STORE")} / {@code @At("LOAD")} 分派：同一处槽位既能被存也能被取，
 * 注解里的 kind 是唯一变量。
 *
 * <p>为什么这对用例要单独存在：分派写在 {@code ArgPointResolver} 的 {@code STORE}/{@code LOAD} 两行上，
 * 而此前所有用例都只走 STORE——<b>LOAD 那一支从来没被真实输入走过</b>。只有一条方向的判据，通常是从没触发过
 * 的那个方向；反过来也一样。
 *
 * <p>宿主 {@code tick(I)V} 的指令（{@link ArgFixture} 按书写顺序编号）：
 * <pre>
 * 0 iload 0       槽 0 只有取（形参）
 * 1 istore 1      槽 1 存
 * 2 iload 1       槽 1 取        ← 同一个槽位两种指令并存，正是能分辨 kind 的输入
 * 3 istore 2      槽 2 只有存
 * 4 return
 * </pre>
 *
 * <p>四条结局一一对应：该中的中（两种 kind 各一条）、不该中的不中（两种 kind 各一条）。
 */
class ModifyVariableStoreLoadDispatchTest {

    private static final String HOST = "com.example.host.VarBridge";

    private static byte[] host() {
        return ArgFixture.host(HOST)
                .staticMethod("tick", "(I)V", steps -> steps
                        .iload(0)
                        .istore(1)
                        .iload(1)
                        .istore(2)
                        .returnVoid()
                        .local("arg", "I", 0)
                        .local("v", "I", 1)
                        .local("w", "I", 2))
                .build();
    }

    private static ArgPlan plan(Consumer<ArgFixture.Elements> at) {
        byte[] mixin = ArgFixture.mixin("com.example.mixin.VarMixin")
                .targets(HOST)
                .handler("onVariable", "(I)I", ArgFixture.MODIFY_VARIABLE, elements -> {
                    elements.selectors("tick(I)V");
                    at.accept(elements);
                })
                .build();
        ArgParseResult result = new ArgInjectionParser().parse(mixin);
        return assertInstanceOf(ArgParseResult.Accepted.class, result).plans().get(0);
    }

    private static ArgPoint onlyPoint(ArgPlan plan) {
        ArgResolveResult result = new ArgPointResolver().resolve(plan, host());
        return assertInstanceOf(ArgResolveResult.Resolved.class, result).points().get(0);
    }

    private static List<ArgRefusal> refusals(ArgPlan plan) {
        ArgResolveResult result = new ArgPointResolver().resolve(plan, host());
        return assertInstanceOf(ArgResolveResult.Refused.class, result).refusals();
    }

    @Test
    void storeKindLandsOnTheStoreInstructionOfThatSlot() {
        ArgPoint point = onlyPoint(plan(elements -> elements.at("STORE").index(1)));

        assertEquals(1, point.instructionIndex(), "槽 1 的存指令是第 1 条");
        assertTrue(point.match().contains("ISTORE 1"), point.match());
    }

    @Test
    void loadKindLandsOnTheLoadInstructionOfTheSameSlot() {
        ArgPoint point = onlyPoint(plan(elements -> elements.at("LOAD").index(1)));

        assertEquals(2, point.instructionIndex(), "同一个槽 1 的取指令在第 2 条——kind 不同，落点就不同");
        assertTrue(point.match().contains("ILOAD 1"), point.match());
    }

    @Test
    void loadKindDoesNotTakeTheStoreOfASlotThatIsOnlyStored() {
        List<ArgRefusal> refusals = refusals(plan(elements -> elements.at("LOAD").index(2)));

        assertEquals(ArgRefusalCode.POINT_UNMATCHED, refusals.get(0).code(),
                "槽 2 只被存过、没被取过：LOAD 不许退回去认那条 istore");
    }

    @Test
    void storeKindDoesNotTakeTheLoadOfAParameterSlot() {
        List<ArgRefusal> refusals = refusals(plan(elements -> elements.at("STORE").index(0)));

        assertEquals(ArgRefusalCode.POINT_UNMATCHED, refusals.get(0).code(),
                "形参槽 0 只被取过、没被存过：STORE 不许退回去认那条 iload");
    }
}
