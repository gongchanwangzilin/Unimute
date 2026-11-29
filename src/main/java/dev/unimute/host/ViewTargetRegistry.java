package dev.unimute.host;

import dev.unimute.failure.CapabilityGapCodes;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.Refusals;
import dev.unimute.preflight.InjectionTargetRegistry;
import dev.unimute.preflight.host.HostClassView;

import java.util.Objects;
import java.util.Set;

/**
 * 把 {@link HostClassView} 接成 {@link InjectionTargetRegistry}：同一份视图，既喂注入引擎，也喂 trace 内核。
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
 *       <p><b>临时借用码 {@link CapabilityGapCodes.Code#MIXIN_TARGET_INHERITED_UNSUPPORTED}，待换码。</b>
 *       该码的本意是「继承来的形态我们不支持」，与「我们没覆盖到」不是一件事；共用会让报表按码聚合时
 *       把「视野没到」数成「继承不支持」。专用码 {@code MIXIN_TARGET_COVERAGE_UNPROVEN} 归 L1 码表，
 *       落地后此处三档换成它，别留着过夜。</li>
 * </ul>
 */
final class ViewTargetRegistry implements InjectionTargetRegistry {

    private static final String COMPONENT = "host-runtime-kernel";
    private static final String INVARIANT = "注入目标只能由本次加载的唯一类视图作答，不许另建一份索引";
    private static final String CLAUSE = "CLS-005";

    private final HostClassView view;

    private ViewTargetRegistry(HostClassView view) {
        this.view = view;
    }

    static ViewTargetRegistry over(HostClassView view) {
        return new ViewTargetRegistry(Objects.requireNonNull(view, "类视图不得为空：空视图必须显式建成 Uncovered"));
    }

    @Override
    public Resolution resolve(String targetClass, String member) {
        MemberMember parsed = MemberMember.parse(targetClass, member);
        if (parsed.malformed != null) {
            return unresolved(CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_MALFORMED, targetClass + "#" + member,
                    parsed.malformed);
        }

        HostClassView.Lookup owner = view.resolve(targetClass);
        if (owner instanceof HostClassView.Lookup.Uncovered uncovered) {
            return unresolved(CapabilityGapCodes.Code.MIXIN_TARGET_INHERITED_UNSUPPORTED,
                    targetClass + "#" + member,
                    "类 " + targetClass + " 在我们的视野之外（" + uncovered.reason() + "），"
                            + "无法判定目标 " + member + " 是否存在");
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

        HostClassView.MemberLookup memberLookup = view.resolveMember(hit.internalName(), parsed.name, parsed.descriptor);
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
            return unresolved(CapabilityGapCodes.Code.MIXIN_TARGET_INHERITED_UNSUPPORTED,
                    targetClass + "#" + member,
                    "成员 " + member + " 在我们的视野之外（" + uncovered.reason() + "），无法判定它是否存在");
        }
        throw new IllegalStateException("类视图回答了未登记的成员结局: " + memberLookup);
    }

    private static String sameNameHint(Set<String> sameName) {
        if (sameName.isEmpty()) {
            return "";
        }
        return "（同名但描述符不同：" + String.join(", ", sameName.stream().sorted().toList()) + "）";
    }

    private static Resolution unresolved(CapabilityGapCodes.Code code, String subject, String detail) {
        LoadRefusal refusal = Refusals.capabilityGap(COMPONENT, INVARIANT, CLAUSE, code.code(), subject, detail);
        return new Resolution.Unresolved(refusal);
    }

    /** 成员声明的拆解结果：{@code name(+descriptor)}；拆不出来时 {@code malformed} 带原文理由。 */
    private record MemberMember(String name, String descriptor, String malformed) {

        static MemberMember parse(String targetClass, String member) {
            if (targetClass == null || targetClass.isBlank()) {
                return new MemberMember("", "", "目标类为空，成员声明 " + member + " 无从定位");
            }
            if (member == null || member.isBlank()) {
                return new MemberMember("", "", "空成员声明：目标 " + targetClass + " 必须写成 name+descriptor");
            }
            int paren = member.indexOf('(');
            if (paren > 0) {
                return new MemberMember(member.substring(0, paren), member.substring(paren), null);
            }
            if (paren == 0) {
                return new MemberMember("", "", "成员声明缺名字: " + targetClass + "#" + member);
            }
            int colon = member.indexOf(':');
            if (colon > 0 && colon < member.length() - 1) {
                return new MemberMember(member.substring(0, colon), member.substring(colon + 1), null);
            }
            return new MemberMember("", "",
                    "成员声明不是合法的 name+descriptor: " + targetClass + "#" + member
                            + "（方法要写 (…)T，字段要写 :L…; 或 :I）");
        }
    }
}
