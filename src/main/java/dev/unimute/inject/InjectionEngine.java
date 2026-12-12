package dev.unimute.inject;

import dev.unimute.inject.arg.ArgGap;
import dev.unimute.inject.arg.ArgGapCode;
import dev.unimute.inject.arg.ArgInjectionParser;
import dev.unimute.inject.arg.ArgKind;
import dev.unimute.inject.arg.ArgParseResult;
import dev.unimute.inject.arg.ArgPlan;
import dev.unimute.inject.arg.ArgPoint;
import dev.unimute.inject.arg.ArgPointResolver;
import dev.unimute.inject.arg.ArgRefusal;
import dev.unimute.inject.arg.ArgRefusalCode;
import dev.unimute.inject.arg.ArgResolveResult;
import dev.unimute.inject.injectAt.HandlerLookup;
import dev.unimute.inject.injectAt.HandlerMethod;
import dev.unimute.inject.injectAt.HandlerTable;
import dev.unimute.inject.injectAt.InjectTransform;
import dev.unimute.inject.injectAt.MergedHandlerLookup;
import dev.unimute.inject.injectAt.MixinMerge;
import dev.unimute.inject.injectAt.OutputBytecodeVerifier;
import dev.unimute.inject.injectAt.TransformRejection;
import dev.unimute.inject.injectAt.TransformRejectionCode;
import dev.unimute.inject.injectAt.TransformResult;
import dev.unimute.inject.arg.ArgTransform;
import dev.unimute.inject.constant.ConstantTransform;
import dev.unimute.inject.gen.GeneratedMemberTransform;
import dev.unimute.inject.overwrite.OverwriteTransform;
import dev.unimute.inject.redirect.RedirectTransform;
import dev.unimute.failure.Refusals;
import dev.unimute.preflight.host.HostSrgMappings;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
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

    private static final String PSEUDO_DESCRIPTOR = "Lorg/spongepowered/asm/mixin/Pseudo;";

    private static final byte[] ARG_MARKER = "asm/mixin/injection/ModifyArg;".getBytes(StandardCharsets.UTF_8);
    private static final byte[] ARGS_MARKER = "asm/mixin/injection/ModifyArgs;".getBytes(StandardCharsets.UTF_8);
    private static final byte[] VARIABLE_MARKER =
            "asm/mixin/injection/ModifyVariable;".getBytes(StandardCharsets.UTF_8);

    /**
     * 上游 {@code MixinConfig#defaultRequireValue} 的缺省值：0 = 没有计数要求。
     *
     * <p>便捷入口用它，语义是「调用方没有再从配置里读到别的」。{@code --strict} 由此传 1。
     */
    private static final int DEFAULT_REQUIRE = 0;

    private static final InjectionEngine SHARED = new InjectionEngine();

    private final ArgInjectionParser argParser = new ArgInjectionParser();
    private final ArgPointResolver argResolver = new ArgPointResolver();
    private final InjectionPlanParser injectParser = new InjectionPlanParser(
            List.of(new InjectParser(), new RedirectParser(), new OverwriteParser(),
                    new AccessorParser(), new InvokerParser(), new ModifyConstantParser()),
            Set.of("Lorg/spongepowered/asm/mixin/injection/ModifyArg;",
                    "Lorg/spongepowered/asm/mixin/injection/ModifyArgs;",
                    "Lorg/spongepowered/asm/mixin/injection/ModifyVariable;"));

    private InjectionEngine() {}

    /** 一条注入声明的最终去向。 */
    public enum Status {
        APPLIED,
        LOCATED,
        REFUSED,
        /**
         * 有意跳过，不是缺陷：目标由平台（JDK）提供，或 Mixin 用 {@code @Pseudo} 声明目标可以不存在，
         * 或上游宽容下的<b>零匹配</b>（{@code require} 未声明时上游缺省 0，见 {@link #apply(List, Targets, int)}）。
         * 跳过必须落在台账上，不许静默消失。
         */
        SKIPPED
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
            String detail,
            String owner) {

        /** 兼容旧调用点：owner 默认空串，由 {@link Outcome} 收尾时按目标类归属补上。 */
        public LedgerEntry(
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
            this(mixinClass, annotation, kind, targetClass, targetMember, at, slice, status, code, site, detail, "");
        }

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
            owner = orEmpty(owner);
        }

        /**
         * 这条目标类由谁提供：{@code HOST}（宿主/MC 类）、{@code MOD}（参评集制品自己的类）、
         * {@code PLATFORM}（JDK 等平台类）、{@code ABSENT}（谁都没有）。
         *
         * <p>装配方据此决定用哪个类加载器定义这份改写后的字节：宿主类走宿主加载器，模组自有类走模组加载器。
         */
        public LedgerEntry withStatus(Status newStatus, String newCode, String newDetail) {
            return new LedgerEntry(mixinClass, annotation, kind, targetClass, targetMember, at, slice, newStatus,
                    newCode, site, tagged(newCode, newDetail), owner);
        }

        public LedgerEntry withOwner(String value) {
            return new LedgerEntry(mixinClass, annotation, kind, targetClass, targetMember, at, slice, status,
                    code, site, detail, value);
        }

        /** 确定性文本，供装配方日志与测试断言。 */
        public String describe() {
            StringBuilder text = new StringBuilder(status.name())
                    .append(' ')
                    .append(mixinClass)
                    .append(' ')
                    .append(annotation)
                    .append(' ');
            // 只有解析期就停下的条目没有目标成员；写「类#」会让人以为成员名丢了，所以省掉那个井号。
            if (targetClass.isEmpty()) {
                text.append('-');
            } else if (targetMember.isEmpty()) {
                text.append(targetClass);
            } else {
                text.append(targetClass).append('#').append(targetMember);
            }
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
            if (!owner.isEmpty()) {
                text.append(" owner=").append(owner);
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

    /**
     * 一个 Mixin 类：点分类名 + class 字节码 + <b>本配置的下界</b>。
     *
     * <p>{@code defaultRequire} 是这份 mixin 配置的 {@code defaultRequire}：语义是「<b>本配置内没有自己写
     * {@code require} 的注入点，至少要被匹配到几处</b>」。注解上写了自己的 {@code require} 时以注解为准。
     *
     * <p><b>为什么是字段而不是 {@code Map<String, Integer>} 参数。</b>Map 查不到 key 的默认行为是「当 0 用」，
     * 而 0 的含义是「这一条配置不要求任何注入点」——一个拼错的类名、一次键不一致，就把「我们不知道」
     * 静默降级成「不要求」，玩家少的功能一个字都不会出现在日志里。字段没有「缺席」这个值：
     * 构造时必须填，填错就编译不过。
     *
     * <p>没有逐类下界的老调用点用两参构造，等价于填 0（上游缺省就是 0），与
     * {@code apply(List, Targets)} 语义一致。
     */
    public record MixinSource(String className, byte[] bytes, int defaultRequire, boolean boundDeclared) {

        /**
         * <b>下界缺失与下界为 0 是两个事实</b>：前者是我们的接线错（某份配置忘了填），后者是上游语义
         * （这条配置不要求任何注入点）。把前者当后者，就是静默少做——而这正是我们刚花两笔挖出来的那处缺陷的形态。
         *
         * <p>所以「有没有显式给出」本身记成一个事实（{@link #boundDeclared()}），由
         * {@link #applyPerSource(List, Targets)} 逐个核对：缺了就抛，说清是哪一份 source、缺什么。
         * 两参构造保留给旧入口与测试，但它造出来的 source 进不了逐份入口。
         */
        public MixinSource {
            Objects.requireNonNull(className, "mixinSource.className");
            Objects.requireNonNull(bytes, "mixinSource.bytes");
            if (className.isBlank()) {
                throw new IllegalArgumentException("mixinSource.className 不能为空白");
            }
            if (defaultRequire < 0) {
                throw new IllegalArgumentException(
                        "mixinSource.defaultRequire 不能为负（负数表示「用默认值」，应在上游解析时就折成实际值）："
                                + defaultRequire);
            }
            bytes = bytes.clone();
        }

        /** 显式给出下界：进逐份入口的唯一合法形态。 */
        public MixinSource(String className, byte[] bytes, int defaultRequire) {
            this(className, bytes, defaultRequire, true);
        }

        /** 兼容入口：不带逐类下界时按 0 处理（与 {@code apply(List, Targets)} 同一语义），不满足逐份入口的要求。 */
        public MixinSource(String className, byte[] bytes) {
            this(className, bytes, 0, false);
        }

        /** 显式给出的下界；没给出就是空——调用方必须自己决定「缺失」怎么办，不许当 0 用。 */
        public java.util.OptionalInt declaredDefaultRequire() {
            return boundDeclared ? java.util.OptionalInt.of(defaultRequire) : java.util.OptionalInt.empty();
        }

        @Override
        public byte[] bytes() {
            return bytes.clone();
        }
    }

    /**
     * 应用结果：变换后的宿主类字节（只含真正改过的类）与逐条台账。
     *
     * @param landing 落点裁定的发现面（要问玩家什么、谁与谁双持、哪儿比不出来）。装配层拿它决定
     *                「先问再重建」还是「照常落地」——引擎不认识模组也不弹窗，所以这个事实必须交出去
     */
    public record Outcome(
            Map<String, byte[]> transformedClasses,
            List<LedgerEntry> ledger,
            LandingArbitration.Analysis landing) {

        public Outcome {
            Map<String, byte[]> copy = new LinkedHashMap<>();
            for (Map.Entry<String, byte[]> entry : transformedClasses.entrySet()) {
                copy.put(entry.getKey(), entry.getValue().clone());
            }
            transformedClasses = Map.copyOf(copy);
            ledger = List.copyOf(ledger);
        }

        /** 兼容构造：没有落点裁定可报时（例如只做字节变换的内部调用）用空分析。 */
        public Outcome(Map<String, byte[]> transformedClasses, List<LedgerEntry> ledger) {
            this(transformedClasses, ledger,
                    new LandingArbitration.Analysis(List.of(), List.of(), Map.of()));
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

        /**
         * 没做成的一切：被拒绝的与有意跳过的，带码与理由。
         *
         * <p>这是"做了一部分也要说出来"的交付面：装配方在默认模式下逐条打印它、在严格模式下据此拒绝。
         * 三态里没有第四种——静默少做一件都不允许出现在台账之外。
         */
        public List<LedgerEntry> notApplied() {
            return ledger.stream()
                    .filter(entry -> entry.status() == Status.REFUSED || entry.status() == Status.SKIPPED)
                    .toList();
        }

        /**
         * 严格模式要停下加载的条目：只有拒绝算数。
         *
         * <p>有意跳过的（可选目标、平台类）连严格模式也不该拦——那是模组自己声明"可以不存在"的东西，
         * 拦下来等于把可选依赖变成硬失败。
         */
        public List<LedgerEntry> blocking() {
            return of(Status.REFUSED);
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
        return SHARED.run(mixins, Targets.ofHosts(hostClasses), null, mixin -> DEFAULT_REQUIRE, false);
    }

    /**
     * 目标类字节码的两部分：宿主提供的类，和参评集制品自己的类。
     *
     * <p>模组把 Mixin 打在自己的类上是常见写法（sodium 的 {@code FluidRenderer}、indium 的
     * {@code ColorHelper}），这些类的字节码只能从制品 jar 里取。两部分合起来做成员索引，这类注入才落得下去；
     * 分成两个 map 是为了让台账写出 {@code owner=HOST|MOD}，装配方据此决定用哪个类加载器定义改写后的字节。
     */
    public record Targets(Map<String, byte[]> hostClasses, Map<String, byte[]> modClasses, ClassLoader hostLoader,
            TargetNameTranslation translation, TypeAssignability types) {

        public Targets {
            Objects.requireNonNull(hostClasses, "targets.hostClasses");
            Objects.requireNonNull(modClasses, "targets.modClasses");
            Objects.requireNonNull(translation, "targets.translation");
            Objects.requireNonNull(types, "targets.types");
        }

        /** 不接翻译入口的构造：目标名原样使用，行为与没有这个入口时逐字相同。 */
        public Targets(Map<String, byte[]> hostClasses, Map<String, byte[]> modClasses, ClassLoader hostLoader) {
            this(hostClasses, modClasses, hostLoader, TargetNameTranslation.IDENTITY, TypeAssignability.NONE);
        }

        /** 不接类型层级查询的构造：{@code @Coerce} 的宽度一律落 UNKNOWN（我方债），不会静默放宽。 */
        public Targets(Map<String, byte[]> hostClasses, Map<String, byte[]> modClasses, ClassLoader hostLoader,
                TargetNameTranslation translation) {
            this(hostClasses, modClasses, hostLoader, translation, TypeAssignability.NONE);
        }

        /** 换掉目标名翻译器，两张字节表与 loader 照旧。 */
        public Targets withTranslation(TargetNameTranslation translator) {
            return new Targets(hostClasses, modClasses, hostLoader, translator, types);
        }

        /** 接上类型层级查询：{@code @Coerce} 的宽返回靠它判「真能赋值 / 确知不能 / 查不到」。 */
        public Targets withTypeAssignability(TypeAssignability assignability) {
            return new Targets(hostClasses, modClasses, hostLoader, translation, assignability);
        }

        /**
         * 不含宿主 loader 的构造：{@code hostLoader} 为空表示<b>没给</b>，不是"用系统 loader 也行"。
         *
         * <p>需要 loader 的下游（宿主自有注入源要在注入期 {@code Class.forName(..., false, hostLoader)}
         * 取宿主类型）拿到空值时必须显式拒绝并带码，不许退回调用方线程的上下文 loader——那会在
         * "我们自己的类路径恰好有同名类"时静默成功，在真实客户端里再失败。
         */
        public Targets(Map<String, byte[]> hostClasses, Map<String, byte[]> modClasses) {
            this(hostClasses, modClasses, null, TargetNameTranslation.IDENTITY);
        }

        public static Targets ofHosts(Map<String, byte[]> hostClasses) {
            return new Targets(hostClasses, Map.of());
        }

        /** 带宿主 loader 的宿主表：loader 原样保存，引擎不做任何替换或包装。 */
        public static Targets ofHosts(Map<String, byte[]> hostClasses, ClassLoader hostLoader) {
            return new Targets(hostClasses, Map.of(), hostLoader);
        }

        /** 只换 loader，两张字节表照旧。 */
        public Targets withHostLoader(ClassLoader loader) {
            return new Targets(hostClasses, modClasses, loader, translation);
        }

        /** 宿主 loader；空表示调用方没给，下游必须显式拒绝而不是拿系统 loader 顶替。 */
        public java.util.Optional<ClassLoader> hostLoaderOption() {
            return java.util.Optional.ofNullable(hostLoader);
        }
    }

    /**
     * 注入期需要宿主 {@code ClassLoader} 的消费方实现它。
     *
     * <p>引擎在 {@link #apply(List, Targets, HostLoaderSink)} 一开始就把 {@link Targets#hostLoader()}
     * <b>原样</b>交给它——不经过任何一层重新包装，也不从调用栈推断。loader 为空时传空：由消费方决定
     * 带码拒绝（宿主自有注入源在没有 loader 时无法确定性地取到宿主类型）。
     */
    @FunctionalInterface
    public interface HostLoaderSink {

        void onHostLoader(ClassLoader hostLoader);
    }

    /** 目标类由谁提供：决定台账 {@code owner} 一栏，也决定"缺类"算不算缺陷。 */
    public enum ClassOwner {
        HOST,
        MOD,
        PLATFORM,
        ABSENT
    }

    /**
     * 兼容入口：等价于 {@code apply(mixins, targets, 0, false)}（下界取上游缺省 0，不启用严格模式）。
     *
     * <p>与带 {@code strict} 的入口是**同一条路**，只差两个数：本入口把「下界」固定成 {@code DEFAULT_REQUIRE}、
     * 把「严格」固定成 {@code false}。产品侧玩家开了 {@code --strict} 时必须走带 {@code strict} 的那个，
     * 由 {@code InjectionEngineEntryEquivalenceTest} 钉住「同一输入两个入口同结论」——留便捷入口可以，
     * 留出一条结论不同的路不行。
     *
     * <p><b>兼容/测试镜像入口</b>：仓内产品装配点（{@code host/InjectionWiring}）只调 {@code applyPerSource}
     * 一系，本签名在产品里没有调用点；留它是为了测试与既有调用方，判据必须与产品走的那条一致，
     * 不许另写一份。
     */
    public static Outcome apply(List<MixinSource> mixins, Targets targets) {
        return SHARED.run(mixins, targets, null, mixin -> DEFAULT_REQUIRE, false);
    }

    /**
     * 带「每处注入至少匹配几处」的入口：{@code requiredCount} 是 Mixin 配置的 {@code defaultRequire}，
     * 单条注解上写了自己的 {@code require} 时以注解为准。
     *
     * <p><b>缺省是 0，不是 1。</b>上游 {@code MixinConfig} 里
     * {@code @SerializedName("defaultRequire") int defaultRequireValue = 0;}，javadoc 原话是
     * 「Setting this value to 1 essentially makes all injectors in the config automatically required」；
     * {@code @Inject} 的 javadoc 也写着注入器「intended to fail soft in that a failure to locate the
     * injection point … is not considered an error condition」。所以 0 的含义是<b>没有计数要求</b>：
     * 零匹配不算失败，只落一行台账（{@link Status#SKIPPED}），玩家少的功能仍然看得见。
     *
     * <p><b>本签名不带严格模式</b>：它等价于 {@code apply(mixins, targets, requiredCount, false)}。严格模式是
     * 另一个形参（见 {@code apply(List, Targets, int, boolean)}）——{@code requiredCount} 说的是「这份配置要求
     * 至少几处匹配」，不是「不许有任何能力缺口」，拿它当严格开关是两个判据共用同一个数。
     *
     * <p>为什么必须在注入侧强制：模组要求两处、我们只落了一处、却没有任何码报出来，就是静默少做。
     * 数字传下来了不比对，等于没传。
     *
     * <p><b>兼容/测试镜像入口</b>：仓内产品装配点（{@code host/InjectionWiring}）只调 {@code applyPerSource}
     * 一系，本签名在产品里没有调用点；留它是为了测试与既有调用方，判据必须与产品走的那条一致，
     * 不许另写一份。
     */
    public static Outcome apply(List<MixinSource> mixins, Targets targets, int requiredCount) {
        return apply(mixins, targets, requiredCount, false);
    }

    // 上面这条是不带严格模式的兼容签名：判据与带 strict 的那条完全一致（它直接委派过去），
    // 等价性由 InjectionEngineEntryEquivalenceTest 钉住。

    /**
     * 同上，并显式给出严格模式：{@code true} 时**任何能力缺口都升级成拒绝并停止**（见 {@link #applyPerSource(List, Targets, boolean)}）。
     *
     * <p>严格与否由调用方（加载器的 {@code --strict}）决定，**不再由 {@code defaultRequire >= 1} 推**：
     * 那是把「这份配置要求至少几处匹配」错当成「不许有任何能力缺口」，同一个数被两个判据用掉。
     */
    public static Outcome apply(List<MixinSource> mixins, Targets targets, int requiredCount, boolean strict) {
        if (requiredCount < 0) {
            throw new IllegalArgumentException(
                    "requiredCount 不能为负（负数表示「用默认值」，应在上游解析时就折成实际值）：" + requiredCount);
        }
        return SHARED.run(mixins, targets, null, mixin -> requiredCount, strict);
    }

    /**
     * 逐份配置取下的下界：每个 {@link MixinSource#defaultRequire()} 只作用于它自己那份配置里的注入点。
     *
     * <p>存在的理由是粒度：一次装配里往往同时装着几份 mixin 配置，各自的 {@code defaultRequire} 互不相干。
     * 用一个全局数把它们折成同一个判据，其中一份的 {@code require=2} 就会落到另一份的注入点上。
     *
     * <p>与 {@code apply(List, Targets, int)} 的关系：同输入（每份都填同一个数）必须同结论，
     * 由 {@code PerSourceRequireBoundTest} 钉住——「测试走 A、产品走 B」那种分流不许再出现。
     */
    /**
     * 兼容入口：等价于 {@code applyPerSource(mixins, targets, false)}（不启用严格模式）。
     *
     * <p>逐份下界的判据不在这里另写一份：本签名只把 strict 固定成 {@code false} 就委派过去，
     * 输入相同时两个入口必须同结论（{@code InjectionEngineEntryEquivalenceTest}）。
     */
    public static Outcome applyPerSource(List<MixinSource> mixins, Targets targets) {
        return applyPerSource(mixins, targets, false);
    }

    /**
     * 逐份下界 + 显式严格模式。
     *
     * <p>{@code strict} 为 {@code true} 时，形态合法而没承载的声明（{@link SelectorGap}）不再「记缺口继续加载」，
     * 而是**带同一个码拒绝并停下**——两档说的是同一批事实，只有结局不同，所以**码一一对应**，strict 下不换码。
     * 宽松档的知情权是「摘要里逐条写明」，严格档的判据是「直接不肯装载」。
     */
    public static Outcome applyPerSource(List<MixinSource> mixins, Targets targets, boolean strict) {
        return SHARED.run(mixins, targets, null, mixin -> {
            if (!mixin.boundDeclared()) {
                throw new IllegalArgumentException("mixin " + mixin.className()
                        + " 没有给出下界（defaultRequire）：下界缺失与下界为 0 是两个事实——前者是我们的接线错，"
                        + "后者是上游语义「这条配置不要求任何注入点」。把前者当后者，就是静默少做。"
                        + "逐份入口要求每份配置显式给出，缺了就在这里停下");
            }
            return mixin.defaultRequire();
        }, strict);
    }

    /**
     * 同 {@link #applyPerSource(List, Targets, boolean)}，另带玩家已落盘的落点选择。
     *
     * <p>{@code landingChoices} 是「冲突指纹 → 玩家留下的那一侧计划键」。有它就按存活集合重建计划
     * （败者记 {@code INJECT_LANDING_PLAYER_CHOSEN} 不写字节）；没有它就真冲突时带码停下，
     * 由装配层去问玩家——引擎自己不弹窗。
     */
    public static Outcome applyPerSourceWithChoices(
            List<MixinSource> mixins, Targets targets, boolean strict, Map<String, String> landingChoices) {
        Objects.requireNonNull(mixins, "mixins");
        Objects.requireNonNull(targets, "targets");
        Objects.requireNonNull(landingChoices, "landingChoices");
        return SHARED.run(mixins, targets, null, mixin -> {
            if (!mixin.boundDeclared()) {
                throw new IllegalArgumentException("mixin " + mixin.className()
                        + " 没有给出下界（defaultRequire）：下界缺失与下界为 0 是两个事实——前者是我们的接线错，"
                        + "后者是上游语义「这条配置不要求任何注入点」。把前者当后者，就是静默少做。"
                        + "逐份入口要求每份配置显式给出，缺了就在这里停下");
            }
            return mixin.defaultRequire();
        }, strict, landingChoices);
    }

    /**
     * 带宿主 loader 交付的入口：{@code sink} 在解析任何计划之前先收到 {@link Targets#hostLoader()}。
     *
     * <p><b>兼容/测试镜像入口</b>：仓内产品装配点（{@code host/InjectionWiring}）只调 {@code applyPerSource}
     * 一系，本签名在产品里没有调用点；留它是为了测试与既有调用方，判据必须与产品走的那条一致，
     * 不许另写一份。
     */
    public static Outcome apply(List<MixinSource> mixins, Targets targets, HostLoaderSink sink) {
        Objects.requireNonNull(targets, "targets");
        return SHARED.run(mixins, targets, sink, mixin -> DEFAULT_REQUIRE, false);
    }

    private Outcome run(
            List<MixinSource> mixins,
            Targets targets,
            HostLoaderSink sink,
            java.util.function.ToIntFunction<MixinSource> lowerBound,
            boolean strict) {
        return run(mixins, targets, sink, lowerBound, strict, Map.of());
    }

    /**
     * 同 {@link #run(List, Targets, HostLoaderSink, java.util.function.ToIntFunction, boolean)}，另带玩家的落点选择。
     *
     * @param landingChoices 落点冲突的落盘键 → 玩家留下的那一侧的计划键（{@code mixinClass#handler}）。
     *                       空 = 没有任何选择：真冲突就带码停下，不许替玩家挑边。
     */
    private Outcome run(
            List<MixinSource> mixins,
            Targets targets,
            HostLoaderSink sink,
            java.util.function.ToIntFunction<MixinSource> lowerBound,
            boolean strict,
            Map<String, String> landingChoices) {
        // 每份配置的下界按 mixin 类名索引。**查不到就是缺陷，不是 0**：0 的含义是「这条配置不要求任何注入点」，
        // 拿它给「我们不知道这份配置要几处」兜底，等于把一份真实的计数要求静默吞掉。
        Map<String, Integer> defaultRequireByMixin = new TreeMap<>();
        for (MixinSource mixin : mixins) {
            int bound = lowerBound.applyAsInt(mixin);
            if (bound < 0) {
                throw new IllegalArgumentException(
                        "mixin " + mixin.className() + " 的下界不能为负（负数表示「用默认值」）：" + bound);
            }
            defaultRequireByMixin.putIfAbsent(mixin.className(), bound);
        }
        // 下界按 **mixin 类** 查，不按计划种类查：注入点族与实参族的配置级下界是同一个 `injectors.defaultRequire`，
        // 两族各查一份就会漂成「一族认配置、另一族只认注解」。查不到一律抛，不许折成 0。
        java.util.function.ToIntFunction<String> boundOf = mixinClass -> {
            Integer bound = defaultRequireByMixin.get(mixinClass);
            if (bound == null) {
                throw new IllegalStateException("计划来自未登记的 mixin 类 " + mixinClass
                        + "：下界查不到时不许当 0 用（0 是「不要求」，与「不知道」是两件事）");
            }
            return bound;
        };
        java.util.function.ToIntFunction<InjectionPlan> defaultRequireOf =
                plan -> boundOf.applyAsInt(plan.sourceRef().mixinClass());
        if (sink != null) {
            sink.onHostLoader(targets.hostLoader());
        }
        Map<String, byte[]> hostClasses = normalizeHosts(targets.hostClasses());
        Map<String, byte[]> modClasses = normalizeHosts(targets.modClasses());
        Map<String, ClassOwner> ownerByClass = new TreeMap<>();
        hostClasses.keySet().forEach(name -> ownerByClass.put(name, ClassOwner.HOST));
        modClasses.keySet().forEach(name -> ownerByClass.putIfAbsent(name, ClassOwner.MOD));
        Map<String, byte[]> hosts = new TreeMap<>(hostClasses);
        hosts.putAll(modClasses);
        Set<String> optionalMixins = optionalMixins(mixins);
        Map<String, byte[]> mixinBytes = mixinMap(mixins);
        HandlerTable handlers = HandlerTable.of(mixinBytes);
        HostMembers members = HostMembers.of(hosts);
        TargetMethodInventory inventory = inventoryOf(hosts, members);

        List<LedgerEntry> ledger = new ArrayList<>();
        // 落点裁定的发现面逐类收集：装配层要靠它决定「先问玩家再重建」，而引擎自己不弹窗、不认识模组。
        List<LandingArbitration.Decision> landingSink = new ArrayList<>();
        Map<String, List<InjectionPlan>> injectPlansByClass = new TreeMap<>();
        Map<String, List<PlannedArg>> argPlansByClass = new TreeMap<>();

        for (MixinSource mixin : mixins) {
            parseMixin(mixin, inventory, targets.translation(), ledger, injectPlansByClass, argPlansByClass,
                    strict);
        }
        relocate(injectPlansByClass, hosts, members, mixinBytes, targets.translation(), ledger);

        Map<String, byte[]> carried = new TreeMap<>();
        // 先把每条实参族计划归位到它成员的**真实声明者**上，再按类分批：合入必须发生在任何改写之前，
        // 否则同一个类的第二个 Mixin 会合进一份已经被插入过调用指令的字节里（帧与槽位都会跟着变）。
        Map<String, List<PlannedArg>> argByDeclaring = new TreeMap<>();
        for (Map.Entry<String, List<PlannedArg>> entry : argPlansByClass.entrySet()) {
            for (PlannedArg planned : entry.getValue()) {
                ArgPlan plan = planned.plan();
                HostMembers.Lookup lookup = members.declaringClass(entry.getKey(), plan.targetSelector());
                if (lookup instanceof HostMembers.Lookup.Found found) {
                    argByDeclaring
                            .computeIfAbsent(found.declaredBy(), unused -> new ArrayList<>())
                            .add(new PlannedArg(retargetArg(plan, found.declaredBy()), planned.mixinClass()));
                } else if (lookup instanceof HostMembers.Lookup.Ambiguous ambiguous) {
                    ledger.add(new LedgerEntry(planned.mixinClass(), plan.annotation(), plan.kind().name(),
                            plan.targetClass(), plan.targetSelector(), plan.at().describe(), sliceOf(plan),
                            Status.REFUSED, LedgerCodes.TARGET_MEMBER_AMBIGUOUS, "",
                            "成员 " + plan.targetSelector() + " 在不同父类型里有多份声明：" + ambiguous.declaredBy()));
                } else {
                    ledger.add(new LedgerEntry(planned.mixinClass(), plan.annotation(), plan.kind().name(),
                            plan.targetClass(), plan.targetSelector(), plan.at().describe(), sliceOf(plan),
                            Status.REFUSED, LedgerCodes.TARGET_MEMBER_UNRESOLVED, "",
                            ((HostMembers.Lookup.Missing) lookup).detail()));
                }
            }
        }
        // 实例处理器要能从混合类自己的实例取值：上游靠 MixinMerge 把处理器搬进宿主，调用点压的 this
        // 就是宿主实例。这里先把实参族用到的实例处理器合进去，再交给 ArgTransform 落地。
        //
        // 合入产生的字节先留在 {@link ArgMerge} 里，**只有这个宿主真的被改写时才并进 carried**：
        // 处理器搬进了宿主、一个调用点都没写出去，就是「字节被改过、台账写着没做」，下游会把这份字节当成
        // 原样的宿主定义进运行期。同理，没写成的宿主也不登记「已合过」——否则 transformClass 会因此跳过它
        // 自己该做的合入，注入调用指向一个从没写出去的成员。
        Map<String, ArgMerge> argMerges =
                mergeArgHandlers(argByDeclaring, hosts, handlers, mixinBytes, targets.translation(), ledger);
        Map<String, HandlerMethod> allMerged = new TreeMap<>();
        for (ArgMerge merge : argMerges.values()) {
            allMerged.putAll(merge.handlers());
        }
        HandlerLookup argLookup = allMerged.isEmpty()
                ? handlers
                : new MergedHandlerLookup(handlers, allMerged);
        Set<String> mergedPairs = new TreeSet<>();
        Map<String, HandlerMethod> mergedByArgs = new TreeMap<>();
        for (Map.Entry<String, List<PlannedArg>> entry : argByDeclaring.entrySet()) {
            ArgMerge merge = argMerges.get(entry.getKey());
            byte[] working = merge == null ? hosts.get(entry.getKey()) : merge.bytes();
            List<LedgerEntry> classLedger = new ArrayList<>();
            boolean rewritten = false;
            for (PlannedArg planned : entry.getValue()) {
                ClassTransform applied = applyArgPlan(planned, working, argLookup, hosts,
                        boundOf.applyAsInt(planned.mixinClass()));
                classLedger.addAll(applied.ledger());
                if (applied.bytes() != null) {
                    working = applied.bytes();
                    rewritten = true;
                }
            }
            Optional<String> countRefused = classLedger.stream()
                    .filter(classEntry -> classEntry.status() == Status.REFUSED
                            && COUNT_REFUSAL_CODES.contains(classEntry.code()))
                    .map(LedgerEntry::code)
                    .findFirst();
            if (countRefused.isPresent()) {
                // 与注入点族同一条处置：计数要求是上游的硬失败，本类这次一条都不写入。
                // 已写的 APPLIED 行必须撤回——字节丢掉了而台账还写着「已落地」，下一个人会拿它当证据。
                for (LedgerEntry classEntry : classLedger) {
                    ledger.add(classEntry.status() == Status.APPLIED
                            ? withdrawnEntry(classEntry, countRefused.get())
                            : classEntry);
                }
                continue;
            }
            ledger.addAll(classLedger);
            if (!rewritten) {
                continue;
            }
            carried.put(entry.getKey(), working);
            if (merge != null) {
                mergedPairs.addAll(merge.pairs());
                mergedByArgs.putAll(merge.handlers());
            }
        }

        Map<String, byte[]> transformed = new TreeMap<>(carried);
        for (Map.Entry<String, List<InjectionPlan>> entry : injectPlansByClass.entrySet()) {
            ClassTransform outcome = transformClass(
                    entry.getKey(), entry.getValue(),
                    carried.getOrDefault(entry.getKey(), hosts.get(entry.getKey())),
                    handlers, mixinBytes, optionalMixins, hosts, targets.translation(), targets.types(),
                    defaultRequireOf, mergedPairs, mergedByArgs, landingChoices, landingSink);
            ledger.addAll(outcome.ledger());
            if (outcome.bytes() != null) {
                transformed.put(entry.getKey(), outcome.bytes());
            }
        }

        Map<String, OutputBytecodeVerifier.Failure> brokenInput = new TreeMap<>();
        OutputBytecodeVerifier verifier = OutputBytecodeVerifier.of(hosts);
        for (String classInternal : transformed.keySet()) {
            verifier.verify(originalBytes(hosts, classInternal))
                    .ifPresent(failure -> recordBrokenInput(brokenInput, classInternal, failure));
        }
        brokenInput.keySet().forEach(transformed::remove);

        Map<String, OutputBytecodeVerifier.Failure> broken = new TreeMap<>();
        Map<String, byte[]> verified = new TreeMap<>();
        for (Map.Entry<String, byte[]> entry : transformed.entrySet()) {
            Optional<OutputBytecodeVerifier.Failure> failure = verifier.verify(entry.getValue());
            if (failure.isPresent()) {
                broken.put(entry.getKey(), failure.get());
                broken.put(entry.getKey().replace('/', '.'), failure.get());
                continue;
            }
            verified.put(entry.getKey(), entry.getValue());
        }

        List<LedgerEntry> reclassified = new ArrayList<>();
        for (LedgerEntry entry : ledger) {
            reclassified.add(refuseBrokenOutput(
                    refuseBrokenInput(reclassifyAbsentClass(entry, optionalMixins), brokenInput), broken));
        }
        List<LedgerEntry> stamped = new ArrayList<>();
        for (LedgerEntry entry : reclassified) {
            stamped.add(entry.withOwner(ownerOf(entry.targetClass(), ownerByClass).name()));
        }
        List<LedgerEntry> sorted = stamped;
        sorted.sort(Comparator.comparing(LedgerEntry::mixinClass)
                .thenComparing(LedgerEntry::targetClass)
                .thenComparing(LedgerEntry::targetMember)
                .thenComparing(LedgerEntry::annotation)
                .thenComparing(LedgerEntry::code));
        return new Outcome(verified, sorted, LandingArbitration.collect(landingSink, landingChoices.keySet()));
    }

    /**
     * 取出被改写的那个类的原始字节。
     *
     * <p>改写过的类一定来自宿主表，这条不是靠守卫维持的，是靠键的来源：`transformed` 的键只来自
     * `argPlansByClass` 与 `injectPlansByClass`，而这两份计划都是对着同一张 `hosts` 解出来的；
     * 写字节那一步（`applyArgPlan`、`transformClass`）拿的也是 `hosts` 里的同一份。所以这里查到的必然是
     * 那一份，取不到只可能是计划与字节脱了钩——那是我们自己的账错了，必须当场炸，不许当一个「没有」
     * 跳过：跳过的后果是这一类静默少了输入校验，而台账上什么都不会写。
     */
    private static byte[] originalBytes(Map<String, byte[]> hosts, String classInternal) {
        return Objects.requireNonNull(hosts.get(classInternal),
                "改写过的类不在宿主表里，说明注入计划与字节脱钩了: " + classInternal);
    }

    /**
     * 记下「这份原始字节本身就通不过校验器」的类。
     *
     * <p>只记栈形状一类的失败：校验器报「类型取不到」时我们判不了，判不了不许说成制品写坏了——那是把
     * 我们的类表缺口算到模组头上，比不判更坏。这种情况原样留给输出那一档走
     * {@code INJECTION_OUTPUT_UNVERIFIABLE_TYPE_ABSENT}，那里的人话是「判不了就不放行」，没有归因给谁。
     */
    private static void recordBrokenInput(
            Map<String, OutputBytecodeVerifier.Failure> brokenInput,
            String classInternal,
            OutputBytecodeVerifier.Failure failure) {
        if (missingTypeOf(failure.describe()).isPresent()) {
            return;
        }
        brokenInput.put(classInternal, failure);
        brokenInput.put(classInternal.replace('/', '.'), failure);
    }

    /**
     * 目标类的<b>原始</b>字节就没过校验器时，这条注入的结局不是「我们改坏了」，而是「这个类装不上」。
     *
     * <p>不这么分的话，同一处失败会在两个码之间来回漂：输入本来栈不平，改写后的字节照样挂在同一个方法上，
     * 输出那一档就会写出「我们的改写让字节通不过校验器」——玩家读到的是加载器的错，而真相是制品自己的类
     * 在交给 JVM 之前就装不上。归因错一次，玩家去找模组作者，作者会说不是他的问题，两边都输。
     */
    private static LedgerEntry refuseBrokenInput(
            LedgerEntry entry, Map<String, OutputBytecodeVerifier.Failure> brokenInput) {
        if (entry.status() != Status.APPLIED) {
            return entry;
        }
        OutputBytecodeVerifier.Failure failure = brokenInput.get(entry.targetClass());
        if (failure == null) {
            return entry;
        }
        return entry.withStatus(Status.REFUSED, LedgerCodes.INJECT_INPUT_BYTECODE_INVALID,
                "目标类 " + entry.targetClass() + " 的原始字节本身就通不过校验器，不是我们的改写写坏的："
                        + "这份类在交给 JVM 之前就装不上，我们在这个类上的改写被丢弃、类保持原样；"
                        + "要改的是制品自己的字节。校验器原文：" + failure.describe());
    }

    /**
     * 改写后的字节码没过校验器时，把这一条注入从 {@code APPLIED} 改成带码拒绝。
     *
     * <p>不做的选择：让这份字节码照样交付、由 JVM 在 define 时抛 {@code VerifyError}——那个错在日志里长得像
     * 模组崩溃，而真相是我们的改写；也不做的选择：改写后的类静默退回原字节而台账仍写 {@code APPLIED}，
     * 那是"台账说做了、字节码没变"，正是这一层一开始修掉的那个毛病。
     *
     * <p>detail 必须带类名 + 方法 + 第几条指令 + 校验器原文，否则这个码等于没说。
     */
    private static LedgerEntry refuseBrokenOutput(
            LedgerEntry entry, Map<String, OutputBytecodeVerifier.Failure> broken) {
        if (entry.status() != Status.APPLIED) {
            return entry;
        }
        OutputBytecodeVerifier.Failure failure = broken.get(entry.targetClass());
        if (failure == null) {
            return entry;
        }
        String reason = failure.describe();
        Optional<String> missingType = missingTypeOf(reason);
        if (missingType.isPresent()) {
            // 判不了 ≠ 写坏了：这是喂给校验器的类表缺一类字节，改造换是修不好的。
            return entry.withStatus(Status.REFUSED, LedgerCodes.INJECTION_OUTPUT_UNVERIFIABLE_TYPE_ABSENT,
                    "校验器判不了这份改写：它的类表里没有类型 " + missingType.get()
                            + "。不是字节写坏了，是喂给校验器的类表缺这一类字节"
                            + "（制品自有类走 Targets.modClasses，库走调用方的库清单）；判不了就不放行：" + reason);
        }
        return entry.withStatus(Status.REFUSED,
                TransformRejectionCode.INJECT_OUTPUT_BYTECODE_INVALID.name(),
                "改写后的字节码没过 ASM 校验器，不交给 JVM 让它抛 VerifyError：" + reason);
    }

    /**
     * 校验器报「类型取不到」时把缺失的类型名取出来；不是这一类失败时为空。
     *
     * <p>{@code SimpleVerifier} 的原文形如 {@code Error at instruction 29: Type java.lang.ClassNotFoundException:
     * me.jellysquid…ModelCuboid not present}——缺的是类型解析，不是栈形状。
     */
    private static Optional<String> missingTypeOf(String reason) {
        for (String marker : MISSING_TYPE_MARKERS) {
            int start = reason.indexOf(marker);
            if (start < 0) {
                continue;
            }
            int begin = start + marker.length();
            int end = reason.indexOf(" not present", begin);
            if (end < 0) {
                end = reason.length();
            }
            String name = reason.substring(begin, end).trim();
            int extra = name.indexOf('^');
            if (extra > 0) {
                name = name.substring(0, extra).trim();
            }
            if (!name.isEmpty()) {
                return Optional.of(name);
            }
        }
        return Optional.empty();
    }

    /**
     * 校验器「类型取不到」的两种原文。
     *
     * <p>两种都要认，因为它们来自 {@code OutputBytecodeVerifier} 的两个不同分支：逐条指令分析时是
     * {@code Type ... ClassNotFoundException: X not present}，整段分析在解析父链/接口时抛出的是
     * {@code NoClassDefFoundError: X}。只认前一种，后一种就会落到「我们的改写把字节写坏了」——同一个
     * 「我们没给这个类型」被记成两种完全不同的归因，读的人会去查变换。
     */
    private static final List<String> MISSING_TYPE_MARKERS =
            List.of("ClassNotFoundException: ", "NoClassDefFoundError: ");

    private void parseMixin(
            MixinSource mixin,
            TargetMethodInventory inventory,
            TargetNameTranslation translation,
            List<LedgerEntry> ledger,
            Map<String, List<InjectionPlan>> injectPlansByClass,
            Map<String, List<PlannedArg>> argPlansByClass,
            boolean strict) {
        byte[] bytes = mixin.bytes();
        String mixinClass = mixin.className().replace('/', '.');

        if (containsArgAnnotation(bytes)) {
            // 目标类清单一起交下去：arg 侧的裸名展开要看得到目标类的方法表（含父类与接口）。
            ArgParseResult parsed = argParser.parse(bytes, inventory, translation);
            if (parsed instanceof ArgParseResult.Rejected rejected) {
                for (ArgRefusal refusal : rejected.refusals()) {
                    ledger.add(parseRefusal(mixinClass, "（配置级）" + mixinClass, refusal.declaration(),
                            ledgerCodeOf(refusal.code()), refusal.reason()));
                }
            } else if (parsed instanceof ArgParseResult.Accepted accepted) {
                // 缺口不是拒绝（AGENTS.md「缺口是债，不是通过」）：这条声明放弃、同一类其余声明照常加载，
                // 但放弃必须落在台账上——否则玩家少了一处功能而无处可查。码分两种，理由带上选择器原文。
                for (ArgGap gap : accepted.gaps()) {
                    String code = ledgerCodeOf(gap.code());
                    // 目标类一栏必须是**真实目标**，不许填 Mixin 类自己：那一栏会被换算成 owner
                    // （HOST/MOD/PLATFORM），填自己的话每条「我们没承载」都会被记成 owner=MOD，
                    // 读起来像是模组的类有问题——而理由正文写的正是我们没拿到成员清单。
                    ledger.add(new LedgerEntry(mixinClass, annotationOf(gap.reason()), "", gap.targetClass(), "",
                            "", "", Status.SKIPPED, code, "", tagged(code, gap.summary())));
                }
                for (ArgPlan plan : accepted.plans()) {
                    argPlansByClass
                            .computeIfAbsent(hostKey(plan.targetClass()), unused -> new ArrayList<>())
                            .add(new PlannedArg(plan, mixinClass));
                }
            }
        }

        InjectionPlanResult parsed = injectParser.parse(bytes, inventory, translation);
        if (strict && parsed instanceof InjectionPlanResult.Accepted lenient && !lenient.gaps().isEmpty()) {
            // `--strict`：缺口升级成拒绝，**码不变**（缺口码就是这一行要写的码），本类一条计划都不承载。
            // 宽松档把同一批事实记成 SKIPPED 并在摘要里逐条写明；两档只有结局不同，读报表的人按码聚合时
            // 看到的是同一批名字——换一套码就会变成「两件事」。
            for (InjectionRejection rejection : lenient.rejections()) {
                ledger.add(parseRefusal(mixinClass, rejection.targetClass(), rejection.declaration(),
                        ledgerCodeOf(rejection.code()), rejection.reason()));
            }
            for (SelectorGap gap : lenient.gaps()) {
                ledger.add(new LedgerEntry(gap.mixinClass(), annotationOf(gap.reason()), "", gap.targetClass(),
                        "", "", "", Status.REFUSED, gap.code(), "", tagged(gap.code(), gap.summary())));
            }
            return;
        }
        if (strict && parsed instanceof InjectionPlanResult.Accepted lenient
                && lenient.plans().isEmpty() && !lenient.rejections().isEmpty()) {
            // `--strict` 下同一批缺口升级为拒绝，**码不变**：宽松口径的「照常加载、摘要里吵一行」
            // 是给玩家的知情权，严格口径是给验收的判据，两档说的是同一批事实，只是结局不同。
            // 一条计划都没有、拒绝却有若干条 = 这个 Mixin 类整类都是我们没做到的形态。
            parsed = new InjectionPlanResult.Rejected(lenient.rejections());
        }
        if (parsed instanceof InjectionPlanResult.Rejected rejected) {
            for (InjectionRejection rejection : rejected.rejections()) {
                ledger.add(parseRefusal(mixinClass, rejection.targetClass(), rejection.declaration(),
                        ledgerCodeOf(rejection.code()), rejection.reason()));
            }
            return;
        }
        for (InjectionRejection rejection : ((InjectionPlanResult.Accepted) parsed).rejections()) {
            String code = ledgerCodeOf(rejection.code());
            LedgerEntry entry = parseRefusal(mixinClass, rejection.targetClass(), rejection.declaration(), code,
                    rejection.reason());
            if (entry.status() == Status.REFUSED
                    && dev.unimute.failure.CapabilityGapCodes.isCapabilityGap(rejection.code().name())) {
                // 缺口是债，不是失败：我们没实现某个端点，不该让整件制品变成未完成。
                entry = entry.withStatus(Status.SKIPPED, code, rejection.declaration() + ": " + rejection.reason());
            }
            ledger.add(entry);
        }
        // 缺口不是拒绝：这条声明缺席，同一类的其余计划照常落地。码与理由一起进台账，
        // 报表按码聚合时能直接数出「我们没承载多少条」，而不必去读日志。
        for (SelectorGap gap : ((InjectionPlanResult.Accepted) parsed).gaps()) {
            ledger.add(new LedgerEntry(gap.mixinClass(), annotationOf(gap.reason()), "", gap.targetClass(), "", "", "",
                    Status.SKIPPED, gap.code(), "", tagged(gap.code(), gap.summary())));
        }
        for (InjectionPlan plan : ((InjectionPlanResult.Accepted) parsed).plans()) {
            injectPlansByClass
                    .computeIfAbsent(hostKey(plan.targetClass()), unused -> new ArrayList<>())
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
            Map<String, byte[]> mixinBytes,
            TargetNameTranslation translation,
            List<LedgerEntry> ledger) {
        Map<String, List<InjectionPlan>> relocated = new TreeMap<>();
        for (Map.Entry<String, List<InjectionPlan>> entry : injectPlansByClass.entrySet()) {
            for (InjectionPlan original : entry.getValue()) {
                // 投影给 0 条还是 1 条：给 0 条时拒绝行已经在 projectMember 里写过，
                // 这里用值组合而不是「查空就 continue」（SC006）。
                for (InjectionPlan plan : projectMember(translation, entry.getKey(), original, ledger)) {
                if (plan.declaredDescriptor().isEmpty()) {
                    // 裸名应当在解析期按名字展开成具体重载；走到仲裁还空着，说明上一跳没做成。
                    // 不许让 targetSelector() 抛 UnresolvedDescriptorException——那是把决定推给运行期，
                    // 栈上只有我们自己的类名。带码拒绝，文字写明是哪一条声明。
                    ledger.add(new LedgerEntry(plan.sourceRef().mixinClass(), plan.sourceRef().annotation(),
                            plan.kind().name(), plan.targetClass(), plan.targetMethod(),
                            plan.at().map(InjectionPoint::describe).orElse(""), "",
                            Status.REFUSED, LedgerCodes.INJECT_PLAN_UNRESOLVED_AT_ARBITRATION, "",
                            tagged(LedgerCodes.INJECT_PLAN_UNRESOLVED_AT_ARBITRATION,
                                    "进仲裁时这条计划还没有目标描述符（制品选择器 " + plan.selector()
                                    + "）：裸名应当在解析期按名字展开成具体重载，这里说明上一跳没做成")));
                    continue;
                }
                if (plan.kind() == InjectionKind.ACCESSOR || plan.kind() == InjectionKind.INVOKER) {
                    // 生成式成员不按「成员的真实声明者」搬家：桥方法必须落在 @Mixin 声明的那个目标类上，
                    // 而它的目标字段/方法只在该类自己的成员表里找（与上游 AccessorInfo.locate 一致）。
                    relocated.computeIfAbsent(entry.getKey(), unused -> new ArrayList<>()).add(plan);
                    continue;
                }
                HostMembers.Lookup lookup = members.declaringClass(entry.getKey(), plan.targetSelector());
                if (lookup instanceof HostMembers.Lookup.Found found) {
                    HostMembers.Lookup override = members.isInterface(found.declaredBy())
                            ? members.overridingDeclarer(entry.getKey(), plan.targetSelector(), true)
                            : new HostMembers.Lookup.Missing("声明者不是接口，按声明者落地");
                    Set<String> shadows = java.util.Optional.ofNullable(mixinBytes.get(plan.sourceRef().mixinClass()))
                            .map(InjectionEngine::shadowFields)
                            .orElse(Set.of());
                    // 影子字段能不能挂在请求的类上：沿它的超类链找得到就算（字段在那里是可解析的）。
                    boolean shadowsLiveOnRequestedClass = !shadows.isEmpty()
                            && shadows.stream().noneMatch(key ->
                                    members.declaringClass(entry.getKey(), key)
                                            instanceof HostMembers.Lookup.Missing);
                    if (shadowsLiveOnRequestedClass && plan.kind() == InjectionKind.OVERWRITE) {
                        // @Overwrite 的处理器就是目标方法本身，不改名：合入必须留在影子字段所在的请求类上。
                        relocated.computeIfAbsent(entry.getKey(), unused -> new ArrayList<>())
                                .add(retarget(plan, entry.getKey()));
                    } else if (override instanceof HostMembers.Lookup.Override implemented
                            && shadowsLiveOnRequestedClass) {
                        // 影子字段声明在请求的类上：合入必须留在那里。挪到接口上等于把字段挂到装不下它的地方，
                        // 之后报出来的理由是「成员不存在」，读的人会去查模组而不是查我们这一步。
                        relocated.computeIfAbsent(entry.getKey(), unused -> new ArrayList<>())
                                .add(retargetMember(plan, entry.getKey(), implemented.member()));
                    } else if (override instanceof HostMembers.Lookup.Override implemented) {
                        relocated.computeIfAbsent(implemented.declaredBy(), unused -> new ArrayList<>())
                                .add(retargetMember(plan, implemented.declaredBy(), implemented.member()));
                    } else if (members.isAbstractMethod(found.declaredBy(), found.member())) {
                        // 第二道闸：声明者上那一份是 abstract（没有方法体）时，注入与 @Overwrite 都没有落点。
                        // 这不是「宿主是接口就拒」：静态接口方法与 default 方法有方法体，照样承载改写
                        // （class_8251#method_49906 就是静态接口方法上的 @Overwrite）。判据只看这一份声明有没有体。
                        ledger.add(refused(plan, LedgerCodes.TARGET_MEMBER_UNRESOLVED,
                                "成员 " + plan.targetSelector() + " 在 " + found.declaredBy()
                                        + " 上只有声明（abstract，没有方法体），请求的类 " + entry.getKey()
                                        + " 上又没有可识别的公共实例覆写；没有方法体就没有可改写的字节码，所以不落"));
                    } else {
                        relocated.computeIfAbsent(found.declaredBy(), unused -> new ArrayList<>())
                                .add(retarget(plan, found.declaredBy()));
                    }
                } else if (lookup instanceof HostMembers.Lookup.Ambiguous ambiguous) {
                    ledger.add(refused(plan, LedgerCodes.TARGET_MEMBER_AMBIGUOUS,
                            "成员 " + plan.targetSelector() + " 在不同父类型里有多份声明：" + ambiguous.declaredBy()
                                    + "；多候选必须由上游给出唯一声明者，本层不挑一个用"));
                } else {
                    HostMembers.Lookup override = members.overridingDeclarer(entry.getKey(), plan.targetSelector());
                    if (override instanceof HostMembers.Lookup.Override found) {
                        relocated.computeIfAbsent(found.declaredBy(), unused -> new ArrayList<>())
                                .add(retargetMember(plan, found.declaredBy(), found.member()));
                    } else if (override instanceof HostMembers.Lookup.Ambiguous ambiguous) {
                        ledger.add(refused(plan, LedgerCodes.TARGET_OVERRIDE_AMBIGUOUS,
                                "目标类按覆写关系有多个同描述符方法 " + ambiguous.declaredBy()
                                        + "，不挑一个用"));
                    } else {
                        ledger.add(refused(plan, LedgerCodes.TARGET_MEMBER_UNRESOLVED,
                                ((HostMembers.Lookup.Missing) lookup).detail() + "；"
                                        + ((HostMembers.Lookup.Missing) override).detail()));
                    }
                }
                }
            }
        }
        injectPlansByClass.clear();
        injectPlansByClass.putAll(relocated);
    }

    /** 实参族计划换到声明者身上：只换目标类，实参序号 / 槽位 / slice 原样保留。 */
    private static ArgPlan retargetArg(ArgPlan plan, String declaringInternal) {
        // 逐字段传，不走 15 参数便捷构造：那个构造把 require/expect/allow 折成空，
        // 等于在这一步把作者写的计数断言悄悄删掉（实测 require = 2 在重定目标后不再触发核对）。
        return new ArgPlan(plan.kind(), declaringInternal.replace('/', '.'), plan.targetMethod(),
                plan.targetDescriptor(), plan.at(), plan.slice(), plan.argumentIndex(), plan.variableIndex(),
                plan.variableOrdinal(), plan.variableNames(), plan.argsOnly(), plan.handler(), plan.mixinClass(),
                plan.annotation(), plan.sliceWritten(), plan.require(), plan.expect(), plan.allow());
    }

    /**
     * Mixin 类里带 {@code @Shadow} 的字段键（{@code name:descriptor}）。
     *
     * <p>这类字段只能挂在类上——接口不承载实例字段。归位时要把它们当作「合入必须留在哪个类」的约束。
     */
    private static Set<String> shadowFields(byte[] mixinBytes) {
        Set<String> shadows = new TreeSet<>();
        new org.objectweb.asm.ClassReader(mixinBytes).accept(new org.objectweb.asm.ClassVisitor(Opcodes.ASM9) {
            @Override
            public org.objectweb.asm.FieldVisitor visitField(
                    int access, String name, String descriptor, String signature, Object value) {
                return new org.objectweb.asm.FieldVisitor(Opcodes.ASM9) {
                    @Override
                    public org.objectweb.asm.AnnotationVisitor visitAnnotation(String annotationDescriptor,
                            boolean visible) {
                        if ("Lorg/spongepowered/asm/mixin/Shadow;".equals(annotationDescriptor)) {
                            shadows.add(name + ":" + descriptor);
                        }
                        return null;
                    }
                };
            }
        }, org.objectweb.asm.ClassReader.SKIP_CODE | org.objectweb.asm.ClassReader.SKIP_DEBUG
                | org.objectweb.asm.ClassReader.SKIP_FRAMES);
        return shadows;
    }

    /**
     * 按覆写关系换到实现类身上：目标类与成员名都换，<b>制品原文的选择器保留在 {@code selector} 里</b>。
     *
     * <p>保留原文是为了让台账能写出「选择器写的是 method_4707，落到了 a(...)」——我们做了选择，
     * 就必须在台账里看得见，静默按覆写关系落地和静默跳过一样不合法。
     */
    private static InjectionPlan retargetMember(InjectionPlan plan, String declaringInternal, String member) {
        // 字段选择器没有括号（`name:desc` / 合入侧的 `name+desc`），按 `(` 切会在字段上抛 StringIndexOutOfBounds
        // ——而字段级投影正是 `@Accessor`/`@Shadow` 的主战场，这条路径第一次被走通就会撞上。
        Optional<MemberSelectorText> parsed = MemberSelectorText.parse(member);
        String name = parsed.map(MemberSelectorText::name).orElse(member);
        Optional<String> descriptor = parsed.map(text -> Optional.of(text.descriptor()))
                .orElse(Optional.empty());
        return new InjectionPlan(declaringInternal.replace('/', '.'), name,
                descriptor, plan.kind(), plan.handler(), plan.at(), plan.slice(), plan.sourceRef(),
                plan.cancellable(), plan.selector(), Optional.of(declaringInternal), plan.require(), plan.expect(),
                plan.constant(), plan.allow(), plan.group(), plan.locals());
    }

    /**
     * 注入器的应用次序，按上游 {@code InjectionInfo} 的 order 常量分档。
     *
     * <p><b>只有一条来自上游：合并先于注入。</b>1.20.1 生产用的 Mixin 0.8.5 里
     * {@code applyInjections} 的调用点在合并之后（{@code MixinApplicatorStandard:400}），
     * 所以 {@code @Overwrite} 的方法体替换必须在任何注入之前——否则同一方法上 A 的 {@code @Overwrite}
     * 会把 B 已插进去的回调整块换掉，两条账各自记 {@code APPLIED}，不炸、静默少功能、台账全绿。
     *
     * <p><b>其余分档是本项目自定的稳定次序，0.8.5 无此概念。</b>UNIM-40 一度给的
     * EARLY 0 / DEFAULT 1000 / LATE 2000 / REDIRECT 10000 / AFTER_REDIRECT 20000 是 0.8.7 的常量，
     * 0.8.5 的 {@code InjectionInfo} 里没有 {@code getOrder()}，{@code MixinApplicatorStandard:1050}
     * 是一次调用不分桶、{@code MixinTargetContext:1340-1356} 按声明顺序直接迭代。那些数字在这里只是
     * **我们自己的排序权重**（要的是结果与线程调度无关），不许当成上游语义引用。
     *
     * <p>次序本身是字节码正确性的一部分，不是风格：此前只按 {@code kind().name()} 字母序排，
     * 恰好给出 INJECT 先、REDIRECT 后——行为对而理由是错的，任何插在这两个名字之间的 kind 都会翻。
     */
    private static int orderRank(InjectionPlan plan) {
        return switch (plan.kind()) {
            case OVERWRITE -> -1;
            case INJECT -> 1000;
            case REDIRECT -> 10000;
            default -> 20000;
        };
    }

    /** 这条计划由哪个变换器承担：台账的 detail 里写出来，报表据此分辨「谁没写进去」。 */
    private static String transformName(InjectionPlan plan) {
        return switch (plan.kind()) {
            case REDIRECT -> "RedirectTransform";
            case MODIFY_CONSTANT -> "ConstantTransform";
            default -> "InjectTransform";
        };
    }

    /** 同一份计划换到声明者身上：目标类改成声明者，成员与注入点原样保留。 */
    private static InjectionPlan retarget(InjectionPlan plan, String declaringInternal) {
        // 走 withDeclaring 而不是在这里拼一个新的：拼的时候漏掉的每一维都是静默的。这一处曾经漏掉
        // locals——归位之后捕获模式变成 NO_CAPTURE，处理器少收一组局部变量而字节码照样生成，
        // 只有台账和现象（功能不对）能看出来。
        return plan.withDeclaring(declaringInternal);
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
            Map<String, byte[]> mixinBytes,
            Set<String> optionalMixins,
            Map<String, byte[]> classTable,
            TargetNameTranslation translation,
            TypeAssignability types,
            java.util.function.ToIntFunction<InjectionPlan> defaultRequireOf,
            Set<String> preMergedPairs,
            Map<String, HandlerMethod> preMergedHandlers,
            Map<String, String> landingChoices,
            List<LandingArbitration.Decision> landingSink) {
        List<LedgerEntry> ledger = new ArrayList<>();
        if (host == null) {
            for (InjectionPlan plan : plans) {
                if (isPlatformClass(hostInternal)) {
                    ledger.add(skipped(plan, LedgerCodes.TARGET_PROVIDED_BY_PLATFORM,
                            "目标 " + hostInternal.replace('/', '.')
                                    + " 由平台（JDK）提供，不由宿主或任何参评集制品提供；不属于本加载器可注入的范围"));
                } else if (optionalMixins.contains(plan.sourceRef().mixinClass())) {
                    ledger.add(skipped(plan, LedgerCodes.SKIPPED_OPTIONAL_TARGET,
                            "Mixin 用 @Pseudo 声明目标可以不存在，而目标 " + hostInternal.replace('/', '.')
                                    + " 在宿主与参评集制品里都没有；按可选目标跳过"));
                } else {
                    // 这一行必须带上**它查的那个键原文**（内部名，斜杠写法）：这个码今天已经连骗我们四次
                    // （每次都把「两个键串不是同一个」读成「类不存在」），而它只说「不存在」不说「按什么查的」。
                    // 带键之后，点分/斜杠、`$` 与 `.` 的差别在台账上一眼可辨，不必再开临时探针。
                    ledger.add(refused(plan, LedgerCodes.TARGET_CLASS_ABSENT,
                            "宿主与参评集制品的字节码里都没有 " + hostInternal.replace('/', '.')
                                    + "；查的键=\"" + hostInternal + "\"，计划写的目标类=\"" + plan.targetClass() + "\""));
                }
            }
            return new ClassTransform(null, ledger);
        }
        List<InjectionPlan> ordered = new ArrayList<>(plans);
        if (isIndexSkeleton(host)) {
            // 骨架类写进去也装不了：上报「输入是索引骨架」，不冒充「我们写坏了字节」。
            List<LedgerEntry> rows = new ArrayList<>();
            for (InjectionPlan plan : ordered) {
                rows.add(refused(plan, LedgerCodes.HOST_BYTES_INDEX_SKELETON,
                        "目标类 " + hostInternal.replace('/', '.') + " 的字节来自索引 jar：它只保签名与成员表，"
                                + "非 abstract 方法都没有 Code 属性（0 条指令）。往里写注入等于给一份装不了的类"
                                + "加代码，因此这一条不写；注入需要真实客户端 jar 的字节"));
            }
            return new ClassTransform(null, rows);
        }
        ordered.sort(Comparator.comparingInt((InjectionPlan plan) -> orderRank(plan))
                .thenComparing((InjectionPlan plan) -> plan.kind().name())
                .thenComparing(InjectionPlan::targetSelector)
                .thenComparing(InjectionPlan::handler)
                .thenComparing(plan -> plan.at().map(InjectionPoint::describe).orElse("")));

        // 顺序：解析 → 合并 → 裁定 → 逐条变换；四步只此一种，颠倒会让被合并掉的那条仍然参与裁定。
        // 计划期合并回答「清单要不要收缩成一条」（plan/InjectionMerge，PHAN 行 PLAN_MERGED）；
        // 裁定回答「两条不同注入怎么处置」（本类，一份代码两个名字 / 玩家选择）。判据同源、入口各异。
        List<dev.unimute.plan.InjectionMerge.Candidate> mergeCandidates = new ArrayList<>();
        for (InjectionPlan plan : ordered) {
            if (plan.kind() == InjectionKind.REDIRECT) {
                mergeCandidates.add(new dev.unimute.plan.InjectionMerge.Candidate(
                        redirectLandingKey(plan),
                        plan.sourceRef().mixinClass() + "#" + plan.handler(),
                        mixinBytes.get(plan.sourceRef().mixinClass()),
                        plan.handler()));
            }
        }
        dev.unimute.plan.InjectionMerge.Outcome mergeOutcome = dev.unimute.plan.InjectionMerge.merge(mergeCandidates);
        Set<String> mergeKept = new TreeSet<>();
        for (dev.unimute.plan.InjectionMerge.Candidate kept : mergeOutcome.survivors()) {
            mergeKept.add(kept.landingKey() + "|" + kept.owner());
        }
        List<InjectionPlan> droppedByMerge = new ArrayList<>();
        Map<String, String> mergeAliases = new LinkedHashMap<>();
        ordered.removeIf(plan -> plan.kind() == InjectionKind.REDIRECT
                && !mergeKept.contains(redirectLandingKey(plan) + "|"
                        + plan.sourceRef().mixinClass() + "#" + plan.handler())
                && droppedByMerge.add(plan));
        for (InjectionPlan plan : droppedByMerge) {
            // 配对与收缩是**同一笔**：被合并掉的那条不再写字节，但它的 API 名必须解析到主副本，
            // 否则「代码一样 → 只加载一份 + API 双持」就退化成「丢掉一条注入」。
            mergeAliases.put(plan.sourceRef().mixinClass() + "#" + plan.handler(),
                    mergePrimaryOf(mergeOutcome, plan, ordered));
        }
        Set<String> mergeRefusedLandings = new TreeSet<>();
        if (!mergeOutcome.incomparable().isEmpty()) {
            // 算不出来：比较器缺可比数据是我们的边界，既不当等价合并，也不当冲突转给玩家。
            for (dev.unimute.plan.InjectionMerge.Incomparable incomparable : mergeOutcome.incomparable()) {
                for (InjectionPlan plan : ordered) {
                    if (plan.kind() == InjectionKind.REDIRECT
                            && redirectLandingKey(plan).equals(incomparable.landingKey())) {
                        ledger.add(refused(plan, Refusals.PLAN_INJECTION_INCOMPARABLE,
                                "计划期合并算不出来：落点 " + incomparable.landingKey() + " 上 "
                                        + incomparable.owner() + " 与先到的那条比不出来——" + incomparable.reason()));
                        break;
                    }
                }
                // 这一落点已经由合并阶段带码停下了：裁定阶段不许再判一次，否则同一事实两枚码。
                mergeRefusedLandings.add(incomparable.landingKey());
            }
        }

        // 落点裁定要在任何改写之前定下来：败者可能正是排序里的第一条，边改边判会让「玩家选的那条」写不进去。
        Map<String, LandingPayload.Normalized> landingPayloads = new LinkedHashMap<>();
        java.util.function.Function<InjectionPlan, LandingPayload.Normalized> payloadOf = plan -> {
            String key = plan.sourceRef().mixinClass() + "#" + plan.handler();
            return landingPayloads.computeIfAbsent(key, unused ->
                    LandingPayload.normalize(mixinBytes.get(plan.sourceRef().mixinClass()), plan.handler()));
        };
        List<InjectionPlan> toArbitrate = new ArrayList<>();
        for (InjectionPlan plan : ordered) {
            if (plan.kind() != InjectionKind.REDIRECT || !mergeRefusedLandings.contains(redirectLandingKey(plan))) {
                toArbitrate.add(plan);
            }
        }
        List<LandingArbitration.Decision> decisions =
                LandingArbitration.decide(toArbitrate, payloadOf, landingChoices);
        landingSink.addAll(decisions);
        Map<InjectionPlan, LandingArbitration.Decision> landings = LandingArbitration.byPlan(decisions);

        byte[] current = host;
        int appliedPlans = 0;
        Map<InjectionPlan, Integer> appliedSites = new LinkedHashMap<>();
        Map<String, HandlerMethod> mergedHandlers = new TreeMap<>();
        Map<InjectionPlan, String[]> mergeFailures = new LinkedHashMap<>();
        Map<String, List<String>> mergeRenames = new TreeMap<>();
        Map<String, List<InjectionPlan>> byMixin = new TreeMap<>();
        for (InjectionPlan plan : ordered) {
            byMixin.computeIfAbsent(plan.sourceRef().mixinClass(), unused -> new ArrayList<>()).add(plan);
        }
        for (Map.Entry<String, List<InjectionPlan>> entry : byMixin.entrySet()) {
            // 这个 Mixin 已经由实参族那条路合进同一个宿主类了：再合一次会把它的依赖成员搬第二遍
            // （第二次撞名再改名一次），同一份状态就此有两个副本——那比不合更坏。
            if (preMergedPairs.contains(hostInternal + "#" + entry.getKey())) {
                continue;
            }
            List<InjectionPlan> mergeable = new ArrayList<>();
            Set<String> keptOut = new TreeSet<>();
            for (InjectionPlan plan : entry.getValue()) {
                if (plan.kind() == InjectionKind.ACCESSOR || plan.kind() == InjectionKind.INVOKER) {
                    // 生成式成员的处理器通常就是接口里的抽象声明：它不该被合入宿主（合进去等于多一个
                    // 没有方法体的方法），方法体由 GeneratedMemberTransform 按上游生成。
                    continue;
                }
                if (landings.get(plan) != null
                        // Alias 现在服务三种情形，不是死代码：① 非 REDIRECT 种类的等价注入（计划期合并
                        // 只按 @Redirect 的落点键分组）；② 有活调用点的别名——别的计划或模组代码仍按旧名字
                        // 调它；③ 合并阶段没配对、留到裁定阶段才看出等价的那一类。删了它，这三种就会退回
                        // 「名字解析不到」或「同一段代码写两份」。
                        && landings.get(plan).outcome() instanceof LandingArbitration.Alias) {
                    // 一段代码两个名字：主副本已经搬进宿主，这一份不搬第二遍（搬了就是两份代码、两份状态）。
                    keptOut.add(plan.handler());
                    continue;
                }
                boolean overwrite = plan.kind() == InjectionKind.OVERWRITE;
                if (handlers.find(entry.getKey(), plan.handler()).isPresent()) {
                    mergeable.add(plan);
                    if (overwrite) {
                        // @Overwrite 的处理器与方法体同名同描述符，写进宿主会和目标撞车；但它的依赖要合入。
                        keptOut.add(plan.handler());
                    }
                }
            }
            if (mergeable.isEmpty()) {
                continue;
            }
            byte[] mixin = mixinBytes.get(entry.getKey());
            if (mixin == null) {
                for (InjectionPlan plan : mergeable) {
                    mergeFailures.put(plan, new String[] {LedgerCodes.HANDLER_OWNER_UNAVAILABLE,
                            "处理器表里没有 Mixin 类 " + entry.getKey() + " 的字节码，实例处理器无法合入宿主"});
                }
                continue;
            }
            List<String> renames = new ArrayList<>();
            MixinMerge.Result merged = MixinMerge.mergeHandlers(
                    current, hostInternal, mixin, MixinMerge.handlerNames(mergeable), mixinBytes, keptOut, classTable,
                    key -> translation.translateMember(hostKey(entry.getKey()), hostInternal, key)
                            .orElse(key),
                    renames::add);
            mergeRenames.computeIfAbsent(entry.getKey(), unused -> new ArrayList<>()).addAll(renames);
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
        // 实参族那条路合进来的处理器同样要进这张表：它的键是「Mixin 类#成员」，
        // 与本类没合过的那些混在一起也不会串（同名成员来自不同 Mixin 类时键不同）。
        mergedHandlers.putAll(preMergedHandlers);
        // 计划期合并产生的「别名 → 主副本」映射：与收缩同一笔写在这里，所以「清单少一条」不会
        // 出现「名字解析不到」的半截状态。Alias 分支另有一条路（非 REDIRECT 种类 / 有活调用点的别名），
        // 两者都往这张表里写，读的人只认「名字 → 宿主成员」这一条事实。
        Map<String, String> mergeAliasedTo = new LinkedHashMap<>();
        mergeAliases.forEach((aliasKey, primaryKey) -> {
            HandlerMethod primary = mergedHandlers.get(primaryKey);
            String owner = primary == null ? "" : primary.owner() + "." + primary.name() + primary.descriptor();
            if (primary != null) {
                mergedHandlers.put(aliasKey, primary);
            }
            mergeAliasedTo.put(aliasKey, owner);
        });
        for (InjectionPlan plan : droppedByMerge) {
            String aliasKey = plan.sourceRef().mixinClass() + "#" + plan.handler();
            String hostMember = mergeAliasedTo.getOrDefault(aliasKey, "");
            ledger.add(new LedgerEntry(plan.sourceRef().mixinClass(), plan.sourceRef().annotation(),
                    plan.kind().name(), plan.targetClass(), plan.targetSelector(),
                    plan.at().map(InjectionPoint::describe).orElse(""),
                    plan.slice().map(dev.unimute.inject.arg.Slice::describe).orElse(""),
                    Status.SKIPPED, "", hostMember.isEmpty() ? "" : "aliased=" + hostMember,
                    "计划期合并（先合并后裁定）：本条被合并进同落点的主副本，"
                            + (hostMember.isEmpty()
                                    ? "但主副本的宿主成员没找到，名字未能映射——这是缺陷，不是双持"
                                    : "API 名 " + aliasKey + " 已映射到主副本的宿主成员 " + hostMember
                                            + "，两个名字指向同一段代码，本条不写第二份字节")));
        }
        // 双持：别名的调用点必须指到主副本那个宿主成员上——一份代码、两个 API 名。
        landings.forEach((plan, decision) -> {
            if (decision.outcome() instanceof LandingArbitration.Alias alias) {
                HandlerMethod primary = mergedHandlers.get(alias.primary().planKey());
                if (primary == null) {
                    primary = handlers.find(alias.primary().mixinClass(), alias.primary().handler()).orElse(null);
                }
                if (primary != null) {
                    mergedHandlers.put(plan.sourceRef().mixinClass() + "#" + plan.handler(), primary);
                }
            }
        });
        HandlerLookup lookup = mergedHandlers.isEmpty()
                ? handlers
                : new MergedHandlerLookup(handlers, mergedHandlers);
        Set<String> replacedMembers = new TreeSet<>();
        Map<String, String> generatedMembers = new TreeMap<>();
        for (InjectionPlan plan : ordered) {
            String[] mergeFailure = mergeFailures.get(plan);
            if (mergeFailure != null) {
                ledger.add(refused(plan, mergeFailure[0], mergeFailure[1]));
                continue;
            }
            if (plan.kind() == InjectionKind.OVERWRITE) {
                if (!replacedMembers.add(plan.targetSelector())) {
                    // 两个 @Overwrite 打同一个宿主的同一个成员：后一个会把前一个的整个方法体再换一次，
                    // 前者的字节码静默消失而两条账都记 APPLIED。这是模组之间的冲突，按本项目口径显式拒绝，
                    // 不做「按 priority 挑一个继续」的软化。
                    ledger.add(refused(plan, LedgerCodes.OVERWRITE_TARGET_ALREADY_REPLACED,
                            "宿主 " + hostInternal + "#" + plan.targetSelector() + " 的方法体已经被另一个 @Overwrite"
                                    + " 整块替换过；这一个再替换会把前者的整个方法体换掉，而两条账都会记成已生效"));
                    continue;
                }
                byte[] mixin = mixinBytes.get(plan.sourceRef().mixinClass());
                if (mixin == null) {
                    ledger.add(refused(plan, LedgerCodes.HANDLER_OWNER_UNAVAILABLE,
                            "处理器表里没有 Mixin 类 " + plan.sourceRef().mixinClass() + " 的字节码，"
                                    + "@Overwrite 的方法体无从取得"));
                    continue;
                }
                TransformResult overwritten =
                        OverwriteTransform.apply(current, plan, mixin, classTable);
                ledger.addAll(ledgerFor(List.of(plan), overwritten, "OverwriteTransform", mergeRenames));
                if (overwritten instanceof TransformResult.Transformed transformed) {
                    current = transformed.bytes();
                    appliedPlans++;
                }
                continue;
            }
            if (plan.kind() == InjectionKind.ACCESSOR || plan.kind() == InjectionKind.INVOKER) {
                GeneratedMemberTransform.Result generated = GeneratedMemberTransform.apply(
                        current, plan, mixinBytes.get(plan.sourceRef().mixinClass()), generatedMembers);
                if (generated.skipped()) {
                    ledger.add(skipped(plan, LedgerCodes.GENERATED_MEMBER_SKIPPED, generated.detail()));
                    continue;
                }
                if (!generated.applied()) {
                    ledger.add(refused(plan, generated.code(), generated.detail()));
                    continue;
                }
                current = generated.bytes();
                appliedPlans++;
                ledger.add(new LedgerEntry(plan.sourceRef().mixinClass(), plan.sourceRef().annotation(),
                        plan.kind().name(), plan.targetClass(), plan.targetSelector(), "", "",
                        Status.APPLIED, "", generated.site(),
                        "GeneratedMemberTransform 写入 " + generated.detail()));
                continue;
            }
            if (plan.kind() == InjectionKind.REDIRECT) {
                Optional<LedgerEntry> settled = landingRow(plan, Optional.ofNullable(landings.get(plan)));
                if (settled.isPresent()) {
                    ledger.add(settled.get());
                    continue;
                }
            }
            TransformResult result = switch (plan.kind()) {
                case REDIRECT -> RedirectTransform.apply(current, List.of(plan), lookup, classTable, types);
                case MODIFY_CONSTANT -> ConstantTransform.apply(current, plan, lookup, types);
                default -> InjectTransform.apply(current, List.of(plan), lookup, classTable);
            };
            int defaultRequire = defaultRequireOf.applyAsInt(plan);
            Optional<LedgerEntry> zeroMatchBelowBound = zeroMatchBelowBound(plan, defaultRequire, result);
            if (zeroMatchBelowBound.isPresent()) {
                ledger.add(zeroMatchBelowBound.get());
                continue;
            }
            if (zeroMatchTolerated(plan, defaultRequire, result)) {
                ledger.add(new LedgerEntry(plan.sourceRef().mixinClass(), plan.sourceRef().annotation(),
                        plan.kind().name(), plan.targetClass(), plan.targetSelector(),
                        plan.at().map(InjectionPoint::describe).orElse(""),
                        plan.slice().map(dev.unimute.inject.arg.Slice::describe).orElse(""),
                        Status.SKIPPED, LedgerCodes.AT_TARGET_ABSENT_IN_METHOD, "",
                        // 「被宽容」这件事写在 detail 里而不是挂在码上：宽容是我们的决定，跳过的原因是注入点没找到。
                        // 同一行挂两枚码会把一次跳过在报表里数两遍，而分母一被重复计数就没人敢用。
                        "零匹配，按上游宽容放行（require=0 source="
                                + boundSource(plan.require(), plan.expect(), defaultRequire)
                                + "：没有计数要求，零匹配不算失败，上游缺省 0 就是这个意思），"
                                + "注入点在 " + plan.targetSelector() + " 里一处都没匹配；"
                                + "功能缺席这件事记在这一行上，不静默。定位期算出来的理由："
                                + zeroMatchReasons(result)));
                continue;
            }
            List<LedgerEntry> written = ledgerFor(List.of(plan), result, transformName(plan), mergeRenames);
            ledger.addAll(written);
            if (result instanceof TransformResult.Transformed transformed) {
                current = transformed.bytes();
                appliedPlans++;
                appliedSites.put(plan, transformed.sites().size());
            }
        }
        List<LedgerEntry> groupFailure = groupShortfall(ordered, appliedSites);
        if (!groupFailure.isEmpty()) {
            List<LedgerEntry> withdrawn = new ArrayList<>(ledger.size() + groupFailure.size());
            String cause = groupFailure.get(0).code();
            for (LedgerEntry entry : ledger) {
                withdrawn.add(entry.status() == Status.APPLIED ? withdrawnEntry(entry, cause) : entry);
            }
            withdrawn.addAll(groupFailure);
            ledger.clear();
            ledger.addAll(withdrawn);
            return new ClassTransform(null, ledger);
        }
        if (appliedPlans == 0) {
            return new ClassTransform(null, ledger);
        }
        List<LedgerEntry> countFailures = new ArrayList<>();
        for (Map.Entry<InjectionPlan, Integer> entry : appliedSites.entrySet()) {
            countViolation(entry.getKey(), entry.getValue(), defaultRequireOf.applyAsInt(entry.getKey()))
                    .ifPresent(countFailures::add);
        }
        if (!countFailures.isEmpty()) {
            // 与 @Group 同一条处置：计数要求是上游的硬失败，本类这次一条都不写入，
            // 已写的 APPLIED 行必须撤回——字节丢了而台账留着「已落地」，下一个人会拿它当证据。
            List<LedgerEntry> withdrawn = new ArrayList<>(ledger.size() + countFailures.size());
            String cause = countFailures.get(0).code();
            for (LedgerEntry entry : ledger) {
                withdrawn.add(entry.status() == Status.APPLIED ? withdrawnEntry(entry, cause) : entry);
            }
            withdrawn.addAll(countFailures);
            ledger.clear();
            ledger.addAll(withdrawn);
            return new ClassTransform(null, ledger);
        }
        return new ClassTransform(current, ledger);
    }

    /**
     * {@code @Group} 的计数核对：同一个组里的注入合起来至少 {@code min} 处、至多 {@code max} 处。
     *
     * <p>口径取自上游 {@code InjectorGroupInfo.validate()}：{@code total} 是组内各成员<b>实际落成的回调数</b>
     * 之和，{@code min} 取组内声明值的最大值（未声明时上游 {@code getMinRequired()} 给 1，即「有组就至少落一处」），
     * {@code max} 取最小值（未声明时无上限）。上游在 {@code MixinTargetContext.postApply} 校验，失败即
     * {@code InvalidInjectionException}——整类不成立，所以这里和 {@code require} 不足同一条处置：
     * 撤回本类全部 {@code APPLIED} 行并不返回字节码，不做「部分落地」。
     *
     * @return 空表示全部成立；非空是每个失败成员的台账行
     */
    private static List<LedgerEntry> groupShortfall(
            List<InjectionPlan> ordered, Map<InjectionPlan, Integer> appliedSites) {
        Map<String, List<InjectionPlan>> byGroup = new TreeMap<>();
        for (InjectionPlan plan : ordered) {
            plan.group().ifPresent(group -> byGroup
                    .computeIfAbsent(plan.sourceRef().mixinClass() + "#" + group.name(), unused -> new ArrayList<>())
                    .add(plan));
        }
        List<LedgerEntry> failures = new ArrayList<>();
        for (Map.Entry<String, List<InjectionPlan>> entry : byGroup.entrySet()) {
            List<InjectionPlan> members = entry.getValue();
            InjectionGroup group = members.get(0).group().orElseThrow();
            int total = 0;
            for (InjectionPlan member : members) {
                total += appliedSites.getOrDefault(member, 0);
            }
            int minimum = members.stream().mapToInt(member -> member.group().orElseThrow().requiredMin()).max()
                    .orElse(group.requiredMin());
            int maximum = members.stream().mapToInt(member -> member.group().orElseThrow().allowedMax()).min()
                    .orElse(group.allowedMax());
            // 计数在区间内就没有失败——用 Optional 让「没有失败」这条分支不存在，
            // 而不是「检查为空就 continue」（SC006：守卫分支直接退出会把缺席当正常）。
            Optional<String> failure = total < minimum
                    ? Optional.of(LedgerCodes.GROUP_MIN_UNMET)
                    : total > maximum ? Optional.of(LedgerCodes.GROUP_MAX_EXCEEDED) : Optional.empty();
            // total 在上面的循环里累加过，进 lambda 前先取成 final：捕获可变局部变量编译不过，
            // 也不能为了编过把 ifPresent 换回 isEmpty()+continue（那等于把刚消掉的空分支请回来）。
            final int landed = total;
            final int least = minimum;
            final int most = maximum;
            for (InjectionPlan member : members) {
                failure.ifPresent(code -> failures.add(new LedgerEntry(member.sourceRef().mixinClass(),
                        member.sourceRef().annotation(),
                        member.kind().name(), member.targetClass(), member.targetSelector(),
                        member.at().map(InjectionPoint::describe).orElse(""),
                        member.slice().map(dev.unimute.inject.arg.Slice::describe).orElse(""),
                        Status.REFUSED, code, Integer.toString(appliedSites.getOrDefault(member, 0)),
                        "组 " + group.describe() + " 在 " + member.targetClass() + " 上共落成 " + landed
                                + " 处（本成员 " + appliedSites.getOrDefault(member, 0) + " 处），要求至少 "
                                + least + " 处、至多 " + (most == Integer.MAX_VALUE ? "不限" : most)
                                + " 处；上游对组计数不足是硬失败，本类这次一条都没有写入")));
            }
        }
        return failures;
    }

    /**
     * 整类回退时把已经写过的 {@code APPLIED} 行撤回：字节被丢弃，台账不许还留着「已落地」。
     *
     * <p>留着那行的后果比丢字节更糟——报表会显示这条路走通了，而下一次读它的人（验收、误杀判定、
     * 启动摘要）会拿这条记录当证据。
     */
    private static LedgerEntry withdrawnEntry(LedgerEntry applied, String causeCode) {
        return new LedgerEntry(applied.mixinClass(), applied.annotation(), applied.kind(),
                applied.targetClass(), applied.targetMember(), applied.at(), applied.slice(),
                Status.REFUSED, LedgerCodes.INJECTION_CLASS_ROLLED_BACK, applied.site(),
                "这条已匹配 " + applied.site() + " 并写出候选字节，但同一个类里另一条注入的要求没满足（"
                        + causeCode + "），本类整类回退，因此这一条也没有写入",
                applied.owner());
    }

    /**
     * 这条计划要求<b>至少</b>匹配几处：{@code require} 优先；没写 {@code require} 而写了 {@code expect} 时用
     * {@code expect}（正匹配下界）；两者都没有就用配置里的 {@code defaultRequire}（上游缺省 0）。
     *
     * <p>此前 {@code expect} 只进计划、不参与判定，于是作者写 {@code expect = 2} 而我们落 1 处甚至 0 处
     * 都不报错——「注解上的断言被我们静默丢掉」，正是「不唯一不许静默」要防的那一类。
     */
    private static int requirementOf(InjectionPlan plan, int defaultRequire) {
        return countBounds(plan.require(), plan.expect(), plan.allow(), defaultRequire)[0];
    }

    /**
     * 计数判据的<b>唯一实现</b>：{@code require} 是下界、{@code allow} 是上界、{@code expect} 是「正好这么多处」。
     *
     * <p>三者在注解上是三条独立断言，上游 javadoc 分别写成「至少」「至多」「断言此处应当有几次匹配，
     * 写了 require/allow 时以它们为准」。返回 {@code [下界, 上界]}，上界为 {@code -1} 表示不限。
     *
     * <p>注入器族（{@link InjectionPlan}）与实参族（{@code ArgPlan}）都从这里取判定，避免两族各写一份
     * 上下界算法——那种漂移在报表上表现为「同一个 allow 在两个注解上结论不同」，最难查。
     */
    /**
     * 下界是从哪儿来的：注解上写的 {@code require}、注解上写的 {@code expect} 断言，还是配置的
     * {@code defaultRequire}。
     *
     * <p>只写「下界是 2」读的人还得回头翻配置；而「下界是 2 而它来自配置」与「来自注解」是两种完全不同的
     * 现场——前者要改 mixin 配置，后者要改模组。与 {@link #countBounds} 取同一份优先级，两处各写一遍就会
     * 出现「数字按注解、来源按配置」的自相矛盾行。
     */
    private static String boundSource(OptionalInt require, OptionalInt expect, int defaultRequire) {
        if (require.isPresent()) {
            return "ANNOTATION";
        }
        if (!expect.isEmpty()) {
            return "EXPECT";
        }
        return "CONFIG(default=" + defaultRequire + ")";
    }

    private static int[] countBounds(
            OptionalInt require, OptionalInt expect, OptionalInt allow, int defaultRequire) {
        return dev.unimute.inject.arg.CountRequirement.bounds(require, expect, allow, defaultRequire);
    }

    /**
     * 越界时该报哪个码：下界不足且写了 {@code require} → {@code REQUIRE_COUNT_UNMET}；上界超出且写了
     * {@code allow} → {@code ALLOW_COUNT_EXCEEDED}；其余都是 {@code expect} 断言的落差 → {@code EXPECT_COUNT_MISMATCH}。
     */
    /**
     * 计数不符的三种结局码：下界不足（注解的 {@code require}，或配置的 {@code defaultRequire}）、
     * 上界超出（{@code allow}）、{@code expect} 断言的落差。
     *
     * <p>实参族要按这三个码判「这次是不是计数不符」，才能照注入点族那条规矩整类回退：计数是上游的硬失败，
     * 本类一条都不许写出去。判据本身仍是 {@link #countCode}，这里只是它的三种取值，不另立语义。
     */
    private static final java.util.Set<String> COUNT_REFUSAL_CODES = java.util.Set.of(
            dev.unimute.failure.Refusals.MIXIN_REQUIRE_COUNT_UNMET,
            LedgerCodes.INJECTION_ALLOW_COUNT_EXCEEDED,
            LedgerCodes.INJECTION_EXPECT_COUNT_MISMATCH);

    private static String countCode(
            boolean below, OptionalInt require, OptionalInt expect, OptionalInt allow) {
        if (below) {
            // 下界不足只有两种来源：注解自己写的 require，或上一层的 defaultRequire。两者都是
            // 「要求的处数没到」，同一个码；只有当作者写的是 expect 断言时才是另一件事。
            boolean requireLike = require.isPresent() || expect.isEmpty();
            return requireLike
                    ? dev.unimute.failure.Refusals.MIXIN_REQUIRE_COUNT_UNMET
                    : LedgerCodes.INJECTION_EXPECT_COUNT_MISMATCH;
        }
        return allow.isPresent()
                ? LedgerCodes.INJECTION_ALLOW_COUNT_EXCEEDED
                : LedgerCodes.INJECTION_EXPECT_COUNT_MISMATCH;
    }

    /**
     * 计数要求核对：{@code require} 是下界、{@code allow} 是上界、{@code expect} 是「正好这么多处」。
     *
     * <p>三者在注解上是三条<b>独立断言</b>（{@code @Inject}/{@code @Redirect}/{@code @ModifyConstant} 的
     * javadoc 分别写成「至少」「至多」「断言此处应当有几次匹配」），所以三种越界给三个码：
     * 「少于作者要的」与「多于作者允许的」在报表上必须分得开——前者功能缺失，后者是我们在同一个方法里
     * 多改了指令，后者更危险。
     */
    private static Optional<LedgerEntry> countViolation(InjectionPlan plan, int landed, int defaultRequire) {
        return countViolation(plan, landed, defaultRequire, "");
    }

    /**
     * 同上，另把「一处都没匹配」的**机制**写进 detail。
     *
     * <p>机制只是原因，不占码位：同一行挂两枚码（{@code MIXIN_REQUIRE_COUNT_UNMET} 加
     * {@code AT_TARGET_ABSENT_IN_METHOD}）会把一次落空在报表里数两遍，而码位该回答的是「结局是什么」这一件事。
     */
    private static Optional<LedgerEntry> countViolation(
            InjectionPlan plan, int landed, int defaultRequire, String mechanism) {
        return countViolation(
                new CountSubject(plan.sourceRef().mixinClass(), plan.sourceRef().annotation(),
                        plan.kind().name(), plan.targetClass(), plan.targetSelector(),
                        plan.at().map(InjectionPoint::describe).orElse(""),
                        plan.slice().map(dev.unimute.inject.arg.Slice::describe).orElse(""),
                        plan.require(), plan.expect(), plan.allow()),
                landed, defaultRequire, mechanism);
    }

    /**
     * 实参族取<b>同一份</b>判决：{@code @ModifyArg} 一族的配置级下界（{@code injectors.defaultRequire}）
     * 此前没有任何一处读过——注解级的 {@code require}/{@code expect} 由 {@code ArgPointResolver} 判，
     * 而配置级下界只有装配层知道，于是「配置要求 2 处、只落 1 处」被记成 APPLIED。
     *
     * <p>不另写判据：上下界算法、越界码、理由文字全在 {@link #countViolation(CountSubject, int, int, String)}
     * 一处。两族各写一份，报表上就会出现「同一个 defaultRequire 在两个注解上结论不同」，那是最难查的一种漂移。
     */
    private static Optional<LedgerEntry> countViolation(
            PlannedArg planned, int landed, int defaultRequire, String mechanism) {
        ArgPlan plan = planned.plan();
        return countViolation(
                new CountSubject(planned.mixinClass(), plan.annotation(), plan.kind().name(),
                        plan.targetClass(), plan.targetSelector(), plan.at().describe(), sliceOf(plan),
                        plan.require(), plan.expect(), plan.allow()),
                landed, defaultRequire, mechanism);
    }

    private static Optional<LedgerEntry> countViolation(
            CountSubject subject, int landed, int defaultRequire, String mechanism) {
        int[] bounds = countBounds(subject.require(), subject.expect(), subject.allow(), defaultRequire);
        int least = bounds[0];
        int most = bounds[1];
        boolean below = landed < least;
        boolean above = most >= 0 && landed > most;
        if (!below && !above) {
            return Optional.empty();
        }
        String code = countCode(below, subject.require(), subject.expect(), subject.allow());
        String bound = below ? "至少 " + least + " 处" : "至多 " + most + " 处";
        // 作者要的处数与实际落到的处数都要以「原文形态」进这一行：只写「数量不符」时，读日志的人
        // 得回头去数目标方法里有几条指令才能知道差多少，而那条路径正是他打不开的地方。
        String counts = below
                ? "（require=" + least + " matched=" + landed + " source="
                        + boundSource(subject.require(), subject.expect(), defaultRequire) + "）"
                : "";
        return Optional.of(new LedgerEntry(subject.mixinClass(), subject.annotation(),
                subject.kind(), subject.targetClass(), subject.selector(),
                subject.at(),
                subject.slice(),
                Status.REFUSED, code, landed + "/" + (below ? least : most),
                subject.annotation() + " 要求" + bound + "匹配，实际落到 " + landed
                        + " 处" + counts + "；上游对计数不符是硬失败，本类这次一条都没有写入"
                        + (mechanism.isEmpty() ? "" : "；" + mechanism)));
    }

    /**
     * 零匹配是不是「上游允许的缺席」：要求是 0，而拒绝理由<b>只有</b>「注入点一处都没匹配」。
     *
     * <p>只认这一个码。处理器不存在、描述符不对、形状不支持这些都不是「匹配数不够」，
     * 把它们一起放行等于用一个宽容名额盖住真实缺陷。
     */
    /**
     * {@code @Redirect} 的落点身份。**全同才算冲突**——只要有一项不同，就是两条合法的不同注入。
     *
     * <p>为什么键里必须带 {@code slice}、{@code ordinal}、{@code shift}/{@code by}、{@code opcode}：
     * 两条 redirect 各自限定在不同 slice 里、或用不同 ordinal 打不同落点，都是合法写法；
     * 少带一项就会把合法注入判成冲突，那是误杀。
     *
     * <p>为什么不用指令序号：注入是逐条计划顺序改字节的，第二条计划拿到的是第一条改过的指令表，
     * 绝对序号跨计划不可比——用序号比会得出「不同落点」的假结论，比不判更糟。
     */
    static String redirectLandingKey(InjectionPlan plan) {
        String body = plan.targetClass() + "#" + plan.targetSelector();
        InjectionPoint at = plan.at().orElse(null);
        if (at == null) {
            return body + "|无注入点";
        }
        return body
                + "|" + at.kind()
                + "|" + at.target().orElse("")
                + "|" + plan.slice().map(dev.unimute.inject.arg.Slice::describe).orElse("整方法")
                + "|ordinal=" + (at.ordinal().isPresent() ? String.valueOf(at.ordinal().getAsInt()) : "any")
                + "|shift=" + at.shift().map(Enum::name).orElse("NONE")
                + "|by=" + (at.shiftAmount().isPresent() ? String.valueOf(at.shiftAmount().getAsInt()) : "0")
                + "|opcode=" + (at.opcode().isPresent() ? String.valueOf(at.opcode().getAsInt()) : "any");
    }

    /** 某个落点上主副本的计划键：被合并掉的那条要映射到它（{@code mixinClass#handler}）。 */
    private static String mergePrimaryOf(
            dev.unimute.plan.InjectionMerge.Outcome mergeOutcome, InjectionPlan dropped, List<InjectionPlan> kept) {
        String landing = redirectLandingKey(dropped);
        for (dev.unimute.plan.InjectionMerge.Candidate survivor : mergeOutcome.survivors()) {
            if (survivor.landingKey().equals(landing)) {
                return survivor.owner();
            }
        }
        return "";
    }

    /**
     * 落点裁定落成台账行：别名（双持）/ 败者（玩家已选）/ 未决（真冲突且还没选）/ 比不出来（加载器缺陷）。
     *
     * <p>{@code Single} 返回空——那条计划照常变换，它的落点账由变换自己记。
     */
    private Optional<LedgerEntry> landingRow(
            InjectionPlan plan, Optional<LandingArbitration.Decision> listed) {
        // 空 = 这个落点只有它一条，照常变换；不是「判不了」，所以用 Optional 表达而不是 null 守卫。
        return listed
                .filter(decision -> !(decision.outcome() instanceof LandingArbitration.Single))
                .map(decision -> landingRow(plan, decision));
    }

    private LedgerEntry landingRow(InjectionPlan plan, LandingArbitration.Decision decision) {
        if (decision.outcome() instanceof LandingArbitration.Alias alias) {
            return new LedgerEntry(plan.sourceRef().mixinClass(), plan.sourceRef().annotation(),
                    plan.kind().name(), plan.targetClass(), plan.targetSelector(),
                    plan.at().map(InjectionPoint::describe).orElse(""),
                    plan.slice().map(dev.unimute.inject.arg.Slice::describe).orElse(""),
                    Status.APPLIED, "", "",
                    "一份代码两个名字（" + decision.note() + "）：本条处理器与 "
                            + alias.primary().planKey() + " 的代码相同（" + alias.primary().codeDigest()
                            + "），只保留主副本那一份方法体，本条不重复写字节；API 名 "
                            + plan.sourceRef().mixinClass() + "#" + plan.handler() + " 映射到主副本的宿主成员");
        }
        if (decision.outcome() instanceof LandingArbitration.Skip skip) {
            String fingerprint = decision.conflict().map(LandingArbitration.Conflict::fingerprint).orElse("");
            return new LedgerEntry(plan.sourceRef().mixinClass(), plan.sourceRef().annotation(),
                    plan.kind().name(), plan.targetClass(), plan.targetSelector(),
                    plan.at().map(InjectionPoint::describe).orElse(""),
                    plan.slice().map(dev.unimute.inject.arg.Slice::describe).orElse(""),
                    Status.SKIPPED, LedgerCodes.INJECT_LANDING_PLAYER_CHOSEN,
                    "kept=" + skip.survivor().planKey() + " fingerprint=" + fingerprint,
                    tagged(LedgerCodes.INJECT_LANDING_PLAYER_CHOSEN,
                            "落点 " + LandingArbitration.landingKey(plan) + " 上两条注入的代码不同，玩家选择保留 "
                                    + skip.survivor().planKey() + "（fingerprint=" + fingerprint + " chose="
                                    + skip.survivor().planKey() + "，选择已落盘，下次启动不再问同一个问题）；"
                                    + "本条不写字节——被取代的那一侧如果照写，同一个落点会有两份互斥的注入"));
        }
        if (decision.outcome() instanceof LandingArbitration.Undecided undecided) {
            return refused(plan, LedgerCodes.INJECT_LANDING_CONFLICT,
                    "落点 " + undecided.conflict().landingKey() + " 上两条注入的代码不同（"
                            + undecided.conflict().reason() + "），而玩家还没有选择（fingerprint="
                            + undecided.conflict().fingerprint() + "，两侧 "
                            + undecided.conflict().first().planKey() + " / "
                            + undecided.conflict().second().planKey() + "）。加载器不替玩家挑边，"
                            + "也不允许两份都写：有选择界面时先问玩家，选择落盘后按存活集合重建计划");
        }
        LandingArbitration.Uncomputable uncomputable = (LandingArbitration.Uncomputable) decision.outcome();
        return refused(plan, Refusals.INJECT_LANDING_COMPARISON_FAILED,
                "落点 " + LandingArbitration.landingKey(plan) + " 上两条注入的代码比不出来：" + uncomputable.reason()
                        + "。这是加载器这边的判据缺陷（不是模组写错），按「不确定时默认拒绝」停下");
    }

    /**
     * 零匹配那条跳过记录要把定位期算出来的数字带上：命中几处、声明的 ordinal 是几。
     *
     * <p>只写「一处都没匹配」的话，读台账的人无法区分「这个方法里本来就没有这个常量」与「有 2 处、
     * 但 ordinal=5 越过它们」——后者是模组写错，前者可能是我们的判据偏了，修复动作完全相反。
     */
    private static String zeroMatchReasons(TransformResult result) {
        if (!(result instanceof TransformResult.Rejected rejected)) {
            throw new IllegalStateException("只有「定位期拒绝」才谈得上零匹配，收到 " + result);
        }
        return rejected.rejections().stream()
                .map(rejection -> rejection.reason())
                .collect(java.util.stream.Collectors.joining("；"));
    }

    /**
     * 一处都没匹配、而计数下界大于 0：结局是**计数不足**，不是「缺席被宽容」。
     *
     * <p>两条轴不许混：宽不宽容只看下界（{@code require} / {@code expect} / 配置的 {@code defaultRequire}），
     * 与「零匹配」这件事本身无关。下界大于 0 时上游是硬失败；此前这种情形会落到定位期的
     * {@code AT_TARGET_ABSENT_IN_METHOD} 上，读的人分不出「我们要求 2 处、一处都没找到」与
     * 「没要求、本来就可以没有」——而这正是玩家要问的那句话。
     *
     * <p>配置级下界（{@code defaultRequire}）与注解级 {@code require} 走同一枚码：都是「要求的处数没到」，
     * 来源不同不是两种结局。机制写进 detail，不另立码。
     */
    private static Optional<LedgerEntry> zeroMatchBelowBound(
            InjectionPlan plan, int defaultRequire, TransformResult result) {
        if (!(result instanceof TransformResult.Rejected rejected)) {
            return Optional.empty();
        }
        boolean onlyAbsent = rejected.rejections().stream()
                .allMatch(rejection -> rejection.code() == TransformRejectionCode.AT_TARGET_ABSENT_IN_METHOD);
        if (!onlyAbsent) {
            return Optional.empty();
        }
        return countViolation(plan, 0, defaultRequire,
                "注入点在 " + plan.targetSelector() + " 里一处都没匹配（机制：AT_TARGET_ABSENT_IN_METHOD，"
                        + "它只是原因，不另占码位）；定位期算出来的理由：" + zeroMatchReasons(result));
    }

    private static boolean zeroMatchTolerated(InjectionPlan plan, int defaultRequire, TransformResult result) {
        if (requirementOf(plan, defaultRequire) != 0 || !(result instanceof TransformResult.Rejected rejected)) {
            return false;
        }
        return rejected.rejections().stream()
                .allMatch(rejection -> rejection.code() == TransformRejectionCode.AT_TARGET_ABSENT_IN_METHOD);
    }

    private List<LedgerEntry> ledgerFor(
            List<InjectionPlan> plans,
            TransformResult result,
            String phase,
            Map<String, List<String>> mergeRenames) {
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
                        Status.APPLIED, "", site, phase + " 写入 " + landingOf(plan)
                                + overrideNote(plan)
                                + renameNotes(mergeRenames.getOrDefault(plan.sourceRef().mixinClass(),
                                        List.of()))));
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
                // CAPTURE_FAILSOFT 的模组明说「签名对不上就跳过」（上游打印警告、继续加载）。把它记成
                // REFUSED 等于把照上游写对的模组判死，所以这一档在台账上是 SKIPPED——行还是一条，
                // 理由里仍写着哪一处对不上，只是不把整件制品算进拒绝。
                Status status = plan.locals() == LocalsCapture.CAPTURE_FAILSOFT
                        ? Status.SKIPPED
                        : Status.REFUSED;
                out.add(new LedgerEntry(plan.sourceRef().mixinClass(), plan.sourceRef().annotation(),
                        plan.kind().name(), plan.targetClass(), plan.targetSelector(),
                        plan.at().map(InjectionPoint::describe).orElse(""),
                        plan.slice().map(dev.unimute.inject.arg.Slice::describe).orElse(""),
                        status, match.code().name(), "", match.reason()));
            }
        }
        return out;
    }

    /**
     * 把实参族用到的<b>实例</b>处理器合进宿主类。
     *
     * <p>为什么必须合：{@code @ModifyArg} 一族的处理器写在 Mixin 类里，可能是实例方法。上游的语义是
     * 「Mixin 的成员就是目标类的成员」——合入之后调用点压进去的 {@code this} 是宿主实例，处理器读到的
     * {@code @Shadow} 字段也就是宿主的字段。跨类直接调一个 Mixin 实例做不到这件事：那个实例身上没有宿主的
     * 任何状态。合入之后 {@code ArgTransform} 里既有的 {@code ALOAD 0 + INVOKESPECIAL host.handler}
     * 那条路就成立了，不需要为实参族再写一套调用形态。
     *
     * <p>静态处理器不合：跨类 {@code INVOKESTATIC} 本来就是合法形态，搬进宿主只会多一份字节。
     *
     * <p>合不进去时按缺口处理（带码 + 理由进台账，这一条不落地），同一类的其余声明照常加载——
     * 合入失败的理由可能是我们的依赖树走不全，那不是模组写错注解。
     */
    private Map<String, ArgMerge> mergeArgHandlers(
            Map<String, List<PlannedArg>> argByDeclaring,
            Map<String, byte[]> hosts,
            HandlerTable handlers,
            Map<String, byte[]> mixinBytes,
            TargetNameTranslation translation,
            List<LedgerEntry> ledger) {
        Map<String, ArgMerge> merges = new TreeMap<>();
        for (Map.Entry<String, List<PlannedArg>> entry : argByDeclaring.entrySet()) {
            String hostInternal = entry.getKey();
            Map<String, List<String>> byMixin = new TreeMap<>();
            for (PlannedArg planned : entry.getValue()) {
                if (!hasRewrite(planned.plan().kind())) {
                    // 这个族本层没有改写实现：处理器搬进宿主也不会有人调它，宿主字节却被改了——
                    // 台账写着「定位到了、没实现」，下游拿到的是一份被改过的类。合入这一步就不该发生。
                    continue;
                }
                String member = planned.plan().handler().member();
                handlers.find(planned.mixinClass(), member)
                        .filter(handler -> !handler.isStatic())
                        .ifPresent(handler -> byMixin
                                .computeIfAbsent(planned.mixinClass(), unused -> new ArrayList<>())
                                .add(member));
            }
            byte[] host = hosts.get(hostInternal);
            Map<String, HandlerMethod> mergedHandlers = new TreeMap<>();
            Set<String> pairs = new TreeSet<>();
            Map<String, String[]> failures = new TreeMap<>();
            for (Map.Entry<String, List<String>> mixinEntry : byMixin.entrySet()) {
                byte[] mixin = mixinBytes.get(mixinEntry.getKey());
                if (mixin == null) {
                    failures.put(mixinEntry.getKey(), new String[] {LedgerCodes.HANDLER_OWNER_UNAVAILABLE,
                            "处理器表里没有 Mixin 类 " + mixinEntry.getKey() + " 的字节码，实例处理器无法合入宿主"});
                    continue;
                }
                MixinMerge.Result merged = MixinMerge.mergeHandlers(host, hostInternal, mixin, mixinEntry.getValue(),
                        mixinBytes, Set.of(), hosts,
                        key -> translation
                                .translateMember(hostKey(mixinEntry.getKey()), hostInternal, key)
                                .orElse(key),
                        unused -> { });
                if (merged instanceof MixinMerge.Applied applied) {
                    host = applied.hostBytes();
                    mergedHandlers.putAll(applied.handlers());
                    pairs.add(hostInternal + "#" + mixinEntry.getKey());
                } else {
                    MixinMerge.Refused refused = (MixinMerge.Refused) merged;
                    failures.put(mixinEntry.getKey(), new String[] {refused.code().name(), refused.reason()});
                }
            }
            if (!mergedHandlers.isEmpty()) {
                merges.put(hostInternal, new ArgMerge(host, mergedHandlers, pairs));
            }
            if (failures.isEmpty()) {
                continue;
            }
            List<PlannedArg> kept = new ArrayList<>();
            for (PlannedArg planned : entry.getValue()) {
                String[] failure = failures.get(planned.mixinClass());
                if (failure == null) {
                    kept.add(planned);
                    continue;
                }
                ArgPlan plan = planned.plan();
                ledger.add(new LedgerEntry(planned.mixinClass(), plan.annotation(), plan.kind().name(),
                        plan.targetClass(), plan.targetSelector(), plan.at().describe(), sliceOf(plan),
                        Status.REFUSED, failure[0], "", failure[1]));
            }
            entry.getValue().clear();
            entry.getValue().addAll(kept);
        }
        return merges;
    }

    /**
     * 一个宿主类上「实参族合入实例处理器」的产物，尚未并入交付。
     *
     * <p>单独成一份的原因见 {@code run} 里的调用点：合入本身已经改了宿主字节，而属不属实的判据是
     * 「这个宿主有没有任何一条注入真的写出去」，那要等落地之后才知道。
     *
     * @param bytes    合入之后的宿主字节
     * @param handlers 合入进宿主的成员：键为 {@code Mixin类#成员}，供 {@code MergedHandlerLookup} 用
     * @param pairs    {@code 宿主#Mixin类}：本类已经合过这个 Mixin，后续 {@code transformClass} 不许再合一遍
     */
    private record ArgMerge(byte[] bytes, Map<String, HandlerMethod> handlers, Set<String> pairs) {}

    /**
     * 本层有没有这个注解族的字节码改写实现。
     *
     * <p>只对 {@code @ModifyArgs} 为否：它要 {@code org/spongepowered/…/invoke/arg/Args} 一族垫片。
     *
     * <p>写成谓词而不是两处 {@code kind == MODIFY_ARGS}：合入实例处理器与落地改写都要问「这个族会不会真的
     * 写字节」，两处各写一遍，将来新增一个未实现的族时必有一处漏改；而漏在合入那一侧的后果不是「少一条注入」
     * ——宿主类会被改过（处理器搬进去了）、台账写着 {@code LOCATED}，下游拿到一份被改却没注入的字节。
     */
    private static boolean hasRewrite(ArgKind kind) {
        return kind != ArgKind.MODIFY_ARGS;
    }

    /**
     * 一条实参族计划的完整落地：定位 → 找处理器 → 改写字节码。
     *
     * <p>定位与改写分成两步是为了让拒绝码指向真正的那一环：注入点找不到是 {@code ARG_POINT_UNMATCHED}
     * 一类，处理器形状不对是 {@code ARG_HANDLER_DESCRIPTOR_MISMATCH} 一类，两者混成一个码就查不出方向。
     */
    private ClassTransform applyArgPlan(
            PlannedArg planned, byte[] host, HandlerLookup handlers, Map<String, byte[]> classTable,
            int defaultRequire) {
        ArgPlan plan = planned.plan();
        if (isIndexSkeleton(host)) {
            return new ClassTransform(null, List.of(new LedgerEntry(planned.mixinClass(), plan.annotation(),
                    plan.kind().name(), plan.targetClass(), plan.targetSelector(), plan.at().describe(),
                    sliceOf(plan), Status.REFUSED, LedgerCodes.HOST_BYTES_INDEX_SKELETON, "",
                    "目标类 " + plan.targetClass() + " 的字节来自索引 jar：非 abstract 方法都没有 Code 属性，"
                            + "往里写注入等于给一份装不了的类加代码；注入需要真实客户端 jar 的字节")));
        }
        // `@ModifyArgs` 没有改写实现（它要 `org/spongepowered/…/invoke/arg/Args` 一族垫片，本层没有）。
        // 判据必须落在**这里**而不是落到改写器里靠断言兜：断言抛出来是 `[INTERNAL_DEFECT]`、exit 3，
        // 既不进拒绝码表也不进缺口台账——等于这件事从统计里消失了（sodium 那发就是这么消失的）。
        // 带码的降级才是可读的：目标已定位、我们没实现，玩家少一处功能但看得到一行。
        if (!hasRewrite(plan.kind())) {
            return new ClassTransform(null, List.of(new LedgerEntry(planned.mixinClass(), plan.annotation(),
                    plan.kind().name(), plan.targetClass(), plan.targetSelector(), plan.at().describe(),
                    sliceOf(plan), Status.LOCATED, LedgerCodes.ARG_TRANSFORM_UNIMPLEMENTED, "",
                    "@" + plan.annotation() + " 的注入点已定位，但本层没有对应的字节码改写"
                            + "（缺 Args 一族垫片）；不许当成已应用，也不许抛内部异常")));
        }
        LedgerEntry located = resolveArgPlan(planned, host);
        if (located.status() != Status.LOCATED) {
            return new ClassTransform(null, List.of(located));
        }
        Optional<HandlerMethod> handler = handlers.find(planned.mixinClass(), plan.handler().member());
        if (handler.isEmpty()) {
            return new ClassTransform(null, List.of(new LedgerEntry(planned.mixinClass(), plan.annotation(),
                    plan.kind().name(), plan.targetClass(), plan.targetSelector(), plan.at().describe(),
                    sliceOf(plan), Status.REFUSED, LedgerCodes.HANDLER_ABSENT, "",
                    "Mixin 类 " + planned.mixinClass() + " 里没有处理器 " + plan.handler().member())));
        }
        ArgResolveResult resolved = argResolver.resolve(plan, host);
        List<ArgPoint> points = ((ArgResolveResult.Resolved) resolved).points();
        TransformResult result = ArgTransform.apply(host, plan, points, handler.get(), classTable);
        if (result instanceof TransformResult.Transformed transformed) {
            // 落地的最后一道闸是**两族共用**的计数判决：注解上的 require/expect、配置级的 defaultRequire、
            // 以及 allow 上限，全部走 countViolation 那一份 countBounds。此前这里只核 allow，
            // 于是「配置要求 2 处、只落 1 处」被记成 APPLIED——模组少了功能，台账写着做完了。
            Optional<LedgerEntry> countRefusal = countViolation(planned, points.size(), defaultRequire, "");
            if (countRefusal.isPresent()) {
                return new ClassTransform(null, List.of(countRefusal.get()));
            }
            return new ClassTransform(transformed.bytes(), List.of(new LedgerEntry(
                    planned.mixinClass(), plan.annotation(), plan.kind().name(), plan.targetClass(),
                    plan.targetSelector(), plan.at().describe(), sliceOf(plan), Status.APPLIED, "",
                    points.get(0).describe(),
                    "@" + plan.annotation() + " 改写了 " + points.size() + " 处（" + plan.handler().member() + "）")));
        }
        TransformRejection first = ((TransformResult.Rejected) result).rejections().get(0);
        return new ClassTransform(null, List.of(new LedgerEntry(planned.mixinClass(), plan.annotation(),
                plan.kind().name(), plan.targetClass(), plan.targetSelector(), plan.at().describe(),
                sliceOf(plan), Status.REFUSED, first.code().name(), "", first.reason())));
    }

    private LedgerEntry resolveArgPlan(PlannedArg planned, byte[] host) {
        ArgPlan plan = planned.plan();
        String at = plan.at().describe();
        String slice = sliceOf(plan);
        if (host == null) {
            return new LedgerEntry(planned.mixinClass(), plan.annotation(), plan.kind().name(), plan.targetClass(),
                    plan.targetSelector(), at, slice, Status.REFUSED, LedgerCodes.TARGET_CLASS_ABSENT, "",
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
                plan.targetSelector(), at, slice, Status.LOCATED, LedgerCodes.ARG_TRANSFORM_UNIMPLEMENTED, site,
                "@" + plan.annotation() + " 的注入点已定位，但本层还没有对应的字节码改写；不许当成已应用");
    }

    /**
     * 台账上的「经覆写关系落地」一行：只在计划的选择器与落地成员不是同一个名字时出现。
     *
     * <p>这是本项目口径里「我们做了一个选择就必须写出来」的直接实现——按覆写关系把注入落到实现类上
     * 不是静默少做，但它同样是我们的判断，玩家与下一个维护者都该在台账里看到它。
     */
    /** 这次合入给这个 Mixin 的成员加过的前缀，逐条挂在台账那一行后面（改名是我们做的选择，必须可见）。 */
    private static String renameNotes(List<String> renames) {
        return renames.isEmpty() ? "" : "；" + String.join("；", renames);
    }

    private static String overrideNote(InjectionPlan plan) {
        if (plan.selector().equals(plan.targetSelector())) {
            return "";
        }
        if (SrgMemberProjection.hasSrgPrefix(plan.selector())) {
            // SRG 名（Forge 制品的常态）：差值来自成员级投影，不是覆写归位，也不是裸名展开。
            return "；member-projection selector=" + plan.selector() + " -> " + plan.targetSelector()
                    + " in " + plan.targetClass();
        }
        if (plan.selector().indexOf('(') < 0) {
            // 裸名（不带描述符）：这个差值来自「按名字展开成具体重载」，不是覆写归位。
            // 台账上必须分得开——前者是模组没写描述符、我们挑了哪个；后者是我们把落点挪到了声明者。
            return "；bare-name selector=" + plan.selector() + " -> " + plan.targetSelector()
                    + " in " + plan.targetClass();
        }
        return "；via override relation selector=" + plan.selector() + " -> " + plan.targetSelector()
                + " in " + plan.targetClass();
    }

    /**
     * 实参族<b>拒绝</b>码 → 台账码。只有一枚要改，因为它已经不是台账里的码。
     *
     * <p>{@code ArgRefusalCode.TARGET_METHOD_ABSENT} 与「名字+描述符在宿主里不命中」是同一个事实，
     * 主 2026-12-01 裁定只记 {@link LedgerCodes#TARGET_MEMBER_UNRESOLVED}、不再单立码（{@code 84147eb0b}
     * 已把那枚台账码注销）。只注销常量而不改产出点，报表里就会出现一枚「未登记码」——按码聚合时那条
     * 真实缺失会掉进「其它」，而台账看起来一切正常。
     */
    private static String ledgerCodeOf(ArgRefusalCode code) {
        return switch (code) {
            case TARGET_METHOD_ABSENT -> LedgerCodes.TARGET_MEMBER_UNRESOLVED;
            default -> code.name();
        };
    }

    /** 注入族拒绝码 → 台账码；同上，只有「目标方法不命中」这一枚要并进成员级的码。 */
    private static String ledgerCodeOf(InjectionRejectionCode code) {
        return switch (code) {
            case TARGET_METHOD_ABSENT -> LedgerCodes.TARGET_MEMBER_UNRESOLVED;
            default -> code.name();
        };
    }

    /**
     * 实参族缺口事实 → 台账码：翻译表只有一份，在 {@code arg/ArgLedgerCodes}（含分栏口径说明）。
     *
     * <p>这里只委派，不另写一份 switch——两份表各改一次就会静默分叉。{@link ArgGapCode} 每一枚
     * 各给自己的台账码（选择器与 {@code @At.target} 两处、各两枚），报表按码聚合时才分得出
     * 「量词/正则没实现」与「不带描述符没实现」、以及「缺的是哪一侧的匹配器」；混成一个码，
     * 修掉一种之后剩下的那种就从数字里消失了。那张表也用 switch 而不是查表：将来
     * {@link ArgGapCode} 加一枚，编译期就会逼着我们给它一个台账码，而不是让新缺口静默落进
     * 「其它」栏（AGENTS.md「码表是唯一入口」）。
     */
    private static String ledgerCodeOf(ArgGapCode code) {
        return dev.unimute.inject.arg.ArgLedgerCodes.of(code);
    }

    /**
     * 成员选择器换到宿主命名空间：Forge 制品的选择器写的是 SRG 名（{@code m_12345_} / {@code f_118468_}），
     * 而宿主索引用的是另一套名字。投影入口由装配方注入（{@link TargetNameTranslation#translateMember}），
     * 数据来自 L3 的 {@link HostSrgMappings}——**本包不读第二份映射表**。
     *
     * <p>翻不了就带码拒绝，不许接着按字面量查：那会把「我们的对照表没覆盖」记成「模组声明的成员不存在」，
     * 而那正是 AGENTS.md 里「假缺口比真缺口更贵」要防的方向。
     */
    private List<InjectionPlan> projectMember(
            TargetNameTranslation translation, String hostInternal, InjectionPlan plan, List<LedgerEntry> ledger) {
        Optional<String> projected = translation.translateMember(
                hostKey(plan.sourceRef().mixinClass()), hostInternal, plan.targetSelector());
        if (projected.isPresent()) {
            return List.of(projected.get().equals(plan.targetSelector())
                    ? plan
                    : retargetMember(plan, hostInternal, projected.get()));
        }
        if (SrgMemberProjection.hasSrgPrefix(plan.targetSelector())) {
            ledger.add(refused(plan, LedgerCodes.MEMBER_PROJECTION_UNAVAILABLE,
                    "成员选择器 " + plan.targetSelector() + " 是 SRG 名，而宿主索引用的是另一套名字；"
                            + "成员级投影没有给出对照，因此没法定这个成员在宿主里存不存在。"
                            + "这不属于模组缺陷：是我们没把这张对照表接到注入路径上"));
            return List.of();
        }
        return List.of(plan);
    }

    private LedgerEntry parseRefusal(
            String mixinClass, String targetClass, String declaration, String code, String reason) {
        if (isPlatformClass(hostKey(targetClass))) {
            return new LedgerEntry(mixinClass, annotationOf(reason), "", targetClass, "", "", "",
                    Status.SKIPPED, LedgerCodes.TARGET_PROVIDED_BY_PLATFORM, "",
                    "目标 " + targetClass + " 由平台（JDK）提供，本加载器不改写 JDK 类，"
                            + "因此没有对这条声明做判定；解析期的 " + code + " 记在这里，不记成拒绝："
                            + declaration + ": " + reason);
        }
        return new LedgerEntry(mixinClass, annotationOf(reason), "", targetClass, "", "", "",
                Status.REFUSED, code, "", tagged(code, declaration + ": " + reason));
    }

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

    /**
     * 解析期就已经因为"清单里没有目标类"拒绝掉的条目，按目标类归属改判。
     *
     * <p>解析只看得到宿主清单，所以它在目标类不存在时先落一条拒绝；这里拿 Mixin 的 {@code @Pseudo}
     * 与目标类的包前缀把两种<b>合理跳过</b>分出来：平台类不是我们的缺口，可选目标本来就是可选的。
     */
    private static LedgerEntry reclassifyAbsentClass(LedgerEntry entry, Set<String> optionalMixins) {
        if (entry.status() != Status.REFUSED || !LedgerCodes.TARGET_CLASS_ABSENT.equals(entry.code())) {
            return entry;
        }
        if (isPlatformClass(hostKey(entry.targetClass()))) {
            return entry.withStatus(Status.SKIPPED, LedgerCodes.TARGET_PROVIDED_BY_PLATFORM,
                    "目标 " + entry.targetClass() + " 由平台（JDK）提供，不由宿主或任何参评集制品提供");
        }
        if (optionalMixins.contains(entry.mixinClass())) {
            return entry.withStatus(Status.SKIPPED, LedgerCodes.SKIPPED_OPTIONAL_TARGET,
                    "Mixin 用 @Pseudo 声明目标可以不存在，而目标 " + entry.targetClass()
                            + " 在宿主与参评集制品里都没有");
        }
        return entry;
    }

    private LedgerEntry skipped(InjectionPlan plan, String code, String detail) {
        return new LedgerEntry(plan.sourceRef().mixinClass(), plan.sourceRef().annotation(), plan.kind().name(),
                plan.targetClass(), plan.targetSelector(), plan.at().map(InjectionPoint::describe).orElse(""),
                plan.slice().map(dev.unimute.inject.arg.Slice::describe).orElse(""),
                Status.SKIPPED, code, "", tagged(code, detail));
    }

    /**
     * 这份宿主字节是不是「索引骨架」：类不是接口、也不是全抽象，却至少有一个非 abstract / 非 native 的方法
     * **没有 Code 属性**。
     *
     * <p>实测（`1.20.1-47.4.28-mojmap-*.jar`）：`SmithingTransformRecipe` 每个方法都是 0 条指令——索引 jar 只保
     * 签名与成员表。把它当可改写字节的后果是校验器报「Execution can fall off the end of the code」，
     * 而那条报错挂在宿主**自己的 {@code <init>}** 上，台账却写成 {@code INJECT_OUTPUT_BYTECODE_INVALID}，
     * 读的人会以为我们把字节写坏了。同一份写出器、同一个校验器，换成真实客户端字节（intermediary jar 的
     * `class_8060`）就是 APPLIED，所以判据是：**错在输入，不在改写，也不在校验**。
     */
    static boolean isIndexSkeleton(byte[] hostBytes) {
        // 空字节或非 class 文件由调用方在前面就带码拒掉了（TARGET_CLASS_ABSENT）；这里写成值而不是守卫：
        // 「不是 class」等价于「读不出骨架」，是判据的一部分。
        boolean readable = hostBytes != null && isClassFile(hostBytes);
        boolean[] skeleton = {false};
        if (readable) {
            scanForMissingCode(hostBytes, skeleton);
        }
        return skeleton[0];
    }

    private static void scanForMissingCode(byte[] hostBytes, boolean[] skeleton) {
        new ClassReader(hostBytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(
                    int access, String name, String descriptor, String signature, String[] exceptions) {
                if ((access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE)) != 0) {
                    return null;
                }
                return new MethodVisitor(Opcodes.ASM9) {
                    private boolean code;

                    @Override
                    public void visitCode() {
                        code = true;
                    }

                    @Override
                    public void visitEnd() {
                        if (!code) {
                            skeleton[0] = true;
                        }
                    }
                };
            }
        }, 0);
    }

    /** 平台类：JDK 自己的包前缀。这些类的字节码不在宿主与制品里，注入它们不是我们的缺口。 */
    private static boolean isPlatformClass(String hostInternal) {
        for (String prefix : List.of("java/", "javax/", "jdk/", "sun/", "com/sun/")) {
            if (hostInternal.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private static ClassOwner ownerOf(String targetClass, Map<String, ClassOwner> ownerByClass) {
        String internal = hostKey(targetClass);
        ClassOwner known = ownerByClass.get(internal);
        if (known != null) {
            return known;
        }
        return isPlatformClass(internal) ? ClassOwner.PLATFORM : ClassOwner.ABSENT;
    }

    /**
     * 哪些 Mixin 声明"目标可以不存在"。
     *
     * <p>字节码里可读的证据只有 {@code @Pseudo}：{@code mixins.json} 的 {@code required=false} 属于预检层
     * （{@code MixinConfig.required}），不在 Mixin 类字节码里。判据收在这一个函数，将来接 IR 的
     * {@code MixinClass.optional} 只改这里。
     */
    private static Set<String> optionalMixins(List<MixinSource> mixins) {
        Set<String> optional = new TreeSet<>();
        for (MixinSource mixin : mixins) {
            boolean pseudo = MixinScanner.scan(mixin.bytes()).classLevel().stream()
                    .anyMatch(annotated -> PSEUDO_DESCRIPTOR.equals(annotated.descriptor()));
            if (pseudo) {
                optional.add(mixin.className().replace('/', '.'));
            }
        }
        return optional;
    }

    /**
     * 一条计划为什么没落地，带上它归哪一条契约条款。
     *
     * <p>台账里的拒绝必须是可核对的：条款码（这一条违反/命中了哪条规矩）+ 证据形态（我们看到了什么）
     * + 探过哪些类型与成员（哪一段继承链、哪个方法的哪些指令与实参）。只给一句"不支持"，读的人无法判断
     * 是我们没做到还是模组写错了，也没法复核。
     */
    private LedgerEntry refused(InjectionPlan plan, String code, String detail) {
        return new LedgerEntry(plan.sourceRef().mixinClass(), plan.sourceRef().annotation(), plan.kind().name(),
                plan.targetClass(), plan.targetSelector(), plan.at().map(InjectionPoint::describe).orElse(""),
                plan.slice().map(dev.unimute.inject.arg.Slice::describe).orElse(""),
                Status.REFUSED, code, "", tagged(code, detail));
    }

    /**
     * 台账里的 slice 一栏：只在注解真的写了 slice 时才写描述。
     *
     * <p>"没写 slice"与"写了但读不懂"必须分开：前者是全方法，后者是拒绝。把前者的默认区间
     * （HEAD..TAIL）印成 slice，读者会以为模组限定了范围而我们求值成功——那是最容易误伤的那种谎。
     */
    static String sliceOf(ArgPlan plan) {
        return plan.sliceWritten() ? plan.slice().describe() : "";
    }

    /**
     * 每个台账码挂哪一条契约条款：<b>逐码显式登记，不按名字猜</b>。
     *
     * <p>此前这里是 {@code code.contains("TARGET_")} 的字符串试探，两个方向都错：跳过类缺口
     * （我们没实现这种选择器、继续加载）被挂上「不确定时默认拒绝」，而模组自己把注解写坏
     * （{@code AT_TARGET_MALFORMED}/{@code AT_TARGET_MISSING}）被挂上「我们的插槽代数不完备」。
     * 条款标签是读者复核这条判决的唯一抓手，猜错比空着更糟。
     *
     * <p>四族归属（主导者 2026-12-01 定）：
     * <ul>
     *   <li><b>目标类/成员解析不到</b> → {@code [CLS-005]}，恒定；我方视野不足还是模组声明错由<b>码与归因</b>承载，
     *       不由条款标签承载（CLS-005 自身两条用例已按 coverage 分开）。</li>
     *   <li><b>模组声明写坏 / 指名了不可能存在的东西</b> → {@code [CLS-032]}「模组声明缺陷不得折成加载器插槽不完备」。
     *       该条由主新增，<b>尚未落表</b>：在那之前这些行<b>不带标签</b>，不许拿 CLS-005 顶——CLS-005 说的是反话。</li>
     *   <li><b>我方缺陷（不是缺口）</b> → {@code [CLS-004]}：玩家文案已经把我方缺陷挂在 CLS-004 上，
     *       标签与正文说同一件事比换一个更精确的 id 重要（主 2026-12-01 定，主导者认可）。</li>
     *   <li><b>我们主动跳过的能力缺口</b>（不认识的选择器/切片形态） → <b>不带标签</b>：缺口不是拒绝，
     *       CLS-010 把拒绝记录绑到真实条款，而这些行是 {@code SKIPPED}。</li>
     * </ul>
     */
    private static final java.util.Map<String, String> CLAUSE_BY_CODE = java.util.Map.ofEntries(
            // 族一：目标类/成员解析不到（CLS-005 恒定）
            java.util.Map.entry(LedgerCodes.TARGET_CLASS_ABSENT, "[CLS-005]"),
            java.util.Map.entry(LedgerCodes.TARGET_MEMBER_UNRESOLVED, "[CLS-005]"),
            java.util.Map.entry(LedgerCodes.TARGET_MEMBER_AMBIGUOUS, "[CLS-005]"),
            java.util.Map.entry(LedgerCodes.TARGET_OVERRIDE_AMBIGUOUS, "[CLS-005]"),
            java.util.Map.entry(LedgerCodes.SHADOW_MEMBER_ABSENT, "[CLS-005]"),
            // 族三：我方缺陷（不是缺口），按证据形态三分法归因
            java.util.Map.entry(LedgerCodes.INJECT_PLAN_UNRESOLVED_AT_ARBITRATION, "[CLS-004]"));

    /**
     * 台账码 → 契约条款标签；表里没有的码<b>不带标签</b>（见 {@link #CLAUSE_BY_CODE} 的四族归属）。
     *
     * <p>返回空串是合法结局，不是漏配：族二与族四本来就该空着。
     */
    static String clauseTag(String code) {
        return CLAUSE_BY_CODE.getOrDefault(code, "");
    }

    /**
     * 台账 detail 的唯一拼装点：有标签就 {@code "<tag> <detail>"}，没有就原样返回 detail。
     *
     * <p>此前每个调用点自己写 {@code clauseTag(code) + " " + detail}，于是不带标签的行会多出一个
     * 前导空格——判决一样、字符串不一样，将来某个下游比较会因为一个空格对不上而无从解释。
     * 拼装只留这一处，格式由 {@code LedgerDetailFormatTest} 钉住。
     */
    static String tagged(String code, String detail) {
        String tag = clauseTag(code);
        return tag.isEmpty() ? detail : tag + " " + detail;
    }

    /**
     * 类名的规范键：去掉 {@code .class} 后缀、点换成斜杠，{@code $} 原样保留。
     *
     * <p><b>这是唯一一处建键</b>：宿主字节表、模组字节表与计划分组的键都从这里出。分开各写一份
     * {@code replace('.', '/')} 的后果不是「少一条结论」，而是同一个类在一边命中、另一边落空——
     * 表现成「预检说这个类在，注入说这个类不在」，而两边用的字面名字一模一样。
     */
    static String hostKey(String className) {
        String key = className.endsWith(".class") ? className.substring(0, className.length() - 6) : className;
        return key.replace('.', '/');
    }

    private static Map<String, byte[]> normalizeHosts(Map<String, byte[]> hostClasses) {
        Map<String, byte[]> normalized = new TreeMap<>();
        for (Map.Entry<String, byte[]> entry : hostClasses.entrySet()) {
            normalized.put(hostKey(entry.getKey()), entry.getValue());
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

    /**
     * 一条被核计数的声明。两族的计划类型不同（{@code InjectionPlan} / {@code ArgPlan}），但判决只看这几项，
     * 所以在这里对齐一次：{@link #countViolation(CountSubject, int, int, String)} 因此只有一份。
     */
    private record CountSubject(
            String mixinClass, String annotation, String kind, String targetClass, String selector,
            String at, String slice,
            java.util.OptionalInt require, java.util.OptionalInt expect, java.util.OptionalInt allow) {}

    private record PlannedArg(ArgPlan plan, String mixinClass) {}

    private record ClassTransform(byte[] bytes, List<LedgerEntry> ledger) {}
}
