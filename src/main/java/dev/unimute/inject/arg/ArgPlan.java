package dev.unimute.inject.arg;

import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;

/**
 * 一条实参族注入计划：往哪个宿主的哪个方法里改写、注入点在哪、改哪个实参或哪个局部变量、
 * 限定在哪个 slice、由 Mixin 侧的哪个方法承担。
 *
 * <p>相对既有 {@link dev.unimute.inject.InjectionPlan}，本类型多出四维：{@code slice}（搜索区间）、
 * {@code argumentIndex}（{@code @ModifyArg} 改第几个实参）、{@code variableIndex/Ordinal/Names}
 * （{@code @ModifyVariable} 捕获哪个变量）、{@code kind} 区分 {@code @ModifyArgs} 的"全部实参"。
 * 这四维正是"忽略会选错注入点"的部分：计划里没有它们时，{@code @ModifyArg} 只能落到默认的最后一个实参，
 * {@code @Slice} 只能落到全方法第一条匹配。
 *
 * <p>字段 f 缺省与显式 0 必须可分：{@code argumentIndex} 为空表示 Mixin 的 {@code index=-1}（自动），
 * 不是"第 0 个"。
 *
 * @param kind             注解种类
 * @param targetClass      宿主侧目标类（点分二进制名）
 * @param targetMethod     目标方法名（不含描述符）
 * @param targetDescriptor 目标方法描述符
 * @param at               注入点
 * @param slice            搜索区间；没有 {@code slice} 元素时是 {@link Slice#whole()}
 * @param argumentIndex    {@code @ModifyArg} 的实参序号；空表示自动（Mixin 的 {@code index=-1}）
 * @param variableIndex    {@code @ModifyVariable.index}；空表示未声明
 * @param variableOrdinal  {@code @ModifyVariable.ordinal}；空表示未声明
 * @param variableNames    {@code @ModifyVariable.name}；空表示未声明
 * @param argsOnly         {@code @ModifyVariable.argsOnly}，只把方法形参纳入候选
 * @param handler          Mixin 侧处理器
 * @param mixinClass       Mixin 类（点分二进制名）
 * @param annotation       注解简单名，例如 {@code ModifyArg}
 * @param require          {@code require}，注解要求的最少匹配数；空表示没写（上游缺省 0，零匹配不失败）
 * @param expect           {@code expect}，作者断言的匹配数；空表示没写
 * @param allow            {@code allow}，允许的最大匹配数；空表示没写。**本包只承载不判**：上游
 *                         {@code allow} 是 {@code InjectionInfo} 基类元素，上限核对与 {@code require}
 *                         在同一处（{@code InjectionInfo.java:466-478}），所以判定落在装配层，不在本包
 */
public record ArgPlan(
        ArgKind kind,
        String targetClass,
        String targetMethod,
        String targetDescriptor,
        ArgAt at,
        Slice slice,
        OptionalInt argumentIndex,
        OptionalInt variableIndex,
        OptionalInt variableOrdinal,
        List<String> variableNames,
        boolean argsOnly,
        HandlerRef handler,
        String mixinClass,
        String annotation,
        boolean sliceWritten,
        OptionalInt require,
        OptionalInt expect,
        OptionalInt allow) {

    /**
     * 便捷构造：<b>丢掉</b> {@code require}/{@code expect}/{@code allow} 与「注解里写没写 slice」两维。
     *
     * <p>只给「这三样本来就不存在」的构造路径用。带计数的声明**不许**走这里——作者写在注解上的
     * {@code require=N} 一旦被折成空，装配层就再也不会判 {@code POINT_REQUIRE_UNMET}，
     * 那条断言在我们这里等于不存在。要换目标而保留计数请用 {@link #withTarget(String)}。
     */
    public ArgPlan(
            ArgKind kind,
            String targetClass,
            String targetMethod,
            String targetDescriptor,
            ArgAt at,
            Slice slice,
            OptionalInt argumentIndex,
            OptionalInt variableIndex,
            OptionalInt variableOrdinal,
            java.util.List<String> variableNames,
            boolean argsOnly,
            HandlerRef handler,
            String mixinClass,
            String annotation) {
        this(kind, targetClass, targetMethod, targetDescriptor, at, slice, argumentIndex, variableIndex,
                variableOrdinal, variableNames, argsOnly, handler, mixinClass, annotation, false,
                OptionalInt.empty(), OptionalInt.empty(), OptionalInt.empty());
    }

    /**
     * 便捷构造：只有 slice 是否被写过这一维，<b>三个计数元素被折成空</b>。
     *
     * <p>此前这里的注释写「重定目标不改变计数要求，所以三个计数为空」——那句话是把丢弃说成合理：
     * 计数恰恰是重定目标必须原样带过去的东西，折成空之后装配层就永远不会判
     * {@code POINT_REQUIRE_UNMET}（该码在语料里从没跑到过，原因就在这里）。
     * 换目标请用 {@link #withTarget(String)}；这个构造只留给「本来就没有计数」的镜像/测试路径。
     */
    public ArgPlan(
            ArgKind kind,
            String targetClass,
            String targetMethod,
            String targetDescriptor,
            ArgAt at,
            Slice slice,
            OptionalInt argumentIndex,
            OptionalInt variableIndex,
            OptionalInt variableOrdinal,
            java.util.List<String> variableNames,
            boolean argsOnly,
            HandlerRef handler,
            String mixinClass,
            String annotation,
            boolean sliceWritten) {
        this(kind, targetClass, targetMethod, targetDescriptor, at, slice, argumentIndex, variableIndex,
                variableOrdinal, variableNames, argsOnly, handler, mixinClass, annotation, sliceWritten,
                OptionalInt.empty(), OptionalInt.empty(), OptionalInt.empty());
    }

    /**
     * 换目标类、其余每一维原样保留（含 {@code require}/{@code expect}/{@code allow} 与 slice 是否被写过）。
     *
     * <p>装配层把计划挪到「成员的真实声明者」身上时走这里：换的只有目标类，
     * 作者写在注解上的计数断言必须跟着走，否则那条断言在我们这里等于被删掉。
     */
    public ArgPlan withTarget(String declaringTargetClass) {
        return new ArgPlan(kind, declaringTargetClass, targetMethod, targetDescriptor, at, slice, argumentIndex,
                variableIndex, variableOrdinal, variableNames, argsOnly, handler, mixinClass, annotation,
                sliceWritten, require, expect, allow);
    }

    public ArgPlan {
        Objects.requireNonNull(kind, "argPlan.kind");
        targetClass = require(targetClass, "argPlan.targetClass");
        targetMethod = require(targetMethod, "argPlan.targetMethod");
        targetDescriptor = require(targetDescriptor, "argPlan.targetDescriptor");
        Objects.requireNonNull(at, "argPlan.at");
        Objects.requireNonNull(slice, "argPlan.slice");
        Objects.requireNonNull(argumentIndex, "argPlan.argumentIndex");
        Objects.requireNonNull(variableIndex, "argPlan.variableIndex");
        Objects.requireNonNull(require, "argPlan.require");
        Objects.requireNonNull(expect, "argPlan.expect");
        Objects.requireNonNull(allow, "argPlan.allow");
        Objects.requireNonNull(variableOrdinal, "argPlan.variableOrdinal");
        variableNames = List.copyOf(variableNames);
        Objects.requireNonNull(handler, "argPlan.handler");
        mixinClass = require(mixinClass, "argPlan.mixinClass");
        annotation = require(annotation, "argPlan.annotation");
        if (kind != ArgKind.MODIFY_ARG && argumentIndex.isPresent()) {
            throw new IllegalArgumentException(kind + " 没有实参序号维度");
        }
        if (kind != ArgKind.MODIFY_VARIABLE
                && (variableIndex.isPresent() || variableOrdinal.isPresent() || !variableNames.isEmpty() || argsOnly)) {
            throw new IllegalArgumentException(kind + " 没有局部变量判别器维度");
        }
    }

    /** 目标成员，{@code name+descriptor}，与 {@code InjectionTargetRegistry} 的成员格式一致。 */
    public String targetSelector() {
        return targetMethod + targetDescriptor;
    }

    /** 插槽键，{@code targetClass#member}。 */
    public String slotKey() {
        return targetClass + "#" + targetSelector();
    }

    /** 确定性文本，用于排序键、计划展示与测试断言。 */
    public String describe() {
        StringBuilder text = new StringBuilder(kind.name())
                .append(' ')
                .append(slotKey())
                .append(" at=")
                .append(at.describe())
                .append(' ')
                .append(slice.describe())
                .append(" handler=")
                .append(handler.member());
        if (argumentIndex.isPresent()) {
            text.append(" index=").append(argumentIndex.getAsInt());
        }
        if (variableIndex.isPresent()) {
            text.append(" variableIndex=").append(variableIndex.getAsInt());
        }
        if (variableOrdinal.isPresent()) {
            text.append(" variableOrdinal=").append(variableOrdinal.getAsInt());
        }
        if (!variableNames.isEmpty()) {
            text.append(" variableNames=").append(variableNames);
        }
        if (argsOnly) {
            text.append(" argsOnly");
        }
        return text.toString();
    }

    private static String require(String value, String field) {
        Objects.requireNonNull(value, field);
        if (value.isBlank()) {
            throw new IllegalArgumentException(field + " 不能为空白");
        }
        return value;
    }
}
