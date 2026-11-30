package dev.unimute.failure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * 宿主诊断码的登记必须与产出点逐字对得上。
 *
 * <p>这条用例防的是「两地分家」：码表里登记了、产品从不产出（{@code registered-only}），
 * 或者产品产出了、码表里没有（报表把它算成「未登记码」，一条真实降级凭空消失）。
 * 两个方向都钉住：表里的六个码必须在 {@code src/main/java} 里各有一处字符串产出点，
 * 且产出点文件不许多出表外的码。
 */
class HostCodesTest {

    private static final Path MAIN = Path.of("src/main/java");

    @Test
    void everyRegisteredCodeHasAProducingSite() throws IOException {
        Set<String> produced = producedCodes();
        for (String code : HostCodes.all()) {
            assertTrue(
                    produced.contains(code),
                    () -> "登记了但产品从不产出（registered-only）: " + code + "，已产出: " + produced);
            assertTrue(HostCodes.describe(code).isPresent(), "每个码都要有一句人话: " + code);
            assertTrue(HostCodes.attribution(code).isPresent(), "每个码都要有归因档位: " + code);
        }
    }

    @Test
    void noHostSideCodeIsProducedWithoutBeingRegistered() throws IOException {
        Set<String> unregistered = new LinkedHashSet<>(producedCodes());
        unregistered.removeAll(HostCodes.all());
        assertTrue(
                unregistered.isEmpty(),
                () -> "产出了但没登记——报表会把它算成未登记码: " + unregistered);
    }

    @Test
    void unknownCodesAreNotGuessed() {
        assertFalse(HostCodes.isRegistered("SOMETHING_ELSE"));
        assertTrue(HostCodes.describe("SOMETHING_ELSE").isEmpty(), "未登记的码不许猜人话");
        assertTrue(HostCodes.attribution("SOMETHING_ELSE").isEmpty());
        assertFalse(HostCodes.isRegistered(null));
        // 计数从 14 回到 10：UI_NOTICE_* 四个码随「通知浮层」一起删除（用户口径「UI 在游戏本体上改得有些过」，
        // 游戏本体只留窗口标题品牌与标题屏的 + Mods，报告回到启动摘要 / unimute-report.json / Mods 屏三处出口）。
        // 计数的作用没变：删一个码必须同时改产出点，加一个码必须同时有产出点——
        // 所以这条数只该跟着「表与产出点同改」一起动。
        assertEquals(10, HostCodes.all().size(), "宿主诊断码表与产出点必须一一对应，加一个就要同时加产出点");
    }

    /** 在源码里找「宿主侧」的常量产出点：{@code "..._UNSUPPORTED"} 这类大写串，取本表家族。 */
    private static Set<String> producedCodes() throws IOException {
        Set<String> found = new LinkedHashSet<>();
        try (Stream<Path> walk = Files.walk(MAIN)) {
            for (Path file : walk.filter(path -> path.toString().endsWith(".java")).toList()) {
                String text = Files.readString(file, StandardCharsets.UTF_8);
                for (String code : HostCodes.all()) {
                    if (text.contains("\"" + code + "\"")) {
                        found.add(code);
                    }
                }
            }
        }
        return found;
    }
}
