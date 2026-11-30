package net.minecraftforge.client.event;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.class_304;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.fml.event.IModBusEvent;

/**
 * 登记按键映射（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.client.event.RegisterKeyMappingsEvent}）。
 *
 * <p>语料里 {@code register(KeyMapping)} 19 次：每个加了按键的模组都要在这里登记一次。
 * 上游 1.20.1 的这个事件<b>没有</b> {@code getKeyMapping()} 之类的读取面——它只有 {@code register}，
 * 登记的东西由加载器装进原版的按键表。
 *
 * <p><b>已实现</b>：真登记（有序、可读）、同一个 {@code KeyMapping} 实例重复登记立刻拒绝。
 * <b>未实现</b>：把这张表交给 {@code Minecraft.options.keyMappings}——那一步在客户端装配里，本层还没有消费点。
 */
public class RegisterKeyMappingsEvent extends Event implements IModBusEvent {

    private final List<class_304> mappings = new ArrayList<>();

    public RegisterKeyMappingsEvent() {}

    /** 登记一个按键映射。 */
    public void register(class_304 mapping) {
        Objects.requireNonNull(mapping, "按键映射");
        if (mappings.contains(mapping)) {
            throw new IllegalStateException("CLIENT_KEYMAPPING_DUPLICATE: 这个 KeyMapping 实例已经登记过；"
                    + "重复登记会让按键表里出现两条同实例的项，按键冲突界面会显示两次");
        }
        mappings.add(mapping);
    }

    /** 本次登记的按键（装配点读它）。 */
    public List<class_304> keyMappings() {
        return List.copyOf(mappings);
    }
}
