package dev.unimute.preflight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.Attribution;
import dev.unimute.failure.FailureKind;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.ir.UmIr;
import dev.unimute.preflight.InjectionTargetRegistry.ClassCoverage;
import dev.unimute.preflight.InjectionTargetRegistry.IndexSource;
import dev.unimute.preflight.InjectionTargetRegistry.Resolution;
import dev.unimute.preflight.host.JarInjectionTargetRegistry;
import dev.unimute.testsupport.IrFixtures;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 「模组缺陷」与「加载器缺陷」的分界必须在被解析目标的缺失上真的分一次类。
 *
 * <p>规矩来自主导者：索引完整度是<b>举证责任</b>的开关，不是好看的分级——索引完整时「类查不到」说的是
 * 「本版本确实没有这个类」（模组缺陷 `MIXIN_REQUIRED_TARGET_UNRESOLVED`），索引不完整时它说的是
 * 「我们没看清」（加载器缺陷 `MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT`）。
 *
 * <p>两条用例必须是<b>一对</b>：只有「归模组」那条会把误判的风险压到模组头上，只有「归我方」那条会让
 * 这条分类永远是常量。同一个缺失目标、同一份模组，唯一变量是注册表回答的 {@link ClassCoverage}。
 *
 * <p>为什么注册表用测试替身而不是等 L3 的产出点：这两条验的是**我们这边的分支结构**——给定
 * {@code COMPLETE}，归因必须翻成模组；给定 {@code INCOMPLETE}/{@code UNKNOWN}，必须留在我方。
 * 替身覆盖 `classCoverage`，解析能力照旧由真实的 {@link JarInjectionTargetRegistry} 提供，
 * 所以「类不存在」这件事仍然是真的（宿主 jar 里确实没有这个类）。
 */
class MixinRequiredTargetAttributionTest {

    private static final String PRESENT = "test.host.Present";
    private static final String ABSENT = "test.host.NoSuchClass";
    private static final String MOD_ID = "examplemod";
    private static final String TICK = "tick()V";

    @Test
    void completeIndexBlamesTheMod(@TempDir Path temp) throws IOException {
        LoadRefusal refusal = requiredTargetRefusal(temp, ClassCoverage.COMPLETE);

        assertEquals("MIXIN_REQUIRED_TARGET_UNRESOLVED", refusal.code(),
                "索引完整 + 类确实不存在 = 模组缺陷：这条拒绝必须真的产得出来");
        assertEquals(FailureKind.MOD_DEFECT, refusal.kind(), "归模组的拒绝必须是模组缺陷");
        assertInstanceOf(Attribution.SingleModArtifact.class, refusal.attribution(),
                "归模组必须落在 SingleModArtifact 上，而不是我方内部缺陷");
        assertTrue(refusal.detail().contains(
                        "coverage=COMPLETE libs=3 source=client-jar+libraries provenance=none"),
                "四栏必须同一次取出、同一行打印：coverage / libs / source / provenance");
        assertTrue(refusal.detail().contains("本版本确实没有这个类"),
                "理由要写清判据：索引完整，所以「查不到」就是结论");
        assertTrue(refusal.detail().contains(ABSENT + "#" + TICK), "理由要带目标与成员");
    }

    @Test
    void incompleteIndexKeepsTheBlameOnUs(@TempDir Path temp) throws IOException {
        for (ClassCoverage coverage : List.of(ClassCoverage.INCOMPLETE, ClassCoverage.UNKNOWN)) {
            LoadRefusal refusal = requiredTargetRefusal(temp, coverage);

            assertEquals("MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT", refusal.code(),
                    "索引不完整时「查不到」不是结论（" + coverage + "）");
            assertInstanceOf(Attribution.LoaderInternal.class, refusal.attribution(),
                    "举证责任在我们这边：索引不全时不许归模组（" + coverage + "）");
            assertTrue(refusal.detail().contains(
                            "coverage=" + coverage + " libs=0 source=class-directory provenance=none"),
                    "四栏必须同一次取出、同一行打印（" + coverage + "）");
        }
    }

    /**
     * 库条数取不到时，那一栏必须印 {@code libs=?}，**不许印成 {@code libs=0}**。
     *
     * <p>同一行字里的两个相反结论：{@code libs=0} 是一个事实（一条库都没并，那正是「索引不全」的证据），
     * {@code libs=?} 是「我们没取到这个数」。把后者印成前者，读者会照着那一行下判断，
     * 而判断的方向恰好是反的。
     */
    @Test
    void unknownLibraryCountIsNotRenderedAsZero(@TempDir Path temp) throws IOException {
        UmIr.Mod mod = IrFixtures.mod(MOD_ID,
                List.of(IrFixtures.target(ABSENT, TICK, UmIr.InjectionStrategy.INJECT)));
        MixinPreflight.Result result = new MixinPreflight().check(
                List.of(mod), coverageOf(registry(temp), ClassCoverage.UNKNOWN, OptionalInt.empty()));

        MixinPreflight.Result.Refused refused =
                assertInstanceOf(MixinPreflight.Result.Refused.class, result);
        String detail = refused.refusals().get(0).detail();
        assertTrue(detail.contains("libs=?"), "取不到的库条数必须印成问号：" + detail);
        assertFalse(detail.contains("libs=0"), "「没取到」不许印成「一条都没并」：" + detail);
    }

    /** 同一个缺失目标、同一份模组，只换注册表对索引完整度的回答。 */
    private static LoadRefusal requiredTargetRefusal(Path temp, ClassCoverage coverage) throws IOException {
        UmIr.Mod mod = IrFixtures.mod(MOD_ID,
                List.of(IrFixtures.target(ABSENT, TICK, UmIr.InjectionStrategy.INJECT)));
        OptionalInt libs = OptionalInt.of(coverage == ClassCoverage.COMPLETE ? 3 : 0);
        MixinPreflight.Result result = new MixinPreflight().check(
                List.of(mod), coverageOf(registry(temp), coverage, libs));
        MixinPreflight.Result.Refused refused =
                assertInstanceOf(MixinPreflight.Result.Refused.class, result, "required=true 的目标缺失必须拒绝");
        assertEquals(1, refused.refusals().size(), "一件制品一条目标，只该产出一条拒绝");
        return refused.refusals().get(0);
    }

    /**
     * 覆盖完整度回答的注册表：解析照旧交给真实实现，只让 {@code classCoverage} 说出指定那一档。
     *
     * <p>{@code COMPLETE} 配 {@code libs=3}、其余配 {@code libs=0}，正是 L3 三档回答的真实形状——
     * 「完整」这个结论只有「客户端 jar + 已并入库清单」才说得出，所以它必然带着非零的库条数。
     */
    private static InjectionTargetRegistry coverageOf(
            InjectionTargetRegistry delegate, ClassCoverage coverage, OptionalInt libs) {
        return new InjectionTargetRegistry() {
            @Override
            public ClassCoverage classCoverage(String targetClass) {
                return coverage;
            }

            @Override
            public OptionalInt libraryJarCount() {
                return libs;
            }

            @Override
            public IndexSource indexSource() {
                return coverage == ClassCoverage.COMPLETE
                        ? new IndexSource("client-jar+libraries", false)
                        : new IndexSource("class-directory", false);
            }

            @Override
            public Resolution resolve(String targetClass, String member) {
                return delegate.resolve(targetClass, member);
            }
        };
    }

    private static JarInjectionTargetRegistry registry(Path temp) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(entry(PRESENT), classFile(PRESENT, "java.lang.Object", TICK));
        return JarInjectionTargetRegistry.fromHostJar(ModJarBuilder.write(temp, "attribution-host.jar", entries));
    }

    private static String entry(String className) {
        return className.replace('.', '/') + ".class";
    }

    /** 合成真实的 class 字节码：指定二进制类名、父类与一个无参 void 方法。 */
    private static byte[] classFile(String className, String superClassName, String... methods) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(
                Opcodes.V21,
                Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                className.replace('.', '/'),
                null,
                superClassName.replace('.', '/'),
                null);
        for (String method : methods) {
            int paren = method.indexOf('(');
            MethodVisitor visitor = writer.visitMethod(
                    Opcodes.ACC_PUBLIC, method.substring(0, paren), method.substring(paren), null, null);
            visitor.visitCode();
            visitor.visitInsn(Opcodes.RETURN);
            visitor.visitMaxs(1, 1);
            visitor.visitEnd();
        }
        writer.visitEnd();
        return writer.toByteArray();
    }
}
