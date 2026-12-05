package dev.unimute.schema;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.unimute.contract.ClauseRegistry;
import dev.unimute.failure.LedgerCodes;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 「v1 文档必须继续被读」这条保证的执行器，兼 {@code umirVersion} 分派的正反两面。
 *
 * <p>三个方向各一条，少一条这个入口就等于没判：
 *
 * <ol>
 *   <li>仓里现成的 v1 样例喂进来，必须**走 v1 schema 并通过**——向后兼容不是文档里的一句话；</li>
 *   <li>不认识的版本必须**带码拒绝**，且不许退到「最像的那份 schema」去碰运气；</li>
 *   <li>v2 文档要落到 v2 schema 上，且原生件的 {@code order} 由 {@code if/then} 真的强制住。</li>
 * </ol>
 *
 * <p>另有两条边界：文档取不到版本（字段缺失/不是字符串）与「版本不认识」必须报不同的东西——
 * 前者是坏输入，后者是我们的能力边界，混在一起报表里就分不清债与 bug。
 */
class UmIrSchemaDispatchTest {

    private static final Path REPOSITORY_ROOT = ClauseRegistry.resolveRepositoryRoot();
    private static final Path V1_SAMPLE = REPOSITORY_ROOT.resolve("src/test/resources/umir/v1-minimal.json");

    private final ObjectMapper mapper = new ObjectMapper();

    private JsonNode v2NativeDocument(String orderField) throws Exception {
        String order = orderField.isEmpty() ? "" : ",\n          \"order\": 10";
        String json = """
                {
                  "umirVersion": "2.0.0",
                  "sourceLoader": "UNIMUTE",
                  "side": "BOTH",
                  "artifact": {"fileName": "native.dat",
                               "sha256": "2222222222222222222222222222222222222222222222222222222222222222",
                               "sizeBytes": 1024},
                  "mod": {"id": "nativesample", "version": "1.0.0"},
                  "entrypoints": [
                    {
                      "slot": "INIT",
                      "className": "dev.unimute.native.SampleInit",
                      "methodName": "onInitialize",
                      "descriptor": "()V",
                      "classEntry": "dev/unimute/native/SampleInit.class",
                      "origin": {"loader": "UNIMUTE", "path": "unimute.mod.json", "pointer": "/entrypoints/0"}%s
                    }
                  ],
                  "mixins": [],
                  "dependencies": [],
                  "unmappedDeclarations": []
                }
                """
                .formatted(order);
        return mapper.readTree(json);
    }

    /** 反向锁：仓里现成的 v1 样例必须仍被读，且真的走 v1 那份 schema。 */
    @Test
    void theExistingV1SampleStillValidatesThroughTheV1Schema() throws Exception {
        JsonNode document = JsonSchemaLite.readJson(V1_SAMPLE);

        assertEquals(UmIrSchemas.V1, UmIrSchemas.versionOf(document), "样例声明的是 v1");
        Path schema = UmIrSchemas.schemaFile(REPOSITORY_ROOT, UmIrSchemas.versionOf(document));
        assertTrue(schema.endsWith("schema/umir-v1.schema.json"), () -> "v1 文档必须落到 v1 schema 上: " + schema);

        List<String> problems = UmIrSchemas.validate(REPOSITORY_ROOT, document);
        assertTrue(problems.isEmpty(), () -> "v1 样例必须继续通过 v1 schema（向后兼容是保证，不是文档）: " + problems);
    }

    /** 不认识的版本带码拒绝，且不许落到任何一份 schema 上去「试一下」。 */
    @Test
    void anUnknownVersionIsRefusedWithItsOwnCode() throws Exception {
        JsonNode document = mapper.readTree("{\"umirVersion\": \"2.5.0\", \"sourceLoader\": \"UNIMUTE\"}");

        UmIrSchemas.UnsupportedUmIrVersion refusal = assertThrows(
                UmIrSchemas.UnsupportedUmIrVersion.class,
                () -> UmIrSchemas.validate(REPOSITORY_ROOT, document),
                "集合外的版本必须拒绝，不许降级到最像的那份 schema");

        assertEquals(LedgerCodes.UMIR_VERSION_UNSUPPORTED, refusal.code(), "拒绝必须带登记过的码，报表按码聚合");
        assertEquals("2.5.0", refusal.version());
        assertTrue(refusal.getMessage().contains("2.5.0"), () -> "消息要点名那个版本: " + refusal.getMessage());
        assertTrue(
                refusal.getMessage().contains(UmIrSchemas.V1) && refusal.getMessage().contains(UmIrSchemas.V2),
                () -> "消息要写出我们认识哪些版本: " + refusal.getMessage());
    }

    /** 取不到版本是坏输入，不是「版本不认识」——两件事必须报不同的东西。 */
    @Test
    void aDocumentWithoutAVersionIsABadInputNotAnUnsupportedVersion() throws Exception {
        JsonNode document = mapper.readTree("{\"sourceLoader\": \"FABRIC\"}");

        IllegalArgumentException bad = assertThrows(
                IllegalArgumentException.class,
                () -> UmIrSchemas.validate(REPOSITORY_ROOT, document));
        assertFalse(
                bad instanceof UmIrSchemas.UnsupportedUmIrVersion,
                "缺 umirVersion 不是「版本不认识」，不许混成同一个结局");
    }

    /** v2 文档落到 v2 schema 上；原生件的 order 必须真的被强制住。 */
    @Test
    void aV2NativeDocumentGoesToTheV2SchemaAndStillNeedsAnOrder() throws Exception {
        JsonNode withOrder = v2NativeDocument("x");
        assertTrue(
                UmIrSchemas.validate(REPOSITORY_ROOT, withOrder).isEmpty(),
                () -> "带 order 的原生件必须通过: " + UmIrSchemas.validate(REPOSITORY_ROOT, withOrder));

        JsonNode withoutOrder = v2NativeDocument("");
        List<String> problems = UmIrSchemas.validate(REPOSITORY_ROOT, withoutOrder);
        assertFalse(problems.isEmpty(), "原生件缺 order 时必须被拒——确定性在原生这条路上靠它才有落点");
        assertTrue(
                problems.stream().anyMatch(problem -> problem.contains("/entrypoints/0")),
                () -> "拒绝必须指向入口点，而不是别处: " + problems);
    }
}
