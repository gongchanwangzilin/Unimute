package org.apache.logging.log4j.util;

/**
 * 上游 {@code log4j-api 2.19.0} 的 {@code TriConsumer}。
 *
 * <h2>对齐情况</h2>
 *
 * <p>公开面逐字取自模组字节里的引用形态：一个抽象方法
 * {@code accept(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)V}，
 * 擦除后是三个 {@code Object}、返回 {@code void}。泛型形参三个（上游叫 {@code K, V, T}），
 * 但泛型只在编译期存在，运行期只看擦除后的描述符——所以这里能不能与模组对上，
 * 唯一的判据是那一条描述符。
 *
 * <h2>行为</h2>
 *
 * <p>纯函数式接口：为「三个参数的消费者」提供一个能被 lambda 实现的类型（JDK 只给了
 * {@code BiConsumer}）。方法体由实现方提供，我们不提供默认实现——上游也没有。
 *
 * <h2>与上游的差异</h2>
 *
 * <ul>
 *   <li>无。<b>注意</b>：上游同一个包里还有 {@code TriFunction} 等兄弟类型，它们不在语料引用榜上；
 *       按「公开面按上游保留、不按语料裁剪」的口径，它们会在后续批次补齐，而不是在这里顺手塞一个。</li>
 * </ul>
 *
 * @param <K> 第一个参数
 * @param <V> 第二个参数
 * @param <T> 第三个参数
 */
@FunctionalInterface
public interface TriConsumer<K, V, T> {

    /**
     * 用三个参数做一件事。
     *
     * @param first 第一个参数
     * @param second 第二个参数
     * @param third 第三个参数
     */
    void accept(K first, V second, T third);
}
