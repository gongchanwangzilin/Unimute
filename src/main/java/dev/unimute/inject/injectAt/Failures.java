package dev.unimute.inject.injectAt;

/**
 * 把异常翻成写进拒绝理由的一行人话。
 *
 * <p>为什么要这一层：{@code getMessage()} 可以为 {@code null}（{@code ArrayIndexOutOfBoundsException}、
 * {@code NullPointerException} 的空构造、部分 {@code IllegalStateException} 都是这样），直接拼进理由就会把
 * 字面量 {@code null} 写进四段式告知的「理由」——那一格是读的人最依赖的，写 null 等于告诉他「我们也不知道
 * 为什么」。所以消息为空时用异常类型的全名顶上，至少说明是哪一类失败。
 */
final class Failures {

    private Failures() {}

    static String describe(Throwable failure) {
        String type = failure.getClass().getName();
        String message = failure.getMessage();
        return message == null || message.isBlank() ? type : type + ": " + message;
    }

    /** 只要人话不要类型名的那几处：消息为空时退回类型名，绝不写 {@code null}。 */
    static String messageOf(Throwable failure) {
        String message = failure.getMessage();
        return message == null || message.isBlank() ? failure.getClass().getName() : message;
    }
}
