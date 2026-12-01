package net.minecraftforge.client.event;

import com.google.common.base.Strings;
import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraftforge.eventbus.api.Event;

/**
 * upstream: Forge 47.4.28 {@code net.minecraftforge.client.event.ClientChatEvent}
 *
 * <p>客户端把一条聊天消息发往服务端之前。可取消——取消掉这条消息就不发。
 *
 * <p><b>原始消息不可改</b>：{@code originalMessage} 是构造时的快照，模组只能改 {@code message}；
 * 这与上游一致，也是「日志里记的原文」与「实际发出去的文」能分开的原因。
 *
 * <p><b>null 归一</b>：上游构造器与 {@code setMessage} 都过一遍 {@code Strings.nullToEmpty}，
 * 所以传 {@code null} 得到空串而不是 {@code null}。照抄——模组按「不会是 null」写分支，
 * 我们这里漏掉归一就会在模组里抛 NPE。
 *
 * <p><b>已实现</b>（成员名、描述符、构造器可见性逐条对齐上游 47.4.28）：
 * {@code ClientChatEvent}（{@code getMessage()}/{@code setMessage(String)}/{@code getOriginalMessage()}）。
 *
 * <p><b>未实现</b>：派发本身（派发点在宿主的聊天发送路径上）。上游 47.4.28 没有别的成员。
 */
@Cancelable
public class ClientChatEvent extends Event {

    private String message;

    private final String originalMessage;

    public ClientChatEvent(String message) {
        this.setMessage(message);
        this.originalMessage = Strings.nullToEmpty(message);
        this.message = this.originalMessage;
    }

    /** 不取消的话将要发给服务端的消息（模组可改）。 */
    public String getMessage() {
        return this.message;
    }

    public void setMessage(String message) {
        this.message = Strings.nullToEmpty(message);
    }

    /** 原本要发的那条消息，模组改不了。 */
    public String getOriginalMessage() {
        return this.originalMessage;
    }
}
