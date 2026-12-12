package net.minecraftforge.network;

/**
 * 本加载器的网络协议版本常量（对标 Forge 1.20.1-47.4.28 的
 * {@code net.minecraftforge.network.NetworkConstants}，公开常量与 {@code init()} 的返回值逐条取自
 * {@code javap -p -constants} 与 {@code javap -c}：{@code FML="FML"}、{@code FMLNETVERSION=3}、
 * {@code NETVERSION="FML3"}、{@code NOVERSION="NONE"}，{@code init()} 返回 {@code "FML3"}）。
 *
 * <p><b>它们回答的是「我们对外声称的协议版本」</b>。上游用它在握手时比对两端；我们没有握手层
 * （{@code NetworkRegistry} 的通道注册与 {@code NetworkHooks} 的握手段都按能力缺口处理），
 * 所以这组常量的唯一用途是让模组自己的<b>链接与比较</b>成立——比如 mod 写
 * {@code if (!NetworkConstants.NETVERSION.equals(x))}，它读到的就是我们这话。
 *
 * <p>为什么答 {@code FML3} 而不答 {@code "NONE"}：{@code NOVERSION} 是「对端没报版本」这一格的取值，
 * 拿它当自己的版本会让按版本分支的模组走「不支持协商」那一支。答 3 等于说「我们按 FML 协议第 3 版讲话」——
 * 这是我们对标的那一版 Forge（47.4.28）的取值，不是编的。
 */
public class NetworkConstants {

    /** 上游：协议标记名。 */
    public static final String FMLNETMARKER = "FML";

    /** 上游：协议版本号。 */
    public static final int FMLNETVERSION = 3;

    /** 上游：{@code FMLNETMARKER + FMLNETVERSION}。 */
    public static final String NETVERSION = "FML3";

    /** 上游：对端没报版本时的取值。 */
    public static final String NOVERSION = "NONE";

    /**
     * 上游 {@code init()}：初始化网络常量并返回协议版本串。
     *
     * <p>上游的 {@code <clinit>} 里还会建握手通道、注册表同步通道与 netty 属性键；那些都要真实的连接层，
     * 我们不做。这里返回的就是上游 {@code init()} 的那条 {@code ldc → areturn}（{@code "FML3"}）。
     */
    public static String init() {
        return NETVERSION;
    }
}
