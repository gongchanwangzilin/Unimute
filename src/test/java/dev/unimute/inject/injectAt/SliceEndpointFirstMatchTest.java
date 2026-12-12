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
 * {@code @Slice} 端点有多条候选、而模组没有用 {@code ordinal}/{@code ONE} 收敛时，上游取<b>第一条</b>。
 *
 * <p>我们此前把这种形态判成「不知道是哪一段就不注入」——那是把上游的默认选择翻成我们的拒绝，
 * 玩家少一处功能却看不到原因。上游 {@code MethodSlice} 的端点缺省就是选第一条，
 * 所以这里放行，但**必须记下选的是哪一条**：区间边界是一条指令，选了就有代价，
 * 而这个代价要能一路写到台账与启动摘要（{@link TransformSite#describe()} 里的 {@code slice=…}）。
 *
 * <p>与 {@code Specifier.ONE} 的区别是判据的分界：写了 {@code ONE} 就是模组要求「必须唯一」，
 * 多条命中该拒（见 {@code SliceEndpointUniquenessTest}）；没写就是上游默认「取第一条」。
 */
class SliceEndpointFirstMatchTest {

    private static final String SINK = "bench/Sink";

    private static byte[] host() {
        return TransformFixtures.classFile(TransformFixtures.HOST, "java/lang/Object", List.of(),
                List.of(new TransformFixtures.MethodSpec("run", "()V",
                        Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, visitor -> {
                            visitor.visitMethodInsn(Opcodes.INVOKESTATIC, SINK, "alpha", "()V", false);
                            visitor.visitMethodInsn(Opcodes.INVOKESTATIC, SINK, "beta", "()V", false);
                            visitor.visitMethodInsn(Opcodes.INVOKESTATIC, SINK, "alpha", "()V", false);
                            visitor.visitMethodInsn(Opcodes.INVOKESTATIC, SINK, "gamma", "()V", false);
                            visitor.visitInsn(Opcodes.RETURN);
                        })));
    }

    private static String call(String name) {
        return "L" + SINK + ";" + name + "()V";
    }

    private static ArgAt at(AtKind kind, String target) {
        Optional<MemberRef> member = target == null
                ? Optional.empty()
                : Optional.of(new MemberRef(Optional.of(target.substring(1, target.indexOf(';'))),
                        Optional.of(target.substring(target.indexOf(';') + 1, target.indexOf('('))),
                        target.substring(target.indexOf('('))));
        return new ArgAt(kind, member, OptionalInt.empty(), ArgAt.Shift.NONE, ArgAt.Specifier.DEFAULT);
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
    void multiCandidateEndpointTakesTheFirstAndSaysWhichOne() {
        Slice slice = new Slice("window", at(AtKind.INVOKE, call("alpha")), at(AtKind.TAIL, null));
        TransformResult result = InjectTransform.apply(host(), List.of(plan(slice)), handlers());

        TransformResult.Transformed transformed = assertInstanceOf(TransformResult.Transformed.class, result,
                "端点缺省是多条取第一条，不是拒绝：" + result);
        // 区间是闭区间（{@code InstructionRange}：端点匹配到的指令本身属于区间），而注入点没写 ordinal
        // 就是「区间内全部匹配」：夹具里 alpha 在第 0、2 条指令各一次，所以落点是 2 处。
        // 这条用例量的是**端点怎么选**（选第 0 条并留痕），不是「区间里有几处命中」——此前拿 1 来量，
        // 量错了对象。
        assertEquals(2, transformed.sites().size(), transformed.sites().toString());
        // 这两处的序号是 0、1：{@code InjectTransform} 按「第几个匹配」建站点（{@code TransformSite} 的
        // 七参构造把 {@code insnIndex} 取成 {@code matchIndex}），只有承载「匹配序号 ≠ 指令序号」的
        // 变换器才会传第八个值。断言序号是为了让「有两处、各是第几个」在台账文本里可读，
        // 不是在断绝对指令下标。
        assertEquals(List.of(0, 1), transformed.sites().stream().map(TransformSite::insnIndex).toList(),
                "两处落点各是第几个匹配必须写清: " + transformed.sites());

        TransformSite site = transformed.sites().get(0);
        String selection = site.selection();
        assertTrue(selection.contains("匹配到 2 条"), "要写出候选数：" + selection);
        assertTrue(selection.contains("选用第 0 条"), "要写出选的是第几条：" + selection);
        assertTrue(selection.contains("序号 0"), "要写出选中指令的序号：" + selection);
        assertTrue(site.describe().contains("slice="), "台账里存的落点描述必须带着这个选择：" + site.describe());
    }

    @Test
    void singleCandidateEndpointWritesNoSelectionNote() {
        Slice slice = new Slice("window", at(AtKind.INVOKE, call("beta")), at(AtKind.TAIL, null));
        TransformResult result = InjectTransform.apply(host(), List.of(plan(slice)), handlers());

        TransformResult.Transformed transformed = assertInstanceOf(TransformResult.Transformed.class, result);
        assertEquals("", transformed.sites().get(0).selection(),
                "只有一条候选时没有做选择，就不该编出一句选择说明");
    }
}
