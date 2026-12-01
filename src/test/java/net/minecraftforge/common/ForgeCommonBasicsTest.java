package net.minecraftforge.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 工具动作与植物类型的最小行为用例（这两类不碰 MC 类型，可以脱离游戏加载）。 */
class ForgeCommonBasicsTest {

    @Test
    void toolActionNamesAreTheUpstreamStringsNotTheFieldNames() {
        assertEquals("till", ToolActions.HOE_TILL.name(), "HOE_TILL 的动作名是 till，不是 hoe_till");
        assertEquals("shield_block", ToolActions.SHIELD_BLOCK.name());
        assertEquals("fishing_rod_cast", ToolActions.FISHING_ROD_CAST.name());
        assertEquals("axe_wax_off", ToolActions.AXE_WAX_OFF.name());
    }

    @Test
    void toolActionGetRegistersUnknownNamesInsteadOfReturningNull() {
        ToolAction first = ToolAction.get("unimute_test_action");
        assertNotNull(first, "上游 get 是 computeIfAbsent：未知名字自动登记，永不返回 null");
        assertSame(first, ToolAction.get("unimute_test_action"), "同一个名字永远同一个实例（模组按 == 比）");
    }

    @Test
    void defaultActionSetsAreImmutableAndHoldTheUpstreamMembers() {
        assertTrue(ToolActions.DEFAULT_AXE_ACTIONS.contains(ToolActions.AXE_WAX_OFF));
        assertEquals(4, ToolActions.DEFAULT_AXE_ACTIONS.size());
        assertEquals(2, ToolActions.DEFAULT_HOE_ACTIONS.size());
        assertEquals(4, ToolActions.DEFAULT_SHEARS_ACTIONS.size());
        assertThrows(UnsupportedOperationException.class,
                () -> ToolActions.DEFAULT_AXE_ACTIONS.add(ToolActions.HOE_DIG),
                "上游用 Set.of：不可变");
    }

    @Test
    void plantTypeIsRegisteredOnDemandAndRejectsInvalidNames() {
        PlantType custom = PlantType.get("unimute_test_plant");
        assertSame(custom, PlantType.get("unimute_test_plant"), "同名必须同实例");
        assertEquals("plains", PlantType.PLAINS.getName());
        assertThrows(IllegalArgumentException.class, () -> PlantType.get("Bad Name"),
                "名字只允许小写字母与下划线（上游正则 [^a-z_]）");
    }
}
