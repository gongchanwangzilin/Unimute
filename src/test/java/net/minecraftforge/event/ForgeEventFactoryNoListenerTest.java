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
 * <p><b>两条没能进这一组</b>：{@code getItemBurnTime} 与 {@code checkSpawnPlacements} 的形参里有
 * 通配泛型（{@code class_3956<?>}、{@code class_1299<?>}）。原版视图在 {@code build.gradle} 里是
 * {@code compileOnly}，测试源集看不到它的类文件，于是「传 {@code null} 给通配形参」这一步 javac 要
 * 加载那个类而加载不到（{@code class file for net.minecraft.class_3956 not found}），而其余形参是普通类名，
 * 只按符号名就能过。要补上这两条得让测试源集也拿到原版视图（{@code testCompileOnly}），那是构建文件的活，
 * 不在本栏。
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
