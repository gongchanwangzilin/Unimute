package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.inject.arg.ArgGap;
import dev.unimute.inject.arg.ArgGapCode;
import dev.unimute.inject.arg.ArgInjectionParser;
import dev.unimute.inject.arg.ArgParseResult;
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
 * {@code @At(desc = @Desc(...))} 是上游 0.8.5 的正式元素（真实 {@code mixin-0.8.5.jar} 里
 * {@code org.spongepowered.asm.mixin.injection.At} 声明 {@code Desc desc() default @Desc("")}，
 * {@code Desc} 带 owner/value/ret/args/min/max），我们没实现这一维。
 *
 * <p>两条边界各由一组用例钉住，唯一变量是「写不写 desc」：
 *
 * <ul>
 *   <li>写了：这条声明<b>不注入</b>并记一条缺口（{@code AT_ELEMENT_UNSUPPORTED}），<b>不是拒绝</b>——
 *       同一类的其余声明照常出计划；丢掉 desc 这个约束会把落点放大到同族全部指令上，
 *       字节码被改在没人要求的位置而日志里一切正常，那比拒绝贵得多；</li>
 *   <li>没写（或写的是缺省 {@code @Desc("")}）：行为逐字不变。</li>
 * </ul>
 *
 * <p>两条路径各一组：{@code @Inject} 一族走 {@link AtReader}，{@code @ModifyArg} 一族走
 * {@code ArgInjectionParser} 自己的元素白名单。两处各一份白名单是既有形态，所以两处都要有用例。
 */
class AtDescGapTest {

    private static final String MIXIN = "Lorg/spongepowered/asm/mixin/Mixin;";
    private static final String INJECT = "Lorg/spongepowered/asm/mixin/injection/Inject;";
    private static final String MODIFY_ARG = "Lorg/spongepowered/asm/mixin/injection/ModifyArg;";
    private static final String AT = "Lorg/spongepowered/asm/mixin/injection/At;";
    private static final String DESC = "Lorg/spongepowered/asm/mixin/injection/Desc;";
    private static final String CALLBACK_INFO =
            "Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;";

    private static final String HOST = "bench/Host";

    /**
     * 空清单不等于「不核对」：清单里没有这个类，精确选择器就会被判成目标方法不存在而整类被拒——
     * 那是夹具替产品做了决定，不是产品行为。宿主方法 {@code call()V} 必须在清单里。
     */
    private static final TargetMethodInventory HOST_INVENTORY =
            TargetMethodInventory.of(Map.of("bench.Host", Set.of("call()V")));
    private static final String SINK_PING = "Lbench/Sink;ping()V";

    @Test
    void injectWithDescIsAGapAndTheOtherDeclarationOfTheSameClassStillPlans() {
        byte[] bytes = injectMixin("com.example.mixin.DescMixin", true);

        InjectionPlanResult.Accepted accepted = assertInstanceOf(InjectionPlanResult.Accepted.class,
                new InjectionPlanParser().parse(bytes, HOST_INVENTORY),
                "desc 是上游正式元素，不许把整类判成拒绝");

        assertEquals(List.of(), accepted.rejections(), "desc 是上游正式元素，不许判成模组写错");
        assertEquals(List.of(LedgerCodes.AT_ELEMENT_UNSUPPORTED),
                accepted.gaps().stream().map(SelectorGap::code).toList(), accepted.gaps().toString());
        SelectorGap gap = accepted.gaps().get(0);
        assertEquals("onDesc(" + CALLBACK_INFO + ")V", gap.handlerMember());
        assertTrue(gap.selector().contains("ping"), gap.selector());
        // 复用 AT_ELEMENT_UNSUPPORTED（新起一枚码要走 L1 登记）就必须在 detail 里点名是哪一维：
        // 按码聚合时 desc 混进「未解释元素」那一堆，读的人分不出「我们没实现 at.desc」与
        // 「模组写了个我们不认识的键」——这两件事的归属完全不同。
        assertTrue(gap.reason().contains("at.desc（上游 0.8.5 元素）本骨架未实现"),
                "缺口理由必须点名 at.desc 这一维: " + gap.reason());
        assertEquals(1, accepted.plans().size(), accepted.plans().toString());
    }

    @Test
    void injectWithoutDescIsUnchanged() {
        byte[] bytes = injectMixin("com.example.mixin.PlainMixin", false);

        InjectionPlanResult.Accepted accepted = assertInstanceOf(InjectionPlanResult.Accepted.class,
                new InjectionPlanParser().parse(bytes, HOST_INVENTORY),
                "不写 desc 时整类照常成立");

        assertEquals(List.of(), accepted.gaps());
        assertEquals(List.of(), accepted.rejections());
        assertEquals(2, accepted.plans().size(), accepted.plans().toString());
    }

    @Test
    void modifyArgWithDescIsAGapAndTheOtherDeclarationOfTheSameClassStillPlans() {
        byte[] bytes = argMixin("com.example.mixin.DescArgMixin", true);

        ArgParseResult.Accepted accepted = assertInstanceOf(ArgParseResult.Accepted.class,
                new ArgInjectionParser().parse(bytes), "desc 是上游正式元素，不许把整类判成拒绝");

        assertEquals(List.of(ArgGapCode.AT_ELEMENT_UNSUPPORTED),
                accepted.gaps().stream().map(ArgGap::code).toList(), accepted.gaps().toString());
        assertTrue(accepted.gaps().get(0).reason().contains("at.desc（上游 0.8.5 元素）本骨架未实现"),
                "缺口理由必须点名 at.desc 这一维: " + accepted.gaps().get(0).reason());
        assertEquals(1, accepted.plans().size(), accepted.plans().toString());
    }

    @Test
    void modifyArgWithoutDescIsUnchanged() {
        byte[] bytes = argMixin("com.example.mixin.PlainArgMixin", false);

        ArgParseResult.Accepted accepted = assertInstanceOf(ArgParseResult.Accepted.class,
                new ArgInjectionParser().parse(bytes), "不写 desc 时整类照常成立");

        assertEquals(List.of(), accepted.gaps());
        assertEquals(2, accepted.plans().size(), accepted.plans().toString());
    }

    /** 一个 {@code @Mixin(bench.Host)} 类，两个 {@code @Inject} 处理器；{@code withDesc} 只作用于第一个。 */
    private static byte[] injectMixin(String className, boolean withDesc) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, className.replace('.', '/'), null, "java/lang/Object", null);
        AnnotationVisitor mixin = writer.visitAnnotation(MIXIN, true);
        AnnotationVisitor value = mixin.visitArray("value");
        value.visit(null, Type.getObjectType(HOST));
        value.visitEnd();
        mixin.visitEnd();
        injectHandler(writer, "onDesc", withDesc);
        injectHandler(writer, "onPlain", false);
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static void injectHandler(ClassWriter writer, String name, boolean withDesc) {
        MethodVisitor visitor = writer.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, name, "(" + CALLBACK_INFO + ")V", null, null);
        visitor.visitCode();
        visitor.visitInsn(Opcodes.RETURN);
        visitor.visitMaxs(0, 1);
        AnnotationVisitor inject = visitor.visitAnnotation(INJECT, true);
        AnnotationVisitor method = inject.visitArray("method");
        method.visit(null, "call()V");
        method.visitEnd();
        AnnotationVisitor at = inject.visitAnnotation("at", AT);
        at.visit("value", "INVOKE");
        at.visit("target", SINK_PING);
        writeDesc(at, withDesc);
        at.visitEnd();
        inject.visitEnd();
        visitor.visitEnd();
    }

    /** 一个 {@code @Mixin(targets = bench.Host)} 类，两个 {@code @ModifyArg} 处理器；{@code withDesc} 只作用于第一个。 */
    private static byte[] argMixin(String className, boolean withDesc) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, className.replace('.', '/'), null, "java/lang/Object", null);
        AnnotationVisitor mixin = writer.visitAnnotation(MIXIN, true);
        AnnotationVisitor targets = mixin.visitArray("targets");
        targets.visit(null, "bench.Host");
        targets.visitEnd();
        mixin.visitEnd();
        argHandler(writer, "onDesc", withDesc);
        argHandler(writer, "onPlain", false);
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static void argHandler(ClassWriter writer, String name, boolean withDesc) {
        MethodVisitor visitor =
                writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, name, "(I)I", null, null);
        visitor.visitCode();
        visitor.visitVarInsn(Opcodes.ILOAD, 0);
        visitor.visitInsn(Opcodes.IRETURN);
        visitor.visitMaxs(1, 1);
        AnnotationVisitor modifyArg = visitor.visitAnnotation(MODIFY_ARG, true);
        AnnotationVisitor method = modifyArg.visitArray("method");
        method.visit(null, "call()V");
        method.visitEnd();
        modifyArg.visit("index", 0);
        AnnotationVisitor at = modifyArg.visitAnnotation("at", AT);
        at.visit("value", "INVOKE");
        at.visit("target", SINK_PING);
        writeDesc(at, withDesc);
        at.visitEnd();
        modifyArg.visitEnd();
        visitor.visitEnd();
    }

    private static void writeDesc(AnnotationVisitor at, boolean withDesc) {
        if (!withDesc) {
            return;
        }
        AnnotationVisitor desc = at.visitAnnotation("desc", DESC);
        desc.visit("value", "ping");
        desc.visitEnd();
    }
}
