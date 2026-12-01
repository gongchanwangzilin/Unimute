package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.Attribution;
import dev.unimute.failure.CapabilityGapCodes;
import dev.unimute.failure.FailureClassifier;
import dev.unimute.failure.FailureKind;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.RefusalTally;
import dev.unimute.failure.Refusals;
import dev.unimute.preflight.InjectionTargetRegistry;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * `required=true` 的目标缺失时，**唯一变量是视野完整度**：完整则拒绝并点名模组，不完整则记债并继续加载。
 *
 * <p>为什么要成对：这两半各自单独存在时，另一条判据就成了常量——只留「归模组」那半，我们会把「没看清」
 * 记到模组头上；只留「归我方」那半，缺功能的制品会被静默放过去，玩家在运行期才发现少了一次注入。
 *
 * <p>两半用**同一件制品、同一个缺失目标、同一份解析回答**，只换注册表对覆盖度的表态。结论的差别只应该
 * 来自这一格：{@code COMPLETE} 时「查不到」是结论（本版本确实没有这个类），其余一切档位它都只是「没证」。
 *
 * <p>为什么归在这一层：判据的入口是 {@link LoaderPipeline#load}——产物判决（拒绝 / 计划）与四桶计数都在
 * 这里成形。制品的形态由 {@link ModJarBuilder} 现场造，不新增测试专用入口。
 */
class RequiredTargetViewDecisionTest {

    private static final String TARGET = "net.minecraft.client.MinecraftClient";
    private static final String MEMBER = "tick()V";

    /** 视野完整：目标缺失是模组声明落空，必须拒绝、点名模组，并落进 MOD_DEFECT 那一个桶。 */
    @Test
    void completeViewRefusesAndNamesTheMod(@TempDir Path directory) throws IOException {
        LoaderPipeline.Verdict verdict = new LoaderPipeline()
                .load(List.of(requiredTargetMod(directory)),
                        view(InjectionTargetRegistry.ClassCoverage.COMPLETE, 3));

        LoaderPipeline.Verdict.Refused refused = assertInstanceOf(
                LoaderPipeline.Verdict.Refused.class, verdict,
                () -> "索引在该命名空间上完整 + required=true 的目标缺失 = 模组声明落空，必须拒绝: " + verdict);
        assertEquals(1, refused.refusals().size(),
                () -> "一件制品一条目标，只该产出一条记录: " + refused.refusals());
        LoadRefusal only = refused.refusals().get(0);
        assertEquals(FailureKind.MOD_DEFECT, only.kind(), () -> "视野完整时责任在模组: " + only);
        assertEquals(CapabilityGapCodes.Code.MIXIN_REQUIRED_TARGET_UNRESOLVED.code(), only.code(),
                () -> "必须点名具体码，不许退化成「只要拒绝就行」: " + only);
        assertEquals("examplemod", only.subject(), () -> "拒绝必须点名是哪个模组: " + only);

        Map<RefusalTally.Bucket, Integer> buckets = refused.tally().byBucket();
        assertEquals(1, buckets.get(RefusalTally.Bucket.MOD_DEFECT), () -> "这条只能进 MOD_DEFECT: " + buckets);
        assertEquals(0, buckets.get(RefusalTally.Bucket.CAPABILITY_GAP),
                () -> "视野完整时它不是我们的债: " + buckets);
        assertEquals(0, buckets.get(RefusalTally.Bucket.LOADER_DEFECT), () -> "也不是加载器缺陷: " + buckets);
        assertEquals(0, buckets.get(RefusalTally.Bucket.MOD_CONFLICT), () -> "更不是冲突: " + buckets);
        assertEquals(1, refused.tally().total(), () -> "一条记录只能计一次: " + buckets);
    }

    /**
     * 视野不完整：同一件制品、同一个缺失目标，只把覆盖度换成 INCOMPLETE——「查不到」不是结论，
     * 记一条缺口债并让制品照常进运行期（注入摘掉，入口点与注册仍然照跑）。
     */
    @Test
    void incompleteViewRecordsTheDebtAndStillLoads(@TempDir Path directory) throws IOException {
        LoaderPipeline pipeline = new LoaderPipeline();
        LoaderPipeline.Verdict verdict = pipeline.load(
                List.of(requiredTargetMod(directory)),
                view(InjectionTargetRegistry.ClassCoverage.INCOMPLETE, 0));

        LoaderPipeline.Verdict.Planned planned = assertInstanceOf(
                LoaderPipeline.Verdict.Planned.class, verdict,
                () -> "视野不全时「查不到」不是结论：这条只能记债并继续加载: " + verdict);
        assertTrue(planned.modIds().contains("examplemod"),
                () -> "制品本身仍然要进运行期，缺的只是这一次注入: " + planned.modIds());
        assertTrue(planned.plan().bySlot().isEmpty(),
                () -> "目标不在视野里，不许计划出注入: " + planned.plan());

        List<String> debts = pipeline.unmappedDebts();
        assertTrue(debts.stream().anyMatch(debt -> debt.contains(TARGET + "#" + MEMBER)),
                () -> "缺口必须点名是哪个目标没落地: " + debts);
        assertTrue(debts.stream().noneMatch(debt -> debt.contains("MIXIN_REQUIRED_TARGET_UNRESOLVED")),
                () -> "视野不全时不许把责任记到模组头上: " + debts);
    }

    /** 同一件制品：`fabric.mod.json` + 一份 `required=true` 的 Mixin 配置 + 用 @Overwrite 打 tick()V 的 Mixin。 */
    private static Path requiredTargetMod(Path directory) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("fabric.mod.json", ModJarBuilder.MINIMAL_METADATA.getBytes(StandardCharsets.UTF_8));
        entries.put("examplemod.mixins.json", """
                {
                  "required": true,
                  "package": "com.example.mixin",
                  "mixins": ["ExampleMixin"]
                }
                """.getBytes(StandardCharsets.UTF_8));
        entries.put("com/example/mod/ExampleMod.class", ModJarBuilder.classBytes("com.example.mod.ExampleMod"));
        entries.put("com/example/mixin/ExampleMixin.class", ModJarBuilder.classBytes("com.example.mixin.ExampleMixin"));
        return ModJarBuilder.write(directory.resolve("mods"), "examplemod-1.0.0.jar", entries);
    }

    /**
     * 只换覆盖度那一格的注册表：解析回答逐字相同（「这个类不在索引里」），证据三栏随覆盖度一起给。
     *
     * <p>解析回答用原码 {@code MIXIN_TARGET_CLASS_UNRESOLVED}，正是「视野完整」时真实注册表给出的那个形态；
     * 这样两半的唯一变量才真的只是覆盖度，而不是顺带换了一套拒绝拼写。
     */
    private static InjectionTargetRegistry view(InjectionTargetRegistry.ClassCoverage coverage, int libraries) {
        return new InjectionTargetRegistry() {

            @Override
            public Resolution resolve(String targetClass, String member) {
                String slot = targetClass + "#" + member;
                return new Resolution.Unresolved(Refusals.refuse(new FailureClassifier.Draft(
                        CapabilityGapCodes.Code.MIXIN_TARGET_CLASS_UNRESOLVED.code(),
                        slot,
                        "CLS-005",
                        "夹具视野把 " + slot + " 判成宿主索引里没有这个类",
                        new Attribution.LoaderInternal(
                                "view-stand-in", "夹具只回答「类不在索引里」，不回答「它是否不存在」", true))));
            }

            @Override
            public ClassCoverage classCoverage(String targetClass) {
                return coverage;
            }

            @Override
            public OptionalInt libraryJarCount() {
                return OptionalInt.of(libraries);
            }

            @Override
            public IndexSource indexSource() {
                return coverage == ClassCoverage.COMPLETE
                        ? new IndexSource("client-jar+libraries", false)
                        : new IndexSource("host-jar", false);
            }
        };
    }
}
