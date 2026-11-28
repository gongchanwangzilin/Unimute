package dev.unimute.inject.arg;

import java.util.Objects;
import org.objectweb.asm.Type;

/**
 * Mixin 侧的处理器方法：名字 + 描述符。
 *
 * <p>形状判定（捕获类型、返回类型、参数表）全部从这里取，而不是在解析器里另存一份类型：
 * {@code @ModifyArg} 的"自动实参序号"、{@code @ModifyVariable} 的"捕获类型"都依赖处理器的返回类型，
 * 两份类型信息会漂移。
 *
 * @param name       处理器方法名
 * @param descriptor JVM 方法描述符
 */
public record HandlerRef(String name, String descriptor) {

    public HandlerRef {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("handlerRef.name 不能为空白");
        }
        Objects.requireNonNull(descriptor, "handlerRef.descriptor");
        Type.getMethodType(descriptor);
    }

    public Type[] parameters() {
        return Type.getArgumentTypes(descriptor);
    }

    public Type returnType() {
        return Type.getReturnType(descriptor);
    }

    /** 成员定位，{@code name+descriptor}。 */
    public String member() {
        return name + descriptor;
    }
}
