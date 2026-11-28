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

    public record Identity(String id, String version, String name) {
        public Identity {
            requireText(id, "mod.id");
            requireText(version, "mod.version");
        }
    }

    public record Entrypoint(
            Slot slot,
            String className,
            String methodName,
            String descriptor,
            String sourceInterface,
            String classEntry,
            Origin origin) {
        public Entrypoint {
            Objects.requireNonNull(slot, "entrypoint.slot");
            requireText(className, "entrypoint.className");
            requireText(methodName, "entrypoint.methodName");
            requireText(descriptor, "entrypoint.descriptor");
            requireText(classEntry, "entrypoint.classEntry");
            Objects.requireNonNull(origin, "entrypoint.origin");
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
            Origin origin) {
        public MixinClass {
            requireText(className, "mixinClass.className");
            requireText(classEntry, "mixinClass.classEntry");
            side = side == null ? Side.BOTH : side;
            injectionTargets = List.copyOf(Objects.requireNonNull(injectionTargets, "mixinClass.injectionTargets"));
            Objects.requireNonNull(origin, "mixinClass.origin");
        }

        /** 不带类级侧别声明的便捷构造：等价于 {@code side=BOTH}。 */
        public MixinClass(String className, String classEntry, List<InjectionTarget> injectionTargets, Origin origin) {
            this(className, classEntry, Side.BOTH, injectionTargets, origin);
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

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("UMIR 必填字段不得为空: " + field);
        }
    }
}
