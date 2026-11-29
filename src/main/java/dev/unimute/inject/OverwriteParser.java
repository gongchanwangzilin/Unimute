package dev.unimute.inject;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * {@code @Overwrite}：整体替换目标方法，处理器方法自己就是目标。
 *
 * <p>无选择器、无注入点：目标成员就是处理器方法的 {@code name+descriptor}，计划里的 {@code at} 为空。
 * 目标核对与选择器驱动型注解共用 {@link TargetChecks}，所以"宿主没有这个方法"给的是同一条
 * {@link InjectionRejectionCode#TARGET_METHOD_ABSENT}。{@code @Overwrite} 本身没有元素；
 * 出现任何元素都说明模组写错了或用了别的版本语义，一律拒绝而不是忽略。
 */
final class OverwriteParser implements InjectionAnnotationParser {

    private static final String DESCRIPTOR = "Lorg/spongepowered/asm/mixin/Overwrite;";

    @Override
    public String descriptor() {
        return DESCRIPTOR;
    }

    @Override
    public InjectionKind kind() {
        return InjectionKind.OVERWRITE;
    }

    @Override
    public AnnotationParse parse(ParseContext context, AnnotationElements annotation) {
        List<InjectionRejection> rejections = new ArrayList<>();
        for (String name : annotation.names()) {
            rejections.add(new InjectionRejection(
                    InjectionRejectionCode.ELEMENT_UNSUPPORTED,
                    context.mixinClass(),
                    context.handlerMember(),
                    "@Overwrite 不接受元素 " + name + "，骨架不解释它"));
        }
        List<InjectionPlan> plans = new ArrayList<>();
        for (String targetClass : context.targetClasses()) {
            if (!TargetChecks.requireDeclared(context, targetClass, context.handlerMember(), rejections)) {
                continue;
            }
            plans.add(new InjectionPlan(
                    targetClass,
                    context.handlerName(),
                    context.handlerDescriptor(),
                    kind(),
                    context.handlerMember(),
                    Optional.empty(),
                    Optional.empty(),
                    new SourceRef(context.mixinClass(), "@" + annotationName(), context.handlerMember())));
        }
        return new AnnotationParse(plans, rejections);
    }
}
