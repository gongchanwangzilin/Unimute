package net.minecraftforge.items.wrapper;

import net.minecraft.class_1304;
import net.minecraft.class_1309;

/**
 * 对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.items.wrapper.EntityArmorInvWrapper}：
 * 只暴露实体的**护甲**槽。
 *
 * <p>没有自己的成员——槽的收集、读写、容量全在 {@link EntityEquipmentInvWrapper} 里，
 * 这里只是把类别固定成 {@code EquipmentSlot.Type.ARMOR}（{@code class_1304.class_1305.field_6178}）。
 * 槽顺序跟枚举声明走：0=脚、1=腿、2=胸、3=头。
 *
 * <p><b>已核的名字</b>：{@code EquipmentSlot}=class_1304，{@code Type.ARMOR}=class_1304.class_1305.field_6178
 * （{@code javap} 与 {@code mojmap-intermediary-a577a487} 两两对齐）。
 *
 * <p><b>没做的</b>：无。
 */
public class EntityArmorInvWrapper extends EntityEquipmentInvWrapper {

    public EntityArmorInvWrapper(final class_1309 entity) {
        super(entity, class_1304.class_1305.field_6178);
    }
}
