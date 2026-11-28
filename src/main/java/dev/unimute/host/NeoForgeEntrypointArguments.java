package dev.unimute.host;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import org.objectweb.asm.Type;

/**
 * 宿主第一版入口点实参能力声明：只认 {@code IEventBus} 与 {@code ModContainer}。
 *
 * <p>为什么只有这两个：NeoForge 的模组构造阶段按参数类型注入对象，实测真实制品里出现的是
 * {@code IEventBus}（事件总线）、{@code ModContainer}（模组容器句柄）与 {@code Dist}（侧标记）。
 * 前两个是宿主能自己造出来的「每个模组一份」的句柄，语义可以对着 FML 复述；{@code Dist} 是平台穷举常量，
 * 不是宿主分发对象——把它放进清单等于承认「宿主可以伪造一个侧标记」，所以排除（理由见
 * {@code docs/entrypoint-argument-contract.md} 第 3 节）。
 *
 * <p>声明源是 {@link #SUPPLIED_TYPES}：预检读它，运行时取参也只认它。{@link #with} 拒绝为清单外的类型
 * 安装实参来源，因此实现方无法在运行时偷偷扩写能力（这会重新打开「预检说不行、运行时其实行」的反向漏洞）。
 *
 * <p>本轮只落地契约：{@link #declared()} 没有安装任何实参来源，宿主执行器尚未实现。调用
 * {@link #argumentsFor} 会在缺失来源时以 {@link IllegalStateException} 点名缺哪个类型——
 * 不允许用占位对象顶替（那会让入口点带着假总线跑起来）。
 */
public final class NeoForgeEntrypointArguments implements EntrypointArgumentProvider {

    /** NeoForge 事件总线的二进制名。注入的总线必须是该模组自己的那条，而不是全局总线。 */
    public static final String EVENT_BUS = "net/neoforged/bus/api/IEventBus";

    /** NeoForge 模组容器句柄的二进制名。 */
    public static final String MOD_CONTAINER = "net/neoforged/fml/ModContainer";

    /** 宿主可提供的入口点参数类型：唯一声明源，预检与运行时都从这里读。 */
    public static final Set<String> SUPPLIED_TYPES = Set.of(EVENT_BUS, MOD_CONTAINER);

    private final Map<String, Function<String, Object>> sources;

    private NeoForgeEntrypointArguments(Map<String, Function<String, Object>> sources) {
        this.sources = Map.copyOf(sources);
    }

    /**
     * 只有能力声明、还没有任何实参来源的实例。启动装配用它做预检：没有这个实例，「参数可加载」就没有判定方。
     */
    public static NeoForgeEntrypointArguments declared() {
        return new NeoForgeEntrypointArguments(Map.of());
    }

    /**
     * 为某个已声明类型安装实参来源（参数是模组类名，返回值是该模组对应的对象）。
     *
     * @throws IllegalArgumentException 类型不在 {@link #SUPPLIED_TYPES} 内：声明清单不能被运行时扩写
     */
    public NeoForgeEntrypointArguments with(String internalTypeName, Function<String, Object> source) {
        if (!supplies(internalTypeName)) {
            throw new IllegalArgumentException("类型不在宿主可提供清单内，不能安装实参来源: " + internalTypeName
                    + "（清单: " + ordered(SUPPLIED_TYPES) + "）");
        }
        Map<String, Function<String, Object>> updated = new java.util.LinkedHashMap<>(sources);
        updated.put(internalTypeName, Objects.requireNonNull(source, "实参来源不得为 null: " + internalTypeName));
        return new NeoForgeEntrypointArguments(updated);
    }

    @Override
    public Set<String> suppliedTypes() {
        return SUPPLIED_TYPES;
    }

    @Override
    public Object[] argumentsFor(String ownerClass, String descriptor) {
        Type[] arguments = Type.getArgumentTypes(descriptor);
        Object[] values = new Object[arguments.length];
        for (int index = 0; index < arguments.length; index++) {
            String typeName = EntrypointArgumentProvider.typeName(arguments[index]);
            if (!supplies(typeName)) {
                throw new IllegalArgumentException("宿主不提供入口点参数类型 " + typeName + "（可提供: "
                        + ordered(SUPPLIED_TYPES) + "），拒绝为 " + ownerClass + " 的入口点 " + descriptor + " 造实参");
            }
            Function<String, Object> source = sources.get(typeName);
            if (source == null) {
                throw new IllegalStateException("宿主执行器尚未安装 " + typeName + " 的实参来源：入口点 "
                        + ownerClass + descriptor + " 的参数类型在声明清单内，但没有可用对象，禁止用占位对象顶替");
            }
            values[index] = source.apply(ownerClass);
        }
        return values;
    }

    private static List<String> ordered(Set<String> types) {
        return List.copyOf(new TreeSet<>(types));
    }
}
