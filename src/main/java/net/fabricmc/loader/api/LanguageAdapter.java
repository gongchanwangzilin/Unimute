package net.fabricmc.loader.api;

import net.fabricmc.loader.impl.util.DefaultLanguageAdapter;

/**
 * 上游 {@code fabric-loader 0.15.11} 的 {@code LanguageAdapter}：把 {@code fabric.mod.json} 里的
 * 字符串声明变成入口点对象。
 *
 * <p><b>依据</b>：{@code fabric-loader-0.15.11.jar} 的 {@code javap -p -s}——两个成员：
 * 静态 {@code getDefault()}、抽象 {@code create(ModContainer, String, Class)} 抛
 * {@link LanguageAdapterException}；嵌套类型无。
 *
 * <p><b>语义来源</b>：同版本的 {@code sources.jar}，{@code DefaultLanguageAdapter#create} 的完整字节。
 * 默认适配器接受三种声明形态，我们逐条实现（细节见 {@link DefaultLanguageAdapter}）：
 * <ul>
 *   <li>类名（二元名，如 {@code pkg.Foo$Inner}）——造一个新实例；</li>
 *   <li>类名 {@code ::} 静态字段名——返回字段值；</li>
 *   <li>类名 {@code ::} 方法名——按 {@code type} 做成方法引用代理（静态方法直接代理，实例方法先造实例）。</li>
 * </ul>
 *
 * <p>实现情况：{@link #getDefault()} 与 {@link #create(ModContainer, String, Class)} 都在接口上，
 * 前者返回 {@link DefaultLanguageAdapter#INSTANCE}，后者由各适配器实现——默认那一个已完整实现。
 * 未实现成员：无。
 */
public interface LanguageAdapter {

    /**
     * 取默认语言适配器（上游 {@code DefaultLanguageAdapter.INSTANCE}）。
     *
     * <p>每次返回的是同一个实例：上游就是单例，模组可能拿它做身份比较（{@code ==}）。
     */
    static LanguageAdapter getDefault() {
        return DefaultLanguageAdapter.INSTANCE;
    }

    /**
     * 按字符串声明造一个 {@code type} 的实例。
     *
     * @param mod   声明这个对象的模组
     * @param value 声明原文
     * @param type  返回值必须是的类型
     * @return 造出来的对象
     * @throws LanguageAdapterException 声明非法、类找不到、类型对不上、构造失败
     */
    <T> T create(ModContainer mod, String value, Class<T> type) throws LanguageAdapterException;
}
