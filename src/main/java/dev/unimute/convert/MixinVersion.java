package dev.unimute.convert;

import java.util.Optional;
import java.util.OptionalInt;

/**
 * 本加载器实现的 Mixin 语义版本，以及 mixin 配置里两个「上游会因此跳过整个配置」的闸门。
 *
 * <p>Mixin 配置的 {@code minVersion} 是**制品的 Mixin 运行时下限**：上游自身版本低于它时，整个配置不应用
 * （{@code MixinConfig#onSelect} 一侧的版本判定）。{@code compatibilityLevel} 约束注入后字节码的目标级别。
 * 我们两个都不施加——于是「上游会跳过、我们会应用」这件事必须留痕，否则玩家看到的是我们在一个上游根本
 * 不会加载的配置上报错，而日志里只说模组坏了。
 *
 * <p>自报版本取 {@link #IMPLEMENTED}：它要与我们真正实现的语义对齐（配置键缺省 {@code required=false}、
 * {@code injectors.defaultRequire=0}、{@code priority} 缺省 1000），不是随手挑的数字。
 */
public final class MixinVersion {

    /** 我们对标的 Mixin 版本：0.8.x 的配置语义。 */
    public static final String IMPLEMENTED = "0.8.5";

    /** MC 1.20.1 的目标字节码级别：{@code compatibilityLevel} 高于它我们不施加任何约束。 */
    private static final int TARGET_COMPATIBILITY_LEVEL = 17;

    private MixinVersion() {}

    /**
     * {@code declared} 是否高于本实现。
     *
     * @return {@link Optional#empty()} 表示版本串解析不出来（缺段、非数字、空串之外的怪串）
     */
    public static Optional<Boolean> exceedsImplemented(String declared) {
        Optional<int[]> left = parse(declared);
        Optional<int[]> right = parse(IMPLEMENTED);
        if (left.isEmpty() || right.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(compare(left.get(), right.get()) > 0);
    }

    /**
     * {@code compatibilityLevel} 的级别数字（{@code JAVA_8} → 8）。
     *
     * @return {@link OptionalInt#empty()} 表示不是 {@code JAVA_<n>} 形态
     */
    public static OptionalInt compatibilityLevel(String declared) {
        String prefix = "JAVA_";
        if (!declared.startsWith(prefix)) {
            return OptionalInt.empty();
        }
        try {
            return OptionalInt.of(Integer.parseInt(declared.substring(prefix.length())));
        } catch (NumberFormatException notANumber) {
            return OptionalInt.empty();
        }
    }

    /** 该级别高于我们的目标级别：上游按它约束字节码，我们不施加。 */
    public static boolean aboveTargetLevel(int level) {
        return level > TARGET_COMPATIBILITY_LEVEL;
    }

    private static Optional<int[]> parse(String version) {
        String[] parts = version.trim().split("\\.");
        int[] numbers = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            String digits = parts[i].replaceAll("[^0-9].*$", "");
            if (digits.isEmpty()) {
                return Optional.empty();
            }
            numbers[i] = Integer.parseInt(digits);
        }
        return Optional.of(numbers);
    }

    private static int compare(int[] left, int[] right) {
        int length = Math.max(left.length, right.length);
        for (int i = 0; i < length; i++) {
            int a = i < left.length ? left[i] : 0;
            int b = i < right.length ? right[i] : 0;
            if (a != b) {
                return Integer.compare(a, b);
            }
        }
        return 0;
    }
}
