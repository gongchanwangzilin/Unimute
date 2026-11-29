package dev.unimute.preflight.host;

import dev.unimute.check.ExplicitAbstain;
import dev.unimute.failure.CapabilityGapCodes;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.Refusals;
import dev.unimute.preflight.InjectionTargetRegistry;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import org.objectweb.asm.Type;

/**
 * 由宿主字节码索引驱动的注入目标注册表：回答「这个注入目标在宿主里真实存在吗」。
 *
 * <p>解析顺序固定：目标类声明的方法 → 直接父类声明的方法（一层继承，命中时把真实声明者作为
 * {@link Resolution.Resolved#declaredBy()} 带出去）→ 仍不命中才判否定。匹配条件是<b>逐个字符相同</b>的
 * {@code name+descriptor}（{@code tick()V} 与 {@code tick(I)V} 是不同目标）。
 *
 * <p>否定分支按证据形态给具体码（全部经 {@link Refusals#capabilityGap}，条款 CLS-005）：
 *
 * <ul>
 *   <li>{@code MIXIN_TARGET_MEMBER_MALFORMED}：成员声明不是合法的 name+descriptor。</li>
 *   <li>{@code MIXIN_TARGET_SCOPE_UNSUPPORTED}：构造器 {@code <init>} / 静态初始化器 {@code <clinit>}，
 *       v1 不做语义推断。</li>
 *   <li>{@code MIXIN_TARGET_CLASS_UNRESOLVED}：宿主索引里没有这个类。</li>
 *   <li>{@code MIXIN_TARGET_SIGNATURE_MISMATCH}：目标类里存在同名方法但描述符不同；
 *       detail 列出同类已声明的同名候选。绝不退化成"成员缺失"。</li>
 *   <li>{@code MIXIN_TARGET_MEMBER_UNRESOLVED}：继承链已完整探查（目标类 + 直接父类 + {@code java.lang.Object}）
 *       后仍不存在。这是"成员确实没有"的强证据。</li>
 *   <li>{@code MIXIN_TARGET_INHERITED_UNSUPPORTED}：无法推断——直接父类不在索引内，或直接父类已索引但没有该成员
 *       且更上层仍存在未探查的层级。detail 写出父类名与"继承推断只做一层"的能力边界。
 *       这类拒绝是能力缺口，不是模组缺陷。</li>
 * </ul>
 *
 * <p>能力边界（CLS-005：解析不到即我们的插槽代数不完备，属加载器缺陷）：只覆盖方法级注入目标
 * （{@code @Inject} 语义），只沿直接父类推断一层；成员描述缺方法名或描述符时不按名字猜，直接拒绝。
 */
public final class JarInjectionTargetRegistry implements InjectionTargetRegistry {

    public static final String COMPONENT = "mixin-preflight";
    private static final String CLAUSE = "CLS-005";
    private static final String INVARIANT =
            "宿主注入目标必须是宿主类或其直接父类字节码中真实声明的方法：类名存在且 name+descriptor 精确匹配";
    private static final int MAX_LISTED_METHODS = 8;
    private static final String CONSTRUCTOR = "<init>";
    private static final String STATIC_INITIALIZER = "<clinit>";
    private static final String ROOT_CLASS = "java.lang.Object";

    private final HostClassIndex index;
    private final HostMemberProjection projection;

    public JarInjectionTargetRegistry(HostClassIndex index) {
        this(index, null);
    }

    /**
     * 带命名空间投影的注册表：目标类名或成员名来自另一命名空间时，先投影再判定。
     *
     * <p>不带投影时行为与既有版本逐字相同——投影不是「放宽判据」，它是把另一种写法的同一个目标
     * 翻译成宿主索引认得的坐标；翻译不到时仍然走原来的具体拒绝码与证据。
     */
    public JarInjectionTargetRegistry(HostClassIndex index, HostMemberProjection projection) {
        this.index = Objects.requireNonNull(index, "宿主类索引不得为空");
        this.projection = projection;
    }

    public static JarInjectionTargetRegistry fromHostJar(Path jarPath) throws IOException {
        return new JarInjectionTargetRegistry(HostClassIndex.ofJar(jarPath));
    }

    /**
     * 生产入口：宿主索引 jar + 两套映射文档 → 带双向成员投影的注册表。
     *
     * <p>Fabric 制品里的 {@code @Mixin} 目标写的是 intermediary 名，宿主索引是 mojmap 字节码；
     * 没有这一步，类级判定会假通过、成员级判定会全数落空。
     */
    public static JarInjectionTargetRegistry fromHostJarWithProjection(
            Path hostJar, Path mojmapMappings, Path intermediaryMappings) throws IOException {
        HostNameMappings mojmapSide = HostNameMappings.fromProguardText("mojmap", mojmapMappings);
        HostNameMappings intermediarySide = HostNameMappings.fromTinyV2("intermediary", intermediaryMappings);
        return new JarInjectionTargetRegistry(
                HostClassIndex.ofJar(hostJar), HostMemberProjection.join(mojmapSide, intermediarySide));
    }

    public static JarInjectionTargetRegistry fromClassesDirectory(Path classesRoot) throws IOException {
        return new JarInjectionTargetRegistry(HostClassIndex.ofClassesDirectory(classesRoot));
    }

    /** 这份注册表带不带投影；不带时 {@link #resolve} 的行为与投影出现之前逐字相同。 */
    public boolean hasProjection() {
        return projection != null;
    }

    @Override
    public Resolution resolve(String targetClass, String member) {
        String className = requireText(targetClass, "targetClass").replace('/', '.');
        String memberText = requireText(member, "member");

        Optional<Resolution> projected = projectedResolution(className, memberText);
        if (projected.isPresent()) {
            return projected.get();
        }

        int paren = memberText.indexOf('(');
        if (paren <= 0) {
            return unresolved(refuseMemberShape(className, memberText, "缺少方法名或描述符括号"));
        }
        String methodName = memberText.substring(0, paren);
        String descriptor = memberText.substring(paren);
        try {
            if (!canonicalDescriptor(descriptor).equals(descriptor)) {
                return unresolved(refuseMemberShape(className, memberText, "描述符含多余内容，不是规范的 name+descriptor"));
            }
        } catch (IllegalArgumentException | IndexOutOfBoundsException malformed) {
            // ASM 的两种失败点：描述符语法错误抛 IllegalArgumentException，截断到没有返回类型
            // （例如 "tick("）抛 StringIndexOutOfBoundsException。只捕获前者会让后者以运行时异常
            // 逃出生产入口；两者都是「描述符不成立」的证据，落同一条 MALFORMED 拒绝记录。
            return unresolved(refuseMemberShape(className, memberText, "描述符不合法（"
                    + malformed.getClass().getSimpleName() + ": " + malformed.getMessage() + "）"));
        }

        if (CONSTRUCTOR.equals(methodName) || STATIC_INITIALIZER.equals(methodName)) {
            return unresolved(refuseOutOfScopeMember(className, memberText, methodName));
        }

        Optional<HostClassIndex.ClassFacts> declared = index.facts(className);
        if (declared.isEmpty()) {
            return unresolved(refuseClassUnresolved(className, memberText));
        }
        HostClassIndex.ClassFacts facts = declared.get();
        if (facts.methods().contains(memberText)) {
            return new Resolution.Resolved(className, memberText, className);
        }

        Optional<String> superName = facts.superClassName().filter(name -> !ROOT_CLASS.equals(name));
        if (superName.isPresent()) {
            Optional<HostClassIndex.ClassFacts> parent = index.facts(superName.get());
            if (parent.isPresent() && parent.get().methods().contains(memberText)) {
                return new Resolution.Resolved(className, memberText, superName.get());
            }
        }

        Set<String> candidates = sameNameCandidates(facts.methods(), methodName);
        if (!candidates.isEmpty()) {
            return unresolved(refuseSignatureMismatch(className, memberText, candidates));
        }
        if (superName.isEmpty()) {
            return unresolved(refuseMemberUnresolved(className, memberText, facts.methods()));
        }
        String parentName = superName.get();
        Optional<HostClassIndex.ClassFacts> parent = index.facts(parentName);
        if (parent.isEmpty()) {
            return unresolved(refuseParentAbsent(className, memberText, parentName, facts.methods()));
        }
        Optional<String> grandName = parent.get().superClassName();
        if (grandName.isEmpty() || ROOT_CLASS.equals(grandName.get())) {
            return unresolved(
                    refuseMemberUnresolvedInHierarchy(className, memberText, parentName, facts.methods(), parent.get().methods()));
        }
        return unresolved(refuseUpperLevelUnsampled(className, memberText, parentName, grandName.get(), facts.methods()));
    }

    public HostClassIndex index() {
        return index;
    }

    /**
     * 先按命名空间投影把目标翻译成宿主索引的坐标，能翻译&命中就直接算解析成功。
     *
     * <p>两种写法都要试：类名与成员名可以同时是 intermediary，也可以只有成员是（类名已被还原）。
     * 都不命中时返回空，交回原来的判据——投影绝不把「确实不存在」变成「通过」。
     */
    @ExplicitAbstain(
            clause = "CLS-005",
            reason = "未配置投影时返回空并回落到既有判据；投影是可选增强，最终拒绝仍带具体码，不存在静默放行")
    private Optional<Resolution> projectedResolution(String className, String memberText) {
        if (projection == null) {
            return Optional.empty();
        }
        for (String memberNamespace : List.of(projection.intermediaryNamespace(), projection.mojmapNamespace())) {
            HostMemberProjection.Resolution candidate = projection.resolve(
                    index, projection.mojmapNamespace(), memberNamespace, className, memberText);
            if (candidate instanceof HostMemberProjection.Resolution.Resolved resolved) {
                return Optional.of(new Resolution.Resolved(
                        resolved.className(), resolved.member(), resolved.declaredBy()));
            }
        }
        return Optional.empty();
    }

    private static Resolution unresolved(LoadRefusal refusal) {
        return new Resolution.Unresolved(refusal);
    }

    private LoadRefusal refuseClassUnresolved(String className, String member) {
        return Refusals.capabilityGap(
                COMPONENT,
                INVARIANT,
                CLAUSE,
                CapabilityGapCodes.Code.MIXIN_TARGET_CLASS_UNRESOLVED.code(),
                className + "#" + member,
                "宿主字节码索引中不存在类 " + className + "（索引共 " + index.classCount() + " 个类），"
                        + "注入目标 " + member + " 无法解析");
    }

    private LoadRefusal refuseMemberUnresolved(String className, String member, Set<String> declared) {
        return Refusals.capabilityGap(
                COMPONENT,
                INVARIANT,
                CLAUSE,
                CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_UNRESOLVED.code(),
                className + "#" + member,
                "宿主类 " + className + " 的直接父类为 " + ROOT_CLASS + "（或无父类），继承链已完整探查，"
                        + "成员 " + member + " 确实不存在；该类已声明的方法: " + describe(declared));
    }

    private LoadRefusal refuseMemberUnresolvedInHierarchy(
            String className, String member, String parentName, Set<String> declared, Set<String> parentDeclared) {
        return Refusals.capabilityGap(
                COMPONENT,
                INVARIANT,
                CLAUSE,
                CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_UNRESOLVED.code(),
                className + "#" + member,
                "宿主类 " + className + " 与直接父类 " + parentName + " 都未声明 " + member
                        + "，且 " + parentName + " 的直接父类为 " + ROOT_CLASS + "（或无父类），"
                        + "继承链已完整探查（" + className + " → " + parentName + " → " + ROOT_CLASS + "），"
                        + "成员确实不存在；" + className + " 已声明的方法: " + describe(declared)
                        + "；" + parentName + " 已声明的方法: " + describe(parentDeclared));
    }

    private LoadRefusal refuseSignatureMismatch(String className, String member, Set<String> candidates) {
        return Refusals.capabilityGap(
                COMPONENT,
                INVARIANT,
                CLAUSE,
                CapabilityGapCodes.Code.MIXIN_TARGET_SIGNATURE_MISMATCH.code(),
                className + "#" + member,
                "宿主类 " + className + " 声明了 " + describe(candidates) + "，与目标 " + member
                        + " 描述符不一致：名+描述符必须逐字符匹配，同名不代表同一注入目标");
    }

    private LoadRefusal refuseOutOfScopeMember(String className, String member, String methodName) {
        String kind = CONSTRUCTOR.equals(methodName) ? "构造函数" : "静态初始化器";
        return Refusals.capabilityGap(
                COMPONENT,
                INVARIANT,
                CLAUSE,
                CapabilityGapCodes.Code.MIXIN_TARGET_SCOPE_UNSUPPORTED.code(),
                className + "#" + member,
                "成员 " + member + " 在宿主类 " + className + " 上是" + kind
                        + "，v1 注入目标只覆盖方法级目标，不做构造器/初始化器语义推断");
    }

    private LoadRefusal refuseParentAbsent(
            String className, String member, String parentName, Set<String> declared) {
        return Refusals.capabilityGap(
                COMPONENT,
                INVARIANT,
                CLAUSE,
                CapabilityGapCodes.Code.MIXIN_TARGET_INHERITED_UNSUPPORTED.code(),
                className + "#" + member,
                "宿主类 " + className + " 未声明 " + member + "，直接父类 " + parentName
                        + " 不在宿主索引内，无法判定该成员是声明在更上层还是确实不存在；"
                        + "继承推断只做一层（v1 能力边界），拒绝而不是猜；"
                        + className + " 已声明的方法: " + describe(declared));
    }

    private LoadRefusal refuseUpperLevelUnsampled(
            String className, String member, String parentName, String grandName, Set<String> declared) {
        return Refusals.capabilityGap(
                COMPONENT,
                INVARIANT,
                CLAUSE,
                CapabilityGapCodes.Code.MIXIN_TARGET_INHERITED_UNSUPPORTED.code(),
                className + "#" + member,
                "宿主类 " + className + " 未声明 " + member + "，直接父类 " + parentName
                        + " 已索引但未声明该成员，且 " + parentName + " 的直接父类 " + grandName
                        + " 仍存在未探查的层级；继承推断只做一层（v1 能力边界），无法判定该成员是否声明在更上层；"
                        + className + " 已声明的方法: " + describe(declared));
    }

    private LoadRefusal refuseMemberShape(String className, String member, String reason) {
        return Refusals.capabilityGap(
                COMPONENT,
                INVARIANT,
                CLAUSE,
                CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_MALFORMED.code(),
                className + "#" + member,
                "注入成员 \"" + member + "\" 不是合法的 name+descriptor（" + reason + "），"
                        + "无法在不猜测的前提下解析宿主类 " + className);
    }

    /** 目标类里与方法名相同、但描述符不同的候选；升序且去重。 */
    private static Set<String> sameNameCandidates(Set<String> declared, String methodName) {
        String prefix = methodName + "(";
        Set<String> candidates = new TreeSet<>();
        for (String method : declared) {
            if (method.startsWith(prefix)) {
                candidates.add(method);
            }
        }
        return candidates;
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
                text.append("、");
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
