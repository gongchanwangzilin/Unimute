package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.preflight.InjectionTargetRegistry;
import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 构造器与静态初始化器目标是**合法落点**，按目标类真实成员表解析。
 *
 * <p>依据：13 件真实语料里 453 条 {@code method} 选择器有 53 条（11.7%）打的是
 * {@code <init>}/{@code <clinit>}，这些制品在原版 Fabric/Forge 上都能跑——上游把 {@code <init>}
 * 当普通方法解析。把它们报成「这一版只覆盖方法级」等于把 53 个合法落点判成能力缺口。
 *
 * <p>三态与裸名一致：带描述符且逐字符命中就是它；不带描述符时唯一才定；多个候选列全**不取第一个**。
 */
class HostInitializerTargetTest {

    private static final String OVERLOADED = "net.minecraft.class_2658";
    private static final String SINGLE = "net.minecraft.class_1";

    @Test
    void constructorWithDescriptorResolvesToTheDeclaredOverride(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registry(directory);

        InjectionTargetRegistry.Resolution.Resolved resolved = assertInstanceOf(
                InjectionTargetRegistry.Resolution.Resolved.class,
                registry.resolve(OVERLOADED, "<init>(Lnet/minecraft/class_2540;)V"),
                "构造器带描述符且成员表里有它，必须解析成功，不许再报范围不支持");

        assertEquals(OVERLOADED, resolved.targetClass());
        assertEquals("<init>(Lnet/minecraft/class_2540;)V", resolved.member());
    }

    /**
     * 上游 Mixin 8.5 的口径是「取第一条、其余不注入、不报错」（{@code Quantifier.DEFAULT} max=-1 夹成 1，
     * {@code InjectionInfo.findRootTargets} 到 maxCount 就 break，min=0 不抛）。我们跟随上游，
     * 但必须留一行可读的台账：候选几个、选了哪条、其余几条没注。
     */
    @Test
    void constructorWithoutDescriptorTakesTheFirstCandidateAndRecordsTheChoice(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registry(directory);

        // 多命中：产品答 Multiple（几条、分别是哪几条），台账 `Choice` 里 `expanded` 才是「全部命中」，
        // `chosen` 只是向后兼容地保留第一个。旧断言拿 `resolved.member() + " @" + resolved.declaredBy()`
        // 去比 `chosen`，而多命中之后没有单一 declaredBy——那不是产品缺字段，是这条断言隐含了「唯一」。
        InjectionTargetRegistry.Resolution.Multiple multiple = assertInstanceOf(
                InjectionTargetRegistry.Resolution.Multiple.class,
                registry.resolve(OVERLOADED, "<init>"),
                "多候选时答 Multiple（全部命中），不再拒绝也不再假装唯一");
        assertEquals(2, multiple.count(), "两个构造器都要命中：" + multiple);

        assertEquals(1, registry.choices().size(), "选过就必须留痕");
        JarInjectionTargetRegistry.Choice choice = registry.choices().get(0);
        assertEquals(2, choice.expandCount(), "展开表要把两个构造器都写出来，否则计划报一处、实际注入两处");
        assertTrue(
                choice.chosen().startsWith("<init>("),
                "chosen 保留第一个命中（向后兼容），形状是「名字+描述符」，不许是别的: " + choice.chosen());
        assertEquals(2, choice.candidates());
        assertEquals(1, choice.skipped().size(), "另一个构造器必须记成「未注入」，不许静默消失");
        assertTrue(
                registry.choiceLines().get(0).startsWith("MIXIN_TARGET_FIRST_CANDIDATE_CHOSEN "),
                "观测行要有固定的机器可读前缀: " + registry.choiceLines());
        assertTrue(
                registry.choiceLines().get(0).contains("<init>(Lnet/minecraft/class_2960;Lnet/minecraft/class_2540;)V"),
                "没注入的那条必须带名字+描述符原文: " + registry.choiceLines());
    }

    @Test
    void constructorWithoutDescriptorResolvesWhenItIsUnique(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registry(directory);

        InjectionTargetRegistry.Resolution.Resolved resolved = assertInstanceOf(
                InjectionTargetRegistry.Resolution.Resolved.class,
                registry.resolve(SINGLE, "<init>"),
                "类里只有一个构造器时，不带描述符也必须定得下来");

        assertEquals("<init>()V", resolved.member());
    }

    @Test
    void staticInitializerResolvesToTheDeclaredClinit(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registry(directory);

        InjectionTargetRegistry.Resolution.Resolved resolved = assertInstanceOf(
                InjectionTargetRegistry.Resolution.Resolved.class,
                registry.resolve(OVERLOADED, "<clinit>"),
                "类里确实声明了 <clinit>()V，就必须解析成它");

        assertEquals("<clinit>()V", resolved.member());
    }

    @Test
    void constructorDescriptorThatTheClassDoesNotDeclareIsReportedAsMismatch(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registry(directory);

        InjectionTargetRegistry.Resolution.Unresolved unresolved = assertInstanceOf(
                InjectionTargetRegistry.Resolution.Unresolved.class,
                registry.resolve(OVERLOADED, "<init>()V"),
                "类里没有无参构造器，不能当成命中");

        assertEquals("MIXIN_TARGET_SIGNATURE_MISMATCH", unresolved.refusal().code());
        assertTrue(
                unresolved.refusal().detail().contains("<init>(Lnet/minecraft/class_2540;)V"),
                "拒绝理由必须列出真实存在的同名构造器: " + unresolved.refusal().detail());
    }

    private static JarInjectionTargetRegistry registry(Path directory) throws IOException {
        Path classes = directory.resolve("classes");
        HostIndexNamespaceAliasTest.writeClass(
                classes,
                "net/minecraft/class_2658",
                "<init>(Lnet/minecraft/class_2540;)V",
                "<init>(Lnet/minecraft/class_2960;Lnet/minecraft/class_2540;)V",
                "<clinit>()V");
        HostIndexNamespaceAliasTest.writeClass(classes, "net/minecraft/class_1", "<init>()V");
        return new JarInjectionTargetRegistry(HostClassIndex.ofClassesDirectory(classes));
    }
}
