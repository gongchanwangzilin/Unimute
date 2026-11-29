package dev.unimute.inject;

/**
 * {@code @At.shift} 的四个取值：注入点相对匹配到的指令往哪边挪。
 *
 * <p>为什么必须解释它而不是忽略：{@code shift = AFTER} 与不写 shift 差一条指令——忽略 shift 会把注入
 * 放在调用<b>之前</b>而不是之后，模组的行为随之改变，而日志里看起来一切正常。
 *
 * <p>{@code BY} 的步长取自 {@code @At.by}，{@code BEFORE}/{@code AFTER} 缺省步长 1；
 * {@code @At.by} 写在 {@code BEFORE}/{@code AFTER} 上时按该步长移动（与上游一致）。
 */
public enum AtShift {

    /** 匹配到的指令之前。 */
    BEFORE,
    /** 匹配到的指令之后。 */
    AFTER,
    /** 按 {@code by} 指定的条数移动：正数向后、负数向前。 */
    BY;

    /**
     * 位移条数：正值向后、负值向前。
     *
     * @param amount {@code @At.by} 的值；{@code BEFORE}/{@code AFTER} 未写时是 1
     */
    public int delta(int amount) {
        if (this == BY) {
            return amount;
        }
        return this == BEFORE ? -Math.abs(amount) : Math.abs(amount);
    }

    /** 按名字解析；不认识的名字返回空，由调用方带码拒绝（不猜最接近的那个）。 */
    public static java.util.Optional<AtShift> byName(String name) {
        for (AtShift shift : values()) {
            if (shift.name().equals(name)) {
                return java.util.Optional.of(shift);
            }
        }
        return java.util.Optional.empty();
    }
}
