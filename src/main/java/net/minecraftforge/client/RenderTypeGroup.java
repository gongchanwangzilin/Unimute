package net.minecraftforge.client;

import net.minecraft.class_1921;

/**
 * 一组功能等价的渲染类型（对标 Forge 1.20.1 / 47.4.28 的 {@code net.minecraftforge.client.RenderTypeGroup}）。
 *
 * <p>上游原文（{@code forge-1.20.1-47.4.28-sources.jar}）：
 * <pre>
 * public record RenderTypeGroup(RenderType block, RenderType entity, RenderType entityFabulous) {
 *     public static RenderTypeGroup EMPTY = new RenderTypeGroup(null, null, null);
 *     RenderTypeGroup {  // 紧凑构造器
 *         if ((block == null) != (entity == null) || (block == null) != (entityFabulous == null))
 *             throw new IllegalArgumentException("The render types in a group must either be all null, or all non-null.");
 *     }
 *     public RenderTypeGroup(RenderType block, RenderType entity) { this(block, entity, entity); }
 *     public boolean isEmpty() { return block == null; }
 * }
 * </pre>
 * 三个都保留：紧凑构造器里的那条不变式是语义的一部分（「要么全有、要么全无」），
 * {@code EMPTY} 是真实例（模组会 `==` 比它、也会直接读它）。
 */
public record RenderTypeGroup(class_1921 block, class_1921 entity, class_1921 entityFabulous) {

    public static RenderTypeGroup EMPTY = new RenderTypeGroup(null, null, null);

    public RenderTypeGroup {
        if ((block == null) != (entity == null) || (block == null) != (entityFabulous == null)) {
            throw new IllegalArgumentException(
                    "The render types in a group must either be all null, or all non-null.");
        }
    }

    public RenderTypeGroup(class_1921 block, class_1921 entity) {
        this(block, entity, entity);
    }

    public boolean isEmpty() {
        return block == null;
    }
}
