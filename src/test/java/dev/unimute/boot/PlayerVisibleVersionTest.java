package dev.unimute.boot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Locale;
import org.junit.jupiter.api.Test;

/**
 * 玩家能看见的版本串：只允许出现能解释自己的标识。
 *
 * <p>实测事故：窗口标题是 {@code Unimute 0.1.0-round13 (1.20.1)}。{@code round13} 是我们的迭代轮次，
 * 玩家读不懂、也无法据此判断拿到的是哪一版，只会以为我们在发测试版。内部轮次留在 {@code records/roundN/}，
 * 不进玩家可见的字符串——与「版本表每个数字要能说出依据」是同一条规矩。
 *
 * <p>「不许出现」的判据要拦得住**下一次**换名字：只写死排除 {@code round} 一个词，下一个人改用
 * {@code beta13}、{@code layer6} 就又漏了。所以这里同时断言**形态**（版本号 + 可选的发布标记）
 * 与**具体词**（内部代号），形态管住将来，具体词管住现在。
 */
class PlayerVisibleVersionTest {

    /** 版本号形态：{@code 主.次.修订}，可选一个 {@code -小写标记}（如 {@code -dev}）。 */
    private static final String PLAYER_READABLE = "^[0-9]+\\.[0-9]+\\.[0-9]+(-[a-z][a-z0-9.]*)?$";

    @Test
    void launcherVersionIsAPlayerReadableVersionNumber() {
        String version = CommandPlanner.LAUNCHER_VERSION;
        assertTrue(version.matches(PLAYER_READABLE),
                "版本串必须是「主.次.修订」加可选小写标记，实际是 " + version);
        String lower = version.toLowerCase(Locale.ROOT);
        for (String internal : new String[] {"round", "layer", "internal", "probe"}) {
            assertFalse(lower.contains(internal),
                    "版本串里出现了内部代号 " + internal + "：" + version);
        }
    }

    @Test
    void versionStringShowsOnlyTheLauncherVersionAndTheVanillaVersion() {
        String previous = System.getProperty("minecraft.launcher.version");
        try {
            System.setProperty("minecraft.launcher.version", CommandPlanner.LAUNCHER_VERSION);
            String text = UnimuteEntry.versionString(new String[] {
                    "--username", "Player", "--version", "1.20.1", "--gameDir", "run"});
            // 构建戳跟在同一处（` · 55a81f89`）：`e92ab4c93` 之后版本串尾部多这一截，
            // 这条断言停在加戳之前，比代码旧，所以按「基础串 + 同一个后缀」重写。
            assertEquals("Unimute " + CommandPlanner.LAUNCHER_VERSION + " (1.20.1)" + BuildStamp.titleSuffix(), text);
            assertFalse(text.toLowerCase(Locale.ROOT).contains("round"),
                    "渲染出来的版本串里出现了内部轮次：" + text);
            // 戳只许是短 sha：分支名（`round19/integration` 这类）一旦跟上去，
            // 内部轮次就又从尾部漏回玩家眼皮底下。
            assertFalse(BuildStamp.titleSuffix().contains("/"),
                    "构建戳里带了分支名，内部轮次会漏进玩家可见串：" + BuildStamp.titleSuffix());
        } finally {
            if (previous == null) {
                System.clearProperty("minecraft.launcher.version");
            } else {
                System.setProperty("minecraft.launcher.version", previous);
            }
        }
    }

    /**
     * 版本串只有一个来源：{@code VersionMerge} 给版本 json 填的占位值也取自同一个常量。
     * 两处各写一个字面量，先改一处就会出现「窗口标题写着 A、命令行里是 B」——玩家看到的是 A，
     * 我们排查时读的是 B。
     */
    @Test
    void versionMergeUsesTheSameConstant() throws Exception {
        var field = CommandPlanner.class.getField("LAUNCHER_VERSION");
        String constant = (String) field.get(null);
        String source = java.nio.file.Files.readString(
                java.nio.file.Path.of("src/main/java/dev/unimute/boot/launcher/VersionMerge.java"));
        assertTrue(source.contains("CommandPlanner.LAUNCHER_VERSION"),
                "VersionMerge 自己写了一份版本字面量，应改为引用 CommandPlanner.LAUNCHER_VERSION");
        assertFalse(source.contains("\"" + constant + "\""),
                "VersionMerge 里又出现了一份版本字面量 " + constant);
    }
}
