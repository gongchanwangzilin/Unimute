package dev.unimute.inject.patch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.inject.LedgerCodes;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodNode;

/** {@link ClassPatchAppender}：追加、幂等、带码拒绝。 */
class ClassPatchAppenderTest {

    private static final String TARGET = "net/minecraft/class_4696";
    private static final String DONOR = "dev/unimute/patch/ClientRenderTypePatch";
    private static final String GET_RENDER_LAYERS = "getRenderLayers";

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

    /** 来源类：一个静态方法（返回自己的静态字段）与一个静态实例字段。 */
    private static byte[] donor(int methodAccess) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, DONOR, null, "java/lang/Object", null);
        writer.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "layers", "I", null, null).visitEnd();
        MethodVisitor method = writer.visitMethod(methodAccess, GET_RENDER_LAYERS, "()I", null, null);
        method.visitCode();
        method.visitFieldInsn(Opcodes.GETSTATIC, DONOR, "layers", "I");
        method.visitInsn(Opcodes.IRETURN);
        method.visitMaxs(0, 0);
        method.visitEnd();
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

    @Test
    void appendsStaticMembersAndRebasesOwnerToTargetClass() {
        ClassPatchAppender.Result result = ClassPatchAppender.apply(emptyTarget(), donor(Opcodes.ACC_PUBLIC
                | Opcodes.ACC_STATIC), List.of(new ClassPatchAppender.Member(GET_RENDER_LAYERS, "()I")));

        assertTrue(result.applied(), result.detail());
        ClassNode patched = parse(result.bytes());
        assertEquals(1, methodsNamed(patched, GET_RENDER_LAYERS));
        MethodNode added = patched.methods.stream()
                .filter(method -> GET_RENDER_LAYERS.equals(method.name))
                .findFirst()
                .orElseThrow();
        assertTrue((added.access & Opcodes.ACC_STATIC) != 0, "追加的成员必须是 static");
        org.objectweb.asm.tree.FieldInsnNode read = (org.objectweb.asm.tree.FieldInsnNode) added.instructions.get(0);
        assertEquals(TARGET, read.owner,
                "方法体里对来源类自己的引用要改到目标类上，否则运行期找的还是来源类");
    }

    @Test
    void secondPassIsIdempotent() {
        List<ClassPatchAppender.Member> members =
                List.of(new ClassPatchAppender.Member(GET_RENDER_LAYERS, "()I"));
        ClassPatchAppender.Result first = ClassPatchAppender.apply(emptyTarget(), donor(Opcodes.ACC_PUBLIC
                | Opcodes.ACC_STATIC), members);
        assertTrue(first.applied(), first.detail());

        ClassPatchAppender.Result second = ClassPatchAppender.apply(first.bytes(), donor(Opcodes.ACC_PUBLIC
                | Opcodes.ACC_STATIC), members);

        assertFalse(second.applied(), "同一份字节过两遍不该再追加一份");
        assertTrue(second.skipped(), second.detail());
        assertEquals(1, methodsNamed(parse(first.bytes()), GET_RENDER_LAYERS), "第二遍不改字节");
    }

    @Test
    void refusesWhenDonorLacksTheMember() {
        ClassPatchAppender.Result result = ClassPatchAppender.apply(emptyTarget(), donor(Opcodes.ACC_PUBLIC
                | Opcodes.ACC_STATIC), List.of(new ClassPatchAppender.Member("setRenderLayer", "(I)V")));

        assertFalse(result.applied());
        assertEquals(LedgerCodes.CLIENT_RENDER_TYPE_PATCH_ABSENT, result.code());
        assertTrue(result.detail().contains("setRenderLayer(I)V"), result.detail());
    }

    @Test
    void refusesNonStaticDonorMember() {
        ClassPatchAppender.Result result = ClassPatchAppender.apply(emptyTarget(), donor(Opcodes.ACC_PUBLIC),
                List.of(new ClassPatchAppender.Member(GET_RENDER_LAYERS, "()I")));

        assertFalse(result.applied());
        assertEquals(LedgerCodes.CLIENT_RENDER_TYPE_PATCH_ABSENT, result.code());
        assertNotNull(result.detail());
    }

    @Test
    void appendsStaticFieldToo() {
        ClassPatchAppender.Result result = ClassPatchAppender.apply(emptyTarget(), donor(Opcodes.ACC_PUBLIC
                | Opcodes.ACC_STATIC), List.of(new ClassPatchAppender.Member("layers", "I")));

        assertTrue(result.applied(), result.detail());
        ClassNode patched = parse(result.bytes());
        FieldNode field = patched.fields.stream()
                .filter(candidate -> "layers".equals(candidate.name))
                .findFirst()
                .orElseThrow();
        assertTrue((field.access & Opcodes.ACC_STATIC) != 0, "追加的字段必须是 static");
    }

    @Test
    void emptyTableIsSkippedNotSilentlyApplied() {
        ClassPatchAppender.Result result = ClassPatchAppender.apply(emptyTarget(), donor(Opcodes.ACC_PUBLIC
                | Opcodes.ACC_STATIC), List.of());

        assertFalse(result.applied());
        assertTrue(result.skipped());
    }
}
