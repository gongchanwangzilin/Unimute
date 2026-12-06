package net.minecraftforge.registries;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * 第五批垫片的字节判据：{@code NetworkRegistry#newEventChannel} 与
 * {@code net.minecraftforge.network.event.EventNetworkChannel}（architectury 用的那条路）。
 *
 * <p>描述符取自 {@code forge-1.20.1-47.4.28-universal.jar} 的 {@code javap -p -s}，类型按 intermediary 替换。
 */
class ForgeRegistryFifthBatchSurfaceTest {

    private static final String RESOURCE_LOCATION = "Lnet/minecraft/class_2960;";
    private static final String EVENT_CHANNEL = "Lnet/minecraftforge/network/event/EventNetworkChannel;";

    @Test
    void newEventChannelMatchesUpstream() throws IOException {
        ClassBytes registry = ClassBytes.read("net/minecraftforge/network/NetworkRegistry");
        assertTrue(registry.hasMethod("newEventChannel(" + RESOURCE_LOCATION
                        + "Ljava/util/function/Supplier;Ljava/util/function/Predicate;"
                        + "Ljava/util/function/Predicate;)" + EVENT_CHANNEL),
                "NetworkRegistry#newEventChannel 的四个形参与返回类型必须与上游一致");
        assertTrue(registry.methodRefs("dev/unimute/host/RegistryBridge", "shimMemberUnimplemented",
                        "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)V"),
                "建事件通道时必须记一条能力缺口：通道不会有入站包，处理器不会被执行（不许静默）");
    }

    @Test
    void eventNetworkChannelMatchesUpstream() throws IOException {
        ClassBytes channel = ClassBytes.read("net/minecraftforge/network/event/EventNetworkChannel");
        Set<String> expected = Set.of(
                "addListener(Ljava/util/function/Consumer;)V",
                "registerObject(Ljava/lang/Object;)V",
                "unregisterObject(Ljava/lang/Object;)V",
                "isRemotePresent(Lnet/minecraft/class_2535;)Z");
        Set<String> missing = new TreeSet<>(expected);
        missing.removeAll(channel.methods());
        assertEquals(Set.of(), missing, "EventNetworkChannel 缺上游成员：" + missing);
    }
}
