package dev.unimute.preflight.host;

import java.util.Objects;

/**
 * 运行期按「官方名」取一个<b>真能加载</b>的宿主类：{@link HostClassView} 的三答 + 一次真实加载。
 *
 * <p>为什么需要这一层：我们自己的运行期代码（{@code net/minecraftforge/**} 与 Fabric 生命周期垫片）
 * 用<b>官方名</b>写类型引用，例如 {@code net/minecraft/server/MinecraftServer}，编译期靠 compileOnly 的
 * 双拼写 jar 过；运行期游戏只提供 {@code net/minecraft/class_1132}。于是 {@code Class.forName} 返回
 * 「找不到」，垫片退回一个标记串，六个服务端生命周期事件与命令源栈的监听器全部收到 {@code String}。
 * 这不是模组字节码要翻译，是<b>我们自己的运行期代码在问错命名空间的名字</b>。
 *
 * <h2>为什么不是「再建一张映射表」</h2>
 *
 * <p>名字的对照已经在索引里：{@link HostClassIndex#answering(HostTypeAliases)} 把 mojmap / yarn / 名字表
 * 三套写法落到同一批量编译出的条目上，{@link LoadedHostClasses#resolve} 已经按
 * 命中 / 三套都没有 / 我们答不了 三档作答。本类<b>不持有任何映射表</b>，只是把那个答案接成一次加载，
 * 并且不让调用方把「加载不到」悄悄折成「不存在」或「拿个字符串顶上」。
 *
 * <h2>四种结局，全部显式</h2>
 *
 * <ul>
 *   <li>{@link Loaded.Present}：拿到了类。{@code internalName} 是索引里的条目键（可能是另一套拼写），
 *       {@code spelling} 是调用方<b>提问时</b>用的那套写法——两者不同就是「以另一个名字存在」。</li>
 *   <li>{@link Loaded.Absent}：视图视野完整（索引有条目）且三套写法都没有这个名字，是有证据的否定。</li>
 *   <li>{@link Loaded.Uncovered}：我们答不了（索引为空、或没有投影表）。<b>这一档不许写成「不存在」</b>。</li>
 *   <li>{@link Loaded.Present} 之后加载失败：视图说在、加载器里没有，<b>抛</b> {@link HostClassUnloadable}——
 *       带 {@code INTERNAL_DEFECT} 码与三样证据（问的名字、答的内部名、那个加载器）。静默返回标记串会把一个
 *       加载器缺陷变成运行期少功能；裸抛无名字的异常会让最迷惑的那次失败留下最没信息的一行。</li>
 * </ul>
 *
 * <p>用法（宿主层唯一入口）：
 *
 * <pre>{@code
 * HostClassBridge bridge = HostClassBridge.over(view);
 * switch (bridge.load(loader, "net/minecraft/server/MinecraftServer")) {
 *     case HostClassBridge.Loaded.Present present -> present.type();
 *     case HostClassBridge.Loaded.Absent absent -> gap(absent.evidence());
 *     case HostClassBridge.Loaded.Uncovered uncovered -> gap(uncovered.reason());
 * }
 * }</pre>
 *
 * <p>确定性：只按入参查表与加载，不带时间戳、不带路径、不依赖调用顺序。
 */
public final class HostClassBridge {

    private final HostClassView view;

    private HostClassBridge(HostClassView view) {
        this.view = Objects.requireNonNull(view, "类视图不得为空：没有视图就没有可查的名字");
    }

    public static HostClassBridge over(HostClassView view) {
        return new HostClassBridge(view);
    }

    /** 一次查询的结局。见类注释的四档。 */
    public sealed interface Loaded {

        /**
         * 拿到了类。
         *
         * @param type         加载出来的类
         * @param internalName 索引里的条目键（内部名，{@code a/b/C}），不是提问时的写法
         * @param spelling     提问时用的那套写法：{@code mojmap} / {@code intermediary} / {@code runtime}
         */
        record Present(Class<?> type, String internalName, String spelling) implements Loaded {}

        /**
         * 视野完整、三套写法都没有这个名字：对「宿主里没有它」的正面否定。
         *
         * @param requested 调用方原本问的名字
         */
        record Absent(String requested) implements Loaded {}

        /**
         * 我们答不了：索引一条条目都没有，或没有可供投影的映射表。查不到不等于没有。
         *
         * @param requested 调用方原本问的名字
         * @param reason    为什么答不了（原样往上报，不进缺口台账也不折成「不存在」）
         */
        record Uncovered(String requested, String reason) implements Loaded {}
    }

    /**
     * 按任一命名空间写法取类。
     *
     * @param loader  运行期真正加载宿主类的加载器（游戏那个），不是我们的索引
     * @param anyName 官方名 / intermediary / 混淆名，点分或斜杠分隔都行，{@code L…;} 也认
     * @return 四档结局之一
     * @throws HostClassUnloadable 视图说这个类在，而该加载器里加载不到——内部不一致，带码与证据上报
     */
    public Loaded load(ClassLoader loader, String anyName) {
        Objects.requireNonNull(loader, "类加载器不得为空：加载失败要能说出是谁的加载器");
        HostClassView.Lookup lookup = view.resolve(anyName);
        if (lookup instanceof HostClassView.Lookup.Absent absent) {
            return new Loaded.Absent(absent.anyName());
        }
        if (lookup instanceof HostClassView.Lookup.Uncovered uncovered) {
            return new Loaded.Uncovered(uncovered.anyName(), uncovered.reason());
        }
        HostClassView.Lookup.Hit hit = (HostClassView.Lookup.Hit) lookup;
        String binaryName = hit.internalName().replace('/', '.');
        try {
            Class<?> type = Class.forName(binaryName, false, loader);
            return new Loaded.Present(type, hit.internalName(), hit.namespace());
        } catch (ClassNotFoundException | NoClassDefFoundError missing) {
            throw new HostClassUnloadable(anyName, hit.internalName(), hit.namespace(), describe(loader), missing);
        }
    }

    /**
     * 加载器的可读描述，进诊断行用。
     *
     * <p>不带哈希也不带时间：诊断行要能贴进日志、比对两个 run，随机部分只会让两行看起来不同。
     */
    static String describe(ClassLoader loader) {
        String name = loader.getName();
        String type = loader.getClass().getName();
        return name == null || name.isBlank() ? type : type + "/" + name;
    }
}
