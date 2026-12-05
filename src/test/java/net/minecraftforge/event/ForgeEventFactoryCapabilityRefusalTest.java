package net.minecraftforge.event;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.class_2350;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.ICapabilityProvider;
import net.minecraftforge.common.util.LazyOptional;
import org.junit.jupiter.api.Test;

/**
 * {@code ForgeEventFactory#gatherCapabilities} 在没有派发点时必须<b>响</b>，不许答「没有能力」。
 *
 * <p>为什么这条留在 {@code src/test}：它一个原版类型都不用（{@code ICapabilityProvider}/{@code Capability}/
 * {@code LazyOptional} 都是我们自己的垫片），所以能在这里跑。同一族的「无监听者时折算回入参原值」那几条
 * 要真原版类型，在 {@code src/gameTest/java/net/minecraftforge/event/ForgeEventFactoryNoListenerTest.java}。
 *
 * <p>为什么钉的是「码」而不是「抛了个异常」：返回 {@code null} 与返回空 {@code CapabilityDispatcher}
 * 在下游读起来都是「这个对象没有能力」，而事实是「我们还没接派发点」——那是我们的债，不是对象的属性。
 * 只有带码抛，调用点才知道该记哪一种。
 */
class ForgeEventFactoryCapabilityRefusalTest {

    /** 一个什么都不提供的能力宿主：只为让 {@code gatherCapabilities} 的泛型落位。 */
    private static final ICapabilityProvider NO_CAPABILITIES = new ICapabilityProvider() {
        @Override
        public <T> LazyOptional<T> getCapability(Capability<T> capability, class_2350 facing) {
            return LazyOptional.empty();
        }
    };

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
