package dev.unimute.ir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * {@link UmIr.InjectionTarget#requiredCount()} 这个槽位存在的<b>唯一理由</b>：把「写了 {@code require=0}」与「没写
 * {@code require}」当成两个事实留着，让读它的人能说出生效下界从哪来（注解自己写的，还是配置缺省）。
 *
 * <p>为什么这不能靠折默认值省掉：两份值会真的冲突——{@code sodium.mixins.json} 写 {@code defaultRequire=1}，
 * 而 {@code WindowMixin#wrapGlfwCreateWindow} 写 {@code require=0}。缺省那格折成 0，配置里的 1 就再没人能看见，
 * 必注入被静悄悄放成软注入；反过来折成 1，注解写的 0 被当成「零匹配就失败」，那是误杀。
 *
 * <p>JSON 侧的键存在性已由 {@link NullComponentOmittedTest} 钉住；这里钉的是<b>消费方从 IR 读回来的那个值</b>——
 * 报表 JSON 是台账那一行 {@code require=N source=ANNOTATION|CONFIG(缺省=M)} 的输入，写出去再读回来还是两个值才算数。
 */
class InjectionTargetRequireSlotTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void anInjectionPointThatSaysZeroIsNotOneThatSaysNothing() {
        UmIr.InjectionTarget declaredZero = target(0);
        UmIr.InjectionTarget absent = target(null);

        assertEquals(Integer.valueOf(0), declaredZero.requiredCount(), "写了 require=0 就是 0：一条「不做计数要求」的声明");
        assertNull(absent.requiredCount(), "没写就是没写，不许在这里折成 0 或配置缺省");
        assertNotEquals(declaredZero, absent, "两个事实在 IR 上必须分得开，否则下游只能猜");
    }

    @Test
    void theTwoStayApartAcrossTheReportJsonSoTheLedgerCanNameTheSource() throws Exception {
        JsonNode declaredZero = targetNode(mod(target(0)));
        assertTrue(declaredZero.has("requiredCount"), "注解写的那格必须写进报表: " + declaredZero);
        assertEquals(0, declaredZero.get("requiredCount").intValue(), "写的是 0 就是 0，不许归一成配置的 1");
        assertEquals(
                Integer.valueOf(0),
                MAPPER.readValue(MAPPER.writeValueAsString(mod(target(0))), UmIr.Mod.class)
                        .mixins()
                        .get(0)
                        .mixins()
                        .get(0)
                        .injectionTargets()
                        .get(0)
                        .requiredCount(),
                "读回来必须还是 0：台账据此说 source=ANNOTATION");

        JsonNode absent = targetNode(mod(target(null)));
        assertFalse(absent.has("requiredCount"), "没写时这格整份不出现，台账据此说 source=CONFIG: " + absent);
        assertNull(
                MAPPER.readValue(MAPPER.writeValueAsString(mod(target(null))), UmIr.Mod.class)
                        .mixins()
                        .get(0)
                        .mixins()
                        .get(0)
                        .injectionTargets()
                        .get(0)
                        .requiredCount(),
                "读回来必须还是「没写」：这时沿用配置的 1，而不是 0");
    }

    /** 注入点那一格本身——配置级的 {@code requiredCount} 与它是两格，按子串断言会把两者弄混。 */
    private static JsonNode targetNode(UmIr.Mod mod) throws Exception {
        return MAPPER.readTree(MAPPER.writeValueAsString(mod))
                .path("mixins")
                .get(0)
                .path("mixins")
                .get(0)
                .path("injectionTargets")
                .get(0);
    }

    private static UmIr.InjectionTarget target(Integer requiredCount) {
        return new UmIr.InjectionTarget(
                "net/minecraft/class_310",
                "method_1551",
                UmIr.InjectionStrategy.INJECT,
                new UmIr.Origin("FABRIC", "sodium.mixins.json", "/mixins/0"),
                null,
                UmIr.MemberNamespace.INTERMEDIARY,
                requiredCount);
    }

    private static UmIr.Mod mod(UmIr.InjectionTarget target) {
        UmIr.MixinClass mixin = new UmIr.MixinClass(
                "com.example.mixin.ExampleMixin",
                "com/example/mixin/ExampleMixin.class",
                UmIr.Side.BOTH,
                List.of(target),
                new UmIr.Origin("FABRIC", "sodium.mixins.json", "/mixins/0"),
                false,
                List.of());
        UmIr.MixinConfig config = new UmIr.MixinConfig(
                "sodium.mixins.json",
                "sodium.mixins.json",
                "com.example.mixin",
                true,
                1,
                List.of(),
                List.of(mixin),
                new UmIr.Origin("FABRIC", "sodium.mixins.json", "/mixins/0"));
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
                List.of());
    }
}
