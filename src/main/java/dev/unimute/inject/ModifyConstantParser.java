package dev.unimute.inject;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalLong;
import java.util.Set;
import org.objectweb.asm.Type;

/**
 * {@code @ModifyConstant}：把目标方法里的常量字换成处理器的返回值。
 *
 * <p>上游出处与判据（{@code ModifyConstant.java}、{@code ModifyConstantInjectionInfo.java:37-56}、
 * {@code BeforeConstant.java:56-92}、{@code ModifyConstantInjector.java:92-150}）：
 *
 * <ul>
 *   <li><b>没有 {@code at} 元素</b>：注入点固定是 {@code CONSTANT}，由注解自己的 {@code constant} 数组
 *       （{@code @Constant[]}）给出判别式。写 {@code at} 不是上游语法，按未解释元素拒绝。</li>
 *   <li><b>判别式恰好一个</b>时按<b>值相等</b>匹配（{@code intValue}/{@code floatValue}/{@code longValue}/
 *       {@code doubleValue}/{@code stringValue}/{@code classValue}/{@code nullValue}）；<b>一个都没有</b>时
 *       （上游默认 {@code @Constant(log=true)}）按<b>处理器返回类型</b>匹配该类型的所有常量；<b>多于一个</b>
 *       时上游直接抛 {@code InvalidInjectionException}（{@code validateDiscriminator} 的 "Conflicting constant
 *       discriminators"），这里按 {@link InjectionRejectionCode#CONSTANT_DISCRIMINATOR_CONFLICT} 拒绝。</li>
 *   <li><b>{@code ordinal}</b> 是「同一次匹配里的第几个」：{@code -1}（缺省）= 全部匹配，{@code N} = 只取第 N 个。</li>
 *   <li>{@code require}/{@code expect}/{@code allow} 与其它选择器驱动型注解同一口径；{@code require} 缺省
 *       {@code -1} 由配置的 {@code defaultRequire} 折算。</li>
 *   <li>{@code target = @Desc[]}、{@code constraints}、{@code @Constant.slice} 和
 *       {@code @Constant.expandZeroConditions} 都是本层没实现的形态，逐个带码拒绝，不静默忽略。</li>
 * </ul>
 */
final class ModifyConstantParser extends SelectorParser {

    private static final String DESCRIPTOR = "Lorg/spongepowered/asm/mixin/injection/ModifyConstant;";

    /** {@code @Constant} 的元素：判别式七项 + 序号/日志/区间/零条件展开。 */
    private static final Set<String> CONSTANT_ELEMENTS = Set.of(
            "nullValue", "intValue", "floatValue", "longValue", "doubleValue", "stringValue", "classValue",
            "ordinal", "log", "slice", "expandZeroConditions");

    /** 判别式元素名。 */
    private static final List<String> DISCRIMINATORS = List.of(
            "nullValue", "intValue", "floatValue", "longValue", "doubleValue", "stringValue", "classValue");

    ModifyConstantParser() {
        super(
                DESCRIPTOR,
                InjectionKind.MODIFY_CONSTANT,
                Set.of("method", "target", "slice", "constant", "remap", "require", "expect", "allow", "constraints"),
                Set.of());
    }

    /**
     * 注入点固定是 {@code CONSTANT}：{@code @ModifyConstant} 没有 {@code at} 元素。
     *
     * <p>判别式不在 {@link InjectionPoint} 里，它进 {@link ConstantMatch}；这里只负责让台账与变换都说得出
     * 「这一条盯的是常量指令」。
     */
    @Override
    Optional<InjectionPoint> defaultAt() {
        return Optional.of(new InjectionPoint(AtKind.CONSTANT, Optional.empty(), java.util.OptionalInt.empty()));
    }

    @Override
    List<ConstantMatch> constantMatches(
            ParseContext context, AnnotationElements annotation, List<InjectionRejection> rejections) {
        if (annotation.raw("target").isPresent()) {
            rejections.add(refuse(context, InjectionRejectionCode.ELEMENT_UNSUPPORTED,
                    "@ModifyConstant 的 target=@Desc[] 选择器本层未实现；请改写成分带描述符的 method 选择器"));
        }
        Optional<String> constraints = annotation.text("constraints");
        if (constraints.isPresent()) {
            rejections.add(refuse(context, InjectionRejectionCode.ELEMENT_UNSUPPORTED,
                    "@ModifyConstant 的 constraints=\"" + constraints.get() + "\" 未实现：约束表达式不参与判定，"
                            + "忽略它会放过作者要求拦下的形态"));
        }
        Type returnType = Type.getMethodType(context.handlerDescriptor()).getReturnType();
        List<AnnotationElements> discriminators = annotation.nestedAll("constant");
        if (discriminators.isEmpty()) {
            boolean emptyConstantArray = annotation.raw("constant")
                    .filter(value -> value instanceof AnnotationValue.Sequence seq && seq.values().isEmpty())
                    .isPresent();
            if (annotation.raw("constant").isPresent() && !emptyConstantArray) {
                rejections.add(refuse(context, InjectionRejectionCode.ELEMENT_UNSUPPORTED,
                        "@ModifyConstant 的 constant 元素不是 @Constant（或 @Constant[]）形态：读到的是 "
                                + annotation.raw("constant").map(value -> value.getClass().getSimpleName())
                                        .orElse("缺失")));
                return List.of();
            }
            // 上游 ModifyConstantInjectionInfo.readInjectionPoints()（:58-66）：读出来的 @Constant 列表为空时
            // 补一份 new AnnotationNode(Constant) { log = true }（log 只管调试打印，不参与匹配）。
            // **空数组 constant = {} 与元素缺席同一条路**，语义都是「按处理器返回类型匹配该类型的所有常量」
            // （BeforeConstant.validateDiscriminator:204-213：c == 0 时 matchByType 原样留成处理器的返回类型）。
            //
            // 这一档必须放行，不许改判成 AT_CONSTANT_DISCRIMINATOR_MISSING：@ModifyConstant.constant() 自己
            // 就带 default {}（ModifyConstant.java:95），「不写判别式」是上游明确规定的一档，不是描述符残缺。
            // AT_CONSTANT_DISCRIMINATOR_MISSING 只属于另一条路——@Inject 的 at=@At("CONSTANT")：那条路上
            // 判别式只能写在 args 里，BeforeConstant:185-188 在 c == 0 时直接抛
            // 「No constant discriminator could be parsed in @At("CONSTANT") args」。
            // 两条路折成一档的两种后果都不是我们能接受的：这条按拒绝处置，等于把上游合法的「按返回类型全匹配」
            // 判成模组写坏；那条按放行处置，等于我们替作者挑一个常量来改。
            // 之前只认缺席，空数组会一条计划都不产、也不留拒绝码——那是静默少做。
            return List.of(new ConstantMatch(ConstantMatch.Kind.BY_TYPE, Optional.empty(),
                    returnType.getDescriptor(), -1));
        }
        List<ConstantMatch> matches = new ArrayList<>();
        for (AnnotationElements discriminator : discriminators) {
            Optional<ConstantMatch> parsed = readConstant(context, discriminator, returnType, rejections);
            parsed.ifPresent(matches::add);
        }
        // 每一份 @Constant 都产出一条独立计划；一份都没读出来（全被拒）时调用方按拒绝处置。
        return List.copyOf(matches);
    }

    /** 读一份 {@code @Constant}；形态不成立时落拒绝并返回空。 */
    private Optional<ConstantMatch> readConstant(
            ParseContext context,
            AnnotationElements constant,
            Type returnType,
            List<InjectionRejection> rejections) {
        for (String name : constant.names()) {
            if (!CONSTANT_ELEMENTS.contains(name)) {
                rejections.add(refuse(context, InjectionRejectionCode.ELEMENT_UNSUPPORTED,
                        "@Constant 的元素 " + name + " 未被解释"));
            }
        }
        // @Constant.slice 是「slcie 取值选择器」的字符串 id，不是本层实现的区间形态。
        Optional<String> sliceId = constant.text("slice");
        if (sliceId.isPresent()) {
            rejections.add(refuse(context, InjectionRejectionCode.ELEMENT_UNSUPPORTED,
                    "@Constant.slice=\"" + sliceId.get() + "\" 未实现：区间选择器不在本层能力内"));
        }
        // expandZeroConditions 会把比较指令（IFLT 一族）当成隐式零常量来改写，本层不实现。
        if (constant.raw("expandZeroConditions").isPresent()) {
            rejections.add(refuse(context, InjectionRejectionCode.CONSTANT_ZERO_CONDITION_UNSUPPORTED,
                    "@Constant.expandZeroConditions 未实现：它把 x<0 这类隐式零比较改写成显式常量比较，"
                            + "本层只改显式常量指令；忽略它会让这条注入静默落在错误位置"));
        }
        List<String> present = new ArrayList<>();
        for (String name : DISCRIMINATORS) {
            if (constant.raw(name).isPresent()) {
                present.add(name);
            }
        }
        if (present.size() > 1) {
            rejections.add(refuse(context, InjectionRejectionCode.CONSTANT_DISCRIMINATOR_CONFLICT,
                    "@Constant 同时写了多个判别式 " + present + "；上游对此是硬失败"
                            + "（BeforeConstant.validateDiscriminator 的 Conflicting constant discriminators），"
                            + "本层不许替你挑一个"));
            return Optional.empty();
        }
        // @Constant.ordinal 是 int 元素（ASM 读成 Numeric 后按 long 承载），-1 是上游缺省值。
        OptionalLong declaredOrdinal = constant.number("ordinal");
        int ordinal = declaredOrdinal.isEmpty() ? -1 : (int) declaredOrdinal.getAsLong();
        if (present.isEmpty()) {
            return Optional.of(new ConstantMatch(
                    ConstantMatch.Kind.BY_TYPE, Optional.empty(), returnType.getDescriptor(), ordinal));
        }
        String name = present.get(0);
        switch (name) {
            case "nullValue": {
                boolean flag = constant.flag("nullValue").orElse(false);
                return Optional.of(new ConstantMatch(ConstantMatch.Kind.NULL, Optional.of(flag), "Ljava/lang/Object;",
                        ordinal));
            }
            case "intValue": {
                OptionalLong value = constant.number("intValue");
                if (value.isEmpty()) {
                    return refuseUnreadable(context, constant, name, "int", rejections);
                }
                return Optional.of(new ConstantMatch(ConstantMatch.Kind.INT,
                        Optional.of((int) value.getAsLong()), "I", ordinal));
            }
            case "longValue": {
                OptionalLong value = constant.number("longValue");
                if (value.isEmpty()) {
                    return refuseUnreadable(context, constant, name, "long", rejections);
                }
                return Optional.of(new ConstantMatch(ConstantMatch.Kind.LONG,
                        Optional.of(value.getAsLong()), "J", ordinal));
            }
            case "floatValue": {
                OptionalDouble value = constant.real("floatValue");
                if (value.isEmpty()) {
                    return refuseUnreadable(context, constant, name, "float", rejections);
                }
                return Optional.of(new ConstantMatch(ConstantMatch.Kind.FLOAT,
                        Optional.of(value.getAsDouble()), "F", ordinal));
            }
            case "doubleValue": {
                OptionalDouble value = constant.real("doubleValue");
                if (value.isEmpty()) {
                    return refuseUnreadable(context, constant, name, "double", rejections);
                }
                return Optional.of(new ConstantMatch(ConstantMatch.Kind.DOUBLE,
                        Optional.of(value.getAsDouble()), "D", ordinal));
            }
            case "stringValue": {
                Optional<String> value = constant.text("stringValue");
                if (value.isEmpty()) {
                    return refuseUnreadable(context, constant, name, "String", rejections);
                }
                return Optional.of(new ConstantMatch(ConstantMatch.Kind.STRING,
                        Optional.of(value.get()), "Ljava/lang/String;", ordinal));
            }
            case "classValue": {
                Optional<String> value = constant.text("classValue");
                if (value.isEmpty()) {
                    return refuseUnreadable(context, constant, name, "Class", rejections);
                }
                String descriptor = value.get();
                String internal = descriptor.startsWith("L") && descriptor.endsWith(";")
                        ? descriptor.substring(1, descriptor.length() - 1)
                        : descriptor.replace('.', '/');
                return Optional.of(new ConstantMatch(ConstantMatch.Kind.CLASS, Optional.of(internal),
                        "Ljava/lang/Class;", ordinal));
            }
            default:
                throw new IllegalStateException("判别式名单里出现了未分支处理的元素 " + name
                        + "：新增元素必须同时决定它怎么匹配");
        }
    }

    /**
     * 判别式写了、但读出来的不是它该有的类型：带码拒绝。
     *
     * <p>静默丢掉的后果是这条 {@code @ModifyConstant} 一处都不落地而台账上什么都不说——
     * 那是「静默少做」，比拒绝贵得多。
     */
    private static Optional<ConstantMatch> refuseUnreadable(
            ParseContext context,
            AnnotationElements constant,
            String element,
            String expected,
            List<InjectionRejection> rejections) {
        rejections.add(refuse(context, InjectionRejectionCode.ELEMENT_UNSUPPORTED,
                "@Constant 的 " + element + " 元素不是 " + expected + "（读到的形态是 "
                        + constant.raw(element).map(value -> value.getClass().getSimpleName()).orElse("缺失")
                        + "）"));
        return Optional.empty();
    }

    private static InjectionRejection refuse(
            ParseContext context, InjectionRejectionCode code, String reason) {
        return new InjectionRejection(code, context.mixinClass(), context.handlerMember(), reason,
                context.soleTargetOrEmpty());
    }
}
