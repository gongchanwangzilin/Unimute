package net.minecraftforge.client.event;

import java.util.Objects;
import java.util.UUID;
import net.minecraft.class_2556$class_7602;
import net.minecraft.class_2561;
import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraftforge.eventbus.api.Event;

/**
 * 客户端收到聊天（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.client.event.ClientChatReceivedEvent}）。
 *
 * <p>语料里 {@code getMessage()} 9 次：模组读它做过滤/改写。{@code setMessage} 也实现了——
 * 上游它真的替换要显示的那一条，只读不改会让「隐藏某类聊天」的模组静默失效。
 *
 * <p><b>可取消</b>：上游这个事件可取消（取消就不显示这条聊天）。
 */
@Cancelable
public class ClientChatReceivedEvent extends Event {

    private final class_2556$class_7602 boundChatType;

    private class_2561 message;

    private final UUID sender;

    public ClientChatReceivedEvent(class_2556$class_7602 boundChatType, class_2561 message, UUID sender) {
        this.boundChatType = boundChatType;
        this.message = Objects.requireNonNull(message, "聊天内容");
        this.sender = sender;
    }

    public class_2561 getMessage() {
        return message;
    }

    /** 换掉要显示的这条聊天（上游允许压缩成一条简短提示）。 */
    public void setMessage(class_2561 value) {
        this.message = Objects.requireNonNull(value, "替换后的聊天内容");
    }

    /** 这条聊天的来源类型（聊天 / 系统消息 / 快捷栏提示）。 */
    public class_2556$class_7602 getBoundChatType() {
        return boundChatType;
    }

    /** 发送者；系统消息没有发送者。 */
    public UUID getSender() {
        return sender;
    }

    /** 上游的 {@code isSystem()}：没有发送者就是系统消息。 */
    public boolean isSystem() {
        return sender == null;
    }
}
