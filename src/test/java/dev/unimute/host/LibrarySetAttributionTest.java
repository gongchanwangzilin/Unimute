package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 缺类时「是不是我们这一栏钉住的库少了」这条归因，两个方向都要钉住。
 *
 * <p>背景：真机产出过 {@code HOST_CLASS_ABSENT: com/electronwill/nightconfig/core/UnmodifiableConfig}，
 * 而读的人只有一句链接失败，看不出**我们少装了一个库**。L6 的
 * {@code PinnedLibraries.attributionFor} 按包前缀把类对回钉住的坐标，宿主侧把它并进归因行。
 *
 * <p>两条判据互为反证，缺一条都不算做完：
 *
 * <ol>
 *   <li><b>命中</b>：坐标、版本、期望 sha256、缺的类名、模组名都出现在同一行里；</li>
 *   <li><b>不命中</b>：不归这几份库管的类，归因行里**一个字符都不许**出现
 *       {@code LIBRARY_SET_MISSING}——否则所有缺类都会被说成「库没装」，那比不说更坏。</li>
 * </ol>
 */
class LibrarySetAttributionTest {

    /** JVM 在 {@code NoClassDefFoundError} 里给的是内部名（斜杠），归因行里印的是点分名——两边都要认。 */
    private static final String PINNED_CLASS_INTERNAL = "com/electronwill/nightconfig/core/UnmodifiableConfig";

    private static final String PINNED_CLASS_DOTTED = "com.electronwill.nightconfig.core.UnmodifiableConfig";

    private static final String NOT_PINNED_CLASS = "com/example/NotInAnyPinnedLibrary";

    @Test
    void missingPinnedLibraryClassNamesTheCoordinateVersionAndSha() {
        HostFailure failure = ModClassLoader.classifyLinkage(
                "solmaid",
                null,
                null,
                new NoClassDefFoundError(PINNED_CLASS_INTERNAL),
                "入口点 solmaid#init 的方法签名无法解析",
                List.of());

        String detail = failure.detail();
        assertTrue(detail.contains("LIBRARY_SET_MISSING"), "命中时必须写出「库少了」这一行：" + detail);
        assertTrue(detail.contains("nightconfig=3.6.4"), "版本要写出来，读的人才知道该装哪一版：" + detail);
        assertTrue(
                detail.contains("coordinate=com.electronwill.night-config:core"),
                "坐标要写出来，玩家才能照着装：" + detail);
        assertTrue(detail.contains("expected.sha256="), "期望 sha256 要写出来，才能分辨装错版本：" + detail);
        assertTrue(detail.contains(PINNED_CLASS_DOTTED), "缺的是哪个类要写出来（归因行里用点分名）：" + detail);
        assertTrue(detail.contains("mod=solmaid"), "同一条归因行里要带模组名，读者才知道去问谁：" + detail);
    }

    @Test
    void classOutsideThePinnedLibrariesKeepsTheOriginalAttribution() {
        HostFailure failure = ModClassLoader.classifyLinkage(
                "solmaid",
                null,
                null,
                new NoClassDefFoundError(NOT_PINNED_CLASS),
                "入口点 solmaid#init 的方法签名无法解析",
                List.of());

        String detail = failure.detail();
        assertTrue(detail.contains("缺少类型"), "原来的归因路径必须还在：" + detail);
        assertFalse(
                detail.contains("LIBRARY_SET_MISSING"),
                "不归这几份库管的类不许被套上「库没装」——那会把所有缺类都说成同一个原因：" + detail);
    }
}
