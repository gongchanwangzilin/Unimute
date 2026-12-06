package net.fabricmc.fabric.api.resource;

import java.util.Collection;
import java.util.Collections;
import net.minecraft.class_2960;
import net.minecraft.class_3302;

/**
 * 上游 {@code fabric-resource-loader-v0 0.92.2}（Minecraft 1.20.1）的 {@code IdentifiableResourceReloadListener}。
 *
 * <h2>对齐情况</h2>
 *
 * <p>成员逐字取自 {@code javap -p -s}：一个抽象方法 {@code getFabricId() -> class_2960}、
 * 一个默认方法 {@code getFabricDependencies() -> Collection<class_2960>}，父接口是原版的
 * {@code class_3302}（{@code ResourceReloadListener}，只有一个 {@code method_25931} 与一个默认
 * {@code method_22322}）。上游没有常量、没有嵌套类型。
 *
 * <h2>行为</h2>
 *
 * <p>这个接口只做一件事：给原版的重新加载监听器加一个**可排序的身份**。原版按注册顺序跑监听器，
 * Fabric 用它把「谁必须在谁之后」变成数据。默认无依赖——返回空集合，而不是 {@code null}：
 * 上游字节码里是 {@code Collections.emptyList()}，返回 {@code null} 会让依赖排序的调用方自己炸。
 *
 * <h2>与上游的差异</h2>
 *
 * <ul>
 *   <li>无。默认实现的返回值是同一个只读空列表。</li>
 *   <li>注意这条<b>不是</b>差异但值得写明：依赖排序尚未在我们的宿主里执行（见
 *       <a href="#dispatch">派发点</a>）——模组声明的顺序被接受并登记，但重新加载真正发生时，
 *       顺序仍按原版的注册顺序。</li>
 * </ul>
 *
 * <h2 id="dispatch">派发点</h2>
 *
 * <p>宿主的资源重新加载还没有接上「按依赖排序后执行」这一步：{@code ResourceManagerHelper} 的登记表
 * 已经能收（{@code net.fabricmc.fabric.shim.resource.ShimResourceRegistry}），但还没有消费方。
 * 这是我方债，不是模组的问题；这一条要进启动摘要的「本次加载我们放弃了什么」。
 */
public interface IdentifiableResourceReloadListener extends class_3302 {

    /** 本监听器在依赖图里的身份。 */
    class_2960 getFabricId();

    /** 必须在本监听器之前执行的监听器身份；默认没有前置。 */
    default Collection<class_2960> getFabricDependencies() {
        return Collections.emptyList();
    }
}
