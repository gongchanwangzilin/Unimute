package net.minecraftforge.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.class_2350;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.ICapabilityProvider;
import net.minecraftforge.common.util.LazyOptional;
import org.junit.jupiter.api.Test;

/**
 * {@code ForgeEventFactory} 的两组行为：<b>没有监听器时折算回入参原值</b>，以及<b>答不了的时候带码响</b>。
 *
 * <p><b>为什么它在 {@code src/gameTest} 而不是 {@code src/test}</b>：{@code src/test} 的原版类型是
 * {@code src/test/java/net/minecraft/} 下几个手写桩；而 {@code ForgeEventFactory} 一被链接，它的常量池
 * 就要 {@code net/minecraft/class_1936} 这一类的真类文件——<b>与调用点传的参数类型无关</b>。
 * 实测过的形态是 {@code NoClassDefFoundError: net/minecraft/class_1936}，出在一个「只用我们自己的垫片类型」
 * 的用例里。所以要真跑它，源集必须拿真原版视图，那就是这个源集（{@code build.gradle} 的 {@code gameTest}）。
 *
 * <p>这个源集在 CI 里<b>只编译不执行</b>（{@code Compile gameTest source set}），执行要手动
 * {@code workflow_dispatch} 的 {@code gametest} 开关——「一次只许一个 MC 启动」。这些用例本身是纯 JUnit：
 * 只构造事件对象、投到我们自己的总线上、再读回返回值，不需要 GLFW/Display，也不起游戏。
 *
 * <p><b>两条不在这一组里的用例，原因都是实测出来的，不是省事：</b>
 *
 * <ul>
 *   <li>{@code getBreakSpeed}：{@code PlayerEvent$BreakSpeed} 的静态字段 {@code new class_2338(0,-1,0)}
 *       会触发 {@code class_2338.<clinit>}，它要 {@code com/mojang/logging/LogUtils}——而 {@code gameTest}
 *       的运行期 classpath 里没有那个包，于是 {@code NoClassDefFoundError: com/mojang/logging/LogUtils}
 *       出在 {@code class_2338.<clinit>} 而不是任何断言上。这是**环境缺件**（构建文件那一栏），
 *       补上之后这条该回来；</li>
 *   <li>{@code onSleepFinished}：{@code SleepFinishedTimeEvent} → {@code LevelEvent(class_3218)} 会解引用
 *       它的 {@code level}，传 {@code null} 直接 NPE。单测里造不出 {@code ServerLevel}，所以要测它得有一个
 *       可注入的 level 替身，那是产品侧的事，不在这一笔。</li>
 * </ul>
 *
 * <p>为什么每条都两向断言：无监听器时的三种错法都能让它看起来正常——事件构造错（默认值不是入参）、
 * 折算写反（返回 {@code -1} 或 {@code 0}）、干脆返回常量。只钉一个方向的话，另一个方向可以随便坏。
 */
class ForgeEventFactoryNoListenerTest {

    /** 一个什么都不提供的能力宿主：只为让 {@code gatherCapabilities} 的泛型落位。 */
    private static final ICapabilityProvider NO_CAPABILITIES = new ICapabilityProvider() {
        @Override
        public <T> LazyOptional<T> getCapability(Capability<T> capability, class_2350 facing) {
            return LazyOptional.empty();
        }
    };

    @Test
    void harvestCheckWithoutListenersRepeatsTheCallersVerdict() {
        assertTrue(ForgeEventFactory.doPlayerHarvestCheck(null, null, true));
        assertFalse(ForgeEventFactory.doPlayerHarvestCheck(null, null, false));
    }

    @Test
    void experienceDropWithoutListenersIsTheOriginalAmount() {
        assertEquals(7, ForgeEventFactory.getExperienceDrop(null, null, 7));
    }

    @Test
    void burnTimeWithoutListenersIsTheFurnaceValue() {
        assertEquals(200, ForgeEventFactory.getItemBurnTime(null, 200, null));
    }

    @Test
    void spawnPlacementCheckWithoutListenersFallsBackToTheVanillaResult() {
        assertTrue(ForgeEventFactory.checkSpawnPlacements(null, null, null, null, null, true));
        assertFalse(ForgeEventFactory.checkSpawnPlacements(null, null, null, null, null, false));
    }

    @Test
    void itemPickupWithoutListenersIsZeroRatherThanMinusOne() {
        // 三态：被取消是 -1、放行且 ALLOW 是 1、其余 0。没有监听器时必须走 0 那一档——
        // 返回 -1 会让原版以为「这次拾取被否决了」。
        assertEquals(0, ForgeEventFactory.onItemPickup(null, null));
    }

    @Test
    void summonAidEventCarriesTheChanceThrough() {
        assertEquals(0.25d, ForgeEventFactory.fireZombieSummonAid(null, null, 1, 2, 3, null, 0.25d)
                .getSummonChance());
    }

    @Test
    void healingWithoutListenersIsTheAmountTheCallerComputed() {
        assertEquals(4.0f, ForgeEventFactory.onLivingHeal(null, 4.0f));
    }

    @Test
    void twoArgGatheringRefusesWithItsCode() {
        UnsupportedOperationException thrown = assertThrows(UnsupportedOperationException.class,
                () -> ForgeEventFactory.gatherCapabilities(ICapabilityProvider.class, NO_CAPABILITIES));
        assertTrue(thrown.getMessage().startsWith("CAPABILITIES_UNSUPPORTED"),
                () -> "报文必须以码开头，实际是: " + thrown.getMessage());
    }

    @Test
    void threeArgGatheringRefusesWithTheSameCode() {
        UnsupportedOperationException thrown = assertThrows(UnsupportedOperationException.class,
                () -> ForgeEventFactory.gatherCapabilities(ICapabilityProvider.class, NO_CAPABILITIES, null));
        assertTrue(thrown.getMessage().startsWith("CAPABILITIES_UNSUPPORTED"),
                () -> "两个重载必须答同一件事，实际是: " + thrown.getMessage());
    }
}
