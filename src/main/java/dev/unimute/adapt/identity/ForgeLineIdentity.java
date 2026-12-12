package dev.unimute.adapt.identity;

import java.util.List;

/**
 * 1.20.1 的「Forge 线」身份作答与它唯一的观测行。
 *
 * <h2>我们答什么</h2>
 *
 * <p>{@link #isForge()} 答 {@code true}，{@link #isNeoForge()} 答 {@code false}。
 *
 * <h2>为什么 {@code isNeoForge()} 答 false，而不是「两位都 true」</h2>
 *
 * <p>因为 1.20.1 的 NeoForge（47.x）就是 Forge 47.x 的分叉：描述符、包名、依赖 id 全部沿用 Forge 那套
 * （`docs/real-mod-corpus.md` 有逐字段对照：GeckoLib 的 neoforge 与 forge 构建 `loaderVersion` 都是
 * {@code "[47,)"}、依赖里都写 {@code modId="forge"}）。{@code net.neoforged} 这个包与
 * {@code neoforge.mods.toml} 都是 1.20.2+ 才出现的东西——语料 45 件加候选件共 46 个制品逐类扫常量池，
 * 引用 {@code net/neoforged/} 的**类数为 0**。
 *
 * <p>所以：本加载器提供的是 Forge 线的 API 面，模组按 Forge 分支能跑。如果这里答 {@code true}，
 * 模组会走 {@code if (isNeoForge()) { … net.neoforged.* … }} 那一条分支，而那条分支上的类型我们一个都没实现——
 * 结果是 {@code NoClassDefFoundError} / {@code NoSuchMethodError}，且发生在运行期深处。**答 false 不是弃权，
 * 是唯一与我们所提供的 API 面相符的答案。**
 *
 * <p>将来若某件 1.20.1 制品**真的**引用了 {@code net/neoforged/**}（用
 * {@link dev.unimute.convert.NeoForgeIdentityReferences} 扫得出来），那它超出本行：按能力缺口记债，
 * 不靠改这个答案去掩盖。
 *
 * <h2>观测行</h2>
 *
 * <p>「分不清 Forge 还是 NeoForge」这件事本身不进缺口桶（我们答的答案对 Forge 线是正确的，缺的只是细分标签），
 * 但它必须留痕，而且要**可复算**：行里同时给两个数——推定 forge-line 的件数 N、其中引用了身份查询符号的件数 M，
 * 以及逐个制品名。M 按**引用**计，不区分是否可达（见 {@code NeoForgeIdentityReferences} 的说明）。
 */
public final class ForgeLineIdentity {

    /** 写进日志与台账的家族标签。 */
    public static final String FAMILY = "forge-line";

    private ForgeLineIdentity() {}

    /** 1.20.1 的 Forge 线制品：是 Forge 家族。 */
    public static boolean isForge() {
        return true;
    }

    /**
     * 1.20.1 的 Forge 线制品：**不答 NeoForge**。
     *
     * <p>理由见类注释：我们只提供 Forge 线 API 面，答 {@code true} 会把模组推进未实现的 {@code net.neoforged} 面。
     */
    public static boolean isNeoForge() {
        return false;
    }

    /**
     * 制品级观测行：两个数都要可复算，后接逐个制品名。
     *
     * @param forgeLineArtifacts 本次推定走 Forge 线的制品名（按调用方给的顺序原样列出）
     * @param identityReferrers  其中引用了身份查询符号的制品名（必须是 {@code forgeLineArtifacts} 的子集）
     */
    public static String observationLine(List<String> forgeLineArtifacts, List<String> identityReferrers) {
        for (String referrer : identityReferrers) {
            if (!forgeLineArtifacts.contains(referrer)) {
                throw new IllegalArgumentException(
                        "引用者必须是推定件的子集，否则两个数对不上: " + referrer + " 不在 " + forgeLineArtifacts);
            }
        }
        String names = forgeLineArtifacts.isEmpty() ? "（无）" : String.join(", ", forgeLineArtifacts);
        return "身份推定 family=" + FAMILY + "：推定 " + forgeLineArtifacts.size() + " 件走 Forge 线身份"
                + "（1.20.1 的 Forge 与 NeoForge 共用 mods.toml，制品里无 net/neoforged 判据）"
                + "，其中 " + identityReferrers.size() + " 件引用了身份查询符号"
                + "（按引用计，未区分是否可达）：" + names;
    }
}
