package net.minecraftforge.event.entity;

import java.util.Objects;
import net.minecraft.class_1297;
import net.minecraft.class_1937;
import net.minecraftforge.eventbus.api.Cancelable;

/**
 * 实体进入某个关卡（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.event.entity.EntityJoinLevelEvent}）。
 *
 * <p>上游形状（{@code javap -p -s} 原文）：两个构造器 {@code (Entity, Level)} 与
 * {@code (Entity, Level, boolean)}、{@code getLevel(): Level}、以及 public final 字段 {@code loadedFromDisk}。
 * 三参构造器里的 {@code boolean} 直接进那个字段——**它区分「从存档读进来」与「运行期新生成」**，
 * 模组按它决定要不要做一次性的初始化，所以不能省。
 *
 * <p><b>可取消（本轮更正）</b>：上游类级注解是 {@code @Cancelable}（{@code javap -v} 的
 * {@code RuntimeVisibleAnnotations: net.minecraftforge.eventbus.api.Cancelable}）。
 * 此前本类漏了它，而 {@code setCanceled(true)} 在不可取消的事件上会抛
 * {@code UnsupportedOperationException}——「阻止实体进入世界」是这类事件最常见的用法，
 * 少了注解就是运行期一调就崩。补齐后与原版派发点的语义一致。
 */
@Cancelable
public class EntityJoinLevelEvent extends EntityEvent {

    private final class_1937 level;

    public final boolean loadedFromDisk;

    public EntityJoinLevelEvent(class_1297 entity, class_1937 level) {
        this(entity, level, false);
    }

    public EntityJoinLevelEvent(class_1297 entity, class_1937 level, boolean loadedFromDisk) {
        super(entity);
        this.level = Objects.requireNonNull(level, "level");
        this.loadedFromDisk = loadedFromDisk;
    }

    public class_1937 getLevel() {
        return level;
    }

    public boolean loadedFromDisk() {
        return loadedFromDisk;
    }
}
