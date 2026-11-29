package dev.unimute.inject;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 使用 {@code method = {...}} 选择器的注入注解的公共骨架：{@code @Inject}、{@code @Redirect}、
 * {@code @ModifyArg}、{@code @ModifyVariable} 的差别只在"支持哪些 at 种类、允许哪些元素"，
 * 选择器解析、目标核对与拒绝记录必须走同一条路，否则四个注解会对同一份选择器给出不同判定。
 *
 * <p>纪律：
 *
 * <ol>
 *   <li>选择器必须自带描述符（{@code tick()V}）。缺描述符或描述符语法不合法都拒绝，不猜目标成员。</li>
 *   <li>目标成员必须真的在宿主清单里：类不在清单是一种拒绝码，成员不在是另一种，两者修复动作不同。</li>
 *   <li>{@code @Mixin} 的每个目标类各产出一条计划；任何一个目标解析不到都让整类不成立（整类要么全成，要么拒绝）。</li>
 * </ol>
 */
abstract class SelectorParser implements InjectionAnnotationParser {

    /** 方法成员选择器；描述符按 JVM 方法描述符语法逐段核对，不做宽松匹配。 */
    private static final Pattern MEMBER = Pattern.compile(
            "([A-Za-z0-9_$<>]+)"
                    + "(\\((?:\\[*(?:[BCDFIJSZ]|L[^;\\s]+;))*\\)(?:\\[*(?:[BCDFIJSZ]|L[^;\\s]+;)|V))");

    private final String descriptor;
    private final InjectionKind kind;
    private final Set<String> elements;
    private final Set<AtKind> atKinds;

    SelectorParser(String descriptor, InjectionKind kind, Set<String> elements, Set<AtKind> atKinds) {
        this.descriptor = descriptor;
        this.kind = kind;
        this.elements = Set.copyOf(elements);
        this.atKinds = Set.copyOf(atKinds);
    }

    @Override
    public final String descriptor() {
        return descriptor;
    }

    @Override
    public final InjectionKind kind() {
        return kind;
    }

    @Override
    public final AnnotationParse parse(ParseContext context, AnnotationElements annotation) {
        List<InjectionRejection> rejections = new ArrayList<>();
        rejectUnsupportedElements(context, annotation, rejections);
        List<String> selectors = annotation.texts("method");
        if (selectors.isEmpty()) {
            rejections.add(refuse(context, InjectionRejectionCode.SELECTOR_MISSING,
                    "@" + annotationName() + " 缺少 method 选择器，无法确定注入目标"));
        }
        Optional<InjectionPoint> at = annotation.nested("at").isEmpty() && defaultAt().isPresent()
                ? defaultAt()
                : AtReader.read(context, annotationName(), annotation, atKinds, rejections);
        Optional<dev.unimute.inject.arg.Slice> slice =
                SliceReader.read(context, annotationName(), annotation, rejections);
        OptionalInt require = intElement(context, annotation, "require", rejections);
        OptionalInt expect = intElement(context, annotation, "expect", rejections);
        if (!require.isEmpty() && require.getAsInt() < 0) {
            rejections.add(refuse(context, InjectionRejectionCode.ELEMENT_UNSUPPORTED,
                    "require=" + require.getAsInt() + " 是负数：上游只用非负整数表示「至少要几处匹配」，负值没有定义"));
            return new AnnotationParse(List.of(), rejections);
        }
        if (!expect.isEmpty() && expect.getAsInt() < 0) {
            rejections.add(refuse(context, InjectionRejectionCode.ELEMENT_UNSUPPORTED,
                    "expect=" + expect.getAsInt() + " 是负数：它断言「这里应该有几次匹配」，负值没有定义"));
            return new AnnotationParse(List.of(), rejections);
        }
        List<InjectionPlan> plans = new ArrayList<>();
        for (String selector : selectors) {
            Optional<Member> member = Member.parse(selector);
            if (member.isEmpty()) {
                Optional<String> special = specialName(selector);
                if (special.isPresent()) {
                    if (at.isPresent()) {
                        collectSpecial(context, special.get(), at.get(), slice, cancellable(annotation), require, expect,
                                plans, rejections);
                    }
                    continue;
                }
                if (isBareName(selector)) {
                    if (at.isPresent()) {
                        collectByName(context, selector.trim(), at.get(), slice, cancellable(annotation), require, expect,
                                plans, rejections);
                    }
                    continue;
                }
                rejections.add(refuseSelector(context, selector));
                continue;
            }
            if (at.isPresent()) {
                collect(context, selector, member.get(), at.get(), slice, cancellable(annotation), require, expect,
                        plans, rejections);
            }
        }
        return new AnnotationParse(plans, rejections);
    }

    /**
     * 元素里的整数（{@code require}/{@code expect}）。
     *
     * <p>超出 {@code int} 的值不截断、不忽略：截断后的数字会改变判据含义，而把作者写下的断言悄悄丢掉
     * 等于删掉他要的检查，所以记一条 {@code ELEMENT_UNSUPPORTED}。
     */
    private OptionalInt intElement(ParseContext context, AnnotationElements annotation, String name,
            List<InjectionRejection> rejections) {
        OptionalLong value = annotation.number(name);
        if (value.isEmpty()) {
            return OptionalInt.empty();
        }
        long raw = value.getAsLong();
        if (raw > Integer.MAX_VALUE) {
            rejections.add(refuse(context, InjectionRejectionCode.ELEMENT_UNSUPPORTED,
                    name + "=" + raw + " 超出 int 范围，无法参与匹配数核对"));
            return OptionalInt.empty();
        }
        return OptionalInt.of((int) raw);
    }

    /**
     * 注解缺省 {@code at} 时的注入点，空表示本注解没有可推断的默认值。
     *
     * <p>只有 Mixin 自己定义了默认值的注解才覆盖它：{@code @Inject} 缺省 {@code @At("HEAD")}。
     * 其余注解缺 {@code at} 仍然是 {@link InjectionRejectionCode#AT_MISSING}——"大多数模组这么写"
     * 不是推断依据，注解语义才是。
     */
    Optional<InjectionPoint> defaultAt() {
        return Optional.empty();
    }

    /**
     * 注解上的 {@code cancellable} 开关；默认注解没有这个元素。
     *
     * <p>有它就是真语义：注入之后要按 {@code CallbackInfo.isCancelled()} 决定是否短路剩余原逻辑，
     * 所以它必须进计划，不能停在解析层。
     */
    boolean cancellable(AnnotationElements annotation) {
        return false;
    }

    /**
     * 不带描述符的特殊成员名：Mixin 允许把构造器/静态初始化器写成 {@code method = "<init>"} 或
     * {@code "<clinit>"}，也允许带尾部通配写成 {@code "<init>*"}（真实语料里 modernfix 的
     * {@code ChunkRenderDispatcherMixin} 就这么写）。三种写法是同一语义——该类的全部构造器 /
     * 唯一静态初始化器——所以处置一致，不因写法不同而拒绝其一。真实语料里这不是边角形态——渲染组与 create 语料里 {@code "<init>"} 有 112 条声明，
     * 按"缺描述符就拒绝"处理等于一次性丢掉这些注入。
     *
     * <p>为什么要展开而不是拒绝：`<init>` 在同一个类里可能有多个重载，Mixin 的语义是"所有构造器"。
     * 我们把清单里每个 {@code <init>(...)} 各产出一条计划，落不了的逐条带码拒绝——不挑一个用。
     */
    private static Optional<String> specialName(String selector) {
        String text = selector.trim();
        if (text.endsWith("*")) {
            text = text.substring(0, text.length() - 1).trim();
        }
        if ("<init>".equals(text) || "<clinit>".equals(text)) {
            return Optional.of(text);
        }
        return Optional.empty();
    }

    /**
     * 裸名成员选择器：{@code method = "innerTexture"}。Mixin 允许不带描述符，语义是"这个名字的所有重载"。
     *
     * <p>真实语料里这是一大栏（四组语料 180 条）。此前一律按"缺描述符"拒绝，等于把"我们看得懂的名字"
     * 当成"我们看不懂的选择器"。现在按名字在宿主清单里展开成每一个重载；一个都没有才是
     * {@code TARGET_METHOD_ABSENT}，并且理由说明"这个名字在清单里没有任何重载"。
     */
    private static boolean isBareName(String selector) {
        String text = selector.trim();
        return !text.isEmpty() && text.indexOf('(') < 0 && !text.startsWith("<");
    }

    private void collectByName(
            ParseContext context,
            String name,
            InjectionPoint at,
            Optional<dev.unimute.inject.arg.Slice> slice,
            boolean cancellable,
            OptionalInt require,
            OptionalInt expect,
            List<InjectionPlan> plans,
            List<InjectionRejection> rejections) {
        for (String targetClass : context.targetClasses()) {
            Optional<Set<String>> declared = context.inventory().declaredMethods(targetClass);
            if (declared.isEmpty()) {
                rejections.add(refuse(context, InjectionRejectionCode.TARGET_CLASS_ABSENT,
                        "宿主清单里没有目标类 " + targetClass + "，无法核对方法名 " + name));
                continue;
            }
            List<String> matched = declared.get().stream()
                    .filter(member -> member.startsWith(name + "("))
                    .sorted()
                    .toList();
            if (matched.isEmpty()) {
                rejections.add(refuse(context, InjectionRejectionCode.TARGET_METHOD_ABSENT,
                        "宿主类 " + targetClass + " 的清单里没有名为 " + name + " 的任何重载；"
                                + "名字按字面量解析，不猜测重映射后的成员"));
                continue;
            }
            for (String selector : matched) {
                Member.parse(selector).ifPresent(member ->
                        collect(context, selector, member, at, slice, cancellable, require, expect, plans,
                                rejections));
            }
        }
    }

    /** 把 {@code "<init>"}/{@code "<clinit>"} 展开成清单里真实存在的每一个描述符。 */
    private void collectSpecial(
            ParseContext context,
            String name,
            InjectionPoint at,
            Optional<dev.unimute.inject.arg.Slice> slice,
            boolean cancellable,
            OptionalInt require,
            OptionalInt expect,
            List<InjectionPlan> plans,
            List<InjectionRejection> rejections) {
        for (String targetClass : context.targetClasses()) {
            Optional<Set<String>> declared = context.inventory().declaredMethods(targetClass);
            if (declared.isEmpty()) {
                rejections.add(refuse(context, InjectionRejectionCode.TARGET_CLASS_ABSENT,
                        "宿主清单里没有目标类 " + targetClass + "，无法核对 " + name));
                continue;
            }
            List<String> matched = declared.get().stream()
                    .filter(member -> member.startsWith(name + "("))
                    .sorted()
                    .toList();
            if (matched.isEmpty()) {
                rejections.add(refuse(context, InjectionRejectionCode.TARGET_METHOD_ABSENT,
                        "宿主类 " + targetClass + " 的清单里没有 " + name + " 的声明；" + name + " 由编译器生成，"
                                + "只有类里真有它才可能注入"));
                continue;
            }
            for (String selector : matched) {
                Optional<Member> member = Member.parse(selector);
                if (member.isPresent()) {
                    collect(context, selector, member.get(), at, slice, cancellable, require, expect, plans,
                            rejections);
                }
            }
        }
    }

    /** 对每个 {@code @Mixin} 目标类核对目标成员，成立则产出一条计划。 */
    private void collect(
            ParseContext context,
            String selector,
            Member member,
            InjectionPoint at,
            Optional<dev.unimute.inject.arg.Slice> slice,
            boolean cancellable,
            OptionalInt require,
            OptionalInt expect,
            List<InjectionPlan> plans,
            List<InjectionRejection> rejections) {
        for (String targetClass : context.targetClasses()) {
            String resolvedSelector = context.memberSelector(targetClass, member.selector());
            Optional<Member> resolved = Member.parse(resolvedSelector);
            if (resolved.isEmpty()) {
                rejections.add(refuse(context, InjectionRejectionCode.SELECTOR_MALFORMED,
                        "翻译器把 " + member.selector() + " 翻成了 " + resolvedSelector
                                + "，那不是合法的成员选择器"));
                continue;
            }
            if (!TargetChecks.requireDeclared(context, targetClass, resolved.get().selector(), rejections)) {
                continue;
            }
            plans.add(new InjectionPlan(
                    targetClass,
                    resolved.get().name(),
                    resolved.get().descriptor(),
                    kind,
                    context.handlerMember(),
                    Optional.of(at),
                    slice,
                    new SourceRef(context.mixinClass(), "@" + annotationName(), context.handlerMember()),
                    cancellable, selector, Optional.empty(), require, expect));
        }
    }

    /** 白名单之外的元素一律拒绝：宁可要求模组侧删掉，也不假装解释了一个会改变语义的元素。 */
    private void rejectUnsupportedElements(
            ParseContext context, AnnotationElements annotation, List<InjectionRejection> sink) {
        for (String name : annotation.names()) {
            if (!elements.contains(name)) {
                sink.add(refuse(context, InjectionRejectionCode.ELEMENT_UNSUPPORTED,
                        "@" + annotationName() + " 的元素 " + name + " 在本骨架里未被解释，忽略会改变注入语义"));
            }
        }
    }

    private InjectionRejection refuseSelector(ParseContext context, String selector) {
        boolean hasDescriptor = selector.indexOf('(') > 0;
        InjectionRejectionCode code = hasDescriptor
                ? InjectionRejectionCode.SELECTOR_MALFORMED
                : InjectionRejectionCode.SELECTOR_WITHOUT_DESCRIPTOR;
        String reason = hasDescriptor
                ? "选择器 \"" + selector + "\" 的方法描述符语法不合法，无法在不猜测的前提下确定目标成员"
                : "选择器 \"" + selector + "\" 缺少方法描述符，无法在不猜测的前提下确定目标成员";
        return refuse(context, code, reason);
    }

    private static InjectionRejection refuse(
            ParseContext context, InjectionRejectionCode code, String reason) {
        return new InjectionRejection(code, context.mixinClass(), context.handlerMember(), reason);
    }

    /** 已拆分并校验过的目标成员。 */
    record Member(String name, String descriptor) {

        String selector() {
            return name + descriptor;
        }

        static Optional<Member> parse(String selector) {
            Matcher matcher = MEMBER.matcher(selector.trim());
            if (matcher.matches()) {
                return Optional.of(new Member(matcher.group(1), matcher.group(2)));
            }
            return Optional.empty();
        }
    }
}
