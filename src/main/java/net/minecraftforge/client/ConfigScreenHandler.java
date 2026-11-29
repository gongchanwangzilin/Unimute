package net.minecraftforge.client;

import dev.unimute.host.shims.ExtensionPoints;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.class_310;
import net.minecraft.class_437;
import net.minecraftforge.forgespi.language.IModInfo;
import net.minecraftforge.fml.IExtensionPoint;

/**
 * Forge 1.20.1 的 {@code net.minecraftforge.client.ConfigScreenHandler}：模组「Mods 列表里那一格配置屏」的入口。
 *
 * <p><b>为什么必须有它</b>：真实制品 {@code cloth-config-11.1.136-forge.jar} 的入口点
 * {@code me.shedaniel.clothconfig.ClothConfigForge#<init>} 里第一件事就是调
 * {@code ModLoadingContext.get().registerExtensionPoint(ConfigScreenHandler.ConfigScreenFactory.class, () -> new ConfigScreenFactory(...))}。
 * 我们此前没有这两个类型，整个模组在入口点阶段被判 {@code MOD_CLASS_UNRESOLVED}（行为是对的，游戏继续），
 * 但**没有任何模组的入口点真正跑起来**。
 *
 * <p><b>上游原文</b>（{@code forge-1.20.1-47.4.28-universal.jar}，{@code javap -p -c} 原样）：
 * <pre>
 * public class net.minecraftforge.client.ConfigScreenHandler {
 *   public static java.util.Optional&lt;java.util.function.BiFunction&lt;Minecraft, Screen, Screen&gt;&gt;
 *       getScreenFactoryFor(net.minecraftforge.forgespi.language.IModInfo);
 *     //  ModList.get().getModContainerById(info.getModId())
 *     //     .flatMap(c -&gt; c.getCustomExtension(ConfigScreenFactory.class))
 *     //     .map(ConfigScreenFactory::screenFunction)
 * }
 * public final class ConfigScreenHandler$ConfigScreenFactory extends Record
 *         implements net.minecraftforge.fml.IExtensionPoint&lt;ConfigScreenFactory&gt; {
 *   public ConfigScreenFactory(java.util.function.Function&lt;Screen, Screen&gt;);
 *   public ConfigScreenFactory(java.util.function.BiFunction&lt;Minecraft, Screen, Screen&gt;);
 *   public java.util.function.BiFunction&lt;Minecraft, Screen, Screen&gt; screenFunction();
 * }
 * </pre>
 * 注意上游取的是 {@code IModInfo} 而不是 {@code ModContainer}：容器那条路要 {@code getCustomExtension}，
 * 而 {@code IModInfo#getModId()} 是唯一我们答得出的键（见 {@code IModInfo} 的说明）。
 *
 * <p><b>诚实边界</b>：我们能答的只有「某个模组登记过哪个工厂」。取不到就回 {@link Optional#empty()}——
 * 这不是假值，而是「这个模组没有登记配置屏」这个事实的表示（上游也只用一个 {@code Optional} 表达它）。
 * 我们<b>不</b>实现「点开 Mods 列表那格」的界面：宿主自己的 Mods 屏读的是加载报告，不是这一个扩展点。
 */
public class ConfigScreenHandler {

    /** 上游的构造器是公开无参的（{@code javap} 原文）；模组不会自己 new 它，但描述符要能解析。 */
    public ConfigScreenHandler() {}

    /**
     * 某个模组登记的配置屏工厂。
     *
     * @param info 模组元数据；只读它的 {@code getModId()}
     * @return 该模组登记的工厂；没登记过（或显式登记为 {@code null}）回 {@code Optional.empty()}
     */
    public static Optional<BiFunction<class_310, class_437, class_437>> getScreenFactoryFor(IModInfo info) {
        return ExtensionPoints.find(info.getModId(), ConfigScreenFactory.class)
                .map(Supplier::get)
                .map(ConfigScreenFactory.class::cast)
                .map(ConfigScreenFactory::screenFunction);
    }

    /**
     * 配置屏工厂：上游是个 {@code record}，因为 {@code IExtensionPoint&lt;T extends Record&gt;} 这么要求
     * （扩展点类型必须是 record 才能被容器按类型登记）。
     *
     * <p>两个构造器都是上游的：{@code Function<Screen, Screen>} 那条把「不关心客户端实例」的写法折成
     * {@code BiFunction}，实现就是 {@code (client, parent) -> screenFunction.apply(parent)}（上游字节码里是
     * 一个 {@code invokedynamic#apply} 的 lambda，语义相同）。
     *
     * @param screenFunction 客户端实例 + 父屏 → 配置屏；上游签名是
     *                       {@code BiFunction<Minecraft, Screen, Screen>}，泛型擦除后与本声明相同
     */
    public record ConfigScreenFactory(BiFunction<class_310, class_437, class_437> screenFunction)
            implements IExtensionPoint<ConfigScreenFactory> {

        public ConfigScreenFactory(Function<class_437, class_437> screenFunction) {
            this((client, parent) -> screenFunction.apply(parent));
        }
    }
}
