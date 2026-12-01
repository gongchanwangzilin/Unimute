package net.minecraftforge.fml;

/**
 * Forge 的加载器句柄（对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.fml.ModLoader}）。
 *
 * <p><b>为什么由我们提供</b>：上游的 {@code AddReloadListenerEvent} 内部要问「现在还在加载期吗」，
 * 而模组侧也会直接写 {@code ModLoader.isLoadingStateValid()} / {@code ModLoader.get()}。
 * 上游 FML 的 jar 不进运行期（唯一主导原则），所以这个类型由宿主实现。
 *
 * <p><b>已实现</b>：
 * <ul>
 *   <li>{@link #get()}: 进程内唯一实例。上游它返回一个真的加载器对象；我们返回自己的这一份，
 *       它同样能回答本类声明的那几个问题。</li>
 *   <li>{@link #isLoadingStateValid()}: 恒为真，理由写在方法上——这是**策略答案**（我们只在验证通过之后
 *       才把控制权交给模组），不是「读不到就给个默认值」。</li>
 * </ul>
 *
 * <p><b>未实现、因此也不声明</b>：{@code getLoadingModList()}、{@code dispatchAndHandleError(...)}、
 * {@code addModToCrashReport} 一族——它们要的是上游的加载计划对象与错误派发器，我们没有对应实体。
 * 调用者在链接期拿到 {@code NoSuchMethodError}，而不是拿到一个编出来的列表。
 */
public final class ModLoader {

    private static final ModLoader INSTANCE = new ModLoader();

    private ModLoader() {
    }

    /** 进程内唯一实例（上游同样只有一份）。 */
    public static ModLoader get() {
        return INSTANCE;
    }

    /**
     * 加载状态是否有效（上游用它决定「这次资源重载要不要真的执行」）。
     *
     * <p>我们恒答真，理由是策略而不是兜底：本加载器**只在**转换、预检、注入计划全部通过之后才把控制权
     * 交给模组代码，不存在「加载到一半、状态无效」的窗口——这段窗口在上游对应「某个模组构造失败」，
     * 而那种情形在我们这里表现为带码拒绝（根本没进运行期），不会走到这里来问。
     *
     * <p>如果将来我们把加载阶段机接进启动路径，这个答案要改成读阶段机，而不是继续返回常量。
     */
    public static boolean isLoadingStateValid() {
        return true;
    }
}
