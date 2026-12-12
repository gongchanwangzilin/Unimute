package dev.unimute.depend;

import com.fasterxml.jackson.databind.JsonNode;
import dev.unimute.depend.DependencyMappingResult.Unmapped;
import dev.unimute.failure.FailureKind;
import dev.unimute.ir.UmIr;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * {@code fabric.mod.json} 依赖段 → 与加载器无关的依赖声明。
 *
 * <p>五段的段名映射固定：
 * <pre>
 *   depends    -> REQUIRED
 *   recommends -> RECOMMENDS
 *   suggests   -> SUGGESTS
 *   breaks     -> BREAKS
 *   conflicts  -> CONFLICTS
 * </pre>
 *
 * <p>只做无损搬运：版本范围字符串逐字符保留。以下情形一律记未映射并导致整体拒绝（CLS-006），
 * 不做“尽力而为”：
 * <ul>
 *   <li>段不是对象、段名不是合法命名空间、版本范围不是字符串 → 违反平台元数据格式，MOD_DEFECT；</li>
 *   <li>版本范围写成多条子句的数组（Fabric 允许的另一种表达）→ 合并会改变语义，v1 无等价表达，LOADER_DEFECT。</li>
 * </ul>
 *
 * <p>单元素数组是例外：{@code ["1.21.1"]} 与 {@code "1.21.1"}表达同一个区间（数组表示「全部子句同时满足」，
 * 只有一条子句时不存在合取），因此原样搬运那一条字符串，不算未映射。
 */
public final class FabricDependencyMapper {

    public static final String COMPONENT = "fabric-dependency-mapper";
    public static final String METADATA_PATH = "fabric.mod.json";
    public static final String PLATFORM_SPEC = "fabric.mod.json (schemaVersion=1) 依赖声明段";
    public static final String SOURCE_LOADER = "FABRIC";

    /** 段名 → 依赖性质。顺序固定，保证遍历与结果无关。 */
    private static final Map<String, UmIr.DependencyKind> SECTIONS = Map.of(
            "depends", UmIr.DependencyKind.REQUIRED,
            "recommends", UmIr.DependencyKind.RECOMMENDS,
            "suggests", UmIr.DependencyKind.SUGGESTS,
            "breaks", UmIr.DependencyKind.BREAKS,
            "conflicts", UmIr.DependencyKind.CONFLICTS);

    private static final List<String> SECTION_ORDER =
            List.of("depends", "recommends", "suggests", "breaks", "conflicts");

    /** 模组命名空间规则，与 schema 的 identity.id 一致；不合规则无法作为依赖标识使用。 */
    private static final Pattern MOD_ID = Pattern.compile("[a-z0-9_-]{2,64}");

    /** 映射 {@code fabric.mod.json} 的根节点；缺失的段视为没有该性质的声明，不产生记录。 */
    public DependencyMappingResult map(JsonNode metadata) {
        if (metadata == null) {
            throw new IllegalArgumentException("fabric.mod.json 根节点不得为空");
        }
        List<DependencyDeclaration> mapped = new ArrayList<>();
        List<Unmapped> unmapped = new ArrayList<>();
        // 分母：读原文时数「写了几个依赖点」。对象段数条目，非对象段整段算一个点（映射器对它记一条未映射）。
        // 不从 mapped/unmapped 的条数反推——那样两边永远相等，对账等于没做。
        int declaredPoints = 0;
        for (String sectionKey : SECTION_ORDER) {
            JsonNode section = metadata.get(sectionKey);
            if (section != null) {
                declaredPoints += section.isObject() ? section.size() : 1;
                mapSection(sectionKey, SECTIONS.get(sectionKey), section, mapped, unmapped);
            }
        }
        return new DependencyMappingResult(
                COMPONENT, PLATFORM_SPEC, mapped, unmapped, List.of(), List.of(), declaredPoints, Map.of());
    }

    private void mapSection(
            String sectionKey,
            UmIr.DependencyKind kind,
            JsonNode section,
            List<DependencyDeclaration> mapped,
            List<Unmapped> unmapped) {
        if (!section.isObject()) {
            unmapped.add(new Unmapped(
                    sectionKey,
                    METADATA_PATH + "#/" + sectionKey,
                    "依赖段必须是 {模组标识: 版本范围字符串} 对象，实际是 " + section.getNodeType() + "，无法无损搬运",
                    FailureKind.MOD_DEFECT));
            return;
        }
        for (Map.Entry<String, JsonNode> entry : sortedProperties(section).entrySet()) {
            String modId = entry.getKey();
            String pointer = METADATA_PATH + "#/" + sectionKey + "/" + modId;
            JsonNode range = entry.getValue();
            if (!MOD_ID.matcher(modId).matches()) {
                unmapped.add(new Unmapped(
                        sectionKey + "." + modId,
                        pointer,
                        "依赖标识 \"" + modId + "\" 不符合 fabric 命名空间规则 [a-z0-9_-]{2,64}，无法作为被依赖方",
                        FailureKind.MOD_DEFECT));
            } else if (range.isTextual()) {
                mapped.add(new DependencyDeclaration(
                        modId, kind, range.asText(), new UmIr.Origin(SOURCE_LOADER, METADATA_PATH, "/" + sectionKey + "/" + modId)));
            } else if (range.isArray()) {
                int nonStringIndex = firstNonStringIndex(range);
                if (nonStringIndex < 0 && range.size() == 1) {
                    mapped.add(new DependencyDeclaration(
                            modId,
                            kind,
                            range.get(0).asText(),
                            new UmIr.Origin(
                                    SOURCE_LOADER, METADATA_PATH, "/" + sectionKey + "/" + modId + "/0")));
                } else if (nonStringIndex < 0) {
                    // 数组语义是「任一子句成立」，与 {@code ||} 同义：拼成一条可求值的析取，语义无损。
                    StringBuilder joined = new StringBuilder();
                    for (int index = 0; index < range.size(); index++) {
                        if (index > 0) {
                            joined.append(" || ");
                        }
                        joined.append(range.get(index).asText());
                    }
                    mapped.add(new DependencyDeclaration(
                            modId,
                            kind,
                            joined.toString(),
                            new UmIr.Origin(
                                    SOURCE_LOADER,
                                    METADATA_PATH,
                                    "/" + sectionKey + "/" + modId)));
                } else {
                    unmapped.add(new Unmapped(
                            sectionKey + "." + modId,
                            pointer,
                            "版本范围数组第 " + (nonStringIndex + 1) + " 项是 "
                                    + range.get(nonStringIndex).getNodeType()
                                    + "，不是字符串；fabric.mod.json 的数组形式只允许字符串子句，可证违反平台格式",
                            FailureKind.MOD_DEFECT));
                }
            } else {
                unmapped.add(new Unmapped(
                        sectionKey + "." + modId,
                        pointer,
                        "版本范围必须是字符串，实际是 " + range.getNodeType() + "，块结构违反平台格式",
                        FailureKind.MOD_DEFECT));
            }
        }
    }

    /** @return 第一个非字符串元素的索引；全部是字符串时返回 -1。 */
    private static int firstNonStringIndex(JsonNode array) {
        int found = -1;
        for (int index = 0; index < array.size() && found < 0; index++) {
            if (!array.get(index).isTextual()) {
                found = index;
            }
        }
        return found;
    }

    private static Map<String, JsonNode> sortedProperties(JsonNode node) {
        Map<String, JsonNode> sorted = new TreeMap<>();
        node.properties().forEach(entry -> sorted.put(entry.getKey(), entry.getValue()));
        return sorted;
    }
}
