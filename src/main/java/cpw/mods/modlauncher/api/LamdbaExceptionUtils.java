package cpw.mods.modlauncher.api;

import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 上游 {@code modlauncher} 的 {@code LamdbaExceptionUtils}（{@code javap -p -s} 原文：7 个静态方法 +
 * 5 个嵌套函数式接口，类本身是 {@code public class} 且有一个公开无参构造器）。
 *
 * <h2>对齐情况</h2>
 *
 * <p>语料里唯一被引用的成员是 {@code uncheck(Supplier_WithExceptions)}（{@code modernfix} 两件制品），
 * 但这里把整族都按上游声明，理由与判据：
 *
 * <ul>
 *   <li>嵌套接口的类型参数上界是 {@code E extends Exception}（不是 {@code Throwable}）——
 *       上界错了会让照着上游写的实现方法在泛型推断上对不上；</li>
 *   <li>上游的 {@code uncheck} 重载<b>不声明 {@code throws}</b>：它用 sneaky throw 把受检异常原样抛出。
 *       之前这里写成 {@code throws E}，调用方的 {@code try/catch} 形状因此和上游不同；</li>
 *   <li>类被写成 {@code final} + 私有构造器，而上游是公开类：模组若 {@code new} 它会 {@code IllegalAccessError}。</li>
 * </ul>
 *
 * <p>异常实例本身不被包装、不被换类型：上游语义如此，包一层会改变调用方 {@code catch} 的行为。
 *
 * <p>类名按上游照抄，包括 {@code Lamdba} 这个拼写（上游拼错了 {@code Lambda}）。**不许纠正**——
 * 模组按错误拼写的名字解析，改对了它们反而找不到。
 */
public class LamdbaExceptionUtils {

    public LamdbaExceptionUtils() {
    }

    /** 把带受检异常的消费者包成普通消费者（异常原样抛出）。 */
    public static <T, E extends Exception> Consumer<T> rethrowConsumer(Consumer_WithExceptions<T, E> consumer) {
        return value -> {
            try {
                consumer.accept(value);
            } catch (Exception thrown) {
                throw LamdbaExceptionUtils.<RuntimeException>sneakyThrow(thrown);
            }
        };
    }

    /** 把带受检异常的双参消费者包成普通消费者（异常原样抛出）。 */
    public static <T, U, E extends Exception> BiConsumer<T, U> rethrowBiConsumer(
            BiConsumer_WithExceptions<T, U, E> consumer) {
        return (first, second) -> {
            try {
                consumer.accept(first, second);
            } catch (Exception thrown) {
                throw LamdbaExceptionUtils.<RuntimeException>sneakyThrow(thrown);
            }
        };
    }

    /** 把带受检异常的函数包成普通函数（异常原样抛出）。 */
    public static <T, R, E extends Exception> Function<T, R> rethrowFunction(
            Function_WithExceptions<T, R, E> function) {
        return value -> {
            try {
                return function.apply(value);
            } catch (Exception thrown) {
                throw LamdbaExceptionUtils.<RuntimeException>sneakyThrow(thrown);
            }
        };
    }

    /** 把带受检异常的供给者包成普通供给者（异常原样抛出）。 */
    public static <T, E extends Exception> Supplier<T> rethrowSupplier(Supplier_WithExceptions<T, E> supplier) {
        return () -> {
            try {
                return supplier.get();
            } catch (Exception thrown) {
                throw LamdbaExceptionUtils.<RuntimeException>sneakyThrow(thrown);
            }
        };
    }

    /** 执行带受检异常的可运行体；异常原样抛出、但不要求调用方声明。 */
    public static void uncheck(Runnable_WithExceptions<?> runnable) {
        try {
            runnable.run();
        } catch (Exception thrown) {
            throw LamdbaExceptionUtils.<RuntimeException>sneakyThrow(thrown);
        }
    }

    /** 取带受检异常的供给者的值；异常原样抛出、但不要求调用方声明。 */
    public static <R, E extends Exception> R uncheck(Supplier_WithExceptions<R, E> supplier) {
        try {
            return supplier.get();
        } catch (Exception thrown) {
            throw LamdbaExceptionUtils.<RuntimeException>sneakyThrow(thrown);
        }
    }

    /** 用带受检异常的函数算值；异常原样抛出、但不要求调用方声明。 */
    public static <T, R, E extends Exception> R uncheck(Function_WithExceptions<T, R, E> function, T value) {
        try {
            return function.apply(value);
        } catch (Exception thrown) {
            throw LamdbaExceptionUtils.<RuntimeException>sneakyThrow(thrown);
        }
    }

    /**
     * sneaky throw：把异常原样抛出，编译期不要求声明。
     *
     * <p>这不是包装——{@code throw (E) thrown} 里 {@code E} 被擦成 {@code Throwable}，运行期抛出的就是
     * 原来那个实例，调用方的 {@code catch (IllegalStateException e)} 照样命中。
     */
    @SuppressWarnings("unchecked")
    private static <E extends Throwable> E sneakyThrow(Throwable thrown) throws E {
        throw (E) thrown;
    }

    /** 上游嵌套接口：可抛受检异常的可运行体。 */
    @FunctionalInterface
    public interface Runnable_WithExceptions<E extends Exception> {

        void run() throws E;
    }

    /** 上游嵌套接口：可抛受检异常的供给者。 */
    @FunctionalInterface
    public interface Supplier_WithExceptions<T, E extends Exception> {

        T get() throws E;
    }

    /** 上游嵌套接口：可抛受检异常的函数。 */
    @FunctionalInterface
    public interface Function_WithExceptions<T, R, E extends Exception> {

        R apply(T value) throws E;
    }

    /** 上游嵌套接口：可抛受检异常的消费者。 */
    @FunctionalInterface
    public interface Consumer_WithExceptions<T, E extends Exception> {

        void accept(T value) throws E;
    }

    /** 上游嵌套接口：可抛受检异常的双参消费者。 */
    @FunctionalInterface
    public interface BiConsumer_WithExceptions<T, U, E extends Exception> {

        void accept(T first, U second) throws E;
    }
}
