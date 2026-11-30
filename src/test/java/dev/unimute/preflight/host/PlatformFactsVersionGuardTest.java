package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/**
 * 平台类版本闸：比我们链接的 ASM 新的 class 文件要<b>不读</b>，而不是把 {@code ClassReader} 抛出来的
 * {@code IllegalArgumentException} 交给上层崩掉。
 */
class PlatformFactsVersionGuardTest {

    private static byte[] jdkClassBytes() throws IOException {
        try (InputStream in = ClassLoader.getSystemResourceAsStream("java/lang/Object.class")) {
            return in.readAllBytes();
        }
    }

    @Test
    void readsTheClassFilesThisJvmActuallyHas() throws IOException {
        byte[] bytes = jdkClassBytes();
        int major = ((bytes[6] & 0xFF) << 8) | (bytes[7] & 0xFF);
        assertTrue(PlatformFacts.supported(bytes),
                "运行我们自己的 JVM 里的 class 必须读得了，否则这条闸会把它判成「版本过新」。major=" + major);
    }

    @Test
    void refusesAClassFileNewerThanTheLinkedAsm() throws IOException {
        byte[] bytes = jdkClassBytes().clone();
        bytes[6] = (byte) 0xFF;
        bytes[7] = (byte) 0xFF;
        assertFalse(PlatformFacts.supported(bytes), "major 65535 不可能读得了");
    }

    @Test
    void leavesMalformedBytesToTheClassReader() {
        byte[] garbage = new byte[] {0x00, 0x01, 0x02};
        assertTrue(PlatformFacts.supported(garbage),
                "不是 class 文件的字节不在这里判：那是畸形输入，归 ClassReader 自己的报错");
    }

    @Test
    void realJdkBytesKeepTheirVersionBytes() throws IOException {
        byte[] bytes = jdkClassBytes();
        byte[] copy = Arrays.copyOf(bytes, bytes.length);
        assertTrue(PlatformFacts.supported(copy) == PlatformFacts.supported(bytes), "同一份字节判两次结论必须一样");
    }
}
