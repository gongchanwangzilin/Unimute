package net.minecraftforge.client.event;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import net.minecraft.class_1299;
import net.minecraft.class_2591;
import net.minecraft.class_5614;
import net.minecraft.class_5617;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.fml.event.IModBusEvent;

/**
 * 客户端渲染器登记（对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.client.event.EntityRenderersEvent}）。
 *
 * <p>语料里它只被用到一档：{@code EntityRenderersEvent.RegisterRenderers} 的两个登记方法
 * （{@code registerEntityRenderer} 35 次、{@code registerBlockEntityRenderer} 10 次），
 * 是每个带实体的模组在 {@code FMLClientSetupEvent} 里必走的一步。
 *
 * <p><b>已实现</b>：两条登记是真的写进本事件自己的表里，**重复登记同一类型立刻拒绝**——
 * 上游对重复登记也是抛（后到者为重会让先登记的渲染器静默消失，玩家看到的是「实体是个紫色方块」）。
 *
 * <p><b>未实现</b>：把这张表交给真正的渲染器分派（{@code EntityRenderers} / {@code BlockEntityRenderers}
 * 的注册表填充）。那一步在客户端装配里，本层还没有消费点；表留在这里，等装配接上时直接读它，
 * 不另建一份——同一件事只许有一个实现。
 */
public class EntityRenderersEvent extends Event implements IModBusEvent {

    protected EntityRenderersEvent() {}

    /** 登记实体与方块实体的渲染器工厂。 */
    public static class RegisterRenderers extends EntityRenderersEvent {

        private final Map<class_1299, class_5617> entityRenderers = new LinkedHashMap<>();

        private final Map<class_2591, class_5614> blockEntityRenderers = new LinkedHashMap<>();

        public RegisterRenderers() {}

        /** 给某种实体登记渲染器工厂。 */
        public <T extends net.minecraft.class_1297> void registerEntityRenderer(
                class_1299 type, class_5617 provider) {
            Objects.requireNonNull(type, "实体类型");
            Objects.requireNonNull(provider, "实体渲染器工厂");
            class_5617 previous = entityRenderers.putIfAbsent(type, provider);
            if (previous != null) {
                throw new IllegalStateException("CLIENT_RENDERER_DUPLICATE: 实体类型 " + type
                        + " 已经有渲染器工厂登记过（重复登记是模组冲突，不是可协调的降级场景）");
            }
        }

        /** 给某种方块实体登记渲染器工厂。 */
        public <T extends net.minecraft.class_2586> void registerBlockEntityRenderer(
                class_2591 type, class_5614 provider) {
            Objects.requireNonNull(type, "方块实体类型");
            Objects.requireNonNull(provider, "方块实体渲染器工厂");
            class_5614 previous = blockEntityRenderers.putIfAbsent(type, provider);
            if (previous != null) {
                throw new IllegalStateException("CLIENT_RENDERER_DUPLICATE: 方块实体类型 " + type
                        + " 已经有渲染器工厂登记过（重复登记是模组冲突）");
            }
        }

        /** 本次登记的实体渲染器工厂（装配点读它；返回只读视图，免得调用方以为能改）。 */
        public Map<class_1299, class_5617> entityRenderers() {
            return Map.copyOf(entityRenderers);
        }

        /** 本次登记的方块实体渲染器工厂。 */
        public Map<class_2591, class_5614> blockEntityRenderers() {
            return Map.copyOf(blockEntityRenderers);
        }
    }
}
