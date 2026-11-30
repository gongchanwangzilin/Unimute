package dev.unimute.inject.patch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.inject.LedgerCodes;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodNode;

/** {@link ClassPatchAppender}：追加、改实现、幂等、带码拒绝。 */
class ClassPatchAppenderTest {

    private static final String TARGET = "net/minecraft/class_4696";
    private static final String DONOR = "dev/unimute/patch/ClientRenderTypePatch";
    private static final String GET_RENDER_LAYERS = "getRenderLayers";
    private static final String NO_ITEM_ICON = "method_7679";
    private static final String NO_ITEM_ICON_DESC = "()Lcom/mojang/datafixers/util/Pair;";

    /** 空的原版类：只有无参构造，没有任何补丁成员。 */
    private static byte[] emptyTarget() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, TARGET, null, "java/lang/Object", null);
        MethodVisitor init = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(0, 0);
        init.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 原版形态的目标类：{@code getNoItemIcon} 恒 return null（Slot 补丁要改的就是它）。 */
    private static byte[] targetWithNullReturningLookup() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, TARGET, null, "java/lang/Object", null);
        MethodVisitor init = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(0, 0);
        init.visitEnd();
        MethodVisitor lookup = writer.visitMethod(Opcodes.ACC_PUBLIC, NO_ITEM_ICON, NO_ITEM_ICON_DESC, null, null);
        lookup.visitCode();
        lookup.visitInsn(Opcodes.ACONST_NULL);
        lookup.visitInsn(Opcodes.ARETURN);
        lookup.visitMaxs(0, 0);
        lookup.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 来源类：静态方法（读自己的静态字段）、实例方法、要替换实现的回读方法。 */
    private static byte[] donor(int methodAccess) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, DONOR, null, "java/lang/Object", null);
        writer.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "layers", "I", null, null).visitEnd();
        writer.visitField(Opcodes.ACC_PRIVATE, "backgroundPair", "Lcom/mojang/datafixers/util/Pair;", null, null)
                .visitEnd();
        MethodVisitor method = writer.visitMethod(methodAccess, GET_RENDER_LAYERS, "()I", null, null);
        method.visitCode();
        method.visitFieldInsn(Opcodes.GETSTATIC, DONOR, "layers", "I");
        method.visitInsn(Opcodes.IRETURN);
        method.visitMaxs(0, 0);
        method.visitEnd();
        MethodVisitor lookup = writer.visitMethod(Opcodes.ACC_PUBLIC, NO_ITEM_ICON, NO_ITEM_ICON_DESC, null, null);
        lookup.visitCode();
        lookup.visitVarInsn(Opcodes.ALOAD, 0);
        lookup.visitFieldInsn(Opcodes.GETFIELD, DONOR, "backgroundPair", "Lcom/mojang/datafixers/util/Pair;");
        lookup.visitInsn(Opcodes.ARETURN);
        lookup.visitMaxs(0, 0);
        lookup.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static ClassNode parse(byte[] bytes) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);
        return node;
    }

    private static int methodsNamed(ClassNode node, String name) {
        int count = 0;
        for (MethodNode method : node.methods) {
            if (name.equals(method.name)) {
                count++;
            }
        }
        return count;
    }

    private static MethodNode method(ClassNode node, String name) {
        return node.methods.stream()
                .filter(candidate -> name.equals(candidate.name))
                .findFirst()
                .orElseThrow(() -> new AssertionError("方法不存在：" + name));
    }

    @Test
    void appendsStaticMemberAndRebasesOwnerToTargetClass() {
        ClassPatchAppender.Result result = ClassPatchAppender.apply(emptyTarget(),
                donor(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC),
                List.of(new ClassPatchAppender.Member(GET_RENDER_LAYERS, "()I")));

        assertTrue(result.applied(), result.detail());
        ClassNode patched = parse(result.bytes());
        assertEquals(1, methodsNamed(patched, GET_RENDER_LAYERS));
        MethodNode added = method(patched, GET_RENDER_LAYERS);
        assertTrue((added.access & Opcodes.ACC_STATIC) != 0, "来源类是静态，落地也应当是静态");
        FieldInsnNode read = (FieldInsnNode) added.instructions.get(0);
        assertEquals(TARGET, read.owner, "方法体里对来源类自己的引用要改到目标类上");
    }

    @Test
    void copiesInstanceFieldWithItsOwnAccess() {
        ClassPatchAppender.Result result = ClassPatchAppender.apply(emptyTarget(),
                donor(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC),
                List.of(new ClassPatchAppender.Member("backgroundPair", "Lcom/mojang/datafixers/util/Pair;")));

        assertTrue(result.applied(), result.detail());
        ClassNode patched = parse(result.bytes());
        FieldNode field = patched.fields.stream()
                .filter(candidate -> "backgroundPair".equals(candidate.name))
                .findFirst()
                .orElseThrow();
        assertEquals(0, field.access & Opcodes.ACC_STATIC, "来源类声明是实例字段，落地也是实例字段");
        assertEquals(Opcodes.ACC_PRIVATE, field.access & Opcodes.ACC_PRIVATE, "可见性照来源类抄");
    }

    @Test
    void secondPassIsIdempotent() {
        List<ClassPatchAppender.Member> members =
                List.of(new ClassPatchAppender.Member(GET_RENDER_LAYERS, "()I"));
        ClassPatchAppender.Result first = ClassPatchAppender.apply(emptyTarget(),
                donor(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC), members);
        assertTrue(first.applied(), first.detail());

        ClassPatchAppender.Result second = ClassPatchAppender.apply(first.bytes(),
                donor(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC), members);

        assertFalse(second.applied(), "同一份字节过两遍不该再追加一份");
        assertTrue(second.skipped(), second.detail());
        assertEquals(1, methodsNamed(parse(first.bytes()), GET_RENDER_LAYERS));
    }

    @Test
    void replacesExistingMethodBody() {
        ClassPatchAppender.Result result = ClassPatchAppender.apply(targetWithNullReturningLookup(),
                donor(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC),
                List.of(new ClassPatchAppender.Member(NO_ITEM_ICON, NO_ITEM_ICON_DESC,
                        ClassPatchAppender.Mode.REPLACE)));

        assertTrue(result.applied(), result.detail());
        MethodNode replaced = method(parse(result.bytes()), NO_ITEM_ICON);
        assertEquals(1, methodsNamed(parse(result.bytes()), NO_ITEM_ICON), "替换不该留下两条同名方法");
        assertEquals("org.objectweb.asm.tree.VarInsnNode", replaced.instructions.get(0).getClass().getName(),
                "方法体应当被换成来源类那份（先 aload_0 读字段），而不是原来的 aconst_null");
        assertEquals("org.objectweb.asm.tree.FieldInsnNode", replaced.instructions.get(1).getClass().getName());
        assertEquals(TARGET, ((FieldInsnNode) replaced.instructions.get(1)).owner);
    }

    @Test
    void replaceIsIdempotent() {
        List<ClassPatchAppender.Member> members = List.of(new ClassPatchAppender.Member(NO_ITEM_ICON,
                NO_ITEM_ICON_DESC, ClassPatchAppender.Mode.REPLACE));
        ClassPatchAppender.Result first = ClassPatchAppender.apply(targetWithNullReturningLookup(),
                donor(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC), members);
        assertTrue(first.applied(), first.detail());

        ClassPatchAppender.Result second = ClassPatchAppender.apply(first.bytes(),
                donor(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC), members);

        assertFalse(second.applied(), "实现已经是来源类那份，不该再写一遍");
        assertTrue(second.skipped(), second.detail());
    }

    @Test
    void replaceRefusesWhenTargetLacksTheMember() {
        ClassPatchAppender.Result result = ClassPatchAppender.apply(emptyTarget(),
                donor(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC),
                List.of(new ClassPatchAppender.Member(NO_ITEM_ICON, NO_ITEM_ICON_DESC,
                        ClassPatchAppender.Mode.REPLACE)));

        assertFalse(result.applied());
        assertEquals(LedgerCodes.CLIENT_RENDER_TYPE_PATCH_ABSENT, result.code());
        assertTrue(result.detail().contains("改实现与新增是两件事"), result.detail());
    }

    @Test
    void refusesWhenDonorLacksTheMember() {
        ClassPatchAppender.Result result = ClassPatchAppender.apply(emptyTarget(),
                donor(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC),
                List.of(new ClassPatchAppender.Member("setRenderLayer", "(I)V")));

        assertFalse(result.applied());
        assertEquals(LedgerCodes.CLIENT_RENDER_TYPE_PATCH_ABSENT, result.code());
        assertTrue(result.detail().contains("setRenderLayer(I)V"), result.detail());
    }

    @Test
    void emptyTableIsSkippedNotSilentlyApplied() {
        ClassPatchAppender.Result result = ClassPatchAppender.apply(emptyTarget(),
                donor(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC), List.of());

        assertFalse(result.applied());
        assertTrue(result.skipped());
    }
}
