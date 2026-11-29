package dev.unimute.host;

import java.util.List;

/**
 * Fabric 侧的垫片清单与自检。
 *
 * <p>Fabric 制品普遍写作 {@code implements net.fabricmc.api.ModInitializer}。按唯一主导原则，fabric-loader
 * 的 jar 只做参考数据、不进运行期 classpath，所以这些类型必须由我们提供。
 *
 * <p><b>为什么这里不再生成字节</b>：这些类型现在全部是<b>源码垫片</b>
 * （{@code src/main/java/net/fabricmc/**}），字节由 {@link HostClassLoader} 的垫片前缀路径直接从
 * 我们的编译产物取。此前本类用 ASM 在运行期再生成一份同名类型，于是同一个加载器里可能先出现
 * 「生成的那份」——而生成的那份把 {@code ClientModInitializer} 的方法名写成了 {@code onClientInitialize}
 * （上游是 {@code onInitializeClient}），模组按真名实现的方法因此不被认作接口实现。同一个名字两份定义、
 * 两份还不一样，是最难查的一种。
 *
 * <p>{@link #install()} 现在只做一件事：**核对每一个我们对外宣布的类型真的有字节**。宣布了却取不到，
 * 抛 {@code HOST_SHIM_BYTES_ABSENT}——那是构建缺文件，不是模组缺陷，不许静默。
 */
public final class FabricCompat {

    private static final String MOD_INITIALIZER = "net/fabricmc/api/ModInitializer";
    private static final String CLIENT_MOD_INITIALIZER = "net/fabricmc/api/ClientModInitializer";
    private static final String PRE_LAUNCH_ENTRYPOINT = "net/fabricmc/loader/api/entrypoint/PreLaunchEntrypoint";
    private static final String ENV_TYPE = "net/fabricmc/api/EnvType";
    private static final String ENVIRONMENT = "net/fabricmc/api/Environment";

    /** 宿主为 Fabric 制品提供的类型清单（内部名），顺序固定，供报告与预检共用。 */
    public static final List<String> SUPPLIED_TYPES =
            List.of(MOD_INITIALIZER, CLIENT_MOD_INITIALIZER, PRE_LAUNCH_ENTRYPOINT, ENV_TYPE, ENVIRONMENT);

    private FabricCompat() {}

    /**
     * 核对垫片是否都有字节。
     *
     * @return 核过的类型数（等于 {@link #SUPPLIED_TYPES} 的条数）
     * @throws IllegalStateException 某个对外宣布的类型在编译产物里取不到字节
     */
    public static int install() {
        for (String internal : SUPPLIED_TYPES) {
            if (HostClassLoader.shimBytes(internal).isEmpty()) {
                throw new IllegalStateException("HOST_SHIM_BYTES_ABSENT: 我们对外宣布提供 " + internal
                        + "，编译产物里却取不到它的字节——这是构建缺文件，不是模组缺陷");
            }
        }
        return SUPPLIED_TYPES.size();
    }
}
