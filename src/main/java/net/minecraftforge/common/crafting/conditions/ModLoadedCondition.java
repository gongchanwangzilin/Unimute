package net.minecraftforge.common.crafting.conditions;

import net.minecraft.class_2960;
import net.minecraftforge.fml.ModList;

/**
 * 「某个模组装了才算」的条件（对标 {@code net.minecraftforge:forge:1.20.1-47.4.28} 里同名类；
 * id {@code forge:mod_loaded} 与 {@code ModList.get().isLoaded(modid)} 的判据按 {@code javap -p -c} 对齐）。
 *
 * <p>判据问的是**我们自己的** {@code ModList}（本次装载的模组表），不去问任何上游加载器——
 * 唯一主导原则里「加载器身份查询由我们作答」那一条的直接体现。
 */
public class ModLoadedCondition implements ICondition {

    private static final class_2960 NAME = new class_2960("forge", "mod_loaded");
    private final String modid;

    public ModLoadedCondition(String modid) {
        this.modid = modid;
    }

    @Override
    public class_2960 getID() {
        return NAME;
    }

    @Override
    public boolean test(IContext context) {
        return ModList.get().isLoaded(modid);
    }

    @Override
    public String toString() {
        return "mod_loaded(" + modid + ")";
    }
}
