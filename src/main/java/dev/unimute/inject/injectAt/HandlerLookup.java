package dev.unimute.inject.injectAt;

import dev.unimute.inject.InjectionPlan;
import java.util.List;
import java.util.Optional;

/**
 * 处理器表的只读视图：按 Mixin 类名与 {@code name+descriptor} 查处理器方法。
 *
 * <p>变换必须能回答"这个处理器真的存在吗、是 static 吗、宿主看得见吗"，否则写进字节码的调用会在
 * 校验或链接阶段变成 {@code NoSuchMethodError} / {@code IllegalAccessError}，那等于把错误藏到运行期。
 */
public interface HandlerLookup {

    /**
     * 这个 Mixin 类读不出来的原因；空表示可查。
     *
     * <p>与 {@link #find} 分开，是为了把"表里没有这个类 / 字节码读不了"与"类里没有这个方法"分成两种拒绝码：
     * 前者的修复动作是补处理器表或换 Mixin 制品，后者是改计划选择的处理器。
     */
    Optional<String> ownerProblem(String mixinClass);

    /** 查处理器方法；空表示 Mixin 类里没有这个 {@code name+descriptor}。 */
    Optional<HandlerMethod> find(String mixinClass, String member);

    /**
     * 核对一条计划声明的处理器能不能用；不能用时向 {@code sink} 落一条拒绝并返回空。
     *
     * @param hostClass       正在变换的宿主类（点分二进制名），用于判断处理器的可见性
     * @param instanceAllowed 实例处理器能不能用：能用的前提是它已经被 {@code MixinMerge} 合入宿主，
     *                        这样 {@code this} 就是从宿主自己的槽 0 读出来的，不是凭空造的
     */
    static Optional<HandlerMethod> resolve(
            HandlerLookup lookup,
            InjectionPlan plan,
            String hostClass,
            boolean instanceAllowed,
            List<TransformRejection> sink) {
        String mixinClass = plan.sourceRef().mixinClass();
        Optional<String> problem = lookup.ownerProblem(mixinClass);
        if (problem.isPresent()) {
            sink.add(refuse(plan, TransformRejectionCode.HANDLER_OWNER_UNAVAILABLE,
                    "Mixin 类 " + mixinClass + " 不可查: " + problem.get()));
            return Optional.empty();
        }
        Optional<HandlerMethod> handler = lookup.find(mixinClass, plan.handler());
        if (handler.isEmpty()) {
            sink.add(refuse(plan, TransformRejectionCode.HANDLER_ABSENT,
                    "Mixin 类 " + mixinClass + " 里没有处理器 " + plan.handler()));
            return Optional.empty();
        }
        HandlerMethod found = handler.get();
        boolean mergedIntoHost = found.owner().equals(hostClass.replace('.', '/'));
        if (!found.isStatic() && !(instanceAllowed && mergedIntoHost)) {
            sink.add(refuse(plan, TransformRejectionCode.HANDLER_NOT_STATIC,
                    "处理器 " + mixinClass + "#" + plan.handler() + " 不是 static，宿主 " + hostClass
                            + " 里也没有同名同描述符的成员；实例处理器必须先过 MixinMerge 才有接收者可传"));
            return Optional.empty();
        }
        if (!mergedIntoHost && !found.isAccessibleFrom(hostClass)) {
            sink.add(refuse(plan, TransformRejectionCode.HANDLER_NOT_ACCESSIBLE,
                    "处理器 " + mixinClass + "#" + plan.handler() + " 对宿主类 " + hostClass
                            + " 不可见（private，或包可见且不在同一个包）"));
            return Optional.empty();
        }
        return handler;
    }

    /** 拒绝记录的构造入口：静态检查按方法名认定"已上报失败"，所以拒绝只能经由命名明确的助手产生。 */
    private static TransformRejection refuse(
            InjectionPlan plan, TransformRejectionCode code, String reason) {
        return new TransformRejection(
                code, plan.targetClass(), plan.targetSelector(), plan.handler(), reason);
    }
}
