package net.minecraftforge.event.entity;

import java.util.Map;
import java.util.Objects;
import net.minecraft.class_1299;
import net.minecraft.class_1309;
import net.minecraft.class_5132;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.fml.event.IModBusEvent;

/**
 * 实体属性注册（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.event.entity.EntityAttributeCreationEvent}）。
 *
 * <p>模组在 mod 总线上写一行 {@code event.put(MyEntities.FOO, FooEntity.createAttributes())}，
 * 这一行必须是<b>真的把 supplier 收进来</b>：上游语义就是往传入的 map 里 {@code put}，
 * 之后原版建实体时按类型取。
 *
 * <p><b>重复注册必须当场抛，这是上游的严格度</b>：上游的判据是
 * {@code if (DefaultAttributes.hasSupplier(entity)) throw new IllegalStateException("Duplicate DefaultAttributes entry: " + entity);}
 * ——同一个实体类型的属性只能有一份。我们这边没有 {@code DefaultAttributes} 这层垫片，
 * 等价判据是「这张表里已经有这个类型」：{@code putIfAbsent} 拿到旧值就是重复。
 *
 * <p>为什么不能用 {@code Map#put} 的覆盖语义：那是**我们比上游更宽**，而更宽的代价是
 * 后注册者悄悄赢——先注册者的属性整族失效，玩家看到的是一半属性不生效，日志里一行都没有。
 * 冲突类一律显式，且要指名「哪个实体类型、先注册的是谁、现在是谁在注册」。
 */
public class EntityAttributeCreationEvent extends Event implements IModBusEvent {

    /**
     * 每个实体类型第一次被谁注册（模组 id）。{@code WeakHashMap} 让实体类型实例被回收后条目自己消失。
     *
     * <p>为什么要单记一份：上游的 `put` 只拿到 map，重复时能说出实体类型却说不出「谁先注册的」。
     * 按模组投递时每个模组各拿一个事件实例、共用同一张表，所以这个归属必须在事件实例之外记。
     */
    private static final Map<class_1299<?>, String> SOURCES =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    private final Map<class_1299<? extends class_1309>, class_5132> attributes;

    public EntityAttributeCreationEvent(Map<class_1299<? extends class_1309>, class_5132> attributes) {
        this.attributes = Objects.requireNonNull(attributes, "attributes");
    }

    public void put(class_1299<? extends class_1309> entityType, class_5132 attributes) {
        Objects.requireNonNull(entityType, "entityType");
        Objects.requireNonNull(attributes, "attributes");
        class_5132 existing = this.attributes.get(entityType);
        if (existing != null) {
            // 先读后写：表已经有这个类型就是重复，先注册者的归属从 SOURCES 取（没有就是表被别处预填过）。
            throw new IllegalStateException("实体属性重复注册：" + entityType + " 已由 " + label(SOURCES.get(entityType))
                    + " 注册，现在又由 " + label(dev.unimute.host.HostBridge.currentMod())
                    + " 注册；上游对重复实体类型直接抛（Duplicate DefaultAttributes entry），我们照此处理——"
                    + "静默覆盖会让先注册者的属性整族失效，而日志里看不出来");
        }
        this.attributes.put(entityType, attributes);
        SOURCES.putIfAbsent(entityType, dev.unimute.host.HostBridge.currentMod());
    }

    /** 归属为空时写成人能读的「未知来源」，不留空串。 */
    private static String label(String modId) {
        return modId == null || modId.isBlank() ? "<未知来源>" : modId;
    }
}
