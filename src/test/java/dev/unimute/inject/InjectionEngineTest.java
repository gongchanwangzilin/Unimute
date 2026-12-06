package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.inject.injectAt.TransformFixtures;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;

/**
 * 生产入口的用例：注入层对外的唯一调用点必须把"写进去了"与"只是定位到了"分开记账，
 * 并且遵守整类要么全成、要么一条字节码都不返回的纪律。
 */
class InjectionEngineTest {

    private static final String HOST_CLASS = "bench.Host";
    private static final String MIXIN_CLASS = "com.example.mixin.TickMixin";

    private static InjectionEngine.MixinSource mixin(MixinFixture fixture) {
        return new InjectionEngine.MixinSource(MIXIN_CLASS, fixture.build());
    }

    private static MixinFixture tickMixin() {
        return MixinFixture.of(MIXIN_CLASS).targets(HOST_CLASS);
    }

    private static Map<String, byte[]> hostClasses(byte[] host) {
        return Map.of(HOST_CLASS.replace('.', '/'), host);
    }

    @Test
    void injectHeadIsAppliedAndReportsTheLandingSite() {
        InjectionEngine.Outcome outcome = InjectionEngine.apply(
                List.of(mixin(tickMixin().handler("onTick", "()V", Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                        MixinFixture.INJECT, elements -> elements.selectors("tick()V").at("HEAD")))),
                hostClasses(TransformFixtures.host("tick", "()V", TransformFixtures.EMPTY_VOID)));

        assertEquals(1, outcome.of(InjectionEngine.Status.APPLIED).size(), outcome.ledger().toString());
        assertTrue(outcome.complete(), "只应用不定位不拒绝时台账才算把话说完");
        assertTrue(outcome.transformedClasses().containsKey(HOST_CLASS.replace('.', '/')),
                "应用成功必须带回改写后的宿主字节");
        InjectionEngine.LedgerEntry entry = outcome.of(InjectionEngine.Status.APPLIED).get(0);
        assertEquals("Inject", entry.annotation());
        assertEquals("INJECT", entry.kind());
        assertEquals("tick()V", entry.targetMember());
        assertTrue(entry.site().contains("HEAD"), entry.site());
    }

    @Test
    void nonStaticHandlerIsRefusedAndNoBytesAreReturned() {
        InjectionEngine.Outcome outcome = InjectionEngine.apply(
                List.of(mixin(tickMixin().handler("onTick", "()V", MixinFixture.INJECT,
                        elements -> elements.selectors("tick()V").at("HEAD")))),
                hostClasses(TransformFixtures.host("tick", "()V", TransformFixtures.EMPTY_VOID)));

        // 期望的码随「内层码分桶」改过一次：这三条断言当初按「所有非 static 处理器都是同一种拒绝」
        // 写成一个码，可这两个场景的事实是「处理器**已被合入宿主**，而目标方法是 static，没有 this 可传」。
        // 那是 MERGE_INSTANCE_HANDLER_IN_STATIC_METHOD 的判据；HANDLER_NOT_STATIC 留给「处理器没合入」
        // （HandlerLookup:55，InjectTransformTest:233 走它，不改）。
        assertEquals(List.of("MERGE_INSTANCE_HANDLER_IN_STATIC_METHOD"),
                outcome.of(InjectionEngine.Status.REFUSED).stream().map(InjectionEngine.LedgerEntry::code).toList());
        assertTrue(outcome.transformedClasses().isEmpty(), "有拒绝就不许返回半成品字节");
        assertFalse(outcome.complete());
    }

    @Test
    void oneRefusedPlanDoesNotDiscardTheOthersOnTheSameClass() {
        InjectionEngine.Outcome outcome = InjectionEngine.apply(
                List.of(new InjectionEngine.MixinSource(MIXIN_CLASS, tickMixin()
                        .handler("onTick", "()V", Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, MixinFixture.INJECT,
                                elements -> elements.selectors("tick()V").at("HEAD"))
                        .handler("onBreak", "()V", MixinFixture.INJECT,
                                elements -> elements.selectors("tick()V").at("RETURN"))
                        .build())),
                hostClasses(TransformFixtures.host("tick", "()V", TransformFixtures.EMPTY_VOID)));

        List<String> codes = outcome.of(InjectionEngine.Status.REFUSED).stream()
                .map(InjectionEngine.LedgerEntry::code)
                .sorted()
                .toList();
        assertEquals(
                List.of("MERGE_INSTANCE_HANDLER_IN_STATIC_METHOD"), codes,
                "只有坏处理器那条被拒，好的那条不受连累；码与场景事实一致（已合入 + 目标 static）");
        assertEquals(1, outcome.of(InjectionEngine.Status.APPLIED).size());
        assertTrue(outcome.transformedClasses().containsKey(HOST_CLASS.replace('.', '/')),
                "能落的注入必须真的写进字节码");
        assertTrue(outcome.partiallyInjected().containsKey(HOST_CLASS),
                "改了但没改全的类必须被显式标出来，不能静默通过");
    }

    @Test
    void targetDeclaredByTheParentIsInjectedIntoTheDeclaringClass() {
        byte[] base = TransformFixtures.classFile("bench.Base", "java/lang/Object", List.of(),
                List.of(new TransformFixtures.MethodSpec("tick", "()V",
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, TransformFixtures.EMPTY_VOID)));
        byte[] child = TransformFixtures.classFile("bench.Child", "bench/Base", List.of(), List.of());

        InjectionEngine.Outcome outcome = InjectionEngine.apply(
                List.of(new InjectionEngine.MixinSource(MIXIN_CLASS,
                        MixinFixture.of(MIXIN_CLASS).targets("bench.Child")
                                .handler("onTick", "()V", Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                                        MixinFixture.INJECT, elements -> elements.selectors("tick()V").at("HEAD"))
                                .build())),
                Map.of("bench/Base", base, "bench/Child", child));

        assertEquals(1, outcome.of(InjectionEngine.Status.APPLIED).size(), outcome.ledger().toString());
        assertTrue(outcome.transformedClasses().containsKey("bench/Base"),
                "成员声明在父类上时，落点必须落在声明者 bench/Base 上，而不是请求里的 bench/Child");
        assertFalse(outcome.transformedClasses().containsKey("bench/Child"));
    }

    /**
     * {@code @ModifyArg} 在<b>合法</b>宿主字节上真的改写了那一个实参，并且说清改写了几处。
     *
     * <p>这条用例的夹具旧到写错了对象：它调 {@code INVOKESTATIC Sink.mix(II)V} 却没压两个 int，宿主字节
     * 自己就栈下溢，于是断言实际量到的是「输入字节非法」（{@code INJECT_INPUT_BYTECODE_INVALID}），
     * 而不是 {@code @ModifyArg} 的结局。既然 {@code ArgTransform} 已经承
     * 载 {@code @ModifyArg}（{@code 74b2223f}/{@code 88b333b3}），命题就换成「实现了就对」：
     * 合法字节 + {@code @ModifyArg} ⇒ 落在那条调用上、台账写清改写了几处、字节真的带回来。
     */
    @Test
    void modifyArgOnAValidHostIsAppliedAndSaysHowManySitesWereRewritten() {
        InjectionEngine.Outcome outcome = InjectionEngine.apply(
                List.of(mixin(tickMixin().handler("onArg", "(I)I", Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                        MixinFixture.MODIFY_ARG, elements -> elements
                                .selectors("tick()V")
                                .at("INVOKE", "Lbench/Sink;mix(II)V", 0)
                                .number("index", 0)))),
                hostClasses(TransformFixtures.host("tick", "()V", visitor -> {
                    visitor.visitInsn(Opcodes.ICONST_1);
                    visitor.visitInsn(Opcodes.ICONST_2);
                    visitor.visitMethodInsn(Opcodes.INVOKESTATIC, "bench/Sink", "mix", "(II)V", false);
                    visitor.visitInsn(Opcodes.RETURN);
                })));

        assertEquals(1, outcome.of(InjectionEngine.Status.APPLIED).size(), outcome.ledger().toString());
        assertTrue(outcome.of(InjectionEngine.Status.REFUSED).isEmpty(), outcome.ledger().toString());
        assertTrue(outcome.of(InjectionEngine.Status.LOCATED).isEmpty(),
                "找到了但没写不许悬在 LOCATED：要么落，要么带码拒");
        InjectionEngine.LedgerEntry entry = outcome.of(InjectionEngine.Status.APPLIED).get(0);
        assertEquals("ModifyArg", entry.annotation());
        assertTrue(entry.detail().contains("改写了 1 处"),
                "改写了几处必须写进台账：读的人要知道这条声明到底动了几条指令: " + entry.detail());
        assertTrue(outcome.transformedClasses().containsKey(HOST_CLASS.replace('.', '/')),
                "应用成功必须带回改写后的宿主字节");
    }

    /**
     * 宿主字节本身栈不平衡时，{@code @ModifyArg} 这一路也必须带 {@code INJECT_INPUT_BYTECODE_INVALID} 拒、
     * 且一条字节码都不交回去——不许把它算成「模组没写对注解」，更不许把一份装不上的类交给运行期。
     *
     * <p>这一格原本被上面那条用例的非法夹具顺带量到，但混在「{@code @ModifyArg} 未实现」的命题里，
     * 两件事都不清。它单独存在的价值是：这是我们自己的校验器真的会拦下非法宿主字节的证据。
     */
    @Test
    void modifyArgOnAStackUnbalancedHostIsRefusedAsBrokenInput() {
        InjectionEngine.Outcome outcome = InjectionEngine.apply(
                List.of(mixin(tickMixin().handler("onArg", "(I)I", Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                        MixinFixture.MODIFY_ARG, elements -> elements
                                .selectors("tick()V")
                                .at("INVOKE", "Lbench/Sink;mix(II)V", 0)
                                .number("index", 0)))),
                hostClasses(TransformFixtures.host("tick", "()V",
                        TransformFixtures.repeatedCalls("bench/Sink", "mix", "(II)V", 1))));

        assertEquals(1, outcome.of(InjectionEngine.Status.REFUSED).size(), outcome.ledger().toString());
        InjectionEngine.LedgerEntry entry = outcome.of(InjectionEngine.Status.REFUSED).get(0);
        assertEquals("INJECT_INPUT_BYTECODE_INVALID", entry.code(), outcome.ledger().toString());
        assertTrue(entry.detail().contains("原始字节"),
                "理由要说清是输入本来就装不上，不是我们的改写写坏的: " + entry.detail());
        assertTrue(outcome.transformedClasses().isEmpty(), "输入装不上时一条字节码都不许交回去");
        assertFalse(outcome.complete(), "这一件不完整");
    }
}
