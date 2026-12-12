package dev.unimute.host;

import dev.unimute.host.WrittenBytecodeVerification.WrittenBytecodeInvalid;
import dev.unimute.plan.MemberKey;
import dev.unimute.plan.PlanCodes;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;

/**
 * 成员命名空间的字节层：**应用改名 + 自证「改名集合与改写集合一致」**。
 *
 * <p>改名表由 {@code plan/MemberNamespacePlan} 在计划期裁定、{@code LoaderPipeline} 装进来；本类只在
 * 「交给 {@code defineClass} 的那份字节」上动手，改完立刻自证，漏一条就带码拒绝，绝不留到运行期
 * {@code NoSuchFieldError}。
 *
 * <h2>为什么要自证</h2>
 *
 * <p>计划期决定改哪些名字，执行期分散在两条改写链上（模组字节投影、宿主类注入产物）。任何一处没覆盖到，
 * 症状都是运行期链接失败，而报错指向模组——那正是我们要避免的归因翻转。所以每次改写后都问两件事：
 * 被改成员还有没有按原名被引用（有 → 拒），以及该出现的声明是否真的出现了（没有 → 拒）。
 *
 * <h2>边界（写死）</h2>
 *
 * <ul>
 *   <li>只改名字：owner 与描述符一个字节不动，指令长短不变，帧与行号表原样保留（{@code ClassWriter(0)}）；</li>
 *   <li>按**调用点的 owner 精确匹配**：经子类 owner 的引用不在改名集合里，命中不了——那属于
 *       「我们判不出来」的一档，记 {@link PlanCodes#MEMBER_NAMESPACE_AMBIGUOUS_REFERENCE}，不假装判过；</li>
 *   <li>反射字符串不在覆盖内（{@code Class.forName} / {@code getDeclaredField("…")} 是值不是类型引用）。</li>
 * </ul>
 */
final class MemberNamespace {

    private MemberNamespace() {}

    /** 本次装载的改名表；空表 = 默认「一个名字都不改」，此时 {@link #rewrite} 原样返回同一个数组。 */
    private static volatile Map<MemberKey, String> renames = Map.of();

    /** 装配层装表（{@code LoaderPipeline} 在计划期裁定之后调一次）。 */
    static void install(Map<MemberKey, String> plan) {
        Objects.requireNonNull(plan, "memberNamespace.plan");
        renames = Map.copyOf(plan);
    }

    /** 用例复位：静态状态在同一个 JVM 里会串味。 */
    static void reset() {
        renames = Map.of();
    }

    /** 当前改名条数（摘要与用例读它）。 */
    static int size() {
        return renames.size();
    }

    /**
     * 应用改名并自证。
     *
     * @param binaryName 点分二进制名（证据用）
     * @param bytes      即将交给 {@code defineClass} 的字节
     * @param risk       判不出来的引用交出去记一行（不拒）
     * @return 改写后的字节；没有改名时是同一个数组
     * @throws WrittenBytecodeInvalid 还有按原名引用被改成员（漏改），或该出现的声明没出现
     */
    static byte[] rewrite(String binaryName, byte[] bytes, Consumer<String> risk) {
        Objects.requireNonNull(binaryName, "binaryName");
        Objects.requireNonNull(bytes, "bytes");
        Objects.requireNonNull(risk, "risk");
        Map<MemberKey, String> plan = renames;
        if (plan.isEmpty()) {
            return bytes;
        }
        ClassWriter writer = new ClassWriter(0);
        new ClassReader(bytes).accept(new ClassRemapper(writer, new Names(plan)), 0);
        byte[] rewritten = writer.toByteArray();
        verify(binaryName, rewritten, plan, risk);
        return rewritten;
    }

    /**
     * 只跑自证、不改字节：给「判据本身」的可证伪用例用（改写链一定顺手改掉引用，只有绕过改写的字节才能造出残留）。
     *
     * <p>产品路径只经 {@link #rewrite} 调它；单独暴露是为了让「漏改就拒」这条判据有正例，而不是只靠推理。
     */
    static void verifyOnly(String binaryName, byte[] bytes, Consumer<String> risk) {
        Map<MemberKey, String> plan = renames;
        if (plan.isEmpty()) {
            throw new IllegalStateException("verifyOnly 需要先 install 改名表：空表下没有可证的判据");
        }
        verify(binaryName, bytes, plan, risk);
    }

    /** 第二条判据：owner 侧声明必须出现，引用侧不许再出现原名。 */
    private static void verify(
            String binaryName, byte[] rewritten, Map<MemberKey, String> plan, Consumer<String> risk) {
        Scan scan = new Scan();
        new ClassReader(rewritten).accept(scan, 0);
        Set<String> stale = new TreeSet<>();
        Set<String> ambiguous = new TreeSet<>();
        for (MemberKey reference : scan.references) {
            String renamed = plan.get(reference);
            if (renamed != null) {
                stale.add(reference.slot() + "（应改成 " + renamed + "）");
                continue;
            }
            for (Map.Entry<MemberKey, String> each : plan.entrySet()) {
                MemberKey planned = each.getKey();
                if (planned.owner().equals(reference.owner())
                        && planned.name().equals(reference.name())
                        && !planned.descriptor().equals(reference.descriptor())) {
                    ambiguous.add(reference.slot() + "（同一 owner 上还有被改的同名成员 " + planned.slot() + "）");
                }
            }
        }
        if (!stale.isEmpty()) {
            throw new WrittenBytecodeInvalid(binaryName + " <member-namespace>",
                    PlanCodes.MEMBER_NAMESPACE_REFERENCE_STALE + " 改写后仍有引用指向被改成员的原名：" + stale
                            + " —— 漏改一条就会在运行期 NoSuchFieldError/NoSuchMethodError，报错还指向模组");
        }
        for (String each : ambiguous) {
            risk.accept(PlanCodes.MEMBER_NAMESPACE_AMBIGUOUS_REFERENCE + " class=" + binaryName + " ref=" + each);
        }
        String internal = binaryName.replace('.', '/');
        Set<String> declared = new TreeSet<>();
        for (MemberKey each : scan.declared) {
            declared.add(each.name() + each.descriptor());
        }
        for (Map.Entry<MemberKey, String> each : plan.entrySet()) {
            MemberKey planned = each.getKey();
            if (!planned.owner().equals(internal)) {
                continue;
            }
            if (!declared.contains(each.getValue() + planned.descriptor())) {
                throw new WrittenBytecodeInvalid(binaryName + " <member-namespace>",
                        PlanCodes.MEMBER_NAMESPACE_DECLARATION_ABSENT + " 计划把 " + planned.slot() + " 改成 "
                                + each.getValue() + "，但改写后的类里没有这条声明 —— 我们改的不是同一份字节");
            }
        }
    }

    /** 只改名字的映射器：owner + 名字 + 描述符三者全同才命中。 */
    private static final class Names extends Remapper {

        private final Map<MemberKey, String> plan;

        private Names(Map<MemberKey, String> plan) {
            this.plan = plan;
        }

        @Override
        public String mapMethodName(String owner, String name, String descriptor) {
            String renamed = plan.get(new MemberKey(owner, name, descriptor, MemberKey.Kind.METHOD));
            return renamed == null ? name : renamed;
        }

        @Override
        public String mapFieldName(String owner, String name, String descriptor) {
            String renamed = plan.get(new MemberKey(owner, name, descriptor, MemberKey.Kind.FIELD));
            return renamed == null ? name : renamed;
        }

        @Override
        public String mapRecordComponentName(String owner, String name, String descriptor) {
            return mapFieldName(owner, name, descriptor);
        }
    }

    /** 一遍扫出「声明了什么」与「引用了什么」。 */
    private static final class Scan extends ClassVisitor {

        private final Set<MemberKey> declared = new TreeSet<>(java.util.Comparator.comparing(MemberKey::slot));
        private final Set<MemberKey> references = new TreeSet<>(java.util.Comparator.comparing(MemberKey::slot));

        private Scan() {
            super(Opcodes.ASM9);
        }

        @Override
        public FieldVisitor visitField(
                int access, String name, String descriptor, String signature, Object value) {
            declared.add(new MemberKey(currentClass, name, descriptor, MemberKey.Kind.FIELD));
            return null;
        }

        @Override
        public MethodVisitor visitMethod(
                int access, String name, String descriptor, String signature, String[] exceptions) {
            declared.add(new MemberKey(currentClass, name, descriptor, MemberKey.Kind.METHOD));
            return new InstructionScan(this);
        }

        private String currentClass = "";

        @Override
        public void visit(
                int version, int access, String name, String signature, String superName, String[] interfaces) {
            currentClass = name == null ? "" : name;
        }

        private void reference(String owner, String name, String descriptor, MemberKey.Kind kind) {
            // 正向守卫：只有三样都在才是可判的引用（ASM 不会给 null，这一支只为不造空键）。
            if (owner != null && name != null && descriptor != null && !owner.isEmpty()) {
                references.add(new MemberKey(owner, name, descriptor, kind));
            }
        }
    }

    /** 指令里的成员引用：字段/方法指令、句柄、{@code invokedynamic} 引导与参数。 */
    private static final class InstructionScan extends MethodVisitor {

        private final Scan owner;

        private InstructionScan(Scan owner) {
            super(Opcodes.ASM9);
            this.owner = owner;
        }

        @Override
        public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
            this.owner.reference(owner, name, descriptor, MemberKey.Kind.FIELD);
        }

        @Override
        public void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean isInterface) {
            this.owner.reference(owner, name, descriptor, MemberKey.Kind.METHOD);
        }

        @Override
        public void visitLdcInsn(Object value) {
            if (value instanceof org.objectweb.asm.Handle handle) {
                reference(handle);
            } else if (value instanceof org.objectweb.asm.ConstantDynamic dynamic) {
                reference(dynamic.getBootstrapMethod());
                for (int index = 0; index < dynamic.getBootstrapMethodArgumentCount(); index++) {
                    if (dynamic.getBootstrapMethodArgument(index) instanceof org.objectweb.asm.Handle nested) {
                        reference(nested);
                    }
                }
            }
        }

        @Override
        public void visitInvokeDynamicInsn(String name, String descriptor, org.objectweb.asm.Handle bootstrap,
                Object... arguments) {
            reference(bootstrap);
            for (Object argument : arguments) {
                if (argument instanceof org.objectweb.asm.Handle handle) {
                    reference(handle);
                }
            }
        }

        private void reference(org.objectweb.asm.Handle handle) {
            MemberKey.Kind kind = handle.getTag() <= Opcodes.H_PUTSTATIC
                    ? MemberKey.Kind.FIELD
                    : MemberKey.Kind.METHOD;
            owner.reference(handle.getOwner(), handle.getName(), handle.getDesc(), kind);
        }
    }
}
