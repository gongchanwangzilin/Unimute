package net.minecraftforge.common.loot;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.invoke.MethodHandle;
import net.minecraft.class_2960;
import org.junit.jupiter.api.Test;

/**
 * {@link LootContextPatchFace} 的两条判据：成员在 → 取到句柄且真能调通；类在、成员不在 → 带码响亮失败。
 *
 * <p>为什么判据落在这个类而不是 {@link LootTableIdCondition}：后者 implements 原版接口
 * （{@code class_5341} 等），单测视图里没有这些桩，{@code defineClass} 就失败，一条断言都跑不到。
 *
 * <p>**刻意不造 {@code class_47} 桩**：影子桩会遮蔽真类，今天已因此产出过一条假结论。
 * 正例用的是本测试自己的 {@link FakeLootContext}（我们包里的普通类，不遮蔽任何原版类型）。
 */
public class LootContextPatchFaceTest {

    /** 正例：类在、成员在 → 句柄解析成功，并按虚调用语义拿到真值。 */
    @Test
    void resolvesTheMemberWhenThePatchFaceIsPresent() throws Throwable {
        MethodHandle getter = LootContextPatchFace.getter(FakeLootContext.class);
        class_2960 queried = new class_2960("minecraft:chests/simple_dungeon");

        assertSame(queried, getter.invoke(new FakeLootContext(queried)),
                "句柄必须按虚调用返回该实例自己的值，取错了成员或取成了静态调用都会在这里现形");
    }

    /** 反例：类在、成员不在 → 带码抛，不返回 null，也不返回哨兵值兜底。 */
    @Test
    void failsWithThePatchMemberCodeWhenTheClassLacksTheMember() {
        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> LootContextPatchFace.getter(class_2960.class),
                "成员缺失时必须抛，不许返回 null 或兜底值");

        String message = failure.getMessage();
        assertNotNull(message, "失败必须带消息，否则读日志的人拿不到码");
        assertTrue(message.contains("SHIM_PATCH_MEMBER_ABSENT"),
                "消息里必须带 SHIM_PATCH_MEMBER_ABSENT 码，实际是 " + message);
        assertTrue(message.contains("getQueriedLootTableId"),
                "消息里必须点名缺失的成员，否则读日志的人不知道该补哪一个，实际是 " + message);
        assertNotNull(failure.getCause(), "原因不能丢，它是「我们没补上」而不是「模组写错」的证据");
    }

    /** 测试自带的假上下文：只有这个方法，用来证明「成员在」这一档真的能用。 */
    public static final class FakeLootContext {

        private final class_2960 queried;

        FakeLootContext(class_2960 queried) {
            this.queried = queried;
        }

        public class_2960 getQueriedLootTableId() {
            return queried;
        }
    }
}
