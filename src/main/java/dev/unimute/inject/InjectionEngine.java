package dev.unimute.inject;

import dev.unimute.inject.arg.ArgInjectionParser;
import dev.unimute.inject.arg.ArgParseResult;
import dev.unimute.inject.arg.ArgPlan;
import dev.unimute.inject.arg.ArgPoint;
import dev.unimute.inject.arg.ArgPointResolver;
import dev.unimute.inject.arg.ArgRefusal;
import dev.unimute.inject.arg.ArgResolveResult;
import dev.unimute.inject.injectAt.HandlerLookup;
import dev.unimute.inject.injectAt.HandlerMethod;
import dev.unimute.inject.injectAt.HandlerTable;
import dev.unimute.inject.injectAt.InjectTransform;
import dev.unimute.inject.injectAt.MergedHandlerLookup;
import dev.unimute.inject.injectAt.MixinMerge;
import dev.unimute.inject.injectAt.TransformRejection;
import dev.unimute.inject.injectAt.TransformResult;
import dev.unimute.inject.redirect.RedirectTransform;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 注入层的生产入口：吃一批 Mixin 类字节码与宿主类字节码，产出<b>变换后的宿主字节 + 逐条注入台账</b>，
 * 或者一份"哪一条为什么没落"的台账。宿主侧（{@code host/**}）只调用这一个方法。
 *
 * <p>台账是这条通道的交付物，不是日志：每一条注入声明都恰好对应一行 {@link LedgerEntry}，
 * 带 Mixin 类、注解、目标类与成员、注入点、slice 与最终状态。装配方据此决定"这个模组能不能加载"，
 * 不需要再读 class 文件推断我们做了什么。
 *
 * <p>三种状态，不合并：
 *
 * <ol>
 *   <li>{@link Status#APPLIED}：字节码里真的写进了这条注入，{@code site} 给出落点。</li>
 *   <li>{@link Status#LOCATED}：注入点在宿主里定位到了、可以核对，但本层还没有对应的字节码改写
 *       （当前是 {@code @ModifyArg}/{@code @ModifyArgs}/{@code @ModifyVariable}）。这不是"成功"：
 *       {@link Outcome#complete()} 会因它返回 false，装配方不许把它当已应用。</li>
 *   <li>{@link Status#REFUSED}：带码与理由的拒绝。解析期、定位期、改写期的拒绝都落这里。</li>
 * </ol>
 *
 * <p>落地粒度是<b>逐条计划</b>：同一个宿主类上能落的注入照常写进字节码，落不了的单独记 {@code REFUSED}，
 * 由 {@link Outcome#partiallyInjected()} 把"改了但没改全"的类显式列出来。整类中止只保留给"同类内注入
 * 互相依赖、顺序不明会写出错字节码"的场景；当前每条注入都是在自己指令位置插入独立调用，不构成依赖，
 * 所以一条不支持的注解不再废掉整个 Mixin 类。
 */
public final class InjectionEngine {

    private static final byte[] ARG_MARKER = "asm/mixin/injection/ModifyArg;".getBytes(StandardCharsets.UTF_8);
    private static final byte[] ARGS_MARKER = "asm/mixin/injection/ModifyArgs;".getBytes(StandardCharsets.UTF_8);
    private static final byte[] VARIABLE_MARKER =
            "asm/mixin/injection/ModifyVariable;".getBytes(StandardCharsets.UTF_8);

    private static final InjectionEngine SHARED = new InjectionEngine();

    private final ArgInjectionParser argParser = new ArgInjectionParser();
    private final ArgPointResolver argResolver = new ArgPointResolver();
    private final InjectionPlanParser injectParser = new InjectionPlanParser(
            List.of(new InjectParser(), new RedirectParser(), new OverwriteParser()),
            Set.of("Lorg/spongepowered/asm/mixin/injection/ModifyArg;",
                    "Lorg/spongepowered/asm/mixin/injection/ModifyArgs;",
                    "Lorg/spongepowered/asm/mixin/injection/ModifyVariable;"));

    private InjectionEngine() {}

    /** 一条注入声明的最终去向。 */
    public enum Status {
        APPLIED,
        LOCATED,
        REFUSED
    }

    /**
     * 台账的一行。
     *
     * @param mixinClass   声明这条注入的 Mixin 类（点分二进制名）
     * @param annotation   注解简单名，例如 {@code Inject}；解析期失败时尽量从拒绝理由里取
     * @param kind         计划种类；解析期就失败时为空串
     * @param targetClass  宿主目标类（点分二进制名）
     * @param targetMember 宿主目标成员 {@code name+descriptor}；未知时为空串
     * @param at           注入点描述；解析期失败时为空串
     * @param slice        搜索区间描述；没有 slice 时为空串
     * @param status       最终状态
     * @param code         失败码；成功时为空串
     * @param site         落点描述（{@code APPLIED} 与 {@code LOCATED} 才有）
     * @param detail       人可读的理由或说明
     */
    public record LedgerEntry(
            String mixinClass,
            String annotation,
            String kind,
            String targetClass,
            String targetMember,
            String at,
            String slice,
            Status status,
            String code,
            String site,
            String detail) {

        public LedgerEntry {
            Objects.requireNonNull(mixinClass, "ledger.mixinClass");
            Objects.requireNonNull(status, "ledger.status");
            annotation = plain(orEmpty(annotation));
            kind = orEmpty(kind);
            targetClass = orEmpty(targetClass);
            targetMember = orEmpty(targetMember);
            at = orEmpty(at);
            slice = orEmpty(slice);
            code = orEmpty(code);
            site = orEmpty(site);
            detail = orEmpty(detail);
        }

        /** 确定性文本，供装配方日志与测试断言。 */
        public String describe() {
            StringBuilder text = new StringBuilder(status.name())
                    .append(' ')
                    .append(mixinClass)
                    .append(' ')
                    .append(annotation)
                    .append(' ')
                    .append(targetClass.isEmpty() ? "-" : targetClass + "#" + targetMember);
            if (!at.isEmpty()) {
                text.append(" at=").append(at);
            }
            if (!slice.isEmpty()) {
                text.append(' ').append(slice);
            }
            if (!code.isEmpty()) {
                text.append(" code=").append(code);
            }
            if (!site.isEmpty()) {
                text.append(" site=").append(site);
            }
            return text.toString();
        }

        private static String orEmpty(String value) {
            return value == null ? "" : value;
        }

        private static String plain(String value) {
            return value.startsWith("@") ? value.substring(1) : value;
        }
    }

    /** 一个 Mixin 类：点分类名 + class 字节码。 */
    public record MixinSource(String className, byte[] bytes) {

        public MixinSource {
            Objects.requireNonNull(className, "mixinSource.className");
            Objects.requireNonNull(bytes, "mixinSource.bytes");
            if (className.isBlank()) {
                throw new IllegalArgumentException("mixinSource.className 不能为空白");
            }
            bytes = bytes.clone();
        }

        @Override
        public byte[] bytes() {
            return bytes.clone();
        }
    }

    /** 应用结果：变换后的宿主类字节（只含真正改过的类）与逐条台账。 */
    public record Outcome(Map<String, byte[]> transformedClasses, List<LedgerEntry> ledger) {

        public Outcome {
            Map<String, byte[]> copy = new LinkedHashMap<>();
            for (Map.Entry<String, byte[]> entry : transformedClasses.entrySet()) {
                copy.put(entry.getKey(), entry.getValue().clone());
            }
            transformedClasses = Map.copyOf(copy);
            ledger = List.copyOf(ledger);
        }

        @Override
        public Map<String, byte[]> transformedClasses() {
            Map<String, byte[]> copy = new LinkedHashMap<>();
            for (Map.Entry<String, byte[]> entry : transformedClasses.entrySet()) {
                copy.put(entry.getKey(), entry.getValue().clone());
            }
            return Map.copyOf(copy);
        }

        /** 台账里某种状态的条目。 */
        public List<LedgerEntry> of(Status status) {
            return ledger.stream().filter(entry -> entry.status() == status).toList();
        }

        /**
         * 部分落地的类：同一个宿主类既写进了注入（{@code APPLIED}）、又有落不下去的条目（{@code REFUSED}）。
         *
         * <p>装配方据此把"这个类改了但没改全"显式呈现出来——不是静默通过，也不是整类丢弃。
         */
        public Map<String, List<LedgerEntry>> partiallyInjected() {
            Map<String, List<LedgerEntry>> byClass = new TreeMap<>();
            for (LedgerEntry entry : ledger) {
                byClass.computeIfAbsent(entry.targetClass(), unused -> new ArrayList<>()).add(entry);
            }
            Map<String, List<LedgerEntry>> partial = new TreeMap<>();
            for (Map.Entry<String, List<LedgerEntry>> entry : byClass.entrySet()) {
                boolean applied = entry.getValue().stream().anyMatch(item -> item.status() == Status.APPLIED);
                boolean refused = entry.getValue().stream().anyMatch(item -> item.status() == Status.REFUSED);
                if (applied && refused) {
                    partial.put(entry.getKey(), List.copyOf(entry.getValue()));
                }
            }
            return Map.copyOf(partial);
        }

        /** 台账里既没有 {@link Status#LOCATED} 也没有 {@link Status#REFUSED}，才算把话说完。 */
        public boolean complete() {
            return of(Status.LOCATED).isEmpty() && of(Status.REFUSED).isEmpty();
        }
    }

    /**
     * 跑一遍注入：解析 → 定位 → 改写。
     *
     * @param mixins      参赛的 Mixin 类（点分类名 → 字节码）
     * @param hostClasses 宿主类字节码；键可以是内部名（{@code net/minecraft/client/Minecraft}）或点分名
     */
    public static Outcome apply(List<MixinSource> mixins, Map<String, byte[]> hostClasses) {
        return SHARED.run(mixins, hostClasses);
    }

    private Outcome run(List<MixinSource> mixins, Map<String, byte[]> hostClasses) {
        Map<String, byte[]> hosts = normalizeHosts(hostClasses);
        Map<String, byte[]> mixinBytes = mixinMap(mixins);
        HandlerTable handlers = HandlerTable.of(mixinBytes);
        HostMembers members = HostMembers.of(hosts);
        TargetMethodInventory inventory = inventoryOf(hosts, members);

        List<LedgerEntry> ledger = new ArrayList<>();
        Map<String, List<InjectionPlan>> injectPlansByClass = new TreeMap<>();
        Map<String, List<PlannedArg>> argPlansByClass = new TreeMap<>();

        for (MixinSource mixin : mixins) {
            parseMixin(mixin, inventory, ledger, injectPlansByClass, argPlansByClass);
        }
        relocate(injectPlansByClass, hosts, members, ledger);

        for (Map.Entry<String, List<PlannedArg>> entry : argPlansByClass.entrySet()) {
            for (PlannedArg planned : entry.getValue()) {
                ArgPlan plan = planned.plan();
                HostMembers.Lookup lookup = members.declaringClass(entry.getKey(), plan.targetSelector());
                if (lookup instanceof HostMembers.Lookup.Found found) {
                    ledger.add(resolveArgPlan(
                            new PlannedArg(retargetArg(plan, found.declaredBy()), planned.mixinClass()),
                            hosts.get(found.declaredBy())));
                } else if (lookup instanceof HostMembers.Lookup.Ambiguous ambiguous) {
                    ledger.add(new LedgerEntry(planned.mixinClass(), plan.annotation(), plan.kind().name(),
                            plan.targetClass(), plan.targetSelector(), plan.at().describe(), sliceOf(plan),
                            Status.REFUSED, "TARGET_MEMBER_AMBIGUOUS", "",
                            "成员 " + plan.targetSelector() + " 在不同父类型里有多份声明：" + ambiguous.declaredBy()));
                } else {
                    ledger.add(new LedgerEntry(planned.mixinClass(), plan.annotation(), plan.kind().name(),
                            plan.targetClass(), plan.targetSelector(), plan.at().describe(), sliceOf(plan),
                            Status.REFUSED, "TARGET_MEMBER_UNRESOLVED", "",
                            ((HostMembers.Lookup.Missing) lookup).detail()));
                }
            }
        }

        Map<String, byte[]> transformed = new TreeMap<>();
        for (Map.Entry<String, List<InjectionPlan>> entry : injectPlansByClass.entrySet()) {
            ClassTransform outcome =
                    transformClass(entry.getKey(), entry.getValue(), hosts.get(entry.getKey()), handlers, mixinBytes);
            ledger.addAll(outcome.ledger());
            if (outcome.bytes() != null) {
                transformed.put(entry.getKey(), outcome.bytes());
            }
        }

        List<LedgerEntry> sorted = new ArrayList<>(ledger);
        sorted.sort(Comparator.comparing(LedgerEntry::mixinClass)
                .thenComparing(LedgerEntry::targetClass)
                .thenComparing(LedgerEntry::targetMember)
                .thenComparing(LedgerEntry::annotation)
                .thenComparing(LedgerEntry::code));
        return new Outcome(transformed, sorted);
    }

    private void parseMixin(
            MixinSource mixin,
            TargetMethodInventory inventory,
            List<LedgerEntry> ledger,
            Map<String, List<InjectionPlan>> injectPlansByClass,
            Map<String, List<PlannedArg>> argPlansByClass) {
        byte[] bytes = mixin.bytes();
        String mixinClass = mixin.className().replace('/', '.');

        if (containsArgAnnotation(bytes)) {
            ArgParseResult parsed = argParser.parse(bytes);
            if (parsed instanceof ArgParseResult.Rejected rejected) {
                for (ArgRefusal refusal : rejected.refusals()) {
                    ledger.add(parseRefusal(mixinClass, refusal.declaration(), refusal.code().name(),
                            refusal.reason()));
                }
            } else if (parsed instanceof ArgParseResult.Accepted accepted) {
                for (ArgPlan plan : accepted.plans()) {
                    argPlansByClass
                            .computeIfAbsent(plan.targetClass().replace('.', '/'), unused -> new ArrayList<>())
                            .add(new PlannedArg(plan, mixinClass));
                }
            }
        }

        InjectionPlanResult parsed = injectParser.parse(bytes, inventory);
        if (parsed instanceof InjectionPlanResult.Rejected rejected) {
            for (InjectionRejection rejection : rejected.rejections()) {
                ledger.add(parseRefusal(mixinClass, rejection.declaration(), rejection.code().name(),
                        rejection.reason()));
            }
            return;
        }
        for (InjectionPlan plan : ((InjectionPlanResult.Accepted) parsed).plans()) {
            injectPlansByClass
                    .computeIfAbsent(plan.targetClass().replace('.', '/'), unused -> new ArrayList<>())
                    .add(plan);
        }
    }

    /**
     * 把每条计划按"成员的真实声明者"重新归位。
     *
     * <p>渲染组 156 条里有 7 条目标声明在父类或接口上（例如 {@code method_8314} 在
     * {@code BlockAndTintGetter}）；拿请求里的类名去定位字节码必然找不到声明，
     * 会把合法注入误判成"目标不存在"。归位失败（缺链条目 / 多候选）都给带码的拒绝，不挑一个用。
     */
    private void relocate(
            Map<String, List<InjectionPlan>> injectPlansByClass,
            Map<String, byte[]> hosts,
            HostMembers members,
            List<LedgerEntry> ledger) {
        Map<String, List<InjectionPlan>> relocated = new TreeMap<>();
        for (Map.Entry<String, List<InjectionPlan>> entry : injectPlansByClass.entrySet()) {
            for (InjectionPlan plan : entry.getValue()) {
                HostMembers.Lookup lookup = members.declaringClass(entry.getKey(), plan.targetSelector());
                if (lookup instanceof HostMembers.Lookup.Found found) {
                    relocated.computeIfAbsent(found.declaredBy(), unused -> new ArrayList<>())
                            .add(retarget(plan, found.declaredBy()));
                } else if (lookup instanceof HostMembers.Lookup.Ambiguous ambiguous) {
                    ledger.add(refused(plan, "TARGET_MEMBER_AMBIGUOUS",
                            "成员 " + plan.targetSelector() + " 在不同父类型里有多份声明：" + ambiguous.declaredBy()
                                    + "；多候选必须由上游给出唯一声明者，本层不挑一个用"));
                } else {
                    ledger.add(refused(plan, "TARGET_MEMBER_UNRESOLVED",
                            ((HostMembers.Lookup.Missing) lookup).detail()));
                }
            }
        }
        injectPlansByClass.clear();
        injectPlansByClass.putAll(relocated);
    }

    /** 实参族计划换到声明者身上：只换目标类，实参序号 / 槽位 / slice 原样保留。 */
    private static ArgPlan retargetArg(ArgPlan plan, String declaringInternal) {
        return new ArgPlan(plan.kind(), declaringInternal.replace('/', '.'), plan.targetMethod(),
                plan.targetDescriptor(), plan.at(), plan.slice(), plan.argumentIndex(), plan.variableIndex(),
                plan.variableOrdinal(), plan.variableNames(), plan.argsOnly(), plan.handler(), plan.mixinClass(),
                plan.annotation(), plan.sliceWritten());
    }

    /** 同一份计划换到声明者身上：目标类改成声明者，成员与注入点原样保留。 */
    private static InjectionPlan retarget(InjectionPlan plan, String declaringInternal) {
        return new InjectionPlan(plan.targetClass().equals(declaringInternal.replace('/', '.')) ? plan.targetClass()
                : declaringInternal.replace('/', '.'), plan.targetMethod(), plan.targetDescriptor(), plan.kind(),
                plan.handler(), plan.at(), plan.slice(), plan.sourceRef(), plan.cancellable(), plan.selector(),
                Optional.of(declaringInternal));
    }

    /**
     * 逐条应用同一个宿主类上的计划：能落的写进字节码，落不了的单独记拒绝。
     *
     * <p>整类中止只保留给"同类内注入互相依赖"这一种场景；当前没有这类依赖——每条注入都是在自己的
     * 指令位置插入一条调用，彼此不共享栈上形状，所以按确定顺序逐条应用即可。一条计划失败不再连累同类
     * 其它计划：这是"能局部退化就不整件丢"的口径，也是真实模组里一条不支持的注解不该废掉整个 Mixin 类的原因。
     * 一条都没落成的类不返回字节码（没有注入的类是原类，写出去只会假装改过）。
     */
    private ClassTransform transformClass(
            String hostInternal,
            List<InjectionPlan> plans,
            byte[] host,
            HandlerTable handlers,
            Map<String, byte[]> mixinBytes) {
        List<LedgerEntry> ledger = new ArrayList<>();
        if (host == null) {
            for (InjectionPlan plan : plans) {
                ledger.add(refused(plan, "TARGET_CLASS_ABSENT", "宿主字节码里没有 " + hostInternal));
            }
            return new ClassTransform(null, ledger);
        }
        List<InjectionPlan> ordered = new ArrayList<>(plans);
        ordered.sort(Comparator.comparing((InjectionPlan plan) -> plan.kind().name())
                .thenComparing(InjectionPlan::targetSelector)
                .thenComparing(InjectionPlan::handler)
                .thenComparing(plan -> plan.at().map(InjectionPoint::describe).orElse("")));

        byte[] current = host;
        int appliedPlans = 0;
        Map<String, HandlerMethod> mergedHandlers = new TreeMap<>();
        Map<InjectionPlan, String[]> mergeFailures = new LinkedHashMap<>();
        Map<String, List<InjectionPlan>> byMixin = new TreeMap<>();
        for (InjectionPlan plan : ordered) {
            byMixin.computeIfAbsent(plan.sourceRef().mixinClass(), unused -> new ArrayList<>()).add(plan);
        }
        for (Map.Entry<String, List<InjectionPlan>> entry : byMixin.entrySet()) {
            List<InjectionPlan> mergeable = new ArrayList<>();
            for (InjectionPlan plan : entry.getValue()) {
                if (plan.kind() == InjectionKind.OVERWRITE) {
                    continue;
                }
                if (handlers.find(entry.getKey(), plan.handler()).isPresent()) {
                    mergeable.add(plan);
                }
            }
            if (mergeable.isEmpty()) {
                continue;
            }
            byte[] mixin = mixinBytes.get(entry.getKey());
            if (mixin == null) {
                for (InjectionPlan plan : mergeable) {
                    mergeFailures.put(plan, new String[] {"HANDLER_OWNER_UNAVAILABLE",
                            "处理器表里没有 Mixin 类 " + entry.getKey() + " 的字节码，实例处理器无法合入宿主"});
                }
                continue;
            }
            MixinMerge.Result merged = MixinMerge.merge(current, hostInternal, mixin, mergeable, mixinBytes);
            if (merged instanceof MixinMerge.Applied applied) {
                current = applied.hostBytes();
                mergedHandlers.putAll(applied.handlers());
            } else {
                MixinMerge.Refused refused = (MixinMerge.Refused) merged;
                for (InjectionPlan plan : mergeable) {
                    mergeFailures.put(plan, new String[] {refused.code().name(), refused.reason()});
                }
            }
        }
        HandlerLookup lookup = mergedHandlers.isEmpty()
                ? handlers
                : new MergedHandlerLookup(handlers, mergedHandlers);
        for (InjectionPlan plan : ordered) {
            String[] mergeFailure = mergeFailures.get(plan);
            if (mergeFailure != null) {
                ledger.add(refused(plan, mergeFailure[0], mergeFailure[1]));
                continue;
            }
            if (plan.kind() == InjectionKind.OVERWRITE) {
                ledger.add(refused(plan, "OVERWRITE_TRANSFORM_UNIMPLEMENTED",
                        "@Overwrite 要整体替换方法体并把原方法留成可调用形态，本层还没实现；不假装已应用"));
                continue;
            }
            TransformResult result = plan.kind() == InjectionKind.REDIRECT
                    ? RedirectTransform.apply(current, List.of(plan), lookup)
                    : InjectTransform.apply(current, List.of(plan), lookup);
            ledger.addAll(ledgerFor(List.of(plan), result,
                    plan.kind() == InjectionKind.REDIRECT ? "RedirectTransform" : "InjectTransform"));
            if (result instanceof TransformResult.Transformed transformed) {
                current = transformed.bytes();
                appliedPlans++;
            }
        }
        if (appliedPlans == 0) {
            return new ClassTransform(null, ledger);
        }
        return new ClassTransform(current, ledger);
    }

    private List<LedgerEntry> ledgerFor(List<InjectionPlan> plans, TransformResult result, String phase) {
        List<LedgerEntry> out = new ArrayList<>();
        if (result instanceof TransformResult.Transformed transformed) {
            for (InjectionPlan plan : plans) {
                String site = transformed.sites().stream()
                        .filter(found -> found.member().equals(plan.targetSelector()))
                        .map(site1 -> site1.describe())
                        .reduce((left, right) -> left + " + " + right)
                        .orElse("");
                out.add(new LedgerEntry(plan.sourceRef().mixinClass(), plan.sourceRef().annotation(),
                        plan.kind().name(), plan.targetClass(), plan.targetSelector(),
                        plan.at().map(InjectionPoint::describe).orElse(""),
                        plan.slice().map(dev.unimute.inject.arg.Slice::describe).orElse(""),
                        Status.APPLIED, "", site, phase + " 写入 " + landingOf(plan)));
            }
            return out;
        }
        TransformResult.Rejected rejected = (TransformResult.Rejected) result;
        for (InjectionPlan plan : plans) {
            TransformRejection match = rejected.rejections().stream()
                    .filter(rejection -> rejection.member().equals(plan.targetSelector()))
                    .filter(rejection -> rejection.handler().equals(plan.handler()))
                    .findFirst()
                    .orElse(null);
            if (match == null) {
                TransformRejection first = rejected.rejections().get(0);
                out.add(refused(plan, first.code().name(),
                        "改写期拒绝了这条计划（明细未带 member+handler）：" + first.reason()));
            } else {
                out.add(new LedgerEntry(plan.sourceRef().mixinClass(), plan.sourceRef().annotation(),
                        plan.kind().name(), plan.targetClass(), plan.targetSelector(),
                        plan.at().map(InjectionPoint::describe).orElse(""),
                        plan.slice().map(dev.unimute.inject.arg.Slice::describe).orElse(""),
                        Status.REFUSED, match.code().name(), "", match.reason()));
            }
        }
        return out;
    }

    private LedgerEntry resolveArgPlan(PlannedArg planned, byte[] host) {
        ArgPlan plan = planned.plan();
        String at = plan.at().describe();
        String slice = sliceOf(plan);
        if (host == null) {
            return new LedgerEntry(planned.mixinClass(), plan.annotation(), plan.kind().name(), plan.targetClass(),
                    plan.targetSelector(), at, slice, Status.REFUSED, "TARGET_CLASS_ABSENT", "",
                    "宿主字节码里没有 " + plan.targetClass());
        }
        ArgResolveResult resolved = argResolver.resolve(plan, host);
        if (resolved instanceof ArgResolveResult.Refused refused) {
            ArgRefusal first = refused.refusals().get(0);
            return new LedgerEntry(planned.mixinClass(), plan.annotation(), plan.kind().name(), plan.targetClass(),
                    plan.targetSelector(), at, slice, Status.REFUSED, first.code().name(), "", first.reason());
        }
        List<ArgPoint> points = ((ArgResolveResult.Resolved) resolved).points();
        String site = points.isEmpty() ? "" : points.get(0).describe();
        return new LedgerEntry(planned.mixinClass(), plan.annotation(), plan.kind().name(), plan.targetClass(),
                plan.targetSelector(), at, slice, Status.LOCATED, "ARG_TRANSFORM_UNIMPLEMENTED", site,
                "@" + plan.annotation() + " 的注入点已定位，但本层还没有对应的字节码改写；不许当成已应用");
    }

    private LedgerEntry parseRefusal(String mixinClass, String declaration, String code, String reason) {
        return new LedgerEntry(mixinClass, annotationOf(reason), "", "", "", "", "",
                Status.REFUSED, code, "", clauseTag(code) + " " + declaration + ": " + reason);
    }

    /**
     * 一条计划为什么没落地，带上它归哪一条契约条款。
     *
     * <p>台账里的拒绝必须是可核对的：条款码（这一条违反/命中了哪条规矩）+ 证据形态（我们看到了什么）
     * + 探过哪些类型与成员（哪一段继承链、哪个方法的哪些指令与实参）。只给一句"不支持"，读的人无法判断
     * 是我们没做到还是模组写错了，也没法复核。
     */
    /**
     * 落点描述：解析到的宿主类#成员 + 声明者，再带上制品里写的那份选择器。
     *
     * <p>两件事必须分开显示——制品选择器（例如 {@code b()V}）与解析后的成员名（例如
     * {@code class_437#method_25426()V}）在重映射下会完全不同，只写一个字符串会让人以为落点是按字面量命中的。
     */
    static String landingOf(InjectionPlan plan) {
        String owner = plan.declaredBy().map(name -> name.replace('/', '.')).orElse(plan.targetClass());
        String declarer = plan.declaredBy().map(name -> name.replace('/', '.')).orElse("未解析");
        return owner + "#" + plan.targetSelector() + "（声明者 " + declarer + "，制品选择器 " + plan.selector() + "）";
    }

    private LedgerEntry refused(InjectionPlan plan, String code, String detail) {
        return new LedgerEntry(plan.sourceRef().mixinClass(), plan.sourceRef().annotation(), plan.kind().name(),
                plan.targetClass(), plan.targetSelector(), plan.at().map(InjectionPoint::describe).orElse(""),
                plan.slice().map(dev.unimute.inject.arg.Slice::describe).orElse(""),
                Status.REFUSED, code, "", clauseTag(code) + " " + detail);
    }

    /**
     * 拒绝码归属的契约条款：目标/成员找不到的证据归 CLS-005，其余能力与形态缺口归 CLS-004（不确定时默认拒绝）。
     */
    /**
     * 台账里的 slice 一栏：只在注解真的写了 slice 时才写描述。
     *
     * <p>"没写 slice"与"写了但读不懂"必须分开：前者是全方法，后者是拒绝。把前者的默认区间
     * （HEAD..TAIL）印成 slice，读者会以为模组限定了范围而我们求值成功——那是最容易误伤的那种谎。
     */
    static String sliceOf(ArgPlan plan) {
        return plan.sliceWritten() ? plan.slice().describe() : "";
    }

    static String clauseTag(String code) {
        boolean targetMissing = code.contains("TARGET_") || code.contains("SHADOW_MEMBER_ABSENT");
        return targetMissing ? "[CLS-005]" : "[CLS-004]";
    }

    private static Map<String, byte[]> normalizeHosts(Map<String, byte[]> hostClasses) {
        Map<String, byte[]> normalized = new TreeMap<>();
        for (Map.Entry<String, byte[]> entry : hostClasses.entrySet()) {
            String key = entry.getKey();
            if (key.endsWith(".class")) {
                key = key.substring(0, key.length() - 6);
            }
            normalized.put(key.replace('.', '/'), entry.getValue());
        }
        return normalized;
    }

    private static Map<String, byte[]> mixinMap(List<MixinSource> mixins) {
        Map<String, byte[]> byClass = new TreeMap<>();
        for (MixinSource mixin : mixins) {
            byClass.put(mixin.className().replace('/', '.'), mixin.bytes());
        }
        return byClass;
    }

    private static TargetMethodInventory inventoryOf(Map<String, byte[]> hosts, HostMembers members) {
        Map<String, Set<String>> declarations = new TreeMap<>();
        for (Map.Entry<String, byte[]> entry : hosts.entrySet()) {
            if (!isClassFile(entry.getValue())) {
                continue;
            }
            declarations.put(entry.getKey(), members.visibleMembers(entry.getKey()));
        }
        return TargetMethodInventory.of(declarations);
    }

    /** 只按 class 文件魔数筛一遍：不是 class 的字节不参与清单，交给变换/定位阶段给带码的拒绝。 */
    private static boolean isClassFile(byte[] bytes) {
        return bytes.length >= 4
                && (bytes[0] & 0xFF) == 0xCA
                && (bytes[1] & 0xFF) == 0xFE
                && (bytes[2] & 0xFF) == 0xBA
                && (bytes[3] & 0xFF) == 0xBE;
    }

    private static boolean containsArgAnnotation(byte[] bytes) {
        return contains(bytes, ARG_MARKER) || contains(bytes, ARGS_MARKER) || contains(bytes, VARIABLE_MARKER);
    }

    private static boolean contains(byte[] haystack, byte[] needle) {
        outer:
        for (int i = 0; i + needle.length <= haystack.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    /** 拒绝理由以 "@Inject ..." 开头时取出注解名；取不到就留空，不猜。 */
    private static String annotationOf(String reason) {
        int at = reason.indexOf('@');
        if (at < 0) {
            return "";
        }
        String rest = reason.substring(at + 1);
        int cut = rest.indexOf(' ');
        String name = cut < 0 ? rest : rest.substring(0, cut);
        return name.matches("[A-Za-z][A-Za-z0-9]*") ? name : "";
    }

    private record PlannedArg(ArgPlan plan, String mixinClass) {}

    private record ClassTransform(byte[] bytes, List<LedgerEntry> ledger) {}
}
