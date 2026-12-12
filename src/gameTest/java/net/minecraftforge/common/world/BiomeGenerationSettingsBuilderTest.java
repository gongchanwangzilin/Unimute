package net.minecraftforge.common.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.function.Function;
import net.minecraft.class_1923;
import net.minecraft.class_1959;
import net.minecraft.class_2338;
import net.minecraft.class_2791;
import net.minecraft.class_2893;
import net.minecraft.class_2922;
import net.minecraft.class_2939;
import net.minecraft.class_5485;
import net.minecraft.class_5819;
import net.minecraft.class_5871;
import net.minecraft.class_5873;
import net.minecraft.class_6350;
import net.minecraft.class_6643;
import net.minecraft.class_6796;
import net.minecraft.class_6880;
import org.junit.jupiter.api.Test;

/**
 * {@code BiomeGenerationSettingsBuilder} 复制的是<b>父类那两个容器</b>，不是自己另存一份。
 *
 * <p><b>为什么它在 {@code src/gameTest} 而不是 {@code src/test}</b>：要构造 {@code class_6796}/{@code class_2922}
 * 这两个真原版类型，而 {@code src/test} 的 classpath 按约定不带游戏 jar（`build.gradle` 里 {@code gameTest}
 * 那段注释写死了这条边界）。写进 {@code src/test} 的后果是 CI 上整片 {@code cannot find symbol}。
 *
 * <p><b>判据为什么是「同一个 Holder 实例」而不是「个数相等」</b>：上游构造器抄的是 holder 引用，不是等值对象；
 * 抄成个数相等但内容重建，模组拿到的 {@code Holder} 就不再是注册表里那一份，特征会被当成未注册的东西。
 */
class BiomeGenerationSettingsBuilderTest {

    /** 一个只用于被搬运的地物：{@code Holder.direct} 不查注册表，这条用例也不跑生成。 */
    private static final class_6880<class_6796> FEATURE =
            class_6880.method_40223(new class_6796(class_6880.method_40223(null), List.of()));

    /** 同理的雕刻器；{@code class_2939} 只有两个抽象方法，且这条用例一次都不会调它们。 */
    private static final class_6880<class_2922<?>> CARVER =
            class_6880.method_40223(new class_2922<class_5871>(new UnusedCarver(), null));

    @Test
    void copyCarriesFeaturesAndCarversByHolderIdentity() {
        class_2893.class_2895 step = class_2893.class_2895.values()[0];
        class_2893.class_2894 carving = class_2893.class_2894.values()[0];

        class_5485.class_7868 plain = new class_5485.class_7868();
        plain.method_46676(step, FEATURE);
        plain.method_46675(carving, CARVER);
        class_5485 orig = plain.method_46671();

        BiomeGenerationSettingsBuilder copy = new BiomeGenerationSettingsBuilder(orig);

        assertEquals(1, copy.getFeatures(step).size(), "第一步里应抄到一份地物");
        assertSame(FEATURE, copy.getFeatures(step).get(0), "抄的必须是同一个 Holder 实例，不是重建的等值对象");
        assertEquals(List.of(CARVER), copy.getCarvers(carving), "雕刻器按阶段整份抄过来");
    }

    @Test
    void featuresBeyondCopiedStepsAreEmptyInsteadOfOutOfBounds() {
        class_2893.class_2895 first = class_2893.class_2895.values()[0];
        class_2893.class_2895 last = class_2893.class_2895.values()[class_2893.class_2895.values().length - 1];

        class_5485.class_7868 plain = new class_5485.class_7868();
        plain.method_46676(first, FEATURE);
        BiomeGenerationSettingsBuilder copy = new BiomeGenerationSettingsBuilder(plain.method_46671());

        assertTrue(copy.getFeatures(last).isEmpty(),
                "原设置里没有这么靠后的阶段时，上游语义是「这一阶段没有地物」——先补位再取，不能抛越界");
        assertEquals(List.of(FEATURE), copy.getFeatures(first), "补位不能动到已有的阶段");
    }

    @Test
    void carversOfAnAbsentStageAreALiveEmptyList() {
        class_2893.class_2894 carving = class_2893.class_2894.values()[0];

        class_5485.class_7868 plain = new class_5485.class_7868();
        BiomeGenerationSettingsBuilder copy = new BiomeGenerationSettingsBuilder(plain.method_46671());

        List<class_6880<class_2922<?>>> carvers = copy.getCarvers(carving);
        assertTrue(carvers.isEmpty(), "没有雕刻器的阶段应给出空列表");
        carvers.add(CARVER);

        assertSame(carvers, copy.getCarvers(carving), "上游给的是容器里那一份列表本身，第二次取必须还是它");
        assertEquals(List.of(CARVER), copy.getCarvers(carving), "往返回的列表里加，必须真的挂上去");
    }

    /** {@code WorldCarver} 的两个抽象方法在这条用例里永远不会被调用。 */
    private static final class UnusedCarver extends class_2939<class_5871> {

        UnusedCarver() {
            super(null);
        }

        @Override
        public boolean method_12702(class_5873 context, class_5871 config, class_2791 chunk,
                Function<class_2338, class_6880<class_1959>> biome, class_5819 random, class_6350 aquifer,
                class_1923 pos, class_6643 carver) {
            throw new UnsupportedOperationException("这条用例只验搬运，不跑雕刻");
        }

        @Override
        public boolean method_12705(class_5871 config, class_5819 random) {
            throw new UnsupportedOperationException("这条用例只验搬运，不跑雕刻");
        }
    }
}
