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
import java.util.Optional;

/**
 * 一次依赖声明映射的结果：{@code mapped} 与 {@code unmapped} 两部分，二者互斥地决定结论——
 * {@code unmapped} 非空即整体拒绝加载（CLS-006），绝不部分加载、绝不丢弃已识别的声明。
 *
 * <p>两类未映射声明按归因分开记录，拒绝时按证据形态定责：
 * <ul>
 *   <li>{@link FailureKind#MOD_DEFECT}：块结构本身违反平台格式（缺 modId、type 非法、版本范围非字符串），
 *       缺陷位置在该制品内部；</li>
 *   <li>{@link FailureKind#LOADER_DEFECT}：格式合法但语义超出 UMIR v1 能力（例如 {@code side}、{@code ordering}
 *       这类 v1 没有等价表达的行为字段）。</li>
 * </ul>
 */
public final class DependencyMappingResult {

    /** MOD_DEFECT 分支的失败码：依赖声明违反平台元数据格式。 */
    public static final String CODE_METADATA_INVALID = "DEPENDENCY_METADATA_INVALID";

    /** LOADER_DEFECT 分支的失败码：存在 v1 无法转换的声明（与第一轮同口径）。 */
    public static final String CODE_UNMAPPED = "UNMAPPED_DECLARATIONS";

    public static final String CLAUSE = "CLS-006";

    private static final Comparator<Unmapped> UNMAPPED_ORDER =
            Comparator.comparing(Unmapped::declaration).thenComparing(Unmapped::pointer);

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

    private final String component;
    private final String platformSpec;
    private final List<DependencyDeclaration> mapped;
    private final List<Unmapped> unmapped;

    /**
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
        requireText(component, "result.component");
        requireText(platformSpec, "result.platformSpec");
        List<DependencyDeclaration> sortedMapped = new ArrayList<>(List.copyOf(mapped));
        sortedMapped.sort(DependencyDeclaration.ORDER);
        List<Unmapped> sortedUnmapped = new ArrayList<>(List.copyOf(unmapped));
        sortedUnmapped.sort(UNMAPPED_ORDER);
        this.component = component;
        this.platformSpec = platformSpec;
        this.mapped = List.copyOf(sortedMapped);
        this.unmapped = List.copyOf(sortedUnmapped);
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
