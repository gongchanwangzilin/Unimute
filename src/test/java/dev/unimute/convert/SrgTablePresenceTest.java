package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 随仓的 SRG 表必须能被加载器找到。
 *
 * <p>为什么这条要单独钉：{@code SrgMapping.shared()} 为空时，所有 SRG 形态的 refmap 条目都投影不了，
 * 下游会把它们报成「成员不存在」——那是我们的视野缺口被算到制品头上。而这批表是<b>随仓</b>的
 * （{@code libs/maps/}，十个文件都在 git 里），所以「找不到」只可能是加载路径的问题，不是数据没带。
 *
 * <p>失败时把 {@link SrgMapping#layoutRoots()} 原样打出来：找不到就说是从哪个工作目录开始、往上找了几层，
 * 而不是让人再猜一次「是不是表不在」。
 */
class SrgTablePresenceTest {

    @Test
    void repositoryRootPropertyIsTheFirstRootTried(@TempDir Path unrelated) {
        String previous = System.getProperty("unimute.repoRoot");
        try {
            System.setProperty("unimute.repoRoot", unrelated.toString());
            List<Path> roots = SrgMapping.layoutRoots();
            assertEquals(
                    unrelated.toAbsolutePath(),
                    roots.get(0),
                    () -> "构建系统转发的 unimute.repoRoot 必须是第一个候选根，否则换工作目录后随仓表就找不到: " + roots);
            assertTrue(roots.size() > 1, () -> "属性之外仍要保留「CWD 往上」那几层，两路都试: " + roots);
        } finally {
            if (previous == null) {
                System.clearProperty("unimute.repoRoot");
            } else {
                System.setProperty("unimute.repoRoot", previous);
            }
        }
    }

    @Test
    void repositorySrgTablesAreReachableFromTheTestWorkingDirectory() {
        assertTrue(
                SrgMapping.shared().isPresent(),
                () -> "随仓的 libs/maps 里的 SRG 表没被找到：工作目录及其上 6 层都试过了 "
                        + SrgMapping.layoutRoots()
                        + "；这一步为空时所有 SRG 形态的选择器都会被下游报成「成员不存在」");
    }
}
