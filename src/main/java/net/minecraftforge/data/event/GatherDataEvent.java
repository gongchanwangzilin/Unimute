package net.minecraftforge.data.event;

import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import net.minecraft.class_2403;
import net.minecraftforge.common.data.ExistingFileHelper;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.fml.ModContainer;
import net.minecraftforge.fml.event.IModBusEvent;

/**
 * 数据生成阶段（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.data.event.GatherDataEvent}）。
 *
 * <p>模组在 mod 总线上写 {@code event.getGenerator().addProvider(event.includeServer(), new MyProvider(...))}，
 * 所以 {@link #getGenerator()} 与两个 {@code include*} 是它的全部用处；{@link #getExistingFileHelper()}
 * 也常被 provider 拿去构造。
 *
 * <p><b>实现范围</b>：{@code getGenerator}、{@code getExistingFileHelper}、{@code getInputs}、
 * {@code getModContainer}、{@code includeServer/includeClient/includeDev/includeReports}、{@code validate}
 * 十项。{@code getLookupProvider()} 返回**裸 {@code CompletableFuture}**：上游是
 * {@code CompletableFuture<HolderLookup$Provider>}，擦除后描述符一致，而那个泛型实参的类型名我们没核对过，
 * 按口径不写进垫片（调用方拿到的 future 与上游同形状）。
 *
 * <p>我们**不跑数据生成**（没有输出端），所以这些开关只回答「本次是什么模式」，不产生任何文件。
 */
public class GatherDataEvent extends Event implements IModBusEvent {

    private final ModContainer container;
    private final class_2403 generator;
    private final ExistingFileHelper existingFileHelper;
    private final boolean server;
    private final boolean client;
    private final boolean dev;
    private final boolean reports;
    private final boolean validate;

    public GatherDataEvent(ModContainer container, class_2403 generator, ExistingFileHelper existingFileHelper,
            boolean includeServer, boolean includeClient, boolean includeDev, boolean includeReports, boolean validate) {
        this.container = Objects.requireNonNull(container, "container");
        this.generator = Objects.requireNonNull(generator, "generator");
        this.existingFileHelper = Objects.requireNonNull(existingFileHelper, "existingFileHelper");
        this.server = includeServer;
        this.client = includeClient;
        this.dev = includeDev;
        this.reports = includeReports;
        this.validate = validate;
    }

    public ModContainer getModContainer() {
        return container;
    }

    /** 本次数据生成的输入（上游是模组的资源根；我们运行时没有数据源，所以是空表而不是 null）。 */
    public Collection<Path> getInputs() {
        return List.of();
    }

    public class_2403 getGenerator() {
        return generator;
    }

    public ExistingFileHelper getExistingFileHelper() {
        return existingFileHelper;
    }

    /** 见类注释：泛型实参的类型名未核对，返回裸 {@code CompletableFuture}（擦除后与上游同描述符）。 */
    @SuppressWarnings("rawtypes")
    public CompletableFuture getLookupProvider() {
        return CompletableFuture.completedFuture(null);
    }

    public boolean includeServer() {
        return server;
    }

    public boolean includeClient() {
        return client;
    }

    public boolean includeDev() {
        return dev;
    }

    public boolean includeReports() {
        return reports;
    }

    public boolean validate() {
        return validate;
    }
}
