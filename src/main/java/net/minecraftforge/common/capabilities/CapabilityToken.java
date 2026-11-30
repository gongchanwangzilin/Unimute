package net.minecraftforge.common.capabilities;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;

/**
 * 对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.common.capabilities.CapabilityToken}。
 *
 * <p>模组的用法是匿名子类 {@code new CapabilityToken<IItemHandler>() {}}，类型信息就在**泛型父类的实参**里
 * ——这也是上游 {@code getType()} 的取值方式。少这个类，所有「自己注册能力」的模组在链接期就断。
 */
public abstract class CapabilityToken<T> {

    /**
     * 这个 token 声称的能力类型名（形如 {@code net.minecraftforge.items.IItemHandler}）。
     *
     * <p>取不到泛型实参时**抛**而不是返回空串：空串会让上层把「我们没读到类型」当成「这个 token 没有类型」，
     * 于是所有能力查询一起安静地失败。
     */
    protected final String getType() {
        Type superType = getClass().getGenericSuperclass();
        if (superType instanceof ParameterizedType parameterized) {
            return parameterized.getActualTypeArguments()[0].getTypeName();
        }
        throw new UnsupportedOperationException("能力 token 没有带泛型实参（形如 new CapabilityToken<T>() {}）："
                + getClass().getName() + " 的父类型是 " + superType);
    }

    @Override
    public String toString() {
        return getType();
    }
}
