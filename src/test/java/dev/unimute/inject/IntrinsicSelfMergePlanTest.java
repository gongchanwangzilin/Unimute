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
 * {@code @Inject(method = "本混入类自己的 @Intrinsic 成员")} 的解析用例。
 *
 * <p>两条用例的<b>唯一变量是合并条件</b>：同样是「裸名在宿主成员表里一条都展不开」，
 * 一条是本混入类会真的送出这个 {@code @Intrinsic} 成员（目标类当前没有它）→ 解析成功；
 * 一条同名裸名但本混入类不送出该成员 → 仍然 {@code TARGET_METHOD_ABSENT}。只有前一条就是单向偏置：
 * 那时「候选集被放宽了」与「判据对了」在用例上长得一模一样。
 *
 * <p>真实形态来自 lithium 的 {@code EntityShapeContextMixin}（{@code class_3727#getHeldItem}）：
 * 目标类没有 {@code ()Lclass_1799;} 这个成员，它是混入类自己声明的 {@code @Intrinsic} 成员，
 * 上游靠 MAIN 阶段先合并、再扫注入点，所以注入选择器能指到它。
 */
class IntrinsicSelfMergePlanTest {

    private static final String TARGET_CLASS = "net.minecraft.class_3727";
    private static final String TARGET_INTERNAL = "net/minecraft/class_3727";
    private static final String MIXIN_CLASS = "com.example.mixin.EntityShapeContextMixin";
    private static final String MIXIN_INTERNAL = "com/example/mixin/EntityShapeContextMixin";
    private static final String STACK = "Lnet/minecraft/class_1799;";
    private static final String CALLBACK = "Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable;";

    /** 混入类里那个同名成员的形态——唯一变量。 */
    private enum Member {
        /** 完全没有这个成员。 */
        ABSENT,
        /** 有同名方法，但不是 {@code @Intrinsic}（本混入类不会把它送进目标类）。 */
        PLAIN,
        /** {@code @Intrinsic}（displace 缺省 false）：目标类当前没有它 ⇒ 会真的合并。 */
        INTRINSIC,
        /** {@code @Intrinsic(displace = true)}：替换目标已有成员，归 {@code @Overwrite} 那条路，不算新增。 */
        DISPLACING
    }

    /** 目标类：与 L3 索引里的 class_3727 一致——没有任何 {@code ()Lclass_1799;} 成员。 */
    private static final TargetMethodInventory INVENTORY = TargetMethodInventory.of(Map.of(
            TARGET_CLASS,
            Set.of("a(Lnet/minecraft/class_1792;)Z", "b()Z",
                    "a(Lnet/minecraft/class_265;Lnet/minecraft/class_2338;Z)Z")));

    @Test
    void intrinsicMemberTheMixinWillMergeIsAValidBareNameTarget() {
        InjectionPlanResult result = parse(Member.INTRINSIC);

        List<InjectionPlan> plans =
                assertInstanceOf(InjectionPlanResult.Accepted.class, result, () -> "解析结果 " + result).plans();
        assertEquals(1, plans.size(), "裸名只在这个成员上命中，别的重载不存在");
        InjectionPlan plan = plans.get(0);
        assertEquals(TARGET_CLASS, plan.targetClass(), "落点是 @Mixin 声明的那个目标类：合并之后它才在那里");
        assertEquals("getHeldItem", plan.targetMethod());
        assertEquals("()" + STACK, plan.targetDescriptor(), "描述符取混入类自己那一份");
        assertEquals("getHeldItem", plan.selector(), "计划里保留制品原文（裸名）");
        assertTrue(plan.selfMergedMember(), "解析成功必须给计划打上自合并标记，归位阶段据此跳过宿主查找");
        assertTrue(((InjectionPlanResult.Accepted) result).rejections().isEmpty(),
                () -> "不该同时记拒绝：" + ((InjectionPlanResult.Accepted) result).rejections());
        assertTrue(((InjectionPlanResult.Accepted) result).gaps().isEmpty(),
                "自合并成员不是缺口：落地之后它不构成拒绝，记成缺口等于给自己发债");
    }

    @Test
    void sameBareNameWithoutAMemberTheMixinShipsStaysUnresolved() {
        InjectionRejection rejection = onlyRejection(parse(Member.PLAIN));

        assertEquals(InjectionRejectionCode.TARGET_METHOD_ABSENT, rejection.code(),
                "本混入类不送出这个成员时，裸名照旧 unresolved——判据不许退化成「裸名对上就算」");
        assertEquals(TARGET_CLASS, rejection.targetClass());
    }

    @Test
    void intrinsicWithDisplaceTrueReplacesAnExistingMemberAndIsNotSelfMerged() {
        InjectionRejection rejection = onlyRejection(parse(Member.DISPLACING));

        assertEquals(InjectionRejectionCode.TARGET_METHOD_ABSENT, rejection.code(),
                "displace=true 是替换目标已有成员（归 @Overwrite 那条路），不会新增成员，所以它不是候选");
    }

    @Test
    void missingMemberAltogetherStaysUnresolved() {
        assertEquals(InjectionRejectionCode.TARGET_METHOD_ABSENT, onlyRejection(parse(Member.ABSENT)).code());
    }

    /** 宿主成员表里能展开的裸名照旧走宿主那张表，不该被自合并标记污染。 */
    @Test
    void hostResolvedBareNameIsNotMarkedAsSelfMerged() {
        TargetMethodInventory withTarget = TargetMethodInventory.of(Map.of(
                TARGET_CLASS, Set.of("getHeldItem()" + STACK)));
        InjectionPlanResult result = new InjectionPlanParser().parse(mixin(Member.INTRINSIC), withTarget);

        List<InjectionPlan> plans = assertInstanceOf(InjectionPlanResult.Accepted.class, result).plans();
        InjectionPlan fromHost = plans.stream()
                .filter(plan -> plan.targetDescriptor().equals("()" + STACK) && !plan.selfMergedMember())
                .findFirst()
                .orElseThrow(() -> new AssertionError("宿主里已有该成员时应由宿主那张表展开: " + plans));
        assertEquals(TARGET_CLASS, fromHost.targetClass());
        assertTrue(plans.stream().noneMatch(InjectionPlan::selfMergedMember),
                "目标类已经有这个成员 ⇒ 上游 mergeIntrinsic 会跳过（displace=false），它不新增，也就不是候选");
    }

    private static InjectionPlanResult parse(Member member) {
        return new InjectionPlanParser().parse(mixin(member), INVENTORY);
    }

    private static InjectionRejection onlyRejection(InjectionPlanResult result) {
        List<InjectionRejection> rejections =
                assertInstanceOf(InjectionPlanResult.Rejected.class, result, () -> "解析结果 " + result).rejections();
        assertEquals(1, rejections.size(), () -> "只该有一条拒绝：" + rejections);
        return rejections.get(0);
    }

    /** 合成的混入类字节：{@code @Mixin(class_3727)} + 一个 {@code @Inject} 处理器 + 形态可控的同名成员。 */
    private static byte[] mixin(Member member) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, MIXIN_INTERNAL, null, "java/lang/Object", null);

        AnnotationVisitor mixin = writer.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", true);
        AnnotationVisitor targets = mixin.visitArray("value");
        targets.visit(null, Type.getObjectType(TARGET_INTERNAL));
        targets.visitEnd();
        mixin.visitEnd();

        if (member != Member.ABSENT) {
            MethodVisitor declared = writer.visitMethod(Opcodes.ACC_PUBLIC, "getHeldItem", "()" + STACK, null, null);
            declared.visitCode();
            declared.visitInsn(Opcodes.ACONST_NULL);
            declared.visitInsn(Opcodes.ARETURN);
            declared.visitMaxs(1, 1);
            if (member == Member.INTRINSIC || member == Member.DISPLACING) {
                AnnotationVisitor intrinsic =
                        declared.visitAnnotation("Lorg/spongepowered/asm/mixin/Intrinsic;", true);
                if (member == Member.DISPLACING) {
                    intrinsic.visit("displace", Boolean.TRUE);
                }
                intrinsic.visitEnd();
            }
            declared.visitEnd();
        }

        MethodVisitor handler = writer.visitMethod(Opcodes.ACC_PRIVATE, "initHeldItem", "(" + CALLBACK + ")V", null,
                null);
        handler.visitCode();
        handler.visitInsn(Opcodes.RETURN);
        handler.visitMaxs(0, 2);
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
}
