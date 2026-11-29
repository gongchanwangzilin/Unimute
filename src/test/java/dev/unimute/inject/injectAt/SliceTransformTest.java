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
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * {@code @Slice} 在 {@code @Inject} 上的落地用例：区间必须真的收窄搜索范围，并且落点按绝对指令序号写入。
 *
 * <p>正例用一个 {@code alpha(); beta(); alpha()} 的方法：不带 slice 时 {@code ordinal=1} 落在第二个
 * {@code alpha}；带 {@code from=beta} 的 slice 时同一个 {@code ordinal=0} 也只能落在 beta 之后的那个
 * {@code alpha} 上。反例覆盖端点匹配不到与区间倒置。
 */
class SliceTransformTest {

    private static final String SINK = "bench/Sink";

    private static byte[] host() {
        return TransformFixtures.classFile(TransformFixtures.HOST, "java/lang/Object", List.of(),
                List.of(new TransformFixtures.MethodSpec("run", "()V",
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, visitor -> {
                            visitor.visitMethodInsn(Opcodes.INVOKESTATIC, SINK, "alpha", "()V", false);
                            visitor.visitMethodInsn(Opcodes.INVOKESTATIC, SINK, "beta", "()V", false);
                            visitor.visitMethodInsn(Opcodes.INVOKESTATIC, SINK, "alpha", "()V", false);
                            visitor.visitInsn(Opcodes.RETURN);
                        })));
    }

    private static Slice sliceOf(AtKind fromKind, String fromTarget, AtKind toKind, String toTarget) {
        return new Slice("window", at(fromKind, fromTarget), at(toKind, toTarget));
    }

    private static ArgAt at(AtKind kind, String target) {
        Optional<MemberRef> member = target == null
                ? Optional.empty()
                : Optional.of(new MemberRef(Optional.of(target.substring(1, target.indexOf(';'))),
                        Optional.of(memberName(target)), target.substring(target.indexOf('('))));
        return new ArgAt(kind, member, OptionalInt.empty(), ArgAt.Shift.NONE, ArgAt.Specifier.DEFAULT);
    }

    private static String memberName(String target) {
        String tail = target.substring(target.indexOf(';') + 1);
        return tail.substring(0, tail.indexOf('('));
    }

    private static InjectionPlan plan(AtKind atKind, String atTarget, OptionalInt ordinal, Optional<Slice> slice) {
        return new InjectionPlan(
                TransformFixtures.HOST,
                "run",
                "()V",
                InjectionKind.INJECT,
                "onHit()V",
                Optional.of(new InjectionPoint(atKind, Optional.ofNullable(atTarget), ordinal)),
                slice,
                new SourceRef(TransformFixtures.HANDLER, "@Inject", "onHit()V"));
    }

    private static HandlerLookup handlers() {
        return TransformFixtures.handlers(TransformFixtures.handlerClass(TransformFixtures.HANDLER, "onHit()V"));
    }

    /** 变换后方法里 {@code INVOKESTATIC bench/Handler.onHit} 之前的指令条数。 */
    private static int handlerInsertionIndex(byte[] bytes) {
        List<String> instructions = new ArrayList<>();
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(
                    int access, String name, String descriptor, String signature, String[] exceptions) {
                if (!"run".equals(name)) {
                    return null;
                }
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitInsn(int opcode) {
                        instructions.add("OP:" + opcode);
                    }

                    @Override
                    public void visitMethodInsn(int opcode, String owner, String method, String desc, boolean itf) {
                        instructions.add(owner + "." + method);
                    }
                };
            }
        }, 0);
        return instructions.indexOf(TransformFixtures.HANDLER.replace('.', '/') + ".onHit");
    }

    @Test
    void sliceNarrowsTheSearchWindowToItsRange() {
        String alpha = "L" + SINK + ";alpha()V";
        TransformResult result = InjectTransform.apply(
                host(),
                List.of(plan(AtKind.INVOKE, alpha, OptionalInt.empty(),
                        Optional.of(sliceOf(AtKind.INVOKE, "L" + SINK + ";beta()V", AtKind.TAIL, null)))),
                handlers());

        TransformResult.Transformed transformed =
                assertInstanceOf(TransformResult.Transformed.class, result);
        assertEquals(2, handlerInsertionIndex(transformed.bytes()),
                "slice 从 beta 开始，唯一的 alpha 命中应该是 beta 之后那一条（第 2 条指令），不是第 0 条");
    }

    @Test
    void withoutSliceTheSameQueryHitsEveryCall() {
        String alpha = "L" + SINK + ";alpha()V";
        TransformResult result = InjectTransform.apply(
                host(), List.of(plan(AtKind.INVOKE, alpha, OptionalInt.empty(), Optional.empty())), handlers());

        TransformResult.Transformed transformed =
                assertInstanceOf(TransformResult.Transformed.class, result);
        assertEquals(2, transformed.sites().size(), "不带 slice 时两处 alpha 都要注入");
        assertEquals(0, handlerInsertionIndex(transformed.bytes()), "第一处命中在最前面");
    }

    @Test
    void sliceEndpointThatMatchesNothingIsRefusedInsteadOfWidening() {
        TransformResult result = InjectTransform.apply(
                host(),
                List.of(plan(AtKind.INVOKE, "L" + SINK + ";alpha()V", OptionalInt.empty(),
                        Optional.of(sliceOf(AtKind.INVOKE, "L" + SINK + ";gamma()V", AtKind.TAIL, null)))),
                handlers());

        TransformResult.Rejected rejected = assertInstanceOf(TransformResult.Rejected.class, result);
        assertEquals(TransformRejectionCode.SLICE_ENDPOINT_UNMATCHED, rejected.rejections().get(0).code());
        assertTrue(rejected.rejections().get(0).reason().contains("gamma"), rejected.rejections().get(0).reason());
    }

    @Test
    void reversedSliceIsRefused() {
        TransformResult result = InjectTransform.apply(
                host(),
                List.of(plan(AtKind.INVOKE, "L" + SINK + ";alpha()V", OptionalInt.empty(),
                        Optional.of(new Slice("backwards",
                                at(AtKind.TAIL, null),
                                at(AtKind.HEAD, null))))),
                handlers());

        TransformResult.Rejected rejected = assertInstanceOf(TransformResult.Rejected.class, result);
        assertEquals(TransformRejectionCode.SLICE_REVERSED, rejected.rejections().get(0).code());
    }
}
