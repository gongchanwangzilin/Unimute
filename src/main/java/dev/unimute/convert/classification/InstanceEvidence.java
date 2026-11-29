package dev.unimute.convert.classification;

import dev.unimute.convert.LoaderClaims;

/**
 * 一条「这个制品来自哪个加载器实例」的证据。
 *
 * <p>三级证据里的第一级：实例。制品自己的描述符说得再好，也只有当它与这台机器上真实装着的加载器
 * 对得上时才算数——同一份 {@code mods.toml} 在 Forge 实例与 NeoForge 实例里含义不同。所以证据要
 * **指名到实例路径**，不能只说「看起来像 Forge」。
 *
 * <p>为什么把 {@link Source} 一起带着：同一个结论可以有四种来路（启动器 profile、版本 json、
 * 用户选择、判不出），它们的可信度与后续处置不同——用户选择的优先级最高且必须留痕；判不出时必须
 * 明写 {@link Source#UNKNOWN}，不许在某一层悄悄按默认值推断。谁读这条证据都能立刻知道它有多硬。
 *
 * @param instancePath 实例路径（游戏目录或启动器 profile 指到的那个目录）；判不出时为空串
 * @param family       加载器家族；判不出时使用调用方给的占位（不做语义推断）
 * @param source       这条证据的来路
 */
public record InstanceEvidence(String instancePath, LoaderClaims.Format family, Source source) {

    /** 证据的来路：四种，缺一种都会让「这是谁说的」变得说不清。 */
    public enum Source {
        /** 启动器 profile 直接指的：最硬的一级。 */
        LAUNCHER_PROFILE,
        /** 版本 json 的声明：次硬，profile 缺失时才用。 */
        VERSION_JSON,
        /** 用户在选择界面里答的：优先于前两级，且必须留痕。 */
        USER_CHOICE,
        /** 判不出来：明写不知道，不猜。 */
        UNKNOWN
    }

    public InstanceEvidence {
        instancePath = instancePath == null ? "" : instancePath;
        if (source == null) {
            throw new IllegalArgumentException("InstanceEvidence.source 不得为空：来路不明等于没有证据");
        }
    }

    /**
     * 判不出来时的空证据：{@code instancePath} 空串、家族取调用方手里那个候选、来路 {@link Source#UNKNOWN}。
     *
     * <p>为什么不给一个「默认 Forge」之类的占位：那会让下游把「我们不知道」读成「是 Forge」。
     *
     * @param family 调用方当前认定的家族；不确定时可以传候选里的第一个，但来路仍是 {@code UNKNOWN}
     */
    public static InstanceEvidence unknown(LoaderClaims.Format family) {
        return new InstanceEvidence("", family, Source.UNKNOWN);
    }

    /** 一条台账行：谁、哪一级、说的什么。 */
    public String line() {
        return "instance-evidence path=" + (instancePath.isEmpty() ? "?" : instancePath)
                + " family=" + family.label() + " source=" + source;
    }
}
