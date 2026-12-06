package net.minecraftforge.data.event;

import java.nio.file.Path;
import java.util.Collection;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import net.minecraft.class_2403;
import net.minecraft.class_7225;
import net.minecraftforge.common.data.ExistingFileHelper;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.fml.ModContainer;
import net.minecraftforge.fml.event.IModBusEvent;

/**
 * 对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.data.event.GatherDataEvent}。
 *
 * <p><b>我们从不派发这个事件</b>：datagen 阶段我们没做（见 {@code DatagenModLoader}）。
 * 「不发事件」是合法形态——模组的事件处理器只是不会执行——**但不能安静地什么也不发生**：
 * 这个类被加载本身就是证据（模组引用了它才可能加载得起来），所以类初始化时记一次缺口，
 * 说明「有人期待 datagen 事件，而我们从不发它」。
 *
 * <p>为什么不靠扫描 {@code @SubscribeEvent} 方法的参数类型来判断：那需要在登记监听器时反射
 * 解析模组的方法签名，会触发模组类与本类一并加载——观测带加载副作用，正是我们踩过的那一类坑。
 * 类初始化这条路没有任何额外加载：模组不引用它，它就不会被加载；被加载了，就说明有人要用。
 *
 * <p>构造器与 getter 照上游原文；它们回答的是**传进来的那些对象**，不做任何加工——
 * 我们不构造这个事件，也就不会把假数据塞给它。
 */
public class GatherDataEvent extends Event implements IModBusEvent {

    /** 模组期待 datagen 事件，而我们从不派发：能力缺口（我方债）。 */
    public static final String UNFIRED = "DATAGEN_EVENT_UNFIRED";

    private final ModContainer modContainer;

    private final class_2403 generator;

    private final DataGeneratorConfig config;

    private final ExistingFileHelper existingFileHelper;

    static {
        // 类被加载即记一次：引用它说明有人期待这个事件，而我们的派发面上没有它。
        // 这条路没有任何额外加载——模组不引用它，它就不会被加载。
        dev.unimute.host.HostBridge.recordGap(UNFIRED, "GatherDataEvent",
                "模组引用了 GatherDataEvent：它期待 datagen 阶段的事件，而本加载器不提供 datagen（事件永不派发）",
                dev.unimute.host.HostBridge.ATTRIBUTION_OURS);
    }

    public GatherDataEvent(ModContainer modContainer, class_2403 generator, DataGeneratorConfig config,
            ExistingFileHelper existingFileHelper) {
        this.modContainer = modContainer;
        this.generator = generator;
        this.config = config;
        this.existingFileHelper = existingFileHelper;
    }

    public ModContainer getModContainer() {
        return modContainer;
    }

    public Collection<Path> getInputs() {
        return config.getInputs();
    }

    public class_2403 getGenerator() {
        return generator;
    }

    public ExistingFileHelper getExistingFileHelper() {
        return existingFileHelper;
    }

    public CompletableFuture<class_7225.class_7874> getLookupProvider() {
        return config.lookupProvider;
    }

    public boolean includeServer() {
        return config.includeServer;
    }

    public boolean includeClient() {
        return config.includeClient;
    }

    public boolean includeDev() {
        return config.includeDev;
    }

    public boolean includeReports() {
        return config.includeReports;
    }

    public boolean validate() {
        return config.validate;
    }

    /**
     * 上游的 {@code GatherDataEvent$DataGeneratorConfig}：一次 datagen 运行的参数与产物生成入口。
     *
     * <p>{@link #runAll()} 与 {@link #makeGenerator(Function, boolean)} 是**真做事**的两个成员，
     * 我们做不到（没有 datagen 阶段），所以抛并带码。其余 getter 如实回答传进来的值。
     */
    public static class DataGeneratorConfig {

        private final Set<String> mods;

        private final Path output;

        private final Collection<Path> inputs;

        /** 包内可见：上游的 {@code GatherDataEvent} 直接读这些字段（config 没有对应的 getter）。 */
        final CompletableFuture<class_7225.class_7874> lookupProvider;

        final boolean isFlat;

        final boolean validate;

        final boolean includeClient;

        final boolean includeServer;

        final boolean includeDev;

        final boolean includeReports;

        public DataGeneratorConfig(Set<String> mods, Path output, Collection<Path> inputs,
                CompletableFuture<class_7225.class_7874> lookupProvider, boolean isFlat, boolean validate,
                boolean includeClient, boolean includeServer, boolean includeDev, boolean includeReports) {
            this.mods = Set.copyOf(mods);
            this.output = output;
            this.inputs = java.util.List.copyOf(inputs);
            this.lookupProvider = lookupProvider;
            this.isFlat = isFlat;
            this.validate = validate;
            this.includeClient = includeClient;
            this.includeServer = includeServer;
            this.includeDev = includeDev;
            this.includeReports = includeReports;
        }

        public Collection<Path> getInputs() {
            return inputs;
        }

        public Set<String> getMods() {
            return mods;
        }

        public boolean isFlat() {
            return isFlat;
        }

        public class_2403 makeGenerator(Function<Path, Path> outputFunction, boolean cache) {
            throw new UnsupportedOperationException(UNFIRED + ": 本加载器不提供 datagen 阶段，无法生成数据（输出 "
                    + output + "，模组 " + mods + "，cache=" + cache + "）");
        }

        public void runAll() {
            throw new UnsupportedOperationException(UNFIRED + ": 本加载器不提供 datagen 阶段，runAll 无处执行（输出 "
                    + output + "，模组 " + mods + "）");
        }
    }
}
