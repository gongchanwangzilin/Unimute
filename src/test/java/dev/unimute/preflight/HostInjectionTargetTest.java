package dev.unimute.preflight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.FailureKind;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.ir.UmIr;
import dev.unimute.preflight.InjectionTargetRegistry.Resolution;
import dev.unimute.preflight.host.HostClassIndex;
import dev.unimute.preflight.host.JarInjectionTargetRegistry;
import dev.unimute.testsupport.IrFixtures;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * M2 · 宿主类结构索引与注入目标解析。
 *
 * <p>断言的落点全部是可核对的事实：结构化解析结果、具体拒绝码、条款、归因标签、排序后的类/方法/父类集合。
 * 负向用例走真实字节码（{@link ModJarBuilder#classBytes}）构造的宿主，不使用伪造字符串。
 */
class HostInjectionTargetTest {

    private static final String MINECRAFT = IrFixtures.MINECRAFT;
    private static final String TICK = IrFixtures.TICK;
    private static final String EXAMPLE_MOD = "com.example.mod.ExampleMod";
    private static final List<String> SORTED_CLASS_NAMES = List.of(EXAMPLE_MOD, MINECRAFT);

    @Test
    void resolvesDeclaredMethodInHostJar(@TempDir Path temp) throws IOException {
        JarInjectionTargetRegistry registry = JarInjectionTargetRegistry.fromHostJar(hostJar(temp, MINECRAFT));

        Resolution.Resolved resolved =
                assertInstanceOf(Resolution.Resolved.class, registry.resolve(MINECRAFT, TICK));
        assertEquals(MINECRAFT, resolved.declaredBy(), "目标类自身声明时，真实声明者就是目标类");

        Resolution.Unresolved absent = assertInstanceOf(Resolution.Unresolved.class, registry.resolve(MINECRAFT, "jump()V"));
        LoadRefusal refusal = absent.refusal();
        assertEquals("MIXIN_TARGET_MEMBER_UNRESOLVED", refusal.code());
        assertEquals("CLS-005", refusal.clause());
        // 产出点声明 coverage=COMPLETE，即我们有正面证据说视野是完整的，此形态归模组。
        // 若这里改回 LOADER_DEFECT，是在把我们自己判据的缺陷钉成规格。
        assertEquals(FailureKind.MOD_DEFECT, refusal.kind());
        assertEquals(MINECRAFT + "#jump()V", refusal.subject());
    }

    @Test
    void classPresenceAloneDoesNotResolveMember(@TempDir Path temp) throws IOException {
        JarInjectionTargetRegistry registry = JarInjectionTargetRegistry.fromHostJar(hostJar(temp, MINECRAFT));

        assertTrue(registry.index().declaresClass(MINECRAFT), "宿主里确实有这个类");
        assertFalse(resolved(registry, MINECRAFT, "jump()V"), "类存在但方法不存在时必须判否");
        assertFalse(resolved(registry, MINECRAFT, "tick(I)V"), "同名不同描述符是不同注入目标");

        Resolution.Unresolved absentName =
                assertInstanceOf(Resolution.Unresolved.class, registry.resolve(MINECRAFT, "jump()V"));
        assertEquals("MIXIN_TARGET_MEMBER_UNRESOLVED", absentName.refusal().code());
        assertTrue(absentName.refusal().detail().contains("tick()V"), "拒绝理由必须列出该类真实声明的方法");

        Resolution.Unresolved mismatch =
                assertInstanceOf(Resolution.Unresolved.class, registry.resolve(MINECRAFT, "tick(I)V"));
        assertEquals(
                "MIXIN_TARGET_SIGNATURE_NOT_PROVEN",
                mismatch.refusal().code(),
                "同名不同描述符：签名族，不是成员缺失");
        assertNotEquals("MIXIN_TARGET_MEMBER_UNRESOLVED", mismatch.refusal().code(), "不得退化成成员缺失");
        assertTrue(mismatch.refusal().detail().contains("tick()V"), "同名候选必须写进 detail");
    }

    @Test
    void indexesClassesDirectoryAsHost(@TempDir Path temp) throws IOException {
        Path classes = temp.resolve("classes");
        writeClassFiles(classes, List.of(MINECRAFT, EXAMPLE_MOD));

        JarInjectionTargetRegistry registry = JarInjectionTargetRegistry.fromClassesDirectory(classes);

        assertEquals(SORTED_CLASS_NAMES, List.copyOf(registry.index().classNames()));
        assertTrue(resolved(registry, MINECRAFT, TICK));
        assertFalse(resolved(registry, MINECRAFT, "jump()V"));
        assertEquals(
                List.of("java.lang.Object"),
                registry.index().facts(MINECRAFT).orElseThrow().superClassName().stream().toList(),
                "classes 目录路径同样记录父类二进制名");
    }

    @Test
    void indexIsDeterministicRegardlessOfEntryOrder(@TempDir Path temp) throws IOException {
        Map<String, byte[]> forward = hostEntries(MINECRAFT, EXAMPLE_MOD);
        Map<String, byte[]> reversed = reversed(forward);

        HostClassIndex first = HostClassIndex.ofJar(ModJarBuilder.write(temp, "host-forward.jar", forward));
        HostClassIndex second = HostClassIndex.ofJar(ModJarBuilder.write(temp, "host-reversed.jar", reversed));
        HostClassIndex again = HostClassIndex.ofJar(temp.resolve("host-forward.jar"));

        assertEquals(SORTED_CLASS_NAMES, List.copyOf(first.classNames()));
        assertEquals(first.snapshot(), second.snapshot(), "条目顺序不得影响索引内容");
        assertEquals(first.snapshot(), again.snapshot(), "同一宿主两次索引必须相等");
        assertTrue(first.declaredMethods(MINECRAFT).orElseThrow().contains(TICK));
        assertEquals(
                List.of("java.lang.Object"),
                first.facts(MINECRAFT).orElseThrow().superClassName().stream().toList(),
                "父类二进制名进入确定性快照");
    }

    @Test
    void corruptClassAbortsIndexingInsteadOfBeingSkipped(@TempDir Path temp) throws IOException {
        Map<String, byte[]> entries = hostEntries(MINECRAFT);
        entries.put("net/minecraft/client/Broken.class", new byte[] {0x00, 0x01, 0x02, 0x03});
        Path jar = ModJarBuilder.write(temp, "host-broken.jar", entries);

        HostClassIndex.CorruptClassException thrown =
                assertThrows(HostClassIndex.CorruptClassException.class, () -> HostClassIndex.ofJar(jar));

        assertEquals("net/minecraft/client/Broken.class", thrown.origin());
        assertTrue(thrown.getMessage().contains("net/minecraft/client/Broken.class"));
        assertTrue(thrown.getMessage().contains("中止建索引"));
        assertThrows(HostClassIndex.CorruptClassException.class, () -> JarInjectionTargetRegistry.fromHostJar(jar));
    }

    @Test
    void preflightRefusesWhenHostLacksTarget(@TempDir Path temp) throws IOException {
        JarInjectionTargetRegistry registry =
                JarInjectionTargetRegistry.fromHostJar(hostJar(temp, EXAMPLE_MOD));
        UmIr.Mod mod = IrFixtures.mod("examplemod", List.of(IrFixtures.overwriteTick()));

        MixinPreflight.Result.Refused refused = assertInstanceOf(
                MixinPreflight.Result.Refused.class, new MixinPreflight().check(List.of(mod), registry));

        LoadRefusal refusal = refused.refusals().get(0);
        // 旧断言写的是「required=true 统一按目标缺失拒绝、记模组缺陷」。现在这一档归因跟着覆盖证据走：
        // 索引里只有模组自己的类，没有任何证据说明「MC 的类我们看全了」，所以只能记我们的债
        // （MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT）；拿不到完整覆盖就当模组缺陷，等于把「我们没看清」
        // 写成「模组坏了」——那正是 CLS-004 默认拒绝要挡的方向。
        // 旧期望（MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT / CLASS_UNRESOLVED）早于 L3 的 a03c90423：
        // 那之后「目标是官方名、而我们手上没有投影表」这一档有专门的码——它说的是「我们没把名字投过去」，
        // 不是「这个类不存在」，也不是「模组写错了」。归因仍是 LOADER_DEFECT。
        assertEquals(
                "MIXIN_TARGET_NAME_NOT_PROJECTED",
                refusal.code(),
                "官方名 + 无投影：归我方债（名字没投过去），不是目标缺失");
        assertEquals(FailureKind.LOADER_DEFECT, refusal.kind());
        assertTrue(refusal.detail().contains("MIXIN_TARGET_CLASS_UNRESOLVED"), "detail 保留类缺失码");
        assertEquals("examplemod", refusal.subject(), "subject 是模组标识");
        assertTrue(refusal.detail().contains(MINECRAFT + "#" + TICK));
        assertTrue(refusal.detail().contains("class#member"), "detail 保留声明的 path");
        assertTrue(refusal.detail().contains("#tick()V"), "detail 保留声明的 pointer");
    }

    @Test
    void preflightAcceptsWhenHostDeclaresTarget(@TempDir Path temp) throws IOException {
        JarInjectionTargetRegistry registry =
                JarInjectionTargetRegistry.fromHostJar(hostJar(temp, MINECRAFT, EXAMPLE_MOD));
        UmIr.Mod mod = IrFixtures.mod("examplemod", List.of(IrFixtures.overwriteTick()));

        MixinPreflight.Result.Accepted accepted = assertInstanceOf(
                MixinPreflight.Result.Accepted.class, new MixinPreflight().check(List.of(mod), registry));

        String slot = MINECRAFT + "#" + TICK;
        assertEquals(Set.of(slot), accepted.plan().bySlot().keySet());
        MixinPreflight.SlotClaim claim = accepted.plan().bySlot().get(slot).get(0);
        assertEquals("examplemod", claim.modId());
        assertEquals(UmIr.InjectionStrategy.OVERWRITE, claim.strategy());
        assertEquals(MINECRAFT, claim.targetClass());
        assertEquals(TICK, claim.member());
    }

    @Test
    void emptyHostResolvesNothingAndStillConstructs(@TempDir Path temp) throws IOException {
        JarInjectionTargetRegistry fromEmptyJar = JarInjectionTargetRegistry.fromHostJar(
                ModJarBuilder.write(temp, "host-empty.jar", new LinkedHashMap<>()));
        JarInjectionTargetRegistry fromEmptyDirectory = JarInjectionTargetRegistry.fromClassesDirectory(
                Files.createDirectories(temp.resolve("empty-classes")));

        for (JarInjectionTargetRegistry registry : List.of(fromEmptyJar, fromEmptyDirectory)) {
            assertEquals(0, registry.index().classCount());
            assertFalse(resolved(registry, MINECRAFT, TICK));
            Resolution.Unresolved unresolved =
                    assertInstanceOf(Resolution.Unresolved.class, registry.resolve(MINECRAFT, TICK));
            // 空索引 + 官方名：证据只够说「这个名字我们没有投影表」，不够说「这个类不存在」。
            assertEquals("MIXIN_TARGET_NAME_NOT_PROJECTED", unresolved.refusal().code());
        }
    }

    @Test
    void constructorsAndStaticInitializersAreResolvedFromTheMemberTable(@TempDir Path temp) throws IOException {
        JarInjectionTargetRegistry registry = JarInjectionTargetRegistry.fromHostJar(hostJar(temp, MINECRAFT));

        assertTrue(
                registry.index().declaredMethods(MINECRAFT).orElseThrow().contains("<init>()V"),
                "宿主类确实声明了构造器：拒绝必须来自范围限制，而不是“看不见它”");

        // 旧断言记的是「构造器与静态初始化器一律 SCOPE_UNSUPPORTED」，该口径已被 L3 的构造器承载实现取代：
        // 上游把 <init>/<clinit> 当普通方法解析（语料里 53 条 initializer 目标在原版 Fabric 上都能跑），
        // 所以类里声明了就命中；没声明才落到「成员不存在」。
        assertTrue(resolved(registry, MINECRAFT, "<init>()V"), "类里声明了构造器，就必须解析成它");

        assertEquals(
                "MIXIN_TARGET_MEMBER_UNRESOLVED",
                assertInstanceOf(Resolution.Unresolved.class, registry.resolve(MINECRAFT, "<clinit>()V"))
                        .refusal()
                        .code(),
                "桩类没有声明 <clinit>()V：这一档现在是「成员不存在」，不再是「范围不支持」");
    }

    @Test
    void bareMemberNameResolvesWhenUniqueAndMalformedTextIsStillRefused(@TempDir Path temp) throws IOException {
        JarInjectionTargetRegistry registry = JarInjectionTargetRegistry.fromHostJar(hostJar(temp, MINECRAFT));

        // 2026-11-29 改：裸名是 Mixin 上游允许的写法，唯一命中即定（冻结口径见 JarInjectionTargetBareNameTest）。
        // 本桩类只有一个 tick → 必须解析成真实的 name+descriptor，不许拒、更不许猜。
        Resolution.Resolved bare =
                assertInstanceOf(Resolution.Resolved.class, registry.resolve(MINECRAFT, "tick"));
        assertEquals(TICK, bare.member(), "唯一命中必须带出真实 name+descriptor");
        assertEquals(MINECRAFT, bare.declaredBy());

        for (String broken : List.of("tick(", "tick()Vx")) {
            assertEquals(
                    "MIXIN_TARGET_MEMBER_MALFORMED",
                    assertInstanceOf(Resolution.Unresolved.class, registry.resolve(MINECRAFT, broken))
                            .refusal()
                            .code(),
                    "只有语法真坏的串才判畸形: " + broken);
        }
    }

    private static boolean resolved(JarInjectionTargetRegistry registry, String targetClass, String member) {
        return registry.resolve(targetClass, member) instanceof Resolution.Resolved;
    }

    private static Path hostJar(Path directory, String... classNames) throws IOException {
        return ModJarBuilder.write(directory, "host-1.0.0.jar", hostEntries(classNames));
    }

    private static Map<String, byte[]> hostEntries(String... classNames) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        for (String className : classNames) {
            entries.put(className.replace('.', '/') + ".class", ModJarBuilder.classBytes(className));
        }
        return entries;
    }

    private static void writeClassFiles(Path classesRoot, List<String> classNames) throws IOException {
        for (String className : classNames) {
            Path file = classesRoot.resolve(className.replace('.', '/') + ".class");
            Files.createDirectories(file.getParent());
            Files.write(file, ModJarBuilder.classBytes(className));
        }
    }

    private static Map<String, byte[]> reversed(Map<String, byte[]> entries) {
        List<String> keys = new ArrayList<>(entries.keySet());
        List<String> ordered = new ArrayList<>();
        for (int index = keys.size() - 1; index >= 0; index--) {
            ordered.add(keys.get(index));
        }
        Map<String, byte[]> flipped = new LinkedHashMap<>();
        for (String key : ordered) {
            flipped.put(key, entries.get(key));
        }
        return flipped;
    }
}
