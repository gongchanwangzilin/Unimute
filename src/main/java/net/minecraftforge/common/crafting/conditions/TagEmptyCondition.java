package net.minecraftforge.common.crafting.conditions;

import java.util.Collection;
import net.minecraft.class_1792;
import net.minecraft.class_2960;
import net.minecraft.class_7924;
import net.minecraft.class_6862;
import net.minecraftforge.common.crafting.conditions.ICondition.IContext;

/**
 * 「某个物品标签为空」的条件（对标 {@code net.minecraftforge:forge:1.20.1-47.4.28} 里同名类；
 * id {@code forge:tag_empty}、三个构造器与 {@code context.getTag(tag).isEmpty()} 判据按 {@code javap -p -c} 对齐）。
 *
 * <p>三个构造器：{@code (String location)} 走 {@code new ResourceLocation(String)}（单串形态），
 * {@code (String namespace, String path)} 走两参形态，两者最后都 {@code TagKey.create(Registries.ITEM, …)}；
 * {@code (ResourceLocation)} 直接给键。
 *
 * <p>判据是「这一次求值上下文里的标签成员为空」，**不是**「注册表里没有这个标签名」。
 * 两者在「标签声明了但没成员」时结果相同；标签根本不存在时这条答 {@code true}（上下文给空集合），
 * 而那正是上游的行为——别在这里改成「先查注册表里有没有」。
 */
public class TagEmptyCondition implements ICondition {

    private static final class_2960 NAME = new class_2960("forge", "tag_empty");
    private final class_6862<class_1792> tag;

    public TagEmptyCondition(String location) {
        this(new class_2960(location));
    }

    public TagEmptyCondition(String namespace, String path) {
        this(new class_2960(namespace, path));
    }

    public TagEmptyCondition(class_2960 tagName) {
        this.tag = class_6862.method_40092(class_7924.field_41197, tagName);
    }

    @Override
    public class_2960 getID() {
        return NAME;
    }

    @Override
    public boolean test(IContext context) {
        Collection<?> entries = context.getTag(tag);
        return entries.isEmpty();
    }

    @Override
    public String toString() {
        return "tag_empty(" + tag + ")";
    }
}
