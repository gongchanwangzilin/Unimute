package org.spongepowered.asm.mixin;

/**
 * 机械移植自 Mixin 0.8.5 的 {@code org.spongepowered.asm.mixin.MixinEnvironment} 中**模组会问的那一面**
 * （语料 32 个制品、214 处引用）。
 *
 * <p>模组问它的目的只有一个：确认「我现在跑在哪个侧、哪一版、什么兼容级」。这三件事我们的宿主答得出，
 * 所以它们是**真实现**：
 * <ul>
 *   <li>{@code getSide()} → {@link Side#CLIENT}：1.20.1 客户端宿主；</li>
 *   <li>{@code getVersion()} → {@code "0.8.5"}：我们对标的 Mixin 版本（本目录所有垫片的语义来源）；</li>
 *   <li>{@code getCompatibilityLevel()} → {@link CompatibilityLevel#JAVA_17}：1.20.1 运行在 Java 17+。</li>
 * </ul>
 *
 * <p><b>为什么 {@code getActiveTransformer()} 返回 {@code null}</b>：上游这一项返回「当前注册的
 * {@code IMixinTransformer}」，没有注册时就是 {@code null}。我们的注入引擎（{@code dev.unimute.inject/**}）
 * **不是**上游的 transformer 实现，也没有注册进这套环境，所以这里是 null——返回值与上游的「没注册」这一态
 * 完全一致，而不是编一个假对象。模组若用它判「mixin 是否在跑」，会得到与上游「环境已就绪但未注册 transformer」
 * 相同的答案。
 *
 * <p><b>未声明</b>：{@code registerConfiguration}、{@code getPhase}、{@code addTransformerExclusion}、
 * {@code setSide}、{@code getOption} 等——它们要 mixin 自己的配置阶段机与服务发现，我们不复刻。
 */
public final class MixinEnvironment {

    private static final MixinEnvironment DEFAULT = new MixinEnvironment();

    private MixinEnvironment() {
    }

    /** 上游: 当前环境（我们只有一个宿主环境）。 */
    public static MixinEnvironment getCurrentEnvironment() {
        return DEFAULT;
    }

    /** 上游: 默认环境（与 {@link #getCurrentEnvironment()} 同一个）。 */
    public static MixinEnvironment getDefaultEnvironment() {
        return DEFAULT;
    }

    /** 上游: 已注册的 mixin transformer；没有注册时为 {@code null}（我们这一态，见类注释）。 */
    public static Object getActiveTransformer() {
        return null;
    }

    /** 上游: mixin 版本（我们答对标的 0.8.5）。 */
    public String getVersion() {
        return "0.8.5";
    }

    /** 上游: 兼容级（1.20.1 是 Java 17 起）。 */
    public CompatibilityLevel getCompatibilityLevel() {
        return CompatibilityLevel.JAVA_17;
    }

    /** 上游: 当前侧。1.20.1 的宿主是客户端侧。 */
    public Side getSide() {
        return Side.CLIENT;
    }

    /** 上游: 跑一遍环境自检。我们这套环境没有需要自检的注册表，所以这是**真的空操作**而不是未实现。 */
    public void audit() {
        // 上游此处校验 transformer 注册与配置阶段一致性；我们没有这套注册表，无项可查。
    }

    @Override
    public String toString() {
        return "MixinEnvironment{sidename=" + getSide() + ", version=" + getVersion() + "}";
    }

    /** 上游 {@code MixinEnvironment.CompatibilityLevel}：兼容级，序号即「谁比谁新」。 */
    public enum CompatibilityLevel {

        JAVA_6(6),

        JAVA_7(7),

        JAVA_8(8),

        JAVA_9(9),

        JAVA_10(10),

        JAVA_11(11),

        JAVA_12(12),

        JAVA_13(13),

        JAVA_14(14),

        JAVA_15(15),

        JAVA_16(16),

        JAVA_17(17),

        JAVA_18(18),

        JAVA_19(19),

        JAVA_20(20),

        JAVA_21(21);

        private final int major;

        CompatibilityLevel(int major) {
            this.major = major;
        }

        /** 上游: 这个兼容级对应的 Java 主版本。 */
        public int getMajor() {
            return this.major;
        }

        /** 上游: 本兼容级是否不低于 {@code other}。 */
        public boolean isAtLeast(CompatibilityLevel other) {
            return other == null || other.major <= this.major;
        }

        /** 上游: 本兼容级是否低于 {@code other}。 */
        public boolean isLessThan(CompatibilityLevel other) {
            return other != null && this.major < other.major;
        }
    }

    /** 上游 {@code MixinEnvironment.Side}：客户端/服务端。 */
    public enum Side {

        UNKNOWN,

        CLIENT,

        SERVER;

        /** 上游: 这个侧是不是服务端。 */
        public boolean isServer() {
            return this == SERVER;
        }

        /** 上游: 这个侧是不是客户端。 */
        public boolean isClient() {
            return this == CLIENT;
        }
    }
}
