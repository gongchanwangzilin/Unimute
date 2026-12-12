package dev.unimute.depend;

import dev.unimute.failure.Attribution;
import dev.unimute.failure.FailureClassifier;
import dev.unimute.failure.FailureKind;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.Refusals;
import dev.unimute.ir.UmIr;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 一次依赖声明映射的结果：{@code mapped} 与 {@code unmapped} 两部分，二者互斥地决定结论——
 * {@code unmapped} 非空即整体拒绝加载（CLS-006），绝不部分加载、绝不丢弃已识别的声明。
 *
 * <p>两类未映射声明按归因分开记录，拒绝时按证据形态定责：
 * <ul>
 *   <li>{@link FailureKind#MOD_DEFECT}：块结构本身违反平台格式（缺 modId、type 非法、版本范围非字符串），
 *       缺陷位置在该制品内部；</li>
 *   <li>{@link FailureKind#LOADER_DEFECT}：格式合法但语义超出 UMIR v1 能力（例如我们尚未建模的声明形态）。</li>
 * </ul>
 *
 * <p>第三栏 {@link #ignored()} 放「已识别、但对本宿主上这条依赖的加载判定没有影响」的字段：它们不参与
 * 结论（既不承载也不拒绝），但必须留痕，否则制品下次被问到「这条声明去哪了」就没有答案。
 * {@link #sideDeclarations()} 是 side 字段的结构化留痕，转换器用它判定模组侧别。
 */
public final class DependencyMappingResult {

    /** MOD_DEFECT 分支的失败码：依赖声明违反平台元数据格式。 */
    public static final String CODE_METADATA_INVALID =
            dev.unimute.failure.CapabilityGapCodes.Code.DEPENDENCY_METADATA_INVALID.code();

    /** LOADER_DEFECT 分支的失败码：存在 v1 无法转换的声明（与第一轮同口径）。 */
    public static final String CODE_UNMAPPED = dev.unimute.failure.Refusals.UNMAPPED_DECLARATIONS;

    public static final String CLAUSE = "CLS-006";

    private static final Comparator<Unmapped> UNMAPPED_ORDER =
            Comparator.comparing(Unmapped::declaration).thenComparing(Unmapped::pointer);

    private static final Comparator<Ignored> IGNORED_ORDER =
            Comparator.comparing(Ignored::declaration).thenComparing(Ignored::pointer);

    private static final Comparator<SideDeclaration> SIDE_ORDER =
            Comparator.comparing(SideDeclaration::owner).thenComparing(SideDeclaration::pointer);

    /**
     * 一条「已识别、但不承载也不拒绝」的依赖字段声明。
     *
     * <p>它与 {@link Unmapped} 的区别是判定结论：{@code Unmapped} 意味着「我们无法忠实表达」，
     * 因此按 CLS-006 拒绝；{@code Ignored} 意味着「这条声明不改变我们宿主上这条依赖的加载判定」，
     * 于是放行，但必须留痕——同一个制品下次被问到「为什么它的 ordering 没了」时，答案在这一栏里。
     *
     * @param declaration 声明名，例如 {@code [[dependencies.examplemod]].ordering}
     * @param pointer     定位：{@code 文件#line N}
     * @param reason      为什么对加载判定没有影响，不得是「不支持」这类空泛表述
     */
    public record Ignored(String declaration, String pointer, String reason) {

        public Ignored {
            requireText(declaration, "ignored.declaration");
            requireText(pointer, "ignored.pointer");
            requireText(reason, "ignored.reason");
            if (reason.strip().length() < Unmapped.MIN_REASON_LENGTH) {
                throw new IllegalArgumentException("留痕理由过短，属于空泛理由（需 ≥ "
                        + Unmapped.MIN_REASON_LENGTH + " 字符）: " + reason);
            }
        }
    }

    /**
     * 依赖块里 {@code side} 字段的一次声明。
     *
     * <p>Forge 1.20.1 的 {@code ModSorter.verifyDependencyVersions} 用
     * {@code IModInfo$DependencySide.isCorrectSide()} 过滤依赖检查，因此这个字段说的是
     * 「这条依赖在该侧才检查」，不是模组侧别。{@code owner} 保留表头里的 modid，
     * 转换器据此判定这条声明属于本制品还是别的模组。
     *
     * @param owner   表头 {@code [[dependencies.<owner>]]} 里的 modid
     * @param side    取值：{@code BOTH} / {@code CLIENT} / {@code SERVER}
     * @param pointer 定位：{@code 文件#line N}
     */
    public record SideDeclaration(String owner, String side, String pointer) {

        public SideDeclaration {
            requireText(owner, "side.owner");
            requireText(side, "side.value");
            requireText(pointer, "side.pointer");
        }
    }

    /**
     * 一条无法映射的依赖声明。
     *
     * @param declaration 声明名，例如 {@code side} 或 {@code [[dependencies.examplemod]] #1}
     * @param pointer     定位：{@code 文件#指针} 或 {@code 文件#line N}
     * @param reason      具体理由，不得是“不支持”这类空泛表述
     * @param kind        归因标签：平台格式违规为 MOD_DEFECT，v1 能力缺口为 LOADER_DEFECT
     */
    public record Unmapped(String declaration, String pointer, String reason, FailureKind kind) {

        private static final int MIN_REASON_LENGTH = 8;

        public Unmapped {
            requireText(declaration, "unmapped.declaration");
            requireText(pointer, "unmapped.pointer");
            requireText(reason, "unmapped.reason");
            if (reason.strip().length() < MIN_REASON_LENGTH) {
                throw new IllegalArgumentException("未映射理由过短，属于空泛理由（需 ≥ " + MIN_REASON_LENGTH + " 字符）: " + reason);
            }
            if (kind == null) {
                throw new IllegalArgumentException("未映射声明必须携带归因标签: " + declaration);
            }
        }

        public UmIr.UnmappedDeclaration toIrUnmapped() {
            return new UmIr.UnmappedDeclaration(declaration, pointer, reason);
        }
    }

    /** 声明方判不出来的依赖块（表名不是 {@code [[dependencies.<modid>]]} 形态）：在这种制品里它会先变成未映射。 */
    public static final String UNOWNED = "";

    private final String component;
    private final String platformSpec;
    private final List<DependencyDeclaration> mapped;
    private final List<Unmapped> unmapped;
    private final List<Ignored> ignored;
    private final List<SideDeclaration> sideDeclarations;
    private final int declaredPoints;
    private final Map<String, Integer> declaredPointsByOwner;

    /**
     * 只带映射/未映射两栏的结果（没有需要留痕的字段时使用）。
     *
     * @param component    加载器组件名，用于 {@link Attribution.LoaderInternal}
     * @param platformSpec 被违反（或说是被超出）的平台规范标识，用于 {@link Attribution.SingleModArtifact}
     * @param mapped       成功映射的声明；内部按 {@link DependencyDeclaration#ORDER} 排序后不可变保存
     * @param unmapped     无法映射的声明；内部按 declaration → pointer 排序后不可变保存
     */
    public DependencyMappingResult(
            String component,
            String platformSpec,
            List<DependencyDeclaration> mapped,
            List<Unmapped> unmapped) {
        this(component, platformSpec, mapped, unmapped, List.of(), List.of());
    }

    /**
     * @param component        加载器组件名，用于 {@link Attribution.LoaderInternal}
     * @param platformSpec     被违反（或说是被超出）的平台规范标识，用于 {@link Attribution.SingleModArtifact}
     * @param mapped           成功映射的声明；内部按 {@link DependencyDeclaration#ORDER} 排序后不可变保存
     * @param unmapped         无法映射的声明；内部按 declaration → pointer 排序后不可变保存
     * @param ignored          已识别但不承载、也不拒绝的字段声明；按 declaration → pointer 排序
     * @param sideDeclarations 依赖块里的 side 声明；按 owner → pointer 排序，供转换器决定模组侧别与留痕
     */
    public DependencyMappingResult(
            String component,
            String platformSpec,
            List<DependencyDeclaration> mapped,
            List<Unmapped> unmapped,
            List<Ignored> ignored,
            List<SideDeclaration> sideDeclarations) {
        this(component, platformSpec, mapped, unmapped, ignored, sideDeclarations, 0, Map.of());
    }

    /**
     * @param component             加载器组件名
     * @param platformSpec          被违反（或说是被超出）的平台规范标识
     * @param mapped                成功映射的声明
     * @param unmapped              无法映射的声明
     * @param ignored               已识别但不承载、也不拒绝的字段声明（side / ordering 这类）
     * @param sideDeclarations      依赖块里的 side 声明
     * @param declaredPoints        <b>原件里数出来的依赖声明点数</b>：解析原文时逐个点数，不从产出侧累加。
     *                              它是 {@code GapLedger} 逐段对账的<b>分母</b>——一条声明在承载与台账两处
     *                              都没出现时，只有这个数不动，差值才露出来
     * @param declaredPointsByOwner 按 {@code [[dependencies.<modid>]] 表头}（声明方）分的声明点数；
     *                              Forge 的多模组制品据此把分母分给各自的 IR。表头判不出来的块记在
     *                              {@link #UNOWNED} 下
     */
    public DependencyMappingResult(
            String component,
            String platformSpec,
            List<DependencyDeclaration> mapped,
            List<Unmapped> unmapped,
            List<Ignored> ignored,
            List<SideDeclaration> sideDeclarations,
            int declaredPoints,
            Map<String, Integer> declaredPointsByOwner) {
        requireText(component, "result.component");
        requireText(platformSpec, "result.platformSpec");
        List<DependencyDeclaration> sortedMapped = new ArrayList<>(List.copyOf(mapped));
        sortedMapped.sort(DependencyDeclaration.ORDER);
        List<Unmapped> sortedUnmapped = new ArrayList<>(List.copyOf(unmapped));
        sortedUnmapped.sort(UNMAPPED_ORDER);
        List<Ignored> sortedIgnored = new ArrayList<>(List.copyOf(ignored));
        sortedIgnored.sort(IGNORED_ORDER);
        List<SideDeclaration> sortedSides = new ArrayList<>(List.copyOf(sideDeclarations));
        sortedSides.sort(SIDE_ORDER);
        this.component = component;
        this.platformSpec = platformSpec;
        this.mapped = List.copyOf(sortedMapped);
        this.unmapped = List.copyOf(sortedUnmapped);
        this.ignored = List.copyOf(sortedIgnored);
        this.sideDeclarations = List.copyOf(sortedSides);
        if (declaredPoints < 0) {
            throw new IllegalArgumentException("依赖声明点数不得为负: " + declaredPoints);
        }
        this.declaredPoints = declaredPoints;
        this.declaredPointsByOwner = Map.copyOf(
                new java.util.LinkedHashMap<>(java.util.Objects.requireNonNull(declaredPointsByOwner, "declaredPointsByOwner")));
    }

    public String component() {
        return component;
    }

    public String platformSpec() {
        return platformSpec;
    }

    public List<DependencyDeclaration> mapped() {
        return mapped;
    }

    public List<Unmapped> unmapped() {
        return unmapped;
    }

    /** 已识别、但不承载也不拒绝的字段声明（留痕）；非空不影响加载结论。 */
    public List<Ignored> ignored() {
        return ignored;
    }

    /** 依赖块里的 side 声明：转换器据此判定模组侧别，并把每一条都留痕。 */
    public List<SideDeclaration> sideDeclarations() {
        return sideDeclarations;
    }

    /**
     * 原件里数出来的依赖声明点数——逐段对账的<b>分母</b>。
     *
     * <p>数的位置是「读原文那一步」：{@code fabric.mod.json} 的每个依赖段条目算一个点；
     * {@code mods.toml} 的每个 {@code [[dependencies.<modid>]]} 块算一个点。**不从产出侧累加**：
     * 从产出侧加起来的分母与分子必然相等，那条对账等于没做。
     */
    public int declaredPoints() {
        return declaredPoints;
    }

    /** 按声明方（{@code [[dependencies.<modid>]]} 的表头）分的点数；表头判不出来的块记在 {@link #UNOWNED}。 */
    public Map<String, Integer> declaredPointsByOwner() {
        return declaredPointsByOwner;
    }

    /** 只有在没有任何未映射声明时才算完整转换；不完整即不可加载（CLS-006）。 */
    public boolean complete() {
        return unmapped.isEmpty();
    }

    /** 可直接并入 {@code UmIr.Mod.dependencies} 的列表（已按 UMIR 排序键排好）。 */
    public List<UmIr.Dependency> dependencies() {
        return mapped.stream().map(DependencyDeclaration::toIrDependency).toList();
    }

    /** 可直接并入 {@code UmIr.Mod.unmappedDeclarations} 的列表；非空即拒绝加载。 */
    public List<UmIr.UnmappedDeclaration> unmappedDeclarations() {
        return unmapped.stream().map(Unmapped::toIrUnmapped).toList();
    }

    /**
     * 完整转换时返回空；存在未映射声明时返回一条拒绝记录（引用真实条款 CLS-006）。
     *
     * <p>定责顺序：只要存在一处平台格式违规（MOD_DEFECT），就按单制品缺陷定责，并把该制品内部
     * 全部格式违规定位一并列出；否则才归为加载器能力缺口（LOADER_DEFECT）。
     *
     * @param subject 被拒绝的制品标识（jar 文件名）
     */
    public Optional<LoadRefusal> refusal(String subject) {
        return unmapped.isEmpty() ? Optional.empty() : Optional.of(refuseUnmapped(subject));
    }

    private LoadRefusal refuseUnmapped(String subject) {
        requireText(subject, "refusal.subject");
        Unmapped first = unmapped.get(0);
        String detail = "依赖声明无法完整转换：" + unmapped.size() + " 条未映射，首条 " + first.declaration() + " @ "
                + first.pointer() + "，" + first.reason() + "（按 CLS-006 拒绝加载，不部分加载）";
        List<Unmapped> formatViolations =
                unmapped.stream().filter(item -> item.kind() == FailureKind.MOD_DEFECT).toList();
        if (formatViolations.isEmpty()) {
            return Refusals.capabilityGap(
                    component,
                    "依赖声明的每一种合法语义都必须有 UMIR v1 表达，否则拒绝而不是丢弃",
                    CLAUSE,
                    CODE_UNMAPPED,
                    subject,
                    detail);
        }
        List<String> locations = formatViolations.stream().map(Unmapped::pointer).toList();
        return Refusals.refuse(new FailureClassifier.Draft(
                CODE_METADATA_INVALID,
                subject,
                CLAUSE,
                detail,
                new Attribution.SingleModArtifact(subject, platformSpec, locations)));
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("依赖映射结果字段不得为空: " + field);
        }
    }
}
