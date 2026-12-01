package dev.unimute.contract;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.unimute.failure.HostCodes;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CLS-031 的执行器：{@code schema/anchor-declaration.schema.json} 必须写清「哪套命名 + 描述符 + 相位证据」，
 * 三族判据码必须已在 {@link HostCodes} 登记。
 *
 * <p>断言的是**结构**，不是一次 JSON-Schema 求值——仓里没有 schema 求值器，拿正则或手写求值器去扮演它，
 * 得到的是一条「看起来在验 schema」的用例。这里逐项核对规格里的每一格确实在 schema 里出现且取值范围固定：
 * 少一格、多一个取值、把必填降成可选，都会让这条用例红。
 *
 * <p>为什么这几格值得一条契约：{@code anchor.descriptor} 与 {@code anchor.namespace} 是本仓反复出错的两格
 * （只按名字定位会命中同描述符的另一条；名字属于哪套命名说不清就会把我们的算错记成模组写错）。它们不能是
 * javadoc 里的一句话，必须是 schema 里的必填项。
 */
class AnchorDeclarationSchemaTest {

    private static final Path SCHEMA = Path.of("schema", "anchor-declaration.schema.json");

    private static JsonNode schema() throws IOException {
        assertTrue(Files.isRegularFile(SCHEMA), "锚点声明 schema 不在仓里：" + SCHEMA.toAbsolutePath());
        return new ObjectMapper().readTree(Files.readString(SCHEMA, StandardCharsets.UTF_8));
    }

    /** 顶层必填格：id / kind / anchor / phase / required / source。少任何一格，声明就无法被唯一解释。 */
    @Test
    void topLevelRequiredFieldsAreExactlyTheSpecifiedSix() throws IOException {
        JsonNode root = schema();
        assertEquals(Set.of("id", "kind", "anchor", "phase", "required", "source"), names(root.get("required")),
                "顶层必填格与规格 §2 不一致：相位、门类、锚点、必填档、来源这五样任一缺席，"
                        + "判据就只能靠字段缺省去猜，而缺省在跨版本判据里等于伪装成通过了");
        assertFalse(root.path("additionalProperties").asBoolean(true),
                "顶层必须 additionalProperties:false：多出来的字段没人读，就等于有人以为它在生效");
    }

    /** 相位词汇表只有四个：方法边界两个、相对调用两个。任何第五个都说明相位语义被重新发明了一次。 */
    @Test
    void phaseVocabularyIsExactlyTheFourBoundaryAndCallPhases() throws IOException {
        JsonNode phase = schema().path("properties").path("phase").path("enum");
        assertEquals(Set.of("AT_HEAD", "BEFORE_CALL", "AFTER_CALL", "AT_RETURN"), names(phase),
                "相位词汇表与规格 §2 不一致：AT_HEAD/AT_RETURN 是方法边界，BEFORE_CALL/AFTER_CALL 是相对某一次调用");
    }

    /** 锚点引用必须是「名字 + 描述符 + 命名套」四格齐全，缺描述符的那一族正是本仓踩过的坑。 */
    @Test
    void anchorRefCarriesNamespaceAndDescriptorAndForbidsUnknownKeys() throws IOException {
        JsonNode anchorRef = schema().path("$defs").path("anchorRef");
        assertEquals(Set.of("owner", "namespace", "method", "descriptor"), names(anchorRef.get("required")),
                "锚点引用必须四格齐全：定位成员是「名字 + 描述符」，命名套决定这两样属于哪套名字，缺一格就只能猜");
        assertEquals(Set.of("intermediary", "mojmap"), names(anchorRef.path("properties").path("namespace").path("enum")),
                "命名套只许两套：写第三套等于声明支持一种我们并不支持的映射");
        assertFalse(anchorRef.path("additionalProperties").asBoolean(true),
                "锚点引用也必须 additionalProperties:false");
    }

    /** 相位与 selector 的对应关系写在 schema 里，不写在调用方脑子里。 */
    @Test
    void selectorIsRequiredForCallPhasesAndForbiddenForBoundaryPhases() throws IOException {
        JsonNode conditional = conditionalOn(schema(), "phase");
        assertEquals(Set.of("selector"), names(source(conditional, "then").get("required")),
                "BEFORE_CALL/AFTER_CALL 必须带 selector：不带就说明「这次调用」没有被写下来，相位无从判断");
        assertTrue(source(conditional, "else").has("not"),
                "AT_HEAD/AT_RETURN 必须禁止 selector：给边界硬塞一个调用，会把边界语义变成某次调用的语义");
    }

    /** 上游定的相位必须带证据：没有证据的相位只能进报警栏，不许当判据。 */
    @Test
    void upstreamDeclaredPhaseRequiresEvidence() throws IOException {
        JsonNode conditional = conditionalOn(schema(), "source");
        assertEquals(Set.of("evidence"), names(source(conditional, "then").get("required")),
                "source=DECLARED_BY_UPSTREAM 必须带 evidence：相位语义是上游定的，我们只是转述，转述要能指回原文");
    }

    /** 注册窗口的四个字段在 schema 里是必填的一组，而不是散在代码里的几个字符串。 */
    @Test
    void registryWindowCarriesOpenCloseAndLateRegister() throws IOException {
        JsonNode window = schema().path("$defs").path("window");
        assertEquals(Set.of("openPhase", "close", "lateRegister"), names(window.get("required")),
                "注册窗口必须写清开在哪一步、关对齐到哪次原版调用、关闭后来注册怎么办");
        assertEquals(Set.of("HOST_START", "AFTER_MOD_SCAN", "AFTER_MOD_INIT"),
                names(window.path("properties").path("openPhase").path("enum")),
                "开放期三档与规格 §2.2 不一致");
        assertEquals(Set.of("REJECT", "WARN"), names(window.path("properties").path("lateRegister").path("enum")),
                "关闭后来注册只有两种处置：显式拒绝，或报警并进摘要；没有「先到者胜」这一档");
        assertTrue(conditionalOn(schema(), "kind").path("then").path("required").toString().contains("window"),
                "kind=REGISTRY_WINDOW 时必须带 window：没有窗口声明的注册表声明，等于又把关闭点留在了代码里");
    }

    /** 三族判据码必须都已登记并且带人话——没登记的码在按码聚合里会落进「其它」，一条真实结论就此消失。 */
    @Test
    void everyD7CodeIsRegisteredWithAPlayerFacingSentence() {
        List<String> codes = List.of(
                HostCodes.ANCHOR_ABSENT,
                HostCodes.ANCHOR_RESHAPED,
                HostCodes.ANCHOR_PHASE_DRIFT,
                HostCodes.ANCHOR_STABLE,
                HostCodes.REGISTRY_WINDOW_DRIFT,
                HostCodes.REGISTRY_WINDOW_LATE_REGISTER,
                HostCodes.REFLECTIVE_SYMBOL_GONE,
                HostCodes.REFLECTIVE_SYMBOL_UNRESOLVED,
                HostCodes.REFLECTIVE_SYMBOL_STABLE);
        List<String> unregistered = new ArrayList<>();
        for (String code : codes) {
            if (!HostCodes.isRegistered(code) || HostCodes.describe(code).isEmpty()) {
                unregistered.add(code);
            }
        }
        assertTrue(unregistered.isEmpty(), "这些 D7 判据码没有登记人话：" + unregistered);
    }

    /** 「稳定」的那几枚是记录行，不是缺陷：它们的归属栏必须写得出来，否则读者会把通过当成失败。 */
    @Test
    void stableCodesAreLabelledAsRecordsNotDefects() {
        for (String code : List.of(HostCodes.ANCHOR_STABLE, HostCodes.REFLECTIVE_SYMBOL_STABLE)) {
            String attribution = HostCodes.attribution(code).orElseThrow(
                    () -> new IllegalStateException("记录行也要有归属栏，否则读者会把「没变化」当成「没判」: " + code));
            assertTrue(attribution.contains("记录"), "记录行的归属栏必须写明它是记录：" + code + " → " + attribution);
        }
    }

    private static JsonNode conditionalOn(JsonNode root, String property) {
        for (JsonNode entry : root.path("allOf")) {
            JsonNode tested = entry.path("if").path("properties").path(property);
            if (!tested.isMissingNode()) {
                return entry;
            }
        }
        throw new IllegalStateException("schema 里没有以 " + property + " 为条件的 if/then 分支："
                + "那条约束就只能靠调用方记得");
    }

    private static JsonNode source(JsonNode conditional, String branch) {
        JsonNode node = conditional.path(branch);
        if (node.isMissingNode()) {
            throw new IllegalStateException("if/then 分支缺少 " + branch + " 段");
        }
        return node;
    }

    /** 取 required 里的字符串集合；用于「必须恰好是这几格」的断言。 */
    private static Set<String> names(JsonNode array) {
        Set<String> names = new TreeSet<>();
        for (JsonNode entry : array) {
            names.add(entry.asText(entry.path("const").asText()));
        }
        return names;
    }
}
