package dev.unimute.inject;

import dev.unimute.inject.arg.ArgInjectionParser;
import dev.unimute.inject.arg.ArgParseResult;
import dev.unimute.inject.arg.ArgPlan;
import dev.unimute.inject.arg.ArgPoint;
import dev.unimute.inject.arg.ArgPointResolver;
import dev.unimute.inject.arg.ArgRefusal;
import dev.unimute.inject.arg.ArgResolveResult;
import dev.unimute.inject.injectAt.HandlerTable;
import dev.unimute.inject.injectAt.InjectTransform;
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
 * <p>整类纪律不变：同一个宿主类上只要有一条计划落不下去，这个类的字节码一个也不会返回，
 * 其余计划在台账里记 {@code CLASS_TRANSFORM_ABORTED}——不会出现"改了一半的类"。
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
        HandlerTable handlers = HandlerTable.of(mixinMap(mixins));
        TargetMethodInventory inventory = inventoryOf(hosts);

        List<LedgerEntry> ledger = new ArrayList<>();
        Map<String, List<InjectionPlan>> injectPlansByClass = new TreeMap<>();
        Map<String, List<PlannedArg>> argPlansByClass = new TreeMap<>();

        for (MixinSource mixin : mixins) {
            parseMixin(mixin, inventory, ledger, injectPlansByClass, argPlansByClass);
        }

        for (Map.Entry<String, List<PlannedArg>> entry : argPlansByClass.entrySet()) {
            for (PlannedArg planned : entry.getValue()) {
                ledger.add(resolveArgPlan(planned, hosts.get(entry.getKey())));
            }
        }

        Map<String, byte[]> transformed = new TreeMap<>();
        for (Map.Entry<String, List<InjectionPlan>> entry : injectPlansByClass.entrySet()) {
            ClassTransform outcome = transformClass(entry.getKey(), entry.getValue(), hosts.get(entry.getKey()), handlers);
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

    private ClassTransform transformClass(
            String hostInternal, List<InjectionPlan> plans, byte[] host, HandlerTable handlers) {
        List<LedgerEntry> ledger = new ArrayList<>();
        if (host == null) {
            for (InjectionPlan plan : plans) {
                ledger.add(refused(plan, "TARGET_CLASS_ABSENT", "宿主字节码里没有 " + hostInternal));
            }
            return new ClassTransform(null, ledger);
        }

        List<InjectionPlan> injects = plans.stream().filter(plan -> plan.kind() == InjectionKind.INJECT).toList();
        List<InjectionPlan> redirects = plans.stream().filter(plan -> plan.kind() == InjectionKind.REDIRECT).toList();
        for (InjectionPlan plan : plans) {
            if (plan.kind() == InjectionKind.OVERWRITE) {
                ledger.add(refused(plan, "OVERWRITE_TRANSFORM_UNIMPLEMENTED",
                        "@Overwrite 要整体替换方法体并把原方法留成可调用形态，本层还没实现；不假装已应用"));
            }
        }

        byte[] current = host;
        boolean failed = !ledger.isEmpty();
        if (!injects.isEmpty()) {
            TransformResult result = InjectTransform.apply(current, injects, handlers);
            ledger.addAll(ledgerFor(injects, result, "InjectTransform"));
            if (result instanceof TransformResult.Transformed transformed) {
                current = transformed.bytes();
            } else {
                failed = true;
            }
        }
        if (!redirects.isEmpty()) {
            TransformResult result = RedirectTransform.apply(current, redirects, handlers);
            ledger.addAll(ledgerFor(redirects, result, "RedirectTransform"));
            if (result instanceof TransformResult.Transformed transformed) {
                current = transformed.bytes();
            } else {
                failed = true;
            }
        }

        if (!failed) {
            return new ClassTransform(current, ledger);
        }
        List<LedgerEntry> aborted = new ArrayList<>();
        for (LedgerEntry entry : ledger) {
            if (entry.status() == Status.APPLIED) {
                aborted.add(new LedgerEntry(entry.mixinClass(), entry.annotation(), entry.kind(), entry.targetClass(),
                        entry.targetMember(), entry.at(), entry.slice(), Status.REFUSED,
                        "CLASS_TRANSFORM_ABORTED",
                        "", "同类的另一条计划被拒绝，整类字节码不写出（与 CLS-006 同一口径）"));
            } else {
                aborted.add(entry);
            }
        }
        return new ClassTransform(null, aborted);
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
                        plan.at().map(InjectionPoint::describe).orElse(""), "",
                        Status.APPLIED, "", site, phase + " 写入 " + plan.targetSelector()));
            }
            return out;
        }
        TransformResult.Rejected rejected = (TransformResult.Rejected) result;
        for (InjectionPlan plan : plans) {
            TransformRejection match = rejected.rejections().stream()
                    .filter(rejection -> rejection.member().equals(plan.targetSelector()))
                    .findFirst()
                    .orElse(null);
            if (match == null) {
                out.add(refused(plan, "CLASS_TRANSFORM_ABORTED",
                        "同类里另一条计划在改写期被拒绝，这条计划没有写进字节码"));
            } else {
                out.add(new LedgerEntry(plan.sourceRef().mixinClass(), plan.sourceRef().annotation(),
                        plan.kind().name(), plan.targetClass(), plan.targetSelector(),
                        plan.at().map(InjectionPoint::describe).orElse(""), "",
                        Status.REFUSED, match.code().name(), "", match.reason()));
            }
        }
        return out;
    }

    private LedgerEntry resolveArgPlan(PlannedArg planned, byte[] host) {
        ArgPlan plan = planned.plan();
        String at = plan.at().describe();
        String slice = plan.slice().describe();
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
                Status.REFUSED, code, "", declaration + ": " + reason);
    }

    private LedgerEntry refused(InjectionPlan plan, String code, String detail) {
        return new LedgerEntry(plan.sourceRef().mixinClass(), plan.sourceRef().annotation(), plan.kind().name(),
                plan.targetClass(), plan.targetSelector(), plan.at().map(InjectionPoint::describe).orElse(""), "",
                Status.REFUSED, code, "", detail);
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

    private static TargetMethodInventory inventoryOf(Map<String, byte[]> hosts) {
        Map<String, Set<String>> declarations = new TreeMap<>();
        for (Map.Entry<String, byte[]> entry : hosts.entrySet()) {
            if (!isClassFile(entry.getValue())) {
                continue;
            }
            Set<String> methods = new TreeSet<>();
            new ClassReader(entry.getValue()).accept(new ClassVisitor(Opcodes.ASM9) {
                @Override
                public MethodVisitor visitMethod(
                        int access, String name, String descriptor, String signature, String[] exceptions) {
                    methods.add(name + descriptor);
                    return null;
                }
            }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            declarations.put(entry.getKey(), methods);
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
        if (reason == null) {
            return "";
        }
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
