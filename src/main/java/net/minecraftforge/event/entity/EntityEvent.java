package net.minecraftforge.event.entity;

import java.util.Objects;
import net.minecraft.class_1297;
import net.minecraftforge.eventbus.api.Event;

/**
 * 实体事件的基类（对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.event.entity.EntityEvent}）。
 *
 * <p>上游有两个成员：构造器 {@code (Entity)} 与 {@code getEntity(): Entity}。这里的 {@code Entity} 是运行期
 * intermediary 的 {@code net.minecraft.class_1297}——模组字节码的描述符里就是这个名字（它们按 Fabric 的
 * intermediary 视图编译后再被我们接受），所以垫片必须用同一个名字，否则 {@code getEntity()} 的描述符对不上，
 * 链接期是 {@code NoSuchMethodError}。
 */
public class EntityEvent extends Event {

    private final class_1297 entity;

    public EntityEvent(class_1297 entity) {
        this.entity = Objects.requireNonNull(entity, "entity");
    }

    public class_1297 getEntity() {
        return entity;
    }
}
