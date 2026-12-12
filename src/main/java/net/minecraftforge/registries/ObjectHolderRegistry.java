package net.minecraftforge.registries;

import dev.unimute.host.RegistryBridge;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.class_2960;

/**
 * {@code @ObjectHolder} 的注入登记处（对标 Forge 1.20.1-47.4.28 的
 * {@code net.minecraftforge.registries.ObjectHolderRegistry}，成员逐个按 {@code javap -p -s} 抄）。
 *
 * upstream: Forge 47.4.28 {@code net.minecraftforge.registries.ObjectHolderRegistry}（成员逐个用 {@code javap -p -s} 对过）
 *
 * <p>上游的两步：{@code findObjectHolders()} 扫描所有模组类上的 {@code @ObjectHolder} 注解、把「表名 + 注册名 →
 * 那个字段」登记成 {@link Runnable}；{@code applyObjectHolders(...)} 在注册表可用之后跑这些 {@link Runnable}。
 * 模组自己的处理器通过
 * {@link #addHandler(Consumer)}（收一个 {@code Predicate<ResourceLocation>}）或
 * {@link #addHandler(class_2960, Runnable)} 挂进来。
 *
 * <p><b>我们的状态，写在明面上</b>：
 * <ul>
 *   <li>{@code addHandler} / {@code removeHandler} / {@code addValidator} 是<b>真的</b>：处理器被记下来，
 *       {@code applyObjectHolders(...)} 会按上游的顺序（先校验器、再处理器）跑它们。</li>
 *   <li>{@link #findObjectHolders()} <b>扫不了</b>：那要遍历每个模组类的注解面（上游用 ASM + 模组表），
 *       我们还没有那一步。调用它会<b>记一条能力缺口</b>（{@code RegistryBridge.shimMemberUnimplemented}），
 *       启动摘要里能读到「@ObjectHolder 没有被扫描」，而不是静默什么都不做。</li>
 *   <li>因此模组若只依赖 {@code @ObjectHolder}（不自己 addHandler），它的字段不会被填——那是缺口，
 *       不是模组的错；缺口行里写着这一条。</li>
 * </ul>
 *
 * <p><b>没声明的成员</b>：{@code applyObjectHolders(Set<Runnable>, List<Exception>)} 这类内部重载、
 * {@code scanTarget}/{@code scanClassForFields}/{@code getRegistryName} 与嵌套的
 * {@code VanillaObjectHolderData}——它们是扫描实现，谁都不该从外面调；声明出来只是空壳。
 */
public final class ObjectHolderRegistry {

    /** 上游：{@code objectHolders}（收 {@code Predicate<ResourceLocation>} 的处理器）。 */
    private static final Set<Consumer<Predicate<class_2960>>> OBJECT_HOLDERS = new LinkedHashSet<>();

    /** 上游：{@code namedHandlers}（按注册表名挂的处理器）。 */
    private static final Map<class_2960, Set<Runnable>> NAMED_HANDLERS = new LinkedHashMap<>();

    /** 上游：{@code validators}（全部处理器跑之前先跑的一批校验）。 */
    private static final List<Runnable> VALIDATORS = new ArrayList<>();

    /** 上游 {@code ALWAYS_TRUE}：一个「什么注册表都算通过」的谓词。 */
    private static final Predicate<class_2960> ALWAYS_TRUE = name -> true;

    /** 上游是普通类（有公开无参构造器）；这边没有实例状态，保留同名构造器只为形态一致。 */
    public ObjectHolderRegistry() {}

    /** 上游：挂一个处理器，它会对每个注册表名收一个谓词（判断该表是否属于它）。 */
    public static synchronized void addHandler(Consumer<Predicate<class_2960>> handler) {
        OBJECT_HOLDERS.add(Objects.requireNonNull(handler, "handler"));
    }

    /** 上游：给某张表单独挂一个处理器。 */
    public static synchronized void addHandler(class_2960 registryName, Runnable handler) {
        Objects.requireNonNull(registryName, "registryName");
        Objects.requireNonNull(handler, "handler");
        NAMED_HANDLERS.computeIfAbsent(registryName, ignored -> new LinkedHashSet<>()).add(handler);
    }

    /** 上游：撤掉一个处理器；没挂过返回 {@code false}（上游同样如此）。 */
    public static synchronized boolean removeHandler(Consumer<Predicate<class_2960>> handler) {
        Objects.requireNonNull(handler, "handler");
        return OBJECT_HOLDERS.remove(handler);
    }

    /** 上游：撤掉某张表上的一个处理器；没挂过返回 {@code false}。 */
    public static synchronized boolean removeHandler(class_2960 registryName, Runnable handler) {
        Objects.requireNonNull(registryName, "registryName");
        Objects.requireNonNull(handler, "handler");
        Set<Runnable> handlers = NAMED_HANDLERS.get(registryName);
        if (handlers == null) {
            return false;
        }
        boolean removed = handlers.remove(handler);
        if (handlers.isEmpty()) {
            NAMED_HANDLERS.remove(registryName);
        }
        return removed;
    }

    /** 上游：挂一个校验器，它在所有处理器之前跑。 */
    public static synchronized void addValidator(Runnable validator) {
        VALIDATORS.add(Objects.requireNonNull(validator, "validator"));
    }

    /**
     * 上游：扫描 {@code @ObjectHolder} 并登记注入点。
     *
     * <p>我们扫不了（没有模组类注解扫描这一步），<b>记一条能力缺口</b>再返回——不静默。
     */
    public static synchronized void findObjectHolders() {
        RegistryBridge.shimMemberUnimplemented("unimute",
                "ObjectHolderRegistry#findObjectHolders",
                "@ObjectHolder 注解扫描（上游用 ASM 遍历模组类）");
    }

    /** 上游：跑全部处理器（注册表名不过滤）。 */
    public static void applyObjectHolders() {
        apply(ALWAYS_TRUE);
    }

    /** 上游：只跑「注册表名过得了这个谓词」的处理器。 */
    public static void applyObjectHolders(Predicate<class_2960> filter) {
        apply(Objects.requireNonNull(filter, "filter"));
    }

    /** 上游：只跑某一张表的处理器。 */
    public static void applyObjectHolders(class_2960 registryName) {
        Objects.requireNonNull(registryName, "registryName");
        apply(name -> name.equals(registryName));
    }

    /**
     * 上游的跑法：先跑校验器，再跑全局处理器与按名处理器；处理器抛出的异常收集起来，最后一起抛。
     *
     * <p>「一起抛」是上游的语义，不是我们加的：只跑一半的注入会让状态停在半路上，比整段失败更难查。
     */
    private static void apply(Predicate<class_2960> filter) {
        List<Exception> errors = new ArrayList<>();
        List<Runnable> validators;
        List<Consumer<Predicate<class_2960>>> handlers;
        Map<class_2960, Set<Runnable>> named = new LinkedHashMap<>();
        synchronized (ObjectHolderRegistry.class) {
            validators = List.copyOf(VALIDATORS);
            handlers = List.copyOf(OBJECT_HOLDERS);
            NAMED_HANDLERS.forEach((name, registered) -> named.put(name, Set.copyOf(registered)));
        }
        runAll(validators, errors);
        for (Consumer<Predicate<class_2960>> handler : handlers) {
            try {
                handler.accept(filter);
            } catch (RuntimeException error) {
                errors.add(error);
            }
        }
        for (Map.Entry<class_2960, Set<Runnable>> entry : named.entrySet()) {
            if (filter.test(entry.getKey())) {
                runAll(List.copyOf(entry.getValue()), errors);
            }
        }
        if (!errors.isEmpty()) {
            IllegalStateException failure = new IllegalStateException(
                    "ObjectHolder 处理器有 " + errors.size() + " 个抛出异常（上游同样把它们合成一个异常抛出）");
            errors.forEach(failure::addSuppressed);
            throw failure;
        }
    }

    private static void runAll(List<Runnable> runnables, List<Exception> errors) {
        for (Runnable runnable : runnables) {
            try {
                runnable.run();
            } catch (RuntimeException error) {
                errors.add(error);
            }
        }
    }
}
