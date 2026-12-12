package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.inject.injectAt.TransformFixtures;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * 同一个 {@code @Redirect} 落点上的两条注入：等价就合并、不同就拒绝、判不了就写明判不了。
 *
 * <p>这三条是双加载器的分水岭。同一件模组以两种输入格式进来时，两条注入指向同一条宿主指令、
 * 载荷是同一份源码的两次编译产物——按「先到者占位、后来者一律拒绝」处理，玩家看到的是少一处功能，
 * 而账上写着「模组冲突」。反过来，两条载荷不同（一处 {@code return true}、一处 {@code return false}）
 * 却合并，玩家会看到其中一个、丢掉另一个，而两条账都是 APPLIED。
 *
 * <p>每条用例都用<b>同一个宿主、同一个落点、同一个 Mixin 注解</b>，唯一变量是处理器方法体，
 * 所以「合并 / 拒绝 / 判不了」的分界只可能来自载荷判据本身。
 */
class LandingConflictTristateTest {

    private static final String HOST = TransformFixtures.HOST;
    private static final String SINK = "bench/Sink";
    private static final String SINK_CALL = "L" + SINK + ";mix()V";
    private static final String FIRST = "bench.FirstMixin";
    private static final String SECOND = "bench.SecondMixin";
    private static final String FIRST_HANDLER = "aGate()V";
    private static final String SECOND_HANDLER = "zGate()V";

    private static InjectionEngine.Outcome apply(Consumer<MethodVisitor> firstBody, Consumer<MethodVisitor> secondBody) {
        byte[] firstBytes = mixin(FIRST, "aGate", firstBody);
        byte[] secondBytes = mixin(SECOND, "zGate", secondBody);
        InjectionEngine.MixinSource first = new InjectionEngine.MixinSource(FIRST, firstBytes, 0);
        InjectionEngine.MixinSource second = new InjectionEngine.MixinSource(SECOND, secondBytes, 0);
        return InjectionEngine.apply(
                List.of(first, second),
                // 产物里 Mixin 类本来就是制品自己的类：按产品走的那条路把它们交进 modClasses，
                // 校验器才看得见被改写出来的那条调用。
                new InjectionEngine.Targets(
                        Map.of(HOST.replace('.', '/'),
                                TransformFixtures.host("run", "()V",
                                        TransformFixtures.repeatedCalls(SINK, "mix", "()V", 1))),
                        Map.of("bench/FirstMixin", firstBytes, "bench/SecondMixin", secondBytes)));
    }

    /** 两条等价载荷共用的方法体：NOP 之后直接返回。 */
    private static Consumer<MethodVisitor> empty() {
        return method -> {
            method.visitInsn(Opcodes.NOP);
            method.visitInsn(Opcodes.RETURN);
        };
    }

    /**
     * 一个方法体里调用了 {@code handlerName} 的次数。
     *
     * <p>不按「Mixin 类 + 原方法名」数：处理器会被合入宿主（{@code MixinMerge}），调用点压在宿主上、
     * 方法名也可能被改名。数的是「这段宿主方法里到底调用了几次这个处理器」，那才是「注入生效几次」。
     */
    private static long handledBy(byte[] bytes, String member, String handlerName) {
        return TransformFixtures.steps(bytes, member).stream()
                .filter(step -> step.startsWith("call "))
                .filter(step -> {
                    String[] parts = step.split(" ");
                    return parts.length >= 3 && parts[2].startsWith(handlerName);
                })
                .count();
    }

    @Test
    void equivalentPayloadsAreMergedAndTheCallIsWrittenOnce() {
        InjectionEngine.Outcome outcome = apply(empty(), empty());

        List<InjectionEngine.LedgerEntry> merged = outcome.ledger().stream()
                .filter(entry -> entry.detail().contains("合并自"))
                .toList();
        assertEquals(1, merged.size(), "等价的两条必须合并成一条，且在台账上留一行说明合并自哪两条: "
                + outcome.ledger());
        InjectionEngine.LedgerEntry row = merged.get(0);
        assertEquals(InjectionEngine.Status.APPLIED, row.status(), "合并不是放弃：这条注入的语义在字节码里是生效的");
        assertTrue(row.detail().contains(FIRST + "#" + FIRST_HANDLER) && row.detail().contains(SECOND + "#" + SECOND_HANDLER),
                "台账必须写明合并自哪两条（Mixin 类 + 方法）: " + row.detail());
        assertTrue(row.detail().contains("归一化后逐条相同"),
                "台账要写出判等价的依据，而不是只给一个结论: " + row.detail());
        assertTrue(outcome.of(InjectionEngine.Status.REFUSED).isEmpty(),
                "等价的两条不许有拒绝行——那正是双加载器被误杀的那条路: " + outcome.ledger());

        byte[] transformed = outcome.transformedClasses().get(HOST.replace('.', '/'));
        assertEquals(0, TransformFixtures.calls(transformed, "run()V", SINK, "mix", "()V"), "原调用必须被换掉");
        assertEquals(1, handledBy(transformed, "run()V", "aGate"),
                "先到的那一份必须真的写进字节，而且只写一次：合并后注入只生效一次");
        assertEquals(0, handledBy(transformed, "run()V", "zGate"),
                "合并之后不许写第二份调用：同一落点写两份会互相顶掉，而两条账都记 APPLIED");
    }

    @Test
    void differentPayloadsRefuseTheLaterOneWithBothSourcesAndTheDifference() {
        // 唯一变量：第二条载荷多一条指令（语义不同）。
        Consumer<MethodVisitor> different = method -> {
            method.visitInsn(Opcodes.NOP);
            method.visitInsn(Opcodes.ICONST_1);
            method.visitInsn(Opcodes.POP);
            method.visitInsn(Opcodes.RETURN);
        };

        InjectionEngine.Outcome outcome = apply(empty(), different);

        List<InjectionEngine.LedgerEntry> refused = outcome.of(InjectionEngine.Status.REFUSED);
        assertEquals(1, refused.size(), "载荷不同时后来者必须被拒，且只拒后来那一条: " + outcome.ledger());
        InjectionEngine.LedgerEntry row = refused.get(0);
        assertEquals(LedgerCodes.INJECT_LANDING_CONFLICT, row.code(), "拒绝态沿用今天的码: " + row);
        assertEquals(SECOND, row.mixinClass(), "被拒的是后来者，不是先到的那条");
        assertTrue(row.detail().contains(FIRST + "#" + FIRST_HANDLER),
                "理由要写清和谁冲突（Mixin 类 + 方法）: " + row.detail());
        assertTrue(row.detail().contains("不等价") && row.detail().contains("第 2 条指令不同"),
                "理由要写清差在哪一条指令上，而不是只说「冲突」: " + row.detail());

        byte[] transformed = outcome.transformedClasses().get(HOST.replace('.', '/'));
        assertEquals(1, handledBy(transformed, "run()V", "aGate"), "先到的照常落地");
        assertEquals(0, handledBy(transformed, "run()V", "zGate"), "后来者不写");
    }

    @Test
    void unreadablePayloadIsReportedAsOurGapNotAsAModConflict() {
        // 第二条载荷是 lambda：真正的代码在引导方法引用的方法体里，归一化看不到。
        Consumer<MethodVisitor> lambda = method -> {
            Handle bootstrap = new Handle(
                    Opcodes.H_INVOKESTATIC,
                    "java/lang/invoke/LambdaMetafactory",
                    "metafactory",
                    "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;"
                            + "Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodHandle;"
                            + "Ljava/lang/invoke/MethodType;)Ljava/lang/invoke/CallSite;",
                    false);
            Handle body = new Handle(Opcodes.H_INVOKESTATIC, SECOND, "lambda$gate$0", "()V", false);
            method.visitInvokeDynamicInsn(
                    "run", "()Ljava/lang/Runnable;", bootstrap, Type.getType("()V"), body, Type.getType("()V"));
            method.visitInsn(Opcodes.POP);
            method.visitInsn(Opcodes.RETURN);
        };

        InjectionEngine.Outcome outcome = apply(empty(), lambda);

        // 第三态是缺口，不是拒绝：不许出现 INJECT_LANDING_CONFLICT 那条拒绝分支。
        assertTrue(outcome.of(InjectionEngine.Status.REFUSED).isEmpty(),
                "判不了不许走拒绝分支——那会把我们的债记成模组冲突: " + outcome.ledger());
        List<InjectionEngine.LedgerEntry> skipped = outcome.of(InjectionEngine.Status.SKIPPED);
        assertEquals(1, skipped.size(), "判不了时这一条不写字节，但要留一行缺口: " + outcome.ledger());
        InjectionEngine.LedgerEntry row = skipped.get(0);
        assertEquals(LedgerCodes.MIXIN_LANDING_EQUIVALENCE_UNPROVEN, row.code(),
                "缺口行必须带自己的缺口码，否则报表按码聚合时它会落进「其它」: " + row);
        assertTrue(row.detail().contains("判不了"),
                "判不了必须写在台账上，不许静默按「相等」或「不同」处理: " + row.detail());
        assertTrue(row.detail().contains("invokedynamic"),
                "理由要点名是哪一种形态我们看不见: " + row.detail());
        assertTrue(row.detail().contains("能力缺口"),
                "判不了的归因必须写清是**我们**的缺口，不是模组写坏了: " + row.detail());

        byte[] transformed = outcome.transformedClasses().get(HOST.replace('.', '/'));
        assertEquals(1, handledBy(transformed, "run()V", "aGate"), "先到的那份照常生效");

        // 判决面：缺口件记部分生效，不进 PASS。
        List<dev.unimute.failure.LoadReport.Detail> details = InjectionDetails.of(outcome);
        assertEquals(dev.unimute.failure.LoadReport.Verdict.PARTIALLY_EFFECTIVE,
                dev.unimute.failure.LoadReport.Artifact.deriveVerdict(details),
                "判不了的那一条是债：整件不许记满效，也不许记成被拒");
        String abandoned = String.join(System.lineSeparator(), new dev.unimute.failure.LoadReport(List.of(
                        new dev.unimute.failure.LoadReport.Artifact("lambdamod.jar",
                                dev.unimute.failure.LoadReport.Loader.FABRIC,
                                dev.unimute.failure.LoadReport.Artifact.deriveVerdict(details),
                                details)))
                .abandonedLines());
        assertTrue(abandoned.contains(LedgerCodes.MIXIN_LANDING_EQUIVALENCE_UNPROVEN),
                "启动摘要「本次加载我们放弃了什么」里必须出现这条缺口: " + abandoned);
    }

    /**
     * 一个只声明 {@code @Redirect(method = "run()V", at = @At(value = "INVOKE", target = SINK.mix))} 的 Mixin 类。
     *
     * <p>两个 Mixin 之间唯一的差异就是类名与处理器方法名，注解与落点逐字相同——落点身份键全同，
     * 于是这三条用例的分岔只可能来自载荷。
     */
    private static byte[] mixin(String internalName, String handler, Consumer<MethodVisitor> body) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, internalName.replace('.', '/'), null, "java/lang/Object", null);
        AnnotationVisitor mixin = writer.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", true);
        AnnotationVisitor targets = mixin.visitArray("value");
        targets.visit(null, Type.getObjectType(HOST.replace('.', '/')));
        targets.visitEnd();
        mixin.visitEnd();
        MethodVisitor method = writer.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, handler, "()V", null, null);
        method.visitCode();
        body.accept(method);
        method.visitMaxs(2, 1);
        AnnotationVisitor redirect =
                method.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Redirect;", true);
        AnnotationVisitor selectors = redirect.visitArray("method");
        selectors.visit(null, "run()V");
        selectors.visitEnd();
        AnnotationVisitor at = redirect.visitAnnotation("at", "Lorg/spongepowered/asm/mixin/injection/At;");
        at.visit("value", "INVOKE");
        at.visit("target", SINK_CALL);
        at.visitEnd();
        redirect.visitEnd();
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
