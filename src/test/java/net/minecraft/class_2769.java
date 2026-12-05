package net.minecraft;

import java.util.Collection;

/**
 * <b>测试专用最小实现，不是产品垫片</b>：只提供方块状态条件序列化真正用到的那三个方法
 * （名字、值名、可能的取值），运行期由客户端 jar 提供真类。
 *
 * <p>对应上游：{@code net.minecraft.world.level.block.state.properties.Property}（intermediary
 * {@code class_2769}）。方法签名按真实字节码写：{@code method_11899()} = {@code getName()}、
 * {@code method_11901(T)} = {@code getName(T)}、{@code method_11898()} = {@code getPossibleValues()}；
 * 泛型擦除后与前两者一致，所以 {@code MultiPartBlockStateBuilder} 里那些调用在测试 JVM 上链接得上。
 *
 * <p>为什么它必须是**行为**而不是空占位：{@code useOr} 那条判据要验的是「写出来的 json 里值是属性登记的
 * 名字」——空占位答不出名字，用例就只能断言一片空白。只为反射读描述符的空占位另有其例（{@code class_2350}）。
 */
public interface class_2769<T extends Comparable<T>> {

    String method_11899();

    String method_11901(T value);

    Collection<T> method_11898();
}
