package dev.unimute.preflight.host;

import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.Refusals;
import dev.unimute.preflight.InjectionTargetRegistry;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.objectweb.asm.Type;

/**
 * 由宿主字节码索引驱动的注入目标注册表：回答「这个注入目标在宿主里真实存在吗」。
 *
 * <p>可解析的判定只有一个形态：类名在 {@link HostClassIndex} 里存在，且该类字节码里声明了<b>逐个字符相同</b>的
 * {@code name+descriptor}（{@code tick()V} 与 {@code tick(I)V} 是不同目标）。类存在不等于成员存在，
 * 继承与桥接方法不推断。
 *
 * <p>能力边界（CLS-005：解析不到即我们的插槽代数不完备，属加载器缺陷）：
 *
 * <ul>
 *   <li>只覆盖方法级注入目标（{@code @Inject} 语义）；构造器 {@code <init>}、静态初始化器 {@code <clinit>}
 *       超出范围，一律拒绝而不是猜。</li>
 *   <li>成员描述缺方法名或描述符时不按名字猜，直接拒绝。</li>
 * </ul>
 *
 * <p>{@link #resolves} 只回答布尔值以适配 {@link InjectionTargetRegistry}；需要理由的调用方用
 * {@link #resolve}，每种否定都带一条可审计的拒绝记录（{@link Refusals#capabilityGap}），不静默返回 false。
 */
public final class JarInjectionTargetRegistry implements InjectionTargetRegistry {

    public static final String COMPONENT = "mixin-preflight";
    private static final String CLAUSE = "CLS-005";
    private static final String INVARIANT =
            "宿主注入目标必须是宿主字节码中真实声明的方法：类名存在且 name+descriptor 精确匹配";
    private static final int MAX_LISTED_METHODS = 8;
    private static final String CONSTRUCTOR = "<init>";
    private static final String STATIC_INITIALIZER = "<clinit>";

    private final HostClassIndex index;

    public JarInjectionTargetRegistry(HostClassIndex index) {
        this.index = Objects.requireNonNull(index, "宿主类索引不得为空");
    }

    public static JarInjectionTargetRegistry fromHostJar(Path jarPath) throws IOException {
        return new JarInjectionTargetRegistry(HostClassIndex.ofJar(jarPath));
    }

    public static JarInjectionTargetRegistry fromClassesDirectory(Path classesRoot) throws IOException {
        return new JarInjectionTargetRegistry(HostClassIndex.ofClassesDirectory(classesRoot));
    }

    /** 一次目标解析的结构化结果：要么可解析，要么带一条拒绝记录说明为什么不可解析。 */
    public sealed interface Resolution {

        record Resolved(String targetClass, String member) implements Resolution {}

        record Unresolved(LoadRefusal refusal) implements Resolution {}
    }

    @Override
    public boolean resolves(String targetClass, String member) {
        return resolve(targetClass, member) instanceof Resolution.Resolved;
    }

    public Resolution resolve(String targetClass, String member) {
        String className = requireText(targetClass, "targetClass").replace('/', '.');
        String memberText = requireText(member, "member");

        int paren = memberText.indexOf('(');
        if (paren <= 0) {
            return new Resolution.Unresolved(
                    refuseMemberShape(className, memberText, "缺少方法名或描述符括号"));
        }
        String methodName = memberText.substring(0, paren);
        String descriptor = memberText.substring(paren);
        try {
            if (!canonicalDescriptor(descriptor).equals(descriptor)) {
                return new Resolution.Unresolved(
                        refuseMemberShape(className, memberText, "描述符含多余内容，不是规范的 name+descriptor"));
            }
        } catch (IllegalArgumentException malformed) {
            return new Resolution.Unresolved(
                    refuseMemberShape(className, memberText, "描述符不合法（" + malformed.getMessage() + "）"));
        }

        if (CONSTRUCTOR.equals(methodName) || STATIC_INITIALIZER.equals(methodName)) {
            return new Resolution.Unresolved(refuseOutOfScopeMember(className, memberText, methodName));
        }

        Optional<Set<String>> declared = index.declaredMethods(className);
        if (declared.isEmpty()) {
            return new Resolution.Unresolved(refuseClassUnresolved(className, memberText));
        }
        Set<String> methods = declared.get();
        if (!methods.contains(memberText)) {
            return new Resolution.Unresolved(refuseMemberUnresolved(className, memberText, methods));
        }
        return new Resolution.Resolved(className, memberText);
    }

    public HostClassIndex index() {
        return index;
    }

    private LoadRefusal refuseClassUnresolved(String className, String member) {
        return Refusals.capabilityGap(
                COMPONENT,
                INVARIANT,
                CLAUSE,
                "MIXIN_TARGET_CLASS_UNRESOLVED",
                className + "#" + member,
                "宿主字节码索引中不存在类 " + className + "（索引共 " + index.classCount() + " 个类），"
                        + "注入目标 " + member + " 无法解析");
    }

    private LoadRefusal refuseMemberUnresolved(String className, String member, Set<String> declared) {
        return Refusals.capabilityGap(
                COMPONENT,
                INVARIANT,
                CLAUSE,
                "MIXIN_TARGET_MEMBER_UNRESOLVED",
                className + "#" + member,
                "宿主类 " + className + " 已索引，但未声明成员 " + member + "；该类已声明的方法: "
                        + describe(declared));
    }

    private LoadRefusal refuseOutOfScopeMember(String className, String member, String methodName) {
        String kind = CONSTRUCTOR.equals(methodName) ? "构造函数" : "静态初始化器";
        return Refusals.capabilityGap(
                COMPONENT,
                INVARIANT,
                CLAUSE,
                "MIXIN_TARGET_SCOPE_UNSUPPORTED",
                className + "#" + member,
                "成员 " + member + " 在宿主类 " + className + " 上是" + kind
                        + "，v1 注入目标只覆盖方法级目标，不做构造器/初始化器语义推断");
    }

    private LoadRefusal refuseMemberShape(String className, String member, String reason) {
        return Refusals.capabilityGap(
                COMPONENT,
                INVARIANT,
                CLAUSE,
                "MIXIN_TARGET_MEMBER_MALFORMED",
                className + "#" + member,
                "注入成员 \"" + member + "\" 不是合法的 name+descriptor（" + reason + "），"
                        + "无法在不猜测的前提下解析宿主类 " + className);
    }

    /** 按 ASM 重新拼出的规范描述符：与原文不相等即原文夹带了多余内容。 */
    private static String canonicalDescriptor(String descriptor) {
        Type methodType = Type.getMethodType(descriptor);
        return Type.getMethodDescriptor(methodType.getReturnType(), methodType.getArgumentTypes());
    }

    private static String describe(Set<String> declared) {
        if (declared.isEmpty()) {
            return "（无）";
        }
        StringBuilder text = new StringBuilder();
        int listed = 0;
        for (String method : declared) {
            if (listed == MAX_LISTED_METHODS) {
                text.append("…（共 ").append(declared.size()).append(" 个）");
                break;
            }
            if (listed > 0) {
                text.append(", ");
            }
            text.append(method);
            listed++;
        }
        return text.toString();
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("注入目标字段不得为空: " + field);
        }
        return value;
    }
}
