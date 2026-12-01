package dev.unimute.preflight.selector;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * 点号 owner 的成员选择器：{@code owner.member:desc} 是上游 {@code MemberInfo.parse} 认的写法
 * （先按最后一个 {@code .} 拆 owner，再按 {@code :} 拆描述符）。拒它就是误杀。
 *
 * <p>两侧都要钉：真的带描述符的点号形态必须解出来；裸类名（没有成员）与坏描述符仍然算畸形——
 * 放宽前缀形态不等于把「目标没写成员」也放成合法。
 */
class DottedOwnerSelectorTest {

    @Test
    void simpleDottedOwnerFieldSelectorIsQualified() {
        SelectorResolver.Parsed parsed =
                SelectorResolver.parse("WorldChunk$WrappedBlockEntityTickInvoker.field_27228:Lnet/minecraft/class_5562;");

        SelectorResolver.Parsed.Qualified qualified = assertInstanceOf(SelectorResolver.Parsed.Qualified.class, parsed);
        assertEquals("WorldChunk$WrappedBlockEntityTickInvoker", qualified.owner(), "按最后一个点拆 owner");
        assertEquals("field_27228:Lnet/minecraft/class_5562;", qualified.member());
        assertEquals(SelectorResolver.Parsed.QualifierForm.DOT, qualified.form(), "写法本身要留痕");
    }

    @Test
    void internalNameWithDottedSeparatorIsQualified() {
        SelectorResolver.Parsed parsed =
                SelectorResolver.parse("net/minecraft/class_2817$class_5562.field_27228:Lnet/minecraft/class_5562;");

        SelectorResolver.Parsed.Qualified qualified = assertInstanceOf(SelectorResolver.Parsed.Qualified.class, parsed);
        assertEquals("net/minecraft/class_2817$class_5562", qualified.owner());
        assertEquals("field_27228:Lnet/minecraft/class_5562;", qualified.member());
    }

    @Test
    void dottedOwnerMethodSelectorIsQualified() {
        SelectorResolver.Parsed parsed = SelectorResolver.parse("net/minecraft/class_437.method_25426()V");

        SelectorResolver.Parsed.Qualified qualified = assertInstanceOf(SelectorResolver.Parsed.Qualified.class, parsed);
        assertEquals("net/minecraft/class_437", qualified.owner());
        assertEquals("method_25426()V", qualified.member());
    }

    @Test
    void bareDottedClassNameStaysMalformed() {
        assertTrue(
                SelectorResolver.parse("net.minecraft.world.level.Level") instanceof SelectorResolver.Parsed.Malformed,
                "没有成员也没有描述符的裸类名不是成员选择器，不许被拆成 owner+member");
    }

    @Test
    void brokenDescriptorsStayMalformed() {
        assertTrue(SelectorResolver.parse("count::I") instanceof SelectorResolver.Parsed.Malformed);
        assertTrue(SelectorResolver.parse("count:Q") instanceof SelectorResolver.Parsed.Malformed);
    }
}
