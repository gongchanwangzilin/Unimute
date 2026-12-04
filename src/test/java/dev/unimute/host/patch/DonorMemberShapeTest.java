package dev.unimute.host.patch;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.inject.patch.ClassPatchAppender;
import dev.unimute.inject.patch.ForgeVanillaPatchTable;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 「donor 里没有这个成员」与「donor 里有同名成员、描述符对不上」必须分成两件事报。
 *
 * <p>真机证据（第十轮女仆单件，唯一失败行）：补丁表要落
 * {@code getExpDrop(Lnet/minecraft/class_2680;…Lnet/minecraft/class_2338;II)I}，donor 里那条同名成员的描述符
 * 是 **mojmap 拼写**——同一个成员、两套命名空间。当时只报 {@code CLIENT_RENDER_TYPE_PATCH_ABSENT} 加一句
 * 「donor 里没有这个成员」，把「我们查错了地方」写成了「donor 缺失」，读的人会去查分发，而该查的是投影。
 *
 * <p>两条用例各管一个方向：真有同名不同描述符时必须报 {@code DONOR_MEMBER_SHAPE_MISMATCH} 且**两个描述符都在消息里**；
 * 真的没有这个成员时**不许**报成形态不符（否则另一种误归因就长出来了）。
 */
class DonorMemberShapeTest {

    /** 表里真实存在的一行：用它当靶，避免用编出来的类名绕开真正的判据。 */
    private static ForgeVanillaPatchTable.Entry anyRow() {
        List<ForgeVanillaPatchTable.Entry> rows = ForgeVanillaPatchTable.entries();
        assertTrue(!rows.isEmpty(), "补丁表不能是空的");
        return rows.get(0);
    }

    /** 造一个 donor 类：只声明给定的（名字, 描述符）成员。 */
    private static byte[] donorWith(String internalName, String... nameAndDescriptorPairs) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
        for (int index = 0; index < nameAndDescriptorPairs.length; index += 2) {
            String name = nameAndDescriptorPairs[index];
            String descriptor = nameAndDescriptorPairs[index + 1];
            if (descriptor.startsWith("(")) {
                MethodVisitor method = writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, name, descriptor, null, null);
                method.visitCode();
                method.visitInsn(Opcodes.ICONST_0);
                method.visitInsn(Opcodes.IRETURN);
                method.visitMaxs(1, 1);
                method.visitEnd();
            } else {
                writer.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, name, descriptor, null, null).visitEnd();
            }
        }
        writer.visitEnd();
        return writer.toByteArray();
    }

    @Test
    void sameNameWithADifferentDescriptorIsReportedAsAShapeMismatch() {
        ForgeVanillaPatchTable.Entry row = anyRow();
        ClassPatchAppender.Member wanted = row.members().get(0);
        String donorName = "dev/unimute/patch/donor/SyntheticDonor";
        byte[] donor = donorWith(donorName, wanted.name(), "(II)I");

        ForgePatchMembers members = new ForgePatchMembers(
                label -> label.equals(row.donorClass()) ? donor : null);
        String mismatch = members.shapeMismatch(row.targetClass());

        assertNotNull(mismatch, "名字在、描述符不一致时不许报成「没有这个成员」");
        assertTrue(mismatch.contains(wanted.descriptor()), "必须带补丁表要的那个描述符: " + mismatch);
        assertTrue(mismatch.contains("(II)I"), "必须带 donor 里同名成员的那个描述符: " + mismatch);
        assertTrue(mismatch.contains(wanted.name()), "要点名是哪个成员: " + mismatch);
    }

    @Test
    void trulyAbsentMemberIsNotReportedAsAShapeMismatch() {
        ForgeVanillaPatchTable.Entry row = anyRow();
        String donorName = "dev/unimute/patch/donor/EmptyDonor";
        byte[] donor = donorWith(donorName);

        ForgePatchMembers members = new ForgePatchMembers(
                label -> label.equals(row.donorClass()) ? donor : null);
        assertNull(members.shapeMismatch(row.targetClass()),
                "真没有这个成员时不许报成形态不符——那会把「查分发」误导成「查投影」");
    }

    @Test
    void missingDonorBytesAreNotBlamedOnTheShape() {
        ForgeVanillaPatchTable.Entry row = anyRow();
        ForgePatchMembers members = new ForgePatchMembers(label -> null);
        assertNull(members.shapeMismatch(row.targetClass()),
                "donor 没装配进来是另一件事，不许混进形态不符");
    }

    @Test
    void patchThrowsTheMismatchCodeEndToEnd() {
        ForgeVanillaPatchTable.Entry row = anyRow();
        ClassPatchAppender.Member wanted = row.members().get(0);
        byte[] donor = donorWith("dev/unimute/patch/donor/SyntheticDonor", wanted.name(), "(II)I");
        byte[] target = donorWith(row.targetClass());
        ForgePatchMembers members = new ForgePatchMembers(
                label -> label.equals(row.donorClass()) ? donor : null);

        IllegalStateException failure = org.junit.jupiter.api.Assertions.assertThrows(
                IllegalStateException.class, () -> members.patch(row.targetClass(), target));
        assertTrue(failure.getMessage().startsWith(ForgePatchMembers.DONOR_MEMBER_SHAPE_MISMATCH),
                "端到端也必须带这个码，别只在内部方法里带: " + failure.getMessage());
        assertTrue(failure.getMessage().contains(wanted.descriptor())
                        && failure.getMessage().contains("(II)I"),
                "两个描述符都要在消息里: " + failure.getMessage());
    }

    @Test
    void descriptorTableSeesBothMethodsAndFields() {
        byte[] donor = donorWith("probe/Donor", "value", "I", "call", "()V");
        var members = ForgePatchMembers.memberDescriptors(donor);
        assertTrue(members.containsKey("value"), "字段要读出来: " + members);
        assertTrue(members.containsKey("call"), "方法要读出来: " + members);
    }
}
