package dev.unimute.convert;

import dev.unimute.failure.CapabilityGap;
import dev.unimute.failure.CapabilityGapCodes;
import dev.unimute.failure.LoadReport;
import dev.unimute.ir.UmIr;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 未承载声明的分流账：能挂上已登记能力缺口码的进 gaps（制品降级通过），挂不上的仍是硬拒绝。
 *
 * <h2>为什么要有这一层</h2>
 *
 * <p>{@code UNMAPPED_DECLARATIONS} 不再构成整件拒绝之后，最大的风险从「误杀」变成「静悄悄放过去」：
 * 一条声明既没承载、也没进台账，制品看起来就是干净的。本类只做一件事——把每条未承载声明按
 * {@link CapabilityGapCodes} 里**已登记**的码分流，未登记的码不许临时编一个（{@link CapabilityGap} 构造时就会拒），
 * 因此这类声明继续走硬拒绝，宁可拒绝也不编造台账。
 *
 * <h2>两处「会失败」的检查，以及一处不是检查的合计</h2>
 *
 * <p>① {@link #split(List, Set)} 的桶合计必须等于输入条数：输入是制品侧的原始未承载清单，
 * 三桶是分流结果，两侧独立测量，差一条就抛。这是抓「静默丢弃」的那道闸。
 *
 * <p>② {@link Reconciliation} 只是<b>已登记面合计</b>（承载 + 缺口），它不构成对账：
 * 合计由两项相加得出，所以「两项之和等于合计」恒真。曾经这里把它写成「声明 N 条 / 承载 M 个 /
 * gaps N−M 条」并自称堵住了静默丢失——那是把同一份数拆两栏再互校一遍，校验力为零。
 * 真分母要靠在三个转换器里逐个枚举点独立计数，目前没有，也就不发布。
 */
public final class GapLedger {

    /** 已实现五类原版注入注解的对照表：落在 Mixin 家族但 v1 没实现，统一归注入器缺口。 */
    private static final Set<String> INJECTOR_ANNOTATIONS = Set.of(
            "WrapOperation",
            "WrapMethod",
            "WrapWithCondition",
            "WrapWithOperation",
            "ModifyExpressionValue",
            "ModifyReturnValue",
            "ModifyReceiver",
            "ModifyArgs",
            "ModifyConstant",
            "Coerce",
            "Intrinsic",
            "Group",
            "Pseudo",
            "Dynamic",
            "Interface",
            "Implements",
            "Debug",
            "MixinExtras");

    /**
     * 一条未承载声明在判决里的三种身份。
     *
     * <p>靠字段名或声明名前缀去区分它们，迟早会混——混掉的后果是「把负债说成通过」。
     *
     * <ul>
     *   <li>{@link #GAP}：我们没承载一条制品<b>声明过</b>的东西，码已登记。本件制品按 REFUSED（我方债）计，
     *       不进通过率的分子；默认运行行为仍然继续加载，把「放弃了什么」打进启动摘要，{@code --strict} 才中止。</li>
     *   <li>{@link #BLOCKED}：我们<b>故意</b>不给码、要硬拒绝的那两条声明（{@code defaultRequire=…} 与
     *       {@code injection-selector-absent}）。别的新声明名走不到这里：{@link #codeOf} 会抛，
     *       而不是把「忘了登记码」悄悄记成一次拒绝。</li>
     *   <li>{@link #OBSERVATION}：制品<b>没有声明</b>，我们只是把观察记下来（如未声明 minecraft 版本）。
     *       既不是承载也不是丢声明，不计入判决，也不进对账分母。</li>
     * </ul>
     */
    public enum Kind {
        GAP,
        BLOCKED,
        OBSERVATION
    }

    /**
     * 分流结果。
     *
     * @param gaps    可降级承载的缺口（码已登记），按（码，声明，位置）排序
     * @param blocked 还挂不上已登记码的未承载声明，按（声明，位置）排序；非空即仍然硬拒绝
     * @param notes   制品<b>没有声明</b>、由我们记下的观察（如未声明 minecraft 版本）：既不是承载，
     *                也不是我们丢掉的声明，因此不进对账分母、不计入 gaps。它仍然留在
     *                {@code unmappedDeclarations} 里，{@code --dump-unmapped} 读得到
     */
    public record Split(
            List<CapabilityGap> gaps, List<UmIr.UnmappedDeclaration> blocked, List<UmIr.UnmappedDeclaration> notes) {

        public Split {
            gaps = List.copyOf(gaps);
            blocked = List.copyOf(blocked);
            notes = List.copyOf(notes);
        }
    }

    private GapLedger() {}

    /**
     * 把未承载声明分成「进台账」与「仍硬拒绝」两堆。
     *
     * <p>码的判据是声明名，不是理由文本：理由会被改写，声明名是稳定的审计键。
     */
    public static Split split(List<UmIr.UnmappedDeclaration> unmapped) {
        return split(unmapped, Set.of());
    }

    /**
     * 分流；{@code metadataKeys} 是产出点自己声明的「这是我没映射的元数据键」那一批声明名。
     *
     * <h2>为什么键的身份由产出点给出，而不是从声明名猜</h2>
     *
     * <p>「键不认识」与「声明没承载」是两种东西：前者是 v1 还没有该键的映射，玩家少一个元数据字段但制品照跑
     * （我方债）；后者是丢了一条有行为语义的声明，按 CLS-006 拒绝。曾经用前缀表去猜哪条属于哪一种，
     * 结果是只要形态不在表里就一律落进拒绝——`c2me` 的 `parent` 键就这样把 20 个模块判死过。
     * 形态清单永远补不全，所以现在改成：产出点写键名时同时点名它是键，{@link #codeOf} 不再看字符串长相。
     */
    public static Split split(List<UmIr.UnmappedDeclaration> unmapped, Set<String> metadataKeys) {
        List<CapabilityGap> gaps = new ArrayList<>();
        List<UmIr.UnmappedDeclaration> blocked = new ArrayList<>();
        List<UmIr.UnmappedDeclaration> notes = new ArrayList<>();
        for (UmIr.UnmappedDeclaration item : unmapped) {
            Kind kind = kindOf(item.declaration(), metadataKeys);
            if (kind == Kind.OBSERVATION) {
                // 「制品没声明」不是「我们丢了声明」：记成缺口会让每一件正常模组都变成有债，
                // 而那是假缺口。它留在 unmappedDeclarations 里供 --dump-unmapped 与启动摘要读。
                notes.add(item);
                continue;
            }
            if (kind == Kind.BLOCKED) {
                blocked.add(item);
                continue;
            }
            String code = codeOf(item.declaration(), metadataKeys);
            gaps.add(new CapabilityGap(
                    code, item.declaration(), item.pointer(), reasonFor(item)));
        }
        gaps.sort(Comparator.comparing(CapabilityGap::code)
                .thenComparing(CapabilityGap::declaration)
                .thenComparing(CapabilityGap::location));
        blocked.sort(Comparator.comparing(UmIr.UnmappedDeclaration::declaration)
                .thenComparing(UmIr.UnmappedDeclaration::pointer));
        notes.sort(Comparator.comparing(UmIr.UnmappedDeclaration::declaration)
                .thenComparing(UmIr.UnmappedDeclaration::pointer));
        int classified = gaps.size() + blocked.size() + notes.size();
        if (classified != unmapped.size()) {
            // 这条才是能失败的对账：输入条数来自制品侧的原始清单，三桶条数来自本类的分流结果，
            // 两侧独立测量。差值非零说明分流路径里有一条 `continue` 既没进桶也没留痕，
            // 那一刻「我们丢了声明」就只剩一句注释。`Reconciliation` 的合计做不到这件事（见那里的说明）。
            throw new IllegalStateException("未承载声明分流不平：输入 " + unmapped.size()
                    + " 条，三桶合计 " + classified + " 条（缺口 " + gaps.size() + " / 拒绝 " + blocked.size()
                    + " / 观测 " + notes.size() + "），差值 " + (unmapped.size() - classified) + " 条被静默丢弃");
        }
        return new Split(gaps, blocked, notes);
    }

    /**
     * 声明名 → 已登记的能力缺口码。
     *
     * <h2>三种结局，一种都不许含糊</h2>
     *
     * <ol>
     *   <li><b>有码</b>：登记过的能力缺口，进台账、继续加载（{@code GAP}）；
     *   <li><b>故意无码</b>：只有两条——{@code mixinConfig.injectors.defaultRequire=…} 与
     *       {@code injection-selector-absent}，它们有各自的理由要<b>硬拒绝</b>而不是记成债（见下），
     *       返回 {@code null}（{@code BLOCKED}）；
     *   <li><b>既没码也不在故意清单里</b>：<b>抛</b>。这条兜底以前返回 {@code null}，于是新写一个产出点
     *       却忘了登记码时，那条声明会静默变成「一条没有码的拒绝」——按码聚合的报表里那一格直接消失，
     *       而代码里没有任何一行会红。判据漏一个名字的代价，是这一栏的数永远对不上。
     * </ol>
     *
     * @param metadataKeys 产出点声明过「这是元数据键」的那一批；命中即 {@code METADATA_KEY_UNSUPPORTED}
     */
    private static String codeOf(String declaration, Set<String> metadataKeys) {
        // 计数要求：UMIR v1 的 required 只有布尔槽位，defaultRequire≥2 的「至少注入 N 次」无等价表达。
        // 这不是「我们忽略了一个元数据键」，是把一条有行为语义的注入约束丢掉，所以硬拒绝而不是进台账。
        if (declaration.startsWith("mixinConfig.injectors.defaultRequire=")) {
            return null;
        }
        // 访问放宽的命名空间不是 intermediary：宿主索引按 intermediary 建，这份文件的目标名在索引里
        // 一条都不存在，整份放宽应用不上。这是我们没实现的能力（不是制品违反规范），按能力缺口记账、
        // 继续加载并在启动摘要里点名；--strict 下同一批缺口升级为拒绝。硬拒会把正常制品判死。
        if (declaration.startsWith("accessWidener.namespace=")) {
            return CapabilityGapCodes.Code.ACCESS_WIDENER_UNSUPPORTED.code();
        }
        if (declaration.equals("injection-selector-absent")) {
            // 注入注解根本没写 method：我们定位不到落点。上游对这个形态怎么处理是另一件事，
            // 我们能确定的是「这条注入我们做了 0 处且说不清原因」——静默少做比拒绝更贵，
            // 所以保持硬拒，把注解与位置原样交出去，不用缺口码把它记成债然后继续加载。
            return null;
        }
        if (declaration.equals("mixin-class-without-target")) {
            // 我们读到了那个 mixin 类（字节在制品里），缺的是模组自己没写 @Mixin(targets=…)：
            // 这是模组写坏的声明（CLS-032），不是「我们没在视野里看到那个类」。
            return CapabilityGapCodes.Code.MIXIN_TARGETS_UNDECLARED.code();
        }
        if (declaration.equals("accessWidener")) {
            return CapabilityGapCodes.Code.ACCESS_WIDENER_UNSUPPORTED.code();
        }
        if (declaration.equals("languageAdapters")) {
            return CapabilityGapCodes.Code.LANGUAGE_ADAPTER_UNSUPPORTED.code();
        }
        if (declaration.startsWith("[[accessTransformers]]")) {
            return CapabilityGapCodes.Code.ACCESS_TRANSFORMER_UNSUPPORTED.code();
        }
        if (declaration.startsWith("mixinConfig.plugin")) {
            return CapabilityGapCodes.Code.MIXIN_PLUGIN_UNSUPPORTED.code();
        }
        if (INJECTOR_ANNOTATIONS.contains(declaration)) {
            return CapabilityGapCodes.Code.MIXIN_INJECTOR_UNSUPPORTED.code();
        }
        if (declaration.startsWith("nested-jar:")) {
            return CapabilityGapCodes.Code.NESTED_JAR_UNSUPPORTED.code();
        }
        if (declaration.equals("mixin-accessor-without-name")) {
            return CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_UNRESOLVED.code();
        }
        if (declaration.startsWith("mixinSelector.wildcard")) {
            // 只有**配置级**通配走到这里。注解级通配量词（`method = "*"` / `"name*"` / `"name+"`）在转换期
            // 原样下发，由 preflight 的 selector 解析按落点数量判（`ViewTargetRegistry` 记同一枚码）；
            // 转换层从不为它产出未承载声明，所以这里不设分支——留一个永远不命中的分支会让读表的人
            // 以为这个形态在转换期已经有判断了。
            return CapabilityGapCodes.Code.MIXIN_TARGET_WILDCARD_UNSUPPORTED.code();
        }
        if (declaration.startsWith("mixinSelector.srg")) {
            return CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_UNRESOLVED.code();
        }
        if (declaration.startsWith("mixinSelector.named-without-refmap")) {
            // 「形态我们不认」：制品写的是命名空间成员名、refmap 里没有它的条目。不是「成员不存在」，
            // 也不是「选择器文本不成形」——所以用专用码，不借 MEMBER_MALFORMED。
            return CapabilityGapCodes.Code.MIXIN_TARGET_SELECTOR_NAMESPACE_UNKNOWN.code();
        }
        if (declaration.startsWith("mixinConfig.refmap-srg")) {
            return CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_UNRESOLVED.code();
        }
        if (declaration.startsWith("mixinConfig.parent")) {
            return CapabilityGapCodes.Code.MIXIN_CONFIG_PARENT_UNSUPPORTED.code();
        }
        if (declaration.startsWith("entrypoint.method-reference")) {
            // 「类在、方法那一侧不是我们认识的写法」（::new、带参数表的引用、多候选挑不出来）：
            // 合法的 Java 写法，我们没承载 —— 我方债，不是模组写错。
            return CapabilityGapCodes.Code.ENTRYPOINT_METHOD_REFERENCE_UNRESOLVED.code();
        }
        if (declaration.startsWith("mixinMember.unique")) {
            // 成员级 @Unique：成员是 Mixin 私有的、不并入宿主。与类级那枚分开记——UMIR v1 两处都没有载体，
            // 但是两件事（一个成员 / 一整个类），共用一个码会让报表分不出是哪一种。
            return CapabilityGapCodes.Code.UNIQUE_MEMBER_UNSUPPORTED.code();
        }
        if (declaration.equals("Unique")) {
            // 类级 @Unique 是合法上游用法（Unique.java:69 的 @Target 含 TYPE，MixinInfo 也接受），我们没承载它：
            // 记我方债、继续加载。真实输入：architectury-9.2.14-fabric.jar 的 MixinEffectInstance / MixinMinecraft。
            return CapabilityGapCodes.Code.UNIQUE_CLASS_LEVEL_UNSUPPORTED.code();
        }
        if (declaration.startsWith("mixinConfig.refmap-absent")) {
            // 声明了 refmap 却不带：上游 ReferenceMapper 缺表时退到 DEFAULT_MAPPER 继续，我们硬拒是「更严 = 误杀」。
            return CapabilityGapCodes.Code.REFMAP_DECLARED_BUT_ABSENT.code();
        }
        if (declaration.startsWith("mixinRequire.override")) {
            // 逐注解 require 与配置级 defaultRequire 不一致：槽位已在 IR 上（InjectionTarget.requiredCount），
            // 但注入引擎还没读它，按配置值执行是能力缺口。
            return CapabilityGapCodes.Code.MIXIN_REQUIRE_COUNT_UNSUPPORTED.code();
        }
        if (metadataKeys.contains(declaration)) {
            return CapabilityGapCodes.Code.METADATA_KEY_UNSUPPORTED.code();
        }
        throw new IllegalStateException("未承载声明 \"" + declaration
                + "\" 既没有已登记的能力缺口码，也不在「故意无码、硬拒绝」的两条清单里"
                + "（mixinConfig.injectors.defaultRequire=… / injection-selector-absent）："
                + "产出点必须给它登记码，或者显式写进那两条；静默返回 null 会让这条拒绝在按码聚合时凭空消失");
    }

    /**
     * 一条未承载声明的身份：{@link Kind#OBSERVATION}（制品没声明）、{@link Kind#BLOCKED}
     * （连码都挂不上）、其余是 {@link Kind#GAP}（已登记的能力缺口，我方债）。
     */
    public static Kind kindOf(String declaration) {
        return kindOf(declaration, Set.of());
    }

    /** 同 {@link #kindOf(String)}，但带上产出点声明的键身份（见 {@link #split(List, Set)}）。 */
    public static Kind kindOf(String declaration, Set<String> metadataKeys) {
        if (isObservation(declaration)) {
            return Kind.OBSERVATION;
        }
        return codeOf(declaration, metadataKeys) == null ? Kind.BLOCKED : Kind.GAP;
    }

    /**
     * 「制品没有声明」这一类观察：不是承载，也不是我们丢掉的声明。
     *
     * <p>{@code mc-version-undeclared}：制品没写 {@code depends.minecraft}，我们无从核对目标版本，
     * 但没有任何一条声明因为我们的能力不足被丢下。把它记成缺口会让「一切正常的模组」在通过率里
     * 变成有债，那正是"假缺口比真缺口更贵"说的那种账。
     *
     * <p>{@code nested-jar-expanded:*} / {@code nested-library:*}：内层容器的实际结局。
     * 带模组描述符的内层容器由 {@link NestedModules#collect} 展开后作为独立模组单独转换，
     * 没有描述符的是随包依赖库、本来就没有模组声明——两种都没有「我们丢了一条声明」这件事，
     * 所以是留痕而不是缺口。（真正读不出内层容器的形态仍是 {@code nested-jar:*} 缺口。）
     */
    private static boolean isObservation(String declaration) {
        // 判在 codeOf 之前：命中这里的声明只留痕、不进缺口桶，所以 codeOf 里**不许**再有它们的分支。
        // 曾经 `mc-version-undeclared` 在 codeOf 里留了一条 `MC_VERSION_UNDECLARED` 的分支，
        // 而这条声明永远先在这里被拦下，那段代码一次都没执行过——留着它就等于留一条假判据。
        return declaration.equals("mc-version-undeclared")
                || declaration.startsWith("nested-jar-expanded:")
                || declaration.startsWith("nested-library:");
    }

    /**
     * 一个制品的注入能力：{@code plugin} 存在时是 {@link #UNKNOWN}。
     *
     * <p>Mixin 配置的 {@code plugin} 能在运行时改注入集合（选哪些 mixin 生效、追不追加目标），
     * 我们没解释它的语义，因此「静态计划里的注入目标」不等于「运行时真正生效的注入集合」。
     * 这种制品不许报 {@code PASS(clean)}，注入能力一栏必须写 UNKNOWN——
     * 把「我们看不懂」当「满足」是最贵的一种假通过。
     */
    public enum InjectionCapability {
        /** 注入集合完全由静态计划决定。 */
        KNOWN,
        /** 有 Mixin plugin：运行时注入集合可能与静态计划不同。 */
        UNKNOWN
    }

    /**
     * 把缺口台账装配成 {@link LoadReport} 的明细：<b>一条缺口一行，不聚合</b>。
     *
     * <p>玩家要看到的是「少了哪个功能」，不是「有 7 条缺口」。所以每条缺口单独一个
     * {@link LoadReport.Detail}：subject 是可读的声明与位置，code 是已登记的缺口码，
     * detail 写清「这条为什么没承载」。码为空在按码聚合时会落进「其它」等于消失，因此这里
     * 交给 {@link CapabilityGap} 的构造前置条件（未登记码根本进不了台账）。
     *
     * <p>「部分承载」这一态目前拿不到：{@link CapabilityGap} 没有承载比例字段，台账里的每一条都是
     * 未被承载的声明。要区分「部分承载」得先给 `failure/**` 的 CapabilityGap 加字段（归主），
     * 在那之前不许用 {@code UNKNOWN} 假装区分——{@code UNKNOWN} 的含义是「我们没算」。
     */
    public static List<LoadReport.Detail> reportDetails(List<CapabilityGap> gaps) {
        List<LoadReport.Detail> details = new ArrayList<>();
        for (CapabilityGap gap : gaps) {
            details.add(new LoadReport.Detail(
                    LoadReport.Kind.GAP,
                    subjectOf(gap),
                    LoadReport.StepStatus.GAP,
                    gap.code(),
                    gap.reason() + "（声明: " + gap.declaration() + " @ " + gap.location() + "）"));
        }
        return List.copyOf(details);
    }

    /** 明细的 subject：声明 + 位置，让玩家与报表都能定位到具体那一行。 */
    private static String subjectOf(CapabilityGap gap) {
        return gap.declaration() + " @ " + gap.location();
    }

    /** 按缺口台账判定注入能力：出现 plugin 缺口即 UNKNOWN，其余一律 KNOWN。 */
    public static InjectionCapability injectionCapability(List<CapabilityGap> gaps) {
        for (CapabilityGap gap : gaps) {
            if (CapabilityGapCodes.Code.MIXIN_PLUGIN_UNSUPPORTED.code().equals(gap.code())) {
                return InjectionCapability.UNKNOWN;
            }
        }
        return InjectionCapability.KNOWN;
    }

    /** 缺口理由：把原始理由带上，并写清「制品仍加载，这条声明我们没做到」。 */
    private static String reasonFor(UmIr.UnmappedDeclaration item) {
        if (item.declaration().startsWith("mixinConfig.plugin")) {
            return "声明了 Mixin 配置 plugin，它能改注入集合，本加载器未解释其插件语义："
                    + "该制品的注入能力标 UNKNOWN，不按通过处理。原始证据：" + item.reason();
        }
        // 「降级加载」这个说法不是判决：缺口是债，本件制品按 REFUSED（我方）计、不进通过率分子，
        // 只是默认仍然继续加载、把放弃了什么打出来，{@code --strict} 才中止。
        return "该声明未承载（我方债：本件按 REFUSED 计，不进通过率分子）：" + item.reason();
    }

    /**
     * 一个制品的<b>已登记面</b>：承载数、缺口数，以及两者之和。
     *
     * <p><b>这不是「声明总数」，也不构成对账。</b>三项里 {@code declarations} 由另外两项相加得出
     * （{@link #reconcile(UmIr.Mod, List)} 就是这么算的），因此 {@code carried + gaps == declarations}
     * 恒真——它抓不到「一条声明在承载与台账两处都没出现」的那种静默丢失。曾经这里把它写成
     * 「声明 N 条 / 承载 M 个 / 缺口 N−M 条」并自称堵住了静默丢失，那是把同一份数拆成两栏再核对一遍。
     *
     * <p>真正能失败的检查只有两处，都不在这里：
     * <ul>
     *   <li>{@link #split(List, Set)} 的桶合计必须等于输入条数（制品侧原始清单 vs 分流结果）；</li>
     *   <li>解析侧要有一个独立数出来的声明总数——那需要在三个转换器里逐个枚举点计数，
     *       而同一个声明可能合法地映射成多个承载项或零个（配置重复合并、可选材质），
     *       没有这份枚举就不能凭空造一个分母。</li>
     * </ul>
     *
     * @param declarations 已登记面合计（{@code carried + gaps}）：给报表一行读，不是独立测出来的声明总数
     * @param carried      真正映射进 UMIR 的声明数
     * @param gaps         进台账的未承载声明数
     */
    public record Reconciliation(int declarations, int carried, int gaps) {

        public Reconciliation {
            if (declarations < 0 || carried < 0 || gaps < 0) {
                throw new IllegalArgumentException("对账计数不得为负: " + declarations + "/" + carried + "/" + gaps);
            }
            if (carried + gaps != declarations) {
                throw new IllegalStateException("已登记面不平：明细 " + carried + " + " + gaps
                        + " ≠ 合计 " + declarations + "（构造方把合计算错了）");
            }
        }

        @Override
        public String toString() {
            return "声明 " + declarations + " 条 / 承载 " + carried + " 个 / gaps " + gaps + " 条";
        }
    }

    /**
     * 按「承载面」统计一个已转换制品：承载面是注入目标 + 入口点 + 依赖 + mixin 配置，
     * 缺口数取台账条数。合计由两者相加给出，因此这里得到的是<b>已登记面</b>而不是声明总数——
     * 别把它当成「没有声明被漏掉」的证据（见 {@link Reconciliation} 的说明）。
     */
    public static Reconciliation reconcile(UmIr.Mod ir, List<CapabilityGap> gaps) {
        Objects.requireNonNull(ir, "ir");
        int carried = ir.entrypoints().size()
                + ir.dependencies().size()
                + ir.mixins().size()
                + ir.mixins().stream().mapToInt(config -> config.mixins().size()).sum()
                + ir.mixins().stream()
                        .flatMap(config -> config.mixins().stream())
                        .mapToInt(mixin -> mixin.injectionTargets().size())
                        .sum();
        return new Reconciliation(carried + gaps.size(), carried, gaps.size());
    }

    /**
     * 逐个列出被忽略的 Mixin 配置键：{@code <配置>#<键>}。
     *
     * <p>{@code MixinConfig.ignoredKeys} 的 javadoc 写的是「必须逐条留痕」，但留痕得有读者——
     * 这个方法是它的唯一读者入口：报表/PASS 行把它原样列出来，读者才知道哪些键我们认了但没搬运。
     * 忽略键不是缺口（它们确实不改变注入集合），但它属于「我们没做」的清单，不许只写不读。
     */
    public static List<String> ignoredConfigKeys(UmIr.Mod ir) {
        Objects.requireNonNull(ir, "ir");
        List<String> lines = new ArrayList<>();
        for (UmIr.MixinConfig config : ir.mixins()) {
            for (String key : config.ignoredKeys()) {
                lines.add(config.configEntry() + "#" + key);
            }
        }
        lines.sort(Comparator.naturalOrder());
        return List.copyOf(lines);
    }

    /** 按码聚合的计数，供报告与日志打印；空集合给空表。 */
    public static Map<String, Integer> countByCode(List<CapabilityGap> gaps) {
        Map<String, Integer> counts = new LinkedHashMap<>(CapabilityGap.countByCode(gaps));
        return counts;
    }
}
