package net.minecraftforge.registries;

import com.mojang.serialization.Codec;
import dev.unimute.host.RegistryBridge;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.class_2378;
import net.minecraft.class_5321;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.fml.event.IModBusEvent;

/**
 * 「我要一张数据包驱动的注册表」事件（对标 Forge 1.20.1-47.4.28 的
 * {@code net.minecraftforge.registries.DataPackRegistryEvent}；成员按 {@code javap -p -s} 对齐）。
 *
 * upstream: Forge 47.4.28 {@code net.minecraftforge.registries.DataPackRegistryEvent}
 *
 * <p>上游的用法：mod 在总线上订阅 {@link NewRegistry}，调
 * {@code event.dataPackRegistry(ResourceKey, Codec)}（或再给一个网络 codec），Forge 在数据包装载阶段按这份清单
 * 造出对应的原版 {@code Registry}，世界数据里的元素就按 codec 反序列化进来。
 *
 * <p><b>我们的状态，写在明面上</b>：造数据包注册表这一步我们<b>没有</b>（它要求接入 DataPack 装载与 codec 反序列化）。
 * 所以 {@link NewRegistry#dataPackRegistry} 会把参数<b>记下来</b>（{@link NewRegistry#declarations()} 可读，
 * 供诊断与将来接线），同时经 {@code RegistryBridge.shimMemberUnimplemented} <b>记一条能力缺口</b>——
 * 启动摘要里能读到「这张数据包注册表没有被创建」，而不是让模组以为注册成功、在世界加载时拿到一张空表。
 *
 * <p><b>没声明的成员</b>：包内的 {@code process()} 与嵌套的 {@code DataPackRegistryData}——那是上游的装填实现，
 * 外部不可见；声明出来就是空壳。
 */
public class DataPackRegistryEvent extends Event implements IModBusEvent {

    public DataPackRegistryEvent() {}

    /** 一条 {@code dataPackRegistry(...)} 声明（上游的 {@code DataPackRegistryData} 的公开影子）。 */
    public record Declaration<T>(class_5321<class_2378<T>> key, Codec<T> codec, Codec<T> networkCodec) {

        public Declaration {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(codec, "codec");
        }
    }

    /** 上游的「新建数据包注册表」子事件。 */
    public static final class NewRegistry extends DataPackRegistryEvent {

        private final List<Declaration<?>> declarations = new ArrayList<>();

        public NewRegistry() {}

        /** 上游：只给磁盘侧 codec（网络 codec 为 {@code null}）。 */
        public <T> void dataPackRegistry(class_5321<class_2378<T>> key, Codec<T> codec) {
            declare(key, codec, null);
        }

        /**
         * 上游：磁盘侧与网络侧各一个 codec。
         *
         * <p>我们只登记、不建表，并记一条能力缺口（见类文档）。
         */
        public <T> void dataPackRegistry(class_5321<class_2378<T>> key, Codec<T> codec, Codec<T> networkCodec) {
            declare(key, codec, networkCodec);
        }

        /** 这批声明（诊断与将来接 DataPack 装载时读它；产品路径现在不消费）。 */
        public List<Declaration<?>> declarations() {
            return List.copyOf(this.declarations);
        }

        private <T> void declare(class_5321<class_2378<T>> key, Codec<T> codec, Codec<T> networkCodec) {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(codec, "codec");
            this.declarations.add(new Declaration<>(key, codec, networkCodec));
            RegistryBridge.shimMemberUnimplemented(key.method_29177().method_12836(),
                    "DataPackRegistryEvent#dataPackRegistry",
                    "数据包注册表的创建（上游在 DataPack 装载阶段造 Registry 并按 codec 反序列化）");
        }
    }
}
