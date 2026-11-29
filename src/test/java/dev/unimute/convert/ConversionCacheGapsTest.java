package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.CapabilityGap;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 缓存命中不得丢台账：<b>同一制品的「新鲜转换」与「缓存命中」两条路径，gaps 必须全等</b>。
 *
 * <p>只有中间表示、没有缺口的缓存会让一个制品在报表里变成「干净件」——把已经算出来的债洗掉。
 * 这条用例是「台账不丢」的机械证据，它断言的是 gaps 逐条相等，不是「Hit 非空」。
 */
class ConversionCacheGapsTest {

    @Test
    void cacheHitCarriesExactlyTheSameGapsAsAFreshConversion(@TempDir Path directory) throws IOException {
        Path jar = directory.resolve("fixture.jar");
        java.nio.file.Files.write(jar, FixtureJar.withUncodedDeclaration(directory));

        FabricConverter.Outcome fresh = new FabricConverter().convert(jar);
        FabricConverter.Outcome.Converted freshConverted =
                assertInstanceOf(FabricConverter.Outcome.Converted.class, fresh);
        assertEquals("FRESH", freshConverted.source());

        ConversionCache cache = ConversionCache.open(
                directory.resolve("cache"), ConversionCache.Versions.current(ConversionCache.Versions.NO_MAPPING));
        FabricConverter converter = new FabricConverter();

        FabricConverter.Outcome first = converter.convertCached(jar, cache);
        FabricConverter.Outcome second = converter.convertCached(jar, cache);
        assertEquals("FRESH", assertInstanceOf(FabricConverter.Outcome.Converted.class, first).source());
        FabricConverter.Outcome.Converted fromCache =
                assertInstanceOf(FabricConverter.Outcome.Converted.class, second);
        assertEquals("CACHE", fromCache.source(), "第二次必须来自缓存，否则这条用例测的不是命中路径");

        List<CapabilityGap> expected = freshConverted.gaps();
        assertTrue(!expected.isEmpty(), "夹具必须真的产生缺口，否则全等断言没有信息量");
        assertEquals(expected, fromCache.gaps(), "缓存命中的缺口台账必须与新鲜转换逐条相等");
    }
}
