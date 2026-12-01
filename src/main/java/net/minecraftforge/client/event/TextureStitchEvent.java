package net.minecraftforge.client.event;

import net.minecraft.class_1059;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.fml.event.IModBusEvent;

/**
 * upstream: Forge 47.4.28 {@code net.minecraftforge.client.event.TextureStitchEvent}
 *
 * <p>贴图集 stitch 完成之后。在模组事件总线上派发，不可取消、无结果。
 * {@code TextureAtlas} = {@code class_1059}。
 *
 * <p><b>已实现</b>（成员名、描述符、构造器可见性逐条对齐上游 47.4.28）：
 * {@code TextureStitchEvent}（{@code getAtlas()}）、{@code TextureStitchEvent.Post}。
 *
 * <p><b>上游没有 {@code Pre}</b>，本类也不声明它。47.4.28 的源码里 {@code Pre}（带
 * {@code addSprite} 那一档）是<b>整段注释掉的</b>——「改用 atlas 的 JSON 描述来加 sprite」。
 * 造一个上游不存在的 {@code Pre} 出来，等于给「我们支持在 Pre 里加 sprite」这句话背书，
 * 而实际派发点不会存在；需要加 sprite 的模组走 atlas JSON。
 *
 * <p><b>未实现</b>：派发本身（派发点在宿主的贴图集装配里）。上游 47.4.28 没有别的成员。
 */
public class TextureStitchEvent extends Event implements IModBusEvent {

    private final class_1059 atlas;

    public TextureStitchEvent(class_1059 atlas) {
        this.atlas = atlas;
    }

    public class_1059 getAtlas() {
        return atlas;
    }

    /** 贴图集 stitch 完成、其中所有贴图都加载完之后。 */
    public static class Post extends TextureStitchEvent {

        public Post(class_1059 map) {
            super(map);
        }
    }
}
