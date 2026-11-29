package dev.unimute.inject.arg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * {@code @ModifyVariable at = @At("CONSTANT", args = {...})}：语料里真实存在的那种写法
 * （Botania {@code LevelRendererMixin#makeSunBigger} 用 {@code args = [floatValue=30.0]}）。
 *
 * <p>判据：{@code args} 必须恰好一个判别式（上游 {@code BeforeConstant(InjectionPointData)}，一个都没有或
 * 不止一个都是硬失败），查询落在<b>那条常量指令</b>上；slice 端点支持 CONSTANT 且 from/to 对称。
 */
class ModifyVariableConstantTest {

    private static final String HOST = "com.example.host.LevelRenderer";
    private static final String MIXIN = "com.example.mixin.LevelRendererMixin";
    private static final String MODIFY_VARIABLE = "Lorg/spongepowered/asm/mixin/injection/ModifyVariable;";
    private static final String AT = "Lorg/spongepowered/asm/mixin/injection/At;";
    private static final String SLICE = "Lorg/spongepowered/asm/mixin/injection/Slice;";

    /**
     * 宿主 {@code renderSky(F)F}：
     * <pre>
     * 0 fload 1
     * 1 ldc 30.0f
     * 2 fmul
     * 3 freturn
     * </pre>
     */
    private static byte[] host() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, HOST.replace('.', '/'), null, "java/lang/Object", null);
        MethodVisitor method = writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "renderSky",
                "(F)F", null, null);
        method.visitCode();
        org.objectweb.asm.Label start = new org.objectweb.asm.Label();
        org.objectweb.asm.Label end = new org.objectweb.asm.Label();
        method.visitLabel(start);
        method.visitVarInsn(Opcodes.FLOAD, 0);
        method.visitLdcInsn(30.0f);
        method.visitInsn(Opcodes.FMUL);
        method.visitLabel(end);
        method.visitInsn(Opcodes.FRETURN);
        // 真实宿主类都有 LocalVariableTable：@ModifyVariable 的隐式变量判别器靠它证明「捕获的是哪一个变量」。
        method.visitLocalVariable("scale", "F", null, start, end, 0);
        method.visitMaxs(0, 0);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** {@code @ModifyVariable(method = renderSky(F)F, at = @At(value = CONSTANT, args = {...}), ordinal = n)}。 */
    private static byte[] mixin(List<String> args, Integer ordinal, List<String> sliceToArgs) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, MIXIN.replace('.', '/'), null, "java/lang/Object", null);
        AnnotationVisitor mixinAnnotation = writer.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", true);
        AnnotationVisitor targets = mixinAnnotation.visitArray("value");
        targets.visit(null, Type.getObjectType(HOST.replace('.', '/')));
        targets.visitEnd();
        mixinAnnotation.visitEnd();

        MethodVisitor handler = writer.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "onScale", "(F)F",
                null, null);
        handler.visitCode();
        handler.visitVarInsn(Opcodes.FLOAD, 0);
        handler.visitInsn(Opcodes.FRETURN);
        handler.visitMaxs(0, 0);
        AnnotationVisitor annotation = handler.visitAnnotation(MODIFY_VARIABLE, true);
        AnnotationVisitor methods = annotation.visitArray("method");
        methods.visit(null, "renderSky(F)F");
        methods.visitEnd();
        if (sliceToArgs != null) {
            AnnotationVisitor slice = annotation.visitAnnotation("slice", SLICE);
            AnnotationVisitor from = slice.visitAnnotation("from", AT);
            from.visit("value", "HEAD");
            from.visitEnd();
            AnnotationVisitor to = slice.visitAnnotation("to", AT);
            to.visit("value", "CONSTANT");
            AnnotationVisitor toArgs = to.visitArray("args");
            sliceToArgs.forEach(argument -> toArgs.visit(null, argument));
            toArgs.visitEnd();
            to.visitEnd();
            slice.visitEnd();
        }
        AnnotationVisitor at = annotation.visitAnnotation("at", AT);
        at.visit("value", "CONSTANT");
        if (!args.isEmpty()) {
            AnnotationVisitor argumentArray = at.visitArray("args");
            for (String argument : args) {
                argumentArray.visit(null, argument);
            }
            argumentArray.visitEnd();
        }
        if (ordinal != null) {
            at.visit("ordinal", ordinal);
        }
        at.visitEnd();
        annotation.visitEnd();
        handler.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** {@code @At("HEAD")} 上写 args。 */
    private static byte[] headWithArgs(List<String> args) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, MIXIN.replace('.', '/'), null, "java/lang/Object", null);
        AnnotationVisitor mixinAnnotation = writer.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", true);
        AnnotationVisitor targets = mixinAnnotation.visitArray("value");
        targets.visit(null, Type.getObjectType(HOST.replace('.', '/')));
        targets.visitEnd();
        mixinAnnotation.visitEnd();
        MethodVisitor handler = writer.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "onScale", "(F)F",
                null, null);
        handler.visitCode();
        handler.visitVarInsn(Opcodes.FLOAD, 0);
        handler.visitInsn(Opcodes.FRETURN);
        handler.visitMaxs(0, 0);
        AnnotationVisitor annotation = handler.visitAnnotation(MODIFY_VARIABLE, true);
        AnnotationVisitor methods = annotation.visitArray("method");
        methods.visit(null, "renderSky(F)F");
        methods.visitEnd();
        AnnotationVisitor at = annotation.visitAnnotation("at", AT);
        at.visit("value", "HEAD");
        AnnotationVisitor argumentArray = at.visitArray("args");
        for (String argument : args) {
            argumentArray.visit(null, argument);
        }
        argumentArray.visitEnd();
        at.visitEnd();
        annotation.visitEnd();
        handler.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static ArgPlan plan(byte[] mixinBytes) {
        ArgParseResult result = new ArgInjectionParser().parse(mixinBytes);
        return assertInstanceOf(ArgParseResult.Accepted.class, result).plans().get(0);
    }

    private static List<ArgRefusalCode> parseCodes(byte[] mixinBytes) {
        ArgParseResult result = new ArgInjectionParser().parse(mixinBytes);
        return assertInstanceOf(ArgParseResult.Rejected.class, result).refusals().stream()
                .map(ArgRefusal::code)
                .toList();
    }

    @Test
    void floatDiscriminatorCarriesTheConstantAndResolvesToTheLdcInstruction() {
        ArgPlan plan = plan(mixin(List.of("floatValue=30.0"), null, null));

        assertEquals(dev.unimute.inject.AtKind.CONSTANT, plan.at().kind());
        assertTrue(plan.at().constant().isPresent(), plan.at().describe());
        assertEquals("FLOAT=30.0", plan.at().constant().orElseThrow().describe());

        ArgResolveResult resolved = new ArgPointResolver().resolve(plan, host());
        ArgPoint point = assertInstanceOf(ArgResolveResult.Resolved.class, resolved).points().get(0);
        assertEquals(1, point.instructionIndex(), "落点必须是 ldc 30.0f 那一条：" + point.match());
        assertTrue(point.match().contains("LDC"), point.match());
    }

    @Test
    void ordinalSelectsAmongSeveralMatchingConstants() {
        ArgPlan plan = plan(mixin(List.of("floatValue=30.0"), 1, null));

        List<ArgRefusal> refusals = assertInstanceOf(ArgResolveResult.Refused.class,
                new ArgPointResolver().resolve(plan, host())).refusals();
        assertEquals(List.of(ArgRefusalCode.POINT_ORDINAL_OUT_OF_RANGE),
                refusals.stream().map(ArgRefusal::code).toList(),
                "宿主里只有一条 floatValue=30.0，ordinal=1 越界要带码拒绝而不是静默少做");
    }

    @Test
    void sliceEndpointConstantIsCarriedOnTheToEndpoint() {
        ArgPlan plan = plan(mixin(List.of("floatValue=30.0"), null, List.of("floatValue=30.0")));

        assertTrue(plan.slice().to().constant().isPresent(), plan.slice().describe());
        assertEquals("FLOAT=30.0", plan.slice().to().constant().orElseThrow().describe());
        ArgResolveResult resolved = new ArgPointResolver().resolve(plan, host());
        ArgPoint point = assertInstanceOf(ArgResolveResult.Resolved.class, resolved).points().get(0);
        assertEquals(1, point.instructionIndex(), point.match());
    }

    @Test
    void missingDiscriminatorIsRefusedInsteadOfMatchingEveryConstant() {
        assertEquals(List.of(ArgRefusalCode.AT_CONSTANT_DISCRIMINATOR_MISSING),
                parseCodes(mixin(List.of(), null, null)));
    }

    @Test
    void twoDiscriminatorsAreRefusedLikeUpstream() {
        assertEquals(List.of(ArgRefusalCode.AT_CONSTANT_DISCRIMINATOR_CONFLICT),
                parseCodes(mixin(List.of("floatValue=30.0", "intValue=1"), null, null)));
    }

    @Test
    void expandZeroConditionsIsRefusedInsteadOfBeingIgnored() {
        assertEquals(List.of(ArgRefusalCode.AT_CONSTANT_ZERO_CONDITION_UNSUPPORTED),
                parseCodes(mixin(List.of("intValue=0", "expandZeroConditions=LESS_THAN"), null, null)));
    }

    @Test
    void argsOnHeadAreRefusedInsteadOfBeingIgnored() {
        assertEquals(List.of(ArgRefusalCode.AT_ELEMENT_UNSUPPORTED),
                parseCodes(headWithArgs(List.of("floatValue=30.0"))));
    }
}
