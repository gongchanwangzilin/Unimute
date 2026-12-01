package net.minecraftforge.client.event;

import java.util.Map;
import net.minecraft.class_1299;
import net.minecraft.class_2960;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.fml.event.IModBusEvent;

/**
 * upstream: Forge 47.4.28 {@code net.minecraftforge.client.event.RegisterEntitySpectatorShadersEvent}
 *
 * <p>玩家旁观某个实体时用的自定义着色器（原版的例子：苦力怕的绿色滤镜、末影人的反色滤镜）。
 * MC 类型按运行期 intermediary 名：{@code EntityType} = {@code class_1299}、
 * {@code ResourceLocation} = {@code class_2960}。
 *
 * <p><b>注解散发面照抄上游</b>：类上既没有 {@code @Cancelable} 也没有 {@code @HasResult}，
 * 但<b>实现 {@code IModBusEvent}</b>——它在模组自己的事件总线上派发，不在
 * {@code MinecraftForge#EVENT_BUS} 上。少了这个接口，只按 {@code instanceof IModBusEvent} 路由的派发方
 * 会把它塞进主总线，模组的登记就永远不会被看到。
 *
 * <p><b>已实现</b>（成员名、描述符、构造器可见性逐条对齐上游 47.4.28 {@code javap}）：
 * 构造器 {@code (Map<EntityType<?>, ResourceLocation>)}
 * （上游标 {@code @ApiStatus.Internal}，本仓没有那个注解的依赖，可见性按上游的 {@code public} 保留）、
 * {@code register(EntityType<?>, ResourceLocation)}。
 *
 * <p><b>正文语义与上游一致</b>：{@code register} 就是往构造器收下的那张表里 {@code put}，
 * 键相同则后写覆盖先写——上游没有重名拒绝，这里也不加，加了会让正常模组的「覆盖原版条目」变成失败。
 *
 * <p><b>未实现</b>：派发本身，以及「登记完之后把这张表交给旁观着色器查询」那一步。
 * 上游那张表由客户端资源重载时读走的；这里不伪造着色器实例，也不假装登记已经生效。
 */
public class RegisterEntitySpectatorShadersEvent extends Event implements IModBusEvent {

    private final Map<class_1299<?>, class_2960> shaders;

    public RegisterEntitySpectatorShadersEvent(Map<class_1299<?>, class_2960> shaders) {
        this.shaders = shaders;
    }

    /** 给某种实体登记它的旁观着色器。 */
    public void register(class_1299<?> entityType, class_2960 shader) {
        shaders.put(entityType, shader);
    }
}
