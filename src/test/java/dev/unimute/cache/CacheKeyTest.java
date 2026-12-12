package dev.unimute.cache;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/** 内容寻址键的判据：三个分量缺一不可、只认一种拼写、任意分量变了就是另一个目录。 */
class CacheKeyTest {

    private static final String SHA_A =
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String SHA_B =
            "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";

    @Test
    void directoryNameIsDeterministicAndHex64() {
        CacheKey key = new CacheKey(SHA_A, "converter/1", "mappings/2");
        assertEquals(key.directoryName(), new CacheKey(SHA_A, "converter/1", "mappings/2").directoryName());
        assertEquals(64, key.directoryName().length());
        assertTrue(key.directoryName().matches("[0-9a-f]{64}"));
    }

    @Test
    void everyComponentChangesTheDirectory() {
        String base = new CacheKey(SHA_A, "converter/1", "mappings/1").directoryName();
        assertNotEquals(base, new CacheKey(SHA_B, "converter/1", "mappings/1").directoryName(),
                "制品 sha 变了必须换目录");
        assertNotEquals(base, new CacheKey(SHA_A, "converter/2", "mappings/1").directoryName(),
                "转换器版本变了必须换目录");
        assertNotEquals(base, new CacheKey(SHA_A, "converter/1", "mappings/2").directoryName(),
                "映射版本变了必须换目录");
    }

    @Test
    void artifactShaMustBeLowercaseHex64() {
        assertThrows(IllegalArgumentException.class, () -> new CacheKey(SHA_A.toUpperCase(), "c", "m"));
        assertThrows(IllegalArgumentException.class, () -> new CacheKey("abc", "c", "m"));
        assertThrows(IllegalArgumentException.class, () -> new CacheKey("", "c", "m"));
        assertThrows(IllegalArgumentException.class, () -> new CacheKey(null, "c", "m"));
    }

    @Test
    void versionsMustBePresentAndSingleLine() {
        assertThrows(IllegalArgumentException.class, () -> new CacheKey(SHA_A, "", "m"));
        assertThrows(IllegalArgumentException.class, () -> new CacheKey(SHA_A, "   ", "m"));
        assertThrows(IllegalArgumentException.class, () -> new CacheKey(SHA_A, "c", ""));
        assertThrows(IllegalArgumentException.class, () -> new CacheKey(SHA_A, "c\n1", "m"),
                "版本串里有换行会把条目文件的 header 撑破");
        assertThrows(IllegalArgumentException.class, () -> new CacheKey(SHA_A, "c", "m\u0001"));
    }
}
