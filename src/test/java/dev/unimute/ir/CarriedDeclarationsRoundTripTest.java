package dev.unimute.ir;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
        assertEquals(1, withoutCount.requiredCount(), "schema 说 requiredCount 缺省 1");

        UmIr.MixinConfig explicitZero = new UmIr.MixinConfig(
                "a.json", "a.json", "pkg", true, 0, List.of(), List.of(), origin());
        assertEquals(1, explicitZero.requiredCount(), "0 与 1 同义（都表示没有计数约束），归一成 1 才不会写出两种字节");

        assertTrue(mod(withoutCount, List.of()).carriedDeclarations().isEmpty(), "缺省是空清单，不是 null");
    }

    private static UmIr.Mod mod(UmIr.MixinConfig config, List<UmIr.UnmappedDeclaration> carried) {
        return new UmIr.Mod(
                UmIr.VERSION,
                "FABRIC",
                UmIr.Side.BOTH,
                new UmIr.Artifact("example.jar", "a".repeat(64), 1024L),
                new UmIr.Identity("example", "1.0.0", "Example", List.of(), List.of(), List.of()),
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
