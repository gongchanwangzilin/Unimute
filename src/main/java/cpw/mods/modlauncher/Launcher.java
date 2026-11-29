package cpw.mods.modlauncher;

/**
 * 上游 {@code modlauncher} 的 {@code Launcher}：语料里只取它的 {@link #INSTANCE}。
 *
 * <h2>对齐情况</h2>
 *
 * <p>语料里 {@code modernfix} 两件制品唯一引用的成员就是静态字段 {@code INSTANCE}
 * （{@code Launcher#INSTANCE:Lcpw/mods/modlauncher/Launcher;}）。其它成员没有被引用，不声明。
 *
 * <h2>为什么只有一个字段</h2>
 *
 * <p>「已加载的 launch plugin 名单」这类查询我们没有可答的东西：本宿主<b>不执行</b> launch plugin
 * 生命周期，一个 plugin 也不会被装载。回答一个空列表看起来无害，但它会让模组以为「问过了、确实没有」，
 * 而事实是「我们根本没有这个阶段」——两件事不许长得一样。所以这里只保留类型与被引用的那个字段，
 * 缺口由宿主侧扫描记成我方债并在启动摘要里逐条打印。
 */
public final class Launcher {

    /** 上游的单例。模组只读这个字段，不会调用它的方法。 */
    public static final Launcher INSTANCE = new Launcher();

    private Launcher() {
    }
}
