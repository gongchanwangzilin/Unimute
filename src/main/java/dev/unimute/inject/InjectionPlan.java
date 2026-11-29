package dev.unimute.inject;

import java.util.Objects;
import java.util.Optional;

/**
 * 一条静态注入计划：往哪个宿主的哪个方法里注入、注入到哪个位置、由 Mixin 侧的哪个方法承担。
 *
 * <p>字段是 {@code targetClass / targetMethod / targetDescriptor / kind / handler / at / sourceRef}，
 * 其中 {@code at} 是骨架相对既有 {@code UmIr.InjectionTarget} 多出来的那一维：UMIR v1 只有
 * {@code (targetClass, member, strategy)}，注入点位置在转换时被静默丢掉（见
 * {@code docs/neo-forge-capabilities.md} G5）。本类型只描述计划，不做字节码变换。
 *
 * <p>目标方法名与描述符分开存：选择器字符串 {@code tick()V} 在计划里必须可以被逐字段核对，
 * 合成回一个字符串会让"成员缺失"与"描述符不一致"两种失败再次混成一种。
 *
 * @param targetClass      宿主侧目标类（点分二进制名）
 * @param targetMethod     目标方法名（不含描述符）
 * @param targetDescriptor 目标方法描述符，形如 {@code (F)V}；{@code @Accessor} 时是字段描述符
 * @param kind             注入注解的种类
 * @param handler          Mixin 侧承担注入的方法，{@code name+descriptor}
 * @param at               注入点；{@code @Overwrite} 与 {@code @Accessor} 没有注入点，为空
 * @param slice            搜索区间；注解没写 {@code slice} 时为空，表示整个方法
 * @param sourceRef        溯源自哪个 Mixin 类的哪个注解
 */
public record InjectionPlan(
        String targetClass,
        String targetMethod,
        String targetDescriptor,
        InjectionKind kind,
        String handler,
        Optional<InjectionPoint> at,
        Optional<dev.unimute.inject.arg.Slice> slice,
        SourceRef sourceRef) {

    public InjectionPlan {
        targetClass = Texts.require(targetClass, "injectionPlan.targetClass");
        targetMethod = Texts.require(targetMethod, "injectionPlan.targetMethod");
        targetDescriptor = Texts.require(targetDescriptor, "injectionPlan.targetDescriptor");
        Objects.requireNonNull(kind, "injectionPlan.kind");
        handler = Texts.require(handler, "injectionPlan.handler");
        Objects.requireNonNull(at, "injectionPlan.at");
        Objects.requireNonNull(slice, "injectionPlan.slice");
        Objects.requireNonNull(sourceRef, "injectionPlan.sourceRef");
    }

    /** 目标成员，{@code name+descriptor}，与 {@code InjectionTargetRegistry} 的成员格式一致。 */
    public String targetSelector() {
        return targetMethod + targetDescriptor;
    }

    /** 插槽键，{@code targetClass#member}。 */
    public String slotKey() {
        return targetClass + "#" + targetSelector();
    }
}
