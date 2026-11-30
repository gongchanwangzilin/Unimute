package net.minecraftforge.event.level;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import net.minecraft.class_1311;
import net.minecraft.class_1936;
import net.minecraft.class_2338;
import net.minecraft.class_5268;
import net.minecraft.class_5483;
import net.minecraft.class_6012;
import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraftforge.eventbus.api.Event;

/**
 * 关卡（维度）装载/卸载事件（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.event.level.LevelEvent}）。
 *
 * <p>上游形状：基类构造器 {@code (LevelAccessor)} 与 {@code getLevel(): LevelAccessor}；
 * 子类 {@code Load} / {@code Unload} / {@code Save} 只多一个同形构造器；{@code CreateSpawnPosition}
 * 带 {@code ServerLevelData}；{@code PotentialSpawns} 带生物生成候选表（可增删）。
 * 逐个成员按上游声明，缺一个就是模组链接期的 {@code NoSuchMethodError}。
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

    /** 关卡保存前。上游无额外成员。 */
    public static class Save extends LevelEvent {

        public Save(class_1936 level) {
            super(level);
        }
    }

    /** 生成出生点：{@code settings} 可被模组改写。上游标 {@code @Cancelable}。 */
    @Cancelable
    public static class CreateSpawnPosition extends LevelEvent {

        private final class_5268 settings;

        public CreateSpawnPosition(class_1936 level, class_5268 settings) {
            super(level);
            this.settings = Objects.requireNonNull(settings, "settings");
        }

        public class_5268 getSettings() {
            return settings;
        }
    }

    /**
     * 生物生成候选表：模组在这里增删 {@code SpawnerData}。
     *
     * <p>上游把传进来的 {@code WeightedRandomList} 解开成可写 {@code ArrayList}，
     * 再把同一份列表包成不可变视图给读者——所以 {@code getSpawnerDataList()} 看到的是**实时**改动，
     * 不是快照。这里保持同一形状：同一个 {@code list} 支撑写与读。
     */
    @Cancelable
    public static class PotentialSpawns extends LevelEvent {

        private final class_1311 mobcategory;
        private final class_2338 pos;
        private final List<class_5483.class_1964> list;
        private final List<class_5483.class_1964> view;

        public PotentialSpawns(class_1936 level, class_1311 category, class_2338 pos,
                               class_6012<class_5483.class_1964> oldList) {
            super(level);
            this.pos = pos;
            this.mobcategory = category;
            this.list = oldList.method_34993() ? new ArrayList<>() : new ArrayList<>(oldList.method_34994());
            this.view = Collections.unmodifiableList(list);
        }

        public class_1311 getMobCategory() {
            return mobcategory;
        }

        public class_2338 getPos() {
            return pos;
        }

        public List<class_5483.class_1964> getSpawnerDataList() {
            return view;
        }

        public void addSpawnerData(class_5483.class_1964 data) {
            list.add(data);
        }

        public boolean removeSpawnerData(class_5483.class_1964 data) {
            return list.remove(data);
        }
    }
}
