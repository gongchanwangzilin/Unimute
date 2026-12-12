package net.minecraftforge.common.util;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Optional;
import net.minecraftforge.fml.LogicalSide;
import org.junit.jupiter.api.Test;

/**
 * {@code CLIENTWORLD} 的两个侧面照上游字节码：服务端恒为空、客户端侧在还没进世界时抛。
 *
 * <p><b>这条用例不碰 {@code Minecraft} 实例</b>：它要走的两条路一条根本不读供应商（服务端侧直接给空 Optional）、
 * 一条在供应商为 null 时就抛，所以不需要把客户端主类拉起来。想验「进世界后取到 level」那半条，得要真的
 * 客户端跑起来——那是引导链的事，不在这个源集里假装。
 *
 * <p><b>为什么无状态的前提成立</b>：仓内没有任何一处调 {@code setClient}（那是加载器启动时的事），
 * 所以这里的 {@code client} 字段恒为 null；将来若有人在本进程里先设过，这条用例会红——那时候应该改成
 * 显式保存/恢复，而不是把断言放宽。
 */
class LogicalSidedProviderTest {

    @Test
    void clientWorldOnServerSideIsAlwaysEmpty() {
        assertSame(Optional.empty(), LogicalSidedProvider.CLIENTWORLD.get(LogicalSide.SERVER),
                "服务端侧上游给的就是 Optional.empty()，不是当前世界");
    }

    @Test
    void clientWorldOnClientSideThrowsBeforeTheLoaderInstallsTheClient() {
        assertThrows(NullPointerException.class,
                () -> LogicalSidedProvider.CLIENTWORLD.get(LogicalSide.CLIENT),
                "没设过供应商时上游就是 NPE（Optional.of 在 null level 上也抛）——这是上游形态，不许我们改成给空");
    }
}
