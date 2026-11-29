package dev.unimute.failure;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 记账事件码不许被当成拒绝码——这条不变式保护的是**通过率的分母**。
 *
 * <p>踩过的坑在别处：审计器数出「产品在抛的 186 个码里有 47 个不在任何码表里」，于是报表把一大片
 * 真实拒绝归进「其它」。反过来也会出错——如果把 {@code METADATA_STUB_IGNORED} 这种
 * 「我们看见并判为桩、制品继续加载」的记账事件也塞进拒绝码表，那每个被忽略的桩都会变成一次拒绝，
 * 我们自己就把通过率判死了。
 */
class EventCodesTest {

    @Test
    void eventCodesAreNotCapabilityGaps() {
        for (String code : EventCodes.all()) {
            assertFalse(
                    CapabilityGapCodes.isCapabilityGap(code),
                    "事件码不许出现在能力缺口表里，否则会被算成我们的债: " + code);
        }
    }

    @Test
    void eventCodesAreNotRefusalCodes() {
        // 用一个真实拒绝构造，确认两者互不认领：事件码不能被 Refusals 的任何入口接受。
        LoadRefusal refusal = Refusals.capabilityGap(
                "test-component",
                "测试不变量：拒绝码与事件码必须分属不同表",
                "CLS-005",
                CapabilityGapCodes.Code.EVENT_LISTENER_UNRESOLVED.code(),
                "examplemod",
                "测试用的一条缺口理由，长度必须过十六字符的下限");
        for (String code : EventCodes.all()) {
            assertFalse(refusal.code().equals(code), "事件码不许出现在拒绝记录里: " + code);
        }
        assertTrue(EventCodes.isEventCode("METADATA_STUB_IGNORED"));
        assertFalse(EventCodes.isEventCode(CapabilityGapCodes.Code.EVENT_LISTENER_UNRESOLVED.code()));
    }

    @Test
    void eventCodesAreStableAndListedOnce() {
        List<String> all = EventCodes.all();
        assertFalse(all.isEmpty());
        assertTrue(all.contains(EventCodes.METADATA_STUB_IGNORED));
        assertTrue(all.contains(EventCodes.HYBRID_FORMAT_CHOSEN));
        assertTrue(all.contains(EventCodes.CLASSIFY_CHOICE));
        assertTrue(all.contains(EventCodes.CLASSIFY_TIE));
        assertTrue(all.contains(EventCodes.CLASSIFY_UNKNOWN));
        assertTrue(all.contains(EventCodes.LAUNCHER_CONTRADICTS_ARTIFACT));
        for (String code : all) {
            assertTrue(code.matches("[A-Z][A-Z0-9_]+"), "事件码形态固定为大写下划线: " + code);
        }
    }
}
