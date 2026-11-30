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
 * 关卡（维度）装载/卸载/保存/出生点/刷怪候选事件（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.event.level.LevelEvent}）。
 *
 * <p>上游形状：基类构造器 {@code (LevelAccessor)} 与 {@code getLevel(): LevelAccessor}；
 * 子类 {@code Load} / {@code Unload} / {@code Save} 只多一个同形构造器，没有额外成员；
 * {@code CreateSpawnPosition} 多一个 {@code ServerLevelData} 与 {@code getSettings()}；
 * {@code PotentialSpawns} 多一个刷怪候选列表，可增删。
 *
 * <p>类型映射（intermediary，写在源码里是点号形态）：
 * <ul>
 *   <li>{@code LevelAccessor} → {@code net.minecraft.class_1936}；</li>
 *   <li>{@code ServerLevelData} → {@code net.minecraft.class_5268}；</li>
 *   <li>{@code MobCategory} → {@code net.minecraft.class_1311}（枚举）；</li>
 *   <li>{@code BlockPos} → {@code net.minecraft.class_2338}；</li>
 *   <li>{@code WeightedRandomList} → {@code net.minecraft.class_6012}<code>&lt;E extends class_6008&gt;</code>；</li>
 *   <li>{@code MobSpawnSettings.SpawnerData} → {@code net.minecraft.class_5483.class_1964}
 *       （{@code MobSpawnSettings} 本身是 {@code class_5483}，不是 {@code class_1315}——
 *       后者在 1.20.1 里是 {@code SpawnGroupData}）。</li>
 * </ul>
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

    /** 关卡保存：模组用它把按维度的数据落盘。 */
    public static class Save extends LevelEvent {

        public Save(class_1936 level) {
            super(level);
        }
    }

    /**
     * 一个服务端关卡首次初始化、需要选出生点时触发。可取消：取消后跳过原版的出生点选择逻辑。
     */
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
     * 构建「指定坐标上可以刷出的实体」列表时触发。
     *
     * <p>加进列表的条目必须是全局唯一的实例。可取消：取消后候选列表为空，等于这个坐标不刷怪。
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
            this.pos = Objects.requireNonNull(pos, "pos");
            this.mobcategory = Objects.requireNonNull(category, "category");
            if (!oldList.method_34993()) {
                this.list = new ArrayList<>(oldList.method_34994());
            } else {
                this.list = new ArrayList<>();
            }

            this.view = Collections.unmodifiableList(list);
        }

        /** {@return 刷怪列表里生物的分类} */
        public class_1311 getMobCategory() {
            return mobcategory;
        }

        /** {@return 被选中的生物将生成在哪个方块坐标} */
        public class_2338 getPos() {
            return pos;
        }

        /** {@return 可能刷出的生物列表（只读视图）} */
        public List<class_5483.class_1964> getSpawnerDataList() {
            return view;
        }

        /** 往刷怪候选列表追加一条。 */
        public void addSpawnerData(class_5483.class_1964 data) {
            list.add(data);
        }

        /** 从刷怪候选列表移除一条；{@return 列表里原本是否含有该条} */
        public boolean removeSpawnerData(class_5483.class_1964 data) {
            return list.remove(data);
        }
    }
}
