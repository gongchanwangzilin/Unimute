package dev.unimute.inject.patch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.host.patch.ProgrammaticDonors;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * {@code LootContext#getQueriedLootTableId} 这条补丁的形态用例。
 *
 * <p>为什么要在字节层断言而不是只断言「字段存在」：这条补丁有两条容易写错、写错之后**仍然能编译**的语义——
 * （1）getter 的空值兜底必须是 {@code LootTableIdCondition.UNKNOWN_LOOT_TABLE}，写成 {@code null}
 * 会让 {@code LootTableIdCondition#test} 里的 {@code .equals(...)} 变成 NPE；
 * （2）setter 是「先写者胜」，少一个 {@code IFNONNULL} 就变成「后写者胜」，模板广播的表 id 会被覆盖。
 * 两者都只有读字节才看得见。
 */
class LootContextQueriedLootTableIdTest {

    private static final String FIELD = "queriedLootTableId";
    private static final String FIELD_DESCRIPTOR = "Lnet/minecraft/class_2960;";
    private static final String GETTER = "getQueriedLootTableId";
    private static final String GETTER_DESCRIPTOR = "()Lnet/minecraft/class_2960;";
    private static final String SETTER = "setQueriedLootTableId";
    private static final String SETTER_DESCRIPTOR = "(Lnet/minecraft/class_2960;)V";
    private static final String UNKNOWN_OWNER = "net/minecraftforge/common/loot/LootTableIdCondition";

    @Test
    void theDonorDeclaresTheFieldAndBothMethods() {
        byte[] donor = ProgrammaticDonors.bytes(ProgrammaticDonors.LOOT_CONTEXT)
                .orElseThrow(() -> new AssertionError("donor 表里没有 LootContext 这一条"));

        Shape shape = read(donor);
        assertTrue(shape.fields.contains(FIELD + ":" + FIELD_DESCRIPTOR),
                "字段名与描述符必须与上游一致，否则 getter 里的 GETFIELD 在目标类上解析不到: " + shape.fields);
        assertTrue(shape.methods.contains(GETTER + GETTER_DESCRIPTOR), "缺 getter: " + shape.methods);
        assertTrue(shape.methods.contains(SETTER + SETTER_DESCRIPTOR), "缺 setter: " + shape.methods);
    }

    @Test
    void theGetterFallsBackToTheUnknownConstantAndNotToNull() {
        byte[] donor = ProgrammaticDonors.bytes(ProgrammaticDonors.LOOT_CONTEXT)
                .orElseThrow(() -> new AssertionError("donor 表里没有 LootContext 这一条"));
        Method getter = method(donor, GETTER + GETTER_DESCRIPTOR);

        assertTrue(getter.instructions.contains("GETSTATIC " + UNKNOWN_OWNER + ".UNKNOWN_LOOT_TABLE"),
                "空值兜底必须是 UNKNOWN_LOOT_TABLE：写成 null 会让 LootTableIdCondition#test 里的 .equals() 直接 NPE，"
                        + "而栈会指向模组。实际指令：" + getter.instructions);
        assertTrue(!getter.instructions.contains("ACONST_NULL"),
                "getter 里不许出现 aconst_null——上游这一条永不返回 null。实际指令：" + getter.instructions);
    }

    @Test
    void theSetterKeepsTheFirstWriteOnly() {
        byte[] donor = ProgrammaticDonors.bytes(ProgrammaticDonors.LOOT_CONTEXT)
                .orElseThrow(() -> new AssertionError("donor 表里没有 LootContext 这一条"));
        Method setter = method(donor, SETTER + SETTER_DESCRIPTOR);

        assertTrue(setter.instructions.contains("IFNONNULL"),
                "缺「已设过就不覆盖」那条判据：没有 IFNONNULL 就变成后写者胜，模板广播的表 id 会被改写。"
                        + "实际指令：" + setter.instructions);
        assertTrue(setter.instructions.contains("IFNULL"),
                "缺「传 null 不写」那条判据。实际指令：" + setter.instructions);
    }

    @Test
    void theTableRowCarriesAllThreeMembers() {
        List<ClassPatchAppender.Member> members = ForgeVanillaPatchTable.membersOf("net/minecraft/class_47");
        assertEquals(3, members.size(), "这一行补三个成员（字段 + getter + setter）: " + members);
        assertNotNull(members.get(0).name());
    }

    private static Method method(byte[] bytes, String key) {
        Shape shape = read(bytes);
        Method found = shape.found.stream().filter(m -> m.key.equals(key)).findFirst().orElse(null);
        assertNotNull(found, "donor 里没有 " + key);
        return found;
    }

    private static Shape read(byte[] bytes) {
        Shape shape = new Shape();
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
                shape.fields.add(name + ":" + descriptor);
                return null;
            }

            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor, String signature,
                    String[] exceptions) {
                String key = name + descriptor;
                shape.methods.add(key);
                Method method = new Method(key);
                shape.found.add(method);
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitFieldInsn(int opcode, String owner, String fieldName, String fieldDescriptor) {
                        method.instructions.add(opName(opcode) + " " + owner + "." + fieldName);
                    }

                    @Override
                    public void visitJumpInsn(int opcode, org.objectweb.asm.Label label) {
                        method.instructions.add(opName(opcode));
                    }

                    @Override
                    public void visitInsn(int opcode) {
                        method.instructions.add(opName(opcode));
                    }

                    @Override
                    public void visitFrame(int type, int numLocal, Object[] local, int numStack, Object[] stack) {
                        method.frames++;
                    }
                };
            }
        }, 0);
        return shape;
    }

    private static String opName(int opcode) {
        return switch (opcode) {
            case Opcodes.GETSTATIC -> "GETSTATIC";
            case Opcodes.GETFIELD -> "GETFIELD";
            case Opcodes.PUTFIELD -> "PUTFIELD";
            case Opcodes.IFNONNULL -> "IFNONNULL";
            case Opcodes.IFNULL -> "IFNULL";
            case Opcodes.ACONST_NULL -> "ACONST_NULL";
            case Opcodes.ARETURN -> "ARETURN";
            case Opcodes.RETURN -> "RETURN";
            default -> "OP_" + opcode;
        };
    }

    private static final class Shape {
        final List<String> fields = new ArrayList<>();
        final List<String> methods = new ArrayList<>();
        final List<Method> found = new ArrayList<>();
    }

    private static final class Method {
        final String key;
        final List<String> instructions = new ArrayList<>();
        int frames;

        Method(String key) {
            this.key = key;
        }
    }
}
