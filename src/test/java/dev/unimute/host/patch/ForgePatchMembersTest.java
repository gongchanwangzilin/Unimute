package dev.unimute.host.patch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.host.HostBridge;
import dev.unimute.host.StaticMemberPatch;
import dev.unimute.inject.patch.ForgeVanillaPatchTable;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 「往原版类里补成员」的胶水：表里的一行 → donor 的成员真的长到目标类上；donor 缺失时**带码拒绝**，不静默。
 *
 * <p><b>为什么这条必须存在。</b>表、追加器、机制三段都已就位，但此前彼此没有调用：{@code install} 零调用点、
 * {@code implements StaticMemberPatch} 零实现，于是 {@code Item#getEntityLifespan}、
 * {@code BlockStateBase#getExpDrop} 这些「模组按 Forge 接口编译、调用落在原版类上」的成员一个都不会长出来。
 * 那一档的症状是模组在链接期撞 {@code NoSuchMethodError}，报错指向模组自己——最贵的一种误归因。
 *
 * <p>夹具全合成：目标类是空的 {@code net/minecraft/class_29}，来源类是现场写的一份只带
 * {@code getPlayerDataFolder()Ljava/io/File;} 的类。不读真实原版 jar、不依赖 {@code D:/Minecraft/**}。
 */
class ForgePatchMembersTest {

    private static final String TARGET_INTERNAL = "net/minecraft/class_29";
    /** 表里 class_29 那一行写的 donor 内部名（带 {@code dev/unimute/patch/donor/} 前缀，不是平铺）。 */
    private static final String DONOR_INTERNAL = "dev/unimute/patch/donor/PlayerDataStoragePatchDonor";
    private static final String MEMBER = "getPlayerDataFolder";
    private static final String MEMBER_DESC = "()Ljava/io/File;";

    @AfterEach
    void clearInstalledTable() {
        StaticMemberPatch.install(List.of());
        // install() 会往缺口台账记一条（没带 donor）；静态台账跨用例共享，不清会让后续用例读到它。
        HostBridge.reset();
    }

    @Test
    void theTableRowReallyLandsTheDonorMemberOnTheTargetClass() {
        byte[] target = emptyTarget();
        byte[] donor = donorWithTheMember();
        ForgePatchMembers members = new ForgePatchMembers(internal -> internal.equals(DONOR_INTERNAL) ? donor : null);

        byte[] patched = members.patch(TARGET_INTERNAL, target);

        assertTrue(patched != target, "补完之后必须是一份新字节，否则定义下去的还是原样");
        assertTrue(methodsOf(patched).contains(MEMBER + MEMBER_DESC),
                "表里那一行声明的成员必须真的长在目标类上，实际方法表: " + methodsOf(patched));
        assertTrue(!methodsOf(target).contains(MEMBER + MEMBER_DESC),
                "原字节里本来没有这个成员——这正是要补它的理由（有的话补进去就是重复成员 = ClassFormatError）");
    }

    @Test
    void aMissingDonorIsRefusedWithTheCodeInsteadOfBeingSkipped() {
        ForgePatchMembers members = new ForgePatchMembers(internal -> null);

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> members.patch(TARGET_INTERNAL, emptyTarget()));

        assertTrue(refused.getMessage().contains(StaticMemberPatch.CLIENT_RENDER_TYPE_PATCH_ABSENT),
                "必须是这一枚码——「跳过但算成功」会让成员的缺失变成运行期 NoSuchMethodError，账算到模组头上: "
                        + refused.getMessage());
        assertTrue(refused.getMessage().contains("class_29"),
                "理由里必须点名是哪个类，否则读日志的人不知道缺的是哪一行: " + refused.getMessage());
    }

    @Test
    void targetClassesAreTheTablesTargetClassesVerbatim() {
        ForgePatchMembers members = new ForgePatchMembers(internal -> null);

        Set<String> expected = new LinkedHashSet<>(ForgeVanillaPatchTable.targetClasses());
        assertEquals(expected, members.targetClasses(),
                "覆盖面必须与表逐条一致：少一个类就是那个类的成员不会补，多一个类就是定义时会走空表");
    }

    @Test
    void withoutDonorArtifactsNothingIsInstalledAndTheLineSaysSo() {
        assertTrue(!ForgePatchMembers.donorsBundled(),
                "测试环境本来就没有 donor 产物；这条断言本身就是「判据是 provenance 清单在不在」的证据");

        String printed = captureOut(HostPatches::install);

        assertTrue(printed.contains("static-member-patch unavailable"),
                "没带 donor 时必须有一行说明，不许静默: " + printed);
        assertTrue(printed.contains("donors=absent"), "行里必须说清缺的是哪一段: " + printed);
        assertEquals(0, StaticMemberPatch.targetCount(),
                "没有 donor 就不装补丁（装了也只会在 patch 处带码拒绝，等于把启动打死）");
    }

    // ---------------------------------------------------------------- 夹具

    private static byte[] emptyTarget() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, TARGET_INTERNAL, null,
                "java/lang/Object", null);
        MethodVisitor constructor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        constructor.visitCode();
        constructor.visitVarInsn(Opcodes.ALOAD, 0);
        constructor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        constructor.visitInsn(Opcodes.RETURN);
        constructor.visitMaxs(1, 1);
        constructor.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 一份只带 {@code getPlayerDataFolder()Ljava/io/File;} 的来源类。 */
    private static byte[] donorWithTheMember() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, DONOR_INTERNAL, null,
                "java/lang/Object", null);
        MethodVisitor member = writer.visitMethod(Opcodes.ACC_PUBLIC, MEMBER, MEMBER_DESC, null, null);
        member.visitCode();
        member.visitInsn(Opcodes.ACONST_NULL);
        member.visitInsn(Opcodes.ARETURN);
        member.visitMaxs(1, 1);
        member.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static Set<String> methodsOf(byte[] bytes) {
        Set<String> methods = new LinkedHashSet<>();
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor, String signature,
                    String[] exceptions) {
                methods.add(name + descriptor);
                return null;
            }
        }, 0);
        return methods;
    }

    private static String captureOut(Runnable action) {
        PrintStream original = System.out;
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (PrintStream capture = new PrintStream(buffer, true, StandardCharsets.UTF_8)) {
            System.setOut(capture);
            action.run();
        } finally {
            System.setOut(original);
        }
        return buffer.toString(StandardCharsets.UTF_8);
    }
}
