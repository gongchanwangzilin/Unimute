package dev.unimute.ir;

import java.util.List;
import java.util.Objects;

/**
 * 中间表示 UMIR v1.0.0 的类型化模型。字段定义见 {@code schema/umir-v1.schema.json}，
 * 人类可读字段表见 {@code docs/ir-spec-v1.md}（由测试保证与 schema 不漂移）。
 *
 * <p>设计约束：
 * <ul>
 *   <li>每个由模组声明派生的元素都带 {@link Origin}，否则无法审计转换是否忠实。</li>
 *   <li>不含时间戳、绝对路径；列表按声明排序键排序，保证转换输出逐字节确定。</li>
 *   <li>构造即校验必填字段，字段类型由静态类型保证。</li>
 * </ul>
 */
public final class UmIr {

    public static final String VERSION = "1.0.0";

    /** 我们定义的入口点插槽（不是 Fabric/Forge 的插槽名）。 */
    public enum Slot { PRE_LAUNCH, INIT, CLIENT_INIT, SERVER_INIT }

    /**
     * 侧别：模组声明的可见范围。
     *
     * <p>来源加载器的缺省值（Fabric 的 {@code environment="*"}、NeoForge {@code @Mod} 不带 {@code dist}）
     * 一律落成 {@link #BOTH}；{@code client} / {@code server} 落成 {@link #CLIENT} / {@link #SERVER}。
     * 侧别只是声明，是否生效由预检按宿主自身的侧别判定。
     */
    public enum Side {
        CLIENT,
        SERVER,
        BOTH;

        /** 该声明在给定宿主侧别上是否生效：{@code BOTH} 的声明在两侧都生效，单侧声明只与同名一侧及整合宿主兼容。 */
        public boolean appliesTo(Side hostSide) {
            Objects.requireNonNull(hostSide, "hostSide 必须显式声明，不得用 null 表示“未知”");
            return hostSide == BOTH || this == BOTH || this == hostSide;
        }
    }

    public enum DependencyKind { REQUIRED, RECOMMENDS, SUGGESTS, BREAKS, CONFLICTS }

    public enum InjectionStrategy { OVERWRITE, INJECT, REDIRECT, MODIFY_ARG, MODIFY_VARIABLE, ACCESSOR, INVOKER }

    /** 入口点写成 {@code Class::method} 时的调用形态。 */
    public enum MethodReferenceKind { STATIC, INSTANCE }

    /** 访问放宽的方式：{@code accessible} 放宽可见性、{@code extendable} 允许继承、{@code mutable} 允许改写 final。 */
    public enum AccessModifier { ACCESSIBLE, EXTENDABLE, MUTABLE }

    /** 访问放宽作用的目标种类。 */
    public enum AccessTargetKind { CLASS, METHOD, FIELD }

    /** 溯源：来源加载器、制品内路径、定位指针（JSON 指针或字节码位置）。 */
    public record Origin(String loader, String path, String pointer) {
        public Origin {
            requireText(loader, "origin.loader");
            requireText(path, "origin.path");
            requireText(pointer, "origin.pointer");
        }
    }

    public record Artifact(String fileName, String sha256, long sizeBytes) {
        public Artifact {
            requireText(fileName, "artifact.fileName");
            requireText(sha256, "artifact.sha256");
            if (!sha256.matches("[0-9a-f]{64}")) {
                throw new IllegalArgumentException("artifact.sha256 必须是 64 位小写十六进制: " + sha256);
            }
            if (sizeBytes <= 0) {
                throw new IllegalArgumentException("artifact.sizeBytes 必须为正数: " + sizeBytes);
            }
        }
    }

    /**
     * 入口点的 {@code Class::method} 引用形态。
     *
     * @param kind       {@code STATIC} 直接调用静态方法；{@code INSTANCE} 需要接收者
     * @param descriptor 被引用方法的 JVM 描述符，缺了就无法定位到唯一方法
     */
    public record MethodReference(MethodReferenceKind kind, String descriptor) {
        public MethodReference {
            Objects.requireNonNull(kind, "entrypoint.methodReference.kind");
            requireDescriptor(descriptor, "entrypoint.methodReference.descriptor");
        }
    }

    /** 一条访问放宽声明：把 {@code target}（全限定类名，或 {@code 类#成员名}）的 {@code modifier} 放宽。 */
    public record AccessWidenerDeclaration(AccessModifier modifier, AccessTargetKind kind, String target) {
        public AccessWidenerDeclaration {
            Objects.requireNonNull(modifier, "accessWidener.declaration.modifier");
            Objects.requireNonNull(kind, "accessWidener.declaration.kind");
            requireText(target, "accessWidener.declaration.target");
        }
    }

    /**
     * 一个 access widener 文件里**生效**的声明。这条是给宿主用的，不是文件级记账：
     * 类加载器要据此逐条放宽访问，所以每条都带 {@code kind} 与 {@code target}。
     *
     * @param entry        该文件在制品内的条目路径
     * @param origin       溯源；来源没写来源信息时为 null
     * @param declarations 逐条声明，去重后按 {@code kind → target → modifier} 固定排序
     */
    public record AccessWidener(String entry, Origin origin, List<AccessWidenerDeclaration> declarations) {
        public AccessWidener {
            requireText(entry, "accessWidener.entry");
            declarations = sortedDeclarations(
                    List.copyOf(Objects.requireNonNull(declarations, "accessWidener.declarations")));
        }

        public AccessWidener(String entry, List<AccessWidenerDeclaration> declarations) {
            this(entry, null, declarations);
        }
    }

    /**
     * 模组标识与模组级声明。
     *
     * @param accessWideners 生效的访问放宽声明，按 {@code entry} 排序
     * @param ignoredKeys    模组元数据里已识别但对 v1 语义无影响的键，按字典序留痕，避免静默丢弃
     */
    public record Identity(
            String id,
            String version,
            String name,
            List<AccessWidener> accessWideners,
            List<String> ignoredKeys) {
        public Identity {
            requireText(id, "mod.id");
            requireText(version, "mod.version");
            accessWideners = sortedWideners(Objects.requireNonNull(accessWideners, "mod.accessWideners"));
            ignoredKeys = sortedKeys(Objects.requireNonNull(ignoredKeys, "mod.ignoredKeys"), "mod.ignoredKeys");
        }

        /** 不带模组级放宽与留痕键的便捷构造。 */
        public Identity(String id, String version, String name) {
            this(id, version, name, List.of(), List.of());
        }
    }

    /**
     * 一个入口点。
     *
     * @param methodReference 写成 {@code Class::method} 时的引用形态；为 null 表示入口点按
     *                        {@code sourceInterface} 的约定寻找，两者都没有才算证据不足
     */
    public record Entrypoint(
            Slot slot,
            String className,
            String methodName,
            String descriptor,
            String sourceInterface,
            String classEntry,
            Origin origin,
            MethodReference methodReference) {
        public Entrypoint {
            Objects.requireNonNull(slot, "entrypoint.slot");
            requireText(className, "entrypoint.className");
            requireText(methodName, "entrypoint.methodName");
            requireText(descriptor, "entrypoint.descriptor");
            requireText(classEntry, "entrypoint.classEntry");
            Objects.requireNonNull(origin, "entrypoint.origin");
        }

        /** 不带 {@code Class::method} 引用形态的便捷构造。 */
        public Entrypoint(
                Slot slot,
                String className,
                String methodName,
                String descriptor,
                String sourceInterface,
                String classEntry,
                Origin origin) {
            this(slot, className, methodName, descriptor, sourceInterface, classEntry, origin, null);
        }
    }

    public record InjectionTarget(String targetClass, String member, InjectionStrategy strategy, Origin origin) {
        public InjectionTarget {
            requireText(targetClass, "injectionTarget.targetClass");
            requireText(member, "injectionTarget.member");
            Objects.requireNonNull(strategy, "injectionTarget.strategy");
            Objects.requireNonNull(origin, "injectionTarget.origin");
        }
    }

    /**
     * 一个 Mixin 类及其全部注入目标。
     *
     * @param side 该类生效的侧别：取「它在配置里的清单」与「{@code fabric.mod.json#/mixins} 对象形式的
     *             {@code environment}」的交集——{@code mixins} 清单两侧、{@code client} 清单仅客户端、
     *             {@code server} 清单仅服务端；来源没有任何单侧声明时为 {@link Side#BOTH}。单侧类在别的
     *             宿主侧别上不生效，由预检逐类裁剪，与模组级 {@link Mod#side()} 是两层声明。
     */
    public record MixinClass(
            String className,
            String classEntry,
            Side side,
            List<InjectionTarget> injectionTargets,
            Origin origin,
            boolean optional,
            List<String> shadowMembers) {
        public MixinClass {
            requireText(className, "mixinClass.className");
            requireText(classEntry, "mixinClass.classEntry");
            side = side == null ? Side.BOTH : side;
            injectionTargets = List.copyOf(Objects.requireNonNull(injectionTargets, "mixinClass.injectionTargets"));
            Objects.requireNonNull(origin, "mixinClass.origin");
            shadowMembers =
                    sortedKeys(Objects.requireNonNull(shadowMembers, "mixinClass.shadowMembers"), "mixinClass.shadowMembers");
        }

        /** 不带 {@code @Pseudo} 标记与 {@code @Shadow} 声明的便捷构造。 */
        public MixinClass(
                String className,
                String classEntry,
                Side side,
                List<InjectionTarget> injectionTargets,
                Origin origin) {
            this(className, classEntry, side, injectionTargets, origin, false, List.of());
        }

        /** 不带类级侧别声明的便捷构造：等价于 {@code side=BOTH}。 */
        public MixinClass(String className, String classEntry, List<InjectionTarget> injectionTargets, Origin origin) {
            this(className, classEntry, Side.BOTH, injectionTargets, origin, false, List.of());
        }
    }

    /**
     * 一个 Mixin 配置。
     *
     * @param required    配置自身的 required 声明；false 表示目标缺失时允许跳过该配置的注入
     *                    （取值优先级：config.required &gt; injectors.defaultRequire &gt; true）
     * @param ignoredKeys 已识别但对 v1 语义无影响的配置键，按字典序留痕，避免静默丢弃
     */
    public record MixinConfig(
            String configId,
            String configEntry,
            String packageName,
            boolean required,
            List<String> ignoredKeys,
            List<MixinClass> mixins,
            Origin origin) {
        public MixinConfig {
            requireText(configId, "mixin.configId");
            requireText(configEntry, "mixin.configEntry");
            requireText(packageName, "mixin.packageName");
            List<String> keys = List.copyOf(Objects.requireNonNull(ignoredKeys, "mixin.ignoredKeys"));
            ignoredKeys = List.copyOf(new java.util.TreeSet<>(keys));
            mixins = List.copyOf(Objects.requireNonNull(mixins, "mixin.mixins"));
            Objects.requireNonNull(origin, "mixin.origin");
        }
    }

    public record Dependency(String modId, DependencyKind kind, String versionRange, Origin origin) {
        public Dependency {
            requireText(modId, "dependency.modId");
            Objects.requireNonNull(kind, "dependency.kind");
            Objects.requireNonNull(origin, "dependency.origin");
        }
    }

    /** 已识别但 v1 无法转换的声明。非空即拒绝加载（CLS-006）。 */
    public record UnmappedDeclaration(String declaration, String pointer, String reason) {
        public UnmappedDeclaration {
            requireText(declaration, "unmapped.declaration");
            requireText(pointer, "unmapped.pointer");
            requireText(reason, "unmapped.reason");
        }
    }

    /**
     * 一次转换的完整产物。
     *
     * @param side 模组声明的侧别；来源没有侧别声明时为 {@link Side#BOTH}（Fabric 的 {@code "*"}）
     */
    public record Mod(
            String umirVersion,
            String sourceLoader,
            Side side,
            Artifact artifact,
            Identity mod,
            List<Entrypoint> entrypoints,
            List<MixinConfig> mixins,
            List<Dependency> dependencies,
            List<UnmappedDeclaration> unmappedDeclarations) {
        /** 不带侧别声明的便捷构造：等价于 {@code side=BOTH}。 */
        public Mod(
                String umirVersion,
                String sourceLoader,
                Artifact artifact,
                Identity mod,
                List<Entrypoint> entrypoints,
                List<MixinConfig> mixins,
                List<Dependency> dependencies,
                List<UnmappedDeclaration> unmappedDeclarations) {
            this(
                    umirVersion,
                    sourceLoader,
                    Side.BOTH,
                    artifact,
                    mod,
                    entrypoints,
                    mixins,
                    dependencies,
                    unmappedDeclarations);
        }

        public Mod {
            if (!VERSION.equals(umirVersion)) {
                throw new IllegalArgumentException("umirVersion 必须为 " + VERSION + "，实际 " + umirVersion);
            }
            requireText(sourceLoader, "sourceLoader");
            side = side == null ? Side.BOTH : side;
            Objects.requireNonNull(artifact, "artifact");
            Objects.requireNonNull(mod, "mod");
            entrypoints = List.copyOf(Objects.requireNonNull(entrypoints, "entrypoints"));
            mixins = List.copyOf(Objects.requireNonNull(mixins, "mixins"));
            dependencies = List.copyOf(Objects.requireNonNull(dependencies, "dependencies"));
            unmappedDeclarations =
                    List.copyOf(Objects.requireNonNull(unmappedDeclarations, "unmappedDeclarations"));
        }
    }

    /** JVM 方法描述符：{@code (...)} 之后必须还有返回类型，否则定位不到唯一方法。 */
    private static void requireDescriptor(String value, String field) {
        requireText(value, field);
        if (!value.matches("\\(.*\\).+")) {
            throw new IllegalArgumentException("UMIR 描述符必须形如 (参数)返回类型: " + field + " = " + value);
        }
    }

    /** 去重并按字典序固定排序；空串一律拒绝（schema 里这些数组的元素都有 minLength 1）。 */
    private static List<String> sortedKeys(List<String> keys, String field) {
        java.util.TreeSet<String> sorted = new java.util.TreeSet<>();
        for (String key : keys) {
            requireText(key, field);
            sorted.add(key);
        }
        return List.copyOf(sorted);
    }

    /** 逐条放宽声明去重后按 {@code kind → target → modifier} 固定排序，保证输出与调度无关。 */
    private static List<AccessWidenerDeclaration> sortedDeclarations(List<AccessWidenerDeclaration> declarations) {
        java.util.TreeSet<AccessWidenerDeclaration> sorted = new java.util.TreeSet<>(
                java.util.Comparator.comparing(AccessWidenerDeclaration::kind)
                        .thenComparing(AccessWidenerDeclaration::target)
                        .thenComparing(AccessWidenerDeclaration::modifier));
        sorted.addAll(declarations);
        return List.copyOf(sorted);
    }

    private static List<AccessWidener> sortedWideners(List<AccessWidener> wideners) {
        List<AccessWidener> sorted = new java.util.ArrayList<>(wideners);
        sorted.sort(java.util.Comparator.comparing(AccessWidener::entry));
        return List.copyOf(sorted);
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("UMIR 必填字段不得为空: " + field);
        }
    }
}
