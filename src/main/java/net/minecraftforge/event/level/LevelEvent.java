package net.minecraftforge.event.level;

import java.util.Objects;
import net.minecraft.class_1936;
import net.minecraftforge.eventbus.api.Event;

/**
 * 关卡（维度）装载/卸载事件（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.event.level.LevelEvent}）。
 *
 * <p>上游形状：基类构造器 {@code (LevelAccessor)} 与 {@code getLevel(): LevelAccessor}；
 * 两个子类 {@code Load} / {@code Unload} 只多一个同形构造器，没有额外成员。
 * 类型用 intermediary 名 {@code net.minecraft.class_1936}——那是模组字节码描述符里的名字。
 */
public class LevelEvent extends Event {

    private final class_1936 level;

    public LevelEvent(class_1936 level) {
        this.level = Objects.requireNonNull(level, "level");
    }

    public class_1936 getLevel() {
        return level;
    }

    /** 关卡装载完成。 */
    public static class Load extends LevelEvent {

        public Load(class_1936 level) {
            super(level);
        }
    }

    /** 关卡卸载：模组用它清理按维度缓存的数据。 */
    public static class Unload extends LevelEvent {

        public Unload(class_1936 level) {
            super(level);
        }
    }
}
