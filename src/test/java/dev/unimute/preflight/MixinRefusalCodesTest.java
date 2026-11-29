package dev.unimute.preflight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.Attribution;
import dev.unimute.failure.CapabilityGapCodes;
import dev.unimute.failure.FailureKind;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.ir.UmIr;
import dev.unimute.preflight.InjectionTargetRegistry.Resolution;
import dev.unimute.preflight.host.JarInjectionTargetRegistry;
import dev.unimute.testsupport.IrFixtures;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 端到端：Mixin 预检产出的拒绝记录必须携带注册表给出的<b>具体</b>失败码。
 *
 * <p>宿主由 ASM 在测试里现场合成，覆盖类缺失、成员缺失、描述符不一致、范围限制、声明格式错误，
 * 以及一层继承推断的两种结局：父类声明命中（必须通过，不得误拒合法模组）与父类无法推断（能力缺口）。
 */
class MixinRefusalCodesTest {

    private static final String PLAIN = "test.host.Plain";
    private static final String SIG = "test.host.Sig";
    private static final String PARENT = "test.host.Parent";
    private static final String CHILD = "test.host.Child";
    private static final String MID = "test.host.Mid";
    private static final String GRANDCHILD = "test.host.GrandChild";
    private static final String ORPHAN = "test.host.Orphan";
    private static final String MISSING = "test.host.Missing";
    private static final String ABSENT = "test.host.Absent";
    private static final String MOD_ID = "examplemod";
    private static final String TICK = "tick()V";

    @Test
    void memberWithoutDescriptorReportsMalformed(@TempDir Path temp) throws IOException {
        LoadRefusal refusal = singleRefusal(temp, PLAIN, "tick");

        assertRequiredCode(refusal, "MIXIN_TARGET_MEMBER_MALFORMED");
        assertTrue(refusal.detail().contains("不是合法的 name+descriptor"));
    }

    @Test
    void constructorReportsScopeUnsupported(@TempDir Path temp) throws IOException {
        LoadRefusal refusal = singleRefusal(temp, PLAIN, "<init>()V");

        assertRequiredCode(refusal, "MIXIN_TARGET_SCOPE_UNSUPPORTED");
        assertTrue(refusal.detail().contains("构造函数"));
    }

    @Test
    void absentClassReportsClassUnresolved(@TempDir Path temp) throws IOException {
        LoadRefusal refusal = singleRefusal(temp, ABSENT, TICK);

        assertRequiredCode(refusal, "MIXIN_TARGET_CLASS_UNRESOLVED");
        assertTrue(refusal.detail().contains(ABSENT));
    }

    @Test
    void sameNameDifferentDescriptorReportsSignatureMismatch(@TempDir Path temp) throws IOException {
        LoadRefusal refusal = singleRefusal(temp, SIG, "tick(I)V");

        assertRequiredCode(refusal, "MIXIN_TARGET_SIGNATURE_MISMATCH");
        assertTrue(refusal.detail().contains("tick()V"), "detail 必须列出同名候选");
        assertTrue(refusal.detail().contains("tick(J)V"), "detail 必须列出同名候选");
        assertTrue(refusal.detail().contains("描述符不一致"));
    }

    @Test
    void missingMemberOnlyReportedAfterFullChainIsExplored(@TempDir Path temp) throws IOException {
        LoadRefusal refusal = singleRefusal(temp, PLAIN, TICK);

        assertRequiredCode(refusal, "MIXIN_TARGET_MEMBER_UNRESOLVED");
        assertTrue(refusal.detail().contains("继承链已完整探查"));
        assertTrue(refusal.detail().contains("jump()V"), "detail 保留该类真实声明的方法");
    }

    @Test
    void parentOutsideIndexReportsInheritedUnsupported(@TempDir Path temp) throws IOException {
        LoadRefusal refusal = singleRefusal(temp, ORPHAN, TICK);

        assertRequiredCode(refusal, "MIXIN_TARGET_INHERITED_UNSUPPORTED");
        assertTrue(refusal.detail().contains(MISSING), "detail 必须写出不在索引内的父类名");
        // 断言从「写了一句能力边界」换成「写出了断在哪个类型上」：继承推断现在走完整条链，
        // 一句概括不再说明问题在哪，能复查的是断点。码与 MISSING 的断言一条不动。
        assertTrue(refusal.detail().contains("断在"), "detail 必须写出继承链断在哪个类型上");
    }

    @Test
    void parentIndexedButUpperLevelUnsampledReportsInheritedUnsupported(@TempDir Path temp) throws IOException {
        LoadRefusal refusal = singleRefusal(temp, GRANDCHILD, TICK);

        assertRequiredCode(refusal, "MIXIN_TARGET_INHERITED_UNSUPPORTED");
        assertTrue(refusal.detail().contains(MID), "detail 必须写出已索引却未声明该成员的父类名");
        assertTrue(refusal.detail().contains("断在"), "detail 必须写出继承链断在哪个类型上");
    }

    @Test
    void memberDeclaredByDirectParentIsResolvedNotRefused(@TempDir Path temp) throws IOException {
        JarInjectionTargetRegistry registry = registry(temp);
        UmIr.Mod mod = mod(CHILD, TICK);

        Resolution.Resolved resolved = assertInstanceOf(Resolution.Resolved.class, registry.resolve(CHILD, TICK));
        assertEquals(PARENT, resolved.declaredBy(), "一层继承命中时必须带出真实声明者");

        MixinPreflight.Result result = new MixinPreflight().check(List.of(mod), registry);

        MixinPreflight.Result.Accepted accepted = assertInstanceOf(
                MixinPreflight.Result.Accepted.class, result, "父类声明的成员必须可解析，不得误拒合法模组");
        assertEquals(Set.of(CHILD + "#" + TICK), accepted.plan().bySlot().keySet());
    }

    private static LoadRefusal singleRefusal(Path temp, String targetClass, String member) throws IOException {
        UmIr.Mod mod = mod(targetClass, member);
        MixinPreflight.Result result = new MixinPreflight().check(List.of(mod), registry(temp));

        MixinPreflight.Result.Refused refused = assertInstanceOf(MixinPreflight.Result.Refused.class, result);
        Set<String> codes = refused.refusals().stream()
                .map(LoadRefusal::code)
                .collect(Collectors.toCollection(TreeSet::new));
        assertEquals(1, refused.refusals().size());
        LoadRefusal refusal = refused.refusals().get(0);
        assertEquals(Set.of(refusal.code()), codes);
        assertEquals(MOD_ID, refusal.subject(), "subject 保持为 mod id");
        assertTrue(refusal.detail().contains(targetClass + "#" + member), "detail 保留目标与成员");
        assertTrue(refusal.detail().contains("class#member"), "detail 保留声明的 path");
        assertTrue(refusal.detail().contains("策略 INJECT"), "detail 保留声明的策略");
        assertEquals("CLS-005", refusal.clause());
        assertFalse(refusal.residualAttribution(), "具体码的拒绝不依赖残余分支");
        return refusal;
    }

    /** required=true 时统一按模组缺陷拒绝，具体解析码必须保留在 detail 里，不得被压平。 */
    private static void assertRequiredCode(LoadRefusal refusal, String specificCode) {
        assertEquals("MIXIN_REQUIRED_TARGET_UNRESOLVED", refusal.code());
        assertEquals(FailureKind.MOD_DEFECT, refusal.kind());
        assertTrue(refusal.detail().contains(specificCode), "detail 必须保留具体解析码: " + specificCode);
        assertTrue(
                CapabilityGapCodes.isCapabilityGap(specificCode),
                "具体解析码仍登记在能力缺口码表里，便于审计解析失败形态: " + specificCode);
        assertInstanceOf(Attribution.SingleModArtifact.class, refusal.attribution());
    }

    private static UmIr.Mod mod(String targetClass, String member) {
        return IrFixtures.mod(MOD_ID, List.of(IrFixtures.target(targetClass, member, UmIr.InjectionStrategy.INJECT)));
    }

    private static JarInjectionTargetRegistry registry(Path temp) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(entry(PLAIN), classFile(PLAIN, "java.lang.Object", "jump()V"));
        entries.put(entry(SIG), classFile(SIG, "java.lang.Object", TICK, "tick(J)V"));
        entries.put(entry(PARENT), classFile(PARENT, "java.lang.Object", TICK));
        entries.put(entry(CHILD), classFile(CHILD, PARENT));
        entries.put(entry(MID), classFile(MID, MISSING));
        entries.put(entry(GRANDCHILD), classFile(GRANDCHILD, MID));
        entries.put(entry(ORPHAN), classFile(ORPHAN, MISSING));
        return JarInjectionTargetRegistry.fromHostJar(ModJarBuilder.write(temp, "host-code-table.jar", entries));
    }

    private static String entry(String className) {
        return className.replace('.', '/') + ".class";
    }

    /** 合成真实的 class 字节码：指定二进制类名、父类与无参/带参 void 方法。 */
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
            String name = method.substring(0, paren);
            String descriptor = method.substring(paren);
            MethodVisitor visitor = writer.visitMethod(Opcodes.ACC_PUBLIC, name, descriptor, null, null);
            visitor.visitCode();
            visitor.visitInsn(Opcodes.RETURN);
            visitor.visitMaxs(1, 1);
            visitor.visitEnd();
        }
        writer.visitEnd();
        return writer.toByteArray();
    }
}
