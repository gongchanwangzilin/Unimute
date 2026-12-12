package dev.unimute.host;

/**
 * 品牌串的唯一来源：我们自己的加载器名字。
 *
 * <p>门面归我们：主菜单左下角、崩溃报告与 {@code ClientBrandRetriever} 读到的都必须是这一处算出来的串。
 * 兜底也绝不回落到 {@code "forge"} / {@code "fabric"}——回落到上游名字等于把门面交出去，
 * 那是缺陷而不是兼容。
 *
 * <p>两条输入：
 * <ol>
 *   <li>{@code unimute.brand}：引导链在子 JVM 上挂的系统属性（由 {@code dev.unimute.boot.UnimuteEntry.versionString}
 *       生成，只有那一处生成）；有它就用它，本类不改写别人的串；</li>
 *   <li>没有这条属性时（例如被别的启动器直接拉起）本地兜底：{@code Unimute (<游戏版本>)}。</li>
 * </ol>
 *
 * <p><b>兜底为什么不写版本号</b>：玩家看得见的标识必须有依据。这个进程里没有任何权威来源能回答「我们是哪个
 * 版本」——{@code contracts/version-identity.json} 答的是目标游戏/加载器版本，不是我们自己的构建版本。
 * 早先这里填过 {@code dev} 与启动器属性，前者是占位符、后者只在从启动器拉起时才存在，两个都不是依据，
 * 而且 {@code dev} 还会让玩家以为这是个测试版。缺字段就不写，不编。
 */
public final class ClientBrand {

    /** 引导链挂上的品牌属性名，与 {@code UnimuteEntry.BRAND_PROPERTY} 同一个字符串。 */
    public static final String BRAND_PROPERTY = "unimute.brand";

    /**
     * 品牌串里那个版本号的唯一来源：引导链自己用的那一个常量。
     *
     * <p>为什么直接引用而不在本类再写一份：实测同一进程里窗口标题与命令行版本不一致——
     * 窗口写 {@code A}、我们排查读 {@code B}。两处各写一份，先改一处的症状就是这个。
     */
    private static final String LAUNCHER_VERSION = dev.unimute.boot.CommandPlanner.LAUNCHER_VERSION;

    /** 启动器版本属性名：版本 json 里那条，与 {@code UnimuteEntry.versionString} 读的是同一个。 */
    public static final String LAUNCHER_VERSION_PROPERTY = "minecraft.launcher.version";

    private ClientBrand() {}

    /**
     * 我们自己的版本号（{@code 0.1.0-beta1} 这一串）的唯一出口。
     *
     * <p>窗口标题、主菜单左下角那行身份都取这里：两处各写一份就会出现「标题说 beta1、左下角说别的」，
     * 那是最难查的一类不一致——两个数字都在，谁也说不清哪个是对的。
     */
    public static String loaderVersion() {
        return LAUNCHER_VERSION;
    }

    /**
     * 当前进程的品牌串。
     *
     * @param gameVersion 原版游戏版本（例如 {@code 1.20.1}）；拿不到时传 {@code "unknown"}，
     *                    会被原样写进兜底串，不猜测
     */
    public static String brand(String gameVersion) {
        String declared = System.getProperty(BRAND_PROPERTY);
        if (declared != null && !declared.isBlank()) {
            return declared;
        }
        String version = gameVersion == null || gameVersion.isBlank() ? "unknown" : gameVersion;
        return "Unimute " + LAUNCHER_VERSION + " (" + version + ")";
    }
}
