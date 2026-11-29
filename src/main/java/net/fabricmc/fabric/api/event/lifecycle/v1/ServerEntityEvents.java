package net.fabricmc.fabric.api.event.lifecycle.v1;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.class_1297;
import net.minecraft.class_1304;
import net.minecraft.class_1309;
import net.minecraft.class_1799;
import net.minecraft.class_3218;

/**
 * 上游 {@code fabric-lifecycle-events-v1 0.92.12}（Minecraft 1.20.1）的 {@code ServerEntityEvents}。
 *
 * <h2>对齐情况</h2>
 *
 * <p>上游公开面：{@code ENTITY_LOAD}、{@code ENTITY_UNLOAD}、{@code EQUIPMENT_CHANGE} 三个事件对象与三个
 * 嵌套接口，全部实现，无未实现成员；签名逐字取自 {@code fabric-lifecycle-events-v1-0.92.12.jar} 的
 * {@code javap} 输出：
 *
 * <ul>
 *   <li>{@code onLoad(class_1297, class_3218)} —— 实体进入服务端世界；</li>
 *   <li>{@code onUnload(class_1297, class_3218)} —— 实体离开服务端世界；</li>
 *   <li>{@code onChange(class_1309, class_1304, class_1799, class_1799)} —— 装备槽变化：
 *       生物、槽位、旧物品栈、新物品栈。</li>
 * </ul>
 *
 * <p>这一版上游<b>没有</b> {@code StartTracking} / {@code StopTracking}：它们不在 0.92.12 的公开面里，
 * 所以本类不凭空造它们——凭空多出来的成员会让模组编译通过、运行期指向一段上游没有的语义。
 *
 * <h2>数组语义</h2>
 *
 * <p>void 通知，按注册顺序调用每一个监听器，不提前终止、不吞异常。
 *
 * <h2>派发点</h2>
 *
 * <p>宿主还没有真实派发点：订阅会被记下来，回调一次都不会发生，启动摘要里以 {@code DEBT … EVENT_UNMAPPED} 说明。
 */
public final class ServerEntityEvents {

    private ServerEntityEvents() {
    }

    /** 实体进入服务端世界。 */
    public static final Event<Load> ENTITY_LOAD = EventFactory.createArrayBacked(Load.class,
            listeners -> (entity, world) -> {
                for (Load listener : listeners) {
                    listener.onLoad(entity, world);
                }
            });

    /** 实体离开服务端世界。 */
    public static final Event<Unload> ENTITY_UNLOAD = EventFactory.createArrayBacked(Unload.class,
            listeners -> (entity, world) -> {
                for (Unload listener : listeners) {
                    listener.onUnload(entity, world);
                }
            });

    /** 生物装备槽变化。 */
    public static final Event<EquipmentChange> EQUIPMENT_CHANGE = EventFactory.createArrayBacked(
            EquipmentChange.class,
            listeners -> (entity, slot, previous, current) -> {
                for (EquipmentChange listener : listeners) {
                    listener.onChange(entity, slot, previous, current);
                }
            });

    /** 实体进入世界。 */
    public interface Load {

        void onLoad(class_1297 entity, class_3218 world);
    }

    /** 实体离开世界。 */
    public interface Unload {

        void onUnload(class_1297 entity, class_3218 world);
    }

    /** 装备槽变化。 */
    public interface EquipmentChange {

        /**
         * @param entity   发生变化的生物
         * @param slot     变化的装备槽
         * @param previous 变化前的物品栈
         * @param current  变化后的物品栈
         */
        void onChange(class_1309 entity, class_1304 slot, class_1799 previous, class_1799 current);
    }
}
