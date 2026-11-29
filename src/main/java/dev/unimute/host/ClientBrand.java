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
 *   <li>{@code unimute.brand}：引导链在子 JVM 上挂的系统属性，形如
 *       {@code Unimute 0.1.0-round13 (1.20.1)}（由 {@code dev.unimute.boot.UnimuteEntry.versionString} 生成，
 *       只有那一处生成）；</li>
 *   <li>没有这条属性时（例如被别的启动器直接拉起）本地兜底：
 *       {@code Unimute <启动器版本> (<游戏版本>)}，启动器版本取 {@code minecraft.launcher.version}，
 *       游戏版本取调用方给的实参——两个都拿不到时才有明确标注的 {@code dev} / {@code unknown}。</li>
 * </ol>
 */
public final class ClientBrand {

    /** 引导链挂上的品牌属性名，与 {@code UnimuteEntry.BRAND_PROPERTY} 同一个字符串。 */
    public static final String BRAND_PROPERTY = "unimute.brand";

    /** 启动器版本属性名：版本 json 里那条，与 {@code UnimuteEntry.versionString} 读的是同一个。 */
    public static final String LAUNCHER_VERSION_PROPERTY = "minecraft.launcher.version";

    private ClientBrand() {}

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
        String launcherVersion = System.getProperty(LAUNCHER_VERSION_PROPERTY, "dev");
        if (launcherVersion == null || launcherVersion.isBlank()) {
            launcherVersion = "dev";
        }
        String version = gameVersion == null || gameVersion.isBlank() ? "unknown" : gameVersion;
        return "Unimute " + launcherVersion + " (" + version + ")";
    }
}
