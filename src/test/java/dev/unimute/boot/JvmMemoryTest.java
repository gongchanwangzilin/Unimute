package dev.unimute.boot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 子 JVM 内存上限：默认值固定、显式值原样保留、写错就拒绝。
 *
 * <p>锁住这三点是因为它决定「一条命令行在 16 GB 机器上起不起得来」：默认值不能随机器内存浮动，
 * 显式值不能被静默改写，坏值不能退化成默认值。
 */
class JvmMemoryTest {

    @Test
    void defaultsAreFixedAndInjectedIntoTheChildJvm() {
        assertEquals(List.of("-Xmx2G", "-XX:MaxMetaspaceSize=512m"),
                JvmMemory.arguments(JvmMemory.DEFAULT_MAX_HEAP, JvmMemory.DEFAULT_METASPACE));
    }

    @Test
    void explicitSizesArePassedThroughVerbatim() {
        assertEquals(List.of("-Xmx1536m", "-XX:MaxMetaspaceSize=256M"),
                JvmMemory.arguments("1536m", "256M"));
        assertEquals(List.of("-Xmx8G", "-XX:MaxMetaspaceSize=1g"), JvmMemory.arguments("8G", "1g"));
    }

    @Test
    void malformedSizesAreRefusedWithTheOptionName() {
        BootRefusal heap = assertThrows(BootRefusal.class, () -> JvmMemory.arguments("2 gigabytes", "512m"));
        assertEquals(BootCode.USAGE, heap.code());
        assertTrue(heap.detail().contains("--max-heap"), heap.detail());

        BootRefusal metaspace = assertThrows(BootRefusal.class, () -> JvmMemory.arguments("2G", "0G"));
        assertEquals(BootCode.USAGE, metaspace.code());
        assertTrue(metaspace.detail().contains("--metaspace"), metaspace.detail());

        BootRefusal missing = assertThrows(BootRefusal.class, () -> JvmMemory.arguments(null, "512m"));
        assertTrue(missing.detail().contains("--max-heap"), missing.detail());
    }
}
