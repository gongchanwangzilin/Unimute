package net.minecraftforge.client.event;

import com.mojang.datafixers.util.Pair;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.class_5912;
import net.minecraft.class_5944;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.fml.event.IModBusEvent;

/**
 * upstream: Forge 47.4.28 {@code net.minecraftforge.client.event.RegisterShadersEvent}
 *
 * <p>让模组登记自定义着色器；原版着色器登记完之后派发。在模组事件总线上派发，不可取消、无结果。
 * {@code ShaderInstance} = {@code class_5944}、{@code ResourceProvider} = {@code class_5912}。
 *
 * <p><b>已实现</b>（成员名、描述符、构造器可见性逐条对齐上游 47.4.28）：
 * {@code RegisterShadersEvent}（{@code getResourceProvider()}、{@code registerShader}）。
 *
 * <p><b>未实现</b>：派发本身，以及「登记完之后按顺序加载并回调 {@code onLoaded}」那一步。
 * 上游把「实例 + 回调」成对塞进列表，是因为加载器要在稍后统一编译；所以这里只入列、不编译，
 * 也不伪造「已经加载完成」——回调必须由真正的加载步骤来调。
 */
public class RegisterShadersEvent extends Event implements IModBusEvent {

    private final class_5912 resourceProvider;

    private final List<Pair<class_5944, Consumer<class_5944>>> shaderList;

    public RegisterShadersEvent(class_5912 resourceProvider,
            List<Pair<class_5944, Consumer<class_5944>>> shaderList) {
        this.resourceProvider = resourceProvider;
        this.shaderList = shaderList;
    }

    /** 客户端侧的资源来源：建 {@code ShaderInstance} 时必须拿它当 resource provider。 */
    public class_5912 getResourceProvider() {
        return resourceProvider;
    }

    /** 登记一个着色器，以及它加载完成时的回调。 */
    public void registerShader(class_5944 shaderInstance, Consumer<class_5944> onLoaded) {
        shaderList.add(Pair.of(shaderInstance, onLoaded));
    }
}
