package dev.unimute.boot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/**
 * 「上屏/上日志的字节」判据：品牌串必须是 ASCII，子进程输出两种编码都要读得出来，
 * 退回用的字符集来自 native.encoding。
 *
 * <p>这两条各自真正出过一次事故：品牌串里的间隔号 U+00B7 让加载器自己的默认版本串被
 * {@code SplashText.requireAscii} 当场拒掉；子进程输出固定按 UTF-8 解，GBK 那几行整行变成 U+FFFD。
 */
class BootEncodingAndBrandTest {

    @Test
    void brandSuffixIsPlainAscii() {
        String suffix = BuildStamp.titleSuffix();
        for (int index = 0; index < suffix.length(); index++) {
            assertTrue(suffix.charAt(index) <= 0x7F,
                    "构建戳后缀必须是 ASCII（早期界面没有 CJK 字形），实际是：" + suffix);
        }
    }

    @Test
    void childUtf8LineIsDecodedAsUtf8EvenWhenTheFallbackIsSqueezed() {
        byte[] utf8 = "中文 mod 名".getBytes(StandardCharsets.UTF_8);
        assertEquals("中文 mod 名", BootMain.decodeChildLine(utf8, utf8.length, StandardCharsets.ISO_8859_1),
                "合法 UTF-8 必须先按 UTF-8 解，不许被退回分支改写");
    }

    @Test
    void childNonUtf8LineFallsBackToTheGivenCharset() {
        byte[] latin1 = "caf\u00e9".getBytes(StandardCharsets.ISO_8859_1);
        assertEquals("caf\u00e9", BootMain.decodeChildLine(latin1, latin1.length, StandardCharsets.ISO_8859_1),
                "解不成 UTF-8 的字节必须按退回字符集重解，而不是留一串替换字符");
    }

    @Test
    void refusalDecisionLineSurvivesEitherDecoding() {
        byte[] ascii = "UNIMUTE_LAUNCH_REFUSED code=X detail=中文".getBytes(StandardCharsets.UTF_8);
        String decoded = BootMain.decodeChildLine(ascii, ascii.length);
        assertTrue(decoded.startsWith("UNIMUTE_LAUNCH_REFUSED code=X detail="),
                "判决行以 ASCII 开头，两种解都还原成原文；实际：" + decoded);
    }

    @Test
    void fallbackCharsetComesFromTheNativeEncodingValue() {
        assertEquals(StandardCharsets.ISO_8859_1, BootMain.nativeChildCharset("ISO-8859-1"),
                "退回字符集必须来自 native.encoding 那份值，而不是 JVM 默认字符集（JDK 18+ 上它是 UTF-8，退回等于没退）");
    }

    @Test
    void unknownNativeEncodingFallsBackToUtf8InsteadOfThrowing() {
        assertEquals(StandardCharsets.UTF_8, BootMain.nativeChildCharset("no-such-charset-xyz"),
                "native.encoding 值不认识时不许抛：一条日志行不能把读流的那条泵打挂");
        assertEquals(StandardCharsets.UTF_8, BootMain.nativeChildCharset(null),
                "native.encoding 缺席时同样退回 UTF-8");
    }
}
