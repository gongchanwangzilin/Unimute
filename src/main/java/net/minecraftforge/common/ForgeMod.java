package net.minecraftforge.common;

import java.util.function.Supplier;
import net.minecraft.class_1320;
import net.minecraft.class_1329;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

/**
 * Forge 自己的那个「模组」（对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.common.ForgeMod}）。
 *
 * <p>上游它是个大杂烩：一堆 {@code RegistryObject} 常量（泳速、名牌距离、牛奶流体…）与 {@code getInstance()}。
 * 模组对它的引用面很窄，但会读下面这六个 attribute 的 {@code .get()}——拿到 null 就是运行期 NPE。
 *
 * <p><b>已实现</b>：{@link #enableMilkFluid()}（见方法 javadoc）；六个 attribute
 * （{@code SWIM_SPEED}、{@code NAMETAG_DISTANCE}、{@code ENTITY_GRAVITY}、{@code BLOCK_REACH}、
 * {@code ENTITY_REACH}、{@code STEP_HEIGHT_ADDITION}）。名字、默认值、区间与 {@code setSyncable(true)} 全部照抄
 * 47.4.28 universal jar 的 {@code <clinit>} 与 {@code lambda$static$2..$7}
 * （{@code python cdec.py <jar> net/minecraftforge/common/ForgeMod.class 'lambda$static$2'} 可重跑）。
 * 两处按字段名猜必错的地方：名牌距离的描述键是 {@code forge.name_tag_distance}（带 {@code tag}），
 * 而台阶加成是 {@code forge.step_height}（不带 {@code addition}）。
 *
 * <p><b>未实现</b>：{@code MILK} / {@code FLOWING_MILK}（上游类型是 {@code RegistryObject<Fluid>}，
 * 需要 {@code ForgeFlowingFluid} 与真实的 {@code Fluid} 子类）、{@code LAVA_TYPE}、{@code getInstance()}。
 * 这些**故意不声明成 null 常量**——调它们会得到 {@code NoSuchFieldError}（明确），而不是一个看着像注册项、
 * 实际是 null 的假值。
 */
public final class ForgeMod {

    /** 能力缺口码：牛奶流体这一族我们还没承载。 */
    static final String MILK_FLUID_GAP = "FORGE_MILK_FLUID_UNSUPPORTED";

    /** 注册表命名空间：上游 {@code DeferredRegister.create(ForgeRegistries.ATTRIBUTES, "forge")}。 */
    static final String NAMESPACE = "forge";

    private static final DeferredRegister<Object> ATTRIBUTES =
            DeferredRegister.create(ForgeRegistries.ATTRIBUTES, NAMESPACE);

    /** 泳速：{@code new RangedAttribute("forge.swim_speed", 1.0D, 0.0D, 1024.0D).setSyncable(true)}。 */
    public static final RegistryObject<class_1320> SWIM_SPEED = attribute("swim_speed", ForgeMod::swimSpeed);

    /** 名牌可见距离：{@code new RangedAttribute("forge.name_tag_distance", 64.0D, 0.0D, 64.0D).setSyncable(true)}。 */
    public static final RegistryObject<class_1320> NAMETAG_DISTANCE =
            attribute("nametag_distance", ForgeMod::nameTagDistance);

    /** 实体重力：{@code new RangedAttribute("forge.entity_gravity", 0.08D, -8.0D, 8.0D).setSyncable(true)}。 */
    public static final RegistryObject<class_1320> ENTITY_GRAVITY =
            attribute("entity_gravity", ForgeMod::entityGravity);

    /** 方块交互距离：{@code new RangedAttribute("forge.block_reach", 4.5D, 0.0D, 1024.0D).setSyncable(true)}。 */
    public static final RegistryObject<class_1320> BLOCK_REACH = attribute("block_reach", ForgeMod::blockReach);

    /** 实体交互距离：{@code new RangedAttribute("forge.entity_reach", 3.0D, 0.0D, 1024.0D).setSyncable(true)}。 */
    public static final RegistryObject<class_1320> ENTITY_REACH = attribute("entity_reach", ForgeMod::entityReach);

    /** 台阶高度加成：{@code new RangedAttribute("forge.step_height", 0.0D, -512.0D, 512.0D).setSyncable(true)}。 */
    public static final RegistryObject<class_1320> STEP_HEIGHT_ADDITION =
            attribute("step_height_addition", ForgeMod::stepHeightAddition);

    private static boolean milkFluidReported;

    private ForgeMod() {}

    /*
     * 六个 attribute 的构造器做成包内可见的静态工厂，是为了让夹具能直接断言「描述键 / 默认值」这两样取值——
     * 它们不依赖注册表落地，所以断言能落在真实对象上，而不是断言「字段存在」。
     */

    static class_1320 swimSpeed() {
        return ranged("forge.swim_speed", 1.0D, 0.0D, 1024.0D);
    }

    static class_1320 nameTagDistance() {
        return ranged("forge.name_tag_distance", 64.0D, 0.0D, 64.0D);
    }

    static class_1320 entityGravity() {
        return ranged("forge.entity_gravity", 0.08D, -8.0D, 8.0D);
    }

    static class_1320 blockReach() {
        return ranged("forge.block_reach", 4.5D, 0.0D, 1024.0D);
    }

    static class_1320 entityReach() {
        return ranged("forge.entity_reach", 3.0D, 0.0D, 1024.0D);
    }

    static class_1320 stepHeightAddition() {
        return ranged("forge.step_height", 0.0D, -512.0D, 512.0D);
    }

    /** {@code RangedAttribute} 的构造 + 上游统一带的 {@code setSyncable(true)}（{@code method_26829}）。 */
    private static class_1320 ranged(String descriptionId, double defaultValue, double min, double max) {
        return new class_1329(descriptionId, defaultValue, min, max).method_26829(true);
    }

    /**
     * 延迟项：与 {@code DeferredRegister#register} 同一批对象，落地由 {@code RegistryBridge} 在
     * {@code boot:registry-active} 之后完成（{@code RegistryBridge.land(ClassLoader)}）。
     *
     * <p>{@code ForgeRegistries.ATTRIBUTES} 声明成 {@code IForgeRegistry<Object>}（上游同一个字段也是擦除形态），
     * 所以这里要窄化一次；擦除后都是 {@code RegistryObject}，转换不改变任何运行时事实。
     */
    @SuppressWarnings("unchecked")
    private static RegistryObject<class_1320> attribute(String path, Supplier<class_1320> factory) {
        return (RegistryObject<class_1320>) (RegistryObject<?>) ATTRIBUTES.register(path, factory::get);
    }

    /**
     * 上游：把牛奶流体注册进 {@code ForgeRegistries.FLUID_TYPES} 与流体注册表，并让桶能装它。
     *
     * <p>我们没有这一族（{@code ForgeFlowingFluid}、{@code Fluid} 子类都没做），所以不做假动作：
     * 记一条带码的缺口行，返回与上游一致的 {@code void}。模组不会因此崩溃，但玩家与世界也不会凭空多出牛奶。
     */
    public static void enableMilkFluid() {
        if (!milkFluidReported) {
            milkFluidReported = true;
            System.out.println("GAP " + MILK_FLUID_GAP
                    + " mod=create decl=ForgeMod.enableMilkFluid()"
                    + " —— 牛奶流体要 FluidType/ForgeFlowingFluid 与桶物品三条链同时到位，"
                    + "这一族我们还没实现，本次调用没有产生任何注册项");
        }
    }
}
