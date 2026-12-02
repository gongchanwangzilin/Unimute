package dev.unimute.inject;

import dev.unimute.inject.arg.ArgAt;
import dev.unimute.inject.arg.MemberRef;
import dev.unimute.inject.arg.Slice;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

/**
 * {@code @Slice} 的读取器：把注解里的 {@code from}/{@code to} 两个端点原样读成 {@link ArgAt}，
 * 打包成 {@link Slice}。
 *
 * <p>纪律：
 *
 * <ol>
 *   <li><b>要么整段承载，要么拒绝</b>：任何一端解释不了都落成带码的拒绝，不存在"读到 slice 但按全方法做"
 *       的路径——那会把注入点悄悄放大到整个方法，落到别的指令上。</li>
 *   <li><b>端点必须收敛到一条指令</b>：{@code :ALL} 说明符与 {@code shift} 在这里就拒绝，
 *       不留给区间求值阶段去解释一个含义不明的端点。</li>
 *   <li><b>缺省按 Mixin 语义</b>：没写 {@code from} 取 {@code HEAD}，没写 {@code to} 取 {@code TAIL}。</li>
 * </ol>
 */
final class SliceReader {

    private static final Set<String> SLICE_ELEMENTS = Set.of("id", "from", "to");
    private static final Set<String> AT_ELEMENTS = Set.of("value", "target", "ordinal", "shift", "remap", "args");
    private static final Set<AtKind> ENDPOINT_KINDS =
            Set.of(AtKind.HEAD, AtKind.RETURN, AtKind.TAIL, AtKind.INVOKE, AtKind.FIELD, AtKind.NEW, AtKind.CONSTANT);

    private SliceReader() {}

    /**
     * 读一个注解上的 {@code slice} 元素。
     *
     * @return 空表示注解没写 slice；否则是承载好的区间，或一条拒绝（拒绝时也返回空）
     */
    static Optional<Slice> read(
            ParseContext context,
            String annotationName,
            AnnotationElements annotation,
            List<InjectionRejection> sink) {
        if (annotation.nested("slice").isEmpty() && annotation.raw("slice").isPresent()) {
            // @Inject.slice()/@ModifyConstant.slice() 在上游是 Slice[]（Inject.java:141）：写成数组时
            // nested("slice") 读不到，往下走就会「没有 slice」——那是把注入范围悄悄放大到整个方法。
            sink.add(refuse(context, InjectionRejectionCode.SLICE_ARRAY_UNSUPPORTED,
                    "@" + annotationName + " 的 slice 写成了数组：上游允许声明多条、按 @At.slice 的 id 选一条，"
                            + "我们只承载单条。按第一条算会把注入封到作者没指定的那段代码里，所以拒绝"));
            return Optional.empty();
        }
        return annotation.nested("slice").flatMap(elements -> parse(context, annotationName, elements, sink));
    }

    private static Optional<Slice> parse(
            ParseContext context,
            String annotationName,
            AnnotationElements elements,
            List<InjectionRejection> sink) {
        int before = sink.size();
        for (String element : elements.names()) {
            if (!SLICE_ELEMENTS.contains(element)) {
                sink.add(refuse(context, InjectionRejectionCode.SLICE_ELEMENT_UNSUPPORTED,
                        "@" + annotationName + " 的 slice." + element + " 未被解释；slice 只承载 id/from/to，"
                                + "忽略会改变搜索区间"));
            }
        }
        String id = elements.text("id").orElse("");
        Optional<ArgAt> from = endpoint(context, annotationName, "from", elements,
                new ArgAt(AtKind.HEAD, Optional.empty(), OptionalInt.empty(), ArgAt.Shift.NONE,
                        ArgAt.Specifier.DEFAULT), sink);
        Optional<ArgAt> to = endpoint(context, annotationName, "to", elements,
                new ArgAt(AtKind.TAIL, Optional.empty(), OptionalInt.empty(), ArgAt.Shift.NONE,
                        ArgAt.Specifier.DEFAULT), sink);
        if (sink.size() != before) {
            return Optional.empty();
        }
        return Optional.of(new Slice(id, from.orElseThrow(), to.orElseThrow()));
    }

    private static Optional<ArgAt> endpoint(
            ParseContext context,
            String annotationName,
            String element,
            AnnotationElements slice,
            ArgAt fallback,
            List<InjectionRejection> sink) {
        Optional<AnnotationElements> nested = slice.nested(element);
        if (nested.isEmpty()) {
            return Optional.of(fallback);
        }
        AnnotationElements at = nested.get();
        String origin = "@" + annotationName + " 的 slice." + element;
        int before = sink.size();
        for (String name : at.names()) {
            if (!AT_ELEMENTS.contains(name)) {
                sink.add(refuse(context, InjectionRejectionCode.AT_ELEMENT_UNSUPPORTED,
                        origin + " 的元素 " + name + " 未被解释；忽略会改变区间端点"));
            }
        }
        Optional<String> literal = at.atom("value");
        if (literal.isEmpty()) {
            sink.add(refuse(context, InjectionRejectionCode.AT_MISSING,
                    origin + " 缺少 value，无法确定端点种类"));
            return Optional.empty();
        }
        String value = literal.get();
        int colon = value.indexOf(':');
        String kindText = colon < 0 ? value : value.substring(0, colon);
        Optional<AtKind> kind = AtKind.byName(kindText);
        if (kind.isEmpty()) {
            sink.add(refuse(context, InjectionRejectionCode.AT_KIND_UNKNOWN,
                    origin + " 的 value=\"" + value + "\" 不在注入点词表内；端点的种类不能猜"));
            return Optional.empty();
        }
        if (!ENDPOINT_KINDS.contains(kind.get())) {
            // 分界线：端点种类本身合法（在注入点词表里）、只是我们没把它做成边界——这是我们的债，
            // 照常加载、在摘要里吵一行；不是「模组写坏了」，所以不整件拒绝。
            sink.add(refuse(context, InjectionRejectionCode.MIXIN_SLICE_FORM_UNIMPLEMENTED,
                    origin + " 端点的种类是 " + kind.get() + "，我们不把它当区间边界实现"
                            + "（本层已实现的边界种类为 " + ENDPOINT_KINDS + "）；写法合法，缺的是我们的能力"));
            return Optional.empty();
        }
        ArgAt.Specifier specifier = ArgAt.Specifier.DEFAULT;
        if (colon >= 0) {
            Optional<ArgAt.Specifier> parsed = specifierOf(value.substring(colon + 1));
            if (parsed.isEmpty()) {
                sink.add(refuse(context, InjectionRejectionCode.AT_KIND_UNKNOWN,
                        origin + " 的说明符 \"" + value + "\" 不在 FIRST/LAST/ONE 词表内"));
                return Optional.empty();
            }
            specifier = parsed.get();
        }
        if (at.raw("shift").filter(raw -> raw instanceof AnnotationValue.Enumeration).isPresent()) {
            // shift 是上游合法的端点修饰（把边界平移若干条指令）。我们没实现它，属于债；
            // 但**不能静默忽略**：忽略 shift 等于把边界挪到一条不属于该端点的指令上。
            sink.add(refuse(context, InjectionRejectionCode.MIXIN_SLICE_FORM_UNIMPLEMENTED,
                    origin + " 端点带 shift：写法合法，但本层尚未实现平移语义"
                            + "（忽略它会静默改变区间边界，所以按缺口记、不按模组错误记）"));
            return Optional.empty();
        }
        OptionalInt ordinal = at.number("ordinal").stream().mapToInt(Math::toIntExact).findFirst();
        Optional<MemberRef> target = Optional.empty();
        Optional<String> targetText = at.text("target");
        if (AtKind.TARGET_BEARING.contains(kind.get())) {
            if (targetText.isEmpty()) {
                sink.add(refuse(context, InjectionRejectionCode.AT_TARGET_MISSING,
                        origin + "=" + kind.get() + " 必须给出 target，否则端点无从匹配"));
                return Optional.empty();
            }
            target = parseTarget(origin, kind.get(), targetText.get(), context, sink);
        } else if (targetText.isPresent()) {
            sink.add(refuse(context, InjectionRejectionCode.AT_TARGET_UNEXPECTED,
                    origin + "=" + kind.get() + " 不接受 target=\"" + targetText.get() + "\""));
            return Optional.empty();
        }
        Optional<ConstantArgs> constant = Optional.empty();
        Optional<java.util.Map<String, String>> args = ConstantArgs.argsOf(at);
        if (args.isPresent() && kind.get() != AtKind.CONSTANT) {
            sink.add(refuse(context, InjectionRejectionCode.AT_ELEMENT_UNSUPPORTED,
                    origin + " 写了 args=" + args.get() + "，但只有 CONSTANT 端点解释 args（常量判别式）"));
            return Optional.empty();
        }
        if (kind.get() == AtKind.CONSTANT) {
            if (args.isEmpty()) {
                sink.add(refuse(context, InjectionRejectionCode.AT_CONSTANT_DISCRIMINATOR_MISSING,
                        origin + "=CONSTANT 没有 args 判别式：区间边界必须指明落在哪一种常量上，"
                                + "上游在这里抛 No constant discriminator could be parsed in @At(\"CONSTANT\") args"));
                return Optional.empty();
            }
            ConstantArgs.Parse parsed = ConstantArgs.parse(args.get());
            if (parsed.failed()) {
                sink.add(refuse(context, codeOf(parsed.reason().orElseThrow()), origin + "=CONSTANT 的 args 无法成为判别式："
                        + parsed.detail()));
                return Optional.empty();
            }
            constant = parsed.args();
        }
        if (sink.size() != before) {
            return Optional.empty();
        }
        return Optional.of(new ArgAt(kind.get(), target, ordinal, ArgAt.Shift.NONE, specifier, constant));
    }

    /** 判别式读不出来的原因对应哪个拒绝码；四种修复动作不同，不许并成一条。 */
    private static InjectionRejectionCode codeOf(ConstantArgs.Reason reason) {
        return switch (reason) {
            case DISCRIMINATOR_MISSING -> InjectionRejectionCode.AT_CONSTANT_DISCRIMINATOR_MISSING;
            case DISCRIMINATOR_CONFLICT -> InjectionRejectionCode.CONSTANT_DISCRIMINATOR_CONFLICT;
            case VALUE_UNREADABLE, ELEMENT_UNKNOWN -> InjectionRejectionCode.AT_ELEMENT_UNSUPPORTED;
            case ZERO_CONDITION_UNSUPPORTED -> InjectionRejectionCode.CONSTANT_ZERO_CONDITION_UNSUPPORTED;
        };
    }

    private static Optional<MemberRef> parseTarget(
            String origin,
            AtKind kind,
            String text,
            ParseContext context,
            List<InjectionRejection> sink) {
        Optional<MemberRef> parsed = switch (kind) {
            case INVOKE -> MemberRef.parseMethod(text);
            case FIELD -> MemberRef.parseField(text);
            case NEW -> MemberRef.parseType(text);
            default -> Optional.empty();
        };
        if (parsed.isEmpty()) {
            sink.add(refuse(context, InjectionRejectionCode.AT_TARGET_MALFORMED,
                    origin + " 的 target=\"" + text + "\" 不是 " + kind + " 端点接受的字面量形态"));
        }
        return parsed;
    }

    /** 端点只接受能收敛到一条指令的说明符：{@code FIRST}/{@code LAST}/{@code ONE}。 */
    private static Optional<ArgAt.Specifier> specifierOf(String text) {
        return switch (text.toUpperCase(java.util.Locale.ROOT)) {
            case "FIRST" -> Optional.of(ArgAt.Specifier.FIRST);
            case "LAST" -> Optional.of(ArgAt.Specifier.LAST);
            case "ONE" -> Optional.of(ArgAt.Specifier.ONE);
            default -> Optional.empty();
        };
    }

    private static InjectionRejection refuse(ParseContext context, InjectionRejectionCode code, String reason) {
        return new InjectionRejection(code, context.mixinClass(), context.handlerMember(), reason,
                context.soleTargetOrEmpty());
    }
}
