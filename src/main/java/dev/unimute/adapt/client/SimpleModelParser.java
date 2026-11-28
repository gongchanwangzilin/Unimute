package dev.unimute.adapt.client;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * Fabric 客户端简单模型声明的规范化入口：把 {@code assets/<namespace>/models/<path>.json} 的
 * 简单模型解析成 {@link ModelDeclaration}，不满足简单模型前提的形态一律产出
 * {@link UnmappedClientDeclaration}。
 *
 * <p>「简单」是刻意的窄口径：只允许顶层字段 {@code parent}（必填字符串）与 {@code textures}
 * （字符串 → 纹理引用）。{@code elements}、{@code display}、{@code overrides}、{@code ambientocclusion}
 * 等字段需要几何、状态机或布尔语义，v1 宿主无法从规范化描述里执行，因此走
 * {@link ClientRule#MODEL} 未映射，而不是悄悄丢掉字段后给出一个不忠实的模型。
 *
 * <p>规范化规则：
 * <ul>
 *   <li>模型标识符取自资产路径：{@code assets/example/models/item/ruby.json} → {@code example:item/ruby}；
 *   <li>{@code parent} 省略命名空间时补 {@code minecraft:}，例如 {@code block/cube_all} →
 *       {@code minecraft:block/cube_all}；
 *   <li>纹理值同上；{@code #ref} 形式是纹理槽位引用，原样保留并校验小写；
 *   <li>纹理映射按键排序，描述逐字节确定。
 * </ul>
 *
 * <p>JSON 解析失败不抛异常、不静默跳过：返回一条 {@link ClientRule#SOURCE_UNPARSABLE} 未映射。
 */
public final class SimpleModelParser {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Pattern IDENTIFIER = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");
    private static final Pattern TEXTURE_REFERENCE = Pattern.compile("#[a-z0-9_./-]+");
    private static final Set<String> ALLOWED_FIELDS = Set.of("parent", "textures");
    private static final int MAX_SHAPE_LENGTH = 160;

    private SimpleModelParser() {}

    /**
     * 解析一个简单模型声明。
     *
     * @param sourceRef 来源引用，通常就是资产路径本身
     * @param assetPath 制品内资产路径，必须形如 {@code assets/<namespace>/models/<path>.json}
     * @param json 模型 JSON 文本
     */
    public static ClientScanResult<ModelDeclaration> scan(String sourceRef, String assetPath, String json) {
        Objects.requireNonNull(sourceRef, "sourceRef");
        Objects.requireNonNull(assetPath, "assetPath");
        Objects.requireNonNull(json, "json");
        if (sourceRef.isBlank()) {
            throw new IllegalArgumentException("sourceRef 不能为空白");
        }
        if (assetPath.isBlank()) {
            throw new IllegalArgumentException("assetPath 不能为空白");
        }
        String identifier = identifierFor(assetPath);
        if (identifier.isEmpty()) {
            return refuseModel(
                    sourceRef, "identifier", assetPath, "模型资产路径必须形如 assets/<namespace>/models/<path>.json");
        }
        JsonNode root;
        try {
            root = MAPPER.readTree(json);
        } catch (JsonProcessingException e) {
            return refuseUnparsable(sourceRef, "模型 JSON 无法解析: " + e.getOriginalMessage());
        }
        if (root == null || !root.isObject()) {
            return refuseUnparsable(sourceRef, "模型声明必须是 JSON 对象");
        }
        Set<String> unknownFields = new TreeSet<>();
        for (Map.Entry<String, JsonNode> field : root.properties()) {
            if (!ALLOWED_FIELDS.contains(field.getKey())) {
                unknownFields.add(field.getKey());
            }
        }
        if (!unknownFields.isEmpty()) {
            return refuseModel(
                    sourceRef,
                    "model",
                    shape(root),
                    "简单模型只允许 parent 与 textures，出现字段 " + unknownFields);
        }
        JsonNode parentNode = root.path("parent");
        if (!parentNode.isTextual()) {
            return refuseModel(sourceRef, "parent", shape(parentNode), "简单模型必须声明字符串 parent");
        }
        Normalized parent = normalizeIdentifier(parentNode.asText());
        if (!parent.accepted()) {
            return refuseModel(sourceRef, "parent", parentNode.asText(), parent.rejection());
        }
        Map<String, String> textures = new TreeMap<>();
        JsonNode texturesNode = root.path("textures");
        if (!texturesNode.isMissingNode() && !texturesNode.isNull()) {
            if (!texturesNode.isObject()) {
                return refuseModel(sourceRef, "textures", shape(texturesNode), "textures 必须是对象");
            }
            for (Map.Entry<String, JsonNode> texture : texturesNode.properties()) {
                if (!texture.getValue().isTextual()) {
                    return refuseModel(
                            sourceRef,
                            "textures",
                            shape(texture.getValue()),
                            "纹理 " + texture.getKey() + " 必须是字符串引用");
                }
                String raw = texture.getValue().asText();
                Normalized normalized =
                        raw.startsWith("#") ? normalizeTextureReference(raw) : normalizeIdentifier(raw);
                if (!normalized.accepted()) {
                    return refuseModel(sourceRef, "textures", raw, normalized.rejection());
                }
                textures.put(texture.getKey(), normalized.value());
            }
        }
        return new ClientScanResult<>(
                List.of(new ModelDeclaration(identifier, parent.value(), textures, sourceRef)), List.of());
    }

    /** 资产路径 → {@code namespace:path}；不符合 {@code assets/<ns>/models/**.json} 时返回空串。 */
    private static String identifierFor(String assetPath) {
        String[] parts = assetPath.replace('\\', '/').split("/");
        if (parts.length < 5 || !parts[0].equals("assets") || !parts[2].equals("models")) {
            return "";
        }
        String path = String.join("/", Arrays.copyOfRange(parts, 3, parts.length));
        if (!path.endsWith(".json")) {
            return "";
        }
        String modelPath = path.substring(0, path.length() - ".json".length());
        String identifier = parts[1] + ":" + modelPath;
        if (modelPath.isEmpty() || !IDENTIFIER.matcher(identifier).matches()) {
            return "";
        }
        return identifier;
    }

    /** 省略命名空间时补 {@code minecraft:}，再按小写 namespace:path 校验。 */
    private static Normalized normalizeIdentifier(String raw) {
        String value = raw.indexOf(':') < 0 ? "minecraft:" + raw : raw;
        if (!IDENTIFIER.matcher(value).matches()) {
            return Normalized.rejected(
                    "标识符必须是小写 namespace:path（namespace 允许 [a-z0-9_.-]，path 允许 [a-z0-9_./-]），实际为 \""
                            + value + "\"");
        }
        return Normalized.accepted(value);
    }

    /** {@code #ref} 纹理槽位引用：原样保留，只校验小写与字符集。 */
    private static Normalized normalizeTextureReference(String raw) {
        if (!TEXTURE_REFERENCE.matcher(raw).matches()) {
            return Normalized.rejected("纹理引用必须是小写 #name（允许 [a-z0-9_./-]），实际为 \"" + raw + "\"");
        }
        return Normalized.accepted(raw);
    }

    private static ClientScanResult<ModelDeclaration> refuseModel(
            String sourceRef, String field, String shape, String reason) {
        return new ClientScanResult<>(
                List.of(),
                List.of(new UnmappedClientDeclaration(ClientRule.MODEL, field, shape, reason, sourceRef)));
    }

    private static ClientScanResult<ModelDeclaration> refuseUnparsable(String sourceRef, String reason) {
        return new ClientScanResult<>(
                List.of(),
                List.of(new UnmappedClientDeclaration(
                        ClientRule.SOURCE_UNPARSABLE,
                        ClientRule.SOURCE_UNPARSABLE.field(),
                        "<model>",
                        reason,
                        sourceRef)));
    }

    private static String shape(JsonNode node) {
        String compact = node.toString().replaceAll("\\s+", " ").trim();
        if (compact.isEmpty()) {
            return "<missing>";
        }
        return compact.length() > MAX_SHAPE_LENGTH ? compact.substring(0, MAX_SHAPE_LENGTH) + "…" : compact;
    }

    private record Normalized(String value, String rejection) {
        static Normalized accepted(String value) {
            return new Normalized(value, "");
        }

        static Normalized rejected(String reason) {
            return new Normalized("", reason);
        }

        boolean accepted() {
            return rejection.isEmpty();
        }
    }
}
