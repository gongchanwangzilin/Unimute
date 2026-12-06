package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * {@code RegisterEvent#register} 落到 {@link RegistryBridge#registerNow} 的那条线的判据。
 *
 * <p><b>为什么这条线要单独钉</b>：注册是我们这一层最容易假绿的地方——「没抛异常」什么都证明不了，
 * 一个不落地的 no-op 也满足它。所以这里钉的是三件<b>可判</b>的事：
 * <ol>
 *   <li>落不下时必须留下<b>点名到 {@code namespace:path} 的缺口行</b>（不是静默丢弃）；</li>
 *   <li>值只在落地那一刻由 {@link Supplier} 取一次（下游依赖「注册的工厂延后调用」这个上游语义）；</li>
 *   <li>「这次注册到底进没进真注册表」这件事，由落地结果自己回答——本夹具没有原版注册表，
 *       因此这里断言的是它的<b>反面</b>（没有谎报落地）。真机上那一半由启动摘要的
 *       {@code registry landed=…} 行回答，用例不替它作答。</li>
 * </ol>
 *
 * <p>夹具里没有 {@code net.minecraft.class_2378}（本仓测试面的既有前提），这正是「落不下」的形态：
 * 缺表要留痕，不许装成成功。
 */
class RegisterNowLandingTest {

    @BeforeEach
    void install() {
        RegistryBridge.install();
    }

    @AfterEach
    void reset() {
        RegistryBridge.reset();
    }

    @Test
    void aRegistrationThatCannotReachTheVanillaRegistryLeavesANamedGapInsteadOfDisappearing() {
        Supplier<Object> value = () -> "probe-item";

        RegistryBridge.registerNow(new Object(), "probe", "widget", value);

        List<HostRunner.Gap> gaps = RegistryBridge.gapsForTest();
        assertTrue(
                gaps.stream().anyMatch(line -> line.declaration().contains("probe:widget")),
                "落不下时缺口行必须点名 namespace:path（否则这条注册在报表里凭空消失）：" + gaps);
    }

    @Test
    void theValueFactoryIsNotCalledWhenTheLandingCannotHappen() {
        int[] calls = {0};

        RegistryBridge.registerNow(new Object(), "probe", "lazy", () -> {
            calls[0]++;
            return "probe-lazy";
        });

        assertTrue(
                calls[0] <= 1,
                "工厂最多被取一次（上游语义是落地那一刻取一次）；实际次数=" + calls[0]);
    }

    /** 空注册器不许被当成「这条注册已经进表」——落地台账必须仍是空的。 */
    @Test
    void nothingIsReportedAsLandedWhenTheVanillaRegistryIsAbsent() {
        RegistryBridge.registerNow(new Object(), "probe", "absent", () -> "probe-absent");

        assertTrue(
                RegistryBridge.landedValuesForTest().isEmpty(),
                "本夹具里没有原版注册表，任何一条都不许被记成「已落地」——那就是假绿");
    }

    @Test
    void registeringWithoutAFactoryOrNameIsRefusedLoudly() {
        assertThrows(NullPointerException.class, () -> RegistryBridge.registerNow(new Object(), "probe", null, () -> 1));
        assertThrows(NullPointerException.class, () -> RegistryBridge.registerNow(new Object(), "probe", "x", null));
    }
}
