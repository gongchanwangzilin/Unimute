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

    /** 混合类的内部名：refmap 的键就是它。 */
    String mixinClassInternal() {
        return mixinClass.replace('.', '/');
    }

    /**
     * 一个成员选择器在 {@code translatedTargetClass} 这个坐标系里的写法。
     *
     * <p>翻译器说不翻（空）时用原文——那是「这个名字两边同名」，不是「成员不存在」。
     */
    String memberSelector(String translatedTargetClass, String requestedMember) {
        return translation.translateMember(mixinClassInternal(), translatedTargetClass, requestedMember)
                .orElse(requestedMember);
    }

    /** 裸名在宿主命名空间里的一组拼写；翻译器说不翻（空集）时就是制品原文。 */
    java.util.Set<String> bareNames(String translatedTargetClass, String requestedName) {
        java.util.Set<String> translated =
                translation.translateBareName(mixinClassInternal(), translatedTargetClass, requestedName);
        return translated.isEmpty() ? java.util.Set.of(requestedName) : translated;
    }

    /**
     * 成员名的翻译：命中就换名，未命中保留原文。描述符始终由调用方保留，翻译只换名字。
     */
    String memberName(String translatedTargetClass, String name, String descriptor) {
        return translation.translateMemberName(mixinClassInternal(), translatedTargetClass, name, descriptor)
                .orElse(name);
    }

    /** 名字与描述符分开给时的整串形态：{@code @Accessor} 是字段（{@code name:desc}），{@code @Invoker} 是方法。 */
    String memberSelector(String translatedTargetClass, String name, String descriptor) {
        return MemberSelectorText.selectorOf(memberName(translatedTargetClass, name, descriptor), descriptor);
    }

    /**
     * 拒绝里该带的目标类，<b>只在目标唯一时</b>。
     *
     * <p>不带目标类的拒绝到台账里就是一栏空串，读的人无法判断这条是「模组在自己的类上写坏了选择器」
     * 还是「这条压根打在 JDK 类上、我们本来就不改写」——后者该按平台目标跳过，而不是记成拒绝。
     * 多目标时留空：随便挑一个会让读的人以为是全部。
     */
    String soleTargetOrEmpty() {
        return targetClasses.size() == 1 ? targetClasses.get(0) : "";
    }

    /** 处理器方法成员，{@code name+descriptor}。 */
    String handlerMember() {
        return handlerName + handlerDescriptor;
    }
}
