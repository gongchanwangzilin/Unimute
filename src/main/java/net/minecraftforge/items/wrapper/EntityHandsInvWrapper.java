package net.minecraftforge.items.wrapper;

import net.minecraft.class_1304;
import net.minecraft.class_1309;

/**
 * 对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.items.wrapper.EntityHandsInvWrapper}：
 * 只暴露实体的**手部**槽（主手、副手）。
 *
 * <p>没有自己的成员——槽的收集、读写、容量全在 {@link EntityEquipmentInvWrapper} 里，
 * 这里只是把类别固定成 {@code EquipmentSlot.Type.HAND}（{@code class_1304.class_1305.field_6177}）。
 * 槽顺序跟枚举声明走：0=主手、1=副手。
 *
 * <p><b>已核的名字</b>：{@code EquipmentSlot}=class_1304，{@code Type.HAND}=class_1304.class_1305.field_6177
 * （{@code javap} 与 {@code mojmap-intermediary-a577a487} 两两对齐）。
 *
 * <p><b>没做的</b>：无。
 */
public class EntityHandsInvWrapper extends EntityEquipmentInvWrapper {

    public EntityHandsInvWrapper(class_1309 entity) {
        super(entity, class_1304.class_1305.field_6177);
    }
}
