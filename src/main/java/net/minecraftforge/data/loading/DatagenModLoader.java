package net.minecraftforge.data.loading;

import java.io.File;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Set;

/**
 * 对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.data.loading.DatagenModLoader}。
 *
 * <p><b>这个类是「由我们作答」而不是普通垫片</b>：它回答的是「现在是不是在跑数据生成」。
 * 我们不提供 datagen 阶段，所以答案是真值且永远是 {@code false}——**这不是占位值，是真话**。
 *
 * <p><b>两类必须分开</b>（模组按它们走不同的代码路径）：
 * <ol>
 *   <li>{@link #isRunningDataGen()} —— 我们能如实回答，回 {@code false}；create 在构造期就会问它，
 *       抛出去等于把它当场打死，而那是个正常问题。</li>
 *   <li>{@link #begin} —— 这是「做一件我们没做的事」（拉起 datagen 运行），必须抛并留痕：
 *       回一个假的成功，等于告诉模组「datagen 跑完了」，它会以为数据生成过。</li>
 * </ol>
 *
 * <p>模组若登记了 {@code GatherDataEvent} 的处理器，那件事另记在
 * {@code net.minecraftforge.data.event.GatherDataEvent} 上（我们不派发那个事件）。
 */
public class DatagenModLoader {

    /**
     * datagen 运行没被实现：{@link #begin} 的唯一结局。
     *
     * <p>字面值只在 {@code dev.unimute.failure.HostCodes} 定义一次，与 {@code ModelProvider#DATAGEN_UNSUPPORTED}
     * 同值——「datagen 我们没做」是同一件事，两枚码会让报表把它拆成两栏，谁都不像是主因。
     */
    public static final String UNSUPPORTED = dev.unimute.failure.HostCodes.DATAGEN_PROVIDERS_UNSUPPORTED;

    /** 上游有公开构造器（类不是工具类形态），照抄。 */
    public DatagenModLoader() {}

    /**
     * 我们是不是在跑数据生成：**否**，永远。
     *
     * <p>我们不提供 datagen 阶段，所以这是如实回答。绝不能改成「先抛再看」——
     * 模组在初始化期就会问它，抛出去会让正常模组当场死掉，而它只是个是非问题。
     */
    public static boolean isRunningDataGen() {
        return false;
    }

    /**
     * 拉起一次 datagen 运行：**我们没做这件事**，抛并带码。
     *
     * <p>参数照上游原文列全（12 个），是为了让「我们拒不接受这件事」与「上游有这么一件事」
     * 在签名上对得上——少一个参数，模组的调用点在链接期就是 {@code NoSuchMethodError}，
     * 那会看起来像我们的链接坏了，而不是我们没实现 datagen。
     */
    public static void begin(Set<String> mods, Path path, Collection<Path> inputs, Collection<Path> existingPacks,
            Set<String> existingMods, boolean isFlat, boolean validate, boolean includeClient, boolean includeServer,
            boolean includeDev, boolean includeReports, String cacheDirectory, File outputDirectory) {
        throw new UnsupportedOperationException(UNSUPPORTED + ": 本加载器不提供 datagen 阶段（模组 " + mods
                + " 请求输出到 " + path + "）；isRunningDataGen() 一直答 false，这条调用本身就是一次不可能发生的请求");
    }
}
