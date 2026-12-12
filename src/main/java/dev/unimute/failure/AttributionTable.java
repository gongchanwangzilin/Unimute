package dev.unimute.failure;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 一条拒绝的<b>归因</b>：这码的责任在谁身上。与「是不是能力缺口」是两件事。
 *
 * <p>为什么要两张表：{@link CapabilityGapCodes} 回答「这是不是我们没做到」，供审计与启动摘要用；
 * 而报表分桶要回答的是「这一条算谁的债」。此前分桶直接读 {@code isCapabilityGap}，于是
 * 同一份拒绝链上同一个码能得出两个答案——{@code JarInjectionTargetRegistry} 产 {@code MALFORMED} 时走
 * {@link Refusals#capabilityGap}（写死「我方缺陷」），而分桶又按「缺口码」把它记成缺口。
 * <b>一个码两个答案比答错更糟</b>：报表与日志互相指认对方在撒谎。
 *
 * <p>三档：{@link Debt#OUR_DEBT}（我们没做到）、{@link Debt#MOD_DEFECT}（模组自己写坏了）、
 * {@link Debt#MOD_CONFLICT}（两个模组撞车）。
 *
 * <p>未登记的码不返回默认值，直接抛：默认值会把新码静默归错桶，而那正是这张表存在的理由。
 * 判定「能不能判归模组」需要正面证据（视野完整），见 {@link #of(String, boolean)}。
 */
public final class AttributionTable {

    /** 归因值。名字刻意不叫 {@code Attribution}：那已经是失败分类器的证据类型。 */
    public enum Debt {
        /** 我们的债：我们没实现/没看清，记加载器缺陷，绝不进通过率分子。 */
        OUR_DEBT,
        /** 模组自己的事：文本不成形、声明了不兼容的版本、同一制品重复注册。 */
        MOD_DEFECT,
        /** 两个模组撞车：注册项重名、模组 id 重名（不同制品）。 */
        MOD_CONFLICT,
        /**
         * 加载器自身没算出 / 撑不住，且这不是「欠着的功能」（{@link #OUR_DEBT}）而是「这一步我们做不出来」。
         *
         * <p>与 {@link #OUR_DEBT} 的区别在桶：那一档进 {@code LOADER_SELF_DEFECT}（功能做了但做错了，是 bug），
         * 这一档进 {@code LOADER_DEFECT}（这一步的前提不成立，本次加载停下）。两者对玩家说的话不同，
         * 所以在表里就分开，不靠 {@code kind()} 的默认分支兜。
         *
         * <p>只登记「计划期自身判据」这一类码（计划期唯一性、计划期比较器）。制品展开限额那五条
         * 仍然按原样不进表——它们是策略上限，不是做不出来。
         */
        LOADER_DEFECT
    }

    /**
     * 覆盖相关的那一档：只有这两条。
     *
     * <p>它们的归因**取决于我们有没有正面证据说明视野完整**：覆盖完整时「这个成员不存在」是可复查的
     * 否定（记模组），覆盖不全时那只是「我们没看清」（记我们）。把它们写成常量，就等于把
     * 「判不了」悄悄折成「模组坏了」——那是本仓库最贵的一类误判。
     */
    private static final Set<String> COVERAGE_DEPENDENT = Set.of(
            CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_UNRESOLVED.code(),
            CapabilityGapCodes.Code.MIXIN_TARGET_CLASS_UNRESOLVED.code());

    private static final Map<String, Debt> TABLE;

    static {
        Map<String, Debt> table = new LinkedHashMap<>();
        // 全部能力缺口码默认是我们这一栏的债；下面三条例外（模组的事）单独覆盖。
        for (String code : CapabilityGapCodes.all()) {
            table.put(code, Debt.OUR_DEBT);
        }
        for (String code : CapabilityGapCodes.notCapabilityGaps()) {
            table.put(code, Debt.MOD_DEFECT);
        }
        // 模组侧：文本不成形、元数据缺失/歧义、同一制品重复注册。
        table.put(CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_MALFORMED.code(), Debt.MOD_DEFECT);
        table.put(Refusals.MOD_METADATA_MISSING, Debt.MOD_DEFECT);
        table.put(Refusals.MOD_METADATA_UNREADABLE, Debt.MOD_DEFECT);
        table.put(Refusals.NOT_A_FORGE_MOD_ARTIFACT, Debt.MOD_DEFECT);
        table.put(Refusals.NOT_A_NEOFORGE_MOD_ARTIFACT, Debt.MOD_DEFECT);
        table.put(Refusals.STAGE_OUTCOME_UNKNOWN, Debt.OUR_DEBT);
        table.put(Refusals.MOD_METADATA_AMBIGUOUS, Debt.MOD_DEFECT);
        table.put(Refusals.MOD_ARCHIVE_UNREADABLE, Debt.MOD_DEFECT);
        // 路径穿越：恶意/畸形输入，模组的事，且必须拒绝（不是缺口、不进缺口桶）。
        table.put(Refusals.MOD_ARCHIVE_PATH_TRAVERSAL, Debt.MOD_DEFECT);
        // 声明了注入配置却一个注入类都没接到：声明面与承载面对账不上，是制品的问题。
        table.put(Refusals.MIXIN_DECLARATION_MISSING, Debt.MOD_DEFECT);
        // 监听器抛异常：模组写的代码炸了。
        table.put(Refusals.EVENT_DISPATCH_FAILED, Debt.MOD_DEFECT);
        // 撞车三兄弟 + 占保留命名空间：撞车双方都在制品一侧，不是我们没实现。
        table.put(Refusals.REGISTRY_DUPLICATE, Debt.MOD_CONFLICT);
        table.put(Refusals.EVENT_DUPLICATE_SUBSCRIPTION, Debt.MOD_CONFLICT);
        table.put(Refusals.CLIENT_DUPLICATE_HOOK, Debt.MOD_CONFLICT);
        table.put(Refusals.REGISTRY_NAMESPACE_RESERVED, Debt.MOD_CONFLICT);
        table.put(Refusals.DEPENDENCY_CYCLE, Debt.MOD_DEFECT);
        // @At(id=X) 指向不存在的 slice：模组写了一个不存在的名字，与我们的视野无关。
        table.put(Refusals.AT_SLICE_ID_UNKNOWN, Debt.MOD_DEFECT);
        // @At 的字面量与 At.Shift 的取值不在上游词表里：作者打错了字，不是我们没实现（那一侧是缺口码表）。
        table.put(Refusals.AT_LITERAL_UNKNOWN, Debt.MOD_DEFECT);
        table.put(Refusals.AT_SHIFT_UNKNOWN, Debt.MOD_DEFECT);
        // require=N 已支持但实测匹配数不等于 N：声明是模组写的，数也从它的目标方法里数出来。
        table.put(Refusals.MIXIN_REQUIRE_COUNT_UNMET, Debt.MOD_DEFECT);
        // 落点代码比不出来：判据在我们这边（归一化拿不到载荷），按不确定默认拒绝。
        table.put(Refusals.INJECT_LANDING_COMPARISON_FAILED, Debt.OUR_DEBT);
        // 选择文件读不出来：文件与格式都是我们的，归我方债。
        table.put(Refusals.LAUNCH_CHOICES_UNREADABLE, Debt.OUR_DEBT);
        table.put(Refusals.REGISTRY_IDENTIFIER_REDECLARED, Debt.MOD_DEFECT);
        // 冲突侧：撞车只在「来源不同」时成立，所以与同制品重定义分属两栏。
        table.put(Refusals.MOD_ID_DUPLICATE, Debt.MOD_CONFLICT);
        // 同一个制品自己把同一个 id 声明两遍：模组写重，不是两个模组打架（判据是来源是否同一制品）。
        table.put(Refusals.MOD_ID_DECLARED_TWICE, Debt.MOD_DEFECT);
        table.put(Refusals.REGISTRY_IDENTIFIER_DUPLICATE, Debt.MOD_CONFLICT);
        // 同一个宿主插槽被两件制品以排他策略占用：撞车在来源之间，与同制品重定义分属两栏。
        table.put(Refusals.MIXIN_SLOT_EXCLUSIVE_CONFLICT, Debt.MOD_CONFLICT);
        table.put(Refusals.PROVIDES_IMPERSONATES, Debt.MOD_CONFLICT);
        // 跨平台双开与关键依赖冲突：都是「两个东西撞车」，归冲突档；取证要求见各自 javadoc 的命中判据。
        table.put(Refusals.CROSS_PLATFORM_API_CONFLICT, Debt.MOD_CONFLICT);
        table.put(Refusals.CRITICAL_DEPENDENCY_CONFLICT, Debt.MOD_CONFLICT);
        // 我们自己记的东西出错：注入台账记重这类，是加载器缺陷。
        // 「有声明我们没承载」是我们没接住合法声明，不是模组写错。
        table.put(Refusals.UNMAPPED_DECLARATIONS, Debt.OUR_DEBT);
        table.put(Refusals.REGISTRY_DUPLICATE_ENTRY, Debt.OUR_DEBT);
        // 依赖与入口点/注入类的声明缺失：声明是制品写的，归模组（冲突那条按见证归冲突档）。
        table.put(Refusals.DEPENDENCY_CONFLICT, Debt.MOD_CONFLICT);
        table.put(Refusals.ENTRYPOINT_CONSTRUCTOR_ABSENT, Debt.MOD_DEFECT);
        // 不可访问是我们没做 setAccessible：记我方债，不记模组。
        table.put(Refusals.ENTRYPOINT_INACCESSIBLE, Debt.OUR_DEBT);
        table.put(Refusals.DEPENDENCY_MISSING, Debt.MOD_DEFECT);
        table.put(Refusals.ENTRYPOINT_CLASS_ABSENT, Debt.MOD_DEFECT);
        table.put(Refusals.MIXIN_CLASS_ABSENT, Debt.MOD_DEFECT);
        // 我们自己写坏了字节：加载器缺陷，进 LOADER_SELF_DEFECT（与「我们设的限额」不同桶）。
        table.put(Refusals.WRITTEN_BYTECODE_INVALID, Debt.OUR_DEBT);
        // 通配送进单值入口：已有入口却走错，是我方接线错，归加载器缺陷（与「还没做多值入口」不是同一件事）。
        table.put(Refusals.MIXIN_WILDCARD_NOT_EXPANDED, Debt.OUR_DEBT);
        // 入口点声明了却没跑到：可能是我们的调度，也可能是制品自身链接失败，先记我方债，具体原因由更细的明细说。
        table.put(Refusals.ENTRYPOINT_NOT_REACHED, Debt.OUR_DEBT);
        // 计划期自身判据出错：我们没在计划期算出唯一性 / 算不出两条注入是否等价。
        // 明确登记为 LOADER_DEFECT，不落默认桶——落默认桶意味着「换个 kind 推导就换一个桶」，
        // 而这两条的归因本身就是它们存在的理由。
        table.put(Refusals.PLAN_REGISTRATION_ID_TWICE, Debt.LOADER_DEFECT);
        table.put(Refusals.PLAN_INJECTION_INCOMPARABLE, Debt.LOADER_DEFECT);
        // 制品展开限额（ARTIFACT_* 五条）**故意不登记在这张表里**：它们是我们的策略上限，不是「我们做错了」。
        // 不进表时 {@link RefusalTally#bucketOf} 按拒绝 kind 落 LOADER_DEFECT；登记成 OUR_DEBT 会落
        // LOADER_SELF_DEFECT，而那一栏的语义是「功能做了但做错了」（bug）。这一条与 T1 的桶断言一致：
        // 配额拒绝进 LOADER_DEFECT、不进 LOADER_SELF_DEFECT。
        // 元数据 / 注入配置 / 入口点的形态错误：声明是模组写的，归模组。
        table.put(Refusals.MOD_METADATA_INVALID, Debt.MOD_DEFECT);
        table.put(Refusals.MIXIN_CONFIG_INVALID, Debt.MOD_DEFECT);
        table.put(Refusals.MIXIN_CONFIG_UNREADABLE, Debt.MOD_DEFECT);
        table.put(Refusals.MIXIN_CONFIG_MISSING_FIELD, Debt.MOD_DEFECT);
        table.put(Refusals.MIXIN_CONFIG_ABSENT, Debt.MOD_DEFECT);
        table.put(Refusals.MIXIN_CONFIG_ROOT_NOT_OBJECT, Debt.MOD_DEFECT);
        table.put(Refusals.ACCESS_WIDENER_INVALID, Debt.MOD_DEFECT);
        table.put(Refusals.FORGE_MOD_METADATA_INVALID, Debt.MOD_DEFECT);
        table.put(Refusals.FORGE_MOD_METADATA_MISSING_FIELD, Debt.MOD_DEFECT);
        table.put(Refusals.FORGE_MOD_VERSION_PLACEHOLDER_UNRESOLVED, Debt.MOD_DEFECT);
        table.put(Refusals.FORGE_MOD_VERSION_PLACEHOLDER_UNSUPPORTED, Debt.MOD_DEFECT);
        table.put(Refusals.FORGE_MOD_CLASS_UNREADABLE, Debt.MOD_DEFECT);
        table.put(Refusals.FORGE_MANIFEST_MALFORMED, Debt.MOD_DEFECT);
        table.put(Refusals.FORGE_MANIFEST_MIXIN_CONFIGS_INVALID, Debt.MOD_DEFECT);
        table.put(Refusals.FORGE_ENTRYPOINT_AMBIGUOUS, Debt.MOD_DEFECT);
        table.put(Refusals.FORGE_ENTRYPOINT_MOD_ID_MISMATCH, Debt.MOD_DEFECT);
        table.put(Refusals.FORGE_ENTRYPOINT_CONSTRUCTOR_NOT_UNIQUE, Debt.MOD_DEFECT);
        table.put(Refusals.NEOFORGE_MOD_METADATA_INVALID, Debt.MOD_DEFECT);
        table.put(Refusals.NEOFORGE_MOD_METADATA_MISSING_FIELD, Debt.MOD_DEFECT);
        table.put(Refusals.NEOFORGE_MOD_VERSION_PLACEHOLDER_UNRESOLVED, Debt.MOD_DEFECT);
        table.put(Refusals.NEOFORGE_MOD_VERSION_PLACEHOLDER_UNSUPPORTED, Debt.MOD_DEFECT);
        table.put(Refusals.NEOFORGE_MANIFEST_INVALID, Debt.MOD_DEFECT);
        table.put(Refusals.NEOFORGE_ENTRYPOINT_AMBIGUOUS, Debt.MOD_DEFECT);
        table.put(Refusals.NEOFORGE_ENTRYPOINT_MOD_ID_MISMATCH, Debt.MOD_DEFECT);
        table.put(Refusals.NEOFORGE_ENTRYPOINT_CONSTRUCTOR_NOT_UNIQUE, Debt.MOD_DEFECT);
        // 归因表的每一个键都必须有「声明处」：拒绝码在 Refusals 里声明，缺口码在 CapabilityGapCodes 里声明。
        // 这条校验原先只由用例比对一份手抄清单，于是产品里没人读 — 一个拼错的码串会安静地留在表里，
        // 而报表按码聚合时它既不算拒绝也不算缺口。写在静态初始化里：错了当场炸，且是生产路径上炸。
        java.util.Set<String> declared = new java.util.LinkedHashSet<>(Refusals.declaredCodes());
        declared.addAll(CapabilityGapCodes.all());
        declared.addAll(CapabilityGapCodes.notCapabilityGaps());
        for (String code : table.keySet()) {
            if (!declared.contains(code)) {
                throw new IllegalStateException("归因表里的码没有声明处（既不在 Refusals.declaredCodes，"
                        + "也不在 CapabilityGapCodes）：" + code + "——报表会把它算成未登记码");
            }
        }
        TABLE = Collections.unmodifiableMap(table);
    }

    private AttributionTable() {}

    /** 表里现有的全部码（供自检核对「与码表键集合一致」）。 */
    public static Set<String> keys() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(TABLE.keySet()));
    }

    /**
     * 不看覆盖证据的归因。
     *
     * <p>覆盖相关的那两条在这里按 {@link Debt#OUR_DEBT} 回答——「判不了」必须落到我们这边，
     * 需要判模组的地方要用 {@link #of(String, boolean)} 并把正面证据带进来。
     *
     * @throws IllegalArgumentException 码不在表里（不返回默认值）
     */
    public static Debt of(String code) {
        return of(code, false);
    }

    /**
     * 看覆盖证据的归因。
     *
     * @param coverageComplete 我们是否有正面证据说明视野完整（索引覆盖了这个命名空间）
     */
    public static Debt of(String code, boolean coverageComplete) {
        Debt debt = TABLE.get(code);
        if (debt == null) {
            throw new IllegalArgumentException(
                    "码 " + code + " 没有登记归因：新码必须同时进 AttributionTable，否则它会被静默归进错误的桶");
        }
        if (COVERAGE_DEPENDENT.contains(code)) {
            return coverageComplete ? Debt.MOD_DEFECT : Debt.OUR_DEBT;
        }
        return debt;
    }

    /**
     * 「断言宿主里不存在某物」的码 → 视野不全时该用的我方债码。
     *
     * <p>为什么是**换一个码**而不是「同一个码改归因」：{@link RefusalTally#bucketOf} 对已登记的码只读本表
     * （按码定桶），同一个码改单条归因会得到 {@code kind()=OUR_DEBT} 而打印桶是 {@code MOD_DEFECT} 的半状态——
     * 半状态比不改更坏。换成对方码之后，桶自然落在债那一栏，按码聚合也能逐条对回来。
     *
     * <p>只收「否定宿主内容」的码：元数据类（{@code MOD_METADATA_*}）、冲突类、同一制品重名**不在此表**——
     * 那些判定的凭据不是我们对宿主的视野，降级它们等于替模组开脱。
     */
    private static final Map<String, String> MOD_BLAME_COUNTERPART = Map.of(
            CapabilityGapCodes.Code.MIXIN_TARGET_CLASS_UNRESOLVED.code(),
            CapabilityGapCodes.Code.MIXIN_TARGET_COVERAGE_UNPROVEN.code(),
            CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_UNRESOLVED.code(),
            CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_NOT_PROVEN.code(),
            CapabilityGapCodes.Code.MIXIN_TARGET_SIGNATURE_MISMATCH.code(),
            CapabilityGapCodes.Code.MIXIN_TARGET_SIGNATURE_NOT_PROVEN.code(),
            CapabilityGapCodes.Code.MIXIN_REQUIRED_TARGET_UNRESOLVED.code(),
            CapabilityGapCodes.Code.MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT.code());

    /** 这个码在视野不全时该换成哪个码；不在表里的码（其判定不依赖视野）返回空。 */
    public static Optional<String> counterpartOf(String code) {
        return Optional.ofNullable(MOD_BLAME_COUNTERPART.get(code));
    }

    /** 只给「码可能来自合并前的旧记录」这类读取侧用：判不出来不猜。 */
    public static Optional<Debt> tryOf(String code) {
        Debt debt = TABLE.get(code);
        return debt == null ? Optional.empty() : Optional.of(debt);
    }
}
