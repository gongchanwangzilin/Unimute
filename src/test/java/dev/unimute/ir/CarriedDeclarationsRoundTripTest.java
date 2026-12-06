package dev.unimute.ir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * {@code requiredCount} 与 {@code carriedDeclarations} 必须能写出再读回、逐字相同。
 *
 * <p>字段加了但不能往返，等于没加——而那种错在报表上看起来是「字段一直是 0」或「清单一直是空」，
 * 没人会去查序列化。
 */
class CarriedDeclarationsRoundTripTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void requiredCountAndCarriedDeclarationsSurviveAWriteAndRead() throws Exception {
        UmIr.Mod original = mod(
                new UmIr.MixinConfig(
                        "mixins.example.json",
                        "mixins.example.json",
                        "com.example.mixins",
                        true,
                        2,
                        List.of(),
                        List.of(),
                        origin()),
                List.of(new UmIr.UnmappedDeclaration(
                        "@Redirect",
                        "com.example.mixins.ExampleMixin#hook()@Redirect",
                        "强制点未上线：defaultRequire=2 的匹配数核对还没实现，宽松模式带着它加载")));

        String json = MAPPER.writeValueAsString(original);
        assertTrue(json.contains("\"requiredCount\":2"), "requiredCount 必须真的写进 JSON: " + json);
        assertTrue(json.contains("\"carriedDeclarations\""), "carriedDeclarations 必须真的写进 JSON: " + json);

        UmIr.Mod restored = MAPPER.readValue(json, UmIr.Mod.class);

        assertEquals(2, restored.mixins().get(0).requiredCount(), "读回来的 requiredCount 必须还是 2");
        assertEquals(1, restored.carriedDeclarations().size(), "读回来的 carriedDeclarations 少了一条");
        UmIr.UnmappedDeclaration carried = restored.carriedDeclarations().get(0);
        assertEquals("@Redirect", carried.declaration());
        assertEquals("com.example.mixins.ExampleMixin#hook()@Redirect", carried.pointer());
        assertEquals(original.carriedDeclarations().get(0).reason(), carried.reason());
        assertTrue(restored.unmappedDeclarations().isEmpty(), "带缺口加载不等于转换不完整，unmapped 必须还是空");
    }

    @Test
    void legacyConstructorsKeepTheDefaultsTheSchemaPromises() {
        UmIr.MixinConfig withoutCount = new UmIr.MixinConfig(
                "a.json", "a.json", "pkg", true, List.of(), List.of(), origin());
        assertEquals(
                0,
                UmIr.MixinConfig.DEFAULT_REQUIRED_COUNT,
                "契约里的缺省必须是 0：上游 MixinConfig#defaultRequireValue 的字面初值就是 0");
        assertEquals(
                UmIr.MixinConfig.DEFAULT_REQUIRED_COUNT,
                withoutCount.requiredCount(),
                "七参便捷构造必须与契约的缺省一致，不是写死另一个字面量");

        UmIr.MixinConfig explicitZero = new UmIr.MixinConfig(
                "a.json", "a.json", "pkg", true, 0, List.of(), List.of(), origin());
        assertEquals(
                0,
                explicitZero.requiredCount(),
                "0 是独立语义（不做计数要求，永不因匹配数失败），不许被归一成 1");

        assertTrue(mod(withoutCount, List.of()).carriedDeclarations().isEmpty(), "缺省是空清单，不是 null");
    }

    @Test
    void zeroMeansNoCountRequirementAndSurvivesRoundTrip() throws Exception {
        UmIr.Mod original = mod(
                new UmIr.MixinConfig("a.json", "a.json", "pkg", true, 0, List.of(), List.of(), origin()),
                List.of());

        String json = MAPPER.writeValueAsString(original);
        assertTrue(
                json.contains("\"requiredCount\":0"),
                "0 必须原样写出：写成 1 就把「找不到也别管」变成了「零匹配即失败」: " + json);

        UmIr.Mod restored = MAPPER.readValue(json, UmIr.Mod.class);
        assertEquals(0, restored.mixins().get(0).requiredCount(), "读回来必须还是 0，不许被归一成 1");
    }

    @Test
    void negativeCountIsRefusedBecauseUpstreamUsesItToMeanUseTheDefault() {
        IllegalArgumentException refused = assertThrows(
                IllegalArgumentException.class,
                () -> new UmIr.MixinConfig("a.json", "a.json", "pkg", true, -1, List.of(), List.of(), origin()));
        assertTrue(
                refused.getMessage().contains("不得为负"),
                "负数该在转换器解析注解时折掉，到了 IR 要明确拒绝而不是猜: " + refused.getMessage());
    }

    private static UmIr.Mod mod(UmIr.MixinConfig config, List<UmIr.UnmappedDeclaration> carried) {
        return new UmIr.Mod(
                UmIr.VERSION,
                "FABRIC",
                UmIr.Side.BOTH,
                new UmIr.Artifact("example.jar", "a".repeat(64), 1024L),
                new UmIr.Identity("example", "1.0.0", "Example", List.of(), List.of(), List.of(), List.of()),
                List.of(),
                List.of(config),
                List.of(),
                List.of(),
                carried);
    }

    private static UmIr.Origin origin() {
        return new UmIr.Origin("FABRIC", "mixins.example.json", "/mixins/0");
    }
}
