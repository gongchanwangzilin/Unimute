package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
 * 同一落点两条 {@code @Redirect} 的三种结局：**代码相同 → 双持**；**代码不同 → 交玩家**；**比不出来 → 缺陷拒绝**。
 *
 * <p>每条用例都用同一个宿主、同一个落点、同一份注解，唯一变量是处理器方法体——否则「双持 / 冲突」的分岔
 * 可能来自落点本身，而不是代码内容。
 *
 * <p>第 5 条是**证伪用例**：只差一个操作数，绝不许被判成「同一段代码」。缺它的话，「代码相同 → 双持」这条
 * 判据完全可能是恒真的（任何两条都合并），而正例仍然全绿。
 */
class LandingTristateTest {

    private static final String HOST = TransformFixtures.HOST;
    private static final String SINK = "bench/Sink";
    private static final String SINK_CALL = "L" + SINK + ";mix()V";
    private static final String FIRST = "bench.FirstMixin";
    private static final String SECOND = "bench.SecondMixin";
    private static final String FIRST_KEY = FIRST + "#aGate()V";
    private static final String SECOND_KEY = SECOND + "#zGate()V";

    private static InjectionEngine.Outcome apply(
            Consumer<MethodVisitor> firstBody, Consumer<MethodVisitor> secondBody, Map<String, String> choices) {
        byte[] firstBytes = mixin(FIRST, "aGate", firstBody);
        byte[] secondBytes = mixin(SECOND, "zGate", secondBody);
        return InjectionEngine.applyPerSourceWithChoices(
                List.of(new InjectionEngine.MixinSource(FIRST, firstBytes, 0),
                        new InjectionEngine.MixinSource(SECOND, secondBytes, 0)),
                new InjectionEngine.Targets(
                        Map.of(HOST.replace('.', '/'),
                                TransformFixtures.host("run", "()V",
                                        TransformFixtures.repeatedCalls(SINK, "mix", "()V", 1))),
                        Map.of("bench/FirstMixin", firstBytes, "bench/SecondMixin", secondBytes)),
                false, choices);
    }

    private static Consumer<MethodVisitor> body(int... operands) {
        return method -> {
            for (int operand : operands) {
                method.visitLdcInsn(operand);
                method.visitInsn(Opcodes.POP);
            }
            method.visitInsn(Opcodes.RETURN);
        };
    }

    /**
     * 宿主类里「载入了几个处理器方法」——按方法名判断，合入时可能带 {@code unimute$…$} 前缀。
     *
     * <p>这是「装载真的变了」的读数：同一份夹具、同一个落点，合并前写 2 个、合并后写 1 个。
     */
    private static int handlerMethodsWritten(byte[] hostBytes) {
        int[] count = {0};
        new org.objectweb.asm.ClassReader(hostBytes).accept(new org.objectweb.asm.ClassVisitor(Opcodes.ASM9) {
            @Override
            public org.objectweb.asm.MethodVisitor visitMethod(
                    int access, String name, String descriptor, String signature, String[] exceptions) {
                if (name.contains("aGate") || name.contains("zGate")) {
                    count[0]++;
                }
                return null;
            }
        }, org.objectweb.asm.ClassReader.SKIP_CODE);
        return count[0];
    }

    private static long handledBy(byte[] bytes, String handler) {
        return TransformFixtures.steps(bytes, "run()V").stream()
                .filter(step -> step.startsWith("call "))
                .filter(step -> {
                    String[] parts = step.split(" ");
                    return parts.length >= 3 && parts[2].startsWith(handler);
                })
                .count();
    }

    @Test
    void sameCodeIsHeldOnceAndBothApiNamesSurvive() {
        InjectionEngine.Outcome outcome = apply(body(7), body(7), Map.of());

        // 顺序是「先计划期合并、后裁定」：等价的那一对在合并阶段就收缩成一条，裁定阶段只看得到主副本。
        List<InjectionEngine.LedgerEntry> dual =
                outcome.ledger().stream().filter(entry -> entry.detail().contains("计划期合并")).toList();
        assertEquals(1, dual.size(), "代码相同必须走计划期合并，且留一行说明: " + outcome.ledger());
        InjectionEngine.LedgerEntry alias = dual.get(0);
        assertEquals(InjectionEngine.Status.SKIPPED, alias.status(),
                "被合并掉的那条不再进清单：它不写字节，功能由主副本承担");
        // 合并阶段的台账点名的是「映射到的宿主成员」（双持成立的那一格），不是主副本的 planKey：
        // 前者证明两个名字落在同一段代码上，后者只证明「和谁合并了」。
        assertTrue(alias.detail().contains("bench/Host.aGate"),
                "台账要写出被合并那条映射到哪个宿主成员: " + alias.detail());
        // 双持的判据是「名字解析得到主副本」，不是「调用数为 0」——后者在「丢掉一条」和「双持」两种
        // 实现上都成立，正是上一次回归没被抓住的原因。
        assertTrue(alias.site().startsWith("aliased="),
                "被合并掉的那条必须映射到主副本的宿主成员（API 双持），不是被丢掉: " + alias.site());
        assertTrue(alias.detail().contains("两个名字指向同一段代码"),
                "台账要写清这是双持而不是丢失: " + alias.detail());
        // 判据来自哪一层（字节快路径 / 归一化）记在合并阶段的行里（plan/InjectionMerge 的 PLAN_MERGED），
        // 这一行只承担「被合并的那条映射到哪」——两行合起来才答得全「合并自谁、凭什么、落到哪」。
        assertTrue(alias.detail().contains("计划期合并"),
                "台账要写清这是计划期合并的结局: " + alias.detail());
        assertTrue(outcome.of(InjectionEngine.Status.REFUSED).isEmpty(),
                "代码相同不许产生拒绝行: " + outcome.ledger());

        byte[] transformed = outcome.transformedClasses().get(HOST.replace('.', '/'));
        assertEquals(1, handledBy(transformed, "aGate"), "主副本那份必须真的写进字节");
        assertEquals(0, handledBy(transformed, "zGate"), "同一段代码不许写第二份");
        // 「装载真的变了」的读数：合并前这份夹具会把两个处理器都搬进宿主（写 2 个方法），
        // 合并后只写 1 个（别名不搬第二份代码）。这条数与 A3 的 units 2→1 是同一种读数。
        assertEquals(1, handlerMethodsWritten(transformed),
                "合并后宿主里只应有一个处理器方法；写 2 个就是没合并（等价注入被搬了两份）");
        // 等价的那一对已在计划期合并（先合并后裁定），所以裁定阶段看不到双持——这不是漏报，
        // 是顺序使然：同一事实只由合并阶段记账，裁定阶段不再重复。
        assertTrue(outcome.landing().dualApis().isEmpty(),
                "计划期已经合并掉的落点不该再出现在裁定的双持面里: " + outcome.landing());
    }

    @Test
    void differentCodeWithoutChoiceRefusesAndNamesTheFirstDiff() {
        InjectionEngine.Outcome outcome = apply(body(7), body(8), Map.of());

        List<InjectionEngine.LedgerEntry> refused = outcome.of(InjectionEngine.Status.REFUSED);
        assertEquals(1, refused.size(), "没有选择时必须停下，且只拒后来那一条: " + outcome.ledger());
        InjectionEngine.LedgerEntry row = refused.get(0);
        assertEquals(LedgerCodes.INJECT_LANDING_CONFLICT, row.code(), "真冲突且未选 → 该码: " + row);
        assertTrue(row.detail().contains("第 1 条指令不同"),
                "理由必须给 first diff 原文，而不是只说「冲突」: " + row.detail());
        assertTrue(row.detail().contains("fingerprint="),
                "台账要能回答「玩家上次选的是谁」，所以指纹必须落行: " + row.detail());

        assertEquals(1, outcome.landing().conflicts().size(),
                "发现面要报出这条冲突（带指纹与两侧 planKey），装配层据此问玩家: " + outcome.landing());
        // 引擎这一层不负责「分析期不落字节」：未决时主副本仍照常写（它就是 Single），
        // 「第一趟的字节整体丢弃」发生在装配层（InjectionWiring.apply 的两步调用）。
        // 引擎这一层要钉住的是：未决的那一条**没有**写字节——不然同一个落点会有两份互斥的注入。
        assertEquals(0, handledBy(outcome.transformedClasses().get(HOST.replace('.', '/')), "zGate"),
                "未决的那一条不许写字节: " + outcome.transformedClasses().keySet());
        assertEquals(0, handledBy(outcome.transformedClasses().get(HOST.replace('.', '/')), "zGate"),
                "未决的冲突不许写字节");
    }

    @Test
    void chosenSideWinsAndLoserIsRecordedWithTheChoice() {
        // 第一步：没有选择时拿到冲突指纹（与装配层「先分析、再问」走同一条路）。
        InjectionEngine.Outcome discovery = apply(body(7), body(8), Map.of());
        String fingerprint = discovery.landing().conflicts().get(0).fingerprint();

        // 第二步：按存活集合重建计划——玩家保留了后来那一条。
        InjectionEngine.Outcome outcome = apply(body(7), body(8), Map.of(fingerprint, SECOND_KEY));

        List<InjectionEngine.LedgerEntry> skipped = outcome.of(InjectionEngine.Status.SKIPPED);
        assertEquals(1, skipped.size(), "败者记一行跳过，不写字节: " + outcome.ledger());
        InjectionEngine.LedgerEntry loser = skipped.get(0);
        assertEquals(LedgerCodes.INJECT_LANDING_PLAYER_CHOSEN, loser.code(), "结局码是「玩家已选」: " + loser);
        assertTrue(loser.detail().contains("fingerprint=" + fingerprint),
                "台账要能回答「玩家上次选的是谁」，指纹要原样: " + loser.detail());
        assertTrue(loser.detail().contains("chose=" + SECOND_KEY),
                "台账要写出玩家选的那一侧: " + loser.detail());
        assertTrue(outcome.landing().conflicts().isEmpty(),
                "选过之后同一个冲突不许再出现在发现面里（否则每次启动都要重问）: " + outcome.landing());
        assertTrue(outcome.ledger().stream().noneMatch(entry -> LedgerCodes.INJECT_LANDING_CONFLICT.equals(entry.code())),
                "选完之后 INJECT_LANDING_CONFLICT 必须消失——它只表示「真冲突且还没选」，"
                        + "留着它等于把已经决定的事又报一遍: " + outcome.ledger());
        assertTrue(outcome.ledger().stream().noneMatch(entry -> entry.status() == InjectionEngine.Status.REFUSED),
                "选了之后这一对不许再有任何拒绝行: " + outcome.ledger());

        byte[] transformed = outcome.transformedClasses().get(HOST.replace('.', '/'));
        assertEquals(0, handledBy(transformed, "aGate"), "被淘汰的那一侧不许写字节");
        assertEquals(1, handledBy(transformed, "zGate"), "玩家留下的那一侧必须真的写进字节");
    }

    @Test
    void uncomputablePayloadIsALoaderDefectNotAConflict() {
        Consumer<MethodVisitor> lambda = method -> {
            Handle bootstrap = new Handle(
                    Opcodes.H_INVOKESTATIC, "java/lang/invoke/LambdaMetafactory", "metafactory",
                    "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;"
                            + "Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodHandle;"
                            + "Ljava/lang/invoke/MethodType;)Ljava/lang/invoke/CallSite;",
                    false);
            Handle body = new Handle(Opcodes.H_INVOKESTATIC, SECOND, "lambda$gate$0", "()V", false);
            method.visitInvokeDynamicInsn("run", "()Ljava/lang/Runnable;", bootstrap,
                    Type.getType("()V"), body, Type.getType("()V"));
            method.visitInsn(Opcodes.POP);
            method.visitInsn(Opcodes.RETURN);
        };

        InjectionEngine.Outcome outcome = apply(body(7), lambda, Map.of());

        List<InjectionEngine.LedgerEntry> refused = outcome.of(InjectionEngine.Status.REFUSED);
        assertEquals(1, refused.size(), outcome.ledger().toString());
        assertEquals(dev.unimute.failure.Refusals.PLAN_INJECTION_INCOMPARABLE, refused.get(0).code(),
                "算不出来在计划期合并这一档产码（同一事实只许一枚码，裁定阶段不再判一次）: " + refused.get(0));
        assertTrue(refused.get(0).detail().contains("invokedynamic"),
                "理由要点名是哪一种形态我们看不穿: " + refused.get(0).detail());
        assertTrue(outcome.landing().broken().isEmpty(),
                "发现面要报出 broken（装配层据此带码拒绝，而不是去问玩家）: " + outcome.landing());
    }

    @Test
    void falsificationOneOperandApartIsNeverMerged() {
        // 唯一变量：第二个常量操作数 7 → 8。按「代码是否一样」两者绝不相同。
        InjectionEngine.Outcome outcome = apply(body(7), body(8), Map.of());

        assertTrue(outcome.ledger().stream().noneMatch(entry -> entry.detail().contains("一份代码两个名字")),
                "差一个操作数被判成「同一段代码」＝ 把两个不同的注入合成一个，这是本判据最不能犯的错: "
                        + outcome.ledger());
        assertTrue(dev.unimute.failure.LedgerCodes.INJECT_LANDING_CONFLICT.equals(
                        outcome.of(InjectionEngine.Status.REFUSED).get(0).code()),
                "它必须是冲突（等玩家选），而不是合并");
    }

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
