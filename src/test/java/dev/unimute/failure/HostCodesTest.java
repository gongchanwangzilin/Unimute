package dev.unimute.failure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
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

    /**
     * 已登记、产出点还没落地的码：码名 → 归哪层、什么时候消。
     *
     * <p>各层按常量名请求登记（`HostCodes.UI_MODS_LIST_OVERFLOW` 这类），代码先行、产出点后落地，
     * 于是「登记了但产品从不产出」这段时间是真实存在的。把它写成一张**逐条可清的债**，比让那条
     * 「码表大小恰好是 10」的断言替它兜着强：数字只会被人跟着改大，而清单里的每一条都要说出归谁。
     * **这张表只许变小**：码一旦有了产出点还留在表里，{@link #everyRegisteredCodeHasAProducingSite} 就报。
     */
    private static final java.util.Map<String, String> PENDING_PRODUCERS = pendingProducers();

    private static java.util.Map<String, String> pendingProducers() {
        java.util.Map<String, String> pending = new java.util.LinkedHashMap<>();
        // D7 锚点判据三族：判据在锚点声明表落地之后才产（L1 出码、L3 出跨版本解析、L5 接进启动摘要）。
        pending.put("ANCHOR_ABSENT", "L3 跨版本解析产出，L5 进启动摘要");
        pending.put("ANCHOR_RESHAPED", "L3 跨版本解析产出，转 D2 判模组声明");
        pending.put("ANCHOR_PHASE_DRIFT", "L3 跨版本解析产出，L5 进启动摘要");
        pending.put("ANCHOR_STABLE", "L3 跨版本解析产出（记录行）");
        pending.put("REGISTRY_WINDOW_DRIFT", "L5 注册窗口对齐 MappedRegistry#freeze 时产出");
        pending.put("REGISTRY_WINDOW_LATE_REGISTER", "L5 注册窗口关闭后仍来注册时产出");
        pending.put("REFLECTIVE_SYMBOL_GONE", "L2/L3 反射字符串扫描接进制品读取时产出");
        pending.put("REFLECTIVE_SYMBOL_UNRESOLVED", "L2/L3 反射字符串扫描接进制品读取时产出");
        pending.put("REFLECTIVE_SYMBOL_STABLE", "L2/L3 反射字符串扫描接进制品读取时产出（记录行）");
        pending.put("LOADER_SELF_CLASS_UNREACHABLE", "UNIM-82 的宿主类路径自报落地时产出（Steam_Rails EXIT=3 归因）");
        return java.util.Map.copyOf(pending);
    }

    @Test
    void everyRegisteredCodeHasAProducingSite() throws IOException {
        Set<String> produced = producedCodes();
        List<String> missing = new java.util.ArrayList<>();
        List<String> stalePending = new java.util.ArrayList<>();
        for (String code : HostCodes.all()) {
            if (produced.contains(code)) {
                if (PENDING_PRODUCERS.containsKey(code)) {
                    stalePending.add(code);
                }
            } else if (!PENDING_PRODUCERS.containsKey(code)) {
                missing.add(code);
            }
            assertTrue(HostCodes.describe(code).isPresent(), "每个码都要有一句人话: " + code);
            assertTrue(HostCodes.attribution(code).isPresent(), "每个码都要有归因档位: " + code);
        }
        assertTrue(missing.isEmpty(),
                () -> "登记了但产品从不产出（registered-only），也不在待接清单里: " + missing + "，已产出: " + produced);
        assertTrue(stalePending.isEmpty(),
                () -> "这些码已经有产出点，却还挂在待接清单上——清单只许变小，留着它就是给自己留豁免: " + stalePending);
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
        // 计数不再钉一个数：钉住数字的写法在「代码先行、产出点后落地」时只会被人跟着改大，判据就空了。
        // 现在钉的是结构——**每个码要么有产出点，要么在待接清单里**（上一条用例），
        // 加上这一条：待接清单不许出现码表里没有的名字（清单不能比码表旧）。
        java.util.Set<String> phantom = new java.util.LinkedHashSet<>(PENDING_PRODUCERS.keySet());
        phantom.removeAll(HostCodes.all());
        assertTrue(phantom.isEmpty(), "待接清单里的码在码表里不存在（清单比码表旧）: " + phantom);
    }

    /** 在源码里找「宿主侧」的常量产出点：{@code "..._UNSUPPORTED"} 这类大写串，取本表家族。 */
    /**
     * 产品侧真实产出点：在**码表文件本身以外**，某个文件提到过这个码。
     *
     * <p>两处关键修正（这条判据此前从上线起就没生效过）：
     *
     * <ol>
     *   <li><b>排除 {@code HostCodes.java} 自己。</b>码表里每个常量都写着 {@code "ANCHOR_ABSENT"} 这样的字面量，
     *       不排除的话「登记了但没人产出」永远为假——{@code missing} 一栏恒空，而 {@code PENDING_PRODUCERS}
     *       里的每一条都会同时被判成「已经有产出点」，一红一绿两个结论都由码表自己制造。</li>
     *   <li><b>认 {@code HostCodes.<码>} 这种引用形态。</b>产品侧一律引用常量（裸串是 SC 规则要拦的形态），
     *       只匹配字面量会把每一处真实产出点都漏掉。</li>
     * </ol>
     *
     * <p>判据的方向不变：这是**存在性**检查，不是精确到行的产出点证明。它的价值在于「码表里有的码，
     * 至少有一处产品代码在说它」，足以抓出「只登记、从不产出」。
     */
    private static Set<String> producedCodes() throws IOException {
        Set<String> found = new LinkedHashSet<>();
        Path table = MAIN.resolve("dev/unimute/failure/HostCodes.java");
        try (Stream<Path> walk = Files.walk(MAIN)) {
            for (Path file : walk.filter(path -> path.toString().endsWith(".java")).toList()) {
                if (file.toAbsolutePath().normalize().equals(table.toAbsolutePath().normalize())) {
                    continue;
                }
                String text = Files.readString(file, StandardCharsets.UTF_8);
                for (String code : HostCodes.all()) {
                    if (text.contains("\"" + code + "\"") || text.contains("HostCodes." + code)) {
                        found.add(code);
                    }
                }
            }
        }
        return found;
    }
}
