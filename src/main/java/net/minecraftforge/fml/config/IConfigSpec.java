package net.minecraftforge.fml.config;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.electronwill.nightconfig.core.UnmodifiableConfig;

/**
 * 上游 fmlcore 1.20.1-47.4.28 的 {@code javap -p} 原文：
 * <pre>
 * public interface IConfigSpec&lt;T extends IConfigSpec&lt;T&gt;&gt; extends com.electronwill.nightconfig.core.UnmodifiableConfig
 *   public default T self();
 *   public abstract void acceptConfig(CommentedConfig);
 *   public abstract boolean isCorrecting();
 *   public abstract boolean isCorrect(CommentedConfig);
 *   public abstract int correct(CommentedConfig);
 *   public abstract void afterReload();
 * </pre>
 *
 * <p><b>形状必须一模一样</b>：模组字节码里的
 * {@code ModLoadingContext.registerConfig(Lnet/minecraftforge/fml/config/ModConfig$Type;Lnet/minecraftforge/fml/config/IConfigSpec;)V}
 * 带着这个类型走；形状不同就是链接期的 {@code NoSuchMethodError} / {@code NoClassDefFoundError}，
 * 而报错会指向调用它的模组。
 *
 * <p><b>父类型</b>：上游的父接口是 nightconfig 的 {@code UnmodifiableConfig}，不是 JDK 类型。我们没有
 * nightconfig（它不是我们引入的运行时库），所以由我们自己提供它和 {@code CommentedConfig} 的最小面
 * （{@code com/electronwill/nightconfig/core/}），依据是「上游运行期类型由我们自己提供」。
 *
 * <p><b>实现范围</b>：接口声明齐全，{@code self()} 按上游给默认实现。本仓目前没有实现类——
 * 真正的配置读取与落盘还没做，{@code ModConfigSpec} 那一侧的 {@code Config} 也就还交不出实例。
 * 这是债，写在这里而不是用假对象掩盖。
 *
 * @param <T> 自反类型，上游用它把 {@code self()} 的返回类型擦成 {@code IConfigSpec}
 */
public interface IConfigSpec<T extends IConfigSpec<T>> extends UnmodifiableConfig {

    @SuppressWarnings("unchecked")
    default T self() {
        return (T) this;
    }

    void acceptConfig(CommentedConfig config);

    boolean isCorrecting();

    boolean isCorrect(CommentedConfig config);

    int correct(CommentedConfig config);

    void afterReload();
}
