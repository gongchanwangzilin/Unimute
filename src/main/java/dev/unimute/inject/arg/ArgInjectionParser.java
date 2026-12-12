package dev.unimute.inject.arg;

import dev.unimute.inject.BareNameExpansion;
import dev.unimute.inject.TargetMethodInventory;
import dev.unimute.inject.TargetNameTranslation;

import dev.unimute.inject.AtKind;
import dev.unimute.preflight.selector.SelectorShapes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.TreeSet;

/**
 * 实参族注解的解析入口：读一个 Mixin 类的字节码，把 {@code @ModifyArg}、{@code @ModifyArgs}、
 * {@code @ModifyVariable} 以及它们携带的 {@code @Slice} 翻成 {@link ArgPlan}。
 *
 * <p>判定纪律（与既有 {@link dev.unimute.inject.InjectionPlanParser} 一致）：
 *
 * <ol>
 *   <li><b>Slice 要么承载要么拒绝</b>：端点原样进 {@link Slice}，任何一端无法解释都落成拒绝记录；
 *       不存在"读到 slice 但忽略它"的路径——那会把查询范围放大到整个方法，静默选错注入点。</li>
 *   <li><b>十进制默认值不猜</b>：{@code @ModifyArg.index} 缺省按 Mixin 语义记为"自动"（空 Optional），
 *       不是 0；{@code @ModifyVariable} 的 {@code ordinal > index > name > 隐式} 优先级原样保留，
 *       由定位阶段按优先级解析。</li>
 *   <li><b>整类要么全成，要么拒绝</b>：类里只要有一条拒绝，结果就是 {@link ArgParseResult.Rejected}，
 *       不携带任何计划（CLS-006）。</li>
 *   <li><b>选择器形态的合法性只由 {@link SelectorShapes} 裁定</b>：它说 {@code REFUSE}（语法本身不成立）
 *       才是拒绝；它说 {@code GAP}（合法的量词/正则），或者形态合法而我们的计划装不下（不带描述符的名字），
 *       都记 {@link ArgGap} 让那一条声明缺席，同一类的其余声明照常承载。按"有没有描述符"自己判一遍，
 *       就会把上游允许的 {@code method="tick"} 判成模组写错。</li>
 *   <li><b>结果确定</b>：计划按种类、目标类、目标成员、处理器、注入点、slice 排序；拒绝与缺口各按码、定位、
 *       理由排序，与字节码里的声明顺序无关。</li>
 * </ol>
 *
 * <p>本解析器只认上面三个注解描述符；{@code @Inject}、{@code @Redirect}、{@code @Overwrite}、
 * {@code @Accessor} 等归别的模块，不在这里记成"未映射"——否则同一个类会被两条线各报一次。
 */
public final class ArgInjectionParser {

    private static final String MODIFY_ARG_DESCRIPTOR = "Lorg/spongepowered/asm/mixin/injection/ModifyArg;";
    private static final String MODIFY_ARGS_DESCRIPTOR = "Lorg/spongepowered/asm/mixin/injection/ModifyArgs;";
    private static final String MODIFY_VARIABLE_DESCRIPTOR =
            "Lorg/spongepowered/asm/mixin/injection/ModifyVariable;";

    private static final Set<String> COMMON_ELEMENTS =
            Set.of("method", "slice", "at", "remap", "require", "expect", "allow");
    private static final Set<String> MODIFY_ARG_ELEMENTS =
            union(COMMON_ELEMENTS, Set.of("index"));
    private static final Set<String> MODIFY_VARIABLE_ELEMENTS =
            union(COMMON_ELEMENTS, Set.of("print", "ordinal", "index", "name", "argsOnly"));

    /** 实参族解释的 {@code @At} 元素：就是共同词表，{@link dev.unimute.inject.AtElements#COMMON}。 */
    private static final Set<String> AT_ELEMENTS = dev.unimute.inject.AtElements.COMMON;
    private static final Set<String> SLICE_ELEMENTS = Set.of("id", "from", "to");

    private static final Set<AtKind> INVOKE_ONLY = Set.of(AtKind.INVOKE);
    private static final Set<AtKind> VARIABLE_POINTS = Set.of(
            AtKind.HEAD, AtKind.RETURN, AtKind.TAIL, AtKind.INVOKE, AtKind.FIELD, AtKind.NEW,
            AtKind.STORE, AtKind.LOAD, AtKind.CONSTANT);
    /** 端点词表只有一份，在 {@link Slice#ENDPOINT_KINDS}：解析与区间求值必须读同一份名单。 */
    private static final Set<AtKind> SLICE_ENDPOINT_POINTS = Set.copyOf(Slice.ENDPOINT_KINDS);

    /**
     * 解析一个 Mixin 类的字节码。
     *
     * @param mixinClassBytes class 文件字节
     */
    public ArgParseResult parse(byte[] mixinClassBytes) {
        return parse(mixinClassBytes, null, TargetNameTranslation.IDENTITY);
    }

    /**
     * 带目标类成员清单的解析：裸名选择器由 {@link BareNameExpansion} 展开成逐方法的计划。
     *
     * @param mixinClassBytes class 文件字节
     * @param inventory       目标类成员清单；为空时裸名按缺口记，原因写进台账
     */
    public ArgParseResult parse(byte[] mixinClassBytes, TargetMethodInventory inventory) {
        return parse(mixinClassBytes, inventory, TargetNameTranslation.IDENTITY);
    }

    /**
     * 带目标名翻译的解析：{@code @Mixin(targets=...)} 里写的是制品命名空间的名字，进字节查找前必须换到宿主命名空间。
     *
     * <p>翻译有两种失败，<b>不许落同一个码</b>：{@code NotInVersion}（该命名空间索引完整、确实没有这个类）归模组；
     * {@code NotIndexed}（我们没覆盖这个命名空间）归我方债，走 {@link ArgGapCode#TARGET_NOT_INDEXED}。
     * 合成一个码就是拿不完整的视野去判模组有罪。
     *
     * @param mixinClassBytes class 文件字节
     * @param inventory       目标类成员清单；为空时裸名按缺口记
     * @param translation     目标类名翻译；{@link TargetNameTranslation#IDENTITY} 表示原样使用
     */
    public ArgParseResult parse(
            byte[] mixinClassBytes, TargetMethodInventory inventory, TargetNameTranslation translation) {
        // inventory 只作为参数往下传，不存成实例字段：同一个解析器实例被并发复用时，
        // 实例字段会让两次解析互相覆盖（AGENTS.md 第 6 条确定性）。
        AnnotationScan.Scan scan;
        try {
            scan = AnnotationScan.scan(mixinClassBytes);
        } catch (RuntimeException malformed) {
            return refuseUnreadableClass(malformed);
        }

        List<ArgRefusal> refusals = new ArrayList<>();
        if (!scan.hasMixin()) {
            refusals.add(new ArgRefusal(
                    ArgRefusalCode.MIXIN_ANNOTATION_MISSING,
                    scan.className(),
                    "<class>",
                    "类上没有 @Mixin 注解，无法确定注入目标类；实参族注解的 method 选择器没有宿主可核对"));
        }
        if (scan.targets().isEmpty()) {
            refusals.add(new ArgRefusal(
                    ArgRefusalCode.MIXIN_TARGETS_MISSING,
                    scan.className(),
                    "<class>",
                    "@Mixin 没有声明 value/targets，骨架不推断目标类"));
        }

        List<ArgPlan> plans = new ArrayList<>();
        List<ArgGap> gaps = new ArrayList<>();
        scan = withTranslatedTargets(scan, translation, refusals, gaps);
        if (scan.hasMixin() && !scan.targets().isEmpty()) {
            for (AnnotationScan.AnnotatedMethod method : scan.methods()) {
                for (AnnotationScan.Annotated annotation : method.annotations()) {
                    Optional<ArgKind> kind = kindOf(annotation.descriptor());
                    if (kind.isPresent()) {
                        plans.addAll(parseAnnotation(
                                scan, method, annotation, kind.get(), inventory, refusals, gaps, translation));
                    }
                }
            }
        }

        if (!refusals.isEmpty()) {
            return new ArgParseResult.Rejected(sortedRefusals(refusals));
        }
        return new ArgParseResult.Accepted(sortedPlans(plans), sortedGaps(gaps));
    }

    /**
     * 把 {@code @Mixin(targets=...)} 里的类名换到宿主命名空间，两种失败各自落在它该在的账上。
     *
     * <p>成功的两种形态原样往下走：{@code Translated}（命中我方类表）与 {@code ModOwnClass}
     * （制品自己的类，缺失与否由制品字节说了算）。
     */
    private static AnnotationScan.Scan withTranslatedTargets(
            AnnotationScan.Scan scan,
            TargetNameTranslation translation,
            List<ArgRefusal> refusals,
            List<ArgGap> gaps) {
        List<String> translated = new ArrayList<>();
        for (String requested : scan.targets()) {
            switch (translation.translate(requested)) {
                case TargetNameTranslation.Outcome.Translated mapped -> translated.add(mapped.internalName());
                case TargetNameTranslation.Outcome.ModOwnClass own -> translated.add(own.internalName());
                case TargetNameTranslation.Outcome.NotInVersion absent -> refusals.add(new ArgRefusal(
                        ArgRefusalCode.TARGET_CLASS_ABSENT,
                        scan.className(),
                        requested,
                        "目标类 " + requested + " 不在本版本里：" + absent.evidence()));
                case TargetNameTranslation.Outcome.NotIndexed notIndexed -> gaps.add(new ArgGap(
                        ArgGapCode.TARGET_NOT_INDEXED,
                        scan.className(),
                        "<class>",
                        requested,
                        "目标类 " + requested + " 所在的命名空间我们没覆盖：" + notIndexed.evidence()
                                + "；这是我们的视野缺口，不是模组写错"));
            }
        }
        return new AnnotationScan.Scan(scan.className(), scan.hasMixin(), translated, scan.methods());
    }

    private List<ArgPlan> parseAnnotation(
            AnnotationScan.Scan scan,
            AnnotationScan.AnnotatedMethod method,
            AnnotationScan.Annotated annotation,
            ArgKind kind,
            TargetMethodInventory inventory,
            List<ArgRefusal> refusals,
            List<ArgGap> gaps,
            TargetNameTranslation translation) {
        String subject = scan.className();
        String declaration = method.member();
        String name = annotationName(annotation.descriptor());
        AnnotationValues values = annotation.values();
        int before = refusals.size();

        Set<String> allowed = allowedElements(kind);
        for (String element : values.names()) {
            if (allowed.contains(element)) {
                continue;
            }
            if ("target".equals(element)) {
                refusals.add(refuse(subject, declaration, ArgRefusalCode.SELECTOR_TARGET_ARRAY_UNSUPPORTED,
                        "@" + name + " 的元素 target（@Desc 数组选择器）本骨架不承载；"
                                + "请改用带描述符的 method 选择器"));
            } else {
                refusals.add(refuse(subject, declaration, ArgRefusalCode.ELEMENT_UNSUPPORTED,
                        "@" + name + " 的元素 " + element + " 未被解释；忽略会改变注入语义"));
            }
        }

        List<MemberRef> selectors = new ArrayList<>();
        List<String> bareNames = new ArrayList<>();
        List<String> methodSelectors = values.texts("method");
        for (String selector : methodSelectors) {
            Optional<MemberRef> parsed = MemberRef.parseMethod(selector);
            if (parsed.isPresent()) {
                selectors.add(parsed.get());
                continue;
            }
            // 承载不了才问形态归属：形态表回答「合法吗」，我们这层回答「装得下吗」，两件事不许互相顶替。
            // 先承载这一步不能省——表里没有 owner 用点号分隔的写法（Sink.mix()V 会被判 MALFORMED），
            // 而我们能承载它，先问表会把一种本来能用的写法打成语法错误。
            SelectorShapes.Disposition disposition = SelectorShapes.dispositionOf(selector);
            if (disposition == SelectorShapes.Disposition.REFUSE) {
                selectors.clear();
                refusals.add(refuseSelector(subject, declaration, name, selector));
                break;
            }
            if (disposition == SelectorShapes.Disposition.GAP) {
                gaps.add(gap(subject, declaration, soleTarget(scan), ArgGapCode.SELECTOR_SHAPE_UNIMPLEMENTED,
                        "@" + name + " 的选择器 \"" + selector + "\" 是合法形态（"
                                + SelectorShapes.classOf(selector) + "）：上游按量词/正则匹配全部成员，"
                                + "本骨架只解释带描述符的精确选择器，因此这条声明不注入，同一类的其余声明照常加载"));
                continue;
            }
            if (inventory != null) {
                // 有成员清单就展开：裸名在上游是合法写法（MemberInfo.java:871-913、InjectionInfo.java:601-602），
                // 展开成逐方法之后 ArgPlan 的落点仍是「名字+描述符」两维齐全。
                bareNames.add(selector);
                continue;
            }
            gaps.add(gap(subject, declaration, soleTarget(scan), ArgGapCode.SELECTOR_WITHOUT_DESCRIPTOR_UNSUPPORTED,
                    "@" + name + " 的选择器 \"" + selector + "\" 是合法的不带描述符形态：上游 MemberInfo 保留"
                            + "空描述符并按名字匹配全部重载（MemberInfo.java:871-913、InjectionInfo.java:601-602），"
                            + "本层还没拿到目标类成员清单（调用方未提供 inventory），无法展开成名字+描述符，"
                            + "因此这条声明不注入，同一类的其余声明照常加载"));
        }
        if (selectors.isEmpty() && methodSelectors.isEmpty()) {
            refusals.add(refuse(subject, declaration, ArgRefusalCode.SELECTOR_MISSING,
                    "@" + name + " 缺少 method 选择器，无法确定注入目标"));
        }

        Optional<ArgAt> at = readQueryAt(subject, declaration, name, values, kind, refusals, gaps);
        if (at.isPresent() && kind != ArgKind.MODIFY_VARIABLE && at.get().shift() != ArgAt.Shift.NONE) {
            refusals.add(refuse(subject, declaration, ArgRefusalCode.AT_ELEMENT_UNSUPPORTED,
                    "@" + name + " 的 at.shift=" + at.get().shift()
                            + " 会把注入点移离 INVOKE 指令；该注解只能改被调用方法的实参，注入点必须落在调用指令上"));
        }
        boolean sliceWritten = values.nested("slice").isPresent();
        Optional<Slice> slice = readSlice(subject, declaration, name, values, refusals, gaps);

        Integer argumentIndex = null;
        Integer variableIndex = null;
        Integer variableOrdinal = null;
        List<String> variableNames = List.of();
        boolean argsOnly = false;
        if (kind == ArgKind.MODIFY_ARG) {
            int index = values.number("index").orElse(-1);
            if (index < -1) {
                refusals.add(refuse(subject, declaration, ArgRefusalCode.ARG_INDEX_NEGATIVE,
                        "@ModifyArg 的 index=" + index + "；Mixin 只接受 -1（自动）或非负实参序号"));
            }
            if (index >= 0) {
                argumentIndex = index;
            }
        }
        if (kind == ArgKind.MODIFY_VARIABLE) {
            if (values.flag("print").orElse(false)) {
                refusals.add(refuse(subject, declaration, ArgRefusalCode.VARIABLE_PRINT_UNSUPPORTED,
                        "@ModifyVariable 的 print=true：这是打印局部变量表的调试指令，Mixin 不产生注入；"
                                + "本骨架不把调试形态当成注入"));
            }
            int ordinal = values.number("ordinal").orElse(-1);
            if (ordinal < -1) {
                refusals.add(refuse(subject, declaration, ArgRefusalCode.VARIABLE_ORDINAL_NEGATIVE,
                        "@ModifyVariable 的 ordinal=" + ordinal + "；Mixin 只接受 -1（不启用）或非负序号"));
            }
            int index = values.number("index").orElse(-1);
            if (index < -1) {
                refusals.add(refuse(subject, declaration, ArgRefusalCode.VARIABLE_INDEX_NEGATIVE,
                        "@ModifyVariable 的 index=" + index + "；Mixin 只接受 -1（不启用）或非负槽位"));
            }
            if (ordinal >= 0) {
                variableOrdinal = ordinal;
            }
            if (index >= 0) {
                variableIndex = index;
            }
            variableNames = values.texts("name");
            argsOnly = values.flag("argsOnly").orElse(false);
        }

        OptionalInt require = countsElement(subject, declaration, name, values, "require", refusals);
        OptionalInt expect = countsElement(subject, declaration, name, values, "expect", refusals);
        // allow 只承载不判：上游它是 InjectionInfo 基类元素，上限核对与 require 在同一处（:466-478），
        // 判定落在装配层。这里读出来进计划，是为了让那一层拿得到值。
        OptionalInt allow = countsElement(subject, declaration, name, values, "allow", refusals);

        if (refusals.size() != before) {
            return List.of();
        }
        // 注入点或 slice 为空而不是拒绝，只可能是缺口（合法形态我们没承载）：那一条声明缺席，整类照常承载。
        // 用 flatMap 组合两个 Optional 表达这件事，而不是「空了就提前 return」——
        // 空分支在这一层分不清「合法缺席」与「吞错」，而 SC006 拦的正是后者被写成前者的样子。
        // 这几格在上面的分支里被就地改写过，所以先定住成 final 再进 lambda：
        // 是「取值后不再变」，不是为了让编译通过的别名。
        // 保持可空形态一路传到底：argumentIndex/variableIndex/variableOrdinal 为 null 表示「注解里没写」，
        // 与显式 0（第 0 个实参 / 第 0 槽）是两回事。在这里拆成 int 就把「没写」变成了「第 0 个」，
        // 不是编译问题而是静默选错变量——所以这里定住的是 Integer，不是 int。
        final Integer plannedArgumentIndex = argumentIndex;
        final Integer plannedVariableIndex = variableIndex;
        final Integer plannedVariableOrdinal = variableOrdinal;
        final List<String> plannedVariableNames = variableNames;
        final boolean plannedArgsOnly = argsOnly;
        return at.flatMap(queryAt -> slice.map(querySlice -> plansFor(
                        queryAt, querySlice, method, selectors, bareNames, gaps, scan, kind, inventory,
                        plannedArgumentIndex,
                        plannedVariableIndex, plannedVariableOrdinal, plannedVariableNames, plannedArgsOnly,
                        subject, name, sliceWritten, require, expect, allow, translation)))
                .orElseGet(List::of);
    }

    @SuppressWarnings("checkstyle:ParameterNumber")
    private List<ArgPlan> plansFor(
            ArgAt queryAt,
            Slice querySlice,
            AnnotationScan.AnnotatedMethod method,
            List<MemberRef> selectors,
            List<String> bareNames,
            List<ArgGap> gaps,
            AnnotationScan.Scan scan,
            ArgKind kind,
            TargetMethodInventory inventory,
            Integer argumentIndex,
            Integer variableIndex,
            Integer variableOrdinal,
            List<String> variableNames,
            boolean argsOnly,
            String subject,
            String name,
            boolean sliceWritten,
            OptionalInt require,
            OptionalInt expect,
            OptionalInt allow,
            TargetNameTranslation translation) {
        HandlerRef handler = new HandlerRef(method.name(), method.descriptor());
        List<ArgPlan> plans = new ArrayList<>();
        String mixinInternal = scan.className().replace('.', '/');
        ArgAt plannedAt = translateAtTarget(queryAt, translation, mixinInternal);
        for (MemberRef selector : selectors) {
            for (String targetClass : scan.targets()) {
                String selectedName = selector.name().orElseThrow();
                // 成员名先换到宿主命名空间：类名翻过、成员名还留在制品命名空间，字节查找一定落空，
                // 而失败会以「成员不存在」的样子出现——那正是假缺口最常见的形状。
                String translatedName = translation
                        .translateMemberName(mixinInternal, targetClass, selectedName, selector.descriptor())
                        .orElse(selectedName);
                plans.add(new ArgPlan(
                        kind,
                        targetClass,
                        translatedName,
                        selector.descriptor(),
                        plannedAt,
                        querySlice,
                        optionalInt(argumentIndex),
                        optionalInt(variableIndex),
                        optionalInt(variableOrdinal),
                        variableNames,
                        argsOnly,
                        handler,
                        subject,
                        name,
                        sliceWritten,
                        require,
                        expect,
                        allow));
            }
        }
        for (String targetClass : scan.targets()) {
            for (String bare : bareNamesFor(translation, mixinInternal, targetClass, bareNames)) {
                switch (BareNameExpansion.expand(inventory, targetClass, bare)) {
                    case BareNameExpansion.Result.Expanded expanded -> {
                        for (String member : expanded.methods()) {
                            Optional<MemberRef> ref = MemberRef.parseMethod(member);
                            if (ref.isEmpty()) {
                                gaps.add(gap(subject, method.member(), targetClass,
                                        ArgGapCode.SELECTOR_WITHOUT_DESCRIPTOR_UNSUPPORTED,
                                        "裸名 \"" + bare + "\" 在 " + targetClass + " 上展开到 \"" + member
                                                + "\"，但它不是本层能解释的名字+描述符形态，这条声明不注入"));
                                continue;
                            }
                            plans.add(new ArgPlan(
                                    kind, targetClass, ref.get().name().orElseThrow(), ref.get().descriptor(),
                                    plannedAt, querySlice,
                                    optionalInt(argumentIndex), optionalInt(variableIndex),
                                    optionalInt(variableOrdinal), variableNames, argsOnly, handler,
                                    subject, name, sliceWritten, require, expect, allow));
                        }
                    }
                    case BareNameExpansion.Result.Absent absent -> gaps.add(gap(subject, method.member(),
                            targetClass, ArgGapCode.TARGET_METHOD_ABSENT,
                            "@" + name + " 的选择器 \"" + bare + "\" 在 " + targetClass + " 里不存在同名方法"
                                    + "（该类声明了 " + absent.declaredMethods() + " 个方法）；"
                                    + "这一条要改的是模组的写法，不是加载器"));
                    case BareNameExpansion.Result.Unresolvable unresolvable -> gaps.add(gap(
                            subject, method.member(), targetClass, ArgGapCode.TARGET_CLASS_ABSENT,
                            "裸名 \"" + bare + "\" 无法展开：" + targetClass + " 的成员表取不到（"
                                    + unresolvable.reason() + "）；这是我们的类表视野问题，不是模组写错"));
                }
            }
        }
        return plans;
    }

    private Optional<ArgAt> readQueryAt(
            String subject,
            String declaration,
            String name,
            AnnotationValues values,
            ArgKind kind,
            List<ArgRefusal> refusals,
            List<ArgGap> gaps) {
        Set<AtKind> allowed = kind == ArgKind.MODIFY_VARIABLE ? VARIABLE_POINTS : INVOKE_ONLY;
        Optional<AnnotationValues> at = values.nested("at");
        if (at.isEmpty()) {
            refusals.add(refuse(subject, declaration, ArgRefusalCode.AT_MISSING,
                    "@" + name + " 的 at 缺失；该注解的注入点没有可推断的默认值"));
            return Optional.empty();
        }
        return readAt("@" + name + " 的 at", at.get(), allowed, false, subject, declaration, refusals, gaps);
    }

    private Optional<Slice> readSlice(
            String subject,
            String declaration,
            String name,
            AnnotationValues values,
            List<ArgRefusal> refusals,
            List<ArgGap> gaps) {
        Optional<AnnotationValues> slice = values.nested("slice");
        if (slice.isEmpty()) {
            return Optional.of(Slice.whole());
        }
        AnnotationValues elements = slice.get();
        int before = refusals.size();
        int gapsBefore = gaps.size();
        for (String element : elements.names()) {
            if (!SLICE_ELEMENTS.contains(element)) {
                refusals.add(refuse(subject, declaration, ArgRefusalCode.SLICE_ELEMENT_UNSUPPORTED,
                        "@" + name + " 的 slice." + element + " 未被解释；slice 只承载 id/from/to"));
            }
        }
        String id = elements.text("id").orElse("");
        Optional<ArgAt> from = readEndpoint("@" + name + " 的 slice.from", "from", elements, subject, declaration,
                refusals, gaps, AtKind.HEAD);
        Optional<ArgAt> to = readEndpoint("@" + name + " 的 slice.to", "to", elements, subject, declaration,
                refusals, gaps, AtKind.TAIL);
        if (refusals.size() != before || gaps.size() != gapsBefore) {
            return Optional.empty();
        }
        return Optional.of(new Slice(id, from.orElseThrow(), to.orElseThrow()));
    }

    private Optional<ArgAt> readEndpoint(
            String origin,
            String element,
            AnnotationValues slice,
            String subject,
            String declaration,
            List<ArgRefusal> refusals,
            List<ArgGap> gaps,
            AtKind fallback) {
        Optional<AnnotationValues> endpoint = slice.nested(element);
        if (endpoint.isEmpty()) {
            return Optional.of(new ArgAt(fallback, Optional.empty(), OptionalInt.empty(),
                    ArgAt.Shift.NONE, ArgAt.Specifier.DEFAULT));
        }
        return readAt(origin, endpoint.get(), SLICE_ENDPOINT_POINTS, true, subject, declaration, refusals, gaps);
    }

    private Optional<ArgAt> readAt(
            String origin,
            AnnotationValues at,
            Set<AtKind> allowed,
            boolean sliceEndpoint,
            String subject,
            String declaration,
            List<ArgRefusal> refusals,
            List<ArgGap> gaps) {
        int before = refusals.size();
        int gapsBefore = gaps.size();
        for (String element : at.names()) {
            if ("desc".equals(element)) {
                // 上游 0.8.5 的 @At.desc 是正式元素（At.java:48：Desc desc() default @Desc("")，
                // Desc 带 owner/value/ret/args/min/max）。我们没实现这一维，丢掉这个约束会把落点放大到
                // 同族全部指令上，所以这条声明不注入，同一类的其余声明照常加载。
                Optional<AnnotationValues> desc = at.nested("desc");
                if (desc.isPresent() && carriesDescriptor(desc.get())) {
                    gaps.add(gap(subject, declaration, "", ArgGapCode.AT_ELEMENT_UNSUPPORTED,
                            origin + " 的 at.desc（上游 0.8.5 元素）本骨架未实现，该声明不注入："
                                    + "Desc 带 owner/value/ret/args/min/max，它把注入点收窄到某个具体成员；"
                                    + "丢掉这个约束会把落点放大到同族全部指令上，字节码会被改在没人要求的位置，"
                                    + "而日志里一切正常。这是我们没实现这一维，不是模组写错了键；"
                                    + "同一类的其余声明照常加载"));
                    return Optional.empty();
                }
                continue;
            }
            if (!AT_ELEMENTS.contains(element)) {
                refusals.add(refuse(subject, declaration, ArgRefusalCode.AT_ELEMENT_UNSUPPORTED,
                        origin + " 的元素 " + element + " 未被解释；忽略会改变注入位置"));
            }
        }
        Optional<String> literal = at.atom("value");
        if (literal.isEmpty()) {
            refusals.add(refuse(subject, declaration, ArgRefusalCode.AT_MISSING,
                    origin + " 缺少 value，无法确定注入点种类"));
            return Optional.empty();
        }
        String valueText = literal.get();
        int colon = valueText.indexOf(':');
        String kindText = colon < 0 ? valueText : valueText.substring(0, colon);
        Optional<AtKind> kind = AtKind.byName(kindText);
        if (kind.isEmpty()) {
            refusals.add(refuse(subject, declaration, ArgRefusalCode.AT_KIND_UNKNOWN,
                    origin + " 的 value=\"" + valueText + "\" 不在骨架的注入点词表内；"
                            + "缺失的种类不能被当成 HEAD 猜测"));
            return Optional.empty();
        }
        if (!allowed.contains(kind.get())) {
            // slice 端点这一档报「种类不认」而不是「这个注解不支持它」：端点词表以外的种类（例如
            // CONSTANT）根本没有地方表达定位所需的判别式，报成 AT_CONSTANT_DISCRIMINATOR_MISSING 会让
            // 读日志的人去翻夹具的 args，而问题在端点种类本身。
            refusals.add(refuse(subject, declaration,
                    sliceEndpoint ? ArgRefusalCode.AT_KIND_UNKNOWN : ArgRefusalCode.AT_KIND_UNSUPPORTED,
                    sliceEndpoint
                            ? origin + "=\"" + kind.get() + "\" 不在 slice 端点词表内（可用种类为 "
                                    + joinKinds(allowed) + "）：端点必须能不带判别式就收敛到一条指令，"
                                    + "而 " + kind.get() + " 要靠 args 判别式才知道落在哪一条——"
                                    + "收下它只会退化成「按第一条算」，把区间悄悄挪到另一段代码里"
                            : origin + "=" + kind.get() + " 不被该注解支持，可用种类为 " + joinKinds(allowed)));
            return Optional.empty();
        }
        ArgAt.Specifier specifier = ArgAt.Specifier.DEFAULT;
        if (colon >= 0) {
            specifier = parseSpecifier(valueText.substring(colon + 1)).orElse(null);
            if (specifier == null) {
                refusals.add(refuse(subject, declaration, ArgRefusalCode.AT_KIND_UNKNOWN,
                        origin + " 的说明符 \"" + valueText + "\" 不在 FIRST/LAST/ONE/ALL 词表内"));
                return Optional.empty();
            }
            if (sliceEndpoint && specifier == ArgAt.Specifier.ALL) {
                refusals.add(refuse(subject, declaration, ArgRefusalCode.SLICE_SPECIFIER_UNSUPPORTED,
                        origin + " 使用 :ALL；slice 端点必须收敛到一条指令，Mixin 的 MethodSlice 只接受 FIRST/LAST/ONE"));
                return Optional.empty();
            }
        }
        Optional<String> targetText = at.text("target");
        if (AtKind.TARGET_BEARING.contains(kind.get()) && targetText.isEmpty()) {
            refusals.add(refuse(subject, declaration, ArgRefusalCode.AT_TARGET_MISSING,
                    origin + "=" + kind.get() + " 必须给出 target，否则无法确定盯住哪个调用/字段/类型"));
            return Optional.empty();
        }
        if (!AtKind.TARGET_BEARING.contains(kind.get()) && targetText.isPresent()) {
            refusals.add(refuse(subject, declaration, ArgRefusalCode.AT_TARGET_UNEXPECTED,
                    origin + "=" + kind.get() + " 不接受 target=\"" + targetText.get() + "\""));
            return Optional.empty();
        }
        Optional<MemberRef> target = Optional.empty();
        if (targetText.isPresent()) {
            target = parseTarget(origin, kind.get(), targetText.get(), subject, declaration, refusals, gaps);
        }
        int ordinal = at.number("ordinal").orElse(-1);
        Optional<ArgAt.Shift> shift = Optional.of(ArgAt.Shift.NONE);
        Optional<AnnotationValues.EnumValue> shiftValue = at.enumeration("shift");
        if (shiftValue.isPresent()) {
            shift = parseShift(origin, shiftValue.get().constant(), subject, declaration, refusals);
        }
        Optional<dev.unimute.inject.ConstantArgs> constant = Optional.empty();
        List<String> rawArgs = at.texts("args");
        if (kind.get() != AtKind.CONSTANT && !rawArgs.isEmpty()) {
            refusals.add(refuse(subject, declaration, ArgRefusalCode.AT_ELEMENT_UNSUPPORTED,
                    origin + " 写了 args=" + rawArgs + "，但只有 CONSTANT 注入点解释 args（常量判别式）；"
                            + kind.get() + " 上没有它要筛的东西"));
            return Optional.empty();
        }
        if (kind.get() == AtKind.CONSTANT) {
            if (rawArgs.isEmpty()) {
                // 端点这一档单独一码：CONSTANT 端点只能靠判别式落成**一条**指令，没有判别式它落不到任何
                // 一条——「端点种类在这里定不下来」与「这条 at 缺判别值」是两件事，报后者会让人以为补个
                // args 就够，而端点这一路根本没有别的槽位可补。
                refusals.add(refuse(subject, declaration,
                        sliceEndpoint
                                ? ArgRefusalCode.AT_KIND_UNKNOWN
                                : ArgRefusalCode.AT_CONSTANT_DISCRIMINATOR_MISSING,
                        sliceEndpoint
                                ? origin + "=\"" + kind.get() + "\" 没有 args 判别式：slice 端点必须收敛到一条指令，"
                                        + "而 CONSTANT 端点只能靠判别式指明落在哪一种常量上；没有判别式它就落不到"
                                        + "任何一条，端点种类在这里定不下来（上游 BeforeConstant 同样要判别式）"
                                : origin + "=CONSTANT 没有 args 判别式：必须指明落在哪一种常量上"
                                        + "（上游抛 No constant discriminator could be parsed in @At(\"CONSTANT\") args）"));
                return Optional.empty();
            }
            dev.unimute.inject.ConstantArgs.Parse parsed = dev.unimute.inject.ConstantArgs.parse(rawArgs);
            if (parsed.failed()) {
                refusals.add(refuse(subject, declaration, constantCodeOf(parsed.reason().orElseThrow()),
                        origin + "=CONSTANT 的 args 无法成为判别式：" + parsed.detail()));
                return Optional.empty();
            }
            constant = parsed.args();
        }
        if (refusals.size() != before || gaps.size() != gapsBefore) {
            return Optional.empty();
        }
        return Optional.of(new ArgAt(
                kind.get(),
                target,
                ordinal >= 0 ? OptionalInt.of(ordinal) : OptionalInt.empty(),
                shift.orElse(ArgAt.Shift.NONE),
                specifier,
                constant));
    }

    /**
     * {@code require}/{@code expect}/{@code allow} 三个计数元素。
     *
     * <p>三个元素各自的「没写」由上游注解自己定，口径取自上游源码（{@code Inject.java}，Mixin master）：
     *
     * <ul>
     *   <li>{@code require() default -1} ——「default specified by the containing config」，即用配置的
     *       {@code defaultRequire}；{@code -1} 就是「按配置来」；</li>
     *   <li>{@code expect() default 1}，javadoc 写「Like {@link #require()}」，所以 {@code -1} 与 {@code require}
     *       同义（按配置），{@code 0} 是真实取值（一处都不许匹配）；</li>
     *   <li>{@code allow() default -1}，javadoc 原话「Setting any value 1 or greater is allowed. <b>Values less
     *       than 1</b> or less than {@link #require} <b>are ignored</b>」——{@code allow} 上任何小于 1 的值都
     *       是「忽略」，包括 {@code 0} 与 {@code -2}，它们都不是错误。</li>
     * </ul>
     *
     * <p>此前这里把三个元素的任何负数一律拒成「负值没有定义」：作者显式写 {@code -1}（等于没写、完全合法）的
     * 模组会被整类拒掉——玩家看到「加载器报错」，模组作者却什么都没写错。误杀比缺口贵，就在这里。
     *
     * <p>{@code require}/{@code expect} 上小于 {@code -1} 的值上游没写含义，仍按「不确定就拒绝」处理；
     * {@code allow} 不拒，因为上游对它的口径是「忽略」而不是「报错」。
     */
    private static OptionalInt countsElement(
            String subject, String declaration, String name, AnnotationValues values, String element,
            List<ArgRefusal> refusals) {
        OptionalInt declared = values.number(element);
        if (declared.isEmpty()) {
            return OptionalInt.empty();
        }
        int value = declared.getAsInt();
        if (value == -1) {
            return OptionalInt.empty();
        }
        if ("allow".equals(element)) {
            // 上游：allow 上「小于 1 的值被忽略」，包括 0——它不是「至多 0 处」，是「没有上限」。
            return value < 1 ? OptionalInt.empty() : declared;
        }
        if (value < -1) {
            refusals.add(refuse(subject, declaration, ArgRefusalCode.ELEMENT_UNSUPPORTED,
                    "@" + name + " 的 " + element + "=" + value
                            + " 小于 -1：上游只用 -1 表示「按配置/没写」，其余负值没有定义"));
            return OptionalInt.empty();
        }
        return declared;
    }

    /** 常量判别式读不出来的原因对应哪个码；四种修复动作不同，不许并成一条。 */
    private static ArgRefusalCode constantCodeOf(dev.unimute.inject.ConstantArgs.Reason reason) {
        return switch (reason) {
            case DISCRIMINATOR_MISSING -> ArgRefusalCode.AT_CONSTANT_DISCRIMINATOR_MISSING;
            case DISCRIMINATOR_CONFLICT -> ArgRefusalCode.AT_CONSTANT_DISCRIMINATOR_CONFLICT;
            case VALUE_UNREADABLE, ELEMENT_UNKNOWN -> ArgRefusalCode.AT_ELEMENT_UNSUPPORTED;
            case ZERO_CONDITION_UNSUPPORTED -> ArgRefusalCode.AT_CONSTANT_ZERO_CONDITION_UNSUPPORTED;
        };
    }

    /**
     * 成员目标的承载与归属：先试着承载（{@code name+descriptor} 才装得进 {@link MemberRef}），
     * 装不下才问 {@link SelectorShapes} 这是不是合法形态。
     *
     * <p>顺序不能反：形态表不认识 owner 用点号分隔的写法（{@code Sink.mix()V} 会被判 {@code MALFORMED}），
     * 而那种写法我们承载得了，先问表就会把一种本来能用的写法打成语法错误。
     *
     * <p>装载失败时按表的裁定分两种结局，归因不同：{@code REFUSE}（形态本身不成立）是模组的错，记拒绝；
     * 其余（合法而我们的落点维度装不下）是我们的债，记缺口让这一条声明缺席。
     */
    private Optional<MemberRef> parseTarget(
            String origin,
            AtKind kind,
            String targetText,
            String subject,
            String declaration,
            List<ArgRefusal> refusals,
            List<ArgGap> gaps) {
        Optional<MemberRef> target = switch (kind) {
            case INVOKE -> MemberRef.parseMethod(targetText);
            case FIELD -> MemberRef.parseField(targetText);
            case NEW -> MemberRef.parseType(targetText);
            default -> Optional.empty();
        };
        if (target.isPresent()) {
            return target;
        }
        SelectorShapes.Disposition disposition = SelectorShapes.dispositionOf(targetText);
        if (disposition == SelectorShapes.Disposition.REFUSE) {
            refusals.add(refuse(subject, declaration, ArgRefusalCode.AT_TARGET_MALFORMED,
                    origin + " 的 target=\"" + targetText + "\" 形态不成立（" + SelectorShapes.classOf(targetText)
                            + "）：空串、括号不闭合、量词不在末尾都无法在不猜测的前提下定位成员"));
            return Optional.empty();
        }
        ArgGapCode code = disposition == SelectorShapes.Disposition.GAP
                ? ArgGapCode.AT_TARGET_SHAPE_UNIMPLEMENTED
                : ArgGapCode.AT_TARGET_WITHOUT_DESCRIPTOR_UNSUPPORTED;
        gaps.add(gap(subject, declaration, "", code,
                origin + " 的 target=\"" + targetText + "\" 是合法形态（" + SelectorShapes.classOf(targetText)
                        + "）：上游按成员选择器（量词/正则/缺描述符的名字）匹配，本骨架这一维只装得下"
                        + kind + " 的「名字+描述符」，因此这条声明不注入，同一类的其余声明照常加载"));
        return Optional.empty();
    }

    private Optional<ArgAt.Shift> parseShift(
            String origin,
            String constant,
            String subject,
            String declaration,
            List<ArgRefusal> refusals) {
        return switch (constant) {
            case "NONE" -> Optional.of(ArgAt.Shift.NONE);
            case "BEFORE" -> Optional.of(ArgAt.Shift.BEFORE);
            case "AFTER" -> Optional.of(ArgAt.Shift.AFTER);
            case "BY" -> {
                refusals.add(refuse(subject, declaration, ArgRefusalCode.AT_SHIFT_BY_UNSUPPORTED,
                        origin + " 的 shift=BY 需要同时给出 by=<N>；按 N 条指令平移会越过不确定数量的指令，"
                                + "本骨架只承载 BEFORE/AFTER"));
                yield Optional.empty();
            }
            default -> {
                refusals.add(refuse(subject, declaration, ArgRefusalCode.AT_ELEMENT_UNSUPPORTED,
                        origin + " 的 shift=" + constant + " 不在 NONE/BEFORE/AFTER/BY 词表内"));
                yield Optional.empty();
            }
        };
    }

    private static Optional<ArgAt.Specifier> parseSpecifier(String text) {
        return switch (text) {
            case "ALL" -> Optional.of(ArgAt.Specifier.ALL);
            case "FIRST" -> Optional.of(ArgAt.Specifier.FIRST);
            case "LAST" -> Optional.of(ArgAt.Specifier.LAST);
            case "ONE" -> Optional.of(ArgAt.Specifier.ONE);
            default -> Optional.empty();
        };
    }

    /**
     * 形态本身不成立时的拒绝。合法而没承载的形态不在这里——那是 {@link ArgGap}，因为归因与结局都不同。
     */
    private ArgRefusal refuseSelector(String subject, String declaration, String name, String selector) {
        return refuse(subject, declaration, ArgRefusalCode.SELECTOR_MALFORMED,
                "@" + name + " 的选择器 \"" + selector + "\" 形态不成立（"
                        + SelectorShapes.classOf(selector) + "）：空串、含空白、括号不闭合、量词不在末尾"
                        + "或字段描述符写进方法选择器，都无法在不猜测的前提下确定目标成员");
    }

    private static ArgRefusal refuse(
            String subject, String declaration, ArgRefusalCode code, String reason) {
        return new ArgRefusal(code, subject, declaration, reason);
    }

    /**
     * 一条缺口的构造点。<b>目标类只在唯一时给</b>：多目标时随便挑一个会让台账读成「只有这一条目标受影响」，
     * 而真实形状是「这条声明在每一个目标上都没承载」。
     *
     * <p>为什么必须带目标类：台账的 {@code owner} 一栏是按目标类算的（宿主 / 制品 / 平台）。此前这一列填的是
     * <b>Mixin 类自己</b>，于是每一条「我们没承载」都被记成 {@code owner=MOD}——读的人以为这是模组自己的类，
     * 而理由正文写的是我们没拿到成员清单。归因错一次，玩家就去找模组作者，作者会说不是他的问题。
     */
    /** {@code desc} 是否真的写了筛选条件：缺省 {@code @Desc("")} 与不写等价。 */
    private static boolean carriesDescriptor(AnnotationValues desc) {
        for (String name : desc.names()) {
            if (!"value".equals(name) || !desc.atom("value").orElse("").isBlank()) {
                return true;
            }
        }
        return false;
    }

    private static ArgGap gap(
            String subject, String declaration, String targetClass, ArgGapCode code, String reason) {
        return new ArgGap(code, subject, declaration, targetClass, reason);
    }

    /** 唯一目标类；多目标或没有目标时为空。 */
    /**
     * 裸名翻译：一处裸名可能对应宿主命名空间里的<b>多个</b>重载（同一个 mojmap 名下的不同重载在 intermediary 里
     * 叫不同的名字），所以展开要按翻出来的每一个名字各做一次。
     *
     * <p>翻译空集表示「这一处我不翻」——不是失败，继续用原文展开（与没有翻译入口时逐字相同）。
     */
    private static List<String> bareNamesFor(
            TargetNameTranslation translation,
            String mixinInternal,
            String targetClass,
            List<String> requested) {
        List<String> expanded = new ArrayList<>();
        for (String bare : requested) {
            java.util.Set<String> mapped = translation.translateBareName(mixinInternal, targetClass, bare);
            if (mapped.isEmpty()) {
                expanded.add(bare);
            } else {
                expanded.addAll(new java.util.TreeSet<>(mapped));
            }
        }
        return expanded;
    }

    /**
     * {@code @At(target=...)} 里的成员名同样要换到宿主命名空间：它指名的是<b>被调用</b>的那个成员，
     * 不翻就永远只匹配制品命名空间里的那串字面量，注入点一处都定位不到。
     *
     * <p>类名两种失败（不存在 / 我们没覆盖）在这里保持原文——它们的账已经在目标类那一段记过，
     * 这一处再记一次就是同一件事两条账。名字返回空同样表示「这一处我不翻」，继续用原文。
     */
    private static ArgAt translateAtTarget(
            ArgAt at, TargetNameTranslation translation, String mixinInternal) {
        Optional<MemberRef> target = at.target();
        if (target.isEmpty()) {
            return at;
        }
        MemberRef ref = target.get();
        Optional<String> owner = ref.owner().map(name -> switch (translation.translate(name)) {
            case TargetNameTranslation.Outcome.Translated mapped -> mapped.internalName();
            case TargetNameTranslation.Outcome.ModOwnClass own -> own.internalName();
            case TargetNameTranslation.Outcome.NotInVersion absent -> name;
            case TargetNameTranslation.Outcome.NotIndexed notIndexed -> name;
        });
        Optional<String> member = ref.name();
        if (owner.isPresent() && member.isPresent()) {
            member = Optional.of(translation
                    .translateMemberName(mixinInternal, owner.get(), member.get(), ref.descriptor())
                    .orElse(member.get()));
        }
        return new ArgAt(at.kind(),
                Optional.of(new MemberRef(owner, member, ref.descriptor())),
                at.ordinal(), at.shift(), at.specifier(), at.constant());
    }

    private static String soleTarget(AnnotationScan.Scan scan) {
        return scan.targets().size() == 1 ? scan.targets().get(0) : "";
    }

    private static ArgParseResult refuseUnreadableClass(RuntimeException malformed) {
        return new ArgParseResult.Rejected(List.of(new ArgRefusal(
                ArgRefusalCode.UNREADABLE_CLASS,
                "<unreadable>",
                "<class>",
                "class 字节码无法解析: " + malformed.getMessage())));
    }

    private static Optional<ArgKind> kindOf(String descriptor) {
        return switch (descriptor) {
            case MODIFY_ARG_DESCRIPTOR -> Optional.of(ArgKind.MODIFY_ARG);
            case MODIFY_ARGS_DESCRIPTOR -> Optional.of(ArgKind.MODIFY_ARGS);
            case MODIFY_VARIABLE_DESCRIPTOR -> Optional.of(ArgKind.MODIFY_VARIABLE);
            default -> Optional.empty();
        };
    }

    private static Set<String> allowedElements(ArgKind kind) {
        return switch (kind) {
            case MODIFY_ARG -> MODIFY_ARG_ELEMENTS;
            case MODIFY_ARGS -> COMMON_ELEMENTS;
            case MODIFY_VARIABLE -> MODIFY_VARIABLE_ELEMENTS;
        };
    }

    private static String annotationName(String descriptor) {
        String payload = descriptor.substring(1, descriptor.length() - 1);
        return payload.substring(payload.lastIndexOf('/') + 1);
    }

    private static String joinKinds(Set<AtKind> kinds) {
        return kinds.stream().map(Enum::name).sorted().reduce((left, right) -> left + "/" + right).orElse("");
    }

    private static Set<String> union(Set<String> left, Set<String> right) {
        TreeSet<String> merged = new TreeSet<>(left);
        merged.addAll(right);
        return Set.copyOf(merged);
    }

    private static List<ArgPlan> sortedPlans(List<ArgPlan> plans) {
        List<ArgPlan> sorted = new ArrayList<>(plans);
        sorted.sort(Comparator.comparing((ArgPlan plan) -> plan.kind().name())
                .thenComparing(ArgPlan::targetClass)
                .thenComparing(ArgPlan::targetMethod)
                .thenComparing(ArgPlan::targetDescriptor)
                .thenComparing(plan -> plan.handler().member())
                .thenComparing(plan -> plan.at().describe())
                .thenComparing(plan -> plan.slice().describe()));
        return List.copyOf(sorted);
    }

    private static List<ArgRefusal> sortedRefusals(List<ArgRefusal> refusals) {
        List<ArgRefusal> sorted = new ArrayList<>(refusals);
        sorted.sort(Comparator.comparing((ArgRefusal refusal) -> refusal.code().name())
                .thenComparing(ArgRefusal::declaration)
                .thenComparing(ArgRefusal::reason));
        return List.copyOf(sorted);
    }

    private static List<ArgGap> sortedGaps(List<ArgGap> gaps) {
        List<ArgGap> sorted = new ArrayList<>(gaps);
        sorted.sort(Comparator.comparing((ArgGap gap) -> gap.code().name())
                .thenComparing(ArgGap::declaration)
                .thenComparing(ArgGap::reason));
        return List.copyOf(sorted);
    }

    /** 区分"未声明"与"显式 0"：{@code null} 是未声明。 */
    private static java.util.OptionalInt optionalInt(Integer value) {
        return value == null ? java.util.OptionalInt.empty() : java.util.OptionalInt.of(value);
    }
}
