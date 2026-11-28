package dev.unimute.schema;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 仓库内 JSON Schema（2020-12 子集）的解释器。
 *
 * <p>为什么不用通用实现：这里的 schema 是契约的一部分，必须能被**确定性**地执行，
 * 且不能引入与模型层冲突的依赖。支持的关键字就是下列这些，超出范围的 schema 关键字不会被静默忽略——
 * {@link #SUPPORTED_KEYWORDS} 之外出现的校验类关键字会让解释器抛错，避免“schema 写了但没生效”。
 */
public final class JsonSchemaLite {

    private static final List<String> ANNOTATION_KEYWORDS =
            List.of("$schema", "$id", "title", "description", "$comment", "default", "examples");
    private static final List<String> STRUCTURAL_KEYWORDS =
            List.of("$defs", "properties", "items", "allOf", "if", "then");
    private static final List<String> VALIDATION_KEYWORDS = List.of(
            "$ref", "type", "const", "enum", "pattern", "minLength", "maxLength", "minimum", "maximum", "required",
            "additionalProperties", "minItems", "maxItems", "uniqueItems");
    private static final List<String> SUPPORTED_KEYWORDS = concat();

    private JsonSchemaLite() {}

    public static List<String> validate(JsonNode schema, JsonNode instance) {
        List<String> problems = new ArrayList<>();
        check(schema, instance, "", schema, problems);
        return List.copyOf(problems);
    }

    public static List<String> validate(Path schemaFile, JsonNode instance) throws IOException {
        return validate(readJson(schemaFile), instance);
    }

    public static JsonNode readJson(Path file) throws IOException {
        return new ObjectMapper().readTree(Files.readString(file));
    }

    /** 解释器不认识的关键字：出现即抛错，保证 schema 不会“看起来检查了其实没有”。 */
    public static void requireSupportedKeywords(JsonNode schema) {
        schema.properties().forEach(entry -> {
            String keyword = entry.getKey();
            if (!SUPPORTED_KEYWORDS.contains(keyword)) {
                throw new IllegalStateException("schema 使用了本解释器不支持的校验关键字: " + keyword);
            }
        });
    }

    private static void check(
            JsonNode schema, JsonNode instance, String pointer, JsonNode root, List<String> problems) {
        requireSupportedKeywords(schema);
        if (schema.has("$ref")) {
            check(resolve(root, schema.get("$ref").asText()), instance, pointer, root, problems);
        }
        if (schema.has("const") && !schema.get("const").equals(instance)) {
            problems.add(at(pointer) + " 必须等于常量 " + schema.get("const"));
        }
        if (schema.has("enum") && !matchesAnyConstant(schema.get("enum"), instance)) {
            problems.add(at(pointer) + " 必须是 " + schema.get("enum") + " 之一，实际 " + instance);
        }
        if (schema.has("type") && !matchesType(schema.get("type"), instance)) {
            problems.add(at(pointer) + " 类型应为 " + schema.get("type") + "，实际 " + instance.getNodeType());
            return;
        }
        if (instance.isTextual()) {
            checkText(schema, instance.asText(), pointer, problems);
        }
        if (instance.isNumber()) {
            checkNumber(schema, instance, pointer, problems);
        }
        if (instance.isObject()) {
            checkObject(schema, instance, pointer, root, problems);
        }
        if (instance.isArray()) {
            checkArray(schema, instance, pointer, root, problems);
        }
        if (schema.has("allOf")) {
            for (JsonNode subSchema : schema.get("allOf")) {
                check(subSchema, instance, pointer, root, problems);
            }
        }
        if (schema.has("if") && schema.has("then")) {
            List<String> condition = new ArrayList<>();
            check(schema.get("if"), instance, pointer, root, condition);
            if (condition.isEmpty()) {
                check(schema.get("then"), instance, pointer, root, problems);
            }
        }
    }

    private static void checkText(JsonNode schema, String value, String pointer, List<String> problems) {
        if (schema.has("minLength") && value.length() < schema.get("minLength").asInt()) {
            problems.add(at(pointer) + " 长度不得小于 " + schema.get("minLength").asInt() + "（实际 " + value.length() + "）");
        }
        if (schema.has("maxLength") && value.length() > schema.get("maxLength").asInt()) {
            problems.add(at(pointer) + " 长度不得大于 " + schema.get("maxLength").asInt() + "（实际 " + value.length() + "）");
        }
        if (schema.has("pattern") && !value.matches(schema.get("pattern").asText())) {
            problems.add(at(pointer) + " 不匹配模式 " + schema.get("pattern").asText() + "（实际 \"" + value + "\")");
        }
    }

    private static void checkNumber(JsonNode schema, JsonNode instance, String pointer, List<String> problems) {
        if (schema.has("minimum") && instance.asDouble() < schema.get("minimum").asDouble()) {
            problems.add(at(pointer) + " 不得小于 " + schema.get("minimum").asDouble() + "（实际 " + instance + "）");
        }
        if (schema.has("maximum") && instance.asDouble() > schema.get("maximum").asDouble()) {
            problems.add(at(pointer) + " 不得大于 " + schema.get("maximum").asDouble() + "（实际 " + instance + "）");
        }
    }

    private static void checkObject(
            JsonNode schema, JsonNode instance, String pointer, JsonNode root, List<String> problems) {
        if (schema.has("required")) {
            for (JsonNode required : schema.get("required")) {
                if (!instance.has(required.asText())) {
                    problems.add(at(pointer) + " 缺少必填字段 " + required.asText());
                }
            }
        }
        JsonNode properties = schema.get("properties");
        if (properties != null) {
            properties.properties().forEach(entry -> {
                JsonNode value = instance.get(entry.getKey());
                if (value != null) {
                    check(entry.getValue(), value, pointer + "/" + entry.getKey(), root, problems);
                }
            });
        }
        JsonNode additional = schema.get("additionalProperties");
        if (additional != null && additional.isBoolean() && !additional.asBoolean()) {
            instance.properties().forEach(entry -> {
                if (properties == null || !properties.has(entry.getKey())) {
                    problems.add(at(pointer) + " 不允许出现未声明字段 " + entry.getKey());
                }
            });
        }
    }

    private static void checkArray(
            JsonNode schema, JsonNode instance, String pointer, JsonNode root, List<String> problems) {
        if (schema.has("minItems") && instance.size() < schema.get("minItems").asInt()) {
            problems.add(at(pointer) + " 元素数不得少于 " + schema.get("minItems").asInt() + "（实际 " + instance.size() + "）");
        }
        if (schema.has("maxItems") && instance.size() > schema.get("maxItems").asInt()) {
            problems.add(at(pointer) + " 元素数不得多于 " + schema.get("maxItems").asInt() + "（实际 " + instance.size() + "）");
        }
        if (schema.has("uniqueItems") && schema.get("uniqueItems").asBoolean()) {
            for (int i = 0; i < instance.size(); i++) {
                for (int j = i + 1; j < instance.size(); j++) {
                    if (instance.get(i).equals(instance.get(j))) {
                        problems.add(at(pointer) + " 存在重复元素（下标 " + i + " 与 " + j + "）");
                    }
                }
            }
        }
        JsonNode items = schema.get("items");
        if (items != null) {
            for (int index = 0; index < instance.size(); index++) {
                check(items, instance.get(index), pointer + "/" + index, root, problems);
            }
        }
    }

    private static JsonNode resolve(JsonNode root, String reference) {
        if (!reference.startsWith("#/")) {
            throw new IllegalStateException("只支持本地 $ref（以 #/ 开头），实际: " + reference);
        }
        JsonNode current = root;
        for (String token : reference.substring(2).split("/")) {
            current = current.get(token);
            if (current == null) {
                throw new IllegalStateException("$ref 无法解析: " + reference);
            }
        }
        return current;
    }

    private static boolean matchesAnyConstant(JsonNode allowed, JsonNode instance) {
        for (JsonNode candidate : allowed) {
            if (candidate.equals(instance)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesType(JsonNode types, JsonNode instance) {
        for (JsonNode type : types.isArray() ? types : List.of(types)) {
            String name = type.asText();
            boolean matched = switch (name) {
                case "object" -> instance.isObject();
                case "array" -> instance.isArray();
                case "string" -> instance.isTextual();
                case "integer" -> instance.isIntegralNumber();
                case "number" -> instance.isNumber();
                case "boolean" -> instance.isBoolean();
                case "null" -> instance.isNull();
                default -> throw new IllegalStateException("不支持的 type: " + name);
            };
            if (matched) {
                return true;
            }
        }
        return false;
    }

    private static String at(String pointer) {
        return pointer.isEmpty() ? "/" : pointer;
    }

    private static List<String> concat() {
        List<String> all = new ArrayList<>(ANNOTATION_KEYWORDS);
        all.addAll(STRUCTURAL_KEYWORDS);
        all.addAll(VALIDATION_KEYWORDS);
        return List.copyOf(all);
    }

    static List<String> supportedKeywords() {
        return SUPPORTED_KEYWORDS;
    }
}
