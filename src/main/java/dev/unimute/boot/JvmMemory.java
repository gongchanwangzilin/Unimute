package dev.unimute.boot;

import java.util.List;
import java.util.regex.Pattern;

/**
 * 子 JVM 的内存上限：引导链显式给出，不让 JVM 按「物理内存的 1/4」自己挑。
 *
 * <p>1.20.1 的版本 json 不带 {@code -Xmx}（官方启动器是用户设置填的），所以「什么都不写」等于把堆大小交给
 * 运行时默认值。在 16 GB 机器上与其它 JVM 并存时，默认堆会把 {@code mmap} 打到 native OOM
 * （实测：{@code insufficient memory ... Failed to commit metaspace}，进程在 0.6 秒就死）。
 *
 * <p>两个值都只做<b>格式</b>校验：{@code <正整数><m|M|g|G>}。写错就是拒绝，不退化成默认值——
 * 一个静默生效的默认内存会让「我明明指定了 8G」变成查不出来的谜案。
 */
public final class JvmMemory {

    /** 默认堆上限：1.20.1 客户端在这个量级上能进主界面，且与同机其它 JVM 共存。 */
    public static final String DEFAULT_MAX_HEAP = "2G";

    /** 默认元空间上限：Forge 47.x 的类转换在 512 MB 内完成。 */
    public static final String DEFAULT_METASPACE = "512m";

    private static final Pattern SIZE = Pattern.compile("[1-9][0-9]*[mMgG]");

    private JvmMemory() {}

    /** 拼出追加到 {@code arguments.jvm} 尾部的两条参数。 */
    public static List<String> arguments(String maxHeap, String metaspace) {
        return List.of("-Xmx" + requireSize("max-heap", maxHeap), "-XX:MaxMetaspaceSize=" + requireSize("metaspace", metaspace));
    }

    /** 缺值走 {@code BootRefusal} 而不是 NPE：detail 点名是哪个选项、收到什么。 */
    private static String requireSize(String option, String value) {
        if (value == null) {
            throw BootRefusal.refuse(BootCode.USAGE, "缺少内存选项 --" + option + " 的值");
        }
        if (!SIZE.matcher(value).matches()) {
            throw BootRefusal.refuse(BootCode.USAGE,
                    "--" + option + " 只接受 <正整数><m|g> 形式的内存大小，收到: " + value);
        }
        return value;
    }
}
