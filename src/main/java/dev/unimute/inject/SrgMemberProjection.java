package dev.unimute.inject;

import dev.unimute.preflight.host.HostSrgMappings;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 成员级投影的实现：把制品选择器里的 SRG 名（{@code m_12345_} / {@code f_118468_}）翻到宿主命名空间。
 *
 * <p><b>映射表不在这里。</b>表由 L3 的 {@link HostSrgMappings} 读那份 tiny/tsrg，本类只把它的
 * {@code officialMember} 接到 {@link TargetNameTranslation#translateMember} 上。注入层再读一份映射，
 * 就会出现「预检说这个成员存在、注入说没有」这种谁都想不到的不一致——而那正是假缺口的第一种形态。
 *
 * <p>类名这一维 SRG 表不参与（Forge 的类名本来就是官方名），所以 {@link #translate} 原样通过。
 * 装配方建它的方式：{@code new SrgMemberProjection(HostSrgMappings.fromTsrg(路径))}。
 */
public final class SrgMemberProjection implements TargetNameTranslation {

    /** SRG 名本身（不含描述符）：{@code m_1_} / {@code f_2_} / {@code p_3_}。 */
    private static final Pattern SRG_NAME = Pattern.compile("^[mfp]_\\d+_");

    private final HostSrgMappings mappings;

    public SrgMemberProjection(HostSrgMappings mappings) {
        this.mappings = Objects.requireNonNull(mappings, "srgMemberProjection.mappings");
    }

    @Override
    public Outcome translate(String requestedInternalName) {
        return new Outcome.Translated(requestedInternalName);
    }

    /**
     * 只翻 SRG 形态的名字：其余形态返回空（「这一处我不翻」），调用方按原文核对，不许把它当失败。
     *
     * <p>是 SRG 形态但表里查不到时也返回空——那种情形调用方要能区分「不是 SRG 名」与「SRG 名没对照」，
     * 所以它自己用 {@link HostSrgMappings#looksSrg} 再判一次，并给 {@code MEMBER_PROJECTION_UNAVAILABLE}。
     */
    /**
     * 这个名字带着 SRG 前缀吗：{@code m_1_} 起头就够，<b>不要求整串都是 SRG 名</b>。
     *
     * <p>{@link HostSrgMappings#looksSrg} 要求整串匹配 {@code ^[mfp]_\d+_$}（它自己那侧的选择器就是那个形态），
     * 而注入侧还有两种带后缀的键：选择器的 {@code m_1_()V} 与合入侧的字段键 {@code f_2_I}。
     * 用整串判据判它们一律为「不是 SRG」，于是投影静默不生效——那正是「判据从上线起没生效过」的形态。
     */
    static boolean hasSrgPrefix(String memberText) {
        return memberText != null && SRG_NAME.matcher(memberText).find();
    }

    @Override
    public Optional<String> translateMember(
            String mixinClassInternal, String translatedClassInternal, String requestedMember) {
        if (!hasSrgPrefix(requestedMember)) {
            return Optional.empty();
        }
        Optional<String> exact = mappings.officialMember(translatedClassInternal, requestedMember);
        if (exact.isPresent()) {
            return exact;
        }
        // 描述符对不上时退回按名字查：tsrg 表里字段常只登记名字（没有描述符），
        // 而注入侧的选择器带着描述符。名字唯一时把描述符原样补回去——名字不替描述符做决定，
        // 描述符是调用方给的，这里只换名字。
        //
        // 两套键形态都要认：注入侧的选择器是 `name(desc)ret` / `name:desc`，而合入侧的字段键是
        // `name+desc`（没有冒号，例如 `f_2_I`）。按 SRG 名前缀切一刀、后缀原样接回去，两边都成立。
        Matcher srg = SRG_NAME.matcher(requestedMember);
        String name = srg.find() ? srg.group() : requestedMember;
        String suffix = requestedMember.substring(name.length());
        return mappings.officialMember(translatedClassInternal, name).map(projected -> projected + suffix);
    }
}
