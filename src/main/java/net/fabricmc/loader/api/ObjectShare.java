package net.fabricmc.loader.api;

import java.util.function.BiConsumer;

/**
 * 上游 {@code fabric-loader 0.20.1} 的 {@code ObjectShare} 面：模组之间按字符串键共享运行时对象。
 *
 * <p>语义按上游：{@link #put(String, Object)} 返回旧值，{@link #putIfAbsent(String, Object)} 只在缺键时写入，
 * {@link #remove(String)} 返回被移走的值。实现见 {@code dev.unimute.host.FabricModIndex}。
 */
public interface ObjectShare {

    Object get(String key);

    void whenAvailable(String key, BiConsumer<String, Object> consumer);

    Object put(String key, Object value);

    Object putIfAbsent(String key, Object value);

    Object remove(String key);
}
