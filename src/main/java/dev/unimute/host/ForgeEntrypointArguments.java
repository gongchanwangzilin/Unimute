package dev.unimute.host;

import java.lang.reflect.Field;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;

/**
 * Forge 侧入口点实参：模组构造器要 {@code FMLJavaModLoadingContext} / {@code IEventBus} /
 * {@code ModContainer} 时，宿主给出的是<b>我们自己的</b>垫片对象，不是 FML 拉起来的对象。
 *
 * <p>能力声明只有一处：{@link #suppliedTypes()} 读 {@link ForgeCompat#SUPPLIED_TYPES}，与预检共用；
 * 取对象时按二进制名反射调用垫片单例（垫片由 {@link ForgeCompat} 在宿主加载器里生成）。
 *
 * <p>拿不到单例时抛 {@link IllegalStateException} 点名缺哪个类型——不允许用占位对象顶替，
 * 那会让 Forge 模组的构造器带着假总线跑起来。
 */
public final class ForgeEntrypointArguments implements EntrypointArgumentProvider {

    private static final String CLAUSE_NOTE = "Forge 侧兼容垫片由宿主生成，实参必须是垫片单例";

    private final Function<String, Object> lookup;

    private ForgeEntrypointArguments(Function<String, Object> lookup) {
        this.lookup = lookup;
    }

    /**
     * 绑定到一个类加载器：按类型名反射取垫片单例（{@code INSTANCE} 字段）。
     *
     * @param loader 已安装 {@link ForgeCompat} 垫片的宿主加载器
     */
    public static ForgeEntrypointArguments on(ClassLoader loader) {
        return new ForgeEntrypointArguments(binaryName -> {
            Class<?> type;
            try {
                type = Class.forName(binaryName.replace('/', '.'), true, loader);
            } catch (ClassNotFoundException absent) {
                throw new IllegalStateException(
                        "宿主加载器里没有 Forge 兼容垫片 " + binaryName + "（" + CLAUSE_NOTE + "）");
            }
            try {
                Field instance = type.getDeclaredField("INSTANCE");
                instance.setAccessible(true);
                return instance.get(null);
            } catch (NoSuchFieldException | IllegalAccessException noInstance) {
                throw new IllegalStateException(
                        "Forge 兼容垫片 " + binaryName + " 没有可用的单例 INSTANCE（" + CLAUSE_NOTE + "）: "
                                + noInstance.getClass().getName());
            }
        });
    }

    @Override
    public Set<String> suppliedTypes() {
        return Set.copyOf(ForgeCompat.SUPPLIED_TYPES);
    }

    @Override
    public Object[] argumentsFor(String ownerClass, String descriptor) {
        org.objectweb.asm.Type[] argumentTypes = org.objectweb.asm.Type.getArgumentTypes(descriptor);
        Object[] values = new Object[argumentTypes.length];
        for (int index = 0; index < argumentTypes.length; index++) {
            String typeName = EntrypointArgumentProvider.typeName(argumentTypes[index]);
            if (!supplies(typeName)) {
                throw new IllegalArgumentException("Forge 实参来源不提供类型 " + typeName + "（可提供: "
                        + new TreeSet<>(ForgeCompat.SUPPLIED_TYPES) + "）");
            }
            values[index] = lookup.apply(typeName);
        }
        return values;
    }

    /** 报告用的一行能力说明：宿主能提供哪些 Forge 侧类型。 */
    public static String describe(Set<String> suppliedByNeoForge) {
        return "entrypoint-args forge=" + new TreeSet<>(ForgeCompat.SUPPLIED_TYPES) + " neoforge="
                + new TreeSet<>(suppliedByNeoForge);
    }

    /** 两种来源的合并：模组是 Fabric/Forge/NeoForge 混合时，构造器参数可能来自任一侧。 */
    public static EntrypointArgumentProvider combined(
            EntrypointArgumentProvider neoForge, EntrypointArgumentProvider forge) {
        return new EntrypointArgumentProvider() {
            @Override
            public Set<String> suppliedTypes() {
                Set<String> union = new TreeSet<>(neoForge.suppliedTypes());
                union.addAll(forge.suppliedTypes());
                return Set.copyOf(union);
            }

            @Override
            public Object[] argumentsFor(String ownerClass, String descriptor) {
                org.objectweb.asm.Type[] argumentTypes = org.objectweb.asm.Type.getArgumentTypes(descriptor);
                Object[] values = new Object[argumentTypes.length];
                for (int index = 0; index < argumentTypes.length; index++) {
                    String typeName = EntrypointArgumentProvider.typeName(argumentTypes[index]);
                    EntrypointArgumentProvider source = neoForge.supplies(typeName) ? neoForge : forge;
                    values[index] = source.argumentsFor(ownerClass, "(" + argumentTypes[index].getDescriptor()
                            + ")V")[0];
                }
                return values;
            }
        };
    }
}
