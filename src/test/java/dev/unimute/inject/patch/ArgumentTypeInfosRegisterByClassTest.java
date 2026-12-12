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
 * {@code ArgumentTypeInfos#registerByClass(Class, ArgumentTypeInfo)} 这条补丁的形态用例。
 *
 * <p>为什么要在字节层断言：这条有三处写错之后<b>仍然能编译</b>的地方——
 * （1）往 donor 里再声明一个表字段：那张表原版就有（{@code field_10921 Ljava/util/Map;}），
 * 补丁时会出现同名字段第二份，结果是 {@code ClassFormatError}；
 * （2）把 {@code getstatic} 的 owner 写成 donor 自己：donor 只是个装字节的壳，表在原版类上，
 * 写错就是补丁后类第一次加载时 {@code NoSuchFieldError}；
 * （3）返回 {@code void} 或返回第一个入参：上游返回的是<b>第二个</b>入参（serializer），
 * 模组把这个返回值存进字段再用，返回 null 之后是 NPE。
 */
class ArgumentTypeInfosRegisterByClassTest {

    private static final String TARGET = "net/minecraft/class_2316";
    private static final String BY_CLASS = "field_10921";
    private static final String BY_CLASS_DESCRIPTOR = "Ljava/util/Map;";
    private static final String METHOD = "registerByClass";
    private static final String METHOD_DESCRIPTOR =
            "(Ljava/lang/Class;Lnet/minecraft/class_2314;)Lnet/minecraft/class_2314;";

    @Test
    void theDonorDeclaresOnlyTheMethodAndNoField() {
        Shape shape = read(donor());

        assertTrue(shape.methods.contains(METHOD + METHOD_DESCRIPTOR),
                "方法名与描述符必须与上游一致（参数两个、返回 ArgumentTypeInfo、static），"
                        + "否则模组按描述符找不到它，报的仍是 NoSuchMethodError：" + shape.methods);
        assertTrue(shape.fields.isEmpty(),
                "donor 不许声明任何字段：BY_CLASS 是原版已有的 private static final Map"
                        + "（" + BY_CLASS + "），再声明一份就是同名字段两份。实际字段：" + shape.fields);
    }

    @Test
    void theBodyPutsIntoTheVanillaTableAndReturnsTheSerializer() {
        Method method = method(donor(), METHOD + METHOD_DESCRIPTOR);

        assertEquals(List.of("GETSTATIC " + TARGET + "." + BY_CLASS + ":" + BY_CLASS_DESCRIPTOR,
                        "ALOAD_0", "ALOAD_1",
                        "INVOKEINTERFACE java/util/Map.put:(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;",
                        "POP", "ALOAD_1", "ARETURN"),
                method.instructions,
                "体必须是 BY_CLASS.put(clazz, serializer); return serializer;——上游字节是 "
                        + "getstatic ArgumentTypeInfos.BY_CLASS; aload_0; aload_1; invokeinterface Map.put; pop; "
                        + "aload_1; areturn。表在<b>原版类</b>上（owner 不许是 donor），返回的是第二个入参。"
                        + "实际指令：" + method.instructions);
    }

    @Test
    void theTableRowCarriesExactlyOneMemberOnTheVanillaClass() {
        List<ClassPatchAppender.Member> members = ForgeVanillaPatchTable.membersOf(TARGET);
        List<String> names = members.stream().map(ClassPatchAppender.Member::name).toList();

        assertEquals(1, members.size(), "这一行只补 registerByClass 一个成员（表字段原版就有）: " + names);
        assertEquals(METHOD, names.get(0), "补的必须是 registerByClass: " + names);

        // 落点必须是被补的那个类自己：owner 错、名字错，运行期都是 NoSuchFieldError / NoSuchMethodError
        Method method = method(donor(), METHOD + METHOD_DESCRIPTOR);
        assertTrue(method.instructions.contains("GETSTATIC " + TARGET + "." + BY_CLASS + ":" + BY_CLASS_DESCRIPTOR),
                "表字段的落点必须是 " + TARGET + "." + BY_CLASS + ":" + BY_CLASS_DESCRIPTOR
                        + "（原版类自己的字段）。实际：" + method.instructions);
    }

    private static byte[] donor() {
        byte[] bytes = ProgrammaticDonors.bytes(ProgrammaticDonors.ARGUMENT_TYPE_INFOS)
                .orElseThrow(() -> new AssertionError("donor 表里没有 ArgumentTypeInfos 这一条"));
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
                        if (opcode == Opcodes.ALOAD) {
                            method.instructions.add("ALOAD_" + slot);
                        }
                    }

                    @Override
                    public void visitFieldInsn(int opcode, String owner, String fieldName, String fieldDescriptor) {
                        method.instructions.add(opName(opcode) + " " + owner + "." + fieldName + ":" + fieldDescriptor);
                    }

                    @Override
                    public void visitMethodInsn(int opcode, String owner, String calledName, String calledDescriptor,
                            boolean isInterface) {
                        method.instructions.add(opName(opcode) + " " + owner + "." + calledName + ":"
                                + calledDescriptor);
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
            case Opcodes.GETSTATIC -> "GETSTATIC";
            case Opcodes.INVOKEINTERFACE -> "INVOKEINTERFACE";
            case Opcodes.POP -> "POP";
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

        Method(String key) {
            this.key = key;
        }
    }
}
