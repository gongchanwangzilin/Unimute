package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cpw.mods.modlauncher.api.INameMappingService;
import net.minecraftforge.fml.util.ObfuscationReflectionHelper;
import org.junit.jupiter.api.Test;

/**
 * SRG 反射查表：形状判据只认 {@code f_}/{@code m_} 前缀，且 **普通字符串常量不许被改写**。
 *
 * <p>审���的形态是「整类 0 引用」：{@code SrgMemberNames} 建好了却没有任何调用方，于是
 * {@code findField(clazz,"f_79109_")} 只能拿原名去反射、必抛，而报错指向模组。这一笔把它接到
 * {@code ObfuscationReflectionHelper.remapName} 与字符串投影上；形状判据是唯一入口，
 * 两处都调它——否则「什么算成员名」会有两个定义。
 */
class SrgMemberNamesShapeTest {

    @Test
    void shapeAcceptsOnlySrgMemberNames() {
        assertTrue(SrgMemberNames.looksLikeSrgMember("f_79109_"), "SRG 字段名");
        assertTrue(SrgMemberNames.looksLikeSrgMember("m_12345_"), "SRG 方法名");
        assertFalse(SrgMemberNames.looksLikeSrgMember("hello"), "普通字符串常量不是成员名");
        assertFalse(SrgMemberNames.looksLikeSrgMember("fieldName"), "驼峰成员名不是 SRG 名");
        assertFalse(SrgMemberNames.looksLikeSrgMember("f_"), "只有前缀不算成员名");
        assertFalse(SrgMemberNames.looksLikeSrgMember(null), "null 不是成员名");
    }

    /** 反向锚：普通字符串常量经 remapName 必须原样返回（不许被当成员名改写）。 */
    @Test
    void ordinaryNamesPassThroughRemapUnchanged() {
        assertEquals("hello", ObfuscationReflectionHelper.remapName(INameMappingService.Domain.FIELD, "hello"));
        assertEquals("tick", ObfuscationReflectionHelper.remapName(INameMappingService.Domain.METHOD, "tick"));
        assertEquals("", ObfuscationReflectionHelper.remapName(INameMappingService.Domain.FIELD, ""));
    }

    /** 「表里没有」与「这次没有表」都是空，但两者与「原样返回」不许混：查表口不给原名。 */
    @Test
    void unresolvedSrgNameIsEmptyNotNullTheOriginal() {
        assertTrue(SrgMemberNames.field("f_00000_").isEmpty(), "表里没有这条时不许回原名冒充解析成功");
        assertTrue(SrgMemberNames.method("m_00000_").isEmpty());
        assertFalse(SrgMemberNames.tables().isBlank(), "表状态必须能写进异常，不许空白");
    }
}
