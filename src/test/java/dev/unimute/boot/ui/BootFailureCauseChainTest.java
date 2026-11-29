package dev.unimute.boot.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 首帧必须走到原因链最深处——这条判据的存在理由是一条裁定：**模组的类初始化失败不许穿到 {@code Main.main}**，
 * 只能作为能力缺口记进台账。
 *
 * <p>裁定要能执行，前提是日志分得清两种失败：外层 {@code ExceptionInInitializerError: 某某初始化失败}
 * 与最内层 {@code NoClassDefFoundError: …/VertexSorters}。只印一层时，这两种在日志上长得一模一样：
 * 同一个现象、两种归因，一条记缺口、一条记崩溃，裁定就成了空话。
 */
class BootFailureCauseChainTest {

    private static NoClassDefFoundError missingType(String internalName) {
        return new NoClassDefFoundError("Could not initialize class " + internalName);
    }

    @Test
    void everyLayerOfTheCauseChainIsPrinted() {
        NoClassDefFoundError deepest = missingType("net/minecraft/class_1234$VertexSorters");
        IllegalStateException middle = new IllegalStateException("注入阶段失败", deepest);
        ExceptionInInitializerError outer = new ExceptionInInitializerError(middle);

        String frame = BootFailure.firstFrame(outer, "明细");

        assertTrue(frame.startsWith("java.lang.ExceptionInInitializerError"), frame);
        assertTrue(frame.contains("Caused by: java.lang.IllegalStateException: 注入阶段失败"), frame);
        assertTrue(frame.contains("Caused by: java.lang.NoClassDefFoundError: Could not initialize class "
                + "net/minecraft/class_1234$VertexSorters"), "最内层必须完整出现（它能直接指出失败的类）：" + frame);
        assertTrue(frame.lastIndexOf("NoClassDefFoundError") > frame.lastIndexOf("IllegalStateException"),
                "最内层要在最后：外层是「谁失败了」，最内层是「为什么」：" + frame);
    }

    @Test
    void aLongChainLosesNoLayer() {
        Throwable chain = new NoClassDefFoundError("layer-5");
        for (int layer = 4; layer >= 0; layer--) {
            chain = new IllegalStateException("layer-" + layer, chain);
        }

        String frame = BootFailure.firstFrame(chain, "明细");

        for (int layer = 0; layer <= 5; layer++) {
            assertTrue(frame.contains("layer-" + layer), "第 " + layer + " 层没有出现：" + frame);
        }
        assertEquals(5, countOccurrences(frame, "Caused by:"), "六层链应当有五个 Caused by：" + frame);
    }

    @Test
    void deepestLineIsTheInnermostAndStaysOneLine() {
        NoClassDefFoundError deepest = missingType("net/minecraft/class_9999");
        ExceptionInInitializerError outer = new ExceptionInInitializerError(new IllegalStateException("外层理由", deepest));

        String line = BootFailure.deepestLine(outer, "明细");

        assertTrue(line.contains("NoClassDefFoundError"), "机器读的那行必须是失败类型本身：" + line);
        assertTrue(line.contains("net/minecraft/class_9999"), "它要能直接指出缺失的类名：" + line);
        assertFalse(line.contains("外层理由"), "外层理由两种失败共用，出现在这里等于没归因：" + line);
        assertFalse(line.contains("\n"), "机器读的那行必须是**一行**：" + line);
    }

    @Test
    void deepestLineFallsBackToTheFirstDetailRow() {
        String line = BootFailure.deepestLine(null, "java.lang.VerifyError: aaload\n第二行证据");

        assertEquals("java.lang.VerifyError: aaload", line);
    }

    @Test
    void aCauseCycleStopsWithEvidenceInsteadOfHanging() {
        IllegalStateException first = new IllegalStateException("first");
        IllegalStateException second = new IllegalStateException("second", first);
        first.initCause(second);

        List<Throwable> chain = BootFailure.causeChain(first);
        String frame = BootFailure.firstFrame(first, "明细");

        assertEquals(2, chain.size(), "循环引用必须截断成两段：" + chain);
        assertTrue(frame.contains("循环引用"), "截断要留痕，不许静默停下：" + frame);
    }

    private static int countOccurrences(String text, String needle) {
        int count = 0;
        int at = text.indexOf(needle);
        while (at >= 0) {
            count++;
            at = text.indexOf(needle, at + needle.length());
        }
        return count;
    }
}
