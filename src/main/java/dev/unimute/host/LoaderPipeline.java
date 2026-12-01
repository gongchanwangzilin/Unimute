package dev.unimute.host;

import dev.unimute.convert.FabricConverter;
import dev.unimute.convert.GapLedger;
import dev.unimute.convert.LoaderClaims;
import dev.unimute.convert.NestedModules;
import dev.unimute.depend.DependencyGraph;
import dev.unimute.convert.NeoForgeConverter;
import dev.unimute.convert.SourceJar;
import dev.unimute.convert.TargetProjection;
import dev.unimute.preflight.host.MappingProfile;
import dev.unimute.convert.forge.ForgeConverter;
import dev.unimute.depend.NeoForgeModsToml;
import dev.unimute.failure.Attribution;
import dev.unimute.failure.FailureClassifier;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.RefusalTally;
import dev.unimute.failure.Refusals;
import dev.unimute.ir.UmIr;
import dev.unimute.preflight.EntrypointArgumentPreflight;
import dev.unimute.preflight.InjectionTargetRegistry;
import dev.unimute.preflight.MixinPreflight;
import dev.unimute.preflight.host.JarInjectionTargetRegistry;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 启动阶段的最小装配：制品 → UMIR → 对照宿主插槽预检 → 静态计划，或拒绝。
 *
 * <p>这一层只做编排：来源加载器按**制品内容**分派（含 {@code fabric.mod.json} 走 {@link FabricConverter}，
 * 含 {@code META-INF/neoforge.mods.toml} 走 {@link NeoForgeConverter}，
 * 含 {@code META-INF/mods.toml} 走 {@link ForgeConverter}；多份描述符并存是跨平台制品的正常形态，
 * 由编号信号选主描述符，只有两份都自洽、编号信号也区分不了才判 {@code MOD_METADATA_AMBIGUOUS}），
 * 插槽解析由宿主注册表负责（{@link JarInjectionTargetRegistry} 读宿主 jar 的类结构），
 * 冲突判定由 {@link MixinPreflight} 负责。判决只看条目内容，不看文件名或后缀。
 *
 * <p>预检分两步，顺序固定：先判每个入口点的参数能否被宿主提供（{@link EntrypointArgumentPreflight}
 * 对 {@link NeoForgeEntrypointArguments#declared()} 的能力声明），再判注入目标与冲突（{@link MixinPreflight}）。
 * 入口点参数这一步不允许「不知道怎么办」：要么每个参数类型都在宿主清单内，要么按
 * {@code ENTRYPOINT_ARGUMENT_UNSUPPORTED} 明确拒绝。
 *
 * <p>确定性：制品按文件名排序后依次处理。**「拒绝」的粒度是制品，不是整批**：单件被拒只拒它自己
 * （{@link ArtifactOutcome} 逐件一行，其余继续），能力缺口则摘掉那个模组的注入声明继续加载、
 * 逐条进「本次放弃了什么」，产物是 {@link Verdict.PartiallyRefused}；只有冲突类才整批停。
 */
public final class LoaderPipeline {

    static final String FABRIC_METADATA = "fabric.mod.json";
    static final String NEOFORGE_METADATA = NeoForgeModsToml.PATH;
    /** 旧 Forge（mods.toml）的元数据入口：走 {@link ForgeConverter}，与另外两种元数据并列。 */
    static final String FORGE_METADATA = "META-INF/mods.toml";
    /**
     * 宿主按来源格式作答、因此不在「本次加载集合」里的身份：依赖它们等于依赖我们或依赖平台，恒满足。
     *
     * <p>这张表是「哪些依赖不该判缺失」的唯一判据，逐条写明身份而不是靠记忆维护：
     * <ul>
     *   <li>{@code java} —— <b>虚拟依赖</b>：Fabric/Forge 都当它恒满足（Java 版本要求另行判定），
     *       漏了它会把生态里最基础的件直接判死；</li>
     *   <li>{@code minecraft} —— 平台身份：游戏本体由宿主提供；</li>
     *   <li>{@code fabric} / {@code fabricloader} —— 平台身份：Fabric 的元数据 id 与加载器 id，
     *       由我们按来源格式作答（{@code fabric} 出现在 4 件真实制品的依赖里）；</li>
     *   <li>{@code forge} / {@code neoforge} —— 平台身份：两种 Forge 系的加载器 id；</li>
     *   <li>{@code quilt_loader} —— 平台身份：Quilt 的加载器 id；</li>
     *   <li>{@code unimute} —— 我们自己的身份：模组可以声明依赖本加载器。</li>
     * </ul>
     *
     * <p>防回归用例：{@code HostProvidedDependenciesTest} 断言「只声明 java 与 minecraft 的制品必须通过」。
     * 这张表的长期归属是 L2 的 {@code depend/**}，重载落地后从这里切过去，不留两份判据。
     */
    private static final java.util.Set<String> HOST_PROVIDED = java.util.Set.of(
            "java",
            "minecraft",
            "fabric",
            "fabricloader",
            "forge",
            "neoforge",
            "quilt_loader",
            "unimute");

    private static final String METADATA_SPEC =
            "fabric.mod.json、META-INF/neoforge.mods.toml 与 META-INF/mods.toml（按内容三选一）";

    /** 来源格式判定留下的观测量（选了哪一侧、忽略了哪份描述符桩），由入口写进启动摘要。 */
    private final List<String> formatNotes = new ArrayList<>();
    /** 嵌套展开留下的观测，按**产出它的那件制品**（jar 文件名）归组：报表要挂到那一行上。 */
    private final Map<String, List<String>> nestedNotes = new LinkedHashMap<>();

    /** 判不出来时问谁。默认「不问」：命令行、无人值守、无界面都靠它，且它绝不阻塞。 */
    private ModLoaderPrompt prompt = ModLoaderPrompt.none();

    /** 本次实例的三元组：目录 ↔ 版本 json ↔ 加载器标签。判定链与界面共用这一份，不各自再推一遍。 */
    private InstanceContext instance;

    /**
     * 逐件判决：组模式下每件制品都要有一行，被拒的那件只记它自己，其余制品继续处理。
     *
     * <p>此前转换聚合处遇到第一件拒绝就整批结束，45 件语料那次只有 1 件拿到判决行、44 件连转换都没做——
     * **没有逐件判决就没有通过率**，而通过率是最终口径。
     */
    private final List<ArtifactOutcome> artifactOutcomes = new ArrayList<>();

    /** 能力缺口造成的欠账（{@code UNMAPPED_DECLARATIONS} 一族）：默认继续加载，进启动摘要逐条写。 */
    private final List<String> unmappedDebts = new ArrayList<>();

    /** 归不到具体模组的能力缺口：留着给入口打印，不因此拒绝整组。 */
    private final List<LoadRefusal> misplacedGaps = new ArrayList<>();

    /**
     * 能力缺口逐轮摘注入的上限（兜底，不是证明）。
     *
     * <p>每一轮要么摘掉全部归得到模组的注入声明、要么（归不到模组时）摘掉全部模组的注入声明，
     * 所以正常情况下两三轮就收敛；16 只是防止「摘了还在、还在还摘」的循环把启动拖住，
     * 它**不**断言「轮数 ≤ 模组数」——那个不变量代码里没有检查，别把它当判据读。 */
    private static final int MAX_GAP_ROUNDS = 16;

    /**
     * 一件制品的判决行。
     *
     * @param artifact 制品文件名
     * @param modIds   这件制品声明并转换成功的模组 id
     * @param refusals 这件制品的拒绝记录；空表示它被放行
     * @param debts    这件制品带的能力缺口（我方债），不构成拒绝
     */
    public record ArtifactOutcome(
            String artifact, List<String> modIds, List<LoadRefusal> refusals, List<String> debts) {

        public ArtifactOutcome {
            modIds = List.copyOf(modIds);
            refusals = List.copyOf(refusals);
            debts = List.copyOf(debts);
        }

        /** 这件制品是否被拒（缺口不算拒绝：缺口是债，我们仍然加载）。 */
        public boolean refused() {
            return !refusals.isEmpty();
        }
    }

    /** 本次转换的逐件判决，按制品文件名排序（与 {@link #ordered(List)} 同一顺序）。 */
    public List<ArtifactOutcome> artifactOutcomes() {
        return List.copyOf(artifactOutcomes);
    }

    /**
     * 本次加载放弃的全部行：启动摘要「我们放弃了什么」那一节逐条打印。
     *
     * <p>两个来源进同一份清单：转换期未承载的声明（{@code UNMAPPED_DECLARATIONS} 一族）与预检期
     * 摘掉注入声明的那几轮（「放弃：<code> …」）。分两份清单就会出现「摘要说 13 条、台账 11 条」。
     */
    public List<String> unmappedDebts() {
        return List.copyOf(unmappedDebts);
    }

    /**
     * 目标类名的命名空间归位表：装配层（{@code LoaderMain}）拿到宿主投影表之后装进来。
     *
     * <p>为什么默认是「没有表」：{@code TargetProjection.shared()} 只在两个属性都给齐时才建表，
     * 而真实启动走的是装配路径（宿主索引 + 成员投影），那条路必须显式传进来。
     * 没有表时装配层会印一行自述，不会静默地「什么都没投影」。
     */
    // 运行期命名空间按**目标版本**的档案给（这是装配前的默认值；制品自己的版本声明由转换器逐件判）。
    private TargetProjection targetProjection = TargetProjection.shared(MappingProfile.minecraft1201());

    private FabricConverter fabricConverter = new FabricConverter(MappingProfile.minecraft1201(), targetProjection);

    private NeoForgeConverter neoForgeConverter =
            new NeoForgeConverter(MappingProfile.minecraft1201(), targetProjection);

    private ForgeConverter forgeConverter = new ForgeConverter(MappingProfile.minecraft1201(), targetProjection);

    /**
     * 装配层传宿主投影表：三个转换器一起换，避免出现「一族有表、另一族没有」的半接线。
     *
     * <p>必须在 {@link #load} 之前调用；转换器是无状态的，重建它们不丢任何已转换结果。
     */
    public LoaderPipeline useTargetProjection(TargetProjection projection) {
        TargetProjection installed = java.util.Objects.requireNonNull(projection, "projection");
        this.targetProjection = installed;
        this.fabricConverter = new FabricConverter(MappingProfile.minecraft1201(), installed);
        this.neoForgeConverter = new NeoForgeConverter(MappingProfile.minecraft1201(), installed);
        this.forgeConverter = new ForgeConverter(MappingProfile.minecraft1201(), installed);
        return this;
    }

    /** 本次装配进来的投影表有没有真表（没有时转换器按「不投影」走，摘要里要说明这一点）。 */
    public boolean hasTargetProjection() {
        return targetProjection.present();
    }
    private final EntrypointArgumentPreflight entrypointArguments = new EntrypointArgumentPreflight();
    private final EntrypointArgumentProvider entrypointArgumentProvider = NeoForgeEntrypointArguments.declared();
    // 预检与注入共用同一个懒加载 SRG 实例：两处各建一份，就会出现「预检说成员在、注入说不在」。
    private final MixinPreflight preflight = new MixinPreflight(
            dev.unimute.inject.SrgMemberProjection.ofMemberTables(
                    ModByteProjection.srgBridge().map(ModByteProjection.SrgBridge::tables)
                            .orElse(java.util.List.of())));

    public sealed interface Verdict {
        /**
         * 全部转换通过且预检通过。计划是确定性的静态计划；{@code mods} 是这次放行的 UMIR 本体，
         * 供执行层（{@link HostRunner}）在同一个判决上继续做事——执行不需要重新转换一遍。
         */
        record Planned(
                List<String> modIds,
                MixinPreflight.Plan plan,
                List<UmIr.Mod> mods,
                Map<String, GapLedger.Reconciliation> reconciliations,
                LoadClassSet classSet)
                implements Verdict {

            public Planned {
                modIds = List.copyOf(modIds);
                mods = List.copyOf(mods);
                reconciliations = Map.copyOf(reconciliations);
            }

            /** 某个制品的声明面对账；没登记时返回 {@code null}，不编一个 0 出来。 */
            public GapLedger.Reconciliation reconciliationOf(String modId) {
                return reconciliations.get(modId);
            }
        }

        /**
         * 拒绝时给出全部拒绝记录（定序），不返回任何部分计划。
         *
         * @param converted 本次已经转换成功的制品（转换阶段就失败时为空）。它<b>不是</b>「部分计划」——
         *                  没有任何一件被放行；它存在只是因为拒绝记录的归因常常只写「模组 id 或制品标识」，
         *                  而报表要按制品分行，得有个把文件名对回模组 id 的对照。拿不到 id 时不许编。
         */
        /**
         * 一部分制品被拒、其余放行（组模式）。**这是装配形态，不是判决取值**：首行判决仍然只有
         * {@code PASS} / {@code REFUSED} 两个值——多一个值等于让所有外部脚本在「读到没见过的词」时
         * 自己决定怎么办，那就是「多一个值 = 少一个契约」。
         *
         * <p>真相由逐件明细行承担；通过率永远按**制品**算，不按组算。
         */
        record PartiallyRefused(
                List<String> modIds,
                MixinPreflight.Plan plan,
                List<UmIr.Mod> mods,
                Map<String, GapLedger.Reconciliation> reconciliations,
                LoadClassSet classSet,
                List<LoadRefusal> refusals)
                implements Verdict {

            public PartiallyRefused {
                modIds = List.copyOf(modIds);
                mods = List.copyOf(mods);
                reconciliations = Map.copyOf(reconciliations);
                refusals = List.copyOf(refusals);
            }
        }

        record Refused(List<LoadRefusal> refusals, List<UmIr.Mod> converted) implements Verdict {

            public Refused {
                refusals = List.copyOf(refusals);
                converted = List.copyOf(converted);
            }

            /**
             * 拒绝的固定口径统计：能力缺口（我们没实现/没索引）与真实的加载器缺陷、模组缺陷、冲突分开计数，
             * 缺口绝不并入 {@link RefusalTally.Bucket#LOADER_DEFECT}（CLS-005 的默认拒绝不是缺陷证据）。
             */
            public RefusalTally tally() {
                return RefusalTally.of(refusals);
            }
        }
    }

    /** CONVERT / PREFLIGHT 两个阶段的输出：要么给出该阶段的产物，要么给出该阶段的拒绝记录。 */
    public sealed interface Stage {
        /** CONVERT 成功：UMIR 模组列表，按模组标识排序由调用方决定是否再排。 */
        record Converted(
                List<UmIr.Mod> mods,
                Map<String, GapLedger.Reconciliation> reconciliations,
                LoadClassSet classSet)
                implements Stage {

            public Converted {
                mods = List.copyOf(mods);
                reconciliations = Map.copyOf(reconciliations);
                java.util.Objects.requireNonNull(classSet, "converted.classSet");
            }
        }

        /** PREFLIGHT 成功：确定性的静态计划。 */
        record Planned(MixinPreflight.Plan plan) implements Stage {}

        /** 该阶段拒绝：给出全部拒绝记录（定序），不返回部分产物。 */
        record Refused(List<LoadRefusal> refusals) implements Stage {}
    }

    /**
     * 来源格式判定留下的观测量：选了哪一侧、忽略了哪份描述符桩、为什么判它是桩。
     *
     * <p>启动摘要里必须有这一节（用户口径：本次加载我们放弃了什么，一行一条）。
     */
    public List<String> formatNotes() {
        return List.copyOf(formatNotes);
    }

    /**
     * 嵌套展开留下的观测：{@code NestedModules.Result.Collected#notes()} 里那些行，按 jar 文件名归组。
     *
     * <p>此前它们<b>整段被丢掉</b>（只有测试读过），于是「这一个内嵌 jar 我们没装」在日志、报表、
     * Mods 屏三处出口里一个字都没有——玩家的模组少了一块功能，而三处都说「没有放弃任何东西」。
     * 每条都以码开头（{@code NESTED_LIBRARY_SKIPPED …}），归属由 {@code NestedModules} 写在行内。
     */
    public Map<String, List<String>> nestedNotes() {
        Map<String, List<String>> copy = new LinkedHashMap<>();
        nestedNotes.forEach((artifact, notes) -> copy.put(artifact, List.copyOf(notes)));
        return java.util.Collections.unmodifiableMap(copy);
    }

    /**
     * 装上「问人」的出口。实现由界面层提供；不装就是 {@link ModLoaderPrompt#none()}，
     * 也就是「问不出就按现状拒」，不阻塞启动。
     */
    public void usePrompt(ModLoaderPrompt prompt) {
        java.util.Objects.requireNonNull(prompt, "prompt");
        this.prompt = prompt;
    }

    /** 登记本次实例的三元组（启动器解析出来的目录与版本 json）。判定与界面读同一份。 */
    public void instance(Path gameDir, Path versionJson, String loaderLabel) {
        this.instance = new InstanceContext(gameDir, versionJson, loaderLabel);
    }

    /** 本次实例的三元组；调用方没登记时返回 {@link java.util.Optional#empty()}，不猜。 */
    public java.util.Optional<InstanceContext> instanceContext() {
        return java.util.Optional.ofNullable(instance);
    }

    /**
     * 实例上下文：目录、版本 json、以及启动器解析出的加载器标签。
     *
     * <p>为什么把这三样一起交出去：单独一个路径说明不了「这台机器上跑的是哪个实例」，
     * 而分类证据（实例 / 启动器 / 制品）要的是三元组对得上，不是三个各自独立的值。
     */
    public record InstanceContext(Path gameDir, Path versionJson, String loaderLabel) {
        public InstanceContext {
            java.util.Objects.requireNonNull(loaderLabel, "instance.loaderLabel");
        }

        /** 台账行：一条就能写清「这是哪个实例」。 */
        public String line() {
            return "instance gameDir=" + gameDir + " versionJson=" + versionJson + " loader=" + loaderLabel;
        }
    }

    public static Verdict loadAgainstHostJar(List<Path> modJars, Path hostJar) throws IOException {
        return new LoaderPipeline().load(modJars, JarInjectionTargetRegistry.fromHostJar(hostJar));
    }

    /** 对账表只放真有值的条目：转换器没给出对账时不下结论，也不编一个 0。 */
    private static Map<String, GapLedger.Reconciliation> reconciliationOf(
            UmIr.Mod ir, GapLedger.Reconciliation reconciliation) {
        return java.util.Optional.ofNullable(reconciliation)
                .map(found -> Map.of(ir.mod().id(), found))
                .orElseGet(Map::of);
    }

    /**
     * 扣掉「宿主自带的身份」：{@code minecraft} 与我们按来源格式作答的三个加载器身份。
     *
     * <p>每个真实 Fabric 制品都把 {@code minecraft} / {@code fabricloader} 声明成必需依赖，而它们不是
     * 「本次加载的模组集合」里的成员——直接送进依赖图会把每一件正常模组判成 {@code DEPENDENCY_MISSING}，
     * 那是假缺口，比真缺口更贵。扣掉的是**身份**，不是校验：其余依赖照常判定。
     */
    static List<UmIr.Mod> withoutHostProvided(List<UmIr.Mod> mods) {
        List<UmIr.Mod> kept = new ArrayList<>();
        for (UmIr.Mod mod : mods) {
            List<UmIr.Dependency> dependencies = new ArrayList<>();
            for (UmIr.Dependency dependency : mod.dependencies()) {
                if (HOST_PROVIDED.contains(dependency.modId())) {
                    continue;
                }
                dependencies.add(dependency);
            }
            if (dependencies.size() == mod.dependencies().size()) {
                kept.add(mod);
                continue;
            }
            kept.add(new UmIr.Mod(
                    mod.umirVersion(),
                    mod.sourceLoader(),
                    mod.side(),
                    mod.artifact(),
                    mod.mod(),
                    mod.entrypoints(),
                    mod.mixins(),
                    List.copyOf(dependencies),
                    mod.unmappedDeclarations()));
        }
        return List.copyOf(kept);
    }

    /**
     * 同名判定：按作用域分成「真冲突」与「跨父同名库」两档，判据只有 {@link ModIdScopes} 一份。
     *
     * <p>真冲突属于用户写死的冲突类：主流加载器在同一加载器里遇到重名也一样会崩，所以不做
     * 「先到者胜 / 跳过后者 / 记降级台账继续跑」，直接停，并让人从一行里看出是哪个制品和谁撞了。
     *
     * <p>跨父同名库**不是冲突**：两个父制品各自把同一个库打进来是生态常态（实测 45 件批里 15 个 id）。
     * 它们走「隔离缺口」这一档——默认继续加载，但必须把两份来源与版本显式打出来。
     * 判定点只能在这里：只有这一层同时看得到全部制品。
     */
    private Optional<Stage> duplicateModId(List<UmIr.Mod> mods) {
        List<ModIdScopes.Collision> collisions = ModIdScopes.classify(ModIdScopes.claimsOf(mods));
        List<ModIdScopes.Collision.Duplicate> duplicates = new ArrayList<>();
        for (ModIdScopes.Collision collision : collisions) {
            if (collision instanceof ModIdScopes.Collision.Duplicate duplicate) {
                duplicates.add(duplicate);
            } else if (collision instanceof ModIdScopes.Collision.Isolateless isolateless) {
                reportIsolateless(isolateless);
            } else {
                throw new IllegalStateException("未登记的作用域碰撞结论 " + collision.getClass().getName()
                        + "（id=" + collision.modId() + "）：判据加了分支却没有结算点");
            }
        }
        if (duplicates.isEmpty()) {
            return Optional.empty();
        }
        // 每一个都打一行：只报第一条会让「本批撞了几个」变成一句话里的数字，查不出其余是哪些 id。
        for (ModIdScopes.Collision.Duplicate duplicate : duplicates) {
            List<String> each = new ArrayList<>();
            for (ModIdScopes.Claim claim : duplicate.claims()) {
                each.add(claim.describe());
            }
            System.out.println("mod-id-scope-duplicate id=" + duplicate.modId()
                    + " sources=" + String.join(",", each));
        }
        List<LoadRefusal> refusals = new ArrayList<>();
        for (ModIdScopes.Collision.Duplicate duplicate : duplicates) {
            refusals.add(refuseDuplicateId(duplicate, duplicates.size()));
        }
        return Optional.of(new Stage.Refused(List.copyOf(refusals)));
    }

    /**
     * 一个同 id 碰撞的拒绝，逐条产出。
     *
     * <p><b>「同一制品内的两处声明」这个事实在这里算出来，并写进 detail</b>：外层与它自己的内嵌层同 id、
     * 或同一件内嵌两次同 id，是**该制品自己的元数据把同一个名字写了两遍**，性质与「两件制品撞车」不同。
     * 归因桶今天仍会落到 {@code MOD_CONFLICT}：{@link RefusalTally#bucketOf} 对已登记的码只读
     * {@code AttributionTable}（按码定桶，不看这一条的归因），而 {@code MOD_ID_DUPLICATE} 在表里就是
     * {@code MOD_CONFLICT}。**一种码表达不了两种归属**，所以这条要由 L1 另立一个
     * {@code MOD_ID_DECLARED_TWICE}（表里记 {@code MOD_DEFECT}）；码一到位，这里只换码，判据不动。
     */
    private static LoadRefusal refuseDuplicateId(ModIdScopes.Collision.Duplicate duplicate, int total) {
        List<String> sources = new ArrayList<>();
        for (ModIdScopes.Claim claim : duplicate.claims()) {
            sources.add(claim.describe());
        }
        String detail = "模组 id " + duplicate.modId() + " 被 " + duplicate.claims().size() + " 个来源同时声明："
                + String.join("、", sources)
                + "；同场加载无法决定谁生效，按冲突类停止加载（不做先到者胜）"
                + (total > 1 ? "；本批共有 " + total + " 个 id 这样撞了" : "");
        List<String> artifacts = duplicate.claims().stream().map(ModIdScopes.Claim::artifact).toList();
        String singleArtifact = singleArtifactScope(duplicate);
        if (!singleArtifact.isEmpty()) {
            detail = detail + "；两处声明都在 " + singleArtifact
                    + " 里，是该制品自己的元数据问题（同一个名字写了两遍），不是两件制品撞车";
        }
        return HostFailure.refuseConflict(Refusals.MOD_ID_DUPLICATE, "CLS-022", detail, artifacts).asRefusal();
    }

    /**
     * 这两处声明是否同属一件制品：是则返回那个制品文件名，不是则返回空串。
     *
     * <p>判据用 {@link ModIdScopes.Claim#scope()}（外层制品文件名），不用「冲突集里有没有两个不同成员」——
     * 后者是识别「两个制品撞车」的条件，拿来判「一个制品内部撞车」会把责任判反。
     */
    private static String singleArtifactScope(ModIdScopes.Collision.Duplicate duplicate) {
        java.util.Set<String> scopes = new java.util.LinkedHashSet<>();
        for (ModIdScopes.Claim claim : duplicate.claims()) {
            scopes.add(claim.scope());
        }
        return scopes.size() == 1 ? scopes.iterator().next() : "";
    }

    /**
     * 跨父同名库：显式写出隔离缺口与两份来源，然后继续加载。
     *
     * <p>这条不是拒绝：制品没有做错什么，缺的是我们「同一 id 两份实现运行期隔离」的能力。
     * 但静默并进同一个类空间会让模组按另一份实现的版本走分支，而症状会在别人的代码里出现，
     * 所以两个父制品与各自版本必须在这一行里点出来。
     *
     * <p>缺口码 {@link dev.unimute.failure.CapabilityGapCodes.Code#NESTED_LIBRARY_UNISOLATED}：
     * 跨父内嵌同名库、各自识别得出但运行期隔离不了，归我方债——默认继续加载，{@code --strict} 中止。
     * 与 {@code NESTED_LIBRARY_SKIPPED}（我们主动没装）、{@code MOD_ID_DUPLICATE}（同一作用域内碰撞）
     * 是三种不同的结局，不许并成一个码。
     */
    private static void reportIsolateless(ModIdScopes.Collision.Isolateless isolateless) {
        List<String> sources = new ArrayList<>();
        for (ModIdScopes.Claim claim : isolateless.claims()) {
            sources.add(claim.describe());
        }
        // 行格式与主导者对齐：id 供报表聚合，a=/b= 是两份来源（各自 @版本）；
        // 超过两份时多出来的放进 extra=，不并进 a/b——否则「哪两份」这件事就没法从行里读回来。
        List<String> parents = isolateless.parents();
        String extra = parents.size() > 2
                ? " extra=" + (parents.size() - 2) + " " + String.join(",", sources.subList(2, sources.size()))
                : "";
        System.out.println(dev.unimute.failure.CapabilityGapCodes.Code.NESTED_LIBRARY_UNISOLATED.code()
                + " id=" + isolateless.modId()
                + " a=" + (sources.isEmpty() ? "-" : sources.get(0))
                + " b=" + (sources.size() < 2 ? "-" : sources.get(1))
                + extra
                + " —— 两个父制品各带一份同名库，运行期未隔离（同一 id 的两份实现会并进同一个类空间）；"
                + "不是制品的问题，是我们缺隔离能力，按缺口继续加载");
    }

    /**
     * 制品处理顺序：按文件名排序，顺序本身是确定性的一部分。
     *
     * <p>空集合是合法输入（只给宿主 jar 的启动）：内置注入源与模组无关，零个模组的启动正是
     * 「我们自己的加载器拉起原版」的最小形态。这里不做「空集合等于通过」的判决，判决由
     * {@code planned.modIds()} 是否为空、以及注入台账里有没有 APPLIED 行来给出。
     */
    public static List<Path> ordered(List<Path> modJars) {
        List<Path> copy = new ArrayList<>(modJars);
        copy.sort(Comparator.comparing(path -> path.getFileName().toString()));
        return List.copyOf(copy);
    }

    /** CONVERT 阶段：制品 → UMIR。任一份制品被拒绝即整体拒绝（CLS-006）。 */
    public Stage convert(List<Path> ordered) throws IOException {
        List<UmIr.Mod> mods = new ArrayList<>();
        Map<String, GapLedger.Reconciliation> reconciliations = new java.util.LinkedHashMap<>();
        Map<String, Map<String, LoadClassSet.Entry>> containers = new java.util.LinkedHashMap<>();
        // 每个容器的字节读取口，与 containers 同步合并：条目与读取口是同一个身份的两面。
        Map<String, java.util.function.Function<String, byte[]>> readers = new java.util.LinkedHashMap<>();
        List<String> uncovered = new ArrayList<>();
        List<LoadRefusal> refusals = new ArrayList<>();
        List<String> debtLines = new ArrayList<>();
        for (Path path : ordered) {
            String artifact = path.getFileName().toString();
            Stage outcome = convertOne(path);
            if (outcome instanceof Stage.Refused refused) {
                // 单件被拒只记它自己那一行，**继续下一件**：整批停掉会让其余制品连转换都没做，
                // 于是「没有逐件判决」——而没有逐件判决就没有通过率。
                artifactOutcomes.add(new ArtifactOutcome(artifact, List.of(), refused.refusals(), List.of()));
                refusals.addAll(refused.refusals());
                continue;
            }
            if (outcome instanceof Stage.Converted converted) {
                mods.addAll(converted.mods());
                reconciliations.putAll(converted.reconciliations());
                containers.putAll(converted.classSet().byContainer());
                // 读取口与条目一起搬：合并后只留条目就成了「有名字、没读取口」的残废集合，
                // 那一条在我们读某个模组的第一个类时才炸，而且炸在启动路径上。
                readers.putAll(converted.classSet().readers());
                converted.classSet().uncoveredReason().ifPresent(uncovered::add);
                List<String> modIds = new ArrayList<>();
                List<String> debts = new ArrayList<>();
                for (UmIr.Mod mod : converted.mods()) {
                    modIds.add(mod.mod().id());
                    debts.addAll(debtLinesOf(mod, debtLines));
                }
                artifactOutcomes.add(new ArtifactOutcome(artifact, modIds, List.of(), debts));
                continue;
            }
            throw new IllegalStateException("单制品转换只能返回 Converted 或 Refused，实际 " + outcome);
        }
        if (!refusals.isEmpty()) {
            // 全跑完之后再落拒绝档：判决语义与退出码不变（EXIT=1），但每件制品都有了自己的一行。
            return new Stage.Refused(List.copyOf(refusals));
        }
        java.util.Optional<Stage> duplicateId = duplicateModId(mods);
        if (duplicateId.isPresent()) {
            // 首行说 REFUSED，逐件明细就不能写 PASS：两套事实会让按明细聚合的报表
            // 把一件被拒的制品算成通过。
            if (duplicateId.get() instanceof Stage.Refused refused) {
                blameConflictArtifacts(refused.refusals());
            }
            return duplicateId.get();
        }
        // 未承载声明从硬拒改成**能力缺口 + 继续加载**（我方债）：CLS-006 的「要么完整要么拒绝」说的是
        // 转换结果本身不完整，而一个我们不认识的声明键不等于制品不可加载——硬拒的后果是 trace 的 inputs 为空、
        // 比不了分歧，而 trace 是我们判断误杀的唯一工具。缺口逐条进启动摘要，--strict 下由入口中止。
        return new Stage.Converted(List.copyOf(mods), Map.copyOf(reconciliations),
                LoadClassSet.of(containers, Map.copyOf(readers), uncovered.isEmpty()
                        ? java.util.Optional.empty()
                        : java.util.Optional.of(uncovered.get(0))));
    }

    /**
     * 这条拒绝是不是「我们自己的债」。
     *
     * <p>两条判据并列：① 码在 `CapabilityGapCodes` 登记表里（构造器级注入、通配、正则、不可访问…）；
     * ② 归因本身写着 {@code Attribution.LoaderInternal}（SELF 债）。第二条是主判据——
     * 「凡是归因是我们的码，默认不许中止启动」，而按码列表判会漏掉尚未登记的新码。
     * 模组缺陷与冲突两类**不**在这里：它们违反的是硬条款，该拒就拒。
     */
    private static boolean ourDebt(LoadRefusal refusal) {
        if (dev.unimute.failure.CapabilityGapCodes.isCapabilityGap(refusal.code())) {
            return true;
        }
        return refusal.attribution() instanceof dev.unimute.failure.Attribution.LoaderInternal;
    }

    /** 摘掉一个模组的注入声明：入口点、注册、依赖都留着，只放弃我们这一代还不支持的注入。 */
    /**
     * 冲突类判定：模组与模组之间的形态（同 id 两处来源、同一个独占插槽被两个模组占、依赖冲突）。
     *
     * <p>这类必须整组拒绝，不许「摘掉一个继续走」。区别在归因而非严重性：能力缺口是我们没做到
     * （默认继续加载、逐条记账、--strict 才中止），冲突是模组之间自己打架（主流加载器同样是显式停下
     * 并显示两个来源）。把冲突按缺口处理，玩家看到的是「装上了、功能少一半」，报表里写着「部分加载」，
     * 两边都不对。
     */
    private static boolean isConflict(LoadRefusal refusal) {
        return refusal.kind() == dev.unimute.failure.FailureKind.MOD_CONFLICT;
    }

    private static UmIr.Mod withoutMixins(UmIr.Mod mod) {
        return new UmIr.Mod(mod.umirVersion(), mod.sourceLoader(), mod.side(), mod.artifact(), mod.mod(),
                mod.entrypoints(), List.of(), mod.dependencies(), mod.unmappedDeclarations());
    }

    /**
     * 组装「问什么」：全部取原文（描述符清单、声明的 id、候选），不加我们的推断。
     *
     * <p>模组名/版本/描述/图标这几样，本层只从描述符的**条目名**与声明 id 里取得到，
     * 更细的字段在转换器手里；界面层要用更全的字段时，从 {@code Claim} 的原文里读，不要另开一条解析路。
     */
    private static ModLoaderPrompt.Question question(SourceJar jar, LoaderClaims.Ambiguous ambiguous) {
        java.util.List<String> descriptors = new java.util.ArrayList<>();
        java.util.List<LoaderClaims.Format> candidates = new java.util.ArrayList<>();
        for (LoaderClaims.Claim claim : ambiguous.claims()) {
            descriptors.add(claim.descriptor() + " (claims " + claim.format().label()
                    + (claim.substantiated() ? "，已实质化" : "，未实质化") + ")");
            if (!candidates.contains(claim.format())) {
                candidates.add(claim.format());
            }
        }
        String declaredId = ambiguous.claims().isEmpty() ? "" : ambiguous.claims().get(0).declaredId();
        String icon = jar.entryNames().stream().filter(name -> name.endsWith(".png")).findFirst().orElse("");
        return new ModLoaderPrompt.Question(jar.fileName(), declaredId, "", "", icon,
                descriptors, candidates);
    }

    private Stage convertOne(Path path) throws IOException {
        SourceJar jar;
        switch (SourceJar.read(path)) {
            case SourceJar.Outcome.Opened opened -> jar = opened.jar();
            case SourceJar.Outcome.Refused refused -> {
                return new Stage.Refused(List.of(refused.refusal()));
            }
        }
        // 来源格式按「描述符有没有被 jar 里的代码实质化」判，不按描述符份数判：
        // 数份数会把作者故意放的桩（journeymap 的 fabric.mod.json 只有一个 preLaunch）判成冲突。
        switch (LoaderClaims.select(jar)) {
            case LoaderClaims.Ambiguous ambiguous -> {
                // 前两级判不出来时问一次人：用户的选择优先于前两级，并且记进 formatNotes。
                // 问不出（命令行 / 无人值守 / 用户取消）才按现状拒——不许阻塞、不许每件都问。
                ModLoaderPrompt.Question question = question(jar, ambiguous);
                java.util.Optional<LoaderClaims.Format> answered = prompt.ask(question);
                formatNotes.add(question.line());
                if (answered.isEmpty()) {
                    return new Stage.Refused(List.of(refuseAmbiguousMetadata(jar, ambiguous)));
                }
                formatNotes.add("来源格式由用户选择: " + answered.get().label() + "（file=" + jar.fileName() + "）");
                System.out.println("mod-format chosen-by-user file=" + jar.fileName()
                        + " format=" + answered.get().label() + "（前两级判不出来，由用户选定）");
                return withNestedModules(path, convertAs(jar, answered.get()));
            }
            case LoaderClaims.NotAMod notAMod -> {
                // 有正面证据说它不是模组（MANIFEST 声明为库 / 外层无描述符但装着内嵌 jar）：跳过。
                // 不是拒绝、不进缺口台账——把它记成 MOD_METADATA_MISSING 是给玩家造一个不存在的错。
                // 它的类仍进类集合：随包库的类可能被别的模组引用，丢掉就是又一例「我们视野里不存在」。
                String line = dev.unimute.failure.EventCodes.LIBRARY_ARTIFACT_SKIPPED
                        + " artifact=" + jar.fileName()
                        + " basis=" + notAMod.basis()
                        + " reason=" + notAMod.basisText();
                System.out.println(line);
                formatNotes.add(line);
                // 判定时写下的 notes（按哪条证据、忽略了哪份描述符桩……）同样要进摘要：
                // 它们此前只活在 LoaderClaims 的返回值里，产品侧一行都不印——「这件被跳过了」
                // 于是只剩我们这一行通用说明，而玩家要问的「为什么」在返回值里没有读者。
                for (String note : notAMod.notes()) {
                    System.out.println(note);
                    formatNotes.add(note);
                }
                return new Stage.Converted(List.of(), Map.of(), LoadClassSet.ofJar(path));
            }
            case LoaderClaims.Unsubstantiated unsubstantiated -> {
                return new Stage.Refused(List.of(refuseMissingMetadata(jar, unsubstantiated.detail())));
            }
            case LoaderClaims.Chosen chosen -> {
                formatNotes.addAll(chosen.notes());
                return withNestedModules(path, convertAs(jar, chosen.format()));
            }
        }
    }

    /**
     * 把 jar-in-jar 内嵌模块并进转换结果。
     *
     * <p>为什么必须并：{@code NestedModules.collect} 早就把 {@code META-INF/jarjar/} 里的模块展开成清单项，
     * 但它此前<b>没有任何调用点</b>。于是 create 这类把 {@code flywheel}/{@code ponder} 放在 jarjar 里的制品，
     * 在依赖判定眼里根本没带这两个模组——一条「声明的依赖不在装载集里」的 {@code DEPENDENCY_MISSING}
     * 把正常模组判死。这是**误杀**，不是缺口。
     *
     * <p>合并顺序：外层在前（外层若已在转换结果里就跳过），内嵌按条目路径字典序——由
     * {@link NestedModules#collect(Path)} 给的顺序决定，本方法不再排一次。
     *
     * <p><b>同 id 的内嵌件不在这里去重。</b>去重会让一个真装了嵌套库的制品少掉整整一层，而日志里一个字都没有；
     * 判「同 id 算不算冲突」只有 {@link ModIdScopes} 一份判据：同一个父制品里两份同 id 是
     * {@code MOD_ID_DUPLICATE}（显式拒绝并写两个来源），不同父制品各带一份是跨父同名库（缺口继续加载）。
     *
     * <p>类集合不在这里重建：{@code Collector} 建类集合时已经遍历了 {@code jar.nestedJars()}，内嵌容器的
     * 类条目本来就在同一份 {@link LoadClassSet} 里。再建一份就回到「同一事实两个答案」的老路。
     */
    private Stage withNestedModules(Path path, Stage converted) throws IOException {
        if (converted instanceof Stage.Refused refused) {
            return refused;
        }
        if (!(converted instanceof Stage.Converted convertedStage)) {
            throw new IllegalStateException("单制品转换只能返回 Converted 或 Refused，实际 " + converted);
        }
        NestedModules.Result nested = NestedModules.collect(path);
        if (nested instanceof NestedModules.Result.Refused refused) {
            return new Stage.Refused(List.of(refused.refusal()));
        }
        if (!(nested instanceof NestedModules.Result.Collected collected)) {
            throw new IllegalStateException("嵌套展开只能返回 Collected 或 Refused，实际 " + nested);
        }
        if (!collected.notes().isEmpty()) {
            nestedNotes
                    .computeIfAbsent(path.getFileName().toString(), unused -> new ArrayList<>())
                    .addAll(collected.notes());
        }
        // 精确重复只并一次：{@link NestedModules#collect(Path)} 会把同一份内嵌 jar 报两次（外层扫描与内嵌扫描
        // 各一次），那是同一句声明被读了两遍，不是两个来源。判据逐字段：同一件制品、同一个 id、同一个版本。
        // 不同的来源（外层 vs 内嵌、两个不同内嵌）一律并进装载集，由 {@link ModIdScopes} 判是不是冲突——
        // 那份作用域判据是唯一的，这里不许再有一份「谁赢」的私判。
        java.util.Set<String> claimed = new java.util.LinkedHashSet<>();
        for (UmIr.Mod mod : convertedStage.mods()) {
            claimed.add(claimKey(mod));
        }
        List<UmIr.Mod> merged = new ArrayList<>(convertedStage.mods());
        for (NestedModules.Entry entry : collected.entries()) {
            // 外层由 convertAs 转过了（convertAll 里也有它），这里只并真正的内嵌层。
            if (!entry.nested()) {
                continue;
            }
            // 同 id 不在这里丢弃：那等于静默少装一层，而日志里一个字都没有。
            if (claimed.add(claimKey(entry.ir()))) {
                merged.add(entry.ir());
            }
        }
        return new Stage.Converted(List.copyOf(merged), convertedStage.reconciliations(),
                convertedStage.classSet());
    }

    /**
     * 一条声明的身份键：制品原文 + 模组 id + 版本。三样都相同，才是「同一句声明被读了两遍」。
     *
     * <p>为什么不只按 id 去重：外层与内嵌层同 id、或两个内嵌层同 id，是**两份来源**——玩家能看出该去掉哪一件，
     * 冲突行里也会印出两个制品。按 id 去重会把它们合成一条，于是冲突判据永远看不到第二次声明，
     * 那就是「静默少装一层」的形态。
     */
    private static String claimKey(UmIr.Mod mod) {
        return mod.artifact().fileName() + "#" + mod.mod().id() + "@" + mod.mod().version();
    }

    /**
     * 按判定出的来源格式走对应转换器——**取该制品的全部模块**，不只外层。
     *
     * <p>为什么必须走 {@code convertAll}：一个制品可以装多个模组（Fabric 的地基 {@code fabric-api}、
     * 以及 c2me 这类把 26 个模块放进 {@code META-INF/jars/} 的制品）。只转外层会得到「0 个混入、
     * 0 个入口点」，于是依赖校验看见的是「同包的模块不存在」，把一次**我们没转**记成模组的
     * {@code DEPENDENCY_MISSING}——性质错，玩家还会去装一个不需要装的 jar。
     */
    private Stage convertAs(SourceJar jar, LoaderClaims.Format format) {
        Collector collector;
        try {
            collector = new Collector(jar);
        } catch (LinkageError unreachable) {
            // 「我们的类取不到」与「制品有问题」必须分开：前者是环境（类目录在加载期间被换掉），
            // 后者才是要写进逐件判决的那一类。真实事故：EXIT=3 崩在 `new Collector(jar)`，
            // 报 NoClassDefFoundError: dev/unimute/host/LoaderPipeline$Collector，
            // 而同一时刻 build/classes/java/main 里那个 class 文件在盘上。
            throw selfClassUnreachable(jar, unreachable);
        }
        switch (format) {
            case FORGE -> {
                // 一个 jar 可以声明多个模组：`mods.toml` 里多段 `[[mods]]`（实测 `embeddium` 的 jar 同时声明
                // `embeddium` 与 `rubidium`），转换器按 modId 各出一份 IR，全部指向同一个制品文件。
                // 所以这里必须遍历 `irs()`——`Converted#ir()` 在多模组上直接抛（L2 故意这么设计），
                // 而「只取第一份」会让 `rubidium` 在我们的装载集里静默消失，依赖它的制品被判「没装」。
                // 对账也逐份做：`reconciliation()` 内部同样走 `ir()`，多模组下会从另一处再抛一次。
                ForgeConverter.Outcome outcome = forgeConverter.convert(jar);
                if (outcome instanceof ForgeConverter.Outcome.Converted converted) {
                    for (UmIr.Mod ir : converted.irs()) {
                        collector.converted(ir, GapLedger.reconcile(ir, converted.gaps()), converted.gaps());
                    }
                } else if (outcome instanceof ForgeConverter.Outcome.Refused refused) {
                    collector.refused(refused.refusal());
                } else {
                    collector.unknown(outcome);
                }
            }
            case NEOFORGE -> {
                for (NeoForgeConverter.Outcome outcome : neoForgeConverter.convertAll(jar)) {
                    if (outcome instanceof NeoForgeConverter.Outcome.Converted converted) {
                        collector.converted(converted.ir(), converted.reconciliation(), converted.gaps());
                    } else if (outcome instanceof NeoForgeConverter.Outcome.Refused refused) {
                        collector.refused(refused.refusal());
                    } else {
                        collector.unknown(outcome);
                    }
                }
            }
            case FABRIC -> {
                for (FabricConverter.Outcome outcome : fabricConverter.convertAll(jar)) {
                    if (outcome instanceof FabricConverter.Outcome.Converted converted) {
                        collector.converted(converted.ir(), converted.reconciliation(), converted.gaps());
                    } else if (outcome instanceof FabricConverter.Outcome.Refused refused) {
                        collector.refused(refused.refusal());
                    } else {
                        collector.unknown(outcome);
                    }
                }
            }
        }
        return collector.stage();
    }

    /**
     * 我们自己的类在运行期取不到：类目录被重建、或类路径上少了那一格。
     *
     * <p><b>这是环境不满足，不是制品的问题，也不是「类没编出来」。</b>判据：异常里缺失的名字以
     * {@code dev.unimute.} 开头（制品里的类不会出现在这条路径上），且 {@code LoaderPipeline} 本身已经
     * 初始化成功——同一个类加载器、同一个 code source 下，外层类能取到、它的内部类取不到，只可能是
     * 那份字节在两次解析之间从类路径上消失了。
     *
     * <p>证据一起进消息：定义加载器、{@code LoaderPipeline} 的 code source、以及缺失名字在**同一个加载器**
     * 下的资源解析结果。这三样能在下一次复现时把「两份 LoaderPipeline」与「一份但被换掉」直接分开。
     */
    static final String SELF_CLASS_UNREACHABLE = "LOADER_SELF_CLASS_UNREACHABLE";

    private IllegalStateException selfClassUnreachable(SourceJar jar, LinkageError unreachable) {
        String missing = missingSelfClass(unreachable);
        Class<?> self = LoaderPipeline.class;
        ClassLoader loader = self.getClassLoader();
        String resource = missing.isEmpty() || loader == null
                ? "<未取到缺失类名>"
                : String.valueOf(loader.getResource(missing.replace('.', '/') + ".class"));
        return new IllegalStateException(SELF_CLASS_UNREACHABLE
                + " artifact=" + jar.fileName()
                + " 取不到的类=" + (missing.isEmpty() ? unreachable.getMessage() : missing)
                + " loader=" + loader
                + " codeSource=" + self.getProtectionDomain().getCodeSource()
                + " resource=" + resource
                + " —— 环境不满足：运行期类目录必须是稳定的（本次加载期间类目录被重建或替换，"
                + "已加载的外层类与它引用的内部类分处两个时刻）；"
                + "产品发行版从 jar 运行没有这个形态，构建目录在加载期间被重建时才会有", unreachable);
    }

    /** 异常链上第一个「我们自己」的缺失类名（点分）；链上没有就返回空串，不猜。 */
    private static String missingSelfClass(LinkageError error) {
        Throwable current = error;
        while (current != null) {
            String message = current.getMessage() == null ? "" : current.getMessage().trim();
            if (message.startsWith("dev.unimute.") || message.startsWith("dev/unimute/")) {
                return message.replace('/', '.');
            }
            Throwable next = current.getCause();
            current = next == current ? null : next;
        }
        return "";
    }

    /**
     * 一个制品的全部模块结果：任何一个模块被拒，整个制品被拒（要么完整要么拒绝）。
     *
     * <p>顺序按转换器给的固定顺序（外层在前、嵌套按路径字典序），不依赖调用顺序。
     */
    private final class Collector {

        private final SourceJar jar;
        private final List<UmIr.Mod> mods = new ArrayList<>();
        private final Map<String, GapLedger.Reconciliation> reconciliations = new LinkedHashMap<>();
        private final List<LoadRefusal> refusals = new ArrayList<>();
        private final Map<String, Map<String, LoadClassSet.Entry>> containers = new LinkedHashMap<>();
        private final Map<String, java.util.function.Function<String, byte[]>> readers = new LinkedHashMap<>();
        private java.util.Optional<String> uncovered = java.util.Optional.empty();

        Collector(SourceJar jar) {
            this.jar = jar;
            // 类集合与转换同源：条目来自**这一次**读到的容器，不重新打开制品再扫。
            recordContainer(jar);
            for (String nested : jar.nestedJars()) {
                java.util.Optional<SourceJar> view = jar.sub(nested);
                if (view.isEmpty()) {
                    // 读不开就不能声称「这批制品里没有这个类」——那是把视野缺口说成事实。
                    uncovered = java.util.Optional.of("嵌套容器读不开: " + nested);
                    continue;
                }
                recordContainer(view.get());
            }
        }

        private void recordContainer(SourceJar container) {
            Map<String, LoadClassSet.Entry> entries = new LinkedHashMap<>();
            for (String name : container.entryNames()) {
                if (!name.endsWith(".class")) {
                    continue;
                }
                String internal = name.substring(0, name.length() - ".class".length());
                entries.put(internal, new LoadClassSet.Entry(
                        internal, jar.fileName(), container.fileName(), name));
            }
            containers.put(container.fileName(), entries);
            // 字节读取口就是这一次读取用的那份容器视图：不重新打开制品，也不另存一份字节。
            readers.put(container.fileName(), container::requireEntry);
        }

        /**
         * 转换期的能力缺口逐条进「本次放弃了什么」。
         *
         * <p>只把 {@code reconciliation} 的**条数**传下去是不够的：条数只说明「欠了几条」，说不出欠的是哪一条，
         * 而玩家与模组作者要的是「哪个声明没承载、为什么」。这里把缺口本体一起收下，逐条落成一行。
         */
        void converted(UmIr.Mod ir, GapLedger.Reconciliation reconciliation,
                List<dev.unimute.failure.CapabilityGap> gaps) {
            for (dev.unimute.failure.CapabilityGap gap : gaps) {
                unmappedDebts.add("放弃：" + gap.code() + " 模组=" + ir.mod().id()
                        + " 声明=" + gap.declaration() + " 位置=" + gap.location() + " 原因=" + gap.reason());
            }
            mods.add(ir);
            reconciliations.putAll(reconciliationOf(ir, reconciliation));
        }

        void refused(LoadRefusal refusal) {
            refusals.add(refusal);
        }

        void unknown(Object outcome) {
            refusals.add(refuseUnknownOutcome(jar, outcome));
        }

        Stage stage() {
            if (!refusals.isEmpty()) {
                return new Stage.Refused(List.copyOf(refusals));
            }
            return new Stage.Converted(List.copyOf(mods), Map.copyOf(reconciliations),
                    LoadClassSet.of(containers, readers, uncovered));
        }
    }

    /** PREFLIGHT 阶段：入口点参数 → 注入目标 → 冲突。顺序固定，任一步拒绝即整体拒绝。 */
    public Stage preflight(List<UmIr.Mod> mods, InjectionTargetRegistry host) {
        EntrypointArgumentPreflight.Result arguments = entrypointArguments.check(mods, entrypointArgumentProvider);
        if (arguments instanceof EntrypointArgumentPreflight.Result.Refused refused) {
            return new Stage.Refused(refused.refusals());
        }
        MixinPreflight.Result result = preflight.check(mods, host);
        if (result instanceof MixinPreflight.Result.Refused refused) {
            return new Stage.Refused(refused.refusals());
        }
        if (result instanceof MixinPreflight.Result.Accepted accepted) {
            return new Stage.Planned(accepted.plan());
        }
        return new Stage.Refused(List.of(refuseUnknownOutcome(mods.get(0).artifact().fileName(), result)));
    }

    public Verdict load(List<Path> modJars, InjectionTargetRegistry host) throws IOException {
        Stage converted = convert(ordered(modJars));
        if (converted instanceof Stage.Refused refused) {
            return new Verdict.Refused(refused.refusals(), List.of());
        }
        if (!(converted instanceof Stage.Converted convertedMods)) {
            return new Verdict.Refused(List.of(refuseUnknownOutcome("load", converted)), List.of());
        }
        // 依赖校验在预检之前，但必须先扣掉「宿主自带的身份」：每个真实 Fabric 制品都声明
        // minecraft / fabricloader 为必需依赖，而它们是宿主按来源格式作答的（唯一主导原则第 3 条），
        // 不在「本次加载的模组集合」里。不扣掉就会把每一件正常的模组判成 DEPENDENCY_MISSING ——
        // 那是假缺口，比真缺口更贵。
        List<UmIr.Mod> survivors = new ArrayList<>(convertedMods.mods());
        List<LoadRefusal> preflightRefusals = new ArrayList<>();
        // 依赖判定本身是「先收全部 modIds 与依赖声明、再一次判」——跨集合依赖（A 依赖 B、B 只是排在后面）
        // 因此成立；单件隔离才会产生「A 缺 B」那种假拒。收齐之后按 modId 归因，被拒的剔出去、其余继续。
        DependencyGraph.Verdict dependencies = DependencyGraph.evaluate(withoutHostProvided(survivors));
        if (dependencies instanceof DependencyGraph.Verdict.Refused refusedDependencies) {
            // 冲突类（依赖冲突）一律整组拒绝：不做「先到者胜、后者摘掉」，那等于替玩家挑一个模组。
            if (refusedDependencies.refusals().stream().anyMatch(LoaderPipeline::isConflict)) {
                return new Verdict.Refused(refusedDependencies.refusals(), convertedMods.mods());
            }
            for (LoadRefusal refusal : refusedDependencies.refusals()) {
                java.util.Optional<String> blamed = blamedModOf(refusal);
                if (blamed.isEmpty()) {
                    // 归不到具体模组的依赖拒绝不许就地吞掉：整组按拒绝处理，理由原样带出去。
                    return new Verdict.Refused(refusedDependencies.refusals(), convertedMods.mods());
                }
                // 被拒的若是**外层制品**，它的嵌套件一律不进运行期：外层被拒而嵌套件照跑入口点，
                // 是「半加载」——玩家看到的是「装了，功能没有」，报表里却写成 REFUSED。整件拒绝是判决，
                // 半加载是事故，两者不能混。嵌套件自己的 id 与外层不同，光按 modId 摘不掉它们。
                java.util.Optional<UmIr.Mod> victim = survivors.stream()
                        .filter(mod -> mod.mod().id().equals(blamed.get()))
                        .findFirst();
                survivors.removeIf(mod -> mod.mod().id().equals(blamed.get()));
                victim.ifPresent(dropped -> dropNestedOf(dropped, survivors, refusal));
                preflightRefusals.add(refusal);
                blameArtifact(blamed.get(), refusal);
            }
        }
        if (survivors.isEmpty() && !preflightRefusals.isEmpty()) {
            // 全部制品都被摘掉了：那是「每件都各有它自己的一行」的拒绝，不是「这次没有模组」。
            return new Verdict.Refused(preflightRefusals, convertedMods.mods());
        }
        // 一个模组都没剩下、但也没有任何拒绝记录 = 本次加载的制品全都不是模组（库 jar、内嵌包装）。
        // 这不是拒绝：`convert()` 的契约写着空集合是合法输入，零模组启动也是放行（内核那一段的注释同理）。
        // 旧写法在这里返回 `Verdict.Refused(空)`，于是「全是库」的一次启动以 EXIT=1 + 一条 refusal 都没有
        // 收场——判决行缺席与「我们崩了」在脚本眼里是同一个数，正是「没有判决行不许记被拒绝」那条要防的形态。
        // 照常过预检：`preflight(List.of(), host)` 给出空计划，`Verdict.Planned` 如实说出「零个模组」。
        Stage planned = preflight(survivors, host);
        // 能力缺口（构造器级注入、通配、正则、不可访问……）不是「这个制品不能加载」，是「我们这一代数不完备」。
        // 处置：把涉及模组的注入声明摘掉（其入口点与注册仍然照跑），每条缺口单独记一行「放弃：…」，
        // 再判一次。绝不因为一个注入点我们不支持就把整个游戏挡在门外——玩家看到的是「游戏起不来了」，
        // 而日志里那条缺口本来只要一行。--strict 由入口按 unmappedDebts 中止，这里只管不中止。
        for (int round = 0; round < MAX_GAP_ROUNDS && planned instanceof Stage.Refused gapOnly; round++) {
            List<LoadRefusal> gaps = gapOnly.refusals().stream()
                    .filter(LoaderPipeline::ourDebt)
                    .toList();
            if (gaps.isEmpty() || gaps.size() != gapOnly.refusals().size()) {
                break;
            }
            java.util.Set<String> blamed = new java.util.TreeSet<>();
            for (LoadRefusal gap : gaps) {
                blamedModOf(gap).ifPresent(blamed::add);
                unmappedDebts.add("放弃：" + gap.code() + " " + dev.unimute.failure.RefusalLine.fields()
                        .clause(gap.clause()).subject(gap.subject()).detail(gap.detail()).render());
            }
            if (blamed.isEmpty()) {
                // 归不到具体模组：说明拒绝来自注入面之外（或我们算不出归属）。最后一招是把所有模组的
                // 注入声明一起摘掉再判一次——游戏能起来、缺口逐条在账上，比整组拒绝强。
                for (LoadRefusal gap : gaps) {
                    unmappedDebts.add("放弃：" + gap.code() + " " + dev.unimute.failure.RefusalLine.fields()
                            .clause(gap.clause()).subject(gap.subject()).detail(gap.detail()).render());
                }
                survivors.replaceAll(LoaderPipeline::withoutMixins);
                planned = preflight(survivors, host);
                continue;
            }
            survivors.replaceAll(mod -> blamed.contains(mod.mod().id()) ? withoutMixins(mod) : mod);
            planned = preflight(survivors, host);
        }
        if (planned instanceof Stage.Refused refused) {
            // 冲突类（同一个独占插槽被两个模组占）不许「摘掉一个继续走」：主流加载器遇到重名/独占冲突是
            // 直接停下并显示，我们也一样。摘掉后者会让玩家以为装上了、功能却缺一半，而报表里写着部分加载。
            if (refused.refusals().stream().anyMatch(LoaderPipeline::isConflict)) {
                return new Verdict.Refused(refused.refusals(), convertedMods.mods());
            }
            List<LoadRefusal> unattributed = new ArrayList<>();
            for (LoadRefusal refusal : refused.refusals()) {
                java.util.Optional<String> blamed = blamedModOf(refusal);
                if (blamed.isEmpty()) {
                    unattributed.add(refusal);
                    continue;
                }
                survivors.removeIf(mod -> mod.mod().id().equals(blamed.get()));
                preflightRefusals.add(refusal);
                blameArtifact(blamed.get(), refusal);
            }
            if (!unattributed.isEmpty()) {
                return new Verdict.Refused(refused.refusals(), convertedMods.mods());
            }
            if (survivors.isEmpty()) {
                return new Verdict.Refused(preflightRefusals, convertedMods.mods());
            }
            Stage recheck = preflight(survivors, host);
            if (recheck instanceof Stage.Refused stillRefused) {
                return new Verdict.Refused(stillRefused.refusals(), convertedMods.mods());
            }
            planned = recheck;
        }
        if (!(planned instanceof Stage.Planned accepted)) {
            return new Verdict.Refused(List.of(refuseUnknownOutcome("load", planned)), convertedMods.mods());
        }
        List<String> modIds = survivors.stream().map(mod -> mod.mod().id()).toList();
        if (preflightRefusals.isEmpty()) {
            return new Verdict.Planned(
                    modIds, accepted.plan(), survivors, convertedMods.reconciliations(), convertedMods.classSet());
        }
        return new Verdict.PartiallyRefused(
                modIds, accepted.plan(), survivors, convertedMods.reconciliations(),
                convertedMods.classSet(), preflightRefusals);
    }

    /**
     * 外层制品被拒时，把它子树里的嵌套件从放行清单里摘掉，并把「因外层被拒而未装载」记成一行。
     *
     * <p>只在外层自己（非嵌套名）被拒时摘：像 {@code fabric-api} 这种「外层是个壳、真正的模组在内层」的
     * 制品里，内层各件是彼此独立的模组，摘掉一个内层的不能连坐兄弟。
     */
    private void dropNestedOf(UmIr.Mod victim, List<UmIr.Mod> survivors, LoadRefusal refusal) {
        String victimArtifact = victim.artifact().fileName();
        if (victimArtifact.contains(ArtifactSources.NESTED_SEPARATOR)) {
            return;
        }
        String outer = ArtifactSources.outerFileName(victimArtifact);
        List<String> dropped = new ArrayList<>();
        survivors.removeIf(mod -> {
            boolean nestedOfVictim = mod.artifact().fileName().contains(ArtifactSources.NESTED_SEPARATOR)
                    && ArtifactSources.outerFileName(mod.artifact().fileName()).equals(outer);
            if (nestedOfVictim) {
                dropped.add(mod.mod().id() + " (" + mod.artifact().fileName() + ")");
            }
            return nestedOfVictim;
        });
        if (dropped.isEmpty()) {
            return;
        }
        java.util.Collections.sort(dropped);
        String line = "因外层被拒，未装载其嵌套件 " + dropped.size() + " 件: " + dropped
                + "（外层 " + outer + " 的拒绝码 " + refusal.code() + "）";
        nestedNotes.computeIfAbsent(outer, unused -> new ArrayList<>()).add(line);
        System.out.println("nested-of-refused-outer " + line);
    }

    /**
     * 结果类型的未知分支：CONVERT / PREFLIGHT 的实现被替换却忘了登记新分支时，
     * 必须在装配层响亮失败，而不是让某个默认值继续跑。
     */
    private LoadRefusal refuseUnknownOutcome(Object subject, Object outcome) {
        return Refusals.refuse(new FailureClassifier.Draft(
                Refusals.STAGE_OUTCOME_UNKNOWN,
                "loader-pipeline",
                "CLS-018",
                "装配层收到未登记的阶段结果类型 " + outcome.getClass().getName()
                        + "（subject=" + subject + "）：阶段的返回值必须落在 Converted / Planned / Refused 之一，"
                        + "未知形态不允许继续执行",
                new Attribution.LoaderInternal(
                        "loader-pipeline", "阶段返回值必须属于契约声明的结果类型集合", true)));
    }

    /** 两份以上加载器声明都被代码实质化、且 modId 不同：按哪一份转换都会丢掉另一份声明，不猜。 */
    /**
     * 一条拒绝该归到哪个模组：{@code SingleModArtifact} 直接给 modId；{@code ConflictWitness} 给最小冲突集，
     * 取第一方（冲突双方各自被拒，逐件明细因此每人一行）。归不出来就返回空——**不许就近归给第一个模组**。
     */
    private static java.util.Optional<String> blamedModOf(LoadRefusal refusal) {
        if (refusal.attribution() instanceof Attribution.SingleModArtifact single) {
            return java.util.Optional.of(single.modId());
        }
        if (refusal.attribution() instanceof Attribution.ConflictWitness witness) {
            return witness.minimalConflictSet().stream().findFirst();
        }
        return java.util.Optional.empty();
    }

    /**
     * 冲突类拒绝回填到逐件判决：冲突见证里装的是**制品原文**（{@code a.jar} / {@code a.jar!/inner.jar}），
     * 不是模组 id，所以走不了 {@link #blameArtifact} 那条按 id 匹配的路。
     *
     * <p>内嵌件归到它的外层制品上：明细行的单位是制品文件，内嵌层没有自己的明细行。
     */
    private void blameConflictArtifacts(List<LoadRefusal> refusals) {
        for (LoadRefusal refusal : refusals) {
            if (!(refusal.attribution() instanceof Attribution.ConflictWitness witness)) {
                continue;
            }
            for (String involved : witness.minimalConflictSet()) {
                String outer = ArtifactSources.outerFileName(involved);
                for (int index = 0; index < artifactOutcomes.size(); index++) {
                    ArtifactOutcome outcome = artifactOutcomes.get(index);
                    if (outcome.artifact().equals(outer) && !outcome.refused()) {
                        artifactOutcomes.set(index, new ArtifactOutcome(
                                outcome.artifact(), outcome.modIds(), List.of(refusal), outcome.debts()));
                    }
                }
            }
        }
    }

    /** 预检阶段的拒绝回填到逐件判决里：明细行必须与首行一致，否则审查员读到的是两套事实。 */
    private void blameArtifact(String modId, LoadRefusal refusal) {
        for (int index = 0; index < artifactOutcomes.size(); index++) {
            ArtifactOutcome outcome = artifactOutcomes.get(index);
            if (outcome.modIds().contains(modId) && !outcome.refused()) {
                artifactOutcomes.set(index, new ArtifactOutcome(
                        outcome.artifact(), outcome.modIds(), List.of(refusal), outcome.debts()));
                return;
            }
        }
    }

    /** 一件制品的能力缺口行：逐条写「哪个模组的哪个声明没承载」，进启动摘要。 */
    private List<String> debtLinesOf(UmIr.Mod mod, List<String> sink) {
        List<String> lines = new ArrayList<>();
        for (UmIr.UnmappedDeclaration declaration : mod.unmappedDeclarations()) {
            String line = "模组 " + mod.mod().id() + " 的声明 " + declaration.declaration()
                    + " 没有承载（" + UNMAPPED_DECLARATIONS + "）：" + declaration.reason();
            lines.add(line);
            sink.add(line);
        }
        unmappedDebts.addAll(lines);
        return lines;
    }


    /** 未承载声明导致整件拒绝的码（与转换器同一个码，报表按码聚合才对得上）。 */
    static final String UNMAPPED_DECLARATIONS = "UNMAPPED_DECLARATIONS";

    private LoadRefusal refuseAmbiguousMetadata(SourceJar jar, LoaderClaims.Ambiguous ambiguous) {
        List<String> locations = ambiguous.claims().stream()
                .filter(LoaderClaims.Claim::substantiated)
                .map(claim -> claim.descriptor() + "(id=" + claim.declaredId() + ")")
                .toList();
        return Refusals.refuse(new FailureClassifier.Draft(
                Refusals.MOD_METADATA_AMBIGUOUS,
                jar.fileName(),
                "CLS-006",
                ambiguous.detail(),
                new Attribution.SingleModArtifact(jar.fileName(), METADATA_SPEC, locations)));
    }

    /**
     * 没有任何可判定的来源加载器：描述符一份都没有，或者有描述符但没有一份被 jar 里的代码实质化。
     *
     * <p>两种情况共用同一个码（码表在契约侧，新增码要走 `主`），但 {@code detail} 必须把
     * 「一份描述符都没有」与「描述符在、但没有代码证据」写清楚——那是两个不同的结论，混成一句
     * 「没有版本声明」会让外部脚本把「我们没读到」当成「制品没写」。
     */
    private LoadRefusal refuseMissingMetadata(SourceJar jar, String detail) {
        return Refusals.refuse(new FailureClassifier.Draft(
                Refusals.MOD_METADATA_MISSING,
                jar.fileName(),
                "CLS-006",
                detail + "（在 " + jar.entryNames().size() + " 个条目里核过 " + FABRIC_METADATA + "、"
                        + NEOFORGE_METADATA + "、" + FORGE_METADATA + "）",
                new Attribution.SingleModArtifact(
                        jar.fileName(),
                        METADATA_SPEC,
                        List.of(
                                FABRIC_METADATA + " (缺失)",
                                NEOFORGE_METADATA + " (缺失)",
                                FORGE_METADATA + " (缺失)"))));
    }
}
