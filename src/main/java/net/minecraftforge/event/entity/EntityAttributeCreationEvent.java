package net.minecraftforge.event.entity;

import java.util.Map;
import java.util.Objects;
import net.minecraft.class_1299;
import net.minecraft.class_1309;
import net.minecraft.class_5132;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.fml.event.IModBusEvent;

/**
 * 实体属性注册（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.event.entity.EntityAttributeCreationEvent}）。
 *
 * <p>模组在 mod 总线上写一行 {@code event.put(MyEntities.FOO, FooEntity.createAttributes())}，
 * 这一行必须是<b>真的把 supplier 收进来</b>：上游语义就是往传入的 map 里 {@code put}，
 * 之后原版建实体时按类型取。所以这里不做任何转换，也不吞掉重复键——上游 {@code Map#put} 的覆盖语义
 * 就是它自己的语义，我们照抄。（同一个 {@code EntityType} 注册两次是模组自己的事，与我们的冲突判据无关：
 * 那条管的是类名与注册项 id，不管这张属性表。）
 */
public class EntityAttributeCreationEvent extends Event implements IModBusEvent {

    private final Map<class_1299<? extends class_1309>, class_5132> attributes;

    public EntityAttributeCreationEvent(Map<class_1299<? extends class_1309>, class_5132> attributes) {
        this.attributes = Objects.requireNonNull(attributes, "attributes");
    }

    public void put(class_1299<? extends class_1309> entityType, class_5132 attributes) {
        this.attributes.put(Objects.requireNonNull(entityType, "entityType"),
                Objects.requireNonNull(attributes, "attributes"));
    }
}
