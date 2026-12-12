package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * 多目标 {@code @Mixin(value = {A, B})} 上的缺口行：{@code targetClass} 是台账里唯一的归属槽
 * （{@code owner} 由它算出来），所以一条缺口只能属于一个目标类。
 *
 * <p>此前的形态是 {@code ParseContext#soleTargetOrEmpty()}：多目标时它返回空串，于是这条债的
 * {@code owner} 变成 {@code unresolved}——账上有内容，读的人却对不上是哪个类。把两个目标拼成
 * {@code "A,B"} 同样读不出来（那是两个类名，不是一个），所以形态定成<b>每个目标一行</b>：
 * 同一份声明、同一份选择器，目标类各自一行，报表按 {@code targetClass} 分组。
 *
 * <p>两条边界，唯一变量是目标个数：单目标时逐字不变（仍是一行、{@code targetClass} 是那个类）；
 * 多目标时行数等于目标个数，且每一行的 {@code targetClass} 都非空。
 */
class MultiTargetGapTest {

    private static final String MIXIN = "Lorg/spongepowered/asm/mixin/Mixin;";
    private static final String INJECT = "Lorg/spongepowered/asm/mixin/injection/Inject;";
    private static final String AT = "Lorg/spongepowered/asm/mixin/injection/At;";
    private static final String DESC = "Lorg/spongepowered/asm/mixin/injection/Desc;";
    private static final String CALLBACK_INFO =
            "Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;";

    private static final String HOST = "bench.Host";
    private static final String OTHER = "bench.Other";

    /** 两个目标都在清单里：目标缺席会被判成「类不存在」而整类拒绝，那时测的就不是缺口行的形状了。 */
    private static final TargetMethodInventory INVENTORY =
            TargetMethodInventory.of(Map.of(HOST, Set.of("call()V"), OTHER, Set.of("call()V")));
    private static final String SINK_PING = "Lbench/Sink;ping()V";

    @Test
    void singleTargetDescGapKeepsTheOnlyTarget() {
        InjectionPlanResult.Accepted accepted = parse(mixin("com.example.mixin.OneTarget", List.of(HOST), true));

        assertEquals(List.of(HOST), targetsOf(accepted), accepted.gaps().toString());
    }

    @Test
    void multiTargetDescGapYieldsOneRowPerTarget() {
        InjectionPlanResult.Accepted accepted =
                parse(mixin("com.example.mixin.TwoTargets", List.of(HOST, OTHER), true));

        assertEquals(List.of(), accepted.rejections(), "desc 是上游正式元素，不许把整类判成拒绝");
        assertEquals(Set.of(HOST, OTHER), Set.copyOf(targetsOf(accepted)),
                "每个目标一行、各自点名，不许拼成 A,B: " + accepted.gaps());
        assertEquals(2, accepted.gaps().size(), accepted.gaps().toString());
        for (SelectorGap gap : accepted.gaps()) {
            assertFalse(gap.targetClass().isEmpty(), "多目标下的缺口行读不出归属: " + gap.summary());
            assertTrue(gap.reason().contains("at.desc（上游 0.8.5 元素）本骨架未实现"), gap.reason());
        }
    }

    @Test
    void multiTargetSelectorShapeGapYieldsOneRowPerTarget() {
        InjectionPlanResult.Accepted accepted =
                parse(mixin("com.example.mixin.TwoTargetsShape", List.of(HOST, OTHER), false));

        assertEquals(List.of(), accepted.rejections(), accepted.rejections().toString());
        assertEquals(Set.of(HOST, OTHER), Set.copyOf(targetsOf(accepted)), accepted.gaps().toString());
        assertEquals(2, accepted.gaps().size(), accepted.gaps().toString());
        assertEquals(List.of(LedgerCodes.SELECTOR_SHAPE_UNIMPLEMENTED),
                accepted.gaps().stream().map(SelectorGap::code).distinct().toList(),
                accepted.gaps().toString());
    }

    private static InjectionPlanResult.Accepted parse(byte[] bytes) {
        return assertInstanceOf(InjectionPlanResult.Accepted.class,
                new InjectionPlanParser().parse(bytes, INVENTORY), "缺口不该把整类判成拒绝");
    }

    private static List<String> targetsOf(InjectionPlanResult.Accepted accepted) {
        return accepted.gaps().stream().map(SelectorGap::targetClass).toList();
    }

    /**
     * 一个 {@code @Mixin(value = targets)} 类、一个 {@code @Inject} 处理器。
     * {@code withDesc} 为真时写 {@code @At(desc = @Desc("ping"))}（缺口来自「我们没实现这一维」），
     * 否则写量词选择器 {@code call*}（缺口来自「我们只解释精确选择器与裸名」）。
     */
    private static byte[] mixin(String className, List<String> targets, boolean withDesc) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, className.replace('.', '/'), null, "java/lang/Object", null);
        AnnotationVisitor mixin = writer.visitAnnotation(MIXIN, true);
        AnnotationVisitor value = mixin.visitArray("value");
        for (String target : targets) {
            value.visit(null, Type.getObjectType(target.replace('.', '/')));
        }
        value.visitEnd();
        mixin.visitEnd();

        MethodVisitor visitor = writer.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "onCall", "(" + CALLBACK_INFO + ")V", null, null);
        visitor.visitCode();
        visitor.visitInsn(Opcodes.RETURN);
        visitor.visitMaxs(0, 1);
        AnnotationVisitor inject = visitor.visitAnnotation(INJECT, true);
        AnnotationVisitor method = inject.visitArray("method");
        method.visit(null, withDesc ? "call()V" : "call*");
        method.visitEnd();
        AnnotationVisitor at = inject.visitAnnotation("at", AT);
        at.visit("value", "INVOKE");
        at.visit("target", SINK_PING);
        if (withDesc) {
            AnnotationVisitor desc = at.visitAnnotation("desc", DESC);
            desc.visit("value", "ping");
            desc.visitEnd();
        }
        at.visitEnd();
        inject.visitEnd();
        visitor.visitEnd();

        writer.visitEnd();
        return writer.toByteArray();
    }
}
