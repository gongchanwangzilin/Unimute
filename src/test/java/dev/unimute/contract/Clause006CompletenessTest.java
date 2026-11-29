package dev.unimute.contract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.unimute.failure.LoadReport;
import dev.unimute.schema.JsonSchemaLite;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * CLS-006「转换要么完整要么拒绝」的执行器。
 *
 * <p>条款原文只管一件事：{@code unmappedDeclarations} 非空时不许加载，也不许部分加载。
 * 这条用例在两个层面各钉一次，任何一层松掉都不算执行：
 *
 * <ol>
 *   <li><b>规范层</b>：schema 拒绝带未映射声明的中间表示，并接受「未映射为空、但带着
 *       {@code carriedDeclarations}」的那一种——两者判据方向相反，混掉就等于允许部分加载；</li>
 *   <li><b>结论层</b>：一件制品只要有一步没生效，{@code deriveVerdict} 就不许给出完全生效。</li>
 * </ol>
 *
 * <p>这条替代的是 {@code ConverterContractTest#refusesWhenAnyDeclarationIsUnmapped}——那个方法已不存在，
 * 条款原本悬空。**不把引用指向语义不同的现成用例**：那样条款会被一条与它无关的绿遮住。
 */
class Clause006CompletenessTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private JsonNode document(String unmapped, String carried) throws Exception {
        String carriedField = carried.isEmpty() ? "" : ",\n  \"carriedDeclarations\": " + carried;
        String json = """
                {
                  "umirVersion": "1.0.0",
                  "sourceLoader": "FABRIC",
                  "side": "BOTH",
                  "artifact": {"fileName": "probe.jar",
                               "sha256": "0000000000000000000000000000000000000000000000000000000000000000",
                               "sizeBytes": 1},
                  "mod": {"id": "probe", "version": "1.0.0"},
                  "entrypoints": [],
                  "mixins": [],
                  "dependencies": [],
                  "unmappedDeclarations": %s%s
                }
                """
                .formatted(unmapped, carriedField);
        return mapper.readTree(json);
    }

    private static final String ONE_DECLARATION = """
            [{"declaration": "@At(constant=...)",
              "pointer": "/mixins/0/injectors/0/at/0",
              "reason": "注入点种类 CONSTANT 不在 v1 词表里"}]""";

    /** 规范层：带未映射声明的中间表示不许被判成可加载。 */
    @Test
    void schemaRefusesAnIrThatStillCarriesAnUnmappedDeclaration() throws Exception {
        List<String> problems = JsonSchemaLite.validate(
                ClauseRegistry.resolveRepositoryRoot().resolve("schema/umir-v1.schema.json"),
                document(ONE_DECLARATION, ""));

        assertFalse(
                problems.isEmpty(),
                "CLS-006：unmappedDeclarations 非空时中间表示必须不符合 schema（不许部分加载），实际通过了");
        assertTrue(
                problems.stream().anyMatch(problem -> problem.contains("/unmappedDeclarations")),
                () -> "拒绝必须指向 unmappedDeclarations，而不是别的地方: " + problems);
    }

    /** 规范层：判据方向相反的那一种必须能通过——带着它加载，但判决词另有出处。 */
    @Test
    void schemaAcceptsAnIrThatOnlyCarriesKnownUncarriedDeclarations() throws Exception {
        List<String> problems = JsonSchemaLite.validate(
                ClauseRegistry.resolveRepositoryRoot().resolve("schema/umir-v1.schema.json"),
                document("[]", ONE_DECLARATION));

        assertTrue(problems.isEmpty(), () -> "carriedDeclarations 不是「不许加载」的信号，schema 不该拒: " + problems);
    }

    /** 结论层：只要有一条没生效，结论就不许是完全生效。 */
    @Test
    void aStepThatDidNotTakeEffectNeverDerivesAFullyEffectiveVerdict() {
        LoadReport.Detail notApplied = new LoadReport.Detail(
                LoadReport.Kind.INJECTION, "probe", LoadReport.StepStatus.REFUSED, "MIXIN_SLICE_UNSUPPORTED",
                "注入点两端都没写，拒绝而不是少做");
        assertEquals(
                LoadReport.Verdict.REFUSED,
                LoadReport.Artifact.deriveVerdict(List.of(notApplied)),
                "有明细且没有一步生效 → 只许判拒绝（CLS-006：不许把部分加载说成加载了）");

        assertEquals(
                LoadReport.Verdict.UNKNOWN,
                LoadReport.Artifact.deriveVerdict(List.of()),
                "零条明细不是「全部生效」，是「判定不了」——零记录永远不算生效");
    }
}
