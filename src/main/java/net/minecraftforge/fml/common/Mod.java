package net.minecraftforge.fml.common;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.function.Supplier;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;

/**
 * 模组主类注解（上游 Forge 1.20.1 的 {@code net.minecraftforge.fml.common.Mod}，来自
 * {@code javafmllanguage-1.20.1-47.4.28.jar}——它不在 fmlcore 里，`javap` 逐项对齐）。
 *
 * <p><b>已实现</b>：
 * <ul>
 *   <li>{@link #value()}：模组 id（{@code @Mod("create")}）；上游没有默认值，我们也不给。</li>
 *   <li>{@link EventBusSubscriber}：静态事件订阅者注解，成员 {@code value()}、
 *       {@code modid()}、{@code bus()}，上游 {@code @Retention(RUNTIME) @Target(TYPE)}。
 *       这是 Forge 模组里最常见的写法之一（{@code @Mod.EventBusSubscriber(bus = Bus.MOD)} 挂
 *       {@code @SubscribeEvent} 静态方法），缺它模组的注解类型解析不到。</li>
 *   <li>{@link EventBusSubscriber.Bus}：枚举 {@code FORGE}、{@code MOD}，{@link EventBusSubscriber.Bus#bus()}
 *       返回该枚举对应的总线供应者——上游 {@code FORGE → MinecraftForge.EVENT_BUS}、
 *       {@code MOD → FMLJavaModLoadingContext.get().getModEventBus()}，我们按同一条线接。</li>
 * </ul>
 *
 * <p><b>未实现</b>：无（上游这个注解家族只有这些成员）。
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface Mod {

    /** 模组 id。 */
    String value();

    /**
     * 声明一个类里的静态 {@code @SubscribeEvent} 方法要挂到哪条总线、限定哪个模组与哪个侧别。
     *
     * <p>上游默认值：{@code value() = {Dist.CLIENT, Dist.DEDICATED_SERVER}}、{@code modid() = ""}
     * （空串表示「用主类声明的 modid」）、{@code bus() = Bus.FORGE}。
     */
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.TYPE)
    @interface EventBusSubscriber {

        /** 生效的侧别；两个都写就是两侧都挂。 */
        Dist[] value() default {Dist.CLIENT, Dist.DEDICATED_SERVER};

        /** 限定模组 id；空串表示用主类上的 {@code @Mod} 值。 */
        String modid() default "";

        /** 挂到哪条总线。 */
        Bus bus() default Bus.FORGE;

        /** 两条总线：游戏事件总线与模组生命周期总线。 */
        enum Bus {
            /** {@code MinecraftForge.EVENT_BUS}。 */
            FORGE(() -> net.minecraftforge.common.MinecraftForge.EVENT_BUS),
            /** {@code FMLJavaModLoadingContext.get().getModEventBus()}。 */
            MOD(() -> FMLJavaModLoadingContext.get().getModEventBus());

            private final Supplier<IEventBus> busSupplier;

            Bus(Supplier<IEventBus> busSupplier) {
                this.busSupplier = busSupplier;
            }

            /** 该枚举对应的总线供应者（上游同名同返回类型）。 */
            public Supplier<IEventBus> bus() {
                return busSupplier;
            }
        }
    }
}
