package dev.unimute.inject.upstream;

/**
 * 上游证据的坐标：仓库 + commit + {@code 文件:行}。
 *
 * <p>clone 方式（不要更深的克隆，也不要放仓库里）：
 *
 * <pre>
 * git clone --depth 1 https://github.com/SpongePowered/Mixin.git ~/.capy/work/upstream/Mixin
 * git -C ~/.capy/work/upstream/Mixin rev-parse HEAD   # = {@link #COMMIT}
 * </pre>
 *
 * <p>本文件不复制上游代码，只记坐标：报告里的每条上游结论都能照坐标回去读原文。上游仓库自身没有
 * {@code src/test/**} 语料（测试套件在独立仓），所以夹具用的是上游 {@code At} 词表与注解元素原文 +
 * 仓内既有夹具的宿主形状，而不是「照抄某个 test 文件」。
 */
final class UpstreamFacts {

    /** {@code git rev-parse HEAD}（clone --depth 1，2026-11-29 取）。这是 master，0.8.7 世代。 */
    static final String COMMIT = "4053421aa10aaac6127d969028a29c94fe3054f6";

    /**
     * {@code SpongePowered/Mixin} 标签 {@code 0.8.5} 的 HEAD：**1.20.1 生产环境实际跑的那一代**
     * （Forge / NeoForge / fabric-loader ≤0.15 都带 0.8.5）。注入次序这类结论必须按它核，
     * 不能拿 master 的相位数值代替——两代在「有没有分相」上不是一回事。
     */
    static final String COMMIT_085 = "155314e6e91465dad727e621a569906a410cd6f4";

    private static final String ROOT = "SpongePowered/Mixin@4053421 ";
    private static final String INJ = "src/main/java/org/spongepowered/asm/mixin/injection/";
    private static final String PTS = INJ + "points/";
    private static final String MOD = INJ + "modify/";
    private static final String INV = INJ + "invoke/";
    private static final String CB = INJ + "callback/";
    private static final String STRUCT = INJ + "struct/";
    private static final String TR = "src/main/java/org/spongepowered/asm/mixin/transformer/";

    private UpstreamFacts() {}

    static String inj(String file, int line) {
        return ROOT + INJ + file + ":" + line;
    }

    static String points(String file, int line) {
        return ROOT + PTS + file + ":" + line;
    }

    static String modify(String file, int line) {
        return ROOT + MOD + file + ":" + line;
    }

    static String invoke(String file, int line) {
        return ROOT + INV + file + ":" + line;
    }

    static String callback(String file, int line) {
        return ROOT + CB + file + ":" + line;
    }

    static String struct(String file, int line) {
        return ROOT + STRUCT + file + ":" + line;
    }

    /** 0.8.5 标签下的 {@code transformer/} 坐标。 */
    static String v085(String file, int line) {
        return "SpongePowered/Mixin@155314e6 " + TR + file + ":" + line;
    }

    static String transform(String file, int line) {
        return ROOT + TR + file + ":" + line;
    }

    static String api(String file, int line) {
        return ROOT + "src/main/java/org/spongepowered/asm/mixin/" + file + ":" + line;
    }
}
