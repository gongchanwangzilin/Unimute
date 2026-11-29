package dev.unimute.ir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.ir.UmIr.AccessModifier;
import dev.unimute.ir.UmIr.AccessTargetKind;
import dev.unimute.ir.UmIr.AccessWidener;
import dev.unimute.ir.UmIr.AccessWidenerDeclaration;
import dev.unimute.ir.UmIr.Entrypoint;
import dev.unimute.ir.UmIr.Identity;
import dev.unimute.ir.UmIr.MethodReference;
import dev.unimute.ir.UmIr.MethodReferenceKind;
import dev.unimute.ir.UmIr.MixinClass;
import dev.unimute.ir.UmIr.Origin;
import dev.unimute.ir.UmIr.Side;
import dev.unimute.ir.UmIr.Slot;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * UMIR 的五个「承载声明」字段：{@code MixinClass.optional}、{@code MixinClass.shadowMembers}、
 * {@code Entrypoint.methodReference}、{@code Identity.accessWideners}、{@code Identity.ignoredKeys}。
 *
 * <p>这五个字段在 schema 里都是可选的，所以两种错法都要挡住：一是**默认值**错（老构造器造出来的对象
 * 应该是「没声明」而不是「声明了空」），二是**顺序**错（同样的声明换个输入顺序就产出不同字节，违反确定性）。
 */
class UmIrFieldSlotsTest {

    private static final Origin ORIGIN = new Origin("fabric", "META-INF/MANIFEST.MF", "/0");

    @Test
    void mixinClassWithoutOptionalOrShadowsSaysNothingRatherThanDeclaringEmpty() {
        MixinClass mixin = new MixinClass("a.b.Mixin", "a/b/Mixin.class", List.of(), ORIGIN);

        assertFalse(mixin.optional(), "@Pseudo 没写就是不可选，不能默认成可选");
        assertTrue(mixin.shadowMembers().isEmpty(), "没写 @Shadow 就是没有声明");
        assertEquals(Side.BOTH, mixin.side());
    }

    @Test
    void shadowMembersAreSortedAndDeduplicated() {
        MixinClass mixin = new MixinClass(
                "a.b.Mixin",
                "a/b/Mixin.class",
                Side.CLIENT,
                List.of(),
                ORIGIN,
                true,
                List.of("field_2:I", "method_1()V", "field_2:I"));

        assertTrue(mixin.optional(), "@Pseudo 的 optional 必须原样带上");
        assertEquals(List.of("field_2:I", "method_1()V"), mixin.shadowMembers(), "去重后按字典序固定排序");
    }

    @Test
    void blankShadowMemberIsRejectedRatherThanSilentlyDropped() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new MixinClass(
                        "a.b.Mixin", "a/b/Mixin.class", Side.BOTH, List.of(), ORIGIN, false, List.of("  ")));
    }

    @Test
    void entrypointWithoutMethodReferenceCarriesNullAndWithItCarriesBothParts() {
        Entrypoint plain = new Entrypoint(
                Slot.INIT, "a.b.Entry", "onInit", "()V", null, "a/b/Entry.class", ORIGIN);
        assertNull(plain.methodReference(), "没写 Class::method 就没有引用形态，不能编一个出来");

        Entrypoint referenced = new Entrypoint(
                Slot.CLIENT_INIT,
                "a.b.Entry",
                "onInit",
                "()V",
                null,
                "a/b/Entry.class",
                ORIGIN,
                new MethodReference(MethodReferenceKind.INSTANCE, "(Lnet/minecraft/client/MinecraftClient;)V"));

        assertEquals(MethodReferenceKind.INSTANCE, referenced.methodReference().kind());
        assertEquals(
                "(Lnet/minecraft/client/MinecraftClient;)V", referenced.methodReference().descriptor());
    }

    @Test
    void methodReferenceDescriptorMustCarryAReturnType() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new MethodReference(MethodReferenceKind.STATIC, "(I)"),
                "只剩参数表没有返回类型，定位不到唯一方法");
    }

    @Test
    void accessWidenersAreOrderedByEntryAndDeclarationsAreDeduplicated() {
        AccessWidenerDeclaration accessibleField = new AccessWidenerDeclaration(
                AccessModifier.ACCESSIBLE, AccessTargetKind.FIELD, "net.minecraft.Foo#bar");
        Identity identity = new Identity(
                "example",
                "1.0.0",
                null,
                List.of(
                        new AccessWidener(
                                "example.accesswidener",
                                List.of(
                                        accessibleField,
                                        new AccessWidenerDeclaration(
                                                AccessModifier.MUTABLE, AccessTargetKind.CLASS, "net.minecraft.Foo"),
                                        accessibleField)),
                        new AccessWidener("aaa.accesswidener", List.of())),
                List.of("zKey", "aKey"));

        assertEquals(
                List.of("aaa.accesswidener", "example.accesswidener"),
                identity.accessWideners().stream().map(AccessWidener::entry).toList(),
                "按 entry 固定排序，与声明顺序无关");
        assertEquals(
                List.of(
                        new AccessWidenerDeclaration(
                                AccessModifier.MUTABLE, AccessTargetKind.CLASS, "net.minecraft.Foo"),
                        accessibleField),
                identity.accessWideners().get(1).declarations(),
                "先按 kind 再按 target 排序，重复声明只留一条");
        assertEquals(List.of("aKey", "zKey"), identity.ignoredKeys(), "模组级留痕键按字典序");
    }

    @Test
    void accessWidenerDeclarationRequiresAllThreeParts() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new AccessWidenerDeclaration(AccessModifier.ACCESSIBLE, AccessTargetKind.METHOD, " "),
                "没有目标就没有可放宽的东西");
    }
}
