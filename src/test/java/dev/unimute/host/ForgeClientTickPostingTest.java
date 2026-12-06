package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import org.junit.jupiter.api.Test;

/**
 * Forge 料的 {@code TickEvent.ClientTickEvent} 必须真的被派发，且 {@code phase} 读到的是本 tick 的那一端。
 *
 * <p><b>为什么这条最值钱</b>：{@code ForgeEventFactory#onPreClientTick}/{@code onPostClientTick} 在本仓
 * 建好了、也按上游构造器把 {@code phase} 填上了，但**没有任何调用方**——一个只订阅
 * {@code ClientTickEvent} 的 Forge 模组，在我们的游戏里每 tick 都收不到，而日志里一行都没有。
 * 「注册成功了、永远不会被调用」是这个项目反复付账的静默形态。
 *
 * <p><b>两条用例都要有</b>：一条断言该放的放了（订阅者收到 START 与 END，且读到的 phase 与派发的那一端一致），
 * 一条断言投递计数真的涨了（自证行 {@code forge=N} 靠它，计数不涨时那句话就是骗人的）。
 * 只有一条断言时，判据通常是「从没触发过的那个方向」。
 *
 * <p>本用例不碰 {@code net.minecraft}：{@code ClientTickEvent} 的唯一形参是 {@code Phase}，
 * 上游构造器也只吃它，所以这条路径在无游戏环境里可以整条走通。
 */
class ForgeClientTickPostingTest {

    /** 只记 phase：`收到了` 与 `收到的是哪一端` 是两件事，后者才是模组分叉的依据。 */
    static final class Recorder {

        final List<TickEvent.Phase> phases = new ArrayList<>();

        @SubscribeEvent
        public void onClientTick(TickEvent.ClientTickEvent event) {
            phases.add(event.phase);
        }
    }

    @Test
    void bothPhasesArePostedAndReadBackAsThePhaseThatWasPosted() {
        Recorder recorder = new Recorder();
        MinecraftForge.EVENT_BUS.register(recorder);
        try {
            ForgeEventFactory.onPreClientTick();
            ForgeEventFactory.onPostClientTick();
        } finally {
            MinecraftForge.EVENT_BUS.unregister(recorder);
        }

        assertEquals(List.of(TickEvent.Phase.START, TickEvent.Phase.END), recorder.phases,
                "两次派发各要投到订阅者一次，且 phase 必须是派发的那一端（顺序即 START → END）");
    }

    @Test
    void postingCountsAsDeliveredSoTheSelfProofLineCannotClaimZero() {
        Recorder recorder = new Recorder();
        MinecraftForge.EVENT_BUS.register(recorder);
        int before;
        int after;
        try {
            before = EventDispatch.deliveredCount();
            ForgeEventFactory.onPreClientTick();
            after = EventDispatch.deliveredCount();
        } finally {
            MinecraftForge.EVENT_BUS.unregister(recorder);
        }

        assertEquals(before + 1, after,
                "一条订阅收到一次就必须让投递计数涨 1——自证行里的 forge=N 读的就是它，"
                        + "计数不涨时那一行会声称「一条也没投出去」");
    }
}
