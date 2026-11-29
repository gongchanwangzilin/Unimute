package dev.unimute.inject;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 宿主目标核对：把"宿主里没有这个类"与"有类但没有这个成员"分成两条拒绝，而不是一条笼统的"目标不可解析"。
 *
 * <p>这里只读 {@link TargetMethodInventory} 的事实，不推断继承方法、桥接方法或合成方法；清单里没有就是没有。
 */
final class TargetChecks {

    private TargetChecks() {}

    /**
     * 核对目标成员是否存在；不存在时向 {@code sink} 落一条拒绝并返回 {@code false}。
     *
     * @param member 目标成员，{@code name+descriptor}
     */
    static boolean requireDeclared(
            ParseContext context,
            String targetClass,
            String member,
            List<InjectionRejection> sink) {
        Optional<Set<String>> declared = context.inventory().declaredMethods(targetClass);
        if (declared.isEmpty()) {
            sink.add(refuseAbsentClass(context, targetClass));
            return false;
        }
        if (!declared.get().contains(member)) {
            sink.add(refuseAbsentMember(context, targetClass, member));
            return false;
        }
        return true;
    }

    private static InjectionRejection refuseAbsentClass(ParseContext context, String targetClass) {
        return new InjectionRejection(
                InjectionRejectionCode.TARGET_CLASS_ABSENT,
                context.mixinClass(),
                context.handlerMember(),
                "宿主清单里没有目标类 " + targetClass + "，无法核对 " + context.handlerMember(),
                targetClass);
    }

    private static InjectionRejection refuseAbsentMember(
            ParseContext context, String targetClass, String member) {
        return new InjectionRejection(
                InjectionRejectionCode.TARGET_METHOD_ABSENT,
                context.mixinClass(),
                context.handlerMember(),
                "宿主类 " + targetClass + " 只声明了清单内的方法，没有 " + member + "；不推断继承或合成成员",
                targetClass);
    }
}
