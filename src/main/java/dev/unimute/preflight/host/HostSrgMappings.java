package dev.unimute.preflight.host;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * SRG 成员名 → 宿主（mojmap）成员名的翻译。
 *
 * <p>为什么需要它：Forge 侧的 refmap 把选择器重映射成 <b>SRG</b> 名（{@code m_267606_}），Fabric 侧的 refmap
 * 重映射成 intermediary（{@code method_1234}）。宿主索引是 mojmap。只接 intermediary 的话，
 * Forge 制品的注入目标会整片落在我们没有的命名空间里，解析率恒为 0——那不是模组的问题。
 *
 * <p>数据来源：MCP 的 {@code srg_to_official_<版本>.tsrg}（{@code tsrg2}，左列 SRG、右列官方）。
 * 1.20.1 上两列的<b>类名相同</b>，只有成员名不同，描述符已经是官方命名空间——所以这是一张
 * 成员名表，不是一次完整的命名空间投影，别把它当成后者用。
 */
public final class HostSrgMappings {

    /** SRG 的成员名形态：方法 {@code m_}、字段 {@code f_}、参数 {@code p_}。 */
    private static final Pattern SRG_MEMBER = Pattern.compile("^[mfp]_\\d+_$");

    private final HostNameMappings srg;

    private HostSrgMappings(HostNameMappings srg) {
        this.srg = srg;
    }

    /** 读 {@code tsrg2} 表（左 SRG、右官方）。 */
    public static HostSrgMappings fromTsrg(Path tsrg) throws IOException {
        return new HostSrgMappings(HostNameMappings.fromTsrg("srg", tsrg));
    }

    /** 这张表覆盖多少个类（拿去写报告，不用于判定）。 */
    public int classCount() {
        return srg.classCount();
    }

    /** 这个名字是不是 SRG 形态——只看形态，不看这张表里有没有它。 */
    public static boolean looksSrg(String memberText) {
        return SRG_MEMBER.matcher(nameOf(memberText)).matches();
    }

    /**
     * SRG 成员文本 → 宿主命名空间的成员文本。
     *
     * <p>带描述符就按描述符查（同一个 SRG 名在不同类上可能对应不同官方名），不带描述符只在
     * 该 SRG 名于这类里唯一时翻译——否则交回空，让调用方拿描述符再说。**名字不替描述符做决定。**
     *
     * @return 空表示「翻译不了」：要么不是 SRG 名，要么这张表里没有它
     */
    public List<String> officialCandidates(String className, String memberText) {
        String name = nameOf(memberText);
        if (!SRG_MEMBER.matcher(name).matches()) {
            return List.of();
        }
        String owner = className.replace('/', '.').replace('.', '/');
        int paren = memberText.indexOf('(');
        if (paren > 0) {
            String descriptor = memberText.substring(paren);
            return srg.mappedMember(owner, name, descriptor, HostNameMappings.MemberKind.METHOD)
                    .map(official -> List.of(official + descriptor))
                    .orElse(List.of());
        }
        int colon = memberText.indexOf(':');
        if (colon > 0) {
            String descriptor = memberText.substring(colon + 1);
            return srg.mappedMember(owner, name, descriptor, HostNameMappings.MemberKind.FIELD)
                    .map(official -> List.of(official + ":" + descriptor))
                    .orElse(List.of());
        }
        List<String> methods = srg.mappedMembersByName(owner, name, HostNameMappings.MemberKind.METHOD);
        return methods.isEmpty()
                ? srg.mappedMembersByName(owner, name, HostNameMappings.MemberKind.FIELD)
                : methods;
    }

    public Optional<String> officialMember(String className, String memberText) {
        String name = nameOf(memberText);
        if (!SRG_MEMBER.matcher(name).matches()) {
            return Optional.empty();
        }
        String owner = className.replace('/', '.').replace('.', '/');
        int paren = memberText.indexOf('(');
        if (paren > 0) {
            String descriptor = memberText.substring(paren);
            return srg.mappedMember(owner, name, descriptor, HostNameMappings.MemberKind.METHOD)
                    .map(official -> official + descriptor);
        }
        int colon = memberText.indexOf(':');
        if (colon > 0) {
            String descriptor = memberText.substring(colon + 1);
            return srg.mappedMember(owner, name, descriptor, HostNameMappings.MemberKind.FIELD)
                    .map(official -> official + ":" + descriptor);
        }
        Optional<String> method = srg.mappedMemberByName(owner, name, HostNameMappings.MemberKind.METHOD);
        return method.isPresent()
                ? method
                : srg.mappedMemberByName(owner, name, HostNameMappings.MemberKind.FIELD);
    }

    private static String nameOf(String memberText) {
        int stop = memberText.length();
        int paren = memberText.indexOf('(');
        if (paren > 0) {
            stop = paren;
        }
        int colon = memberText.indexOf(':');
        if (colon > 0 && colon < stop) {
            stop = colon;
        }
        return memberText.substring(0, stop).trim();
    }
}
