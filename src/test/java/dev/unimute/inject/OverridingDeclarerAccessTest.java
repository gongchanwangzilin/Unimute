package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 归位次序的两条判据：<b>「名字挂在哪条上就落哪条」优先于一切 access 判断。</b>
 *
 * <p>次序是这样定下来的：先在请求的类上按「名字 + 描述符」精确匹配，命中的那一份不管 access 是什么都是落点
 * （私有合成方法照样是合法落点，模组也确实会指名注入脱糖后的 lambda 体）；只有精确匹配不到，才走
 * 「父类型声明的名字 + 实现类的同描述符覆写」这条关系——在那条路上必须排除私有/静态/合成方法，
 * 因为接口方法的实现按 JVM 规范必然是公共实例方法。
 *
 * <p>真实依据：宿主 {@code class_7764$class_7765} 上 {@code tickAndUpload} 是 {@code public a(II)V}，
 * {@code lambda$tickAndUpload$0} 是 {@code private synthetic b(II)V}（intermediary 名 {@code method_45825}）。
 * 模组指名的选择器是接口侧的 {@code method_45824(II)V}，而注入点（{@code RenderSystem.isOnRenderThread()}）
 * 只出现在 {@code a} 的方法体里——所以覆写这条路必须挑公共那份，且挑的时候不许把 access 判断挪到第 1 步。
 */
class OverridingDeclarerAccessTest {

    private static final String IFACE = "sample/Iface";
    private static final String IMPL = "sample/Impl";
    private static final String IFACE_SELECTOR = "method_1(II)V";

    @Test
    void exactNameOnTheRequestedClassWinsEvenWhenThatMemberIsPrivateAndSynthetic() {
        Map<String, byte[]> classes = classesOf(impl());

        HostMembers.Lookup lookup = HostMembers.of(classes).declaringClass(IMPL, "helper(II)V");

        HostMembers.Lookup.Found found = assertInstanceOf(HostMembers.Lookup.Found.class, lookup);
        assertEquals(IMPL, found.declaredBy());
        assertEquals("helper(II)V", found.member(),
                "名字挂在私有合成方法上就落它——access 不参与主查询，否则模组指名 lambda 体的注入会被挪走");
    }

    @Test
    void overrideLookupOnTheFallbackPathPicksThePublicImplementation() {
        Map<String, byte[]> classes = classesOf(impl());

        HostMembers.Lookup lookup = HostMembers.of(classes).overridingDeclarer(IMPL, IFACE_SELECTOR);

        HostMembers.Lookup.Override override = assertInstanceOf(HostMembers.Lookup.Override.class, lookup);
        assertEquals(IMPL, override.declaredBy());
        assertEquals("impl(II)V", override.member(), "覆写这条路只能落公共实现，不能落同描述符的私有合成助手");
        assertEquals("method_1", override.viaName());
    }

    @Test
    void overrideLookupRefusesWhenTheDescriptorCarriesOnlyPrivateSyntheticHelpers() {
        Map<String, byte[]> classes = classesOf(
                declaring(new int[] {Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC}, "helper"));

        HostMembers.Lookup lookup = HostMembers.of(classes).overridingDeclarer(IMPL, IFACE_SELECTOR);

        HostMembers.Lookup.Missing missing = assertInstanceOf(HostMembers.Lookup.Missing.class, lookup);
        assertTrue(missing.detail().contains("公共实例方法"),
                "拒绝必须说清「这一份声明不是接口方法的实现」，而不是「多候选」：" + missing.detail());
    }

    /** 本次输入里的三个类：接口 + 实现 + {@code Object}（父链必须读得完，否则覆写关系证明不了）。 */
    private static Map<String, byte[]> classesOf(byte[] impl) {
        return Map.of(IFACE, iface(), IMPL, impl, "java/lang/Object", object());
    }

    private static byte[] object() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "java/lang/Object", null, null, null);
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 接口：一条 abstract 的 {@code method_1(II)V}，没有方法体。 */
    private static byte[] iface() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_INTERFACE | Opcodes.ACC_ABSTRACT,
                IFACE, null, "java/lang/Object", null);
        writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, "method_1", "(II)V", null, null).visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 实现类：公共实现 {@code impl(II)V} + 私有合成助手 {@code helper(II)V}，与真实宿主同形。 */
    private static byte[] impl() {
        return declaring(new int[] {Opcodes.ACC_PUBLIC, Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC},
                "impl", "helper");
    }

    private static byte[] declaring(int[] accesses, String... names) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, IMPL, null, "java/lang/Object", new String[] {IFACE});
        for (int index = 0; index < names.length; index++) {
            MethodVisitor method = writer.visitMethod(accesses[index], names[index], "(II)V", null, null);
            method.visitCode();
            method.visitInsn(Opcodes.RETURN);
            method.visitMaxs(0, 3);
            method.visitEnd();
        }
        writer.visitEnd();
        return writer.toByteArray();
    }
}
