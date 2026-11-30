package dev.unimute.preflight.host;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * SRG 成员名 → 官方（mojmap）成员名的翻译。本类是全仓<b>唯一</b>的 SRG 权威，别再建第二份。
 *
 * <p>为什么需要它：Forge 侧的 refmap 把选择器重映射成 <b>SRG</b> 名（{@code m_267606_}），Fabric 侧的 refmap
 * 重映射成 intermediary（{@code method_1234}），而宿主索引按名字+描述符定位成员。只接 intermediary 的话，
 * Forge 制品的注入目标会整片落在我们没有的命名空间里，解析率恒为 0——那不是模组的问题。
 *
 * <h2>这是「第三种拼写」，不是一次投影</h2>
 *
 * <p>SRG 名与官方名是同一条成员条目的两种拼写。解析一个 SRG 选择器就是在这个条目上换一个名字查一次表，
 * <b>不存在 SRG → mojmap → intermediary 这样的两步投影链</b>，也不该有人再实现一条：两步链每多一步就多一个
 * 「中间那步查不到算谁的问题」的判断点，而这里一步就能定位到条目本身。
 *
 * <h2>数据来源与规模（1.20.1 实测，逐个数字可重算）</h2>
 *
 * <p>来源：MCP 的 {@code srg_to_official_1.20.1.tsrg}，出自 {@code mcp_config} 的
 * {@code 1.20.1-20230612.114412}（磁盘路径
 * {@code forge_gradle/minecraft_user_repo/de/oceanlabs/mcp/mcp_config/1.20.1-20230612.114412/srg_to_official_1.20.1.tsrg}）。
 * 首行是 {@code tsrg2 left right}，此后每个类一行 {@code <内部名> <内部名>}，成员行缩进一层。
 *
 * <table>
 *   <caption>实测规模（逐行解析该文件）</caption>
 *   <tr><th>项</th><th>数量</th></tr>
 *   <tr><td>类</td><td>7436（左右两列<b>逐行相同</b>，7436/7436 无一处类名不同）</td></tr>
 *   <tr><td>成员</td><td>96612 = 方法 63477 + 字段 33135</td></tr>
 * </table>
 *
 * <p>成员行的列序是 <b>SRG 名、描述符、官方名</b>（字段行只有 SRG 名与官方名，没有描述符），描述符本身已经是
 * 官方命名空间（例如 {@code \tm_166118_ (Lcom/mojang/blaze3d/pipeline/RenderPipeline;F)V process}）。
 * 所以这确实是一张<b>成员名表</b>：类名不用投影、描述符不用重写，别把它当成完整的命名空间投影用。
 */
public final class HostSrgMappings {

    /** SRG 的成员名形态：方法 {@code m_}、字段 {@code f_}、参数 {@code p_}。 */
    private static final Pattern SRG_MEMBER = Pattern.compile("^[mfp]_\\d+_$");

    private final HostNameMappings srg;
    private final Optional<HostNameMappings> official;

    private HostSrgMappings(HostNameMappings srg, Optional<HostNameMappings> official) {
        this.srg = srg;
        this.official = official;
    }

    /** 读 {@code tsrg2} 表（左 SRG、右官方）。 */
    public static HostSrgMappings fromTsrg(Path tsrg) throws IOException {
        return new HostSrgMappings(HostNameMappings.fromTsrg("srg", tsrg), Optional.empty());
    }

    /**
     * 带官方名的一版：tsrg（obf→srg）再加 proguard（obf→mojmap），两跳走完才答得出
     * 「这个 SRG 成员在官方命名里叫什么」。
     *
     * <p>为什么光有 tsrg 不够：它的头部是 {@code tsrg2 obf srg id}，**里面没有 mojmap 命名空间**，
     * 类名是 {@code net/minecraft/src/C_252363_} 这种 SRG 类名。拿 mojmap owner + SRG 成员去查必然空——
     * Forge 全族 {@code @Shadow} 写 SRG 名、宿主索引是 mojmap 名，报「成员不存在」就是这么来的。
     *
     * <p>两跳：{@code mojmap owner →(proguard 反向)→ obf owner}，{@code SRG 成员 →(tsrg 反向)→ obf 成员}，
     * 再 {@code obf →(proguard 正向)→ mojmap 成员}。不新增产物，也不引入「哪张表最新」的问题。
     *
     * <p><b>带描述符时绝不退化成按名字命中</b>：描述符翻不回来就是「我方未证」，交回空让调用方拒绝。
     * 按名字命中会把注入挪到同名的另一个重载上——落点还在、{@code APPLIED} 还涨，实际打在没人走的方法里。
     */
    public static HostSrgMappings withOfficialNames(Path tsrg, Path clientMappings) throws IOException {
        return new HostSrgMappings(
                HostNameMappings.fromTsrg("srg", tsrg),
                Optional.of(HostNameMappings.fromProguardText("mojmap", clientMappings)));
    }

    /** 两跳解析：mojmap owner + SRG 成员 → mojmap 成员。没有官方表时返回空（不是「不存在」）。 */
    private Optional<String> twoHopOfficial(String className, String memberText) {
        // 「没有官方表」不是一个需要守卫的异常态，而是这一跳本来就不存在：用 map 链把它表达成
        // Optional 的短接，于是「没有表」与「有表但查不到」都落在同一个空值上，分支不再需要 null 判。
        return official.flatMap(proguard -> twoHopOfficial(proguard, className, memberText));
    }

    private Optional<String> twoHopOfficial(HostNameMappings proguard, String className, String memberText) {
        String mojmapOwner = className.replace('/', '.').replace('.', '/');
        String obfOwner = proguard.sourceClassNameOrSame(mojmapOwner);
        String name = nameOf(memberText);
        int paren = memberText.indexOf('(');
        if (paren > 0) {
            String descriptor = memberText.substring(paren);
            String obfDescriptor = proguard.unmapDescriptor(descriptor);
            Optional<String> obfName = srg.sourceMemberName(
                    obfOwner, name, obfDescriptor, HostNameMappings.MemberKind.METHOD);
            return obfName.flatMap(obf -> proguard.mappedMember(
                            obfOwner, obf, obfDescriptor, HostNameMappings.MemberKind.METHOD)
                    .map(officialName -> officialName + descriptor));
        }
        int colon = memberText.indexOf(':');
        if (colon > 0) {
            String descriptor = memberText.substring(colon + 1);
            String obfDescriptor = proguard.unmapDescriptor(descriptor);
            Optional<String> obfName = srg.sourceMemberName(
                    obfOwner, name, obfDescriptor, HostNameMappings.MemberKind.FIELD);
            return obfName.flatMap(obf -> proguard.mappedMember(
                            obfOwner, obf, obfDescriptor, HostNameMappings.MemberKind.FIELD)
                    .map(officialName -> officialName + ":" + descriptor));
        }
        // 没有描述符：名字反向也必须唯一，否则不猜（重载无法区分）。
        java.util.Set<String> obfMethods =
                srg.sourceMemberNames(obfOwner, name, HostNameMappings.MemberKind.METHOD);
        if (obfMethods.size() == 1) {
            return proguard.mappedMemberByName(obfOwner, obfMethods.iterator().next(), HostNameMappings.MemberKind.METHOD);
        }
        java.util.Set<String> obfFields =
                srg.sourceMemberNames(obfOwner, name, HostNameMappings.MemberKind.FIELD);
        if (obfMethods.isEmpty() && obfFields.size() == 1) {
            return proguard.mappedMemberByName(obfOwner, obfFields.iterator().next(), HostNameMappings.MemberKind.FIELD);
        }
        return Optional.empty();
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
        if (official.isPresent()) {
            // 有官方表就走两跳；两跳答不出来就是「我方未证」，**不许**回落到下面按名字查的那几条路，
            // 那会把带描述符的选择器静默改成按名字命中（重载错位）。
            return twoHopOfficial(className, memberText).map(List::of).orElse(List.of());
        }
        String name = nameOf(memberText);
        if (!SRG_MEMBER.matcher(name).matches()) {
            return List.of();
        }
        String owner = className.replace('/', '.').replace('.', '/');
        int paren = memberText.indexOf('(');
        if (paren > 0) {
            String descriptor = memberText.substring(paren);
            Optional<String> local =
                    srg.mappedMember(owner, name, descriptor, HostNameMappings.MemberKind.METHOD);
            Optional<String> official = local.isPresent()
                    ? local
                    : srg.mappedMemberGlobally(name, descriptor, HostNameMappings.MemberKind.METHOD);
            return official.map(text -> List.of(text + descriptor)).orElse(List.of());
        }
        int colon = memberText.indexOf(':');
        if (colon > 0) {
            String descriptor = memberText.substring(colon + 1);
            Optional<String> local =
                    srg.mappedMember(owner, name, descriptor, HostNameMappings.MemberKind.FIELD);
            Optional<String> official = local.isPresent()
                    ? local
                    : srg.mappedMemberGlobally(name, descriptor, HostNameMappings.MemberKind.FIELD);
            return official.map(text -> List.of(text + ":" + descriptor)).orElse(List.of());
        }
        List<String> methods = srg.mappedMembersByName(owner, name, HostNameMappings.MemberKind.METHOD);
        List<String> local = methods.isEmpty()
                ? srg.mappedMembersByName(owner, name, HostNameMappings.MemberKind.FIELD)
                : methods;
        if (!local.isEmpty()) {
            return local;
        }
        // 继承来的成员在 SRG 表里挂在**声明者**名下，选择器给的是子类：按名字全表再查一次。
        // 全表同名对应多个官方名时不猜，交由调用方按歧义拒绝。
        List<String> globalMethods = srg.mappedMembersGlobally(name, HostNameMappings.MemberKind.METHOD);
        if (!globalMethods.isEmpty()) {
            return globalMethods;
        }
        return srg.mappedMembersGlobally(name, HostNameMappings.MemberKind.FIELD);
    }

    public Optional<String> officialMember(String className, String memberText) {
        if (official.isPresent()) {
            return twoHopOfficial(className, memberText);
        }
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
