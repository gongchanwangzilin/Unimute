package dev.unimute.inject;

import dev.unimute.preflight.selector.SelectorShapes;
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

    /** {@code -1} 是 {@code require}/{@code expect} 的缺省值：读成「按配置来」，不是「负值」。 */
    private static OptionalInt unsetIfConfigured(OptionalInt declared) {
        return !declared.isEmpty() && declared.getAsInt() == -1 ? OptionalInt.empty() : declared;
    }

    /** 上游：{@code allow} 上「小于 1 的值被忽略」——{@code 0} 不是「至多 0 处」，{@code -2} 也不是错误。 */
    private static OptionalInt ignoredBelowOne(OptionalInt declared) {
        return !declared.isEmpty() && declared.getAsInt() < 1 ? OptionalInt.empty() : declared;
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
        List<SelectorGap> gaps = new ArrayList<>();
        Optional<InjectionPoint> at = annotation.nested("at").isEmpty() && defaultAt().isPresent()
                ? defaultAt()
                : AtReader.read(context, annotationName(), annotation, atKinds, rejections, gaps);
        int rejectionsBeforeSlice = rejections.size();
        Optional<dev.unimute.inject.arg.Slice> slice =
                SliceReader.read(context, annotationName(), annotation, rejections);
        // 上游 MethodSlice 在端点失败时 return failValue：**整段 slice 失效**，不存在「读到 slice 却按整个方法做」。
        // 少了这道短路，一条端点写坏的注入会照常落地，只是落点从「那一段开头」悄悄退化成「整个方法开头」——
        // 台账上同时有 APPLIED 和拒绝，字节码却是错的那一份。改了错误的字节码还报成功，比拒绝贵得多。
        if (slice.isEmpty() && annotation.raw("slice").isPresent()) {
            // raw 而不是 nested：slice 写成数组时 nested 读不到（@Inject.slice 在上游是 Slice[]），
            // 只看 nested 会把「写了 slice 但没承载」当成「没写 slice」，计划照建、注入范围悄悄放大。
            return new AnnotationParse(List.of(), rejections, gaps);
        }
        // 三个计数元素的「没写」由上游注解自己定（Inject.java，Mixin master）：
        //   require() default -1  —— "default specified by the containing config"，即按配置的 defaultRequire；
        //   expect()  default 1，javadoc「Like require()」，所以 -1 与 require 同义（按配置）、0 是真实取值；
        //   allow()   default -1，javadoc「Setting any value 1 or greater is allowed. Values less than 1 or
        //   less than require are ignored.」——allow 上小于 1 的值是被忽略，不是错误。
        // 此前这里把三个元素的任何负数一律拒成「负值没有定义」：作者显式写 -1（等于没写、完全合法）的模组
        // 会被整类拒掉——玩家看到「加载器报错」，模组作者却什么都没写错。误杀比缺口贵。
        OptionalInt require = unsetIfConfigured(intElement(context, annotation, "require", rejections));
        OptionalInt expect = unsetIfConfigured(intElement(context, annotation, "expect", rejections));
        OptionalInt allow = ignoredBelowOne(intElement(context, annotation, "allow", rejections));
        List<ConstantMatch> constants = constantMatches(context, annotation, rejections);
        if (!require.isEmpty() && require.getAsInt() < 0) {
            rejections.add(refuse(context, InjectionRejectionCode.ELEMENT_UNSUPPORTED,
                    "require=" + require.getAsInt() + " 小于 -1：上游只用 -1 表示「按配置」，其余负值没有定义"));
            return new AnnotationParse(List.of(), rejections, gaps);
        }
        if (!expect.isEmpty() && expect.getAsInt() < 0) {
            rejections.add(refuse(context, InjectionRejectionCode.ELEMENT_UNSUPPORTED,
                    "expect=" + expect.getAsInt() + " 小于 -1：上游只用 -1 表示「按配置」，其余负值没有定义"));
            return new AnnotationParse(List.of(), rejections, gaps);
        }
        List<InjectionPlan> plans = new ArrayList<>();
        LocalsCapture locals = localsOf(context, annotation, rejections);
        if (!rejections.isEmpty()) {
            // 已经有一条拒绝就不许再建计划：拒绝里至少有一条是「选哪一个」的判据（未解释的元素 index/name/
            // ordinal、@At 写坏的种类），照常建计划等于按默认落点改一个别的东西——同一条记录上既有拒绝又有
            // APPLIED，字节码却是没被要求的那一份。其余声明照常承载，整类是否 Rejected 由 InjectionPlanParser 判。
            return new AnnotationParse(List.of(), rejections, gaps);
        }
        for (String selector : selectors) {
            Optional<Member> member = Member.parse(selector);
            if (member.isEmpty()) {
                Optional<String> special = specialName(selector);
                if (special.isPresent()) {
                    if (at.isPresent()) {
                        collectSpecial(context, special.get(), at.get(), slice, cancellable(annotation), locals,
                                require, expect, allow, constants, plans, rejections);
                    }
                    continue;
                }
                // 形态判据只有一份：SelectorShapes（裸名照解析结果往下走、量词/正则记缺口、畸形才拒）。
                // 每个解析点自己写一份「有没有描述符」，就是同一份期望在两个地方漂。
                SelectorShapes.Disposition disposition = SelectorShapes.dispositionOf(selector);
                if (disposition == SelectorShapes.Disposition.REFUSE) {
                    rejections.add(refuseSelector(context, selector));
                    continue;
                }
                if (disposition == SelectorShapes.Disposition.GAP) {
                    gaps.addAll(shapeGaps(context, selector));
                    continue;
                }
                if (SelectorShapes.classOf(selector) == SelectorShapes.Shape.BARE_NAME) {
                    if (at.isPresent()) {
                        collectBareName(context, selector, at.get(), slice, cancellable(annotation), locals,
                                require, expect, allow, constants, plans, rejections);
                    }
                    continue;
                }
                // 剩下的形态合法、但不是本解析器负责的写法（例如把字段选择器写进方法注解）：要拒，
                // 但理由不能借用裸名那一栏，所以仍走形态拒绝。
                rejections.add(refuseSelector(context, selector));
                continue;
            }
            if (at.isPresent()) {
                collect(context, selector, member.get(), at.get(), slice, cancellable(annotation), locals,
                        require, expect, allow, constants, plans, rejections);
            }
        }
        return new AnnotationParse(plans, rejections, gaps);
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
     * 注解上的 {@code locals} 捕获模式（{@code @Inject(locals = LocalCapture.CAPTURE_FAILHARD)}）；
     * 默认注解没有这个元素。
     *
     * <p>读不懂的常量由实现方记 {@link InjectionRejectionCode#ELEMENT_UNSUPPORTED}：上游这个元素只接受
     * {@link LocalsCapture} 的五项，写成别的名字同样读不出来。
     */
    LocalsCapture localsOf(ParseContext context, AnnotationElements annotation,
            List<InjectionRejection> rejections) {
        return LocalsCapture.NO_CAPTURE;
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
     * 裸名（{@code method = "tick"}）：上游 {@code MemberInfo} 在没有括号时保留空描述符，注入时按名字匹配
     * <b>全部重载</b>（{@code Configure.SELECT_MEMBER}）。所以这里按宿主方法清单把每一个同名重载各展开成
     * 一条计划——挑一个重载就是替模组少注入，而 AGENTS.md 写死「注入点默认 = 全部匹配、全部注入」。
     *
     * <p>展开规则本身在 {@link BareNameExpansion}（与实参族共用一份）；这里只负责把三种结局落进台账：
     * 类不在清单记 {@code TARGET_CLASS_ABSENT}（归 L3）、类在但没有这个名字记 {@code TARGET_METHOD_ABSENT}
     * （归模组，理由里写出我们查过多少条方法）、展开成 N 条就产出 N 条计划。
     */
    private void collectBareName(
            ParseContext context,
            String selector,
            InjectionPoint at,
            Optional<dev.unimute.inject.arg.Slice> slice,
            boolean cancellable,
            LocalsCapture locals,
            OptionalInt require,
            OptionalInt expect,
            OptionalInt allow,
            List<ConstantMatch> constants,
            List<InjectionPlan> plans,
            List<InjectionRejection> rejections) {
        String bare = selector.trim();
        for (String targetClass : context.targetClasses()) {
            // 翻译器若能为这个裸名给出完整选择器（refmap 里有这一条），那就是最准的落点，直接用。
            Optional<Member> translated = Member.parse(context.memberSelector(targetClass, bare));
            if (translated.isPresent()) {
                collect(context, selector, translated.get(), at, slice, cancellable, locals, require, expect, allow,
                        constants, plans, rejections);
                continue;
            }
            // 裸名进字节查找之前先翻：制品写的是 mojmap/yarn 名（`initWidgets`），宿主成员表里是
            // `method_*`，不翻的话「名字在、我们看不见」会被记成「成员不存在」——归因直接指向模组。
            // 一个裸名在宿主里可能对应**多个**名字（同一 mojmap 名的各重载各叫各的），所以逐个展开再合并：
            // 只用一个名字就会替模组少注入其余重载。
            java.util.Set<String> hostNames = context.bareNames(targetClass, bare);
            boolean expandedAny = false;
            String absentTrace = "";
            for (String hostName : hostNames) {
                switch (BareNameExpansion.expand(context.inventory(), targetClass, hostName)) {
                    case BareNameExpansion.Result.Unresolvable unresolvable -> rejections.add(refuse(context,
                            InjectionRejectionCode.TARGET_CLASS_ABSENT,
                            "宿主清单里没有目标类 " + unresolvable.targetClass() + "，无法核对裸名选择器 " + bare
                                    + (hostName.equals(bare) ? "" : "（按投影后的 " + hostName + " 查）")
                                    + "；" + unresolvable.reason()));
                    case BareNameExpansion.Result.Absent absent -> absentTrace = "在 " + absent.targetClass()
                            + " 的成员表（含父类与接口，" + absent.declaredMethods() + " 条方法）里没有任何同名方法"
                            + (hostName.equals(bare) ? "" : "（制品写 " + bare + "，投影成 " + hostName + " 后查）");
                    case BareNameExpansion.Result.Expanded expanded -> {
                        expandedAny = true;
                        for (String resolved : expanded.methods()) {
                            // 计划里的 selector 保留制品原文（裸名），落点写解析出来的重载：台账上一眼能看出
                            // 「这条是按名字展开的」，而不是以为模组写了一个带描述符的选择器。
                            Optional<Member> parsed = Member.parse(resolved);
                            if (parsed.isEmpty()) {
                                rejections.add(refuse(context, InjectionRejectionCode.SELECTOR_MALFORMED,
                                        "成员表里的 " + resolved + " 解析不出 name+descriptor：清单本身有病，"
                                                + "不能静默丢掉这个重载"));
                                continue;
                            }
                            collect(context, selector, parsed.get(), at, slice, cancellable, locals, require, expect,
                                    allow, constants, plans, rejections);
                        }
                    }
                }
            }
            if (!expandedAny && !absentTrace.isEmpty()) {
                rejections.add(refuse(context, InjectionRejectionCode.TARGET_METHOD_ABSENT,
                        "@" + annotationName() + " 的裸名选择器 " + bare + " " + absentTrace
                                + "。上游按名字匹配全部重载；该类的成员表在我们手里，查过全表都没有这个名字，"
                                + "所以这是成员真的不存在，不是我们没看见"));
            }
        }
    }

    /** 量词/正则形态（{@link SelectorShapes.Disposition#GAP}）：合法，但我们只解释精确选择器与裸名。 */
    private List<SelectorGap> shapeGaps(ParseContext context, String selector) {
        List<SelectorGap> out = new ArrayList<>();
        // 每个目标类一行：`owner` 是从目标类算出来的，拼成 "A,B" 会让这一行谁也归不上。
        for (String target : context.targetClasses()) {
            out.add(new SelectorGap(LedgerCodes.SELECTOR_SHAPE_UNIMPLEMENTED, context.mixinClass(),
                    context.handlerMember(), target, selector,
                    "@" + annotationName() + " 的选择器 " + selector + " 是 " + SelectorShapes.classOf(selector)
                            + " 形态：上游按量词/正则匹配全部成员，本骨架只解释精确选择器与裸名，"
                            + "因此这条声明不注入，同一类的其余声明照常加载"));
        }
        return out;
    }

    /** 把 {@code "<init>"}/{@code "<clinit>"} 展开成清单里真实存在的每一个描述符。 */
    private void collectSpecial(
            ParseContext context,
            String name,
            InjectionPoint at,
            Optional<dev.unimute.inject.arg.Slice> slice,
            boolean cancellable,
            LocalsCapture locals,
            OptionalInt require,
            OptionalInt expect,
            OptionalInt allow,
            List<ConstantMatch> constants,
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
                    collect(context, selector, member.get(), at, slice, cancellable, locals, require, expect, allow,
                            constants, plans, rejections);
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
            LocalsCapture locals,
            OptionalInt require,
            OptionalInt expect,
            OptionalInt allow,
            List<ConstantMatch> constants,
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
            // 注入点盯住的那条指令（`@At(target = …)`）与选择器同一套坐标系，一并翻到宿主命名空间：
            // 宿主字节里只有一套名字，不翻的话匹配一条都落不上，而落空会被读成「模组的 @At 写错了」。
            InjectionPoint hostAt = context.hostAtTarget(at, targetClass);
            if (constants.isEmpty()) {
                if (kind.requiresConstant()) {
                    // 判别式一个都没读出来（全被拒）：此时既不能按「没有判别式」放行，也不能造一条
                    // 不带判别式的 MODIFY_CONSTANT 计划——那条计划在 InjectionPlan 里根本不合法。
                    continue;
                }
                plans.add(new InjectionPlan(
                        targetClass,
                        resolved.get().name(),
                        Optional.of(resolved.get().descriptor()),
                        kind,
                        context.handlerMember(),
                        Optional.of(hostAt),
                        slice,
                        new SourceRef(context.mixinClass(), "@" + annotationName(), context.handlerMember()),
                        cancellable, selector, Optional.empty(), require, expect, Optional.empty(), allow,
                        Optional.empty(), locals));
                continue;
            }
            for (ConstantMatch constant : constants) {
                plans.add(new InjectionPlan(
                        targetClass,
                        resolved.get().name(),
                        Optional.of(resolved.get().descriptor()),
                        kind,
                        context.handlerMember(),
                        Optional.of(hostAt),
                        slice,
                        new SourceRef(context.mixinClass(), "@" + annotationName(), context.handlerMember()),
                        cancellable, selector, Optional.empty(), require, expect, Optional.of(constant), allow,
                        Optional.empty(), locals));
            }
        }
    }

    /**
     * 注解给出的 {@code @Constant} 判别式；只有 {@code @ModifyConstant} 有这一维。
     *
     * <p>返回<b>列表</b>而不是单个：上游 {@code constant = {@Constant(...), @Constant(...)}} 的每一份都是
     * 一条独立的注入点，少展开一份就少一处注入。其余注解返回空，注入点由 {@code at} 描述。
     */
    List<ConstantMatch> constantMatches(
            ParseContext context, AnnotationElements annotation, List<InjectionRejection> rejections) {
        return List.of();
    }


    /**
     * 白名单之外的元素里，有些拒绝时要给**专码**（码与理由都不一样）。默认没有，交给通用拒绝。
     */
    protected Optional<InjectionRejection> specialElementRefusal(ParseContext context, String name) {
        return Optional.empty();
    }

    /** 白名单之外的元素一律拒绝：宁可要求模组侧删掉，也不假装解释了一个会改变语义的元素。 */
    private void rejectUnsupportedElements(
            ParseContext context, AnnotationElements annotation, List<InjectionRejection> sink) {
        for (String name : annotation.names()) {
            if (!elements.contains(name)) {
                sink.add(specialElementRefusal(context, name).orElseGet(() -> refuse(context,
                        InjectionRejectionCode.ELEMENT_UNSUPPORTED,
                        "@" + annotationName() + " 的元素 " + name + " 在本骨架里未被解释，忽略会改变注入语义")));
            }
        }
    }

    /**
     * 选择器形态不成立时的拒绝：三种形态的修复动作不同，所以不许并成一条。
     *
     * <ul>
     *   <li>连括号都没有：缺描述符（上游合法写法的裸名也走这里——消歧该在目标解析层做完）；</li>
     *   <li>括号在第 0 位：缺方法名（{@code "(I)V"} 不构成 name+descriptor，更不是构造器）；</li>
     *   <li>其余：描述符语法不合法（{@code "tick("}、{@code "tick()Vgarbage"} 这类截断/夹带）。</li>
     * </ul>
     */
    private InjectionRejection refuseSelector(ParseContext context, String selector) {
        String text = selector.trim();
        if (text.indexOf('(') == 0) {
            return refuse(context, InjectionRejectionCode.SELECTOR_MALFORMED,
                    "选择器 \"" + selector + "\" 缺少方法名：括号前没有名字，不构成 name+descriptor；"
                            + "只有描述符并不等于构造器——构造器要写 \"<init>\"");
        }
        if (text.indexOf('(') < 0) {
            return refuse(context, InjectionRejectionCode.SELECTOR_WITHOUT_DESCRIPTOR,
                    "选择器 \"" + selector + "\" 缺少方法描述符，无法在不猜测的前提下确定目标成员");
        }
        return refuse(context, InjectionRejectionCode.SELECTOR_MALFORMED,
                "选择器 \"" + selector + "\" 的方法描述符语法不合法，无法在不猜测的前提下确定目标成员");
    }

    private static InjectionRejection refuse(
            ParseContext context, InjectionRejectionCode code, String reason) {
        return new InjectionRejection(code, context.mixinClass(), context.handlerMember(), reason,
                context.soleTargetOrEmpty());
    }

    /**
     * 元素值层面的拒绝记录：子类解析器（{@code @Inject} 的 {@code locals}）用同一种形态，
     * 免得同一条拒绝在两处各拼一份字段。
     */
    static InjectionRejection elementRefusal(
            ParseContext context, InjectionRejectionCode code, String reason) {
        return new InjectionRejection(code, context.mixinClass(), context.handlerMember(), reason,
                context.soleTargetOrEmpty());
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
