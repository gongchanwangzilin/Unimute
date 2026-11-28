package dev.unimute.host;

import java.util.Set;
import org.objectweb.asm.Type;

/**
 * 入口点实参的运行时提供方契约：宿主在 INIT 阶段实例化模组类时，按入口点描述符的参数顺序提供实参。
 *
 * <p>能力声明只有一个来源：{@link #suppliedTypes()}。预检
 * （{@code dev.unimute.preflight.EntrypointArgumentPreflight}）只用 {@link #supplies} 判定「能不能提供」，
 * 运行时只用 {@link #argumentsFor} 取对象，两侧读的是同一个 provider 实例／同一份声明，因此不存在
 * 「预检说能提供、运行时拿不到」的通道——那条通道的后果是预检放行后运行期才炸，属于本契约要消灭的形态。
 *
 * <p>本接口只定形状，不提供实现：真正的对象来源（该模组自己的 {@code IEventBus}、{@code ModContainer} 句柄）
 * 由宿主执行器装配，装配时必须使用与预检相同的 provider 实例。
 */
public interface EntrypointArgumentProvider {

    /**
     * 宿主能提供的参数类型集合。这是唯一的能力声明：预检的判定与运行时的取参都从这里派生，
     * 不允许另立一份清单。对象类型用内部二进制名（{@code net/neoforged/bus/api/IEventBus}），
     * 基本类型与数组用描述符文本（{@code I}、{@code [Ljava/lang/String;}）。
     */
    Set<String> suppliedTypes();

    /** 该类型是否在声明清单内。默认实现直接读 {@link #suppliedTypes()}，实现方不得绕开它另立判断。 */
    default boolean supplies(String internalTypeName) {
        return internalTypeName != null && suppliedTypes().contains(internalTypeName);
    }

    /**
     * 按 {@code descriptor} 的参数顺序给出实参。
     *
     * <p>契约要求：
     * <ul>
     *   <li>描述符里出现未声明类型必须抛出，不得返回占位对象、{@code null} 或缩短的数组；</li>
     *   <li>返回数组长度必须等于描述符的参数个数，第 i 个元素就是第 i 个参数的对象；</li>
     *   <li>{@code ownerClass} 是实参的归属：同一个类型对不同模组可能是不同对象（例如事件总线必须是
     *       该模组自己的总线），实现方不得跨模组复用。</li>
     * </ul>
     */
    Object[] argumentsFor(String ownerClass, String descriptor);

    /**
     * 描述符里的参数类型 → 契约使用的类型名：对象类型取内部二进制名，其余取描述符文本。
     *
     * <p>预检与运行时共用这一处命名，避免两侧把同一个参数写成两个不同的名字（那样声明比对会静默失配）。
     */
    static String typeName(Type argumentType) {
        return argumentType.getSort() == Type.OBJECT ? argumentType.getInternalName() : argumentType.getDescriptor();
    }
}
