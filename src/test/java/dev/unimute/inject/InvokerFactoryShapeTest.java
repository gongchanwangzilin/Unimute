package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.inject.injectAt.TransformFixtures;
import dev.unimute.inject.injectAt.TransformFixtures.MethodSpec;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;

/**
 * {@code @Invoker} 指向构造器（对象工厂）时，处理器形状不对必须带码拒绝——并钉住**产出的那个名字**。
 *
 * <p>为什么要钉名字：这一档在登记表里有两个身份，`InjectionRejectionCode.INVOKER_FACTORY_SHAPE_UNSUPPORTED`
 * （枚举）与 `LedgerCodes.INVOKER_FACTORY_SHAPE_UNSUPPORTED`（String 镜像）。产品实际产出的是**后者**
 * （`gen/GeneratedMemberTransform.java` 的两处 `Result.refused`），枚举那一份没有任何产出点。报表若按枚举
 * 聚合，「工厂形状不支持」会整批落进「其它」而没人发现——所以断言钉台账里的那个字符串。
 *
 * <p>宿主类名**每个用例各取一个**：`bench.Host` 这个名字全仓几十个测试类共用，各写各的字节（构造器形状都
 * 不一样）。共用类名 + 任何一处按名缓存，都会让「谁的定义生效」取决于执行顺序——那类红只在整套跑时出现，
 * 最难查。名字唯一就没有这个耦合面。
 */
class InvokerFactoryShapeTest {

    private static final String MIXIN = "com.example.mixin.FactoryMixin";
    private static final String INVOKER = "Lorg/spongepowered/asm/mixin/gen/Invoker;";
    /** 上游这一档的台账码：产品产出的是 String 镜像，不是枚举。 */
    private static final String FACTORY_UNSUPPORTED = "INVOKER_FACTORY_SHAPE_UNSUPPORTED";

    private static final AtomicInteger SEQUENCE = new AtomicInteger();

    /** 构造器带一个 int 形参：{@code @Invoker} 要求描述符逐字一致，而计划里的构造器描述符由处理器形参推出。 */
    private static MethodSpec constructor() {
        return new MethodSpec("<init>", "(I)V", Opcodes.ACC_PUBLIC, visitor -> {
            visitor.visitVarInsn(Opcodes.ALOAD, 0);
            visitor.visitVarInsn(Opcodes.ILOAD, 1);
            visitor.visitInsn(Opcodes.POP);
            visitor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
            visitor.visitInsn(Opcodes.RETURN);
        });
    }

    private record Run(String hostName, InjectionEngine.Outcome outcome) {}

    /** 处理器形参固定为 {@code (I)}；唯一变量是这个形参之外的两件事：static 与否、返回什么。 */
    private static Run apply(boolean isStatic, boolean returnsHost) {
        String hostName = "bench.FactoryHost" + SEQUENCE.incrementAndGet();
        String hostInternal = hostName.replace('.', '/');
        String handlerDescriptor = "(I)L" + (returnsHost ? hostInternal : "java/lang/String") + ";";
        int access = Opcodes.ACC_PUBLIC | (isStatic ? Opcodes.ACC_STATIC : 0);

        MixinFixture fixture = MixinFixture.of(MIXIN)
                .targets(hostName)
                .handler("create", handlerDescriptor, access, INVOKER, elements -> elements.value("<init>"));
        InjectionEngine.Outcome outcome = InjectionEngine.apply(
                List.of(new InjectionEngine.MixinSource(MIXIN, fixture.build())),
                new InjectionEngine.Targets(
                        Map.of(hostInternal, TransformFixtures.classFile(
                                hostName, "java/lang/Object", List.of(), List.of(constructor()))),
                        Map.of()));
        return new Run(hostName, outcome);
    }

    private static List<String> refusedCodes(InjectionEngine.Outcome outcome) {
        return outcome.of(InjectionEngine.Status.REFUSED).stream()
                .map(InjectionEngine.LedgerEntry::code)
                .toList();
    }

    @Test
    void nonStaticHandlerForAConstructorFactoryIsRefusedWithThatExactCode() {
        Run run = apply(false, true);

        assertEquals(List.of(FACTORY_UNSUPPORTED), refusedCodes(run.outcome()),
                "非 static 处理器做对象工厂必须带这一枚码（台账里就是 String 镜像那个名字）；"
                        + "实际台账: " + run.outcome().ledger());
        assertEquals(run.hostName(), run.outcome().of(InjectionEngine.Status.REFUSED).get(0).targetClass(),
                "被拒的必须是这一次合成的那个宿主类，不许串到别的测试类的同名类上");
        assertTrue(run.outcome().transformedClasses().isEmpty(), "被拒时一条字节码都不许交回去");
    }

    @Test
    void handlerReturningSomeOtherTypeIsRefusedWithTheSameCode() {
        Run run = apply(true, false);

        assertEquals(List.of(FACTORY_UNSUPPORTED), refusedCodes(run.outcome()),
                "工厂处理器必须返回目标类本身，返回别的类型同样是形状不支持；实际台账: "
                        + run.outcome().ledger());
    }

    @Test
    void wellShapedStaticFactoryIsApplied() {
        Run run = apply(true, true);

        assertEquals(1, run.outcome().of(InjectionEngine.Status.APPLIED).size(),
                "形状正确的 static 工厂必须落地，否则这条判据只证明了「会拒」；实际台账: "
                        + run.outcome().ledger());
        assertTrue(refusedCodes(run.outcome()).isEmpty(), run.outcome().ledger().toString());
    }

    /** 钉住隔离本身：同一测试类的两次合成拿到的必须是两个不同的宿主类名。 */
    @Test
    void eachCaseSynthesizesItsOwnHost() {
        Run first = apply(true, true);
        Run second = apply(true, true);

        assertNotEquals(first.hostName(), second.hostName(),
                "两次合成必须各自一个类名，否则共用 `bench.Host` 那类共享状态会随执行顺序改变结论");
        assertTrue(first.outcome().transformedClasses().containsKey(first.hostName().replace('.', '/')),
                "落地的那份字节必须属于这一次合成的类；实际: " + first.outcome().transformedClasses().keySet());
        assertTrue(second.outcome().transformedClasses().containsKey(second.hostName().replace('.', '/')),
                "落地的那份字节必须属于这一次合成的类；实际: " + second.outcome().transformedClasses().keySet());
    }
}
