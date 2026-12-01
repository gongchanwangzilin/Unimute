package org.spongepowered.asm.mixin.injection.invoke.arg;

/**
 * {@code @ModifyArgs} 处理器收到的实参载体（对标 Mixin 0.8.5 /
 * {@code org.spongepowered.asm.mixin.injection.invoke.arg.Args}）。
 *
 * <p><b>为什么由我们提供</b>：处理器的描述符里带着这个名字（{@code (Lorg/spongepowered/asm/mixin/
 * injection/invoke/arg/Args;)V}），模组的 mixin 类在被定义的那一刻就要能解析它；上游 mixin 的 jar
 * 不进运行期 classpath（唯一主导原则），所以这个类型必须由宿主给出，否则每一条 {@code @ModifyArgs}
 * 声明都会以 {@code NoClassDefFoundError} 收场，而栈顶看起来像模组写错了。
 *
 * <h2>与上游的形态差别（写在这里，不藏在实现里）</h2>
 *
 * <p>上游的 {@code Args} 是 {@code abstract}：{@code set(int,T)} 与 {@code setAll(Object...)} 由
 * {@code ArgsClassGenerator} 在装填期按目标调用的实参签名生成一个子类实现（那条路要生成字节码）。
 * 我们的变换自己就持有那一组实参，不需要生成子类，所以这里<b>把同一组成员做成一个可直接实例化的类</b>：
 * 成员名、描述符、异常类型与上游逐条一致，模组字节码里的 {@code invokevirtual Args.set(II,Object)V}
 * 之类的调用照样链接得上。差别只在「谁能 new 它」，而那件事只有我们在做。
 *
 * <h2>语义</h2>
 *
 * <ul>
 *   <li>{@link #size()}：这一组实参有几格。</li>
 *   <li>{@link #get(int)}：取第 {@code index} 格；越界抛 {@link ArgumentIndexOutOfBoundsException}
 *       （上游在 {@code get} 里也是把 {@code IndexOutOfBoundsException} 折成这个专用类型）。</li>
 *   <li>{@link #set(int, Object)}：改第 {@code index} 格，越界同上。上游生成子类在这里还会做一次
 *       形参类型检查（{@code ClassCastException}）；类型由 JVM 的 {@code checkcast} 在调用点给出，
 *       这里不再编一条与调用点不一致的判据。</li>
 *   <li>{@link #setAll(Object...)}：整组替换；个数不符抛 {@link ArgumentCountException}（上游同一个预期值：
 *       既有的格数）。</li>
 * </ul>
 *
 * <p>没有返回假值的成员：四件事全部按上游做。上游这台生成器里没有的成员（例如按名访问、类型化 setter
 * 家族）一个都没声明——不声明意味着模组在链接期明确失败，而不是拿到编出来的空值继续走错分支。
 */
public class Args {

    /** 这一组实参（顺序即目标调用的实参顺序）。上游同一个字段名与可见性。 */
    protected final Object[] values;

    protected Args(Object[] values) {
        if (values == null) {
            throw new NullPointerException("values");
        }
        this.values = values;
    }

    /** 这一组实参有几格。 */
    public int size() {
        return this.values.length;
    }

    /**
     * 取第 {@code index} 格。
     *
     * @throws ArgumentIndexOutOfBoundsException 越界（上游同一个专用类型）
     */
    @SuppressWarnings("unchecked")
    public <T> T get(int index) {
        try {
            return (T) this.values[index];
        } catch (IndexOutOfBoundsException outOfBounds) {
            throw new ArgumentIndexOutOfBoundsException(index);
        }
    }

    /**
     * 改第 {@code index} 格。
     *
     * @throws ArgumentIndexOutOfBoundsException 越界（上游同一个专用类型）
     */
    public <T> void set(int index, T value) {
        try {
            this.values[index] = value;
        } catch (IndexOutOfBoundsException outOfBounds) {
            throw new ArgumentIndexOutOfBoundsException(index);
        }
    }

    /**
     * 整组替换。
     *
     * @throws ArgumentCountException 个数与这一组实参不符（预期值就是既有格数，与上游一致）
     */
    public void setAll(Object... values) {
        if (values == null) {
            throw new NullPointerException("values");
        }
        if (values.length != this.values.length) {
            throw new ArgumentCountException(values.length, this.values.length, "the input arguments");
        }
        System.arraycopy(values, 0, this.values, 0, values.length);
    }
}
