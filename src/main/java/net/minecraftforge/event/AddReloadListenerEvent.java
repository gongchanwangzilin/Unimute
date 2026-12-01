package net.minecraftforge.event;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import net.minecraft.class_3302;
import net.minecraft.class_5350;
import net.minecraft.class_5455;
import net.minecraftforge.common.crafting.conditions.ICondition;
import net.minecraftforge.eventbus.api.Event;

/**
 * 每次资源重载时派发的事件（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.event.AddReloadListenerEvent}，上游源码
 * {@code MCForge-1.20.1/src/main/java/net/minecraftforge/event/AddReloadListenerEvent.java}）。
 *
 * <p><b>为什么由我们提供</b>：真实制品里有 8 个类注册这个事件的监听器（数据包/配方/语言文件的自定义重载器），
 * 类型不在，它们连链接都过不去。上游 FML/Forge 的 jar 不进运行期（唯一主导原则）。
 *
 * <p><b>与上游的两处差异，都不藏</b>：
 * <ol>
 *   <li>{@code addListener} 上游会把监听器包一层「加载状态无效就跳过」的壳。我们不包：
 *       那层壳的判据是 {@code ModLoader.isLoadingStateValid()}，而我们的答案恒为真（见该类说明），
 *       包一层等价于不包。等加载阶段机接上之后这里要恢复包装。</li>
 *   <li>{@link #getConditionContext()}：上游转发给 {@code ReloadableServerResources#getConditionContext()}
 *       ——那是 Forge 打进原版类的方法，我们改不了原版字节码。所以上下文由**派发方**在构造时给；
 *       没给的时候查标签会**抛**（写明这是我们的能力缺口），而不是给空表：
 *       空表会让标签条件全部判假、配方凭空消失，日志里什么都没有。</li>
 * </ol>
 */
public class AddReloadListenerEvent extends Event {

    /** 构造时没给上下文时用的那一个：查标签直接抛，说明缺口在哪儿。 */
    private static final ICondition.IContext CONTEXT_UNWIRED = new ICondition.IContext() {
        @Override
        public <T> java.util.Map<net.minecraft.class_2960, Collection<net.minecraft.class_6880<T>>> getAllTags(
                net.minecraft.class_5321<? extends net.minecraft.class_2378<T>> registry) {
            throw new UnsupportedOperationException(
                    "AddReloadListenerEvent 的标签上下文还没接（本宿主的能力缺口）："
                            + "上游把它挂在 ReloadableServerResources#getConditionContext() 上，"
                            + "那是 Forge 打进原版类的方法，我们改不了；派发方需要显式传入 ICondition.IContext。"
                            + "这里不返回空表——空表会让所有标签条件判假、配方静默消失。");
        }
    };

    private final List<class_3302> listeners = new ArrayList<>();
    private final class_5350 serverResources;
    private final class_5455 registryAccess;
    private final ICondition.IContext conditionContext;

    /** 上游签名：{@code (ReloadableServerResources, RegistryAccess)}。 */
    public AddReloadListenerEvent(class_5350 serverResources, class_5455 registryAccess) {
        this(serverResources, registryAccess, CONTEXT_UNWIRED);
    }

    /** 我们的派发方用这个：把这一轮重载真实的标签上下文一起传进来。 */
    public AddReloadListenerEvent(class_5350 serverResources, class_5455 registryAccess, ICondition.IContext conditionContext) {
        this.serverResources = serverResources;
        this.registryAccess = registryAccess;
        this.conditionContext = conditionContext == null ? CONTEXT_UNWIRED : conditionContext;
    }

    /** 加一个重载监听器（上游:47）。 */
    public void addListener(class_3302 listener) {
        listeners.add(listener);
    }

    /** 已登记的全部监听器（不可变副本：模组遍历时再登记不会抛并发修改）。 */
    public List<class_3302> getListeners() {
        return List.copyOf(listeners);
    }

    /** 正在重载的那份服务端资源。 */
    public class_5350 getServerResources() {
        return serverResources;
    }

    /** 这一轮重载的条件上下文（见类说明第 2 条差异）。 */
    public ICondition.IContext getConditionContext() {
        return conditionContext;
    }

    /** 已加载并冻结的注册表视图。 */
    public class_5455 getRegistryAccess() {
        return registryAccess;
    }
}
