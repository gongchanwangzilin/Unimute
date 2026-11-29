package dev.unimute.convert.classification;

import dev.unimute.convert.LoaderClaims;
import java.util.Optional;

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
 * <p><b>为什么 {@code family} 是 {@link Optional} 而不是可空引用</b>：{@code null} 与「字段忘了填」在字节上
 * 分不开，而这一格正好决定「这件制品算哪个格式」。一旦静默为 {@code null}，下游必然会走某个
 * {@code orElse(FABRIC)}——那就是「猜一个默认格式」换了个写法，而且更隐蔽。{@code Optional} 让每个消费点
 * 必须显式表态，编译器替人找全。
 *
 * <p><b>红线（消费点）</b>：任何消费点都<b>不许</b> {@code orElse(FABRIC)} / {@code orElse(FORGE)} /
 * {@code orElse(NEOFORGE)} 这类「猜一个默认格式」。缺席只能走「证据不足」那条明确路径——降级 + 一行台账，
 * 或 {@code --strict} 下拒绝。
 *
 * <p><b>只筛不造</b>：族证据只用来在制品<b>自己给出</b>的描述符里筛选，绝不因为「这个目录是 Forge」
 * 就给一份只有 {@code fabric.mod.json} 的制品判 Forge。筛完一条不剩 = 描述符与实例矛盾，记
 * {@code LAUNCHER_CONTRADICTS_ARTIFACT} 后回落字节证据。反例是真实存在的：journeymap 的 Forge 制品里带一份
 * {@code id=journeymap-wrongloader} 的 {@code fabric.mod.json}，那是作者写给「装错加载器的 Fabric 玩家」看的
 * 报错桩，被实例证据「洗」成 Forge 之后再错一次，比不判更糟。
 *
 * @param instancePath 实例路径（游戏目录或启动器 profile 指到的那个目录）；判不出时为空串
 * @param family       加载器家族；判不出时为空（枚举里没有「未知」这个值，用一个假的 {@code FABRIC}
 *                     表示「不知道」是自欺）
 * @param source       这条证据的来路
 */
public record InstanceEvidence(String instancePath, Optional<LoaderClaims.Format> family, Source source) {

    /** 证据的来路：四种，缺一种都会让「这是谁说的」变得说不清。枚举顺序就是权威度顺序。 */
    public enum Source {
        /** 用户在选择界面里答的：优先于前两级，且必须留痕。 */
        USER_CHOICE,
        /** 启动器 profile 直接指的：最硬的一级。 */
        LAUNCHER_PROFILE,
        /** 版本 json 的声明：次硬，profile 缺失时才用。 */
        VERSION_JSON,
        /** 判不出来：明写不知道，不猜。 */
        UNKNOWN;

        public String label() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    public InstanceEvidence {
        instancePath = instancePath == null ? "" : instancePath;
        if (family == null) {
            throw new IllegalArgumentException("InstanceEvidence.family 不得为 null：不知道就传 Optional.empty()");
        }
        if (source == null) {
            throw new IllegalArgumentException("InstanceEvidence.source 不得为空：来路不明等于没有证据");
        }
    }

    /**
     * 判不出来时的空证据：{@code instancePath} 空串、家族为空、来路 {@link Source#UNKNOWN}。
     *
     * <p>为什么不接收一个「占位家族」参数：那会让下游把「我们不知道」读成「是那个占位值」。
     * 缺席就用 {@link Optional#empty()} 表达，让它一路显式到消费点。
     */
    public static InstanceEvidence unknown() {
        return new InstanceEvidence("", Optional.empty(), Source.UNKNOWN);
    }

    /** 这条证据能不能用来筛描述符：必须有来路，而且来路必须真的带一个家族。 */
    public boolean present() {
        return source != Source.UNKNOWN && family.isPresent();
    }

    /** 用户点的答案：它的权威度高于任何启动器清单，也高于缓存。 */
    public boolean fromUser() {
        return source == Source.USER_CHOICE;
    }

    /** 判定依据行的前半截：来源 + 实例路径 + 结论。 */
    public String basis() {
        return "source=" + source.label() + " instance=" + (instancePath.isEmpty() ? "-" : instancePath)
                + " loader=" + family.map(LoaderClaims.Format::label).orElse("-");
    }

    /** 一条台账行：谁、哪一级、说的什么。 */
    public String line() {
        return "instance-evidence path=" + (instancePath.isEmpty() ? "?" : instancePath)
                + " family=" + family.map(LoaderClaims.Format::label).orElse("?")
                + " source=" + source;
    }
}
