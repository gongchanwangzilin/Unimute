package dev.unimute.semantic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.contract.ClauseRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * 形状档案（{@code semantic/shape/<版本>/<族>.json}）**不进运行期资源**，但测试仍然读得到。
 *
 * <p>为什么要有这一条：审计实测这个包与它的三份数据在 {@code src/main} 里零运行期消费者
 * （只有 {@code BlockRegistrationAcrossLoadersTest} 在调），而它们随发行件一起发货。发出去的每一份
 * 资源都要有人读，否则「这个能力存在」在发行件里就是一句没人验证的声明。
 *
 * <p>两个方向都钉：
 * <ul>
 *   <li><b>不发</b>：{@code src/main/resources/semantic/shape} 下不许有任何 {@code .json}（发行件只打 main 资源）；</li>
 *   <li><b>不丢</b>：数据仍在仓里、仍可解析——三条档案各在测试资源里读得出来，且 {@link ShapeCatalog} 的两态
 *       （在 → 有；不在 → 空）都成立，读不懂则抛。</li>
 * </ul>
 *
 * <p>发行件那一侧（dist jar 里 {@code semantic/shape} 条目数必须为 0）由
 * {@code scripts/check-dist-has-no-shape-assets.sh} 在拿到产物后钉住——单测里没有那个 jar，不能假装验过。
 */
class ShapeAssetsAreTestOnlyTest {

    private static final Path REPOSITORY_ROOT = ClauseRegistry.resolveRepositoryRoot();

    private static final Path RUNTIME_SHAPE_ROOT = REPOSITORY_ROOT.resolve("src/main/resources/semantic/shape");

    private static final Path TEST_SHAPE_ROOT = REPOSITORY_ROOT.resolve("src/test/resources/semantic/shape");

    /** 三份档案的（版本, 族）：搬走之前它们的路径就是这三条，名单写死以免「搬漏一份」看起来像「本来就没有」。 */
    private static final List<String[]> SHAPES = List.of(
            new String[] {"1.20.1", "fabric"},
            new String[] {"1.20.1", "forge"},
            new String[] {"1.21.1", "neoforge"});

    @Test
    void runtimeResourcesCarryNoShapeAssets() throws IOException {
        if (!Files.isDirectory(RUNTIME_SHAPE_ROOT)) {
            return;
        }
        try (Stream<Path> files = Files.walk(RUNTIME_SHAPE_ROOT)) {
            List<Path> json = files.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".json"))
                    .toList();
            assertEquals(
                    List.of(),
                    json,
                    () -> "形状档案不许随发行件发货（发行件只打 src/main/resources）；它们应留在测试资源里: " + json);
        }
    }

    @Test
    void shapesStillLiveInTheRepositoryAndStillParse() throws IOException {
        for (String[] shape : SHAPES) {
            String version = shape[0];
            String family = shape[1];
            Path file = TEST_SHAPE_ROOT.resolve(version).resolve(family + ".json");
            assertTrue(Files.isRegularFile(file), () -> "形状档案不许丢：文件应仍在 " + file);
            assertFalse(Files.readString(file).isBlank(), () -> "形状档案是空文件: " + file);
            assertTrue(
                    ShapeCatalog.load(version, family).isPresent(),
                    () -> "测试资源上的形状档案必须由产品同一个入口读得出来: " + version + " / " + family);
        }
    }

    /** 「这一族这一版还没描述」必须答空，不许答错档案：未描述的版本读出来是空，不是异常。 */
    @Test
    void undescribedVersionAnswersEmptyInsteadOfThrowing() {
        assertTrue(ShapeCatalog.load("0.0.0", "fabric").isEmpty(), "未描述的版本必须答空（记 NO_ADAPTER，不是错误）");
    }
}
