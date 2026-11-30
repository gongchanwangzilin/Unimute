package net.minecraftforge.client.model.data;

import java.lang.reflect.Method;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.class_1923;
import net.minecraft.class_1937;
import net.minecraft.class_2338;
import net.minecraft.class_2586;

/**
 * 一个 {@code Level} 上所有 {@link ModelData} 的生命周期管理（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.client.model.data.ModelDataManager}）。
 *
 * <p>上游原文（{@code forge-1.20.1-47.4.28-sources.jar}）：
 * <pre>
 * private final Map&lt;ChunkPos, Set&lt;BlockPos&gt;&gt; needModelDataRefresh = new ConcurrentHashMap&lt;&gt;();
 * private final Map&lt;ChunkPos, Map&lt;BlockPos, ModelData&gt;&gt; modelDataCache = new ConcurrentHashMap&lt;&gt;();
 * public void requestRefresh(BlockEntity be)  // 记进 needModelDataRefresh（按区块）
 * private void refreshAt(ChunkPos chunk)      // 取走待刷新集，逐位取 BlockEntity#getModelData()，没有就删
 * public ModelData getAt(BlockPos pos)        { return getAt(new ChunkPos(pos)).get(pos); }
 * public Map&lt;BlockPos, ModelData&gt; getAt(ChunkPos pos) {
 *     Preconditions.checkArgument(level.isClientSide, "Cannot request model data for server level");
 *     refreshAt(pos);
 *     return modelDataCache.getOrDefault(pos, Collections.emptyMap());
 * }
 * </pre>
 *
 * <p><b>已实现</b>：缓存结构与 {@code getAt} 的两条重载（语料在方法体里调用，必须真值）、
 * {@code requestRefresh}、以及「服务端 level 上报参数错误」这条守卫。
 *
 * <p><b>一处刻意的差别，理由写在这里</b>：上游取数据靠 {@code BlockEntity#getModelData()}，那是 Forge
 * 注入到原版 {@code BlockEntity} 上的方法，我们的宿主 {@code class_2586} 没有它。所以这里**按实例反射**
 * 去找模组自己声明的那条 {@code getModelData()}（模组的方块实体类里那条方法确实存在，描述符返回的就是
 * 我们这个 {@code ModelData}）：有就调，没有就回 {@link ModelData#EMPTY}——原版方块实体在上游也是回
 * {@code ModelData.EMPTY}，所以「没有这条方法」这一态与上游逐字节等价，不是假值、也不打缺口。
 *
 * <p><b>未实现</b>：{@code onChunkUnload(ChunkEvent.Unload)}（上游 {@code @SubscribeEvent} 静态方法）。
 * 它要 {@code net.minecraftforge.event.level.ChunkEvent}、{@code ChunkAccess#getWorldForge()} 与
 * {@code Level#getModelDataManager()}，这三个都不存在于本仓目前的垫片面（前两个归属别的路径）。
 * 语料从未引用它（{@code phase=-}），但**它缺失的后果要说清**：区块卸载时缓存不清理，长期跑会留内存。
 * 这条写在这里等 {@code event/level} 那一族落地后补上，不另造一个同名入口。
 */
public class ModelDataManager {

    private final class_1937 level;
    private final Map<class_1923, Set<class_2338>> needModelDataRefresh = new ConcurrentHashMap<>();
    private final Map<class_1923, Map<class_2338, ModelData>> modelDataCache = new ConcurrentHashMap<>();

    public ModelDataManager(class_1937 level) {
        this.level = level;
    }

    /** 标记某个方块实体的模型数据需要重新取。 */
    public void requestRefresh(class_2586 blockEntity) {
        if (blockEntity == null) {
            throw new NullPointerException("Block entity must not be null");
        }
        requestRefresh(blockEntity.method_11016());
    }

    /** 标记某个位置的模型数据需要重新取。 */
    public void requestRefresh(class_2338 pos) {
        needModelDataRefresh
                .computeIfAbsent(new class_1923(pos), chunk -> Collections.synchronizedSet(new HashSet<>()))
                .add(pos);
    }

    private void refreshAt(class_1923 chunk) {
        Set<class_2338> needUpdate = needModelDataRefresh.remove(chunk);
        if (needUpdate == null) {
            return;
        }
        Map<class_2338, ModelData> data = modelDataCache.computeIfAbsent(chunk, c -> new ConcurrentHashMap<>());
        for (class_2338 pos : needUpdate) {
            class_2586 toUpdate = level.method_8321(pos);
            if (toUpdate != null && !toUpdate.method_11015()) {
                data.put(pos, modelDataOf(toUpdate));
            } else {
                data.remove(pos);
            }
        }
    }

    /** 该位置当前的模型数据；没有返回 {@code null}（上游 {@code @Nullable}，不是 {@code EMPTY}）。 */
    public ModelData getAt(class_2338 pos) {
        return getAt(new class_1923(pos)).get(pos);
    }

    /** 该区块全部已知的模型数据。 */
    public Map<class_2338, ModelData> getAt(class_1923 pos) {
        if (!level.field_9236) {
            throw new IllegalArgumentException("Cannot request model data for server level");
        }
        refreshAt(pos);
        return modelDataCache.getOrDefault(pos, Collections.emptyMap());
    }

    /** 模组自己声明的那条 {@code getModelData()}；没有就是 {@code null}（缓存按类，一次查找）。 */
    private static final ClassValue<Method> MODEL_DATA_GETTER = new ClassValue<>() {
        @Override
        protected Method computeValue(Class<?> type) {
            for (Class<?> c = type; c != null && c != class_2586.class && c != Object.class; c = c.getSuperclass()) {
                Method found;
                try {
                    found = c.getDeclaredMethod("getModelData");
                } catch (NoSuchMethodException absent) {
                    continue;
                }
                if (!ModelData.class.isAssignableFrom(found.getReturnType()) || found.getParameterCount() != 0) {
                    return null;
                }
                try {
                    found.setAccessible(true);
                } catch (RuntimeException inaccessible) {
                    return null;
                }
                return found;
            }
            return null;
        }
    };

    private static ModelData modelDataOf(class_2586 blockEntity) {
        Method getter = MODEL_DATA_GETTER.get(blockEntity.getClass());
        if (getter == null) {
            return ModelData.EMPTY;
        }
        try {
            return (ModelData) getter.invoke(blockEntity);
        } catch (ReflectiveOperationException failed) {
            throw new IllegalStateException(
                    "ModelDataManager: " + blockEntity.getClass().getName()
                            + "#getModelData() 抛出，上游会把这个异常原样抛给调用方（获取方块实体模型数据失败）",
                    failed);
        }
    }
}
