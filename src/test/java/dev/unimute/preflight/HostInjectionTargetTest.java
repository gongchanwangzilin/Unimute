package dev.unimute.preflight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.FailureKind;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.ir.UmIr;
import dev.unimute.preflight.host.HostClassIndex;
import dev.unimute.preflight.host.JarInjectionTargetRegistry;
import dev.unimute.preflight.host.JarInjectionTargetRegistry.Resolution;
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
 * <p>断言的落点全部是可核对的事实：解析布尔值、拒绝码、条款、归因标签、排序后的类/方法集合。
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

        assertTrue(registry.resolves(MINECRAFT, TICK));

        Resolution.Unresolved absent = assertInstanceOf(Resolution.Unresolved.class, registry.resolve(MINECRAFT, "jump()V"));
        assertFalse(registry.resolves(MINECRAFT, "jump()V"));
        LoadRefusal refusal = absent.refusal();
        assertEquals("MIXIN_TARGET_MEMBER_UNRESOLVED", refusal.code());
        assertEquals("CLS-005", refusal.clause());
        assertEquals(FailureKind.LOADER_DEFECT, refusal.kind());
        assertEquals(MINECRAFT + "#jump()V", refusal.subject());
    }

    @Test
    void classPresenceAloneDoesNotResolveMember(@TempDir Path temp) throws IOException {
        JarInjectionTargetRegistry registry = JarInjectionTargetRegistry.fromHostJar(hostJar(temp, MINECRAFT));

        assertTrue(registry.index().declaresClass(MINECRAFT), "宿主里确实有这个类");
        assertFalse(registry.resolves(MINECRAFT, "jump()V"), "类存在但方法不存在时必须判否");
        assertFalse(registry.resolves(MINECRAFT, "tick(I)V"), "同名不同描述符是不同注入目标");

        Resolution.Unresolved unresolved =
                assertInstanceOf(Resolution.Unresolved.class, registry.resolve(MINECRAFT, "tick(I)V"));
        assertEquals("MIXIN_TARGET_MEMBER_UNRESOLVED", unresolved.refusal().code());
        assertTrue(unresolved.refusal().detail().contains("tick()V"), "拒绝理由必须列出该类真实声明的方法");
    }

    @Test
    void indexesClassesDirectoryAsHost(@TempDir Path temp) throws IOException {
        Path classes = temp.resolve("classes");
        writeClassFiles(classes, List.of(MINECRAFT, EXAMPLE_MOD));

        JarInjectionTargetRegistry registry = JarInjectionTargetRegistry.fromClassesDirectory(classes);

        assertEquals(SORTED_CLASS_NAMES, List.copyOf(registry.index().classNames()));
        assertTrue(registry.resolves(MINECRAFT, TICK));
        assertFalse(registry.resolves(MINECRAFT, "jump()V"));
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
        assertEquals("MIXIN_TARGET_UNRESOLVED", refusal.code());
        assertEquals(FailureKind.LOADER_DEFECT, refusal.kind());
        assertTrue(refusal.detail().contains(MINECRAFT + "#" + TICK));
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
            assertFalse(registry.resolves(MINECRAFT, TICK));
            Resolution.Unresolved unresolved =
                    assertInstanceOf(Resolution.Unresolved.class, registry.resolve(MINECRAFT, TICK));
            assertEquals("MIXIN_TARGET_CLASS_UNRESOLVED", unresolved.refusal().code());
        }
    }

    @Test
    void constructorsAndStaticInitializersAreOutOfScope(@TempDir Path temp) throws IOException {
        JarInjectionTargetRegistry registry = JarInjectionTargetRegistry.fromHostJar(hostJar(temp, MINECRAFT));

        assertTrue(
                registry.index().declaredMethods(MINECRAFT).orElseThrow().contains("<init>()V"),
                "宿主类确实声明了构造器：拒绝必须来自范围限制，而不是“看不见它”");

        assertFalse(registry.resolves(MINECRAFT, "<init>()V"));
        assertFalse(registry.resolves(MINECRAFT, "<clinit>()V"));

        Resolution.Unresolved constructor =
                assertInstanceOf(Resolution.Unresolved.class, registry.resolve(MINECRAFT, "<init>()V"));
        assertEquals("MIXIN_TARGET_SCOPE_UNSUPPORTED", constructor.refusal().code());
        assertEquals(
                "MIXIN_TARGET_SCOPE_UNSUPPORTED",
                assertInstanceOf(Resolution.Unresolved.class, registry.resolve(MINECRAFT, "<clinit>()V"))
                        .refusal()
                        .code());
    }

    @Test
    void memberWithoutDescriptorIsRefusedNotGuessed(@TempDir Path temp) throws IOException {
        JarInjectionTargetRegistry registry = JarInjectionTargetRegistry.fromHostJar(hostJar(temp, MINECRAFT));

        assertFalse(registry.resolves(MINECRAFT, "tick"));
        assertFalse(registry.resolves(MINECRAFT, "tick()V vs"));

        Resolution.Unresolved bare = assertInstanceOf(Resolution.Unresolved.class, registry.resolve(MINECRAFT, "tick"));
        assertEquals("MIXIN_TARGET_MEMBER_MALFORMED", bare.refusal().code());
        assertEquals(
                "MIXIN_TARGET_MEMBER_MALFORMED",
                assertInstanceOf(Resolution.Unresolved.class, registry.resolve(MINECRAFT, "tick()V vs"))
                        .refusal()
                        .code());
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
