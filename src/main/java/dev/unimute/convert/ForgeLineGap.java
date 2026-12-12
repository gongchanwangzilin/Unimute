package dev.unimute.convert;

import java.util.Optional;

/**
 * 「1.20.1 Forge 线身份分不清」这条债务的唯一产出点。
 *
 * <p><b>什么时候产出</b>：制品按 Forge 线装载（{@link LoaderClaims.Chosen#forgeLine()}），且它的类里**真的**
 * 引用了 {@code net/neoforged/**}（含 {@code Class.forName("net.neoforged.…")} 这类反射字符串）。
 * 两个条件缺一不产出：只满足前者的是普通 Forge 制品（语料 23 件里 21 件如此），给它们记债等于用报表
 * 惩罚一个**正确**的判定；只满足后者在 1.20.1 上不会发生（{@code net.neoforged} 是 1.20.2+ 的包）。
 *
 * <p><b>为什么记债</b>：命中的模组会按「NeoForge 在不在」分支，而我们对 1.20.1 的 Forge 线答
 * {@code isNeoForge()=false}（唯一与我们所提供 API 面相符的答案）。它走不到自己那条 NeoForge 分支，
 * 这个代价是我们的，不是模组的。
 *
 * <p><b>按引用计</b>：常量池里有符号不等于运行期会走到那行代码。行里写「按引用计」，不许说成「确实会问」。
 */
public final class ForgeLineGap {

    private ForgeLineGap() {}

    /**
     * 这一件要不要记缺口；要就给出证据行（调用方把它放进缺口台账那条通道）。
     *
     * @param chosen 判定结果（只读它的 {@code forgeLine()}，不改判定）
     * @param scan   该制品的身份引用扫描
     * @param origin 制品标识，写进证据行第一段
     */
    public static Optional<String> lineFor(
            LoaderClaims.Chosen chosen, NeoForgeIdentityReferences.Scan scan, String origin) {
        if (!chosen.forgeLine() || scan.classCount() == 0) {
            return Optional.empty();
        }
        return Optional.of(dev.unimute.failure.CapabilityGapCodes.Code.LOADER_FAMILY_AMBIGUOUS.code()
                + " " + origin
                + " reason=1.20.1 的 Forge 与 NeoForge 共用 mods.toml、无字节判据；本件引用了 net/neoforged"
                + "（按引用计，未区分是否可达）"
                + " classes=" + scan.classCount()
                + " symbols=" + String.join(",", scan.symbols())
                + "；我们答 isForge()=true / isNeoForge()=false");
    }
}
