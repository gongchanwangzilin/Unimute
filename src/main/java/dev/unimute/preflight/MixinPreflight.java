package dev.unimute.preflight;

import dev.unimute.failure.Attribution;
import dev.unimute.failure.CapabilityGapCodes;
import dev.unimute.failure.FailureClassifier;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.Refusals;
import dev.unimute.inject.TargetNameTranslation;
import dev.unimute.ir.UmIr;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Mixin 预检：把已转换的中间表示逐个注入点对着宿主的插槽注册表解析，并在多个模组间做冲突判定。
 *
 * <p>三条可判定规则：
 * <ol>
 *   <li><b>侧别先判</b>：模组声明的 {@link UmIr.Side} 与宿主侧别（{@link InjectionTargetRegistry#hostSide()}）
 *       不兼容时，该模组的注入不进入静态计划，记入 {@link Plan#sideInapplicable()}。这不是拒绝——客户端模组
 *       出现在纯服务端宿主上属于“不该生效”，而不是“制品有问题”；声明与宿主兼容的模组则必须完整加载。
 *       模组侧别之外还有类级侧别（{@link UmIr.MixinClass#side()}，来自 Mixin 配置的 {@code client}/{@code server}
 *       清单）：模组本身兼容时，单侧 Mixin 类仍按同一判据逐类裁剪，客户端 mixin 不会被应用到服务端宿主上。</li>
 *   <li><b>目标缺失 ⇒ LOADER_DEFECT</b>（CLS-005）。插槽由我们定义；解析不到说明我们的插槽代数不完备，
 *       责任在加载器，绝不“跳过这个注入点继续跑”。拒绝记录直接消费注册表给出的具体失败码与证据
 *       （类缺失 / 成员缺失 / 描述符不一致 / 范围限制 / 继承能力缺口），再补上模组标识与声明位置，
 *       不再用笼统码把原因压平。</li>
 *   <li><b>冲突 ⇒ 必须给出见证</b>：同一 (targetClass, member) 被 ≥2 个模组以排他策略
 *       （{@link UmIr.InjectionStrategy#OVERWRITE}）占用，且每个模组单独存在时预检通过。
 *       见证由本类实际重算得到，不允许调用方声称。</li>
 * </ol>
 */
public final class MixinPreflight {

    private static final Set<UmIr.InjectionStrategy> EXCLUSIVE_STRATEGIES = Set.of(UmIr.InjectionStrategy.OVERWRITE);

    /**
     * 「这个类在不在，我们判不了」的两种写法：直接说类解析不到，或者说我们的视野没覆盖到那个命名空间。
     *
     * <p>两者是同一个事实，归因都必须由 {@link InjectionTargetRegistry.ClassCoverage} 决定：
     * 完整 ⇒ 本版本确实没有这个类（模组声明落空）；不完整 ⇒ 我们没看清（债在我们这边）。
     */
    private static final Set<String> CLASS_ABSENCE_CODES = Set.of(
            CapabilityGapCodes.Code.MIXIN_TARGET_CLASS_UNRESOLVED.code(),
            CapabilityGapCodes.Code.MIXIN_TARGET_COVERAGE_UNPROVEN.code());

    /**
     * 目标名的翻译入口（成员名与描述符里的类型 → 宿主命名空间），由装配方注入。
     *
     * <p><b>为什么预检也要翻</b>：plan 路的 selector 是模组原文（{@code class_1309#die} 这种 mojmap 成员名），
     * 而宿主成员表按 intermediary 建。不翻的话，一条本来能落地的声明会在预检就被判成
     * {@code MIXIN_TARGET_MEMBER_UNRESOLVED}——一条把我们的视野写成「模组目标不存在」的假缺口，
     * 而且它发生在注入之前，注入侧翻不翻都救不回来。产品路实测：成员级拒绝里 208 条在这一路。
     *
     * <p>默认 {@link TargetNameTranslation#IDENTITY}：没有装配翻译时行为与引入这一维之前逐字相同。
     */
    private final TargetNameTranslation translation;

    /** 不接翻译：成员名按字面量核对。 */
    public MixinPreflight() {
        this(TargetNameTranslation.IDENTITY);
    }

    public MixinPreflight(TargetNameTranslation translation) {
        this.translation = java.util.Objects.requireNonNull(translation, "mixinPreflight.translation");
    }

    /**
     * 一条目标在宿主命名空间里的写法。
     *
     * @param hostClass  宿主类内部名（翻译不出时就是制品原文）
     * @param hostMember 宿主成员 {@code name+descriptor}（翻译不出时就是制品原文）
     */
    private record HostTarget(String hostClass, String hostMember) {}

    /**
     * 一次解析认为这个目标该落到哪几档插槽上：{@code Resolved} 一档，{@code Multiple} <b>每条命中一档</b>。
     *
     * <p>为什么按命中身份记而不是按声明原文记：裸名选择器（{@code method = "tick"}）在上游是「所有同名成员
     * 全部注入」，而原文只有一个字符串——拿它当插槽键，命中几条、落在哪些成员上，全都不见了。多命中在报表上
     * 会缩成一档，玩家少了几处注入而日志里没有任何一行说明。这里是那条语义唯一的落点。
     */
    private record SlotIdentity(String hostClass, String hostMember) {}

    /**
     * 一条注入目标在「被跳过」与「解析结果」两张表里共用的身份：同一个公式只写一次。
     *
     * <p>取 {@code className + target + origin} 三元组而不是只取目标：同一个目标可以有两条来源
     * （两个 Mixin 类各打一次），只按目标记会把其中一条的解析结果覆盖掉。
     */
    private static String targetKey(String mixinClass, String target, UmIr.Origin origin) {
        return mixinClass + "|" + target + "|" + origin.path() + "|" + origin.pointer();
    }

    /**
     * 一次解析命中的插槽身份：{@code Resolved} 一档，{@code Multiple} 每条命中一档。
     *
     * <p>裸名多命中在上游是「全部注入」，所以这里必须展开——把命中数压成一档，玩家少几处注入而日志里
     * 只有一行「已承载」。命中身份用 {@code name+descriptor}：只留名字的话，同名的两个重载又会并回一档。
     */
    private static List<SlotIdentity> slotIdentities(
            HostTarget host, InjectionTargetRegistry.Resolution resolution) {
        if (resolution instanceof InjectionTargetRegistry.Resolution.Multiple multiple) {
            List<SlotIdentity> identities = new ArrayList<>(multiple.count());
            for (InjectionTargetRegistry.Resolution.Member member : multiple.matches()) {
                identities.add(new SlotIdentity(host.hostClass(), member.name() + member.descriptor()));
            }
            return List.copyOf(identities);
        }
        return List.of(new SlotIdentity(host.hostClass(), host.hostMember()));
    }

    /**
     * 把一条注入目标翻到宿主命名空间。<b>类与成员都翻</b>，且两处落点（解析与插槽键）共用这一份，
     * 不各写一份：两份翻译一旦分叉，预检说「成员存在」而静态计划按另一个名字记插槽，冲突判定就会漏。
     */
    private HostTarget translated(UmIr.MixinClass mixinClass, UmIr.InjectionTarget target) {
        String mixinInternal = mixinClass.className().replace('.', '/');
        // 翻译入口按内部名（`net/minecraft/class_433`）认名字，而 UMIR 里的目标类写成点分（`net.minecraft.class_433`）。
        // 两种写法都要能进来：只认一种的话，另一个形态会一路「翻译不出」而不报错——判据从上线起不生效的那种形状。
        String requestedInternal = target.targetClass().replace('.', '/');
        String translatedInternal = switch (translation.translate(requestedInternal)) {
            case TargetNameTranslation.Outcome.Translated translated -> translated.internalName();
            // 制品自有类按原名找；「索引没覆盖」与「本版本确实没有」都不是这里能判的，原样交给下游带码拒绝。
            case TargetNameTranslation.Outcome.ModOwnClass own -> own.internalName();
            case TargetNameTranslation.Outcome.NotInVersion absent -> requestedInternal;
            case TargetNameTranslation.Outcome.NotIndexed absent -> requestedInternal;
        };
        String hostMember = translation.translateMember(mixinInternal, translatedInternal, target.member())
                .orElse(target.member());
        return new HostTarget(translatedInternal.replace('/', '.'), hostMember);
    }

    /**
     * 一个模组对一个插槽的占用声明，用于后续静态计划。
     *
     * @param side 声明该注入的模组侧别：计划里留下它，才能在审计时区分“注入生效”与“因侧别不生效”
     */
    /**
     * 一条注入对某个插槽的主张。
     *
     * <p>{@code declaredBy} 是<b>声明这条注入的 Mixin 类名</b>，不是模组 id：同一个模组里两个不同的 Mixin 类
     * 注入同一个成员是合法且常见的写法（appleskin 就有一个成员被两条 Mixin 各注入一次）。
     * 判重键里少了它，这两条主张在 {@code slot|modId} 下四项全同，会被判成「重复条目」把整个制品拒掉——
     * 那是误杀，不是冲突。所以这一列不能是空串：空串会让键退化回原样，误杀照旧，而报表上看不出差别。
     */
    public record SlotClaim(
            String modId,
            String targetClass,
            String member,
            UmIr.InjectionStrategy strategy,
            UmIr.Side side,
            UmIr.Origin origin,
            String declaredBy) {

        public SlotClaim {
            if (declaredBy == null || declaredBy.isBlank()) {
                throw new IllegalArgumentException(
                        "slotClaim.declaredBy 不得为空：判重键要靠它区分「同一模组的不同 Mixin 注入同一成员」");
            }
        }
    }

    /**
     * CLS-001 的冲突码：同一个插槽被多个模组以排他策略占用。
     *
     * <p>此前它在产出点是一枚裸串——报表按码聚合时那一条会被算成「未登记码」，一条真实冲突就这么消失了。
     * 登记点同样在 L1 的码表里，落地后本常量换成那张表的引用。
     */
    public static final String MIXIN_SLOT_EXCLUSIVE_CONFLICT = Refusals.MIXIN_SLOT_EXCLUSIVE_CONFLICT;

    /**
     * 跳过发生在哪一段：预检期整条配置不生效（配置级），还是注入期单条计划没落地（计划级）。
     *
     * <p>两个阶段共用一个码，差别必须写进理由——否则读台账的人分不清「这份配置整体没加载」与
     * 「这份配置里有一条没落地」，而前者意味着这个模组的一大块功能整个不存在。
     */
    public static final String OPTIONAL_SKIP_STAGE_CONFIG = "阶段=配置级";

    /**
     * required=false 的配置在目标无法从宿主解析时不拒绝加载，而是记入静态计划，指明哪一份注入被跳过。
     *
     * <p>{@link #reason()} 是给人看的那一行：为什么跳过（目标类不在／成员不在）、我们查到哪一层、
     * 以及它属于「本次放弃了什么」而不是「模组写错了」。只记「跳过了一条」等于把结论和证据分开，
     * 读的人无从复核。
     *
     * @param mixinClass 声明注入的 Mixin 类全限定名
     * @param target     无法解析的目标（{@code 类#成员}）
     * @param declaredBy 声明该 Mixin 的模组标识
     * @param origin     声明位置
     * @param reason     跳过理由：具体解析码、覆盖度证据、上游语义与人话解释
     */
    public record OptionalMixinInapplicable(
            String mixinClass, String target, String declaredBy, UmIr.Origin origin, String reason) {

        public OptionalMixinInapplicable {
            if (reason == null || reason.isBlank()) {
                throw new IllegalArgumentException(
                        "optionalMixinInapplicable.reason 不得为空：跳过必须写清为什么，否则就是静默少做");
            }
        }

        /**
         * 台账码：这一条属于「本次放弃了什么」，不进任何拒绝桶。
         *
         * <p>与注入阶段那条「可选目标缺席」共用同一枚码（{@code SKIPPED_OPTIONAL_TARGET}）：同一件事分成两个码，
         * 报表按码聚合时会被读成两种缺陷。两个阶段靠 {@link #STAGE} 那一栏区分，不靠码名。
         */
        public String code() {
            return dev.unimute.failure.LedgerCodes.SKIPPED_OPTIONAL_TARGET;
        }
    }

    /**
     * 声明的侧别与宿主侧别不兼容、因此不进入静态计划的注入。
     *
     * @param modId    声明该注入的模组
     * @param target   不生效的目标（{@code 类#成员}）
     * @param modSide  声明该注入的侧别：模组级声明，或单侧 Mixin 类清单带来的类级声明
     * @param hostSide 宿主自身的侧别
     * @param origin   声明位置
     */
    public record SideInapplicable(
            String modId, String target, UmIr.Side modSide, UmIr.Side hostSide, UmIr.Origin origin) {}

    /** 确定性静态计划：插槽键 → 按 modId 排序的占用声明，外加按声明跳过与因侧别不生效的两类可选项。 */
    public record Plan(
            Map<String, List<SlotClaim>> bySlot,
            List<OptionalMixinInapplicable> optionalInapplicable,
            List<SideInapplicable> sideInapplicable) {
        public Plan {
            bySlot = Map.copyOf(bySlot);
            optionalInapplicable = List.copyOf(optionalInapplicable);
            sideInapplicable = List.copyOf(sideInapplicable);
        }

        public Plan(Map<String, List<SlotClaim>> bySlot) {
            this(bySlot, List.of(), List.of());
        }

        public Plan(Map<String, List<SlotClaim>> bySlot, List<OptionalMixinInapplicable> optionalInapplicable) {
            this(bySlot, optionalInapplicable, List.of());
        }

        /**
         * 「条件适用」被跳过的留痕标记：{@code @Pseudo} 与带 {@code plugin} 的配置共用同一个 IR 槽
         * （{@link UmIr.MixinClass#optional()}），所以理由里两个来源都点名，读台账的人才不会以为
         * 「一定是插件跳的」。
         */
        public static final String CONDITIONAL_SKIP_MARKER = "conditional(@Pseudo|plugin-gated)";

        /** required=false 且目标缺失、因此被跳过的注入数；不计入任何拒绝桶。 */
        public int skipped() {
            return optionalInapplicable.size();
        }

        /**
         * 条件适用（{@code @Pseudo} / 带 {@code plugin} 的配置）而跳过的注入数。
         *
         * <p>与 {@code required=false} 那一族<b>分开计数</b>：那一族是模组自己声明了可缺，这一族是上游本来
         * 就不会应用它（插件把可选兼容的 mixin 排除掉）。两份数合成一个，报表上就分不出「模组允许缺」
         * 与「我们跳过了上游根本不要的那条」。
         */
        public int conditionalSkipped() {
            int count = 0;
            for (OptionalMixinInapplicable item : optionalInapplicable) {
                if (item.reason().contains(CONDITIONAL_SKIP_MARKER)) {
                    count++;
                }
            }
            return count;
        }

        /** 被跳过的条件适用目标（{@code mixin 全限定名#目标}），按字典序。 */
        public java.util.List<String> conditionalSkippedNames() {
            java.util.TreeSet<String> names = new java.util.TreeSet<>();
            for (OptionalMixinInapplicable item : optionalInapplicable) {
                if (item.reason().contains(CONDITIONAL_SKIP_MARKER)) {
                    names.add(item.mixinClass() + "#" + item.target());
                }
            }
            return java.util.List.copyOf(names);
        }

        /**
         * 启动摘要那一行：{@code mixin.skipped.plugin=<N> names=[…]}。
         *
         * <p>{@code N=0} 必须写清为什么是 0：否则「判据没生效」与「本来就没有」在报表上是同一个 0，
         * 而这正是这一整条线反复踩的坑。
         */
        public String conditionalSkipLine() {
            int count = conditionalSkipped();
            if (count == 0) {
                return "mixin.skipped.plugin=0 names=[]"
                        + " reason=本次没有条件适用的目标缺席（制品里没有带 plugin 的配置／@Pseudo 的 mixin，"
                        + "或者有、但它们的目标类都解析到了）";
            }
            return "mixin.skipped.plugin=" + count + " names=[" + String.join(",", conditionalSkippedNames()) + "]";
        }

        /** 侧别与宿主不兼容、因此不进入计划的注入数；不计入任何拒绝桶。 */
        public int sideSkipped() {
            return sideInapplicable.size();
        }
    }

    public sealed interface Result {
        record Accepted(Plan plan) implements Result {}

        /** 拒绝时返回全部拒绝记录（按确定顺序），而不是只返回第一条。 */
        record Refused(List<LoadRefusal> refusals) implements Result {}
    }

    public Result check(List<UmIr.Mod> mods, InjectionTargetRegistry registry) {
        List<UmIr.Mod> ordered = new ArrayList<>(mods);
        ordered.sort(Comparator.comparing(mod -> mod.mod().id()));

        UmIr.Side hostSide = registry.hostSide();
        List<UmIr.Mod> applicable = new ArrayList<>();
        List<SideInapplicable> sideSkipped = new ArrayList<>();
        for (UmIr.Mod mod : ordered) {
            if (mod.side().appliesTo(hostSide)) {
                applicable.add(mod);
            } else {
                collectSideInapplicable(mod, hostSide, sideSkipped);
            }
        }

        List<LoadRefusal> refusals = new ArrayList<>();
        List<OptionalMixinInapplicable> optional = new ArrayList<>();
        // 解析结果只取一次：插槽键用它、归因也用它。第二次 resolve 就有了两个入口，两个入口迟早各说各话。
        Map<String, List<SlotIdentity>> slots = new LinkedHashMap<>();
        for (UmIr.Mod mod : applicable) {
            collectUnresolvedTargets(mod, hostSide, registry, refusals, optional, sideSkipped, slots);
        }
        refusals.sort(Comparator.comparing(LoadRefusal::code).thenComparing(LoadRefusal::subject));
        if (!refusals.isEmpty()) {
            return new Result.Refused(List.copyOf(refusals));
        }

        List<LoadRefusal> conflicts = detectConflicts(applicable, hostSide, registry, slots);
        conflicts.sort(Comparator.comparing(LoadRefusal::detail));
        if (!conflicts.isEmpty()) {
            return new Result.Refused(List.copyOf(conflicts));
        }
        return new Result.Accepted(buildPlan(applicable, optional, sideSkipped, hostSide, slots));
    }

    /** 侧别不兼容的模组：逐条记下它的注入目标，供静态计划解释“为什么这条注入没有生效”。 */
    private void collectSideInapplicable(UmIr.Mod mod, UmIr.Side hostSide, List<SideInapplicable> sink) {
        for (UmIr.MixinConfig config : mod.mixins()) {
            for (UmIr.MixinClass mixinClass : config.mixins()) {
                for (UmIr.InjectionTarget target : mixinClass.injectionTargets()) {
                    sink.add(new SideInapplicable(
                            mod.mod().id(),
                            target.targetClass() + "#" + target.member(),
                            mod.side(),
                            hostSide,
                            target.origin()));
                }
            }
        }
    }

    /** 类级侧别不兼容：逐条记下该类声明的注入，解释“为什么这条注入没有生效”。 */
    private void recordClassSideInapplicable(
            UmIr.Mod mod, UmIr.MixinClass mixinClass, UmIr.Side hostSide, List<SideInapplicable> sink) {
        for (UmIr.InjectionTarget target : mixinClass.injectionTargets()) {
            sink.add(new SideInapplicable(
                    mod.mod().id(),
                    target.targetClass() + "#" + target.member(),
                    mixinClass.side(),
                    hostSide,
                    target.origin()));
        }
    }

    /**
     * 按配置的 required 声明分流：
     * <ul>
     *   <li>{@code required=true}：目标缺失是模组声明落空，按 MOD_DEFECT 拒绝，并在 detail 里保留注册表给出的
     *       具体解析码与证据；</li>
     *   <li>{@code @Overwrite}：<b>与 required 无关，一律按上面那一档处置</b>。它换的是目标方法的整块方法体，
     *       目标成员不存在时这段方法体没有落地的地方；把它读成「可选」会让这件制品的一条声明永远不生效，
     *       而玩家只是少了一个功能。</li>
     *   <li>{@code required=false} 的其余策略：Mixin 语义允许该配置整体不生效（{@code @Inject} 一族本来就是
     *       soft-fail），放行并把跳过的注入记入静态计划。</li>
     * </ul>
     */
    private void collectUnresolvedTargets(
            UmIr.Mod mod,
            UmIr.Side hostSide,
            InjectionTargetRegistry registry,
            List<LoadRefusal> refusals,
            List<OptionalMixinInapplicable> optional,
            List<SideInapplicable> sideSkipped,
            Map<String, List<SlotIdentity>> slots) {
        for (UmIr.MixinConfig config : mod.mixins()) {
            for (UmIr.MixinClass mixinClass : config.mixins()) {
                if (!mixinClass.side().appliesTo(hostSide)) {
                    recordClassSideInapplicable(mod, mixinClass, hostSide, sideSkipped);
                    continue;
                }
                for (UmIr.InjectionTarget target : mixinClass.injectionTargets()) {
                    // 进索引之前翻到宿主命名空间：制品写 mojmap 成员名（`die` / `getHeldItem`），
                    // 宿主成员表是 intermediary（`method_*`）。按原文查必然落空，而落空会被写成
                    // 「模组的目标不存在」——归因指向模组，实际是我们的名字坐标系没转。
                    HostTarget host = translated(mixinClass, target);
                    InjectionTargetRegistry.Resolution resolution =
                            registry.resolve(host.hostClass(), host.hostMember());
                    // 只有「解析不到」才进拒绝。{@code Resolved} 与 {@code Multiple} 都是成功：
                    // 裸名选择器命中多条时上游就是全部注入，把它当成歧义拒绝等于删掉玩家本来该有的几处注入。
                    // 命中几条由注册表的自证行如实印出（那一条在实现侧），预检不替它数、也不替它挑。
                    if (!(resolution instanceof InjectionTargetRegistry.Resolution.Unresolved unresolved)) {
                        // 成功的那一半必须留下**命中身份**：`Multiple` 在这里就展开成每条命中一档，
                        // 否则下游拿到的还是那一个裸名原文，命中几条全丢——「全部注入」变成「随缘注入一条」。
                        slots.put(targetKey(mixinClass.className(), target.targetClass() + "#" + target.member(),
                                target.origin()), slotIdentities(host, resolution));
                        continue;
                    }
                    // 畸形选择器不进「可选/必须有」这条判定：`(I)V`、`tick(`、`tick()Vgarbage` 是模组把字写坏了，
                    // 与 require 无关，也与索引完整度无关。放它继续走，它会以 optionalInapplicable 的形式落地，
                    // 于是玩家少一次注入而日志里只有「可选目标不适用」——那正是「静默少做」。
                    //
                    // 判据先于 require：这是「模组缺陷」里唯一不需要任何证据链的一类（文本本身不成立）。
                    if (CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_MALFORMED.code()
                            .equals(unresolved.refusal().code())) {
                        refusals.add(Refusals.refuse(new FailureClassifier.Draft(
                                unresolved.refusal().code(),
                                mod.mod().id(),
                                unresolved.refusal().clause(),
                                unresolved.refusal().detail()
                                        + "；目标 " + target.targetClass() + "#" + target.member()
                                        + " 声明于 " + target.origin().path() + " " + target.origin().pointer()
                                        + "，策略 " + target.strategy() + "，required=" + config.required()
                                        + "；选择器文本本身不构成 name+descriptor，与 require 无关",
                                new Attribution.SingleModArtifact(
                                        mod.mod().id(),
                                        "Mixin 声明里的成员选择器必须是 name+descriptor",
                                        List.of(target.origin().path() + " " + target.origin().pointer(),
                                                target.targetClass() + "#" + target.member())))));
                        continue;
                    }
                    // `@Overwrite` 的目标解析不到，不许走「可选跳过」那一档，与配置写没写 required 无关：
                    // 它换的是目标方法的**整块方法体**，目标成员不存在，这段方法体就没有落地的地方——
                    // 那不是「这一处注入可选」，是这件制品的这条声明永远不会生效，而玩家的功能会静默消失。
                    // 其余策略（@Inject / @Redirect 一族）允许缺席：上游对它们本来就是 soft-fail。
                    // 「条件适用」不是「必需」：这类 mixin 的目标类缺席时，上游是跳过这条 mixin、不报错。
                    // 判据只认 IR 那一槽（{@link UmIr.MixinClass#optional()}），不在闸里再猜一次来源：
                    // @Pseudo 明写目标类可以不在；带 plugin 的配置由插件的 shouldApplyMixin/shouldApplyEnvironment
                    // 决定它应不应用（modernfix / oculus 打进 sodium、cofh 的那些就属这一类）。
                    // 只放行「类缺席」这一族：成员在类里不存在、选择器写坏是「适用但落不了地」，
                    // 跳过它们等于把玩家的功能静默删掉——那是另一种缺陷，不许借这一档洗掉。
                    String conditionalCode = unresolved.refusal().code();
                    if (mixinClass.optional() && CLASS_ABSENCE_CODES.contains(conditionalCode)) {
                        optional.add(new OptionalMixinInapplicable(
                                mixinClass.className(),
                                target.targetClass() + "#" + target.member(),
                                mod.mod().id(),
                                target.origin(),
                                OPTIONAL_SKIP_STAGE_CONFIG + "；" + Plan.CONDITIONAL_SKIP_MARKER
                                        + "：目标类 " + target.targetClass() + " 不在制品与本索引里，"
                                        + "上游对这条 mixin 是条件适用，所以跳过这一条注入而不是判整件制品；"
                                        + "配置 " + config.configId() + "，mixin " + mixinClass.className()
                                        + "，具体解析码 " + conditionalCode
                                        + "（" + unresolved.refusal().detail() + "）；"
                                        + registry.coverageEvidence(target.targetClass()).describe()));
                        continue;
                    }
                    if (config.required() || target.strategy() == UmIr.InjectionStrategy.OVERWRITE) {
                        String innerCode = unresolved.refusal().code();
                        String detail = unresolved.refusal().detail()
                                + "；目标 " + target.targetClass() + "#" + target.member()
                                + " 声明于 " + target.origin().path() + " " + target.origin().pointer()
                                // 触发原因必须按**实际**那一条写：`required=false` 的 `@Overwrite`
                                // 也进这一档，而它拒的理由是「整块方法体没有落点」，不是「模组要求必须有」。
                                // 无条件写 required=true 会让玩家去改一个本来就是 false 的键，改完照旧拒——
                                // 自述与事实不一致，比少一句话伤得更重。
                                + "，" + (config.required()
                                        ? "策略 " + target.strategy() + "，required=true"
                                        : "策略 " + target.strategy()
                                                + "，required=false：这条拒不是因为模组要求必须注入，"
                                                + "而是它换的是目标方法的整块方法体，目标成员不存在就没有落地的地方")
                                + "（具体解析码 " + innerCode + "）";
                        InjectionTargetRegistry.CoverageEvidence evidence =
                                registry.coverageEvidence(target.targetClass());
                        InjectionTargetRegistry.ClassCoverage coverage = evidence.coverage();
                        // 「类查不到」这一个码的归因由索引完整度决定：索引完整时它说的是「本版本确实没有这个类」
                        // （模组缺陷），索引不完整时它说的是「我们没看清」（加载器缺陷，举证责任在我们）。
                        // 把它无条件折进能力缺口桶，"分清模组缺陷与加载器缺陷"这条能力就退化成常量。
                        //
                        // 这一档认的是**一族码**，不是一个码字：`MIXIN_TARGET_COVERAGE_UNPROVEN` 是同一个事实的
                        // 另一种写法（视野没覆盖到那个命名空间 ⇒ 类在不在判不了），只认 CLASS_UNRESOLVED 会让
                        // 它掉进下面的缺口分支，于是 coverage=COMPLETE 也被记成我们的债——归因由一个码字决定，
                        // 而不是由证据决定。
                        boolean absentClass = CLASS_ABSENCE_CODES.contains(innerCode);
                        // 畸形选择器（{@code "(I)V"}、"tick("、"tick()Vgarbage"）是**模组把字写坏了**，
                        // 与我们的索引完整度无关：宿主清单再全，那段文本也不构成 name+descriptor。
                        // 所以这一档不查 coverage——让 coverage 决定它的归因，会把「模组写错」记成「我们没看清」，
                        // 那正是「把我们的债算成模组的错」的反向版本，代价同样是最贵的那种。
                        boolean modAuthoredSelector = CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_MALFORMED.code()
                                .equals(innerCode);
                        InjectionTargetRegistry.ClassCoverage complete =
                                InjectionTargetRegistry.ClassCoverage.COMPLETE;
                        if (modAuthoredSelector) {
                            // 具体码原样带出（MIXIN_TARGET_MEMBER_MALFORMED），不折成伞码：
                            // 折了之后报表按码聚合时看不到「模组把选择器写坏了」这一族，而它是模组缺陷里最常见的一种。
                            refusals.add(Refusals.refuse(new FailureClassifier.Draft(
                                    innerCode,
                                    mod.mod().id(),
                                    unresolved.refusal().clause(),
                                    detail + "；" + evidence.describe()
                                            + "；覆盖度只作为依据印出来，不参与这一档的归因——"
                                            + "选择器文本本身不构成 name+descriptor，与索引完整度无关"
                                            + "（→ " + innerCode + "，Attribution.SingleModArtifact）",
                                    new Attribution.SingleModArtifact(
                                            mod.mod().id(),
                                            "Mixin 声明里的成员选择器必须是 name+descriptor",
                                            List.of(target.origin().path() + " " + target.origin().pointer(),
                                                    target.targetClass() + "#" + target.member())))));
                        } else if (absentClass && coverage != complete) {
                            refusals.add(Refusals.refuse(new FailureClassifier.Draft(
                                    CapabilityGapCodes.Code.MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT.code(),
                                    mod.mod().id(),
                                    unresolved.refusal().clause(),
                                    detail + "；" + evidence.describe()
                                            + "，判不了「本版本没有这个类」，举证责任在我们这边，先记加载器缺陷"
                                            + "（→ MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT，"
                                            + "Attribution.LoaderInternal）",
                                    // reproducibleWithoutAnyMod=true：被破坏的不变量是「索引在该命名空间上的完整度」，
                                    // 它是建源本身的属性，与任何模组的语义无关——同一套建源、不放任何模组，也复现得出
                                    // 「我们说不了完整」这个状态。填 false 会让分类器把它降级成 ATTRIBUTION_UNPROVEN，
                                    // 这个码就永远产不出来（那就是「判据看起来在工作、其实从没分过类」）。
                                    new Attribution.LoaderInternal(
                                            "mixin-preflight",
                                            "不许缺席的注入目标（required=true 或 @Overwrite）缺失时，必须能证明我方类表在该命名空间上完整",
                                            true))));
                        } else if (absentClass && coverage == complete) {
                            refusals.add(Refusals.refuse(new FailureClassifier.Draft(
                                    CapabilityGapCodes.Code.MIXIN_REQUIRED_TARGET_UNRESOLVED.code(),
                                    mod.mod().id(),
                                    unresolved.refusal().clause(),
                                    detail + "；" + evidence.describe()
                                            + "，该命名空间的类索引完整，本版本确实没有这个类"
                                            + "（→ MIXIN_REQUIRED_TARGET_UNRESOLVED，Attribution.SingleModArtifact）",
                                    new Attribution.SingleModArtifact(
                                            mod.artifact().fileName(),
                                            "Mixin 配置里不许缺席的目标（required=true 或 @Overwrite）必须可从宿主解析",
                                            List.of(target.origin().path() + " " + target.origin().pointer(),
                                                    target.targetClass() + "#" + target.member())))));
                        } else if (CapabilityGapCodes.isCapabilityGap(innerCode)) {
                            // 内层码原样带出，**不再过一次视野闸**：这一档的全部码都已经定性为「我们没做到」，
                            // 归因本来就落在我们这边，再拿视野证据去降级只会把码改成 `*_NOT_PROVEN`——
                            // 拒绝理由于是从「我们解析不到这个成员」变成「我们证不了宿主里有没有它」，
                            // 而玩家与复核者要的是前者（具体目标 + 我们查了哪张表）。
                            // 视野证据仍原样印在理由里：它解释的是「凭什么判不到」，不是「算谁的」。
                            refusals.add(Refusals.refuse(new FailureClassifier.Draft(
                                    innerCode,
                                    mod.mod().id(),
                                    unresolved.refusal().clause(),
                                    detail + "；" + evidence.describe()
                                            + "，与本码的归因无关（其余解析码一律记我方债）",
                                    new Attribution.LoaderInternal(
                                            "mixin-preflight",
                                            "不许缺席的注入目标（required=true 或 @Overwrite）必须能被我们的解析器解析",
                                            true))));
                        } else if (dev.unimute.failure.AttributionTable.of(innerCode, coverage == complete)
                                == dev.unimute.failure.AttributionTable.Debt.MOD_DEFECT) {
                            // 码本身已定性为模组缺陷（例如描述符换算成功后签名确实不存在）：
                            // 这一档必须原样带出具体码，不许折成 NOT_PROVEN_ABSENT——折进去会让
                            // 「模组写错了」看起来像「我们没看清」，而归因表已经给出了答案。
                            refusals.add(Refusals.refuse(new FailureClassifier.Draft(
                                    innerCode,
                                    mod.mod().id(),
                                    unresolved.refusal().clause(),
                                    detail + "；" + evidence.describe()
                                            + "；具体解析码 " + innerCode
                                            + " 的归因是模组缺陷（AttributionTable），不是视野不足",
                                    new Attribution.SingleModArtifact(
                                            mod.mod().id(),
                                            "Mixin 注入目标必须能从宿主成员表解析",
                                            List.of(target.origin().path() + " " + target.origin().pointer(),
                                                    target.targetClass() + "#" + target.member())))));
                        } else if (coverage == complete) {
                            refusals.add(Refusals.refuse(new FailureClassifier.Draft(
                                    CapabilityGapCodes.Code.MIXIN_REQUIRED_TARGET_UNRESOLVED.code(),
                                    mod.mod().id(),
                                    unresolved.refusal().clause(),
                                    detail + "；" + evidence.describe()
                                            + "，该命名空间的类索引完整，本版本确实没有这个类"
                                            + "（→ MIXIN_REQUIRED_TARGET_UNRESOLVED，Attribution.SingleModArtifact）",
                                    new Attribution.SingleModArtifact(
                                            mod.artifact().fileName(),
                                            "Mixin 配置里不许缺席的目标（required=true 或 @Overwrite）必须可从宿主解析",
                                            List.of(target.origin().path() + " " + target.origin().pointer(),
                                                    target.targetClass() + "#" + target.member())))));
                        } else {
                            refusals.add(Refusals.refuse(new FailureClassifier.Draft(
                                    CapabilityGapCodes.Code.MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT.code(),
                                    mod.mod().id(),
                                    unresolved.refusal().clause(),
                                    detail + "；" + evidence.describe()
                                            + "，判不了「本版本没有这个类」，举证责任在我们这边，先记加载器缺陷"
                                            + "（→ MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT，"
                                            + "Attribution.LoaderInternal）",
                                    new Attribution.LoaderInternal(
                                            "mixin-preflight",
                                            "不许缺席的注入目标（required=true 或 @Overwrite）缺失时，必须能证明我方类表在该命名空间上完整",
                                            false))));
                        }
                    } else {
                        optional.add(new OptionalMixinInapplicable(
                                mixinClass.className(),
                                target.targetClass() + "#" + target.member(),
                                mod.mod().id(),
                                target.origin(),
                                OPTIONAL_SKIP_STAGE_CONFIG + "；可选配置里的注入目标不在宿主："
                                        + unresolved.refusal().detail()
                                        + "（具体解析码 " + unresolved.refusal().code() + "）；"
                                        + registry.coverageEvidence(target.targetClass()).describe()
                                        + "；配置写了 required=false，按上游语义这条配置整体跳过，"
                                        + "模组其余部分照常加载——所以这不是拒绝，也不是我们的缺口债，"
                                        + "但功能确实少了这一条，必须让玩家看见"));
                    }
                }
            }
        }
    }

    private List<LoadRefusal> detectConflicts(
            List<UmIr.Mod> mods, UmIr.Side hostSide, InjectionTargetRegistry registry,
            Map<String, List<SlotIdentity>> slots) {
        Map<String, List<SlotClaim>> claims = buildPlan(mods, hostSide, slots).bySlot();
        List<LoadRefusal> refusals = new ArrayList<>();
        for (Map.Entry<String, List<SlotClaim>> slot : new TreeMap<>(claims).entrySet()) {
            List<SlotClaim> exclusive = slot.getValue().stream()
                    .filter(claim -> EXCLUSIVE_STRATEGIES.contains(claim.strategy()))
                    .toList();
            Set<String> contenders = new TreeSet<>();
            for (SlotClaim claim : exclusive) {
                contenders.add(claim.modId());
            }
            if (contenders.size() < 2) {
                continue;
            }
            List<String> minimalSet = List.copyOf(contenders);
            if (!eachPassesAlone(minimalSet, mods, hostSide, registry)) {
                continue;
            }
            Map<String, Boolean> singletonVerdicts = new LinkedHashMap<>();
            for (String modId : minimalSet) {
                singletonVerdicts.put(modId, true);
            }
            refusals.add(Refusals.refuse(new FailureClassifier.Draft(
                    MIXIN_SLOT_EXCLUSIVE_CONFLICT,
                    String.join(",", minimalSet),
                    "CLS-001",
                    "插槽 " + slot.getKey() + " 被多个模组以排他策略 OVERWRITE 占用: " + minimalSet
                            + "；每个模组单独存在时预检通过，组合后不可同时生效",
                    new Attribution.ConflictWitness(minimalSet, singletonVerdicts))));
        }
        return refusals;
    }

    /** 独立重算每个单元素子集：这是冲突见证成立的前提。 */
    private boolean eachPassesAlone(
            List<String> modIds, List<UmIr.Mod> mods, UmIr.Side hostSide, InjectionTargetRegistry registry) {
        for (String modId : modIds) {
            List<UmIr.Mod> alone = mods.stream().filter(mod -> mod.mod().id().equals(modId)).toList();
            List<LoadRefusal> unresolved = new ArrayList<>();
            Map<String, List<SlotIdentity>> ownSlots = new LinkedHashMap<>();
            for (UmIr.Mod mod : alone) {
                collectUnresolvedTargets(
                        mod, hostSide, registry, unresolved, new ArrayList<>(), new ArrayList<>(), ownSlots);
            }
            if (!unresolved.isEmpty()) {
                return false;
            }
            Map<String, List<SlotClaim>> ownClaims = buildPlan(alone, hostSide, ownSlots).bySlot();
            for (List<SlotClaim> slotClaims : ownClaims.values()) {
                Set<String> ownContenders = new TreeSet<>();
                for (SlotClaim claim : slotClaims) {
                    if (EXCLUSIVE_STRATEGIES.contains(claim.strategy())) {
                        ownContenders.add(claim.modId());
                    }
                }
                if (ownContenders.size() > 1) {
                    return false;
                }
            }
        }
        return true;
    }

    private Plan buildPlan(List<UmIr.Mod> mods, UmIr.Side hostSide, Map<String, List<SlotIdentity>> slots) {
        return buildPlan(mods, List.of(), List.of(), hostSide, slots);
    }

    private Plan buildPlan(
            List<UmIr.Mod> mods,
            List<OptionalMixinInapplicable> optional,
            List<SideInapplicable> sideSkipped,
            UmIr.Side hostSide,
            Map<String, List<SlotIdentity>> slots) {
        Set<String> skipped = new TreeSet<>();
        for (OptionalMixinInapplicable entry : optional) {
            skipped.add(targetKey(entry.mixinClass(), entry.target(), entry.origin()));
        }
        Map<String, List<SlotClaim>> bySlot = new TreeMap<>();
        for (UmIr.Mod mod : mods) {
            for (UmIr.MixinConfig config : mod.mixins()) {
                for (UmIr.MixinClass mixinClass : config.mixins()) {
                    if (!mixinClass.side().appliesTo(hostSide)) {
                        continue;
                    }
                    for (UmIr.InjectionTarget target : mixinClass.injectionTargets()) {
                        String key = targetKey(mixinClass.className(),
                                target.targetClass() + "#" + target.member(), target.origin());
                        if (skipped.contains(key)) {
                            continue;
                        }
                        // 插槽键按**命中身份**记：两个模组一个写 mojmap、一个写 intermediary 时，只有翻到
                        // 同一套名字才可能撞在同一个键上——否则真实的 @Overwrite 冲突会静默漏判。
                        // 解析命中多条时这里展开成多条插槽，一条命中一档（取不到解析结果才退回声明原文那一档）。
                        List<SlotIdentity> identities = slots.get(key);
                        if (identities == null) {
                            HostTarget host = translated(mixinClass, target);
                            identities = List.of(new SlotIdentity(host.hostClass(), host.hostMember()));
                        }
                        for (SlotIdentity identity : identities) {
                            bySlot.computeIfAbsent(identity.hostClass() + "#" + identity.hostMember(),
                                            ignored -> new ArrayList<>())
                                    .add(new SlotClaim(
                                            mod.mod().id(),
                                            identity.hostClass(),
                                            identity.hostMember(),
                                            target.strategy(),
                                            mod.side(),
                                            target.origin(),
                                            mixinClass.className()));
                        }
                    }
                }
            }
        }
        Map<String, List<SlotClaim>> sorted = new LinkedHashMap<>();
        for (Map.Entry<String, List<SlotClaim>> entry : bySlot.entrySet()) {
            List<SlotClaim> claims = new ArrayList<>(entry.getValue());
            claims.sort(Comparator.comparing(SlotClaim::modId)
                    .thenComparing(claim -> claim.strategy().name())
                    .thenComparing(claim -> claim.origin().pointer()));
            sorted.put(entry.getKey(), List.copyOf(claims));
        }
        List<OptionalMixinInapplicable> sortedOptional = new ArrayList<>(optional);
        sortedOptional.sort(Comparator.comparing(OptionalMixinInapplicable::mixinClass)
                .thenComparing(OptionalMixinInapplicable::target)
                .thenComparing(OptionalMixinInapplicable::declaredBy)
                .thenComparing(entry -> entry.origin().path())
                .thenComparing(entry -> entry.origin().pointer()));
        List<SideInapplicable> sortedSideSkipped = new ArrayList<>(sideSkipped);
        sortedSideSkipped.sort(Comparator.comparing(SideInapplicable::modId)
                .thenComparing(SideInapplicable::target)
                .thenComparing(entry -> entry.origin().path())
                .thenComparing(entry -> entry.origin().pointer()));
        return new Plan(sorted, sortedOptional, sortedSideSkipped);
    }
}
