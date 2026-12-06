package net.fabricmc.fabric.api.transfer.v1.storage;

/**
 * 上游 {@code fabric-transfer-api-v1}（Minecraft 1.20.1 的 {@code fabric-api 0.92.2} 里嵌套的
 * {@code fabric-transfer-api-v1-0.92.2.jar}）的 {@code StoragePreconditions}：三个判据，
 * 不满足就抛 {@link IllegalArgumentException}，**消息文本与上游逐字一致**。
 *
 * <p><b>依据</b>：该 jar 的 {@code javap -p -s} 与 {@code javap -p -c}——三个静态方法、
 * 一个私有构造器；消息常量 {@code "Transfer variant may not be blank."} 与
 * {@code "Amount may not be negative, but it is: " + amount}。
 *
 * <p>实现情况：三个判据全部实现；未实现成员：无。
 */
public final class StoragePreconditions {

    /** 变体不许是 blank（空槽）——空槽没有「资源」可谈，传进来就是调用方的错。 */
    public static void notBlank(TransferVariant<?> variant) {
        if (variant.isBlank()) {
            throw new IllegalArgumentException("Transfer variant may not be blank.");
        }
    }

    /** 数量不许为负（{@code >= 0}）。 */
    public static void notNegative(long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("Amount may not be negative, but it is: " + amount);
        }
    }

    /** 两条一起判：先判变体再判数量（顺序同上游，两个都不满足时报变体那条）。 */
    public static void notBlankNotNegative(TransferVariant<?> variant, long amount) {
        notBlank(variant);
        notNegative(amount);
    }

    private StoragePreconditions() {
    }
}
