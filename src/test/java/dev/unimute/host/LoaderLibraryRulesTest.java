package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/**
 * 版本 json 的库规则求值：平台不适用的库不计入 coverage 的「声明」分母。
 *
 * <p>两条判据各钉一种形态：没有 {@code rules} 的库**必须**适用（绝大多数库是这样）；只允许别的 OS 的库
 * **必须**不适用。缺前者会让所有库被排除（声明 0 条），缺后者会让 linux/macos 的 natives 记成「我们缺件」，
 * 于是 coverage 永远 INCOMPLETE——方向正好反了。
 */
class LoaderLibraryRulesTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void aLibraryWithoutRulesIsApplicable() throws Exception {
        JsonNode library = MAPPER.readTree("{\"name\":\"org.ow2.asm:asm:9.5\"}");
        assertTrue(LoaderMain.applicableOnThisPlatform(library),
                "没有 rules 的库必须计入声明的分母（否则声明数会掉到 0）");
    }

    @Test
    void aLibraryRestrictedToAnotherPlatformIsNotApplicable() throws Exception {
        JsonNode library = MAPPER.readTree("{\"name\":\"org.lwjgl:lwjgl-glfw:3.3.1:natives-linux\","
                + "\"rules\":[{\"action\":\"allow\",\"os\":{\"name\":\"linux\"}}]}");
        boolean applicable = LoaderMain.applicableOnThisPlatform(library);
        String os = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT);
        if (os.startsWith("win")) {
            assertFalse(applicable,
                    "只允许 linux 的库在 Windows 上不适用：把它算成缺件会让 coverage 永远 INCOMPLETE");
        } else {
            assertTrue(applicable, "当前平台是 linux 类，这条规则应当命中（这条分支只为让用例在别的机器上也成立）");
        }
    }
}
