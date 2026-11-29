package dev.unimute.inject;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 单个注解解析时可见的上下文：Mixin 类、处理器方法、{@code @Mixin} 声明的目标类与宿主方法清单。
 *
 * <p>目标类是 {@code @Mixin} 的整体声明，处理器注解对每个目标类各产出一条计划——Mixin 的语义是
 * 一个类针对全部 targets 生效，少给任何一个目标出计划都等于悄悄缩小了注入范围。
 */
record ParseContext(
        String mixinClass,
        String handlerName,
        String handlerDescriptor,
        List<String> targetClasses,
        TargetMethodInventory inventory,
        TargetNameTranslation translation) {

    ParseContext {
        mixinClass = Texts.require(mixinClass, "parseContext.mixinClass");
        handlerName = Texts.require(handlerName, "parseContext.handlerName");
        handlerDescriptor = Texts.require(handlerDescriptor, "parseContext.handlerDescriptor");
        targetClasses = List.copyOf(targetClasses);
        Objects.requireNonNull(inventory, "parseContext.inventory");
        Objects.requireNonNull(translation, "parseContext.translation");
    }

    /** 不带翻译的上下文：成员名按字面量核对，行为与没有翻译入口时逐字相同。 */
    ParseContext(String mixinClass, String handlerName, String handlerDescriptor, List<String> targetClasses,
            TargetMethodInventory inventory) {
        this(mixinClass, handlerName, handlerDescriptor, targetClasses, inventory, TargetNameTranslation.IDENTITY);
    }

    /**
     * 一个成员选择器在 {@code translatedTargetClass} 这个坐标系里的写法。
     *
     * <p>翻译器说不翻（空）时用原文——那是「这个名字两边同名」，不是「成员不存在」。
     */
    String memberSelector(String translatedTargetClass, String requestedMember) {
        return translation.translateMember(translatedTargetClass, requestedMember).orElse(requestedMember);
    }

    /** 处理器方法成员，{@code name+descriptor}。 */
    String handlerMember() {
        return handlerName + handlerDescriptor;
    }
}
