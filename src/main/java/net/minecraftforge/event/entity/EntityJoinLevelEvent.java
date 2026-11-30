package net.minecraftforge.event.entity;

import java.util.Objects;
import net.minecraft.class_1297;
import net.minecraft.class_1937;

/**
 * 实体进入某个关卡（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.event.entity.EntityJoinLevelEvent}）。
 *
 * <p>上游形状（{@code javap -p} 原文）：两个构造器 {@code (Entity, Level)} 与
 * {@code (Entity, Level, boolean)}、{@code getLevel(): Level}、以及 public final 字段 {@code loadedFromDisk}。
 * 三参构造器里的 {@code boolean} 直接进那个字段——**它区分「从存档读进来」与「运行期新生成」**，
 * 模组按它决定要不要做一次性的初始化，所以不能省。
 */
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
