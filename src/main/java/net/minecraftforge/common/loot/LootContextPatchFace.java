package net.minecraftforge.common.loot;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import net.minecraft.class_2960;

/**
 * 补丁面成员 {@code class_47#getQueriedLootTableId()} 的唯一取用点。
 *
 * <p><b>为什么单独一个类</b>：{@code LootContext#getQueriedLootTableId()} 是 Forge 在运行期由 donor 注入到
 * {@code class_47} 上的成员，不在我们的编译视图里（{@code compileOnly} 是原始 intermediary jar + AT 视图，
 * AT 只放宽访问、不新增成员），所以只能走 {@link MethodHandles}。取用逻辑本身没有任何原版父类型，
 * 因此它可以被单测直接加载与验证；{@link LootTableIdCondition} 反过来带着 {@code class_5341} 这些原版接口，
 * 单测视图里没有它们的桩，加载即失败——判据放在这个类上才有办法验。
 *
 * <p><b>失败只许响亮</b>：类在、成员不在时抛带码的 {@link IllegalStateException}，
 * 绝不返回 {@code null} 或返回哨兵值兜底——那是把「补丁面没落地」伪装成「模组没设表 id」，
 * 两种结论对玩家的意义完全相反。整个 {@code class_47} 都不在视图里时由调用方的类字面量解析先失败
 * （{@code NoClassDefFoundError}），同样不会静默。
 */
final class LootContextPatchFace {

    /** 上游补丁成员的原始名字（Forge 1.20.1 / 47.4.28）。 */
    private static final String MEMBER = "getQueriedLootTableId";

    private LootContextPatchFace() {
    }

    /**
     * 取 {@code lootContext#getQueriedLootTableId()} 的虚调用句柄。
     *
     * @param lootContext 运行期的 {@code LootContext} 类型
     * @throws IllegalStateException 该类上没有该成员（码 {@code SHIM_PATCH_MEMBER_ABSENT}）
     */
    static MethodHandle getter(Class<?> lootContext) {
        try {
            return MethodHandles.publicLookup()
                    .findVirtual(lootContext, MEMBER, MethodType.methodType(class_2960.class));
        } catch (ReflectiveOperationException absent) {
            throw new IllegalStateException(
                    "SHIM_PATCH_MEMBER_ABSENT: " + lootContext.getName() + "#" + MEMBER + "() 不在运行期类上——"
                            + "LootContext 的补丁面没有落地，LootTableIdCondition#test 无真值可用",
                    absent);
        }
    }
}
