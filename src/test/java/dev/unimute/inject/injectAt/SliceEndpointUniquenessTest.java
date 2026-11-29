package dev.unimute.inject.injectAt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.inject.AtKind;
import dev.unimute.inject.InjectionKind;
import dev.unimute.inject.InjectionPlan;
import dev.unimute.inject.InjectionPoint;
import dev.unimute.inject.SourceRef;
import dev.unimute.inject.arg.ArgAt;
import dev.unimute.inject.arg.MemberRef;
import dev.unimute.inject.arg.Slice;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;

/**
 * {@code @Slice} 端点的三态：唯一命中（落地）、多候选（拒绝且列全）、零候选（拒绝）。
 *
 * <p>方法的指令序列是 {@code alpha(); beta(); alpha(); beta(); RETURN}，所以三个端点情形可以同时构造出来：
 * {@code from=alpha} 有多条候选，{@code from=beta ordinal=0} 唯一，{@code from=gamma} 一条都没有。
 * 多候选必须拒绝——注入到错误的一段比不注入更危险，而且看起来是成功的。
 */
class SliceEndpointUniquenessTest {

    private static final String SINK = "bench/Sink";

    private static byte[] host() {
        return TransformFixtures.classFile(TransformFixtures.HOST, "java/lang/Object", List.of(),
                List.of(new TransformFixtures.MethodSpec("run", "()V",
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, visitor -> {
                            visitor.visitMethodInsn(Opcodes.INVOKESTATIC, SINK, "alpha", "()V", false);
                            visitor.visitMethodInsn(Opcodes.INVOKESTATIC, SINK, "beta", "()V", false);
                            visitor.visitMethodInsn(Opcodes.INVOKESTATIC, SINK, "alpha", "()V", false);
                            visitor.visitMethodInsn(Opcodes.INVOKESTATIC, SINK, "beta", "()V", false);
                            visitor.visitInsn(Opcodes.RETURN);
                        })));
    }

    private static String call(String name) {
        return "L" + SINK + ";" + name + "()V";
    }

    private static ArgAt at(AtKind kind, String target, OptionalInt ordinal) {
        return at(kind, target, ordinal, ArgAt.Specifier.DEFAULT);
    }

    private static ArgAt at(AtKind kind, String target, OptionalInt ordinal, ArgAt.Specifier specifier) {
        Optional<MemberRef> member = target == null
                ? Optional.empty()
                : Optional.of(new MemberRef(Optional.of(target.substring(1, target.indexOf(';'))),
                        Optional.of(memberName(target)), target.substring(target.indexOf('('))));
        return new ArgAt(kind, member, ordinal, ArgAt.Shift.NONE, specifier);
    }

    private static String memberName(String target) {
        String tail = target.substring(target.indexOf(';') + 1);
        return tail.substring(0, tail.indexOf('('));
    }

    private static InjectionPlan plan(Slice slice) {
        return new InjectionPlan(
                TransformFixtures.HOST,
                "run",
                "()V",
                InjectionKind.INJECT,
                "onHit()V",
                Optional.of(new InjectionPoint(AtKind.INVOKE, Optional.of(call("alpha")), OptionalInt.empty())),
                Optional.of(slice),
                new SourceRef(TransformFixtures.HANDLER, "@Inject", "onHit()V"));
    }

    private static HandlerLookup handlers() {
        return TransformFixtures.handlers(TransformFixtures.handlerClass(TransformFixtures.HANDLER, "onHit()V"));
    }

    @Test
    void uniqueEndpointPairIsApplied() {
        Slice slice = new Slice("window", at(AtKind.INVOKE, call("beta"), OptionalInt.of(0)),
                at(AtKind.TAIL, null, OptionalInt.empty()));
        TransformResult result = InjectTransform.apply(host(), List.of(plan(slice)), handlers());

        TransformResult.Transformed transformed =
                assertInstanceOf(TransformResult.Transformed.class, result);
        assertEquals(1, transformed.sites().size(), transformed.sites().toString());
    }

    @Test
    void endpointMatchingSeveralInstructionsIsRefusedWithEveryCandidateListed() {
        Slice slice = new Slice("ambiguous",
                at(AtKind.INVOKE, call("alpha"), OptionalInt.empty(), ArgAt.Specifier.ONE),
                at(AtKind.TAIL, null, OptionalInt.empty()));
        TransformResult result = InjectTransform.apply(host(), List.of(plan(slice)), handlers());

        TransformResult.Rejected rejected = assertInstanceOf(TransformResult.Rejected.class, result);
        assertEquals(TransformRejectionCode.SLICE_ENDPOINT_NOT_UNIQUE, rejected.rejections().get(0).code());
        String reason = rejected.rejections().get(0).reason();
        assertTrue(reason.contains("2 条指令"), reason);
        assertTrue(reason.contains("[0]"), reason);
        assertTrue(reason.contains("[2]"), reason);
    }

    @Test
    void endpointMatchingNothingIsRefusedAsUnmatched() {
        Slice slice = new Slice("absent", at(AtKind.INVOKE, call("gamma"), OptionalInt.empty()),
                at(AtKind.TAIL, null, OptionalInt.empty()));
        TransformResult result = InjectTransform.apply(host(), List.of(plan(slice)), handlers());

        TransformResult.Rejected rejected = assertInstanceOf(TransformResult.Rejected.class, result);
        assertEquals(TransformRejectionCode.SLICE_ENDPOINT_UNMATCHED, rejected.rejections().get(0).code());
        assertTrue(rejected.rejections().get(0).reason().contains("gamma"),
                rejected.rejections().get(0).reason());
    }
}
