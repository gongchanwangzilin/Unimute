package dev.unimute.host;

import dev.unimute.failure.CapabilityGapCodes;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.Refusals;
import dev.unimute.failure.ViewEvidence;
import dev.unimute.preflight.InjectionTargetRegistry;
import dev.unimute.preflight.host.HostClassView;
import dev.unimute.preflight.selector.SelectorResolver;

import java.util.Objects;
import java.util.Set;

/**
 * <b>测试专用镜像：产品路径不构造本类（{@code LoaderMain} 走 {@code JarInjectionTargetRegistry}），
 * 本类存在的唯一理由是可把覆盖证据做成可调参数。</b>把 {@link HostClassView} 接成 {@link InjectionTargetRegistry}：
 * 同一份视图，既喂注入引擎，也喂 trace 内核。
 *
 * <p><b>它为什么留着而不是换掉。</b>换到产品那一个注册表上零收益、有回归风险；而「产品走 A、测试走 B」
 * 这条账的正确修法是对账断言，不是删掉镜像——删掉只是把差异藏起来。对账在
 * {@code ViewTargetMirrorTest}：同一份宿主 jar、同一个目标，两侧必须给出同一码、同一归因。
 *
 * <p>与产品那两个注册表的分工要写清，免得后来者拿它当产品面：
 * {@code JarInjectionTargetRegistry} 的「类不在索引里」这一句<b>只报码、不改归因</b>，由消费者
 * （{@code MixinPreflight}）按覆盖率决定记模组还是记我们；本类则把那份决定收在自己身上（{@code Refusals}
 * 按 {@link ViewEvidence} 分派）。两侧在 COMPLETE 输入上结论一致，差别只在「谁来判」。
 *
 * <h2>为什么要有这一层</h2>
 *
 * <p>本内核原先自己用 {@code JarInjectionTargetRegistry.fromHostJar} 重建一份混淆名索引，而 pipeline 用的是
 * 另一份。两份索引对同一个目标给出不同答案时，方向是<b>把正常模组判死</b>——同一件制品的合流测试与
 * 命令行测试会得出相反结论。
 *
 * <p>收视图之后只有一份：索引建一次，{@code internalNames}/{@code bytesOf}/{@code resolve}/{@code resolveMember}
 * 都答同一个对象。这里只做「视图三结局 → 注册表两结局」的搬运，不引入第二份表。
 *
 * <h2>三结局怎么落到拒绝码上</h2>
 *
 * <p>{@link HostClassView} 区分「命中 / 三个命名空间都没有 / 我们答不了」，注册表只有「可解析 / 不可解析」。
 * 搬运时两档必须用不同的码，否则「我们没索引到」会被报表读成「模组的目标不存在」：
 *
 * <ul>
 *   <li>{@code Hit} → {@link Resolution.Resolved}，{@code declaredBy} 取视图给出的真实声明者；</li>
 *   <li>{@code Absent} / {@code MemberAbsent} → {@link CapabilityGapCodes.Code#MIXIN_TARGET_CLASS_UNRESOLVED}
 *       / {@link CapabilityGapCodes.Code#MIXIN_TARGET_MEMBER_UNRESOLVED}：视野完整时的正面否定；</li>
 *   <li>{@code Uncovered} → 我们答不了，这一档<b>不许</b>写成「不存在」。
 *       类级用 {@link CapabilityGapCodes.Code#MIXIN_TARGET_COVERAGE_UNPROVEN}、成员级用
 *       {@link CapabilityGapCodes.Code#MIXIN_TARGET_MEMBER_NOT_PROVEN}（两档分开：类级没覆盖与成员链没探查到
 *       是两种债，修法不同，并成一个数就看不出该修哪一处）。此前这里临时借 {@code MIXIN_TARGET_INHERITED_UNSUPPORTED}，
 *       那个码说的是「继承来的形态我们不支持」，与本条归因方向相反。</li>
 * </ul>
 *
 * <h2>否定记谁的债，由视野证据决定，不由本类决定</h2>
 *
 * <p>前两档说的「正面否定」只在<b>视野完整</b>时才成立。所以本类把 {@link ViewEvidence} 收成构造参数、
 * 一路带进 {@link Refusals#capabilityGap}：视野完整时 {@code MIXIN_TARGET_CLASS_UNRESOLVED} /
 * {@code MIXIN_TARGET_MEMBER_UNRESOLVED} 记模组的债；视野不完整时换成对侧码并留 {@code degraded-from=}。
 * <b>证据不许在这里默认为空</b>——一旦默认 {@link ViewEvidence#unknown()}，这两条码就再也升不到模组那一栏，
 * 「模组的目标不存在」这件事从报表里消失，只剩我们凭空多出来的债。
 */
final class ViewTargetRegistry implements InjectionTargetRegistry {

    private static final String COMPONENT = "host-runtime-kernel";
    private static final String INVARIANT = "注入目标只能由本次加载的唯一类视图作答，不许另建一份索引";
    private static final String CLAUSE = "CLS-005";

    private final HostClassView view;

    /** 本次加载对宿主内容看过多少：本类产的两条否定码记谁的债，全看这一份证据。 */
    private final ViewEvidence evidence;

    private ViewTargetRegistry(HostClassView view, ViewEvidence evidence) {
        this.view = view;
        this.evidence = evidence;
    }

    /**
     * 收视图与视野证据建注册表。
     *
     * <p>证据是必填参数，**不给默认值**：默认 {@link ViewEvidence#unknown()} 会让下面那两个否定码永远停在
     * 「我们没证」那一栏，而调用方其实可能拿着完整的索引——那种默认不是省事，是把模组的事改记成我们的债。
     */
    static ViewTargetRegistry over(HostClassView view, ViewEvidence evidence) {
        return new ViewTargetRegistry(
                Objects.requireNonNull(view, "类视图不得为空：空视图必须显式建成 Uncovered"),
                Objects.requireNonNull(evidence, "视野证据不得为空：判不了就显式传 ViewEvidence.unknown()"));
    }

    /**
     * 选择器形态判定：**不写第二套语法**，一律走 {@link SelectorResolver#parse}。
     *
     * <p>为什么要借它：同一段选择器文本今天在两个消费站点被各自解析过，一处认前缀通配、另一处当畸形，
     * 于是一件正常的 modernfix（14 条 `*` 选择器、`required=true`）被整件判死，理由是「注入成员不是合法的
     * name+descriptor」——而通配是 Mixin 的合法语法，我们的问题是「没有多值入口」。
     *
     * <p>四档分开落码，都不判死模组：通配 → {@code MIXIN_TARGET_WILDCARD_UNSUPPORTED}；正则 →
     * {@code MIXIN_TARGET_SELECTOR_REGEX_UNSUPPORTED}；只有名字没有描述符 → {@code MIXIN_TARGET_MEMBER_AMBIGUOUS}
     * （我们不替模组挑候选）；语法的确不成立 → {@code MIXIN_TARGET_MEMBER_MALFORMED}。
     */
    @Override
    public Resolution resolve(String targetClass, String member) {
        if (targetClass == null || targetClass.isBlank()) {
            return unresolved(CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_MALFORMED, String.valueOf(member),
                    "目标类为空，成员声明 " + member + " 无从定位");
        }
        if (member == null || member.isBlank()) {
            return unresolved(CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_MALFORMED, targetClass + "#",
                    "空成员声明：目标 " + targetClass + " 必须写成 name+descriptor");
        }
        // 裸量词：上游 {@code MemberInfo} 用 {@code *}（Quantifier.ANY，全部成员）与 {@code +}
        // （Quantifier.PLUS，至少一个）表示「这个成员声明适用于所有匹配成员」。合法语法，我们没有多值入口。
        // 共享解析器今天不认这两形态（它对 {@code ""} 判不出名字），所以在这里先判，判完再交给它。
        if (member.equals("*") || member.equals("+")) {
            return unresolved(CapabilityGapCodes.Code.MIXIN_TARGET_WILDCARD_UNSUPPORTED,
                    targetClass + "#" + member,
                    "成员选择器是通配量词 " + member + "（上游 Quantifier.ANY/PLUS：全部成员/至少一个匹配），"
                            + "是合法语法；我们的入口只接受单值（我们的债，不是模组写错）");
        }
        SelectorResolver.Parsed parsed = SelectorResolver.parse(member);
        if (parsed instanceof SelectorResolver.Parsed.Malformed malformed) {
            return unresolved(CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_MALFORMED, targetClass + "#" + member,
                    "成员声明不是合法的 name+descriptor，也不是合法的选择器形态: " + malformed.text());
        }
        if (parsed instanceof SelectorResolver.Parsed.Regex regex) {
            return unresolved(CapabilityGapCodes.Code.MIXIN_TARGET_SELECTOR_REGEX_UNSUPPORTED,
                    targetClass + "#" + member,
                    "选择器是正则 /" + regex.pattern() + "/：正则是 Mixin 的合法语法，我们不解释它（我们的债）");
        }
        if (parsed instanceof SelectorResolver.Parsed.Wildcard wildcard) {
            return unresolved(CapabilityGapCodes.Code.MIXIN_TARGET_WILDCARD_UNSUPPORTED,
                    targetClass + "#" + member,
                    "选择器是前缀通配 " + wildcard.prefix() + "*：通配是 Mixin 的合法语法，我们的入口只接受单值"
                            + "（我们的债，不是模组写错）");
        }
        if (parsed instanceof SelectorResolver.Parsed.Descriptorless descriptorless) {
            return unresolved(CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_AMBIGUOUS, targetClass + "#" + member,
                    "选择器只给了名字 " + descriptorless.name() + "、没有描述符：我们不替模组挑候选成员");
        }
        if (parsed instanceof SelectorResolver.Parsed.Qualified qualified) {
            if (qualified.member().isBlank()) {
                return unresolved(CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_MALFORMED, targetClass + "#" + member,
                        "只有声明者前缀、没有成员名: " + qualified.owner());
            }
            // 声明者前缀是更强的主张：判定收窄到那个 owner，而不是丢掉前缀在原目标上查。
            return resolve(qualified.owner().replace('/', '.'), qualified.member());
        }
        if (!(parsed instanceof SelectorResolver.Parsed.Explicit explicit)) {
            throw new IllegalStateException("选择器解析给出了未登记的形态: " + parsed);
        }
        String name = explicit.name();
        String descriptor = explicit.descriptor();

        HostClassView.Lookup owner = view.resolve(targetClass);
        if (owner instanceof HostClassView.Lookup.Uncovered uncovered) {
            return coverageUnproven(targetClass + "#" + member, "CLASS_UNPROVEN", "类 " + targetClass,
                    uncovered.reason(), "无法判定目标 " + member + " 是否存在");
        }
        if (owner instanceof HostClassView.Lookup.Absent) {
            return unresolved(CapabilityGapCodes.Code.MIXIN_TARGET_CLASS_UNRESOLVED,
                    targetClass + "#" + member,
                    "宿主类视图里没有类 " + targetClass + "（本次加载共 " + view.internalNames().size() + " 个类），"
                            + "目标 " + member + " 无法解析");
        }
        if (!(owner instanceof HostClassView.Lookup.Hit hit)) {
            throw new IllegalStateException("类视图回答了未登记的结局: " + owner);
        }

        HostClassView.MemberLookup memberLookup = view.resolveMember(hit.internalName(), name, descriptor);
        if (memberLookup instanceof HostClassView.MemberLookup.Hit memberHit) {
            HostClassView.MemberRef ref = memberHit.ref();
            return new Resolution.Resolved(targetClass, ref.name() + ref.descriptor(), memberHit.declaredBy());
        }
        if (memberLookup instanceof HostClassView.MemberLookup.MemberAbsent absent) {
            return unresolved(CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_UNRESOLVED,
                    targetClass + "#" + member,
                    "类 " + hit.internalName() + "（" + hit.namespace() + "）里没有成员 " + member
                            + sameNameHint(absent.sameName()));
        }
        if (memberLookup instanceof HostClassView.MemberLookup.Uncovered uncovered) {
            return coverageUnproven(targetClass + "#" + member, "CHAIN_UNPROVEN",
                    "成员 " + member + "（类 " + hit.internalName() + "）", uncovered.reason(),
                    "无法判定它是否存在");
        }
        throw new IllegalStateException("类视图回答了未登记的成员结局: " + memberLookup);
    }

    private static String sameNameHint(Set<String> sameName) {
        if (sameName.isEmpty()) {
            return "";
        }
        return "（同名但描述符不同：" + String.join(", ", sameName.stream().sorted().toList()) + "）";
    }

    /**
     * 「我们答不了」这一档：视野没覆盖到这个名字，因此**不能**写成「目标不存在」。
     *
     * <p>码用 {@code MIXIN_TARGET_COVERAGE_UNPROVEN}（缺口表里已登记，归我方债）。此前借的是
     * {@code MIXIN_TARGET_INHERITED_UNSUPPORTED}——那个码说的是「模组用了继承成员、我们不支持」，
     * 与本条归因方向相反：借用会把「我们视野不足」写成「模组写法我们不管」。
     *
     * <p>detail 必须写清三样（缺一样这条就与「目标缺失」分不开）：**索引覆盖了多少类**、**被查的名字**、
     * 以及**为什么无法区分「不存在」与「没索引」**。第一项取本次类视图自报的类数，第三项来自视图给出的
     * reason（覆盖边界是我们自己的，说得出为什么就到不了这里）。
     *
     * <p>前缀 {@code coverage=CLASS_UNPROVEN|CHAIN_UNPROVEN} 是给报表用的机器可读部分：类级没覆盖与
     * 成员链没探查到是两种债，修法不同，不许并成一个数。
     */
    private Resolution coverageUnproven(String subject, String kind, String what, String reason, String consequence) {
        CapabilityGapCodes.Code code = "CLASS_UNPROVEN".equals(kind)
                ? CapabilityGapCodes.Code.MIXIN_TARGET_COVERAGE_UNPROVEN
                : CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_NOT_PROVEN;
        return unresolved(code, subject,
                "coverage=" + kind + " 被查名字=" + what + " 视图类数=" + view.internalNames().size()
                        + " 原因=" + reason + "；" + consequence
                        + "——无法区分「它不存在」与「我们没索引到这个名字」，所以按我方视野不足记，"
                        + "不按模组缺陷记");
    }

    /**
     * 本类唯一一条拒绝产出点：归因由 {@link Refusals} 按 {@link #evidence} 分派，本类不再自己判「算谁的债」。
     *
     * <p>此前这里走的是不带证据的重载，等于「我们没表态」——于是 {@code MIXIN_TARGET_CLASS_UNRESOLVED} /
     * {@code MIXIN_TARGET_MEMBER_UNRESOLVED} 即使在视野完整时也被降成对方码，两条码在产品里一次都产不出来。
     */
    private Resolution unresolved(CapabilityGapCodes.Code code, String subject, String detail) {
        LoadRefusal refusal =
                Refusals.capabilityGap(COMPONENT, INVARIANT, CLAUSE, code.code(), subject, detail, evidence);
        return new Resolution.Unresolved(refusal);
    }
}
