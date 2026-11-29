package dev.unimute.convert.classification;

/**
 * 加载器家族：分类来源对外只讲这三种，{@code LoaderClaims.Format} 的映射由它自己做。
 *
 * <p>为什么分成两层而不是直接复用 {@code Format}：{@code Format} 是「按哪种格式装载」，
 * 家族是「这个实例/这个制品属于哪个生态」。两件事在 1.20.1 上并不同构——
 * 1.20.1 的 NeoForge 是 Forge 的分叉（{@code net.neoforged:forge:1.20.1-47.1.x}，仍用 {@code forgeclient}
 * 启动目标），所以一个只带 {@code META-INF/mods.toml} 的 Forge 模组放进 NeoForge 实例是完全正常的形态：
 * 实例证据回答的是家族，制品用哪一套描述符仍然由制品自己回答。
 */
public enum LoaderFamily {
    FABRIC,
    FORGE,
    NEOFORGE;

    /** 写进判定行的小写标签。 */
    public String label() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }

    /** Forge 与 NeoForge 共用 Forge 家族的描述符（{@code mods.toml} 那一套）。 */
    public boolean isForgeFamily() {
        return this == FORGE || this == NEOFORGE;
    }
}
