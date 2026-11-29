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

    @Test
    void modifyArgPlanIsRefusedWithItsOwnCodeInsteadOfHangingInLocated() {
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
        assertEquals("ARG_TRANSFORM_UNIMPLEMENTED", entry.code());
        assertEquals("ModifyArg", entry.annotation());
        assertTrue(entry.detail().contains("定位到了"), "定位到的落点要写进拒绝理由：读的人要知道我们找到了什么");
        assertFalse(outcome.complete(), "没改写就是没落地");
        assertTrue(outcome.of(InjectionEngine.Status.APPLIED).isEmpty());
        assertTrue(outcome.of(InjectionEngine.Status.LOCATED).isEmpty(),
                "找到了但没写不许悬在 LOCATED：要么落，要么带码拒");
    }
}
