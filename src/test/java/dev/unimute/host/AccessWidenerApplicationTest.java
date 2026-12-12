package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.ir.UmIr;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Access Widener 的应用点：声明要真的落到宿主类字节上（定义期），不是只记在台账里。
 *
 * <p>这三条是「放宽到底有没有生效」的唯一证据形态：
 *
 * <ol>
 *   <li><b>正例</b>：声明命中私有成员 → 输出字节里访问位变 public（{@code applied=1}）；</li>
 *   <li><b>反例（防近似泄漏）</b>：没有声明 AW 的类 → 字节原样返回（同一个数组），访问位不变；</li>
 *   <li><b>transitive</b>：{@code transitive-*} 命中同样放宽，并在自证行里单独计数 + 一句人话。</li>
 * </ol>
 *
 * <p>为什么反例必须存在：全局放宽这件事唯一的安全网就是「没人声明就不许动」。少了它，
 * 一次写错的 {@code plan} 构建（例如把空成员名当成「所有成员」）会让每一个类都被放宽而没有任何用例发现。
 */
class AccessWidenerApplicationTest {

    private static final String OWNER = "probe/HostProbe";

    @AfterEach
    void clear() {
        AccessWidenerEngine.reset();
    }

    @Test
    void aDeclaredPrivateMemberIsWidenedInTheWrittenBytes() {
        AccessWidenerEngine.install(List.of(widener(declaration(
                UmIr.AccessModifier.ACCESSIBLE, UmIr.AccessTargetKind.FIELD, OWNER + "#secretLjava/lang/String;",
                false))));

        byte[] before = probeClass();
        byte[] after = AccessWidenerEngine.apply(OWNER, before);

        assertNotSame(before, after, "命中后必须返回改写过的字节，而不是原数组");
        Map<String, Integer> access = accessOf(after);
        assertEquals(0, access.get("field:secret") & (Opcodes.ACC_PRIVATE | Opcodes.ACC_PROTECTED),
                "放宽之后不该还带 private/protected 位：" + access.get("field:secret"));
        assertEquals(Opcodes.ACC_PUBLIC, access.get("field:secret") & Opcodes.ACC_PUBLIC,
                "放宽之后必须是 public：" + access.get("field:secret"));
        assertTrue(AccessWidenerEngine.summary().contains("declared=1"),
                "自证行必须写出装进来的条数：" + AccessWidenerEngine.summary());
        assertTrue(AccessWidenerEngine.summary().contains("applied=1"),
                "自证行必须写出真的改了几条：" + AccessWidenerEngine.summary());
    }

    @Test
    void aClassWithoutAnyDeclarationKeepsItsBytesUntouched() {
        // 只声明了另一个类：这里既没有类级条目也没有成员条目，必须原样返回同一个数组。
        AccessWidenerEngine.install(List.of(widener(declaration(
                UmIr.AccessModifier.ACCESSIBLE, UmIr.AccessTargetKind.FIELD, "other/Thing#x:I", false))));

        byte[] before = probeClass();
        byte[] after = AccessWidenerEngine.apply(OWNER, before);

        assertSame(before, after, "没有命中的类必须返回同一个数组（不做任何解析与复制）");
        Map<String, Integer> access = accessOf(after);
        assertEquals(Opcodes.ACC_PRIVATE, access.get("field:secret") & (Opcodes.ACC_PRIVATE | Opcodes.ACC_PROTECTED),
                "没有声明就不许改访问位（这条是全局放宽唯一的安全网）");
        assertTrue(AccessWidenerEngine.summary().contains("applied=0"),
                "没命中时 applied 必须是 0：" + AccessWidenerEngine.summary());
    }

    @Test
    void transitiveDeclarationWidensAndIsCountedSeparatelyWithItsCaveat() {
        AccessWidenerEngine.install(List.of(widener(declaration(
                UmIr.AccessModifier.EXTENDABLE, UmIr.AccessTargetKind.METHOD, OWNER + "#run()V", true))));

        byte[] after = AccessWidenerEngine.apply(OWNER, probeClass());

        Map<String, Integer> access = accessOf(after);
        assertEquals(Opcodes.ACC_PUBLIC, access.get("method:run") & Opcodes.ACC_PUBLIC,
                "extendable 也要把可见性放宽到 public：" + access.get("method:run"));
        assertEquals(0, access.get("method:run") & Opcodes.ACC_FINAL,
                "extendable 必须去掉 final：" + access.get("method:run"));
        String summary = AccessWidenerEngine.summary();
        assertTrue(summary.contains("transitive-declared=1"),
                "transitive 条数要单独计数：" + summary);
        assertTrue(summary.contains("条 transitive 已全局放宽（上游只对依赖方生效）"),
                "transitive 被全局应用时必须有一句人话说明代价：" + summary);
    }

    @Test
    void aClassLevelAccessibleEntryWidensTheClassItself() {
        AccessWidenerEngine.install(List.of(widener(declaration(
                UmIr.AccessModifier.ACCESSIBLE, UmIr.AccessTargetKind.CLASS, "probe/HiddenProbe", false))));

        byte[] after = AccessWidenerEngine.apply("probe/HiddenProbe", packagePrivateClass());

        Map<String, Integer> access = accessOf(after);
        assertEquals(Opcodes.ACC_PUBLIC, access.get("class") & Opcodes.ACC_PUBLIC,
                "accessible class 必须把类本身放宽到 public：" + access.get("class"));
    }

    // ---- 夹具 ----

    private static UmIr.AccessWidener widener(UmIr.AccessWidenerDeclaration... declarations) {
        return new UmIr.AccessWidener("META-INF/probe.accesswidener", List.of(declarations));
    }

    private static UmIr.AccessWidenerDeclaration declaration(
            UmIr.AccessModifier modifier, UmIr.AccessTargetKind kind, String target, boolean transitive) {
        return new UmIr.AccessWidenerDeclaration(modifier, kind, target, transitive);
    }

    /** 一个最小类：私有字段 {@code secret}、私有 final 方法 {@code run()}。 */
    private static byte[] probeClass() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, OWNER, null, "java/lang/Object", null);
        writer.visitField(Opcodes.ACC_PRIVATE, "secret", "Ljava/lang/String;", null, null).visitEnd();
        MethodVisitor method = writer.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL, "run", "()V", null, null);
        method.visitCode();
        method.visitInsn(Opcodes.RETURN);
        method.visitMaxs(0, 1);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] packagePrivateClass() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, 0, "probe/HiddenProbe", null, "java/lang/Object", null);
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static Map<String, Integer> accessOf(byte[] bytes) {
        Map<String, Integer> access = new java.util.TreeMap<>();
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public void visit(
                    int version, int flags, String name, String signature, String superName, String[] interfaces) {
                access.put("class", flags);
            }

            @Override
            public FieldVisitor visitField(
                    int flags, String name, String descriptor, String signature, Object value) {
                access.put("field:" + name, flags);
                return null;
            }

            @Override
            public MethodVisitor visitMethod(
                    int flags, String name, String descriptor, String signature, String[] exceptions) {
                access.put("method:" + name, flags);
                return null;
            }
        }, 0);
        return access;
    }
}
