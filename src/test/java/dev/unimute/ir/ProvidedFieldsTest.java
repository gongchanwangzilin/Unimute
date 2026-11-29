package dev.unimute.ir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.unimute.contract.ClauseRegistry;
import dev.unimute.ir.UmIr.Origin;
import dev.unimute.ir.UmIr.Provided;
import dev.unimute.schema.JsonSchemaLite;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * 别名供货声明（{@code identity.provides}）：排序固定、空时是空数组、JSON 形状与 schema 一致。
 *
 * <p>三条都是「生效字段」的硬要求：排序乱了输出就随输入顺序变（确定性规矩）；
 * 没写时省略字段等于「没写」与「写了空的」两个含义混在一起；形状写成字符串数组，
 * 装配层读 {@code modId} 时就会拿到一个字符串而不知道它的来源。
 */
class ProvidedFieldsTest {

    private static final Path REPOSITORY_ROOT = ClauseRegistry.resolveRepositoryRoot();
    private static final Path SCHEMA = REPOSITORY_ROOT.resolve("schema/umir-v1.schema.json");
    private static final Origin ORIGIN = new Origin("FABRIC", "fabric.mod.json", "/provides/0");

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void providesAreSortedByModIdAndSerializeAsObjects() {
        UmIr.Identity identity = new UmIr.Identity(
                "examplemod",
                "1.0.0",
                "Example",
                List.of("Ada"),
                List.of(new Provided("zeta", ORIGIN), new Provided("fabric", ORIGIN)),
                List.of(),
                List.of());

        assertEquals(
                List.of("fabric", "zeta"),
                identity.provides().stream().map(Provided::modId).toList(),
                "provides 必须按 modId 字典序固定排序，输出不许随输入顺序变");

        JsonNode json = mapper.valueToTree(identity);
        assertTrue(json.get("provides").isArray(), "provides 必须是数组");
        assertTrue(json.get("provides").get(0).isObject(), "每条必须是对象，不是字符串");
        assertEquals("fabric", json.get("provides").get(0).get("modId").asText());
        assertEquals(
                "FABRIC",
                json.get("provides").get(0).get("origin").get("loader").asText(),
                "origin.loader 与 schema 的枚举同形（FABRIC/FORGE/NEOFORGE），不是小写别名");
    }

    @Test
    void identityWithoutProvidesCarriesEmptyArrayNotMissingField() throws IOException {
        UmIr.Identity identity = new UmIr.Identity("examplemod", "1.0.0", "Example");

        assertTrue(identity.provides().isEmpty(), "没写 provides 就是没有声明");

        JsonNode json = mapper.valueToTree(identity);
        assertTrue(
                json.get("provides").isArray() && json.get("provides").isEmpty(),
                "没写 provides 也要输出空数组：省略字段等于把「没写」和「写了空的」混成一个含义");
    }

    @Test
    void identityJsonShapeMatchesSchemaPropertiesExactly() throws IOException {
        JsonNode schema = JsonSchemaLite.readJson(SCHEMA);
        JsonNode identitySchema = schema.get("$defs").get("identity");
        Set<String> expected = new TreeSet<>();
        identitySchema.get("properties").fieldNames().forEachRemaining(expected::add);

        Set<String> actual = new TreeSet<>();
        mapper.valueToTree(new UmIr.Identity("examplemod", "1.0.0", "Example"))
                .fieldNames()
                .forEachRemaining(actual::add);

        assertEquals(expected, actual, "identity 的 JSON 字段集必须与 schema 完全一致（多一个少一个都算错）");
        assertTrue(expected.contains("provides"), "provides 必须在 schema 的 identity 属性里");
        assertEquals(
                "modId",
                identitySchema.get("properties").get("provides").get("items").get("required").get(0).asText(),
                "每条 provides 的必填键是 modId");
    }

    @Test
    void blankProvidedModIdIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new Provided("  ", ORIGIN));
    }
}
