package net.fabricmc.fabric.api.resource;

import java.util.Collection;
import java.util.Collections;
import net.minecraft.class_2960;
import net.minecraft.class_3302;

/**
 * 上游 {@code fabric-resource-loader-v0 0.11.10+1802ada577}（Minecraft 1.20.1）的
 * {@code IdentifiableResourceReloadListener}。
 *
 * <p><b>依据</b>：{@code fabric-resource-loader-v0-0.11.10+1802ada577.jar} 的 {@code javap -p -s} 与
 * {@code javap -p -c}：{@code interface}，父接口 {@code net.minecraft.class_3302}
 * （{@code ResourceReloadListener}），两个成员——抽象的 {@code getFabricId()}、
 * 默认的 {@code getFabricDependencies()}。
 *
 * <h2>对齐情况</h2>
 *
 * <p><b>两个成员全部实现，无未实现成员</b>：
 *
 * <ul>
 *   <li>{@code getFabricId()} 是抽象声明：标识符由模组自己的重载器给，我们编不出来。</li>
 *   <li>{@code getFabricDependencies()} 的默认体是 {@code Collections.emptyList()}
 *       —— 上游字节码就是这一句。这里照抄，不改成一个「查依赖图」的实现：1.20.1 的排序由
 *       {@code SimpleResourceReloadListener} 那一层读它，默认值就是「没有额外依赖」。</li>
 * </ul>
 *
 * <p>父接口 {@code class_3302} 的 {@code method_25931}（重载入口）不由本类实现——它是模组自己的重载逻辑，
 * 上游同样留给实现方。
 *
 * <h2>派发现状（不藏）</h2>
 *
 * <p>本接口只描述「一个可被资源重载调用的监听器」。把监听器接进原版重载管线的入口是
 * {@link ResourceManagerHelper#registerReloadListener(IdentifiableResourceReloadListener)}，
 * 那条成员当前<b>按缺口码拒绝</b>（见该类的 javadoc），所以本接口即使被模组实现，本轮也不会被重载调用。
 */
public interface IdentifiableResourceReloadListener extends class_3302 {

    /** 本监听器的标识符（用于依赖排序与日志定位）。上游 {@code abstract}。 */
    class_2960 getFabricId();

    /** 本监听器额外依赖哪些监听器；默认没有依赖（上游字节码原样）。 */
    default Collection<class_2960> getFabricDependencies() {
        return Collections.emptyList();
    }
}
