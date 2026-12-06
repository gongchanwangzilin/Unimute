package net.minecraftforge.common.loot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * 「补丁成员缺失时响亮失败」的判据。
 *
 * <p>这是本类在单测环境里**唯一可验**的方向：{@code LootTableIdCondition#test} 依赖 donor 在运行期补进
 * {@code class_47} 的 {@code getQueriedLootTableId()}，而测试视图里没有该成员——所以类初始化就会抛
 * {@code IllegalStateException("SHIM_PATCH_MEMBER_ABSENT: …")}（被 JVM 包成 {@code ExceptionInInitializerError}）。
 *
 * <p>正向语义（{@code UNKNOWN ⇒ test} 为 {@code false}）不在单测里验：它需要真 {@code LootContext}，
 * 由真机探针与战利品条件求值那条路验。**本测试刻意不造 {@code class_47} 桩**——影子桩会遮蔽真类，
 * 今天已因此产出过一条假结论。
 */
class LootTableIdConditionPatchMemberTest {

    @Test
    void missingPatchMemberFailsLoudlyInsteadOfReturningAValue() {
        ExceptionInInitializerError failure = assertThrows(ExceptionInInitializerError.class,
                () -> Class.forName("net.minecraftforge.common.loot.LootTableIdCondition"));

        Throwable cause = failure.getCause();
        assertNotNull(cause, "类初始化失败必须带原因，不许丢成一句 null cause");
        assertTrue(cause instanceof IllegalStateException,
                "原因应当是带码的 IllegalStateException，实际是 " + cause.getClass().getName());
        String message = cause.getMessage();
        assertTrue(message != null && message.contains("SHIM_PATCH_MEMBER_ABSENT"),
                "消息里必须带 SHIM_PATCH_MEMBER_ABSENT 码，实际是 " + message);
        assertEquals(true, message.contains("getQueriedLootTableId"),
                "消息里必须点名缺失的成员，否则读日志的人不知道该补哪一个");
    }
}
