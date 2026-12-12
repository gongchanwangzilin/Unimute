package dev.unimute.ir;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;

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

    public enum InjectionStrategy { OVERWRITE, INJECT, REDIRECT, MODIFY_ARG, MODIFY_VARIABLE, MODIFY_CONSTANT, ACCESSOR, INVOKER }

    /** 入口点写成 {@code Class::method} 时的调用形态。 */
    public enum MethodReferenceKind { STATIC, INSTANCE }

    /**
     * {@code @Slice} 里一个 {@code @At} 的形态。
     *
     * <p>{@link #UNRECOGNIZED} 是**必须存在的**：注解里写了我们还不解释的 {@code @At}（新版本新加的
     * value、第三方注入点的自定义形态），这类不能和「没写 slice」塌成同一种空值——前者要显式拒绝，
     * 后者才是正常情形。
     */
    public enum SliceAtKind { INVOKE, FIELD, NEW, INSTANTIATE, CONSTANT, JUMP, UNRECOGNIZED }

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

    /**
     * 一条「本制品声明自己不兼容谁」：制品元数据，不是判决。
     *
     * <p>三种描述符把这个信息写在三个不同的键上（Fabric 的 {@code breaks}、Forge 的
     * {@code type="incompatible"}、NeoForge 的 {@code incompatible}），转换层把它们都折成
     * {@code DependencyKind.BREAKS}，再由转换方按 kind 筛出来填在这里，**带上它来自哪份描述符文件**。
     *
     * <p>它为什么在 IR 而不是在 {@code convert/**}：这是制品元数据，冲突仲裁（UNIM-74）要读它，
     * 而仲裁方不该依赖转换层的内部类型。
     *
     * @param modId        被声明为不兼容的 mod id
     * @param versionRange 版本区间原文；<b>可为 null</b>，null 表示该声明没写版本（＝不限定版本），
     *                     不表示「我们没解析出来」——读不懂的区间不会变成 null，它会在转换层带码拒绝
     * @param source       这条声明来自制品内的哪份描述符文件（例如 {@code fabric.mod.json}）
     */
    public record Break(String modId, String versionRange, String source) {}

    /**
     * 制品本身。
     *
     * @param breaks 本制品声明的「不兼容」条目，按 {@code (modId, versionRange, source)} 固定排序；
     *               <b>可为 null</b>，null 与空表同义（＝没有此类声明）。这一栏不参与拒绝判决，
     *               只由冲突仲裁消费
     */
    public record Artifact(String fileName, String sha256, long sizeBytes, List<Break> breaks) {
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

        /** 老的四参形态：{@code breaks} 缺省为 null（＝没有此类声明）。 */
        public Artifact(String fileName, String sha256, long sizeBytes) {
            this(fileName, sha256, sizeBytes, null);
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

    /**
     * 一条访问放宽声明：把 {@code target}（全限定类名，或 {@code 类#成员名}）的 {@code modifier} 放宽。
     *
     * @param transitive {@code transitive-*} 声明（AW v2）：上游语义是「这条放宽也传递给依赖方」。
     *                   它与 {@code modifier} 是两条正交轴——{@code modifier} 说放宽什么，
     *                   {@code transitive} 说给谁——所以是一个独立字段，而不是三个新枚举值：
     *                   枚举值会让按 {@code modifier.name()} 建键的查询（{@code AccessWidenerView}）
     *                   对 {@code TRANSITIVE_ACCESSIBLE} 静默不命中。
     */
    public record AccessWidenerDeclaration(AccessModifier modifier, AccessTargetKind kind, String target, boolean transitive) {
        public AccessWidenerDeclaration {
            Objects.requireNonNull(modifier, "accessWidener.declaration.modifier");
            Objects.requireNonNull(kind, "accessWidener.declaration.kind");
            requireText(target, "accessWidener.declaration.target");
        }

        /** 不带传递声明的便捷构造：{@code transitive=false}。 */
        public AccessWidenerDeclaration(AccessModifier modifier, AccessTargetKind kind, String target) {
            this(modifier, kind, target, false);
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
     * 一条别名供货声明（{@code fabric.mod.json} 的 {@code provides}）。
     *
     * <p>这是**生效字段**，不是台账：依赖解析用它在装配阶段判「某个 {@code REQUIRED} 是否被满足」——
     * fabric-api 就是靠 {@code provides: [fabric]} 给整个 Fabric 生态供货的。所以它必须进 IR、
     * 必须被装配层读到；只记进缺口记录等于没实现。
     *
     * @param modId  本制品声明自己提供的模组标识，形状与 {@link Identity#id()} 相同
     * @param origin 溯源；来源文件没写来源信息时为 null
     */
    public record Provided(String modId, Origin origin) {
        public Provided {
            requireText(modId, "mod.provides.modId");
        }
    }

    /**
     * 模组标识与模组级声明。
     *
     * @param authors        作者名，<b>按制品原文</b>逐条保留、缺失为空列表（不编默认值）。Fabric 的
     *                       {@code authors} 两种形态（字符串数组、{@code {name, contact}} 对象数组）都取
     *                       {@code name}，{@code contact} 是联系方式不是名字；Forge / NeoForge 的
     *                       {@code authors} 是一个自由文本字段，整串作为一个元素，<b>不按逗号拆</b>——
     *                       拆开会把 {@code "Smith, John"} 这种名字改坏。谁要分行显示，谁自己拆。
     *                       这一栏只为展示，不参与任何加载判定；顺序按制品声明原样保留（作者顺序有意义）
     * @param accessWideners 生效的访问放宽声明，按 {@code entry} 排序
     * @param ignoredKeys    模组元数据里已识别但对 v1 语义无影响的键，按字典序留痕，避免静默丢弃
     */
    public record Identity(
            String id,
            String version,
            String name,
            List<String> authors,
            List<Provided> provides,
            List<AccessWidener> accessWideners,
            List<String> ignoredKeys) {
        public Identity {
            requireText(id, "mod.id");
            requireText(version, "mod.version");
            authors = List.copyOf(Objects.requireNonNull(authors, "mod.authors"));
            provides = sortedProvides(Objects.requireNonNull(provides, "mod.provides"));
            accessWideners = sortedWideners(Objects.requireNonNull(accessWideners, "mod.accessWideners"));
            ignoredKeys = sortedKeys(Objects.requireNonNull(ignoredKeys, "mod.ignoredKeys"), "mod.ignoredKeys");
        }

        /** 不带别名供货声明的便捷构造：{@code authors} 与 {@code provides} 都记为空列表。 */
        public Identity(
                String id,
                String version,
                String name,
                List<AccessWidener> accessWideners,
                List<String> ignoredKeys) {
            this(id, version, name, List.of(), List.of(), accessWideners, ignoredKeys);
        }

        /** 不带模组级放宽、留痕键、供货声明与作者的便捷构造。 */
        public Identity(String id, String version, String name) {
            this(id, version, name, List.of(), List.of(), List.of(), List.of());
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

    /**
     * 一个 {@code @At}：{@code kind} 决定怎么找落点，{@code target} 是那个落点的成员（{@code INVOKE}/{@code FIELD}
     * 时用），{@code ordinal} 是在同名候选里取第几个（没写时为 {@code -1}，表示按注解缺省），{@code args}
     * 承载 {@code CONSTANT} 这类需要额外参数看形态。
     */
    public record SliceAt(SliceAtKind kind, String target, int ordinal, List<String> args) {
        public SliceAt {
            Objects.requireNonNull(kind, "slice.at.kind");
            args = List.copyOf(Objects.requireNonNull(args, "slice.at.args"));
            if (kind == SliceAtKind.UNRECOGNIZED) {
                requireText(target, "slice.at.target");
            }
            if (ordinal < -1) {
                throw new IllegalArgumentException("slice.at.ordinal 不得小于 -1（-1 表示没写）: " + ordinal);
            }
        }

        /** 只要形态、不关心 arg 的便捷构造。 */
        public SliceAt(SliceAtKind kind, String target, int ordinal) {
            this(kind, target, ordinal, List.of());
        }
    }

    /**
     * {@code @Slice}：注入落点的窗口，由起止两个 {@code @At} 界定。
     *
     * <p><b>「没写 slice」与「写了但不认」是两件事</b>：前者是 {@code InjectionTarget.slice() == null}，
     * 正常情形；后者是这里的某个 {@link SliceAt#kind()} 为 {@link SliceAtKind#UNRECOGNIZED}，
     * 调用方必须据此显式拒绝（能力缺口），不许当成没写而按全方法注入——那会注到错误的位置。
     */
    public record Slice(SliceAt from, SliceAt to) {
        public Slice {
            if (from == null && to == null) {
                throw new IllegalArgumentException("slice 至少要有 from 或 to；两者都没有就是没写 slice，用 null 表示");
            }
        }

        /** 是否含我们不解释的 {@code @At} 形态：调用方据此拒绝，不许当没写。 */
        public boolean hasUnrecognized() {
            return (from != null && from.kind() == SliceAtKind.UNRECOGNIZED)
                    || (to != null && to.kind() == SliceAtKind.UNRECOGNIZED);
        }
    }

    /**
     * 成员名所属的命名空间。
     *
     * <p>为什么必须有这一列：Fabric 侧 refmap 产出 intermediary，Forge 侧产出 SRG（{@code m_267606_}），
     * 宿主索引是 mojmap。**投影要先知道名字属于谁**，靠形态猜会把 {@code create$foo} 这种模组自有前缀
     * 误当成宿主成员去查。
     *
     * <p>{@link #UNKNOWN} 是合法值：写了名字、但我们判不出它的命名空间。它与「没写」不是一回事——
     * 后者在我们这里根本不存在这个槽位，前者是明确记录了「判不出来」这个事实。
     */
    public enum MemberNamespace {
        INTERMEDIARY,
        SRG,
        MOJMAP,
        MOD_OWN,
        UNKNOWN
    }

    /**
     * 一个注入目标。
     *
     * @param slice {@code @Slice} 窗口；为 null 表示没写 slice（按注解缺省全方法范围）。
     *              写了但含不解释的 {@code @At} 形态时非空且 {@link Slice#hasUnrecognized()} 为真，调用方必须拒绝
     * @param requiredCount 本注入点自己的 {@code @Inject(require = N)} 计数要求；<b>{@code null} 表示没写</b>，
     *              由消费方沿用配置级 {@link MixinConfig#requiredCount()}。用可空数而不是 {@code int} + 哨兵值：
     *              {@code -1} 在上游是「用默认值」的合法写法，已经被转换器折掉，拿它当哨兵就会与合法值撞车，
     *              而 0 是「不做计数要求」的合法值——三者必须能在类型上分开。
     *              <p>为什么逐注入点必须有：同一份配置里两级的值会真的冲突（sodium 的
     *              {@code sodium.mixins.json} 写 {@code defaultRequire=1}，而
     *              {@code WindowMixin#wrapGlfwCreateWindow} 写 {@code require=0}）。按配置级执行等于把软注入
     *              变必注入，零匹配就硬失败——那是误杀，不是能力缺口。
     */
    public record InjectionTarget(
            String targetClass,
            String member,
            InjectionStrategy strategy,
            Origin origin,
            Slice slice,
            MemberNamespace memberNamespace,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer requiredCount) {
        public InjectionTarget {
            requireText(targetClass, "injectionTarget.targetClass");
            requireText(member, "injectionTarget.member");
            Objects.requireNonNull(strategy, "injectionTarget.strategy");
            Objects.requireNonNull(origin, "injectionTarget.origin");
            Objects.requireNonNull(memberNamespace, "injectionTarget.memberNamespace");
            if (requiredCount != null && requiredCount < 0) {
                throw new IllegalArgumentException(
                        "injectionTarget.requiredCount 不得为负（上游用它表示「用默认值」，应由转换器解析注解时折掉）: "
                                + requiredCount);
            }
        }

        /** 不带 {@code @Slice} 的便捷构造；命名空间未判时落 {@link MemberNamespace#UNKNOWN}，不是「没有这个信息」。 */
        public InjectionTarget(String targetClass, String member, InjectionStrategy strategy, Origin origin) {
            this(targetClass, member, strategy, origin, null, MemberNamespace.UNKNOWN, null);
        }

        /** 带 {@code @Slice}、未判命名空间的便捷构造。 */
        public InjectionTarget(
                String targetClass, String member, InjectionStrategy strategy, Origin origin, Slice slice) {
            this(targetClass, member, strategy, origin, slice, MemberNamespace.UNKNOWN, null);
        }

        /** 带 {@code @Slice}、命名空间已判、但没有逐注入点的计数要求。 */
        public InjectionTarget(
                String targetClass,
                String member,
                InjectionStrategy strategy,
                Origin origin,
                Slice slice,
                MemberNamespace memberNamespace) {
            this(targetClass, member, strategy, origin, slice, memberNamespace, null);
        }
    }

    /**
     * 一个 Mixin 类及其全部注入目标。
     *
     * @param side 该类生效的侧别：取「它在配置里的清单」与「{@code fabric.mod.json#/mixins} 对象形式的
     *             {@code environment}」的交集——{@code mixins} 清单两侧、{@code client} 清单仅客户端、
     *             {@code server} 清单仅服务端；来源没有任何单侧声明时为 {@link Side#BOTH}。单侧类在别的
     *             宿主侧别上不生效，由预检逐类裁剪，与模组级 {@link Mod#side()} 是两层声明。
     * @param priority {@code @Mixin(priority = N)} 的类级优先级；**没读到就是空，不填 1000**——
     *             「没声明」与「声明了 1000」在上游是两个不同的事实，只是取值恰好相同，
     *             用一个默认值把前者写成后者，现场就再也分不出「模组没写」与「我们没读」。
     *             取生效值用 {@link #effectivePriority(UmIr.MixinConfig)}：类级 &gt; 配置 {@code mixinPriority}
     *             &gt; {@link MixinConfig#DEFAULT_PRIORITY}。负数一律拒绝（上游用 -1 表示「用默认值」，
     *             那是读注解的人该折掉的，到了 IR 说明填错了）。
     * @param finalMembers {@code @Final} 标注的目标成员（与 {@code shadowMembers} 同一种写法 name+descriptor），
     *             按字典序去重。它不是「类级优先级」的另一个值，而是**方法级**的一维：
     *             上游 {@code Final.java:49-55} 的效果等于「本 mixin 对那个成员的有效优先级为
     *             {@link #FINAL_PRIORITY}」——只对那个成员生效，不改变本类对别的成员的次序。
     *             所以查询走 {@link #effectivePriority(UmIr.MixinConfig, String)}，参数里必须带目标成员。
     */
    public record MixinClass(
            String className,
            String classEntry,
            Side side,
            List<InjectionTarget> injectionTargets,
            Origin origin,
            boolean optional,
            List<String> shadowMembers,
            List<String> finalMembers,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer priority) {

        /**
         * {@code @Final} 在优先级上的等效值：上游用「比任何声明值都大」表达「这个成员由我定」。
         *
         * <p>{@code Integer.MAX_VALUE} 不是随便挑的数——上游拿它当哨兵，任何 {@code priority = N} 都压不过它。
         */
        public static final int FINAL_PRIORITY = Integer.MAX_VALUE;
        public MixinClass {
            requireText(className, "mixinClass.className");
            requireText(classEntry, "mixinClass.classEntry");
            side = side == null ? Side.BOTH : side;
            injectionTargets = List.copyOf(Objects.requireNonNull(injectionTargets, "mixinClass.injectionTargets"));
            Objects.requireNonNull(origin, "mixinClass.origin");
            shadowMembers =
                    sortedKeys(Objects.requireNonNull(shadowMembers, "mixinClass.shadowMembers"), "mixinClass.shadowMembers");
            finalMembers =
                    sortedKeys(Objects.requireNonNull(finalMembers, "mixinClass.finalMembers"), "mixinClass.finalMembers");
            if (priority != null && priority < 0) {
                throw new IllegalArgumentException(
                        "mixinClass.priority 不得为负（上游用 -1 表示「未声明」，读注解时该折成「不声明」而不是写进 IR）: "
                                + priority);
            }
        }

        /**
         * 同一个 mixin，但标上「目标类可以不存在」。
         *
         * <p>这个槽有两个来源，判据上是同一件事——**目标类缺席时不是拒绝，是跳过**：
         *
         * <ol>
         *   <li>{@code @Pseudo}：上游明写「目标类可以不在」（{@code MixinClassReader} 直接看注解）；</li>
         *   <li><b>带 {@code plugin} 的配置</b>：上游由插件的 {@code shouldApplyMixin}/{@code shouldApplyEnvironment}
         *       决定这条 mixin 到底应不应用，插件把可选兼容的 mixin 排除掉时，目标类缺席不会报错，只是那条注入不落地
         *       （例：modernfix / oculus 打进 sodium 与 cofh 的 mixin）。</li>
         * </ol>
         *
         * <p>为什么共用一个布尔而不是加第二个：两者的消费后果逐字相同（跳过并留痕），而第二份布尔会让
         * 「哪一档跳过」变成两份判据。区别只在留痕的 reason 上，由转换器写在配置级说明里，不写在这里。
         */
        public MixinClass asOptional() {
            if (optional) {
                return this;
            }
            return new MixinClass(
                    className,
                    classEntry,
                    side,
                    injectionTargets,
                    origin,
                    true,
                    shadowMembers,
                    finalMembers,
                    priority);
        }

        /**
         * 本类对<b>某个目标成员</b>的生效优先级——注入层与预检的唯一取值点，不许各处各写一遍。
         *
         * <p>两个来源、两个作用域，顺序是上游定的：
         *
         * <ol>
         *   <li>{@code @Final} 标了这个成员 → {@link #FINAL_PRIORITY}（方法级，凌驾一切；{@code Final.java:49-55}）；</li>
         *   <li>本类声明了 {@code @Mixin(priority = N)} → {@code N}（类级，缺省 1000；{@code Mixin.java:96}）；</li>
         *   <li>都没有 → 配置的 {@code mixinPriority}。</li>
         * </ol>
         *
         * <p>为什么必须带成员参数：{@code @Final} 只对「我已经注入到那个方法」生效，不带成员就会把方法级的事实
         * 当成类级的事实，于是同一个类在别的成员上也被判成最高优先级——抢占结果与上游相反，而且没有任何报错。
         *
         * @param config       本类所属配置（提供 {@code mixinPriority}）
         * @param targetMember 目标成员，写法与 {@code shadowMembers}／{@code finalMembers} 相同（name+descriptor）
         */
        public int effectivePriority(MixinConfig config, String targetMember) {
            Objects.requireNonNull(config, "config");
            requireText(targetMember, "mixinClass.targetMember");
            if (finalMembers.contains(targetMember)) {
                return FINAL_PRIORITY;
            }
            return classPriority(config);
        }

        /** 不含方法级那一维的类级生效优先级：类级注解 &gt; 配置 {@code mixinPriority}。 */
        private int classPriority(MixinConfig config) {
            return priority != null ? priority : config.mixinPriority();
        }

        /**
         * 带 {@code @Pseudo}／{@code @Shadow} 声明、**不带类级优先级**的构造。
         *
         * <p>用它造出来的对象 {@code priority} 是空，交给 {@link #effectivePriority(UmIr.MixinConfig)} 回落；
         * 读到了 {@code @Mixin(priority = N)} 的调用点必须改用带 {@code priority} 的那个构造，
         * 否则「模组声明了 2000」会被当成「没声明」——这正是这条槽位要堵的静默丢失。
         */
        /**
         * 兼容入口：接收 {@code OptionalInt}，转调规范构造器。
         *
         * <p><b>仅为既有调用点保留，新代码一律用规范构造器（{@code Integer}，{@code null} = 没声明）。</b>
         * 保留它的原因只有一个：{@code convert/**} 里读注解的那一侧手里就是 {@code OptionalInt}，
         * 让两栏同时改一个类型会把树留红；而序列化只认规范构造器产出的 {@code Integer}——
         * Jackson 对 {@code OptionalInt} 直接抛「Java 8 optional type java.util.OptionalInt not supported」。
         *
         * <p>{@code null} 与 {@code 0} 是两个事实：前者是「模组没写」，后者是「写了 0」。
         * 少写 {@code 0} 会让「没声明」和「声明为 0」在报表里再也分不开。
         */
        public MixinClass(
                String className,
                String classEntry,
                Side side,
                List<InjectionTarget> injectionTargets,
                Origin origin,
                boolean optional,
                List<String> shadowMembers,
                List<String> finalMembers,
                OptionalInt priority) {
            this(
                    className,
                    classEntry,
                    side,
                    injectionTargets,
                    origin,
                    optional,
                    shadowMembers,
                    finalMembers,
                    priority.isPresent() ? Integer.valueOf(priority.getAsInt()) : null);
        }

        public MixinClass(
                String className,
                String classEntry,
                Side side,
                List<InjectionTarget> injectionTargets,
                Origin origin,
                boolean optional,
                List<String> shadowMembers) {
            this(
                    className,
                    classEntry,
                    side,
                    injectionTargets,
                    origin,
                    optional,
                    shadowMembers,
                    List.of(),
                    (Integer) null);
        }

        /** 不带 {@code @Pseudo} 标记与 {@code @Shadow} 声明的便捷构造。 */
        public MixinClass(
                String className,
                String classEntry,
                Side side,
                List<InjectionTarget> injectionTargets,
                Origin origin) {
            this(
                    className,
                    classEntry,
                    side,
                    injectionTargets,
                    origin,
                    false,
                    List.of(),
                    List.of(),
                    (Integer) null);
        }

        /** 不带类级侧别声明的便捷构造：等价于 {@code side=BOTH}。 */
        public MixinClass(String className, String classEntry, List<InjectionTarget> injectionTargets, Origin origin) {
            this(
                    className,
                    classEntry,
                    Side.BOTH,
                    injectionTargets,
                    origin,
                    false,
                    List.of(),
                    List.of(),
                    (Integer) null);
        }
    }

    /**
     * 一个 Mixin 配置。
     *
     * @param required      配置自身的 required 声明；false 表示目标缺失时允许跳过该配置的注入
     *                      （取值优先级：config.required &gt; injectors.defaultRequire &gt; true）
     * @param requiredCount 每条注入至少匹配多少处（上游 {@code @Inject(require = N)} / {@code injectors.defaultRequire}
     *                      的计数形态，**缺省 0**：上游 {@code MixinConfig#injectors.defaultRequire} 的缺省值是 0，
     *                      即不写 {@code require} 的注入点零匹配也不报错）。<b>与 {@code required} 不是一回事</b>：
     *                      布尔只说「目标不在了要不要跳过该配置」，计数说「目标在、注入点匹配得够不够」。
     *                      折起来会把「找不到就别管」判成注入失败。
     *                      <table>
     *                        <caption>取值语义</caption>
     *                        <tr><th>值</th><th>含义</th><th>能否因匹配数失败</th></tr>
     *                        <tr><td>0</td><td>不做计数要求</td><td><b>永不</b></td></tr>
     *                        <tr><td>1</td><td>至少匹配一处</td><td>零匹配即失败</td></tr>
     *                        <tr><td>&gt;1</td><td>至少匹配 N 处</td><td>不足 N 失败（强制点按这个值判，
     *                            不静默少做）</td></tr>
     *                      </table>
     *                      负数一律拒绝：上游用它表示「用默认值」，那是转换器在解析注解时该折掉的，到了 IR 说明填错了。
     *                      这里只承载与序列化，<b>不做判定</b>：判「够不够」的是强制点，填它的是转换器。
     * @param ignoredKeys   已识别但对 v1 语义无影响的配置键，按字典序留痕，避免静默丢弃
     * @param priority      配置级优先级，上游是 mixin 配置 json 的 {@code priority} 键，缺省 1000
     *                      （{@code MixinEnvironment.DEFAULT_PRIORITY}）。语义是「谁先应用」：
     *                      数值大的先应用，两个 mixin 打到同一处时，后应用的那份在动手指令上更靠外。
     *                      这里只承载与序列化，<b>不做判定</b>：排序与冲突由消费方 inject 层负责。
     * @param mixinPriority 本配置内所有 mixin 的缺省优先级，上游是 {@code mixinPriority} 键，缺省同
     *                      {@link #DEFAULT_PRIORITY}；某个 mixin 自己声明了优先级时以它自己的为准，
     *                      这个值只在它没声明时生效。两个字段都与 {@code priority} 分开保留：
     *                      折成一个数会让「配置要求 A、类要求 B」这种组合失去区分。
     */
    public record MixinConfig(
            String configId,
            String configEntry,
            String packageName,
            boolean required,
            int requiredCount,
            List<String> ignoredKeys,
            List<MixinClass> mixins,
            Origin origin,
            int priority,
            int mixinPriority) {

        /** 上游 {@code MixinEnvironment.DEFAULT_PRIORITY}：配置与 mixin 都没写优先级时用它。 */
        public static final int DEFAULT_PRIORITY = 1000;

        /**
         * 上游 {@code MixinConfig#defaultRequireValue} 的缺省值：制品没写 {@code injectors.defaultRequire} 时，
         * 每条注入的计数要求就是它。上游源码里这个字段的字面初值就是 {@code 0}。
         */
        public static final int DEFAULT_REQUIRED_COUNT = 0;

        public MixinConfig {
            requireText(configId, "mixin.configId");
            requireText(configEntry, "mixin.configEntry");
            requireText(packageName, "mixin.packageName");
            List<String> keys = List.copyOf(Objects.requireNonNull(ignoredKeys, "mixin.ignoredKeys"));
            ignoredKeys = List.copyOf(new java.util.TreeSet<>(keys));
            mixins = List.copyOf(Objects.requireNonNull(mixins, "mixin.mixins"));
            Objects.requireNonNull(origin, "mixin.origin");
            if (requiredCount < 0) {
                throw new IllegalArgumentException(
                        "mixin.requiredCount 不得为负（上游用它表示「用默认值」，应由转换器解析注解时折掉）: " + requiredCount);
            }
            if (priority < 0) {
                throw new IllegalArgumentException(
                        "mixin.priority 不得为负（上游用 -1 表示「未声明、用默认值」，应由转换器读配置时折成 "
                                + DEFAULT_PRIORITY + "）: " + priority);
            }
            if (mixinPriority < 0) {
                throw new IllegalArgumentException(
                        "mixin.mixinPriority 不得为负（上游用 -1 表示「未声明、用默认值」，应由转换器读配置时折成 "
                                + DEFAULT_PRIORITY + "）: " + mixinPriority);
            }
        }

        /**
         * 不带 {@code requiredCount} 声明、也不带优先级声明的便捷构造：两个数都取上游缺省——优先级
         * {@link #DEFAULT_PRIORITY}、计数要求 {@link #DEFAULT_REQUIRED_COUNT}。
         *
         * <p>计数要求的缺省是 <b>0</b>（{@code MixinConfig#defaultRequireValue} 的字面初值），不是 1：
         * {@code @Inject} 的 javadoc 把「找不到注入点」明确列为<b>不算错误</b>的软失败，写成 1 就等于把
         * 「这个配置没声明计数要求」读成「至少匹配一处」，零匹配的正常模组会被整件拒绝——两种读法的差别
         * 是「少一次注入」与「加载进不去」，而后者的责任在我们不在模组。
         */
        public MixinConfig(
                String configId,
                String configEntry,
                String packageName,
                boolean required,
                List<String> ignoredKeys,
                List<MixinClass> mixins,
                Origin origin) {
            this(configId, configEntry, packageName, required, DEFAULT_REQUIRED_COUNT, ignoredKeys, mixins, origin);
        }

        /** 只带 {@code requiredCount}、不带优先级声明的便捷构造：两个优先级都取上游缺省值。 */
        public MixinConfig(
                String configId,
                String configEntry,
                String packageName,
                boolean required,
                int requiredCount,
                List<String> ignoredKeys,
                List<MixinClass> mixins,
                Origin origin) {
            this(configId, configEntry, packageName, required, requiredCount, ignoredKeys, mixins, origin,
                    DEFAULT_PRIORITY, DEFAULT_PRIORITY);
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
            List<UnmappedDeclaration> unmappedDeclarations,
            List<UnmappedDeclaration> carriedDeclarations) {
        /** 不带侧别、不带 {@code carriedDeclarations} 的便捷构造：等价于 {@code side=BOTH}、空清单。 */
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
                    unmappedDeclarations,
                    List.of());
        }

        /** 带侧别、不带 {@code carriedDeclarations} 的便捷构造。 */
        public Mod(
                String umirVersion,
                String sourceLoader,
                Side side,
                Artifact artifact,
                Identity mod,
                List<Entrypoint> entrypoints,
                List<MixinConfig> mixins,
                List<Dependency> dependencies,
                List<UnmappedDeclaration> unmappedDeclarations) {
            this(
                    umirVersion,
                    sourceLoader,
                    side,
                    artifact,
                    mod,
                    entrypoints,
                    mixins,
                    dependencies,
                    unmappedDeclarations,
                    List.of());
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
            carriedDeclarations = List.copyOf(new java.util.LinkedHashSet<>(
                    Objects.requireNonNullElse(carriedDeclarations, List.of())));
        }
    }

    /**
     * 一个装载单元与同一制品里其它单元之间的字节共享关系。
     *
     * <p>这一列回答的是一个事实问题：<b>这个单元与别人共用同一份字节吗</b>。制品只展开出一个单元时没有任何
     * 他人共享（{@link #EXCLUSIVE}）；展开出两个以上时，那些单元说的是同一个 jar（同一个 {@link Artifact#sha256()}
     * 、同一批类与资源），所以它们共享（{@link #SHARED}）。
     *
     * <p><b>它只描述共享，不裁决共享该怎么办。</b>「共享的字节只装一次」由计划期产生（唯一性由计划保证），
     * 装载期不开任何去重闸门——这里记下共享关系，正是为了让计划期有据可依。
     *
     * @see LoadUnit
     */
    public enum UnitSharing {
        /** 制品只展开出这一个单元：这份字节没有第二个使用者。 */
        EXCLUSIVE,
        /** 制品展开出多个单元：它们共用同一份制品字节。 */
        SHARED
    }

    /**
     * 一个装载单元：制品里<b>一份描述符声明</b>所对应的、可独立装载的一份载荷。
     *
     * <p><b>为什么它是 {@link Mod} 之外的一层，而不是 Mod 里的一个字段</b>：一个制品可以同时被多份描述符
     * 声明（真实语料 45 件里 4 件如此；yacl 那件同时带 {@code fabric.mod.json}、{@code META-INF/mods.toml}
     * 与 {@code META-INF/neoforge.mods.toml}，三份声明同一个 modId），而 {@link Mod#sourceLoader()} 是单值。
     * 把单元塞进 Mod 会强迫「一个制品只有一个来源加载器」，那正是要拆掉的东西；放在 Mod 之外，
     * 单声明制品的 {@link Mod} 字节不变，这就是「单声明行为与今天逐字节一致」的结构保证。
     *
     * <p><b>这一层只做展开，不做合并、不做去重</b>：两份声明指向同一批字节时两个单元都在，
     * {@link #sharing()} 把「它们共享同一份制品字节」说出来。唯一性由计划期产生（roadmap A3），
     * 装载期看到同一份东西被声明两次不是「该去重」，而是计划期的缺陷。
     *
     * @param loader       归属加载器，取值与 {@link Origin#loader()} 同一套：{@code FABRIC} / {@code FORGE} /
     *                     {@code NEOFORGE}（按来源格式作答，不按运行时主导者作答）
     * @param modId        这份声明自己写的 modId。<b>不是</b> {@link Identity#id()} 的拷贝——同一制品的两份声明
     *                     可以写不同的 id（真实形态：journeymap 的 Forge 制品里那份 {@code fabric.mod.json}
     *                     写的是 {@code journeymap-wrongloader}，是给装错加载器的玩家看的报错桩）
     * @param version      这份声明自己写的版本号<b>原文</b>。Forge 允许 {@code version="${file.jarVersion}"}，
     *                     代入发生在转换器的 Mod 级解析里；本层保留原文，因此占位符会原样出现在这里，
     *                     而占位符让版本一致性比较失去可比对象（见 {@code convert/LoadUnits}）
     * @param side         这份声明自己写的侧别；没有侧别声明时为 {@link Side#BOTH}
     * @param descriptor   这份声明在制品里的条目名（{@code fabric.mod.json} 等）
     * @param pointer      这份声明在条目里的节指针：{@code /}（整份 JSON 文档）或 {@code /mods/0}（第几个
     *                     {@code [[mods]]} 节）。<b>同一描述符的多节必须能分开</b>，否则「哪一节写的」就答不出来
     * @param stub         这份描述符是不是<b>作者放的桩</b>（{@code false} = 真实声明）。
     *                     判据只有一处、在 {@code convert/LoaderClaims}：{@code META-INF/mods.toml} /
     *                     {@code META-INF/neoforge.mods.toml} 的占位描述符（{@code connector:placeholder=true}）
     *                     与 Fabric 那个只有 {@code preLaunch} 的报错桩都算桩。桩也照样展开成单元，
     *                     让下游能看见它；但它是<b>不可装载</b>的一份，{@code true} 的单元不参与版本一致性比较、
     *                     也不该被当成要装载的一份
     * @param sharing      与同制品其它单元的字节共享关系
     */
    public record LoadUnit(
            String loader,
            String modId,
            String version,
            Side side,
            String descriptor,
            String pointer,
            boolean stub,
            UnitSharing sharing) {

        /** 三种来源格式的加载器标签：与 {@code Origin.loader} 是同一套取值，不在两处各写一份。 */
        public static final java.util.Set<String> LOADERS = java.util.Set.of("FABRIC", "FORGE", "NEOFORGE");

        public LoadUnit {
            requireText(loader, "loadUnit.loader");
            if (!LOADERS.contains(loader)) {
                throw new IllegalArgumentException(
                        "loadUnit.loader 必须是 " + new java.util.TreeSet<>(LOADERS) + " 之一，实际 " + loader);
            }
            requireText(modId, "loadUnit.modId");
            requireText(version, "loadUnit.version");
            Objects.requireNonNull(side, "loadUnit.side 必须显式给出，不得用 null 表示“未知”");
            requireText(descriptor, "loadUnit.descriptor");
            requireText(pointer, "loadUnit.pointer");
            Objects.requireNonNull(sharing, "loadUnit.sharing");
        }

        /**
         * 单元标识：{@code 描述符#/节指针}。同一制品内唯一——同一描述符的两节靠指针分开，
         * 两份描述符靠条目名分开，所以它不需要一个额外的自增序号（序号会随扫描顺序变，不确定）。
         */
        public String unitId() {
            return descriptor + "#" + pointer;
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
                        .thenComparing(AccessWidenerDeclaration::modifier)
                        // 传递维必须进排序键：否则「同一目标、同一修饰符、只差 transitive」的两条记录
                        // 在 TreeSet 里比较结果为 0，后一条被静默丢掉——那是数据丢失，不是去重。
                        .thenComparing(AccessWidenerDeclaration::transitive));
        sorted.addAll(declarations);
        return List.copyOf(sorted);
    }

    /**
     * 别名供货声明按 {@code modId} 字典序固定排序；同一个 {@code modId} 由两个来源声明时再按溯源排，
     * 保证同样的声明换个输入顺序也产出同一份字节。
     */
    private static List<Provided> sortedProvides(List<Provided> provides) {
        List<Provided> sorted = new java.util.ArrayList<>(provides);
        sorted.sort(java.util.Comparator.comparing(Provided::modId)
                .thenComparing(provided -> String.valueOf(provided.origin())));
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
