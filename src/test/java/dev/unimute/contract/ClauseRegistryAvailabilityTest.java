package dev.unimute.contract;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/**
 * 条款表「取不到」这一档必须是**可选**的，不能把一条真实的制品级拒绝换成加载器错。
 *
 * <p>事故形态：打包启动里游戏进程的工作目录是沙箱，`ClauseRegistry.resolveRepositoryRoot` 只从工作目录
 * 向上找，于是任何一次「模组入口点失败」最后都以「找不到仓库根目录」告终——真正的失败被永久吞掉。
 * 修法两件：仓库根多一档「从代码来源向上」；条款表取不到时只记一条缺口，拒绝记录照旧构造。
 */
class ClauseRegistryAvailabilityTest {

    @Test
    void repositoryRootResolvesFromSomewhereInTheTree() {
        Path root = ClauseRegistry.resolveRepositoryRoot();
        assertTrue(
                Files.isRegularFile(root.resolve("contracts/clauses.json")),
                "解出来的仓库根必须真的含条款表: " + root);
    }

    @Test
    void registryIsAvailableHereSoTheStrictPathStaysStrict() {
        assertTrue(ClauseRegistry.tryGetInstance().isPresent(), "在仓库树里跑时条款表必须拿得到");
        assertFalse(
                ClauseRegistry.tryGetInstance().get().clauses().isEmpty(),
                "拿到了登记表就必须真有条款——空表是「取到了一份假表」");
        assertTrue(
                ClauseRegistry.unavailableGaps().isEmpty(),
                "拿得到条款表时不许留下「取不到」的缺口: " + ClauseRegistry.unavailableGaps());
    }
}
