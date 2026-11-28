package dev.unimute.spec;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import dev.unimute.contract.ClauseRegistry;
import dev.unimute.schema.JsonSchemaLite;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * 规范文档与 schema 的双向一致性：少写一个字段、多写一个字段、把必填写成可选，都会在这里失败。
 * 这样“字段定义、类型、必填/可选标注”就不会只停留在文档里。
 */
class IrSpecDocTest {

    private static final Path REPOSITORY_ROOT = ClauseRegistry.resolveRepositoryRoot();
    private static final Path SCHEMA = REPOSITORY_ROOT.resolve("schema/umir-v1.schema.json");
    private static final Path SPEC_DOC = REPOSITORY_ROOT.resolve("docs/ir-spec-v1.md");
    private static final Pattern FIELD_ROW =
            Pattern.compile("^\\|\\s*`(/[^`]+)`\\s*\\|[^|]*\\|\\s*(必填|可选)\\s*\\|.*$");

    @Test
    void fieldTableMatchesSchemaBothWays() throws IOException {
        Map<String, String> documented = documentedFields();
        Map<String, String> expected = schemaFields();

        assertEquals(
                new TreeMap<>(expected),
                new TreeMap<>(documented),
                "docs/ir-spec-v1.md 的字段表与 schema 不一致（字段缺失、多余或必填标注不符）");
        assertFalse(expected.isEmpty());
    }

    @Test
    void specDeclaresCapabilityBoundaryAndRefusals() throws IOException {
        String doc = Files.readString(SPEC_DOC, StandardCharsets.UTF_8);
        for (String required : new String[] {
            "schema/umir-v1.schema.json",
            "unmappedDeclarations",
            "MIXIN_TARGET_CLASS_UNRESOLVED",
            "UNMAPPED_DECLARATIONS",
            "拒绝而不是猜",
            "无时间戳"
        }) {
            assertTrue(doc.contains(required), "规范缺少必要内容: " + required);
        }
    }

    private static Map<String, String> documentedFields() throws IOException {
        Map<String, String> documented = new LinkedHashMap<>();
        for (String line : Files.readAllLines(SPEC_DOC, StandardCharsets.UTF_8)) {
            Matcher matcher = FIELD_ROW.matcher(line);
            if (matcher.matches()) {
                documented.put(matcher.group(1), matcher.group(2));
            }
        }
        return documented;
    }

    private static Map<String, String> schemaFields() throws IOException {
        JsonNode schema = JsonSchemaLite.readJson(SCHEMA);
        Map<String, String> fields = new LinkedHashMap<>();
        addProperties(schema, "", fields);
        JsonNode definitions = schema.get("$defs");
        for (String name : namesOf(definitions)) {
            addProperties(definitions.get(name), "/" + name, fields);
        }
        return fields;
    }

    private static Set<String> namesOf(JsonNode node) {
        return new java.util.TreeSet<>(node.properties().stream().map(Map.Entry::getKey).toList());
    }

    private static void addProperties(JsonNode schema, String prefix, Map<String, String> fields) {
        JsonNode properties = schema.get("properties");
        if (properties == null) {
            return;
        }
        java.util.Set<String> required = new java.util.HashSet<>();
        for (JsonNode name : schema.path("required")) {
            required.add(name.asText());
        }
        properties.properties().forEach(entry -> {
            String path = prefix + "/" + entry.getKey();
            fields.put(path, required.contains(entry.getKey()) ? "必填" : "可选");
            if (!entry.getValue().has("$ref")) {
                addProperties(entry.getValue(), path, fields);
            }
        });
    }
}
