package dev.unimute.boot;

/**
 * 引导链的拒绝码：每一个都能被「哪一步、拿什么证据」说清楚，没有「启动失败」这种笼统码。
 *
 * <p>码只描述<b>拒绝的原因</b>，不描述处置：处置固定为抛出 {@link BootRefusal}，由进程以非零退出码终止。
 * 引导链上没有任何「先跑起来再看」的通道——缺 java、缺 jar、占位符没绑定都在拼命令行阶段就停下。
 */
public enum BootCode {

    /** 版本 json 不存在或不是普通文件。 */
    VERSION_JSON_MISSING,

    /** 版本 json 结构不符：缺 id / mainClass / arguments / javaVersion，或字段类型不对。 */
    VERSION_JSON_INVALID,

    /** 版本 jar（{@code versions/<id>/<id>.jar}）不存在。 */
    VERSION_JAR_MISSING,

    /** 版本 json 点名、但磁盘上没有的库 jar；detail 列出全部缺失的相对路径。 */
    LIBRARY_JAR_MISSING,

    /** 本地库目录不存在或没有任何本地库文件：{@code -Djna.tmpdir} 与 {@code java.library.path} 会指向它。 */
    NATIVES_DIRECTORY_MISSING,

    /** {@code meta/java_versions} 下没有满足版本要求的运行时，或显式指定的 java 不可执行。 */
    JAVA_RUNTIME_MISSING,

    /** 参数模板里的 {@code ${...}} 没有绑定值；detail 点名占位符与它出现的参数。 */
    PLACEHOLDER_UNBOUND,

    /** 入口类在启动层的已解析模块里找不到，或没有 {@code public static void main(String[])}。 */
    ENTRYPOINT_UNREACHABLE,

    /**
     * profile 提供不了我们能解析的形态：既没有模块提供入口的包（1.20.1 的 {@code -p} 形态），
     * classpath 上也没有这个类（1.21/26 的 {@code -cp} 形态）。detail 写明启动层已解析的模块、
     * classpath 条目数与它属于哪一种形态。
     *
     * <p>与 {@link #ENTRYPOINT_UNREACHABLE} 分开：那一枚的意思是「模块在、类不在」（要人去改 jar），
     * 这一枚的意思是「这条 profile 的入口放法我们没解析到」（要人去看 profile）。共用一枚码时，
     * 排查会照着错的证据改。
     */
    ENTRYPOINT_RESOLUTION_SHAPE_UNSUPPORTED,

    /** 游戏目录不存在：命令行的 {@code --gameDir} 不允许由我们代建。 */
    GAME_DIRECTORY_MISSING,

    /** 资源目录不存在：{@code --assetsDir} 必须指向一份真实资源，不能由我们代建。 */
    ASSETS_DIRECTORY_MISSING,

    /**
     * 选中的版本 profile 是第三方加载器的 bootstrap（Forge 的 {@code BootstrapLauncher}、
     * Fabric 的 {@code KnotClient}）：它会把「加载」这一步交给别人，我们的入口也不会被调用。
     */
    BOOT_LOADER_PROFILE_REFUSED,

    /**
     * 运行期 classpath 里出现了第三方加载器的库（fmlloader / forge-*.jar / fabric-loader / modlauncher /
     * securejarhandler 等）：它们只能当清单与签名的数据源，进了命令行就等于把加载这一步交给别人。
     */
    BOOT_LOADER_LIBRARY_REFUSED,

    /**
     * 交付的启动器别名 json 不完整：继承链没写、入口不是我们的、缺库、占位符代不进去。
     * 判据在 {@link dev.unimute.boot.launcher.AliasAudit}，不启动游戏就能回答。
     */
    LAUNCHER_ALIAS_INCOMPLETE,

    /**
     * 接缝找不到宿主 jar：{@code -cp} 上没有任何条目装着 {@code net/minecraft/client/main/Main.class}。
     * 判据在 {@link LaunchRequest}，按内容找而不是按文件名猜。
     */
    HOST_JAR_UNRESOLVED,

    /** 指定了映射文件（{@code -Dunimute.mappings}）但那个文件读不到。 */
    MAPPINGS_UNREADABLE,

    /**
     * 运行期必需的第三方普通库（{@link PinnedLibraries}）缺失或内容不符。
     * 判据是坐标 + 版本 + 字节数 + sha256：只报「少了个 jar」没法让人判断装的是不是对的那一版，
     * 而版本错的症状是运行期 {@code AbstractMethodError}，比缺件难查得多。
     */
    PINNED_LIBRARY_INVALID,

    /**
     * 接缝打不开某个库 jar：{@code HostLauncher.launch} 声明的那条 {@code IOException} 由这一层折成这个码
     * （宿主那一栏的 javadoc 也点名由调用方按它处理）。
     */
    LIBRARY_JAR_UNUSABLE,

    /** 游戏目录下的 {@code mods} 存在但列不出来：拿不到模组清单就不能假装「零模组」。 */
    MODS_DIRECTORY_UNREADABLE,

    /**
     * 无头引导找不到「版本门类」：没有任何类的常量池同时引用 {@code version.json} 与 {@code Game version}。
     * 多半是这份 jar 不是原版客户端 jar（或是被裁剪/替换过的），不是我们的判据写错。
     */
    HEADLESS_VERSION_GATE_CLASS_MISSING,

    /**
     * 同时引用那两个字符串的类不止一个：判据给不出唯一答案，我们不猜。
     * 与 {@link #HEADLESS_VERSION_GATE_CLASS_MISSING} 分开——那一枚是「没有」，这一枚是「多了」，
     * 处置完全不同（换 jar / 收紧判据）。
     */
    HEADLESS_VERSION_GATE_CLASS_AMBIGUOUS,

    /**
     * 门类找到了，但里面没有「方法体 ldc 了 version.json 的无参静态方法」或「…Game version…」那一条：
     * 判据在这一版上落了空（我们按内容定位，字符串换了就命中不了）。
     */
    HEADLESS_VERSION_DETECTOR_MISSING,

    /**
     * 取版本仍然抛（检测方法自己抛、返回 null，或检测后取版本还抛）：闸门没开。
     * detail 带原始异常的类名与消息，不含「先跑起来再看」这种兜底。
     */
    HEADLESS_VERSION_GATE_STILL_THROWS,

    /**
     * 检测跑完了，但取出的版本对象里找不到 {@code version.json} 声明的 id / world_version / protocol_version：
     * 说明我们读的不是那份 json，或者这一版的字段形态变了。detail 打出实际字段（类型=值）。
     */
    HEADLESS_VERSION_DETECTION_INCOMPLETE,

    /**
     * 读子进程的 stdout / stderr 失败：那条流读不动，我们<b>没法判</b>它的结局。
     *
     * <p>归<b>我方</b>（观察能力失效），不是拒绝、也不是崩溃：判决行可能就在没读到的那些字节里。
     * 结局码用 {@code EXIT_NO_DECISION}——「我们没看到判决」永远是「没跑起来」那一档，
     * 绝不能因为读流失败就改口说「它拒绝了」。
     */
    CHILD_STREAM_UNREADABLE,

    /**
     * 退出兜底线在掐表期间被打断：退出码早就定了，这条线程仍然照常 {@code halt}，但中断本身是
     * 一次外部动作，不能只把中断位恢复回去就当没发生。
     *
     * <p>不归三分类里的任何一类：这是我们自己的退出线程被别的代码打断，只记事件、不改退出码——
     * 改了就等于让「谁打断谁说了算」。
     */
    EXIT_GUARD_INTERRUPTED,

    /** 命令行用法错误：缺选项、不认识的选项、不认识的子命令。 */
    USAGE;

    /** 拒绝码的稳定文本形式，用于输出与断言。 */
    public String text() {
        return name();
    }
}
