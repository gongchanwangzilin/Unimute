package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.inject.injectAt.TransformFixtures;
import dev.unimute.inject.injectAt.TransformFixtures.MethodSpec;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;

/**
 * {@code @Invoker} 指向构造器（对象工厂）时，处理器形状不对必须带码拒绝——并钉住**产出的那个名字**。
 *
 * <p>为什么要钉名字：这一档在登记表里有两个身份，`InjectionRejectionCode.INVOKER_FACTORY_SHAPE_UNSUPPORTED`
 * （枚举，`InjectionRejectionCode.java:124`）与 `LedgerCodes.INVOKER_FACTORY_SHAPE_UNSUPPORTED`
 * （String 镜像）。产品实际产出的是**后者**（`gen/GeneratedMemberTransform.java:197`、`:202`），
 * 枚举那一份没有任何产出点。报表若按枚举聚合，「工厂形状不支持」会整批落进「其它」而没人发现——
 * 所以这条用例断言的是落进台账的那个字符串，并在注释里写明「枚举这一份是死的」。
 *
 * <p>两向：非 static 处理器、返回类型不是目标类，都走同一个码；形状正确的工厂照常落地。
 */
class InvokerFactoryShapeTest {

    private static final String HOST = "bench.Host";
    private static final String HOST_INTERNAL = HOST.replace('.', '/');
    private static final String MIXIN = "com.example.mixin.FactoryMixin";
    private static final String INVOKER = "Lorg/spongepowered/asm/mixin/gen/Invoker;";
    /** 上游这一档的台账码：产品产出的是 String 镜像，不是枚举。 */
    private static final String FACTORY_UNSUPPORTED = "INVOKER_FACTORY_SHAPE_UNSUPPORTED";

    /**
     * 构造器带一个 int 形参：{@code @Invoker} 的转发要求描述符逐字一致，而计划里的构造器描述符是从
     * 处理器形参推出来的（处理器收 {@code (I)} ⇒ 目标 {@code <init>(I)V}）。写成 {@code ()V} 会让
     * 「构造器声明为 ()V、而 @Invoker 要的是 (I)V」这条**更早的**判据先命中，于是永远走不到工厂形状那两支。
     */
    private static MethodSpec constructor() {
        return new MethodSpec("<init>", "(I)V", Opcodes.ACC_PUBLIC, visitor -> {
            visitor.visitVarInsn(Opcodes.ALOAD, 0);
            visitor.visitVarInsn(Opcodes.ILOAD, 1);
            visitor.visitInsn(Opcodes.POP);
            visitor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
            visitor.visitInsn(Opcodes.RETURN);
        });
    }

    /** 宿主只有一个构造器：{@code @Invoker("<init>")} 打的就是它。 */
    private static byte[] host() {
        return TransformFixtures.classFile(HOST, "java/lang/Object", List.of(), List.of(constructor()));
    }

    private static InjectionEngine.Outcome apply(String handlerDescriptor, int handlerAccess) {
        MixinFixture fixture = MixinFixture.of(MIXIN)
                .targets(HOST)
                .handler("create", handlerDescriptor, handlerAccess, INVOKER, elements -> elements.value("<init>"));
        return InjectionEngine.apply(
                List.of(new InjectionEngine.MixinSource(MIXIN, fixture.build())),
                new InjectionEngine.Targets(Map.of(HOST_INTERNAL, host()), Map.of()));
    }

    private static List<String> refusedCodes(InjectionEngine.Outcome outcome) {
        return outcome.of(InjectionEngine.Status.REFUSED).stream()
                .map(InjectionEngine.LedgerEntry::code)
                .toList();
    }

    @Test
    void nonStaticHandlerForAConstructorFactoryIsRefusedWithThatExactCode() {
        InjectionEngine.Outcome outcome = apply("(I)L" + HOST_INTERNAL + ";", Opcodes.ACC_PUBLIC);

        assertEquals(List.of(FACTORY_UNSUPPORTED), refusedCodes(outcome),
                "非 static 处理器做对象工厂必须带这一枚码（台账里就是 String 镜像那个名字）；"
                        + "实际台账: " + outcome.ledger());
        assertTrue(outcome.transformedClasses().isEmpty(), "被拒时一条字节码都不许交回去");
    }

    @Test
    void handlerReturningSomeOtherTypeIsRefusedWithTheSameCode() {
        InjectionEngine.Outcome outcome = apply("(I)Ljava/lang/String;", Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC);

        assertEquals(List.of(FACTORY_UNSUPPORTED), refusedCodes(outcome),
                "工厂处理器必须返回目标类本身，返回别的类型同样是形状不支持；实际台账: " + outcome.ledger());
    }

    @Test
    void wellShapedStaticFactoryIsApplied() {
        InjectionEngine.Outcome outcome = apply("(I)L" + HOST_INTERNAL + ";", Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC);

        assertEquals(1, outcome.of(InjectionEngine.Status.APPLIED).size(),
                "形状正确的 static 工厂必须落地，否则这条判据只证明了「会拒」；实际台账: " + outcome.ledger());
        assertTrue(refusedCodes(outcome).isEmpty(), outcome.ledger().toString());
    }
}
