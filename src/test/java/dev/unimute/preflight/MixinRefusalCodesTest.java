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
    void memberWithoutDescriptorReportsMemberUnresolved(@TempDir Path temp) throws IOException {
        LoadRefusal refusal = singleRefusal(temp, PLAIN, "tick");

        // 2026-11-29 改回 MEMBER_UNRESOLVED：裸名是 Mixin 上游允许的写法，冻结用例
        // JarInjectionTargetBareNameTest 就是这套口径（唯一即定、多义列候选、零命中才谈不存在）。
        // 零命中说明「完整继承链上没有这个成员」，而我们没有描述符去否定签名 → 视野不足，归我方。
        // MALFORMED 只留给语法真坏的串（见下一条用例），否则它会变成谁都能塞的桶。
        assertRequiredCode(refusal, "MIXIN_TARGET_MEMBER_UNRESOLVED", FailureKind.LOADER_DEFECT);
        assertTrue(refusal.detail().contains("继承链已完整探查"));
        assertTrue(refusal.detail().contains("jump()V"), "detail 必须列出搜过的范围内该类真实声明的方法");
    }

    @Test
    void malformedMemberTextStaysMalformed(@TempDir Path temp) throws IOException {
        for (String broken : List.of("tick(", "tick()Vx")) {
            LoadRefusal refusal = singleRefusal(temp, PLAIN, broken);

            // 描述符根本不成形 → 这一格只认语法坏，不许被「我们没解析到」借用。
            // 这里只钉「码」这半：类别（该是 MOD_DEFECT）由 SIGNATURE_MISMATCH 三步链的第③步一并转正，
            // 那时这条用例会连同 assertRequiredCode 一起收紧——现在先钉住桶的边界，不放宽。
            assertEquals("MIXIN_TARGET_MEMBER_MALFORMED", refusal.code(), broken);
            assertEquals("CLS-005", refusal.clause(), broken);
            assertTrue(refusal.detail().contains("不是合法的 name+descriptor"), broken);
            assertTrue(refusal.detail().contains(PLAIN + "#" + broken), "detail 保留原样的畸形串: " + broken);
        }
    }

    @Test
    void absentConstructorIsReportedAsAnAbsentMember(@TempDir Path temp) throws IOException {
        LoadRefusal refusal = singleRefusal(temp, PLAIN, "<init>()V");

        // 旧断言记的是「构造器一律 SCOPE_UNSUPPORTED，归我方债」，该口径已被 L3 的构造器承载实现取代：
        // 上游把 <init> 当普通方法解析，所以「桩类没声明无参构造器」现在是有证据的否定——
        // 成员表读得到、继承链探完了、确实没有，归模组缺陷。承载这一能力之后仍归我方的那一档
        // （描述符换算不成功、覆盖度不足）由各自的码承走，不靠这里兜。
        // 归因这一档是「覆盖相关」的：没有正面证据说明视野完整时，「成员不存在」只能记我们的债。
        // 这条桩类索引里只有它自己，覆盖度不是 COMPLETE，所以 LOADER_DEFECT 才是与判据一致的那个答案；
        // 覆盖完整时同一个码会翻成 MOD_DEFECT，两个方向各有一条用例（见 AttributionTableTest）。
        assertRequiredCode(refusal, "MIXIN_TARGET_MEMBER_UNRESOLVED", FailureKind.LOADER_DEFECT);
    }

    @Test
    void absentClassReportsClassUnresolved(@TempDir Path temp) throws IOException {
        LoadRefusal refusal = singleRefusal(temp, ABSENT, TICK);

        // 索引里没有这个类，我们证明不了「它不存在」→ 归我方（NOT_PROVEN_ABSENT），不是模组缺陷。
        assertRequiredCode(refusal, "MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT", FailureKind.LOADER_DEFECT);
        assertTrue(refusal.detail().contains(ABSENT));
    }

    @Test
    void sameNameDifferentDescriptorReportsSignatureMismatch(@TempDir Path temp) throws IOException {
        LoadRefusal refusal = singleRefusal(temp, SIG, "tick(I)V");

        // 我们看到了这个类、也看到了同名成员，只有描述符不一致 → 签名族，但**归因要看视野**。
        // 这条用例的索引是 `fromHostJar` 的桩索引（只含那一个类），覆盖度不是 COMPLETE；同文件相邻的
        // `missingMemberOnlyReportedAfterFullChainIsExplored` 早已写明「桩索引下 LOADER_DEFECT 才是与判据一致的答案」。
        // 所以结局是「原码 + degraded-from + 视野自述」：码降级成 NOT_PROVEN（我方），原码留在 detail 里可复查。
        assertRequiredCode(refusal, "MIXIN_TARGET_SIGNATURE_NOT_PROVEN", FailureKind.LOADER_DEFECT);
        assertTrue(refusal.detail().contains("degraded-from=MIXIN_TARGET_SIGNATURE_MISMATCH"));
        assertTrue(refusal.detail().contains("view=INCOMPLETE"));
        assertTrue(refusal.detail().contains("tick()V"), "detail 必须列出同名候选");
        assertTrue(refusal.detail().contains("tick(J)V"), "detail 必须列出同名候选");
        assertTrue(refusal.detail().contains("描述符不一致"));
    }

    @Test
    void missingMemberOnlyReportedAfterFullChainIsExplored(@TempDir Path temp) throws IOException {
        LoadRefusal refusal = singleRefusal(temp, PLAIN, TICK);

        // 整条继承链都探过仍没有 → 我们的索引覆盖不足，归我方。
        assertRequiredCode(refusal, "MIXIN_TARGET_MEMBER_UNRESOLVED", FailureKind.LOADER_DEFECT);
        assertTrue(refusal.detail().contains("继承链已完整探查"));
        assertTrue(refusal.detail().contains("jump()V"), "detail 保留该类真实声明的方法");
    }

    @Test
    void parentOutsideIndexReportsInheritedUnsupported(@TempDir Path temp) throws IOException {
        LoadRefusal refusal = singleRefusal(temp, ORPHAN, TICK);

        // 父类在索引里、更高层没采样 → 继承链推断不了，归我方。
        assertRequiredCode(refusal, "MIXIN_TARGET_INHERITED_UNSUPPORTED", FailureKind.LOADER_DEFECT);
        assertTrue(refusal.detail().contains(MISSING), "detail 必须写出不在索引内的父类名");
        // 断言从「写了一句能力边界」换成「写出了断在哪个类型上」：继承推断现在走完整条链，
        // 一句概括不再说明问题在哪，能复查的是断点。码与 MISSING 的断言一条不动。
        assertTrue(refusal.detail().contains("断在"), "detail 必须写出继承链断在哪个类型上");
    }

    @Test
    void parentIndexedButUpperLevelUnsampledReportsInheritedUnsupported(@TempDir Path temp) throws IOException {
        LoadRefusal refusal = singleRefusal(temp, GRANDCHILD, TICK);

        // 父类根本不在索引里 → 同上，归我方。
        assertRequiredCode(refusal, "MIXIN_TARGET_INHERITED_UNSUPPORTED", FailureKind.LOADER_DEFECT);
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

    /**
     * 具体解析码必须**直接成为拒绝码**，不得折成伞码，也不得被压平进 detail。
     *
     * <p>2026-11-29 改：旧断言期望「伞码 {@code MIXIN_REQUIRED_TARGET_UNRESOLVED} + 具体码藏在 detail」，
     * 那等于把能力缺口和模组缺陷并成同一个码——报表按码聚合时，「我们没做到」会被写成「模组的缺陷」。
     * 现在逐件断言**承载那个形态的内层码**，以及它自己的归因类别。
     */
    private static void assertRequiredCode(LoadRefusal refusal, String specificCode, FailureKind expectedKind) {
        assertEquals(specificCode, refusal.code());
        assertEquals(expectedKind, refusal.kind());
        assertTrue(refusal.detail().contains(specificCode), "detail 必须保留具体解析码: " + specificCode);
        // 旧断言写的是「具体解析码一定在缺口表里」——那时解析失败只有一种性质。现在两栏都有：
        // 描述符换算成功后签名确实不存在（SIGNATURE_MISMATCH）、选择器文本不成立（MEMBER_MALFORMED）
        // 都是模组缺陷，登记在排除表里。要求变成「必须登记在码表里，两栏之一」，而不是「必须是缺口」。
        assertTrue(
                CapabilityGapCodes.isCapabilityGap(specificCode)
                        || CapabilityGapCodes.notCapabilityGaps().contains(specificCode),
                "具体解析码必须登记在码表里（缺口或模组缺陷两栏之一）: " + specificCode);
        // 归因形态必须与类别一致：归我方即 LoaderInternal，归模组即单制品。
        Class<?> expectedAttribution = expectedKind == FailureKind.LOADER_DEFECT
                ? Attribution.LoaderInternal.class
                : Attribution.SingleModArtifact.class;
        assertTrue(expectedAttribution.isInstance(refusal.attribution()),
                () -> "归因形态与类别不一致：kind=" + refusal.kind() + " attribution=" + refusal.attribution());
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
