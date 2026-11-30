package dev.unimute.host;

import java.util.List;

/**
 * Forge 侧的垫片清单与自检：模组以为自己在对 FML 说话，实际对话对象是我们。
 *
 * <p>按「身份按来源格式作答」的原则，这些类型由我们提供：
 * {@code net.minecraftforge.eventbus.api.IEventBus}（总线接口）、
 * {@code net.minecraftforge.fml.ModContainer} / {@code ModLoadingContext} /
 * {@code javafmlmod.FMLJavaModLoadingContext}（容器与上下文）、
 * {@code net.minecraftforge.fml.common.Mod}（注解，含 {@code EventBusSubscriber}）。
 *
 * <p><b>为什么这里不再生成字节</b>：它们现在全是源码垫片（{@code src/main/java/net/minecraftforge/**}），
 * 由 {@link HostClassLoader} 的垫片前缀路径供字节。此前本类用 ASM 生成 {@code ModContainer} 等类型，
 * 与源码垫片<b>同名两份</b>——谁先定义谁说话，而两份的形状还不一样（生成的是类、源码当时写成接口），
 * 模组的 {@code invokevirtual} 撞上接口会直接 {@code IncompatibleClassChangeError}。
 * 同一个名字只允许一份定义，这是硬规矩。
 *
 * <p>{@link #install()} 只核对「宣布的都真的有字节」，取不到就抛 {@code HOST_SHIM_BYTES_ABSENT}。
 */
public final class ForgeCompat {

    private static final String IEVENT_BUS = "net/minecraftforge/eventbus/api/IEventBus";
    private static final String MOD_CONTAINER = "net/minecraftforge/fml/ModContainer";
    private static final String MOD_LOADING_CONTEXT = "net/minecraftforge/fml/ModLoadingContext";
    private static final String FML_CONTEXT = "net/minecraftforge/fml/javafmlmod/FMLJavaModLoadingContext";
    private static final String MOD_ANNOTATION = "net/minecraftforge/fml/common/Mod";

    /** 宿主为 Forge 制品提供的类型清单（内部名），顺序固定，供报告与预检共用。 */
    public static final List<String> SUPPLIED_TYPES =
            List.of(IEVENT_BUS, MOD_CONTAINER, MOD_LOADING_CONTEXT, FML_CONTEXT);

    /** 注解类型的清单：与 {@link #SUPPLIED_TYPES} 分开列，因为它们不作为入口点实参出现，但同样必须存在。 */
    public static final List<String> SUPPLIED_ANNOTATIONS = List.of(MOD_ANNOTATION);

    private ForgeCompat() {}

    /**
     * 核对垫片是否都有字节。
     *
     * @return 核过的类型数（{@link #SUPPLIED_TYPES} 与 {@link #SUPPLIED_ANNOTATIONS} 的条数之和）
     * @throws IllegalStateException 某个对外宣布的类型在编译产物里取不到字节
     */
    public static int install() {
        for (String internal : SUPPLIED_TYPES) {
            requireShimBytes(internal);
        }
        for (String internal : SUPPLIED_ANNOTATIONS) {
            requireShimBytes(internal);
        }
        return SUPPLIED_TYPES.size() + SUPPLIED_ANNOTATIONS.size();
    }

    private static void requireShimBytes(String internal) {
        if (HostClassLoader.shimBytes(internal).isEmpty()) {
            throw new IllegalStateException("HOST_SHIM_BYTES_ABSENT: 我们对外宣布提供 " + internal
                    + "，编译产物里却取不到它的字节——这是构建缺文件，不是模组缺陷");
        }
    }
}
