package net.minecraftforge.client.event;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.class_1792;
import net.minecraft.class_1935;
import net.minecraftforge.client.IItemDecorator;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.fml.event.IModBusEvent;

/**
 * upstream: Forge 47.4.28 {@code net.minecraftforge.client.event.RegisterItemDecorationsEvent}
 *
 * <p>把 {@code IItemDecorator} 挂到某个物品上（画在格子里的额外内容，比如背包类模组的角标）。
 * 在模组自己的事件总线上派发（{@code implements IModBusEvent}），不可取消、无结果。
 * {@code Item} = {@code class_1792}、{@code ItemLike} = {@code class_1935}。
 *
 * <p><b>已实现</b>（成员名、描述符、构造器可见性逐条对齐上游 47.4.28）：
 * {@code RegisterItemDecorationsEvent}（{@code register(ItemLike, IItemDecorator)}）。
 *
 * <p><b>未实现</b>：派发本身（派发点在宿主的模组事件总线装配里）。上游 47.4.28 没有别的成员。
 *
 * <p>入参的 {@code Map} 由派发方持有并最终交给渲染路径；这里只往里写，不做拷贝——
 * 拷贝一份会变成「挂上了但渲染时看不到」那种不报错的失效。
 */
public class RegisterItemDecorationsEvent extends Event implements IModBusEvent {

    private final Map<class_1792, List<IItemDecorator>> decorators;

    public RegisterItemDecorationsEvent(Map<class_1792, List<IItemDecorator>> decorators) {
        this.decorators = decorators;
    }

    /** 给一个物品挂一条装饰。 */
    public void register(class_1935 itemLike, IItemDecorator decorator) {
        List<IItemDecorator> itemDecoratorList = decorators.computeIfAbsent(itemLike.method_8389(),
                item -> new ArrayList<>());
        itemDecoratorList.add(decorator);
    }
}
