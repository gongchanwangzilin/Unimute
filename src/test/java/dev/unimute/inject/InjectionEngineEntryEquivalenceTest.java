package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.unimute.inject.injectAt.TransformFixtures;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * 同一份输入，便捷入口与带 {@code strict} 的入口必须给出同一结论。
 *
 * <p>{@code InjectionEngine} 上并存几个入口，差的是两个数：下界（全局 {@code DEFAULT_REQUIRE} / 显式
 * {@code requiredCount} / 逐份 {@code MixinSource.defaultRequire}）与严格开关。只要便捷入口只是把这两个数
 * 固定住再委派，结论就不会分叉；一旦有人给它在内部另写一条判据，这里就会红。
 *
 * <p>比较的是台账的「状态 + 码 + 目标成员 + 明细」四项，不是为了比字符串好看：状态决定玩家看到「做了/没做」，
 * 码决定报表按什么聚合，明细是人话。任何一项不同都意味着两条路在讲两件事。
 */
class InjectionEngineEntryEquivalenceTest {

    private static final String HOST = TransformFixtures.HOST;
    private static final String SINK = "bench/Sink";
    private static final String SINK_CALL = "Lbench/Sink;mix()V";
    private static final String CALLBACK_INFO = "Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;";
    private static final String INJECT = "Lorg/spongepowered/asm/mixin/injection/Inject;";
    private static final String AT = "Lorg/spongepowered/asm/mixin/injection/At;";
    private static final String DESC = "Lorg/spongepowered/asm/mixin/injection/Desc;";

    /** 一条缺口声明 + 一条能落地的声明，保证台账里同时有 SKIPPED 与 APPLIED 两种行。 */
    private static InjectionEngine.MixinSource source(String className, int defaultRequire) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, className.replace('.', '/'), null, "java/lang/Object", null);
        AnnotationVisitor mixin = writer.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", true);
        AnnotationVisitor value = mixin.visitArray("value");
        value.visit(null, Type.getObjectType(HOST.replace('.', '/')));
        value.visitEnd();
        mixin.visitEnd();
        handler(writer, "onDesc", true);
        handler(writer, "onPlain", false);
        writer.visitEnd();
        return new InjectionEngine.MixinSource(className, writer.toByteArray(), defaultRequire);
    }

    private static void handler(ClassWriter writer, String name, boolean withDesc) {
        MethodVisitor visitor = writer.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, name, "(" + CALLBACK_INFO + ")V", null, null);
        visitor.visitCode();
        visitor.visitInsn(Opcodes.RETURN);
        visitor.visitMaxs(0, 1);
        AnnotationVisitor inject = visitor.visitAnnotation(INJECT, true);
        AnnotationVisitor method = inject.visitArray("method");
        method.visit(null, "run()V");
        method.visitEnd();
        AnnotationVisitor at = inject.visitAnnotation("at", AT);
        at.visit("value", "INVOKE");
        at.visit("target", SINK_CALL);
        if (withDesc) {
            AnnotationVisitor desc = at.visitAnnotation("desc", DESC);
            desc.visit("value", "ping");
            desc.visitEnd();
        }
        at.visitEnd();
        inject.visitEnd();
        visitor.visitEnd();
    }

    private static InjectionEngine.Targets targets() {
        return new InjectionEngine.Targets(
                Map.of(
                        HOST.replace('.', '/'),
                        TransformFixtures.host(
                                "run", "()V", TransformFixtures.repeatedCalls(SINK, "mix", "()V", 1))),
                Map.of());
    }

    /** 台账的「状态 + 码 + 目标成员 + 明细」：这四项相同才算同结论。 */
    private static List<String> rows(InjectionEngine.Outcome outcome) {
        return outcome.ledger().stream()
                .map(entry -> entry.status() + "|" + entry.code() + "|" + entry.targetMember() + "|" + entry.detail())
                .toList();
    }

    @Test
    void applyWithoutStrictMatchesTheExplicitZeroBound() {
        List<InjectionEngine.MixinSource> sources = List.of(source("bench.EntryMixin", 0));

        assertEquals(
                rows(InjectionEngine.apply(sources, targets(), 0, false)),
                rows(InjectionEngine.apply(sources, targets())),
                "便捷入口必须与显式下界 0、非严格的那条同结论");
    }

    @Test
    void applyPerSourceWithoutStrictMatchesTheExplicitFalse() {
        assertEquals(
                rows(InjectionEngine.applyPerSource(List.of(source("bench.EntryMixin", 2)), targets(), false)),
                rows(InjectionEngine.applyPerSource(List.of(source("bench.EntryMixin", 2)), targets())),
                "逐份入口的便捷签名必须与显式 false 的那条同结论");
    }
}
