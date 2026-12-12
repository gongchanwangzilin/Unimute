package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.CapabilityGap;
import dev.unimute.failure.CapabilityGapCodes;
import dev.unimute.ir.UmIr;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * 「这个键是什么」决定它进哪一桶：`custom` 是规范允许我们忽略的观测，未知入口点插槽是我们自己的债。
 *
 * <p><b>为什么这条要单列</b>：验收批 45 件里 19 件带缺口，`METADATA_KEY_UNSUPPORTED` 的 238 行里有
 * 161 行是 `fabric.mod.json#/custom`——上游规范把 `custom` 定义为自由格式区（给其它工具/加载器放的自由数据，
 * 加载器可以不理解）。把它记成我方债，等于把「规范允许忽略」写成「我们欠了东西」，而玩家看到的是
 * 一个正常模组被记成「加载器能力缺口」。反过来，未知入口点插槽（`modmenu` / `rei_client` / `jei_mod_plugin` …）
 * 的后果是**那个插槽里的入口不会执行**，它是真债，但要有自己的码，不许借「元数据键」那一枚。
 */
class MetadataKeyClassificationTest {

    private static UmIr.UnmappedDeclaration decl(String declaration, String pointer) {
        return new UmIr.UnmappedDeclaration(declaration, pointer, "detail");
    }

    @Test
    void customIsAnObservationNotADebt() {
        // 产出点(FabricConverter)登记 `custom` 时会把它同时放进 metadataKeys，所以这里照实模拟。
        GapLedger.Split split = GapLedger.split(
                List.of(decl("custom", "fabric.mod.json#/custom")), Set.of("custom"));

        assertTrue(split.gaps().isEmpty(), "custom 不许进缺口桶：" + split.gaps());
        assertEquals(1, split.notes().size(), "custom 要留在观测里（启动摘要/--dump-unmapped 可读）");
        assertEquals("custom", split.notes().get(0).declaration());
        assertEquals(GapLedger.Kind.OBSERVATION, GapLedger.kindOf("custom", Set.of("custom")));
    }

    @Test
    void unknownEntrypointSlotGetsItsOwnCodeInsteadOfTheMetadataKeyCode() {
        String declaration = "entrypoints-slot.modmenu";
        GapLedger.Split split = GapLedger.split(
                List.of(decl(declaration, "fabric.mod.json#/entrypoints/modmenu")), Set.of(declaration));

        assertEquals(1, split.gaps().size(), "未知插槽是真债，必须进缺口桶：" + split.notes());
        assertEquals(
                CapabilityGapCodes.Code.ENTRYPOINT_SLOT_UNKNOWN.code(),
                split.gaps().get(0).code(),
                "要落自己的插槽码，不许借 METADATA_KEY_UNSUPPORTED");
        assertFalse(
                split.gaps().get(0).code().equals(CapabilityGapCodes.Code.METADATA_KEY_UNSUPPORTED.code()),
                "码不许回落到元数据键那一枚");
    }

    /**
     * 同一前缀下的另一支：**插槽认识、值形态不支持**（既不是字符串也不是数组）。
     *
     * <p>产出点把它记成 {@code entrypoints-shape.<slot>}（`FabricConverter#addEntrypointValues`），
     * 它与「插槽不认识」是两回事：插槽在、入口本该执行，只是这一行的值写法我们读不了。
     * 若把它也喂给 `ENTRYPOINT_SLOT_UNKNOWN`，玩家会看到「这个插槽我们不认识」——
     * 而我们其实认识它，错的是**我们没实现那种值形态**。这条用例钉住它不是插槽族。
     */
    @Test
    void knownSlotWithUnsupportedValueShapeStaysAMetadataKeyGap() {
        String declaration = "entrypoints-shape.main";
        GapLedger.Split split = GapLedger.split(
                List.of(decl(declaration, "fabric.mod.json#/entrypoints/main")), Set.of(declaration));

        assertEquals(1, split.gaps().size(), "值形态不支持仍是我方债，必须进缺口桶：" + split.notes());
        assertEquals(
                CapabilityGapCodes.Code.METADATA_KEY_UNSUPPORTED.code(),
                split.gaps().get(0).code(),
                "插槽认识、值写法不支持 —— 这条属元数据键缺口");
        assertFalse(
                split.gaps().get(0).code().equals(CapabilityGapCodes.Code.ENTRYPOINT_SLOT_UNKNOWN.code()),
                "不许被插槽族的分支吃掉");
    }

    @Test
    void theTwoOthersThatLookSimilarStayDebt() {
        // mixinConfig.* 与 TOML 表键是真缺口，这次不动它们——用例钉住「分类改动没有把它们顺手放掉」。
        GapLedger.Split split = GapLedger.split(
                List.of(
                        decl("mixinConfig.overwrites", "x.mixins.json#/overwrites"),
                        decl("[mods.\"sodium:options\"]", "META-INF/mods.toml#/mods")),
                Set.of("mixinConfig.overwrites", "[mods.\"sodium:options\"]"));

        assertEquals(2, split.gaps().size(), "这两类必须仍在缺口桶里：" + split.gaps());
        for (CapabilityGap gap : split.gaps()) {
            assertEquals(CapabilityGapCodes.Code.METADATA_KEY_UNSUPPORTED.code(), gap.code());
        }
    }
}
