package net.minecraftforge.fml;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraftforge.fml.config.IConfigEvent;
import net.minecraftforge.fml.event.config.ModConfigEvent;
import net.minecraftforge.forgespi.language.IModInfo;
import org.junit.jupiter.api.Test;

/**
 * 生命周期与延迟工作队列的最小行为用例：验的是「模组会按它分支」的那几条语义。
 */
class ForgeFmlLifecycleShimsTest {

    @Test
    void deferredWorkDoesNotRunUntilTheStageFlushes() {
        DeferredWorkQueue queue = new DeferredWorkQueue(ModLoadingStage.COMMON_SETUP);
        AtomicInteger ran = new AtomicInteger();
        CompletableFuture<Void> first = queue.enqueueWork(container("a"), (Runnable) ran::incrementAndGet);
        CompletableFuture<String> second = queue.enqueueWork(container("b"), () -> "值");

        assertEquals(0, ran.get(), "enqueueWork 只入队，不许当场执行");
        assertFalse(first.isDone(), "future 在阶段末尾之前不许完成");
        assertEquals(Optional.of(queue), DeferredWorkQueue.lookup(Optional.of(ModLoadingStage.COMMON_SETUP)),
                "构造器把自己登记进阶段表（上游同形）");

        queue.runTasks();

        assertEquals(1, ran.get(), "runTasks 之后任务真的跑过");
        assertTrue(first.isDone(), "flush 之后 future 完成");
        assertEquals("值", second.join(), "Supplier 重载要把返回值带出来");
    }

    @Test
    void aFailingDeferredTaskIsRethrownAfterTheOthersRan() {
        DeferredWorkQueue queue = new DeferredWorkQueue(ModLoadingStage.SIDED_SETUP);
        AtomicInteger later = new AtomicInteger();
        java.util.concurrent.CompletableFuture<Void> failing = queue.enqueueWork(container("bad"), (Runnable) () -> {
            throw new IllegalStateException("炸了");
        });
        queue.enqueueWork(container("good"), (Runnable) later::incrementAndGet);

        queue.runTasks();

        assertEquals(1, later.get(), "失败的任务不影响后面的任务继续跑");
        java.util.concurrent.CompletionException thrown =
                assertThrows(java.util.concurrent.CompletionException.class, failing::join,
                        "任务抛的异常必须从它自己的 future 里冒出来，不许被吞掉");
        assertInstanceOf(IllegalStateException.class, thrown.getCause(), "原始异常要能被认出来");
    }

    @Test
    void configEventFactoriesBuildTheThreeDistinctSubtypes() {
        // 配置对象本身建不出来（IConfigSpec 的父接口是 nightconfig，测试 classpath 上没有），
        // 但事件工厂与类型是这条判据的全部内容：模组按**子类型**订阅，事件必须是三个不同的类。
        IConfigEvent loading = IConfigEvent.loading(null);
        IConfigEvent reloading = IConfigEvent.reloading(null);
        IConfigEvent unloading = IConfigEvent.unloading(null);

        assertInstanceOf(ModConfigEvent.Loading.class, loading);
        assertInstanceOf(ModConfigEvent.Reloading.class, reloading);
        assertInstanceOf(ModConfigEvent.Unloading.class, unloading);
        assertFalse(loading.getClass() == reloading.getClass(), "三个工厂不许退回成同一个类型");
    }

    private static ModContainer container(String modId) {
        return new ModContainer(modId, modId) {
            @Override
            public boolean matches(Object mod) {
                return false;
            }

            @Override
            public Object getMod() {
                return null;
            }

            @Override
            public IModInfo getModInfo() {
                return null;
            }
        };
    }
}
