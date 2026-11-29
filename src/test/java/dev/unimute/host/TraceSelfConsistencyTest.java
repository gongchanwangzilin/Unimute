package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.CrashDiagnostic;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 放行前的 trace 自检不过时，结局必须是「加载器崩了」，不是「制品被拒绝」。
 *
 * <p>为什么这条必须有：闸门原先经 {@code Refusals.capabilityGap} 出去、动作是拒绝放行，于是一件正常制品
 * （appleskin）被判死，判决行指着模组，而真相是我们自己生成的 trace 没成立。退出码 {@code EXIT_REFUSED}=1
 * 与 JVM 未捕获异常默认退出码同数，所以「三项同看」那条判据存在的全部理由就是：**制品级拒绝与加载器崩溃
 * 在退出码和判决行两个维度都必须分得开**。
 */
class TraceSelfConsistencyTest {

    @Test
    void aSelfConsistentTracePassesThrough() {
        assertDoesNotThrow(() -> LoaderMain.requireSelfConsistentTrace(List.of()));
    }

    /**
     * 自相矛盾的 trace：抛 {@link IllegalStateException}，消息里必须带 {@code INTERNAL_DEFECT}。
     *
     * <p>制品没有被标成 REFUSED 是结构性的：这个方法只有两种结局——正常返回，或抛。它<b>不可能</b>
     * 产出拒绝记录，也就没有把制品判死的路径。
     */
    @Test
    void aSelfContradictingTraceCrashesAsAnInternalDefect() {
        List<String> problems = List.of("inputs 不能为空（本次放行了 1 件制品）");

        IllegalStateException thrown =
                assertThrows(IllegalStateException.class,
                        () -> LoaderMain.requireSelfConsistentTrace(problems));

        assertTrue(thrown.getMessage().contains(CrashDiagnostic.CODE),
                "崩塌码必须是 INTERNAL_DEFECT，实际: " + thrown.getMessage());
        assertTrue(thrown.getMessage().contains("inputs 不能为空"),
                "诊断必须带上那条判据原文，实际: " + thrown.getMessage());
    }
}
