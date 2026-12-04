package org.apache.logging.log4j.message;

import java.io.Serializable;

/**
 * 上游 log4j2 2.19.0 的 {@code org.apache.logging.log4j.message.Message}（interface）。
 *
 * <p>存在理由：{@code LogBuilder#log(Message)} 的签名要声明得出来。上游成员含
 * {@code getFormattedMessage()}/{@code getMessage()}/{@code getParameters()}/{@code getThrowable()} 等，
 * 这里只声明前最常被读的三条；其余未声明（模组调到即 {@code NoSuchMethodError}，响亮）。
 */
public interface Message extends Serializable {

    /** 已经格式化好的那一段（写出时用的就是它）。 */
    String getFormattedMessage();

    /** 未格式化的原始模板。 */
    String getMessage();

    /** 这条消息携带的异常（没有则 {@code null}——上游明确用 null 表示「没有」）。 */
    Throwable getThrowable();
}
