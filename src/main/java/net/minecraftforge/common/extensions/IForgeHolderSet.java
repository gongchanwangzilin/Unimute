package net.minecraftforge.common.extensions;

import com.mojang.datafixers.util.Either;
import java.util.List;
import net.minecraft.class_6862;
import net.minecraft.class_6880;
import net.minecraft.class_6885;

/**
 * Forge 给 {@code HolderSet} 加的扩展接口（对标 Forge 47.4.28
 * {@code net.minecraftforge.common.extensions.IForgeHolderSet}）。
 *
 * <p><b>为什么这个接口必须存在</b>：注入表把 {@code net.minecraft.class_6885}（{@code HolderSet}）与这里对上。
 * 标签集（tag-based holderset）在标签重新绑定时内容会变，组合型标签集要知道「什么时候我的缓存过期了」；
 * 另一件事是序列化：同一份标签集可能写成字符串、列表或对象，写 JSON/NBT 的那一侧得先问它是哪一种。
 *
 * <p><b>依据</b>：上游 sources（{@code forge-1.20.1-47.4.28-sources.jar}，只作阅读依据）；类名/成员名经
 * {@code libs/maps} 的 Tiny 表机械翻成 intermediary，并按真实类型编译校验。方法体里用到的两个上游成员
 * （{@code m_203440_}/{@code m_203439_}）在映射表里查不到，但它们返回的描述符能在 intermediary jar 里唯一命中，
 * 因此按<b>描述符</b>定名：{@code HolderSet#unwrap()} = {@code method_40248}（返回
 * {@code Either<TagKey<T>, List<Holder<T>>>}），{@code Holder#unwrapKey()} = {@code method_40230}
 * （返回 {@code Optional<ResourceKey<T>>}）。
 *
 * <p><b>会抛的成员</b>：无。
 */
public interface IForgeHolderSet<T> {

    /**
     * 让这个标签集在内容失效时（标签重新绑定）回调一次。
     *
     * <p>上游默认空实现：只有可变/组合型标签集需要覆盖它。**空实现是上游语义，不是我们的缺口**——
     * 原型（不可变）标签集永远不会有失效事件。
     */
    default void addInvalidationListener(Runnable runnable) {
        // 上游默认空实现。
    }

    /**
     * 这个标签集该序列化成什么形态。
     *
     * <p>上游四档：有名（带标签键）→ 字符串；只有一个元素且该元素绑了键 → 字符串；只有一个元素但元素是内联值 → 对象；
     * 多个元素 → 列表；不是 {@code ListBacked} 的实现在我们眼里无法判断 → {@code UNKNOWN}。
     *
     * <p>这里按描述符把 {@code Either} 两侧写成显式分支，而不是照抄上游的两函数 {@code map}——
     * 两个写法语义相同，但显式分支在类型上不会有捕获通配符的推断问题。
     */
    @SuppressWarnings("unchecked")
    default SerializationType serializationType() {
        if (!(this instanceof class_6885.class_6887<?> listBacked)) {
            return SerializationType.UNKNOWN;
        }
        Either<class_6862<Object>, List<class_6880<Object>>> unwrapped =
                (Either<class_6862<Object>, List<class_6880<Object>>>) (Either<?, ?>) listBacked.method_40248();
        if (unwrapped.left().isPresent()) {
            return SerializationType.STRING;
        }
        List<class_6880<Object>> list = unwrapped.right()
                .orElseThrow(() -> new IllegalStateException(
                        "HOLDER_SET_SERIALIZATION_UNRESOLVED: 标签集解包后两侧都为空，"
                                + "Either 按约定必然有一侧，这只可能是我们对 unwrap 的定位错了"));
        if (list.size() != 1) {
            return SerializationType.LIST;
        }
        return list.get(0).method_40230().isPresent() ? SerializationType.STRING : SerializationType.OBJECT;
    }

    /** 标签集序列化后的形态（上游同名字面量，顺序与上游一致）。 */
    enum SerializationType {
        /** 不认识的标签集实现，可能是任何形态。 */
        UNKNOWN,
        /** 写成字符串（标签名或元素键名）。 */
        STRING,
        /** 写成列表。 */
        LIST,
        /** 写成内联对象。 */
        OBJECT
    }
}
