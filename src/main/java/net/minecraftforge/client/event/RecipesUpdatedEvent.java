package net.minecraftforge.client.event;

import net.minecraft.class_1863;
import net.minecraftforge.eventbus.api.Event;

/**
 * upstream: Forge 47.4.28 {@code net.minecraftforge.client.event.RecipesUpdatedEvent}
 *
 * <p>客户端从服务端收到并同步完配方之后。不可取消、无结果。{@code RecipeManager} = {@code class_1863}。
 *
 * <p><b>已实现</b>（成员名、描述符、构造器可见性逐条对齐上游 47.4.28）：
 * {@code RecipesUpdatedEvent}（{@code getRecipeManager()}）。
 *
 * <p><b>未实现</b>：派发本身（派发点在宿主的配方同步钩子里）。上游 47.4.28 没有别的成员。
 */
public class RecipesUpdatedEvent extends Event {

    private final class_1863 recipeManager;

    public RecipesUpdatedEvent(class_1863 recipeManager) {
        this.recipeManager = recipeManager;
    }

    public class_1863 getRecipeManager() {
        return recipeManager;
    }
}
