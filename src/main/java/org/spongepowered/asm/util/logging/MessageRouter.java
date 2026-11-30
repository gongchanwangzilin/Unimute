package org.spongepowered.asm.util.logging;

import javax.annotation.processing.Messager;
import javax.tools.Diagnostic;

/**
 * 机械移植自 Mixin 0.8.5 的 {@code org.spongepowered.asm.util.logging.MessageRouter} 的
 * {@code setMessager} 一档（语料 32 个制品：注解处理器把消息路由到编译器的 {@link Messager}）。
 *
 * <p><b>已实现</b>：{@code setMessager}、{@code info}/{@code warn}/{@code error}——
 * 有 {@link Messager} 就转给它，没有就落到 {@code System.err}（上游同样有「没有 messager 时退回控制台」这一档）。
 * <b>未声明</b>：{@code setTarget}、{@code getInstance} 等要 mixin 自己的 {@code IMixinService} 日志通道。
 */
public final class MessageRouter {

    private static Messager messager;

    private MessageRouter() {
    }

    /** 上游: 注入注解处理器的 Messager（{@code null} 表示退回控制台）。 */
    public static void setMessager(Messager messageRouter) {
        messager = messageRouter;
    }

    /** 上游: 一条信息。 */
    public static void info(String format, Object... args) {
        route(Diagnostic.Kind.NOTE, format, args);
    }

    /** 上游: 一条警告。 */
    public static void warn(String format, Object... args) {
        route(Diagnostic.Kind.WARNING, format, args);
    }

    /** 上游: 一条错误。 */
    public static void error(String format, Object... args) {
        route(Diagnostic.Kind.ERROR, format, args);
    }

    private static void route(Diagnostic.Kind kind, String format, Object... args) {
        String message = args == null || args.length == 0 ? format : String.format(format, args);
        Messager current = messager;
        if (current == null) {
            System.err.println("[" + kind + "] " + message);
            return;
        }
        current.printMessage(kind, message);
    }
}
