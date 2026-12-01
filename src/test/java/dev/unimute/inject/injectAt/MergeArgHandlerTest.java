package dev.unimute.inject.injectAt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;

/**
 * 实参族实例处理器的合入：{@code @ModifyArg} 一族写在 Mixin 里的实例方法，必须先进宿主类。
 *
 * <p>为什么这条判据单独存在：实例处理器要读的是<b>宿主实例</b>上的状态（{@code @Shadow} 字段就是宿主成员），
 * 而跨类去调一个 Mixin 实例做不到这件事——那个实例身上没有宿主的任何状态。合入之后
 * {@code ArgTransform} 里既有的 {@code ALOAD 0 + INVOKESPECIAL host.handler} 这条调用形态才成立。
 *
 * <p>判据卡在字节码事实上（处理器的所属类、是否实例、是否需要接收者），不卡在「不再报那个码」上：
 * 后者只能证明我们换了一条分支，不能证明调用点压进去的是宿主实例。
 */
class MergeArgHandlerTest {

    private static final String HOST = "bench.ArgHost";
    private static final String MIXIN = "bench.ArgMixin";

    @Test
    void instanceArgHandlerIsMergedIntoTheHostByMemberName() {
        byte[] host = TransformFixtures.classFile(HOST, "java/lang/Object", List.of(),
                List.of(new TransformFixtures.MethodSpec(
                        "call", "()V", Opcodes.ACC_PUBLIC, TransformFixtures.EMPTY_VOID)));
        byte[] mixin = TransformFixtures.classFile(MIXIN, "java/lang/Object", List.of(),
                List.of(new TransformFixtures.MethodSpec("onArg", "(I)I", Opcodes.ACC_PUBLIC, visitor -> {
                    // 实例处理器：槽 0 是接收者，形参在槽 1。合入后这段字节里「读接收者」读的是宿主实例。
                    visitor.visitVarInsn(Opcodes.ALOAD, 0);
                    visitor.visitInsn(Opcodes.POP);
                    visitor.visitVarInsn(Opcodes.ILOAD, 1);
                    visitor.visitInsn(Opcodes.IRETURN);
                })));

        MixinMerge.Result result = MixinMerge.mergeHandlers(host, HOST.replace('.', '/'), mixin,
                List.of("onArg(I)I"), Map.<String, byte[]>of(), Set.<String>of(), Map.<String, byte[]>of(),
                UnaryOperator.identity(), unused -> { });

        MixinMerge.Applied applied = assertInstanceOf(MixinMerge.Applied.class, result);
        HandlerMethod handler = applied.handlers().get(MIXIN + "#onArg(I)I");
        assertNotNull(handler, "按成员名合入也要登记进处理器表，否则调用点找不到它");
        assertEquals(HOST.replace('.', '/'), handler.owner(), "合入后处理器的所属类是宿主");
        assertFalse(handler.isStatic(), "实例处理器合入之后仍是实例成员");
        assertTrue(handler.needsReceiver(), "调用点必须压宿主的 this");
    }

    @Test
    void aMemberTheMixinDoesNotDeclareIsRefusedInsteadOfSilentlySkipped() {
        byte[] host = TransformFixtures.classFile(HOST, "java/lang/Object", List.of(),
                List.of(new TransformFixtures.MethodSpec(
                        "call", "()V", Opcodes.ACC_PUBLIC, TransformFixtures.EMPTY_VOID)));
        byte[] mixin = TransformFixtures.classFile(MIXIN, "java/lang/Object", List.of(),
                List.of(new TransformFixtures.MethodSpec(
                        "other", "()V", Opcodes.ACC_PUBLIC, TransformFixtures.EMPTY_VOID)));

        MixinMerge.Result result = MixinMerge.mergeHandlers(host, HOST.replace('.', '/'), mixin,
                List.of("onArg(I)I"), Map.<String, byte[]>of(), Set.<String>of(), Map.<String, byte[]>of(),
                UnaryOperator.identity(), unused -> { });

        MixinMerge.Refused refused = assertInstanceOf(MixinMerge.Refused.class, result);
        assertNotNull(refused.code(), "合不进去要给码：静默跳过等于玩家少了一处注入而无处可查");
        assertTrue(refused.reason().contains("onArg(I)I"), "理由要点名是哪个成员: " + refused.reason());
    }
}
