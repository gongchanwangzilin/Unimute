package net.minecraftforge.event;

import com.google.common.collect.HashMultimap;
import com.google.common.collect.Multimap;
import com.google.common.collect.Multimaps;
import java.util.Collection;
import net.minecraftforge.eventbus.api.Event;
import net.minecraft.class_1304;
import net.minecraft.class_1320;
import net.minecraft.class_1322;
import net.minecraft.class_1799;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 ItemAttributeModifierEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
public class ItemAttributeModifierEvent extends Event
{
    private final class_1799 stack;
    private final class_1304 slotType;
    private final Multimap<class_1320, class_1322> originalModifiers;
    private Multimap<class_1320, class_1322> unmodifiableModifiers;
    private Multimap<class_1320, class_1322> modifiableModifiers;

    public ItemAttributeModifierEvent(class_1799 stack, class_1304 slotType, Multimap<class_1320, class_1322> modifiers)
    {
        this.stack = stack;
        this.slotType = slotType;
        this.unmodifiableModifiers = this.originalModifiers = modifiers;
    }

    public Multimap<class_1320, class_1322> getModifiers()
    {
        return this.unmodifiableModifiers;
    }

    public Multimap<class_1320, class_1322> getOriginalModifiers()
    {
        return this.originalModifiers;
    }

    private Multimap<class_1320, class_1322> getModifiableMap()
    {
        if (this.modifiableModifiers == null)
        {
            this.modifiableModifiers = HashMultimap.create(this.originalModifiers);
            this.unmodifiableModifiers = Multimaps.unmodifiableMultimap(this.modifiableModifiers);
        }
        return this.modifiableModifiers;
    }

    public boolean addModifier(class_1320 attribute, class_1322 modifier)
    {
        return getModifiableMap().put(attribute, modifier);
    }

    public boolean removeModifier(class_1320 attribute, class_1322 modifier)
    {
        return getModifiableMap().remove(attribute, modifier);
    }

    public Collection<class_1322> removeAttribute(class_1320 attribute)
    {
        return getModifiableMap().removeAll(attribute);
    }

    public void clearModifiers()
    {
        getModifiableMap().clear();
    }

    public class_1304 getSlotType()
    {
        return this.slotType;
    }

    public class_1799 getItemStack()
    {
        return this.stack;
    }
}
