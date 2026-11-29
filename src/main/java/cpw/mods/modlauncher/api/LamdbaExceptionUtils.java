package cpw.mods.modlauncher.api;

/**
 * 上游 {@code modlauncher} 的 {@code LamdbaExceptionUtils}。
 *
 * <h2>对齐情况</h2>
 *
 * <p>语料里唯一被引用的成员是 {@code uncheck(Supplier_WithExceptions)}, 返回 {@code Object}
 * （{@code modernfix} 两件制品）。这里的 `uncheck` 是**真实现**，不是占位：它的语义就是
 * 「把受检异常原样抛出但不要求调用方声明」，实现方式是泛型欺骗式的 {@code throw}。
 *
 * <p>类名按上游照抄，包括 {@code Lamdba} 这个拼写（上游拼错了 {@code Lambda}）。**不许纠正**——
 * 模组按错误拼写的名字解析，改对了它们反而找不到。
 */
public final class LamdbaExceptionUtils {

    private LamdbaExceptionUtils() {
    }

    /**
     * 执行给定来源，把它抛出的受检异常原样抛给调用方。
     *
     * <p>异常实例本身不被包装、不被换类型：上游语义如此，包一层会改变调用方 {@code catch} 的行为。
     */
    @SuppressWarnings("unchecked")
    public static <T, E extends Throwable> T uncheck(Supplier_WithExceptions<T, E> supplier) throws E {
        try {
            return supplier.get();
        } catch (Throwable thrown) {
            throw (E) thrown;
        }
    }

    /** 上游的嵌套函数式接口：允许抛受检异常。 */
    @FunctionalInterface
    public interface Supplier_WithExceptions<T, E extends Throwable> {

        T get() throws E;
    }
}
