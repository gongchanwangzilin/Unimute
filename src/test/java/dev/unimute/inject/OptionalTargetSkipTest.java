package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.inject.injectAt.TransformFixtures;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

/**
 * 目标类不在时三种去向必须分开记，并且模组自有类真的能注入。
 *
 * <ul>
 *   <li>{@code @Pseudo} 声明"目标可以不存在" → {@code SKIPPED_OPTIONAL_TARGET}，跳过，不是拒绝；</li>
 *   <li>没有 {@code @Pseudo} → 照旧 {@code TARGET_CLASS_ABSENT} 拒绝；</li>
 *   <li>平台类（JDK）→ {@code TARGET_PROVIDED_BY_PLATFORM}，跳过，不算我们的缺口；</li>
 *   <li>制品自己的类放进 {@code Targets.modClasses} → 真的落地，台账 {@code owner=MOD}。</li>
 * </ul>
 */
class OptionalTargetSkipTest {

    private static final String PSEUDO = "Lorg/spongepowered/asm/mixin/Pseudo;";

    private static byte[] withPseudo(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes);
        ClassWriter writer = new ClassWriter(0);
        reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
            @Override
            public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
                AnnotationVisitor inner = super.visitAnnotation(descriptor, visible);
                return inner;
            }

            @Override
            public void visitEnd() {
                AnnotationVisitor pseudo = super.visitAnnotation(PSEUDO, true);
                if (pseudo != null) {
                    pseudo.visitEnd();
                }
                super.visitEnd();
            }
        }, 0);
        return writer.toByteArray();
    }

    private static MixinFixture mixinTargeting(String targetClass, String member) {
        return MixinFixture.of("com.example.mixin.OptionalMixin")
                .targets(targetClass)
                .handler("onHit", "()V", Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, MixinFixture.INJECT,
                        elements -> elements.selectors(member).at("HEAD"));
    }

    @Test
    void pseudoMixinSkipsAnAbsentTargetInsteadOfRefusingIt() {
        byte[] bytes = withPseudo(mixinTargeting("bench.Host", "tick()V").build());
        InjectionEngine.Outcome outcome = InjectionEngine.apply(
                List.of(new InjectionEngine.MixinSource("com.example.mixin.OptionalMixin", bytes)),
                InjectionEngine.Targets.ofHosts(Map.of()));

        List<InjectionEngine.LedgerEntry> skipped = outcome.of(InjectionEngine.Status.SKIPPED);
        assertEquals(1, skipped.size(), outcome.ledger().toString());
        assertEquals("SKIPPED_OPTIONAL_TARGET", skipped.get(0).code());
        assertEquals("ABSENT", skipped.get(0).owner());
        assertTrue(outcome.of(InjectionEngine.Status.REFUSED).isEmpty(), "可选目标跳过不是拒绝");
        assertTrue(outcome.transformedClasses().isEmpty(), "跳过的类不许产出字节");
        assertTrue(outcome.complete(), "跳过不影响台账完整性");
    }

    @Test
    void nonPseudoMixinStillRefusesAnAbsentTarget() {
        InjectionEngine.Outcome outcome = InjectionEngine.apply(
                List.of(new InjectionEngine.MixinSource("com.example.mixin.OptionalMixin",
                        mixinTargeting("bench.Host", "tick()V").build())),
                InjectionEngine.Targets.ofHosts(Map.of()));

        assertTrue(outcome.of(InjectionEngine.Status.SKIPPED).isEmpty(), outcome.ledger().toString());
        List<InjectionEngine.LedgerEntry> refused = outcome.of(InjectionEngine.Status.REFUSED);
        assertEquals(1, refused.size(), outcome.ledger().toString());
        assertEquals("TARGET_CLASS_ABSENT", refused.get(0).code());
        assertFalse(outcome.complete(), "拒绝必须让台账不完整");
    }

    @Test
    void platformTargetIsSkippedNotRefused() {
        InjectionEngine.Outcome outcome = InjectionEngine.apply(
                List.of(new InjectionEngine.MixinSource("com.example.mixin.OptionalMixin",
                        mixinTargeting("java.util.concurrent.CompletableFuture", "thenApply").build())),
                InjectionEngine.Targets.ofHosts(Map.of()));

        List<InjectionEngine.LedgerEntry> skipped = outcome.of(InjectionEngine.Status.SKIPPED);
        assertEquals(1, skipped.size(), outcome.ledger().toString());
        assertEquals("TARGET_PROVIDED_BY_PLATFORM", skipped.get(0).code());
        assertEquals("PLATFORM", skipped.get(0).owner());
        assertTrue(outcome.of(InjectionEngine.Status.REFUSED).isEmpty());
    }

    @Test
    void modOwnClassIsInjectedAndTaggedMod() {
        byte[] modClass = TransformFixtures.handlerClass("mods.sodium.FluidRenderer", "render()V");
        InjectionEngine.Outcome outcome = InjectionEngine.apply(
                List.of(new InjectionEngine.MixinSource("com.example.mixin.OptionalMixin",
                        mixinTargeting("mods.sodium.FluidRenderer", "render()V").build())),
                new InjectionEngine.Targets(Map.of(), Map.of("mods/sodium/FluidRenderer", modClass)));

        List<InjectionEngine.LedgerEntry> applied = outcome.of(InjectionEngine.Status.APPLIED);
        assertEquals(1, applied.size(), outcome.ledger().toString());
        assertEquals("MOD", applied.get(0).owner());
        assertTrue(outcome.transformedClasses().containsKey("mods/sodium/FluidRenderer"),
                "模组自有类的改写字节必须返回，装配方才能用它 defineClass");
    }
}
