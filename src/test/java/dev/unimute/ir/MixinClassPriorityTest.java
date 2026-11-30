package dev.unimute.ir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.ir.UmIr.MixinClass;
import dev.unimute.ir.UmIr.MixinConfig;
import dev.unimute.ir.UmIr.Origin;
import dev.unimute.ir.UmIr.Side;
import java.util.List;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;

/**
 * {@code @Mixin(priority = N)} 的类级优先级：进 IR、可查、三段回落后能判。
 *
 * <p>为什么要它：两条 {@code @Redirect} 打同一条指令时，上游按优先级三段式处理（接管／warn 跳过／
 * {@code isFinal} 才抛）。我们没有这个值，两条注入就静默互相覆盖——台账两行 {@code APPLIED}，字节码只剩一份。
 *
 * <p>两个错法都要挡住：一是**默认值**错（没读到不能写成 1000，那是「模组声明了 1000」的假事实），
 * 二是**顺序**错（类级 &gt; 配置 {@code mixinPriority} &gt; 上游缺省，顺序反了照样能跑，只是抢占结果与上游相反）。
 */
class MixinClassPriorityTest {

    private static final Origin ORIGIN = new Origin("fabric", "META-INF/MANIFEST.MF", "/0");

    private static MixinConfig config(int mixinPriority) {
        return new MixinConfig(
                "a.json", "a.json", "pkg", true, 1, List.of(), List.of(), ORIGIN, 1000, mixinPriority);
    }

    @Test
    void declaredPriorityBeatsTheConfigDefault() {
        MixinClass mixin = new MixinClass(
                "a.b.Mixin", "a/b/Mixin.class", Side.BOTH, List.of(), ORIGIN, false, List.of(),
                List.of(), OptionalInt.of(2000));

        assertEquals(
                2000, mixin.effectivePriority(config(1000), "method_1()V"), "类级注解比配置 mixinPriority 更具体");
        assertEquals(2000, mixin.effectivePriority(config(1500), "method_1()V"));
    }

    @Test
    void absentPriorityFallsBackToConfigMixinPriority() {
        MixinClass mixin = new MixinClass(
                "a.b.Mixin", "a/b/Mixin.class", Side.BOTH, List.of(), ORIGIN, false, List.of(),
                List.of(), OptionalInt.empty());

        assertEquals(1500, mixin.effectivePriority(config(1500), "method_1()V"));
    }

    @Test
    void absentEverywhereFallsBackToTheUpstreamDefault() {
        MixinClass mixin = new MixinClass("a.b.Mixin", "a/b/Mixin.class", List.of(), ORIGIN);
        MixinConfig bare = new MixinConfig("a.json", "a.json", "pkg", true, List.of(), List.of(), ORIGIN);

        assertEquals(MixinConfig.DEFAULT_PRIORITY, mixin.effectivePriority(bare, "method_1()V"));
    }

    @Test
    void convenienceConstructorSaysNotReadInsteadOfPretendingOneThousand() {
        MixinClass mixin = new MixinClass(
                "a.b.Mixin", "a/b/Mixin.class", Side.BOTH, List.of(), ORIGIN, true, List.of());

        // priority 从 OptionalInt 改成 Integer 之后，「没读到」的值是 null——语义没变
        // （空与 1000 必须分得开），只是载体换了：序列化边界不吃 OptionalInt。
        assertNull(
                mixin.priority(),
                "没读到就是 null：用 1000 顶上会让「模组声明了 1000」与「我们没读」在数据上分不开");
    }

    @Test
    void negativeDeclaredPriorityIsRejected() {
        IllegalArgumentException thrown = assertThrows(
                IllegalArgumentException.class,
                () -> new MixinClass(
                        "a.b.Mixin", "a/b/Mixin.class", Side.BOTH, List.of(), ORIGIN, false, List.of(),
                        List.of(), OptionalInt.of(-1)));
        assertTrue(thrown.getMessage().contains("priority"), thrown.getMessage());
    }

    @Test
    void finalMemberOutranksAnyDeclaredPriorityForThatMemberOnly() {
        MixinClass mixin = new MixinClass(
                "a.b.Mixin",
                "a/b/Mixin.class",
                Side.BOTH,
                List.of(),
                ORIGIN,
                false,
                List.of("method_1()V"),
                List.of("method_1()V"),
                OptionalInt.of(2000));

        assertEquals(
                MixinClass.FINAL_PRIORITY,
                mixin.effectivePriority(config(1500), "method_1()V"),
                "@Final 是方法级的那一维：那个成员上它压过任何声明值（Final.java:49-55）");
        assertEquals(
                2000,
                mixin.effectivePriority(config(1500), "method_2()V"),
                "@Final 只对标的那个成员生效，不许把整类抬成最高优先级");
    }

    @Test
    void noFinalMemberMeansTheClassLevelValueIsUsed() {
        MixinClass mixin = new MixinClass(
                "a.b.Mixin", "a/b/Mixin.class", List.of(), ORIGIN);

        assertEquals(1000, mixin.effectivePriority(config(1000), "method_1()V"));
        assertTrue(mixin.finalMembers().isEmpty(), "没写 @Final 就是没有声明");
    }
}
