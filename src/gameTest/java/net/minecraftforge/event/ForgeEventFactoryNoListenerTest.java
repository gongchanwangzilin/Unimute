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
 * {@code ForgeEventFactory} 在<b>没有任何监听器</b>时的返回值。
 *
 * <p>为什么这一组值得单独钉：这些方法的价值全在「上游那条折算规则」——没有监听器时事件保持默认值，
 * 折算出来必须是<b>调用方传进来的原值</b>。三种错法都能让它看起来正常：
 * 事件构造错（默认值不是入参）、折算写反（返回 {@code -1} 或 {@code 0}）、以及干脆返回常量。
 * 所以每条都<b>两个方向各断言一次</b>（真值、假值），只钉其中一个方向的话，另一个方向可以随便坏。
 *
 * <p><b>为什么它在 {@code gameTest} 而不是 {@code src/test}</b>：{@code src/test} 的原版类型是
 * {@code src/test/java/net/minecraft/} 下 6 个手写桩，只覆盖那几个垫片用例要用的类；{@code ForgeEventFactory}
 * 的形参里是 {@code class_1657}/{@code class_2680}/{@code class_1299<?>} 这些真类型，桩里没有，
 * 于是 {@code src/test} 里连 {@code doPlayerHarvestCheck(null, null, true)} 都编不过
 * （{@code class file for net.minecraft.class_1657 not found}）。{@code gameTest} 源集拿的是真原版视图
 * （{@code build.gradle:413}），所以它在这里。
 *
 * <p>另一条钉的是「答不了必须响」：{@code gatherCapabilities} 没有派发点，返回值会是假值，
 * 所以它抛带码的 {@code UnsupportedOperationException}——这条用例钉的是那个码，不是「抛了个异常」。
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
    void breakSpeedWithoutListenersIsTheSpeedTheCallerComputed() {
        assertEquals(2.5f, ForgeEventFactory.getBreakSpeed(null, null, 2.5f, null));
        assertEquals(0.0f, ForgeEventFactory.getBreakSpeed(null, null, 0.0f, null));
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
    void experienceDropWithoutListenersIsTheOriginalAmount() {
        assertEquals(7, ForgeEventFactory.getExperienceDrop(null, null, 7));
    }

    @Test
    void sleepFinishedWithoutListenersKeepsTheTimeTheCallerPassed() {
        assertEquals(24000L, ForgeEventFactory.onSleepFinished(null, 24000L, 0L));
    }

    @Test
    void summonAidEventCarriesTheChanceThrough() {
        assertEquals(0.25d, ForgeEventFactory.fireZombieSummonAid(null, null, 1, 2, 3, null, 0.25d)
                .getSummonChance());
    }

    @Test
    void gatheringCapabilitiesRefusesWithItsCodeInsteadOfAnsweringNoCapabilities() {
        UnsupportedOperationException thrown = assertThrows(UnsupportedOperationException.class,
                () -> ForgeEventFactory.gatherCapabilities(ICapabilityProvider.class, NO_CAPABILITIES));
        assertTrue(thrown.getMessage().startsWith("CAPABILITIES_UNSUPPORTED"),
                () -> "报文必须以码开头，实际是: " + thrown.getMessage());
    }
}
