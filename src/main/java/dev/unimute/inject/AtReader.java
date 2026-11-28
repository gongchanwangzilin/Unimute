package dev.unimute.inject;

import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * {@code at = @At(...)} 的读取器：把一个 {@code @At} 翻成 {@link InjectionPoint}，翻不了就落一条拒绝。
 *
 * <p>v1 只解释四个元素：{@code value}、{@code target}、{@code ordinal}、{@code remap}。{@code remap}
 * 允许出现但被忽略——UMIR 按字面量解析目标名，重映射表对计划无意义（与既有
 * {@code docs/neo-forge-capabilities.md} 对 refmap 的处置一致）。{@code shift}/{@code by}/{@code args}/
 * {@code slice} 一律拒绝：它们会改变"注入到哪一条指令"，静默忽略等于加载一份与模组意图不同的注入集合。
 */
final class AtReader {

    private static final Set<String> AT_ELEMENTS = Set.of("value", "target", "ordinal", "remap");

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
                    origin + " 缺失，骨架不推断 Mixin 的默认注入点（@Inject 的 HEAD 默认留给下一轮）"));
            return Optional.empty();
        }
        AnnotationElements at = nested.get();
        for (String name : at.names()) {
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
        return Optional.of(new InjectionPoint(kind.get(), target, ordinal));
    }

    /** 供拒绝理由使用的种类清单，升序，保证同一输入给出同一段文本。 */
    private static String joinNames(Set<AtKind> kinds) {
        return kinds.stream().map(Enum::name).sorted().collect(Collectors.joining("/"));
    }

    private static InjectionRejection refuse(
            ParseContext context, InjectionRejectionCode code, String reason) {
        return new InjectionRejection(code, context.mixinClass(), context.handlerMember(), reason);
    }
}
