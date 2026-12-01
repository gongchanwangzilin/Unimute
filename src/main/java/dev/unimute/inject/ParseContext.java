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
        TargetNameTranslation translation,
        IntrinsicMembers.SelfMerged selfMerged) {

    ParseContext {
        mixinClass = Texts.require(mixinClass, "parseContext.mixinClass");
        handlerName = Texts.require(handlerName, "parseContext.handlerName");
        handlerDescriptor = Texts.require(handlerDescriptor, "parseContext.handlerDescriptor");
        targetClasses = List.copyOf(targetClasses);
        Objects.requireNonNull(inventory, "parseContext.inventory");
        Objects.requireNonNull(translation, "parseContext.translation");
        Objects.requireNonNull(selfMerged, "parseContext.selfMerged");
    }

    /** 不带自合并成员的上下文：候选集只有宿主成员表。 */
    ParseContext(String mixinClass, String handlerName, String handlerDescriptor, List<String> targetClasses,
            TargetMethodInventory inventory, TargetNameTranslation translation) {
        this(mixinClass, handlerName, handlerDescriptor, targetClasses, inventory, translation,
                IntrinsicMembers.SelfMerged.NONE);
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

    /**
     * 把 {@code @At(target = "L…;name(desc)")} 的 owner 与成员一并翻到宿主命名空间。
     *
     * <p>为什么这一格也要翻：`@At` 的 target 是**另一条指令**（被调用的方法/字段），它和选择器一样写在
     * 制品的命名空间里——Forge 制品写 mojmap（`Lnet/minecraft/client/gui/widget/GridWidget;forEachChild(...)V`），
     * Fabric 制品写 intermediary。宿主字节里只有一套名字，不翻就一条都匹配不上，
     * 而落空会以 `AT_TARGET_NOT_FOUND` 之类的形状出现，读的人会去查模组的 `@At` 写错了没有。
     *
     * <p>三段一起给的形态才有 owner 可翻；解析不出来的字面量原样交回，由下游带码拒绝（那里才知道该报哪个码）。
     */
    InjectionPoint hostAtTarget(InjectionPoint at, String translatedTargetClass) {
        return at.target()
                .flatMap(dev.unimute.inject.injectAt.AtTarget::parse)
                .map(parsed -> {
                    String owner = switch (translation.translate(parsed.owner())) {
                        case TargetNameTranslation.Outcome.Translated translated -> translated.internalName();
                        case TargetNameTranslation.Outcome.ModOwnClass own -> own.internalName();
                        case TargetNameTranslation.Outcome.NotInVersion absent -> parsed.owner();
                        case TargetNameTranslation.Outcome.NotIndexed absent -> parsed.owner();
                    };
                    String name = translation
                            .translateMemberName(mixinClassInternal(), owner, parsed.name(), parsed.descriptor())
                            .orElse(parsed.name());
                    return new InjectionPoint(at.kind(),
                            java.util.Optional.of(new dev.unimute.inject.injectAt.AtTarget(
                                    owner, name, parsed.descriptor()).describe()),
                            at.ordinal(), at.shift(), at.shiftAmount(), at.opcode(), at.constant());
                })
                .orElse(at);
    }

    /** 裸名在宿主命名空间里的一组拼写；翻译器说不翻（空集）时就是制品原文。 */
    java.util.Set<String> bareNames(String translatedTargetClass, String requestedName) {
        java.util.Set<String> translated =
                translation.translateBareName(mixinClassInternal(), translatedTargetClass, requestedName);
        return translated.isEmpty() ? java.util.Set.of(requestedName) : translated;
    }

    /**
     * 本混入类会真的合并进 {@code translatedTargetClass}、且名字命中 {@code names} 的成员。
     *
     * <p>这份候选来自混入类自己的 {@code @Intrinsic} 声明（见 {@link IntrinsicMembers}），不是宿主成员表：
     * 它在宿主里本来就还不存在，是 MAIN 阶段合并之后才出现的。
     */
    java.util.Set<String> selfMergedMembers(String translatedTargetClass, java.util.Collection<String> names) {
        return selfMerged.named(translatedTargetClass, names);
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
