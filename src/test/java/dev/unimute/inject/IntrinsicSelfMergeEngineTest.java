package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * 端到端：{@code @Inject(method = "本混入类自己的 @Intrinsic 成员")} 必须在完整引擎里真的落到字节码上。
 *
 * <p>为什么这条用例必须存在：解析期与仲裁期放行之后，如果合入那一步不把 {@code @Intrinsic} 成员写进宿主，
 * 改写期会在 {@code HostScan.method(...)} 处报 {@code TARGET_METHOD_ABSENT_IN_CLASS}——拒绝只是从解析期挪到了
 * 改写期，{@code APPLIED} 一行都不会涨。计划层的用例看不见这件事，只有跑完整引擎并回读宿主成员表才看得见。
 *
 * <p>形状取自 lithium 的 {@code EntityShapeContextMixin}：目标类原本<b>没有</b>这个成员，成员是混入类自己
 * 声明的 {@code @Intrinsic}；方法体用 void 代替真实返回类型，其余逐项同形。
 */
class IntrinsicSelfMergeEngineTest {

    private static final String HOST_INTERNAL = "bench/Host";
    private static final String MIXIN_CLASS = "com.example.mixin.EntityShapeContextMixin";
    private static final String MIXIN_INTERNAL = "com/example/mixin/EntityShapeContextMixin";
    private static final String CALLBACK = "Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;";

    @Test
    void selfMergedIntrinsicMemberIsWrittenIntoTheHostAndTheInjectionLands() {
        InjectionEngine.Outcome outcome = InjectionEngine.apply(
                List.of(new InjectionEngine.MixinSource(MIXIN_CLASS, mixin())), Map.of(HOST_INTERNAL, host()));

        List<InjectionEngine.LedgerEntry> applied = outcome.of(InjectionEngine.Status.APPLIED);
        assertEquals(1, applied.size(), () -> "台账：" + outcome.ledger());
        InjectionEngine.LedgerEntry entry = applied.get(0);
        assertEquals("getHeldItem()V", entry.targetMember(),
                "落点必须是合入的那份成员：名字与描述符取混入类自己的");
        assertTrue(entry.detail().contains("self-merged intrinsic member"), () -> "台账说明：" + entry.detail());
        assertTrue(outcome.complete(), () -> "不该再有 LOCATED/REFUSED：" + outcome.ledger());

        byte[] transformed = outcome.transformedClasses().get(HOST_INTERNAL);
        assertNotNull(transformed, "写入成功必须带回改写后的宿主字节");
        Map<String, List<String>> calls = callsOf(transformed);
        assertTrue(calls.containsKey("getHeldItem()V"),
                () -> "@Intrinsic 成员没有真的写进宿主，改写期会以 TARGET_METHOD_ABSENT_IN_CLASS 拒绝：" + calls);
        assertTrue(calls.get("getHeldItem()V").stream().anyMatch(call -> call.contains("initHeldItem")),
                () -> "注入没有真的插进合入的那份方法：" + calls.get("getHeldItem()V"));
    }

    /** 宿主：普通的类，<b>没有</b> getHeldItem —— 与 class_3727 那一格一致。 */
    private static byte[] host() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, HOST_INTERNAL, null, "java/lang/Object", null);
        MethodVisitor init = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(0, 0);
        init.visitEnd();
        MethodVisitor tick = writer.visitMethod(Opcodes.ACC_PUBLIC, "tick", "()V", null, null);
        tick.visitCode();
        tick.visitInsn(Opcodes.RETURN);
        tick.visitMaxs(0, 0);
        tick.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 混入类：{@code @Mixin(Host)} + 自己的 {@code @Intrinsic} 成员 + 指它的裸名 {@code @Inject}。 */
    private static byte[] mixin() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, MIXIN_INTERNAL, null, "java/lang/Object", null);
        AnnotationVisitor mixin = writer.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", true);
        AnnotationVisitor targets = mixin.visitArray("value");
        targets.visit(null, Type.getObjectType(HOST_INTERNAL));
        targets.visitEnd();
        mixin.visitEnd();

        MethodVisitor intrinsic = writer.visitMethod(Opcodes.ACC_PUBLIC, "getHeldItem", "()V", null, null);
        intrinsic.visitCode();
        intrinsic.visitInsn(Opcodes.RETURN);
        intrinsic.visitMaxs(0, 0);
        intrinsic.visitAnnotation("Lorg/spongepowered/asm/mixin/Intrinsic;", true).visitEnd();
        intrinsic.visitEnd();

        MethodVisitor handler =
                writer.visitMethod(Opcodes.ACC_PRIVATE, "initHeldItem", "(" + CALLBACK + ")V", null, null);
        handler.visitCode();
        handler.visitInsn(Opcodes.RETURN);
        handler.visitMaxs(0, 0);
        AnnotationVisitor inject = handler.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Inject;", true);
        AnnotationVisitor selectors = inject.visitArray("method");
        selectors.visit(null, "getHeldItem");
        selectors.visitEnd();
        AnnotationVisitor at = inject.visitAnnotation("at", "Lorg/spongepowered/asm/mixin/injection/At;");
        at.visit("value", "HEAD");
        at.visitEnd();
        inject.visitEnd();
        handler.visitEnd();

        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 成员 → 它发出的方法调用：用来看见注入是不是真的写进了那一份方法体。 */
    private static Map<String, List<String>> callsOf(byte[] bytes) {
        Map<String, List<String>> found = new LinkedHashMap<>();
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(
                    int access, String name, String descriptor, String signature, String[] exceptions) {
                List<String> calls = new ArrayList<>();
                found.put(name + descriptor, calls);
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitMethodInsn(
                            int opcode, String owner, String called, String calledDescriptor, boolean isInterface) {
                        calls.add(owner + "#" + called + calledDescriptor);
                    }
                };
            }
        }, 0);
        return found;
    }
}
