package net.minecraftforge.event.entity;

import com.google.common.collect.ImmutableList;
import java.util.List;
import java.util.Map;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.fml.event.IModBusEvent;
import net.minecraft.class_1299;
import net.minecraft.class_1309;
import net.minecraft.class_1320;
import net.minecraft.class_5132;
import net.minecraft.class_5135;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 EntityAttributeModificationEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编）。
 *
 * <p><b>与上游不同的两处，都写清原因</b>：
 * <ol>
 *   <li>上游的 {@code getTypes()} 来自 {@code ForgeRegistries.ENTITY_TYPES.getValues()}，我们的
 *       {@code IForgeRegistry} 目前只有 {@code register/getValue/getKey}、没有枚举入口，所以这里改用
 *       构造时传进来的那张表的 {@code keySet()}——它是本次事件真正被问到的实体类型集合。
 *       <b>差别</b>：上游是「全部已注册实体类型」，我们是「这张表里有的」。要恢复上游语义，
 *       需要 {@code IForgeRegistry} 提供枚举入口（L5）。</li>
 *   <li>上游 {@code has()} 在 {@code AttributeSupplier.Builder} 上直接问 {@code hasAttribute}，
 *       而 intermediary 的 {@code Builder} 只有 {@code build/create/add}；这里先 {@code build()}
 *       再问 {@code method_27310}——同一批 attribute，只是多建一次快照。</li>
 * </ol>
 */
public class EntityAttributeModificationEvent extends Event implements IModBusEvent
{
    private final Map<class_1299<? extends class_1309>, class_5132.class_5133> entityAttributes;
    private final List<class_1299<? extends class_1309>> entityTypes;

    public EntityAttributeModificationEvent(Map<class_1299<? extends class_1309>, class_5132.class_5133> mapIn)
    {
        this.entityAttributes = mapIn;
        this.entityTypes = ImmutableList.copyOf(entityAttributes.keySet());
    }

    public void add(class_1299<? extends class_1309> entityType, class_1320 attribute, double value)
    {
        class_5132.class_5133 attributes = entityAttributes.computeIfAbsent(entityType,
                (type) -> new class_5132.class_5133());
        attributes.method_26868(attribute, value);
    }

    public void add(class_1299<? extends class_1309> entityType, class_1320 attribute)
    {
        add(entityType, attribute, attribute.method_6169());
    }

    public boolean has(class_1299<? extends class_1309> entityType, class_1320 attribute)
    {
        class_5132 globalMap = class_5135.method_26873(entityType);
        return globalMap.method_27310(attribute) || (entityAttributes.get(entityType) != null && entityAttributes.get(entityType).method_26866().method_27310(attribute));
    }

    public List<class_1299<? extends class_1309>> getTypes()
    {
        return entityTypes;
    }

}
