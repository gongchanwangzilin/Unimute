package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.ir.UmIr;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 运行期按官方名取类：四档结局各自可由一条真实输入触发，且「我们没取到」与「宿主里没有」不共用一个出口。
 *
 * <p>这组用例存在的理由是一次真实事故：垫片用官方名 {@code net/minecraft/server/MinecraftServer}
 * 去 {@code Class.forName}，运行期游戏只有 {@code net/minecraft/class_1132}，于是六个服务端生命周期事件
 * 与命令源栈的监听器全部收到一个标记串。失败不是崩溃，是静默少功能——所以这里钉的是「问错命名空间的名字
 * 会被桥接过去」，以及「桥接不了的时候必须说出是哪一档」。
 */
class HostClassBridgeTest {

    private static final String CANONICAL = "dev/unimute/ir/UmIr";
    private static final String OFFICIAL = "net/minecraft/server/MinecraftServer";
    private static final String ABSENT_INTERMEDIARY = "net/minecraft/class_9999";

    @Test
    void officialSpellingReceivesTheMidnamedClassThatExists(@TempDir Path directory) throws IOException {
        ClassLoader loader = getClass().getClassLoader();

        HostClassBridge.Loaded.Present present = assertInstanceOf(
                HostClassBridge.Loaded.Present.class,
                HostClassBridge.over(view(directory, true)).load(loader, OFFICIAL),
                "官方名必须解析到索引里的那一条，而不是靠 Class.forName 撞运气");

        assertEquals(CANONICAL, present.internalName(), "答案是索引条目键（内部名），不是提问时的写法");
        assertEquals("mojmap", present.spelling(), "spelling 记的是提问用的那套写法");
        assertSame(UmIr.class, present.type(), "加载出来的必须是那个真类");
    }

    @Test
    void theSameClassUnderItsOwnSpellingIsPresentNotAbsent(@TempDir Path directory) throws IOException {
        HostClassBridge.Loaded.Present present = assertInstanceOf(
                HostClassBridge.Loaded.Present.class,
                HostClassBridge.over(view(directory, true)).load(getClass().getClassLoader(), CANONICAL),
                "同名（identity）是成功的一档，不是缺席");

        assertEquals(CANONICAL, present.internalName());
        assertSame(UmIr.class, present.type());
    }

    @Test
    void intermediarySpellingMissingFromACompleteIndexIsAnAbsentWithEvidence(@TempDir Path directory) throws IOException {
        assertInstanceOf(
                HostClassBridge.Loaded.Absent.class,
                HostClassBridge.over(view(directory, true)).load(getClass().getClassLoader(), ABSENT_INTERMEDIARY),
                "intermediary 拼写本身就是索引里可能的键，它查不到只能是宿主里真的没有");
    }

    @Test
    void withoutAnAliasTableAnOfficialNameCannotBeAnsweredAndSaysSo(@TempDir Path directory) throws IOException {
        HostClassBridge.Loaded.Uncovered uncovered = assertInstanceOf(
                HostClassBridge.Loaded.Uncovered.class,
                HostClassBridge.over(view(directory, false)).load(getClass().getClassLoader(), OFFICIAL),
                "没有别名表时官方名查不到，是「我们没取到」，不许写成「宿主里没有」");

        assertTrue(uncovered.reason().contains("投影"), "答不了的理由要指到缺哪一层: " + uncovered.reason());
    }

    @Test
    void anEmptyIndexIsUncoveredRatherThanAbsent(@TempDir Path directory) throws IOException {
        HostClassIndex empty = HostClassIndex.ofLoadedClasses(
                "fixture", directory.resolve("empty.jar"), Set.of(), name -> null);
        HostClassView view = LoadedHostClasses.of(Map.of(), empty, Optional.empty());

        HostClassBridge.Loaded.Uncovered uncovered = assertInstanceOf(
                HostClassBridge.Loaded.Uncovered.class,
                HostClassBridge.over(view).load(getClass().getClassLoader(), CANONICAL),
                "索引一条条目都没有时，任何「查不到」都只能记「我们没建出视图」");

        assertTrue(uncovered.reason().contains("索引"), uncovered.reason());
    }

    @Test
    void aPresentAnswerThatTheLoaderCannotLoadIsADefectNotASilentFallback(@TempDir Path directory) throws IOException {
        ClassLoader isolated = new ClassLoader(null) {};

        HostClassUnloadable defect = assertThrows(
                HostClassUnloadable.class,
                () -> HostClassBridge.over(view(directory, true)).load(isolated, OFFICIAL),
                "视图说在、加载器里没有：这是加载器缺陷，不许退回标记串让监听器收到 String");

        assertTrue(defect.getMessage().contains(HostClassUnloadable.CODE), "诊断行要带码: " + defect.getMessage());
        assertEquals(OFFICIAL, defect.requested(), "证据要带提问用的名字");
        assertEquals(CANONICAL, defect.internalName(), "证据要带视图答出来的内部名");
        assertEquals("mojmap", defect.spelling());
        assertTrue(defect.loader().contains("HostClassBridgeTest"), "证据要带那个加载器: " + defect.loader());
        assertTrue(defect.evidence().contains("requested=" + OFFICIAL), defect.evidence());
        assertTrue(defect.evidence().contains("resolved=" + CANONICAL), defect.evidence());
        assertInstanceOf(java.lang.ClassNotFoundException.class, defect.getCause(), "原始异常不许被吞掉");
    }

    private static HostClassView view(Path directory, boolean withAliases) throws IOException {
        byte[] bytes = bytesOf(CANONICAL);
        HostClassIndex index = HostClassIndex.ofLoadedClasses(
                "fixture",
                directory.resolve("fixture.jar"),
                Set.of(CANONICAL),
                name -> name.equals(CANONICAL) ? bytes : null);
        if (withAliases) {
            Path tsv = directory.resolve("type-alias.tsv");
            Files.writeString(tsv, OFFICIAL + "\t" + CANONICAL + "\n", StandardCharsets.UTF_8);
            index = index.answering(HostTypeAliases.ofMojmapTsv(tsv));
        }
        return LoadedHostClasses.of(Map.of(CANONICAL, bytes), index, Optional.empty());
    }

    private static byte[] bytesOf(String internalName) {
        try (InputStream in = HostClassBridgeTest.class.getResourceAsStream("/" + internalName + ".class")) {
            if (in == null) {
                throw new IllegalStateException("测试取不到自己的类字节: " + internalName);
            }
            return in.readAllBytes();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
