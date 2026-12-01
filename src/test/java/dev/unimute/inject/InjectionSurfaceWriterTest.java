package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.host.arbitration.InjectionSurface;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@link InjectionSurfaceWriter}：写出来的东西必须<b>被真正的读者读得懂</b>。
 *
 * <p>读者是 {@code host/arbitration/InjectionSurface#load}。只断言「文件存在、键对了」证明不了这件事——
 * 键名差一个字母，读者那边照样解析成功、只是条目为零，而仲裁会把全局影响判成「没有重叠」。
 * 所以这里直接让读者解析回来，比它报出来的改写面与写进去的是同一份。
 */
class InjectionSurfaceWriterTest {

    @Test
    void theRealReaderSeesTheSameRewritesWeWrote(@TempDir Path directory) {
        InjectionSurfaceWriter.Result result = InjectionSurfaceWriter.write(directory, List.of(
                new InjectionSurfaceWriter.ArtifactSurface("create-1.20.1-6.0.8.jar", List.of("create"),
                        List.of(
                                new InjectionSurfaceWriter.PlanRef("net/minecraft/class_761#method_3252()V", "INJECT"),
                                new InjectionSurfaceWriter.PlanRef("net/minecraft/class_2248#method_9564()V", "REDIRECT"))),
                new InjectionSurfaceWriter.ArtifactSurface("sodium.jar", List.of("sodium"),
                        List.of(new InjectionSurfaceWriter.PlanRef("net/minecraft/class_761#method_3252()V", "INJECT")))));

        assertTrue(result.written(), "给了目录就该写出来：" + result.reason());
        assertEquals(2, result.surfaces());
        assertEquals(3, result.rewrites());

        List<String> notes = new ArrayList<>();
        Map<String, InjectionSurface.Surface> read = InjectionSurface.load(directory, notes);
        assertEquals(2, read.size(), "读者按制品聚合，写了两件就该读到两件；notes=" + notes);
        // 读者对「没有引用面」一定会留一行——那是它的自述，不是错误。除它之外不许有别的话：
        // 出现 injection-surface-malformed / absent / duplicate 就说明我们写出去的东西它没读懂。
        for (String note : notes) {
            assertTrue(note.startsWith("injection-surface-no-references"),
                    "读者读出了我们没有预料到的问题：" + note);
        }

        InjectionSurface.Surface create = read.get("create-1.20.1-6.0.8.jar");
        assertEquals(2, InjectionSurface.rewriteCount(read, "create-1.20.1-6.0.8.jar"),
                "create 那件的两条改写必须原样被读到");
        assertTrue(create.rewriteTargets().contains("net/minecraft/class_761#method_3252()V"),
                "落点串必须是读者比对用的那个形态：" + create.rewriteTargets());
        assertFalse(create.hasReferences(), "我们只写改写面：读者据此把结论标成 rewrites-only，"
                + "写成「有引用面但空」会把 basis 报成 rewrites+references");
    }

    @Test
    void noDirectoryWritesNothingAndSaysSo(@TempDir Path directory) {
        InjectionSurfaceWriter.Result result = InjectionSurfaceWriter.write(null, List.of(
                new InjectionSurfaceWriter.ArtifactSurface("a.jar", List.of(), List.of())));
        assertFalse(result.written(), "没有目录就不写");
        assertTrue(result.reason().contains("unchecked"), "理由里要写出后果：" + result.reason());
    }

    @Test
    void artifactNameCannotEscapeTheDirectory(@TempDir Path directory) {
        InjectionSurfaceWriter.Result result = InjectionSurfaceWriter.write(directory, List.of(
                new InjectionSurfaceWriter.ArtifactSurface("../../etc/passwd", List.of(),
                        List.of(new InjectionSurfaceWriter.PlanRef("net/minecraft/class_1#m()V", "INJECT")))));
        assertTrue(result.written());
        assertEquals(directory, result.file().getParent(), "制品名只当文件名用，不许带路径成分");
    }
}
