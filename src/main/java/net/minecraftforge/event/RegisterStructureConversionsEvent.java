package net.minecraftforge.event;

import com.google.common.base.Preconditions;
import java.util.Locale;
import java.util.Map;
import net.minecraftforge.eventbus.api.Event;
import net.minecraft.class_3195;
import net.minecraft.class_7046;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 RegisterStructureConversionsEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
public class RegisterStructureConversionsEvent extends Event
{
    private final Map<String, class_7046.class_7047> map;

    public RegisterStructureConversionsEvent(Map<String, class_7046.class_7047> map)
    {
        this.map = map;
    }

    public void register(String oldStructureID, class_7046.class_7047 conversion)
    {
        Preconditions.checkNotNull(oldStructureID, "Original structure ID must not be null");
        Preconditions.checkArgument(oldStructureID.toLowerCase(Locale.ROOT).equals(oldStructureID),
                "Original structure ID should be in all lowercase");
        Preconditions.checkNotNull(conversion, "class_3195 conversion must not be null");
        Preconditions.checkNotNull(conversion.comp_463(), "Fallback structure ID in structure conversion must not be null");
        if (map.putIfAbsent(oldStructureID.toLowerCase(Locale.ROOT), conversion) != null)
        {
            throw new IllegalArgumentException("Conversion has already been registered for structure " + oldStructureID);
        }
    }
}
