package net.minecraftforge.client.event;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.class_3302;
import net.minecraft.class_3304;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.fml.event.IModBusEvent;

/**
 * 注册客户端资源重载监听器（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.client.event.RegisterClientReloadListenersEvent}）。
 *
 * <p>上游形状：构造器 {@code (ReloadableResourceManager)} 与
 * {@code registerReloadListener(PreparableReloadListener)}。模组在客户端 setup 里把纹理图集、语言表一类的
 * 重载器交进来。类型用 intermediary 名（{@code class_3304} / {@code class_3302}）——模组字节码描述符里就是它们。
 *
 * <p><b>交进来的监听器收在本事件里</b>：上游是直接挂到 {@code ReloadableResourceManager} 上；
 * 我们还没有那条派发路径（事件本身还没进启动链），所以只收着，并在第一次收取时打一行
 * {@code reload-listeners collected=N}——收了不派发这件事必须看得见，不许静默。
 * 那条派发接上之后，这一处就是唯一的落点（不另写一份）。
 */
public class RegisterClientReloadListenersEvent extends Event implements IModBusEvent {

    private final List<class_3302> listeners = new ArrayList<>();
    private final class_3304 resourceManager;
    private boolean collectionReported;

    public RegisterClientReloadListenersEvent(class_3304 resourceManager) {
        this.resourceManager = Objects.requireNonNull(resourceManager, "resourceManager");
    }

    public void registerReloadListener(class_3302 listener) {
        listeners.add(Objects.requireNonNull(listener, "listener"));
        if (!collectionReported) {
            collectionReported = true;
            System.out.println("reload-listeners collected=" + listeners.size()
                    + " manager=" + resourceManager.getClass().getName()
                    + " reason=客户端重载派发还没接进启动路径，监听器先收在这里（不是丢弃）");
        }
    }
}
