package dev.unimute.host;

/**
 * 宿主类加载器的一次性句柄：加载器建好后 {@link #set}，注入处理器在游戏运行时 {@link #get}。
 *
 * <p>为什么是句柄：注入发生在宿主加载器存在之前，而处理器真正要用加载器的时刻是游戏运行时。
 * 句柄解开了这个先后顺序，同时不引入「回退到上下文加载器」那种模糊兜底——
 * <b>未设置时 {@link #get()} 带码抛，重复设置直接抛</b>，因此设过的加载器不会被悄悄换掉，
 * 没设过也不会静默拿到错的那个。
 *
 * <p>为什么它<b>不在</b> {@code dev.unimute.host.builtin} 里：那个包是 child-first 的垫片包
 * （见 {@link HostClassLoader} 的三域判据），那里每个类都会被宿主加载器自己定义一份。而这个句柄的两端
 * 一边是宿主的注入处理器（在宿主加载器里解析）、一边是 {@code HostLauncher}/{@code LoaderMain}
 * （在应用加载器上），必须只有<b>一份</b>静态状态——定义两份的结果是「写进去的那份」与「读出来的那份」
 * 不是同一个对象，界面注入会拿到 {@link #NOT_READY}。
 */
public final class HostLoaderHandle {

    /** 未就绪时的码：日志里必须出现它，而不是留白或猜一个加载器。 */
    public static final String NOT_READY = "UI_HOST_LOADER_UNAVAILABLE";

    /** 重复设置时的码：只允许设一次，否则「谁定义了这个类」这条事实会被后来的覆盖。 */
    public static final String ALREADY_SET = "UI_HOST_LOADER_ALREADY_SET";

    private static ClassLoader loader;

    private HostLoaderHandle() {}

    /** 登记宿主加载器；只允许一次，且不接受 null。 */
    public static synchronized void set(ClassLoader hostLoader) {
        if (hostLoader == null) {
            throw new IllegalStateException(ALREADY_SET + ": 不接受 null，宿主类加载器必须是一个真对象");
        }
        if (loader != null) {
            throw new IllegalStateException(ALREADY_SET + ": 宿主加载器已经登记过，不允许覆盖");
        }
        loader = hostLoader;
    }

    /**
     * 清掉登记：一次运行结束时调用，夹具之间也要能各自登记自己的加载器。
     *
     * <p>与 {@code ALREADY_SET} 那条守卫配套：守卫防的是「同一次运行里换了两次加载器」，
     * 不是「这个进程一辈子只能有一个」。
     */
    public static synchronized void reset() {
        loader = null;
    }

    /**
     * 是否已经登记：给「同一次加载里发生第二件事」这类判据用（例如再装一份接口注入表）。
     *
     * <p>它答的是「本次加载是否已经开始」，不是「这个进程有没有加载过」——{@link #reset()} 之后就是 false。
     */
    public static synchronized boolean present() {
        return loader != null;
    }

    /**
     * 取宿主加载器；未登记时带码抛，不返回 null、不回退到上下文加载器。
     */
    public static synchronized ClassLoader get() {
        if (loader == null) {
            throw new IllegalStateException(NOT_READY + ": 宿主类加载器尚未登记，界面注入无法解析任何游戏类");
        }
        return loader;
    }
}
