package dev.unimute.inject;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.OptionalInt;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * {@code at = @At(...)} 的读取器：把一个 {@code @At} 翻成 {@link InjectionPoint}，翻不了就落一条拒绝。
 *
 * <p>解释六类元素：{@code value}、{@code target}、{@code ordinal}、{@code remap}、{@code shift}/{@code by}、
 * {@code opcode}。{@code remap} 允许出现但被忽略——UMIR 按字面量解析目标名，重映射表对计划无意义（与既有
 * {@code docs/neo-forge-capabilities.md} 对 refmap 的处置一致）。
 *
 * <p>{@code shift}/{@code by} 与 {@code opcode} 会改变"落在哪条指令上"，所以它们必须被<b>解释</b>而不是忽略：
 * 忽略 {@code shift = AFTER} 会把注入放在调用之前，模组行为随之改变而日志里一切正常。解释不了的元素
 * （{@code id} 之类）照样拒绝，理由写清是哪个元素。
 *
 * <p>{@code args} 只有 {@code @At("CONSTANT")} 有语义（判别式，见 {@link ConstantArgs}）。写在别的注入点上
 * 上游会忽略它，但那等于「作者写了筛选条件、我们当没看见」，所以这里带码拒绝而不是默默丢掉。
 */
final class AtReader {

    private static final Set<String> AT_ELEMENTS =
            Set.of("value", "target", "ordinal", "remap", "shift", "by", "opcode", "args");

    private AtReader() {}

    static Optional<InjectionPoint> read(
            ParseContext context,
            String annotationName,
            AnnotationElements annotation,
            Set<AtKind> supportedKinds,
            List<InjectionRejection> sink) {
        String origin = "@" + annotationName + " 的 at";
        Optional<AnnotationElements> nested = annotation.nested("at");
        if (nested.isEmpty()) {
            sink.add(refuse(context, InjectionRejectionCode.AT_MISSING,
                    origin + " 缺失，且该注解没有声明默认注入点；只有 @Inject 的 HEAD 缺省可以推断"));
            return Optional.empty();
        }
        AnnotationElements at = nested.get();
        for (String name : at.names()) {
            if ("id".equals(name)) {
                // 上游：未知 id 静默退化成「整个方法」（MethodSlices:81-83 + InjectorTarget:147-160）。
                // 我们不这么做：范围放大 = 静默错做，见 InjectionRejectionCode#AT_SLICE_ID_UNKNOWN。
                sink.add(refuse(context, InjectionRejectionCode.AT_SLICE_ID_UNKNOWN,
                        origin + " 写了 id=\"" + at.atom("id").orElse("") + "\"，这个 slice 我们没有解析；"
                                + "上游在这里会退化成「整个方法」，我们不这么做——"
                                + "范围被放大到整方法会让注入「看起来成功」却打错位置"));
                continue;
            }
            if (!AT_ELEMENTS.contains(name)) {
                sink.add(refuse(context, InjectionRejectionCode.AT_ELEMENT_UNSUPPORTED,
                        origin + " 的元素 " + name + " 未被解释，忽略会改变注入位置"));
            }
        }
        Optional<String> literal = at.atom("value");
        if (literal.isEmpty()) {
            sink.add(refuse(context, InjectionRejectionCode.AT_MISSING,
                    origin + " 缺少 value，无法确定注入点种类"));
            return Optional.empty();
        }
        Optional<AtKind> kind = AtKind.byName(literal.get());
        if (kind.isEmpty()) {
            sink.add(refuse(context, InjectionRejectionCode.AT_KIND_UNKNOWN,
                    origin + " 的 value=\"" + literal.get() + "\" 不在骨架的注入点词表内"));
            return Optional.empty();
        }
        if (!supportedKinds.contains(kind.get())) {
            sink.add(refuse(context, InjectionRejectionCode.AT_KIND_UNSUPPORTED,
                    origin + "=" + kind.get() + " 不被该注解支持，骨架支持 " + joinNames(supportedKinds)));
            return Optional.empty();
        }
        Optional<String> target = at.text("target");
        if (AtKind.TARGET_BEARING.contains(kind.get()) && target.isEmpty()) {
            sink.add(refuse(context, InjectionRejectionCode.AT_TARGET_MISSING,
                    origin + "=" + kind.get() + " 必须给出 target，否则无法确定注入到哪个调用/字段"));
            return Optional.empty();
        }
        if (!AtKind.TARGET_BEARING.contains(kind.get()) && target.isPresent()) {
            sink.add(refuse(context, InjectionRejectionCode.AT_TARGET_UNEXPECTED,
                    origin + "=" + kind.get() + " 不接受 target=\"" + target.get() + "\""));
            return Optional.empty();
        }
        OptionalInt ordinal = at.number("ordinal").stream().mapToInt(Math::toIntExact).findFirst();
        Optional<AtShift> shift = Optional.empty();
        OptionalInt shiftAmount = OptionalInt.empty();
        Optional<String> shiftName = at.atom("shift");
        if (shiftName.isPresent() && !"NONE".equals(shiftName.get())) {
            Optional<AtShift> parsed = AtShift.byName(shiftName.get());
            if (parsed.isEmpty()) {
                sink.add(refuse(context, InjectionRejectionCode.AT_ELEMENT_UNSUPPORTED,
                        origin + " 的 shift=\"" + shiftName.get() + "\" 不在 BEFORE/AFTER/BY/NONE 之内"));
                return Optional.empty();
            }
            if ("Redirect".equals(annotationName) && parsed.get() != AtShift.BY) {
                sink.add(refuse(context, InjectionRejectionCode.AT_ELEMENT_UNSUPPORTED,
                        origin + " 的 shift=" + parsed.get() + " 落在 @Redirect 上：就地替换只换那条调用，"
                                + "把注入点挪到相邻指令就不是替换那条调用了"));
                return Optional.empty();
            }
            shift = parsed;
            shiftAmount = at.number("by").stream().mapToInt(Math::toIntExact).findFirst();
        } else if (at.names().contains("by") && !at.number("by").isEmpty()) {
            sink.add(refuse(context, InjectionRejectionCode.AT_ELEMENT_UNSUPPORTED,
                    origin + " 写了 by 却没写 shift：步长没有宿主，忽略它会改变注入位置"));
            return Optional.empty();
        }
        OptionalInt opcode = OptionalInt.empty();
        OptionalLong rawOpcode = at.number("opcode");
        if (!rawOpcode.isEmpty()) {
            long value = rawOpcode.getAsLong();
            if (!OPCODE_KINDS.contains(kind.get()) || value <= 0 || value > 255) {
                sink.add(refuse(context, InjectionRejectionCode.AT_ELEMENT_UNSUPPORTED,
                        origin + " 的 opcode=" + value + " 不能用在 " + kind.get()
                                + " 上：它只用来在同族注入点里按操作码收窄（INVOKE/FIELD/LOAD/STORE），"
                                + "取值须是 1..255"));
                return Optional.empty();
            }
            opcode = OptionalInt.of((int) value);
        }
        Optional<ConstantArgs> constant = Optional.empty();
        Optional<Map<String, String>> args = ConstantArgs.argsOf(at);
        if (args.isPresent() && kind.get() != AtKind.CONSTANT) {
            sink.add(refuse(context, InjectionRejectionCode.AT_ELEMENT_UNSUPPORTED,
                    origin + " 写了 args=" + args.get() + "，但只有 CONSTANT 注入点解释 args（常量判别式）；"
                            + kind.get() + " 上没有它要筛的东西，忽略等于悄悄丢了作者的筛选条件"));
            return Optional.empty();
        }
        if (args.isPresent()) {
            ConstantArgs.Parse parsed = ConstantArgs.parse(args.get());
            if (parsed.failed()) {
                sink.add(refuse(context, codeOf(parsed.reason().orElseThrow()), origin + "=" + kind.get()
                        + " 的 args 无法成为判别式：" + parsed.detail()));
                return Optional.empty();
            }
            constant = parsed.args();
        } else if (kind.get() == AtKind.CONSTANT) {
            // 上游 BeforeConstant(InjectionPointData)：count == 0 时 matchByType 留在 "V" 并直接抛
            // "No constant discriminator could be parsed in @At(\"CONSTANT\") args"。
            sink.add(refuse(context, InjectionRejectionCode.AT_CONSTANT_DISCRIMINATOR_MISSING,
                    origin + "=CONSTANT 没有 args 判别式：它必须指明落在哪一种常量上，"
                            + "不像 @Constant 可以按方法返回类型匹配"));
            return Optional.empty();
        }
        return Optional.of(new InjectionPoint(kind.get(), target, ordinal, shift, shiftAmount, opcode, constant));
    }

    /** 判别式读不出来的原因对应哪个拒绝码：四种修复动作不同，不许并成一条。 */
    private static InjectionRejectionCode codeOf(ConstantArgs.Reason reason) {
        return switch (reason) {
            case DISCRIMINATOR_MISSING -> InjectionRejectionCode.AT_CONSTANT_DISCRIMINATOR_MISSING;
            case DISCRIMINATOR_CONFLICT -> InjectionRejectionCode.CONSTANT_DISCRIMINATOR_CONFLICT;
            case VALUE_UNREADABLE, ELEMENT_UNKNOWN -> InjectionRejectionCode.AT_ELEMENT_UNSUPPORTED;
            case ZERO_CONDITION_UNSUPPORTED -> InjectionRejectionCode.CONSTANT_ZERO_CONDITION_UNSUPPORTED;
        };
    }

    /** {@code opcode} 只对这几类注入点有意义：它们天然的匹配键会命中多个操作码。 */
    private static final Set<AtKind> OPCODE_KINDS =
            Set.of(AtKind.INVOKE, AtKind.FIELD, AtKind.LOAD, AtKind.STORE);

    /** 供拒绝理由使用的种类清单，升序，保证同一输入给出同一段文本。 */
    private static String joinNames(Set<AtKind> kinds) {
        return kinds.stream().map(Enum::name).sorted().collect(Collectors.joining("/"));
    }

    private static InjectionRejection refuse(
            ParseContext context, InjectionRejectionCode code, String reason) {
        return new InjectionRejection(code, context.mixinClass(), context.handlerMember(), reason,
                context.soleTargetOrEmpty());
    }
}
