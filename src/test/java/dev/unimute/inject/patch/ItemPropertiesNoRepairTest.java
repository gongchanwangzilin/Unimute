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
 * {@code Item$Properties#setNoRepair()} 这条补丁的形态用例。
 *
 * <p>为什么要在字节层断言：这条补丁有三处写错之后<b>仍然能编译</b>的地方——
 * （1）字段名写成 {@code noRepair}：上游 patched 字节里那个字段叫 {@code canRepair}，
 * 写错就是补丁后类第一次加载时 {@code NoSuchFieldError}；
 * （2）{@code PUTFIELD} 的 owner 写成 donor 自己的类名：donor 只是个装字节的壳，
 * 真正被补的是原版类，owner 写错就是 {@code NoSuchFieldError}；
 * （3）返回 {@code void} 或返回 {@code null}：模组写的是 {@code new Properties().setNoRepair()}，
 * 描述符里带着返回类型，且链式调用的下一步要在同一个实例上做，返回 null 就是 NPE。
 *
 * <p>体只读 {@code setNoRepair} 这一个方法：{@code canRepair} 的字段声明在 donor 里只是为了走
 * 「标签 → 字节」那条既有路径把它搬进目标类（{@link dev.unimute.inject.patch.ClassPatchAppender}）。
 */
class ItemPropertiesNoRepairTest {

    private static final String TARGET = "net/minecraft/class_1792$class_1793";
    private static final String FIELD = "canRepair";
    private static final String FIELD_DESCRIPTOR = "Z";
    private static final String METHOD = "setNoRepair";
    private static final String METHOD_DESCRIPTOR = "()Lnet/minecraft/class_1792$class_1793;";

    @Test
    void theDonorDeclaresTheFieldAndTheMethod() {
        Shape shape = read(donor());

        assertTrue(shape.fields.contains(FIELD + ":" + FIELD_DESCRIPTOR),
                "字段名必须是 canRepair（上游 patched 字节里的名字，默认 true）；写成 noRepair 就是"
                        + "补丁后类第一次加载时 NoSuchFieldError。实际字段：" + shape.fields);
        assertTrue(shape.methods.contains(METHOD + METHOD_DESCRIPTOR),
                "方法名与描述符必须与上游一致，否则模组按描述符找不到它，报的仍是 NoSuchMethodError："
                        + shape.methods);
        assertTrue(!shape.fields.contains("noRepair:" + FIELD_DESCRIPTOR),
                "不许同时存在一个 noRepair 字段——多出来的字段会让 getfield noRepair 看起来「有」，"
                        + "但值是它自己的、与 canRepair 不同步，属于静默错。实际字段：" + shape.fields);
    }

    @Test
    void setNoRepairClearsCanRepairAndReturnsThis() {
        Method method = method(donor(), METHOD + METHOD_DESCRIPTOR);

        String put = "PUTFIELD " + TARGET + "." + FIELD + ":" + FIELD_DESCRIPTOR;
        assertEquals(List.of("ALOAD_0", "ICONST_0", put, "ALOAD_0", "ARETURN"),
                method.instructions,
                "体必须是 this.canRepair = false; return this;——上游字节是 "
                        + "aload_0; iconst_0; putfield canRepair:Z; aload_0; areturn。"
                        + "改成 ICONST_1 就是反的（setNoRepair 反而打开修理），少一条 ALOAD_0/ARETURN 就是"
                        + "返回 null，模组的链式调用当场 NPE。实际指令：" + method.instructions);
    }

    @Test
    void theTableRowCarriesTheFieldAndTheMethodOnTheVanillaClass() {
        List<ClassPatchAppender.Member> members = ForgeVanillaPatchTable.membersOf(TARGET);
        List<String> names = members.stream().map(ClassPatchAppender.Member::name).toList();

        assertEquals(2, members.size(), "这一行补两个成员（字段 + setNoRepair），多了会把原版已有的成员再塞一遍: " + names);
        assertTrue(names.contains(FIELD), "表行必须带上字段 canRepair: " + names);
        assertTrue(names.contains(METHOD), "表行必须带上 setNoRepair: " + names);

        // 落点三元组必须是「被补的那个类自己」：owner 是原版类而不是 donor，name/desc 与上游字段逐字一致。
        // 只断言 owner 不够——owner 对、字段名或类型错，运行期是 NoSuchFieldError，而栈指向模组。
        Method method = method(donor(), METHOD + METHOD_DESCRIPTOR);
        assertTrue(method.instructions.contains("PUTFIELD " + TARGET + "." + FIELD + ":" + FIELD_DESCRIPTOR),
                "落点必须是 " + TARGET + "." + FIELD + ":" + FIELD_DESCRIPTOR
                        + "（补丁体碰的是被补类自己的字段，不是 donor 的，也不是原版别的字段）。实际："
                        + method.instructions);
    }

    private static byte[] donor() {
        byte[] bytes = ProgrammaticDonors.bytes(ProgrammaticDonors.ITEM_PROPERTIES)
                .orElseThrow(() -> new AssertionError("donor 表里没有 Item$Properties 这一条"));
        assertNotNull(bytes);
        return bytes;
    }

    private static Method method(byte[] bytes, String key) {
        Method found = read(bytes).found.stream().filter(m -> m.key.equals(key)).findFirst().orElse(null);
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
                    public void visitVarInsn(int opcode, int slot) {
                        if (opcode == Opcodes.ALOAD && slot == 0) {
                            method.instructions.add("ALOAD_0");
                        }
                    }

                    @Override
                    public void visitFieldInsn(int opcode, String owner, String fieldName, String fieldDescriptor) {
                        method.instructions.add(opName(opcode) + " " + owner + "." + fieldName
                                + ":" + fieldDescriptor);
                    }

                    @Override
                    public void visitInsn(int opcode) {
                        method.instructions.add(opName(opcode));
                    }
                };
            }
        }, 0);
        return shape;
    }

    private static String opName(int opcode) {
        return switch (opcode) {
            case Opcodes.ICONST_0 -> "ICONST_0";
            case Opcodes.ICONST_1 -> "ICONST_1";
            case Opcodes.PUTFIELD -> "PUTFIELD";
            case Opcodes.GETFIELD -> "GETFIELD";
            case Opcodes.ARETURN -> "ARETURN";
            case Opcodes.RETURN -> "RETURN";
            case Opcodes.ACONST_NULL -> "ACONST_NULL";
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

        Method(String key) {
            this.key = key;
        }
    }
}
