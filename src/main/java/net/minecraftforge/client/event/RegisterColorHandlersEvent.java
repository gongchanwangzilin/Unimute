package net.minecraftforge.client.event;

import com.google.common.collect.ImmutableList;
import java.util.Objects;
import net.minecraft.class_1935;
import net.minecraft.class_2248;
import net.minecraft.class_322;
import net.minecraft.class_324;
import net.minecraft.class_325;
import net.minecraft.class_326;
import net.minecraft.class_6539;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.fml.event.IModBusEvent;

/**
 * upstream: Forge 47.4.28 {@code net.minecraftforge.client.event.RegisterColorHandlersEvent}
 *
 * <p>机械移植自 {@code forge-1.20.1-47.4.28-sources.jar}：三个嵌套子类 {@code Block} / {@code Item} /
 * {@code ColorResolvers} 的名字、构造器描述符与访问器与上游一致；MC 类型写 intermediary 名
 * （{@code class_324} = {@code BlockColors}、{@code class_322} = {@code BlockColor}，依
 * {@code libs/minecraft-1.20.1-intermediary.jar} 的类名 + 描述符逐条核对）。
 *
 * <p><b>已实现</b>：
 * <ul>
 *   <li>{@code Block(class_324)} / {@code getBlockColors()} /
 *       {@code register(class_322, class_2248...)} —— 登记直接落到传进来的那块
 *       {@code BlockColors} 上（{@code method_1690(Lclass_322;[Lclass_2248;)V}，就是上游
 *       {@code blockColors.m_92589_(...)} 的同一处）；</li>
 *   <li>{@code Item(class_325, class_324)} / {@code getItemColors()} / {@code getBlockColors()} /
 *       {@code register(class_326, class_1935...)} —— 落到 {@code ItemColors#method_1708}；</li>
 *   <li>{@code ColorResolvers(ImmutableList.Builder)} / {@code register(class_6539)} —— 往上游给的
 *       builder 里 add，与上游同一条路径。</li>
 * </ul>
 * <b>未实现</b>：无成员缺项。事件的触发时机（客户端装配时 fire 这三个子类）在本层的宿主装配里，
 * 这一轮没有消费点；本文件只保证模组登记的那条路是真的。
 *
 * <p>为什么登记必须写进传进来的注册表而不是本类自己的表：这两个子类的**全部语义**就是「把处理器写进
 * {@code BlockColors}/{@code ItemColors}」。另存一张表再等一次搬运，等于给同一件事造两个入口——
 * 搬运漏了的那天，模组的染色在游戏里静默不生效，而日志里一行都没有。
 */
public abstract class RegisterColorHandlersEvent extends Event implements IModBusEvent {

    protected RegisterColorHandlersEvent() {}

    /** 登记方块染色处理器。 */
    public static class Block extends RegisterColorHandlersEvent {

        private final class_324 blockColors;

        public Block(class_324 blockColors) {
            this.blockColors = Objects.requireNonNull(blockColors, "BlockColors 注册表");
        }

        public class_324 getBlockColors() {
            return blockColors;
        }

        public void register(class_322 blockColor, class_2248... blocks) {
            blockColors.method_1690(Objects.requireNonNull(blockColor, "方块染色处理器"), blocks);
        }
    }

    /** 登记物品染色处理器；其中的方块染色注册表只用来转交给各自的方块染色。 */
    public static class Item extends RegisterColorHandlersEvent {

        private final class_325 itemColors;

        private final class_324 blockColors;

        public Item(class_325 itemColors, class_324 blockColors) {
            this.itemColors = Objects.requireNonNull(itemColors, "ItemColors 注册表");
            this.blockColors = Objects.requireNonNull(blockColors, "BlockColors 注册表");
        }

        public class_325 getItemColors() {
            return itemColors;
        }

        public class_324 getBlockColors() {
            return blockColors;
        }

        public void register(class_326 itemColor, class_1935... items) {
            itemColors.method_1708(Objects.requireNonNull(itemColor, "物品染色处理器"), items);
        }
    }

    /**
     * 登记 {@code ColorResolver}（供 {@code BlockAndTintGetter#getBlockTint} 用的自定义染色解算器）。
     *
     * <p>这一档只往上游递进来的 {@code ImmutableList.Builder} 里 add：解算器最终进哪张表由调用方决定，
     * 我们在事件里另建一张只会让「登记了但不生效」多一个无声入口。
     */
    public static class ColorResolvers extends RegisterColorHandlersEvent {

        private final ImmutableList.Builder<class_6539> builder;

        public ColorResolvers(ImmutableList.Builder<class_6539> builder) {
            this.builder = Objects.requireNonNull(builder, "ColorResolver 构造器");
        }

        public void register(class_6539 resolver) {
            this.builder.add(Objects.requireNonNull(resolver, "染色解算器"));
        }
    }
}
