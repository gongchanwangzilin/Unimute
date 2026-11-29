package dev.unimute.preflight.host;

import dev.unimute.ir.UmIr;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import org.objectweb.asm.Opcodes;

/**
 * 访问裁决：一个注入目标在宿主里**能不能被碰**，以及判这个结论用了什么证据。
 *
 * <h2>为什么要单独一档</h2>
 *
 * <p>解析命中不等于能注入：{@code private} 成员上写 {@code @Inject}，解析得再对，运行期也是
 * {@code IllegalAccessError}。以前这条判据根本不存在，所以 access widener 解析进来也无人消费——
 * 「解析了但不生效」和「没解析」在报表上长得一样。
 *
 * <h2>三态，没有第四态</h2>
 *
 * <ul>
 *   <li>{@link AccessVerdict#ACCESSIBLE}：字节码访问位就是 {@code public}/{@code protected}，不需要放宽。</li>
 *   <li>{@link AccessVerdict#WIDENED}：访问位不够，但模组的 access widener 把它放宽了——
 *       **这一档是「拒绝不成立」的证据**，不是「凑合能跑」。</li>
 *   <li>{@link AccessVerdict#NOT_ACCESSIBLE}：既不是 public/protected，也没有被放宽。带实际访问位。</li>
 * </ul>
 *
 * <p>{@code extendable}（允许继承）与 {@code mutable}（允许改写 final）不在这三态里：它们是
 * 「能不能继承」「能不能赋 final」，与「能不能访问」是两回事，分别通过
 * {@link AccessWidenerView#widenedClass} / {@link AccessWidenerView#widenedMember} 查询，由调用方按场景用。
 */
public final class HostMemberAccess {

    /** 访问裁决的三种结局。 */
    public enum AccessVerdict { ACCESSIBLE, WIDENED, NOT_ACCESSIBLE }

    /**
     * 一次裁决：结论 + 实际访问位 + 声明者 + 人话理由。
     *
     * @param actualAccess 声明处的 ASM 访问位（{@code 0} 表示没取到——那时结论一定是 {@code NOT_ACCESSIBLE}）
     */
    public record AccessDecision(
            AccessVerdict verdict, int actualAccess, String declaredBy, String explanation) {
        public AccessDecision {
            Objects.requireNonNull(verdict, "verdict");
            Objects.requireNonNull(declaredBy, "declaredBy");
            Objects.requireNonNull(explanation, "explanation");
        }

        /** 能不能碰：{@code ACCESSIBLE}/{@code WIDENED} 都算能，{@code NOT_ACCESSIBLE} 不算。 */
        public boolean injectable() {
            return verdict != AccessVerdict.NOT_ACCESSIBLE;
        }
    }

    private HostMemberAccess() {}

    /**
     * 判一个成员在宿主里能不能被访问。
     *
     * @param index    宿主索引（要有访问位；只有名字事实的索引判不了）
     * @param wideners 这份模组的访问放宽视图
     * @param className 目标类（点分或内部名皆可）
     * @param member   精确成员文本：方法 {@code name+descriptor}，字段 {@code name:descriptor}
     */
    public static AccessDecision decide(
            HostClassIndex index, AccessWidenerView wideners, String className, String member) {
        Objects.requireNonNull(index, "宿主索引不得为空");
        Objects.requireNonNull(wideners, "访问放宽视图不得为空（没有就传 empty()）");
        Objects.requireNonNull(className, "目标类名不得为空");
        Objects.requireNonNull(member, "成员声明不得为空");

        String target = className.trim().replace('/', '.');
        String memberText = member.trim();
        UmIr.AccessTargetKind kind = memberText.contains(":") ? UmIr.AccessTargetKind.FIELD : UmIr.AccessTargetKind.METHOD;
        String memberName = nameOf(memberText);

        String declaring = target;
        Optional<HostClassIndex.ClassFacts> facts = index.facts(target);
        int access = accessOf(facts, memberText, kind);
        if (access == Integer.MIN_VALUE) {
            declaring = declaringClassOf(index, target, memberText).orElse(target);
            Optional<HostClassIndex.ClassFacts> declaringFacts = index.facts(declaring);
            access = accessOf(declaringFacts, memberText, kind);
        }
        if (access == Integer.MIN_VALUE) {
            // 索引里没有这个成员：这是调用方给了错坐标，不是裁决结果。不编一个结论出来。
            throw new IllegalArgumentException(
                    "宿主索引里没有 " + target + "#" + memberText + " 的访问位，无法裁决；先解析再裁决");
        }

        if (isVisibleOutsidePackage(access)) {
            return new AccessDecision(
                    AccessVerdict.ACCESSIBLE, access, declaring, "字节码访问位 " + describe(access) + "，无需放宽");
        }
        if (wideners.widenedMember(kind, UmIr.AccessModifier.ACCESSIBLE, declaring, memberName)) {
            return new AccessDecision(
                    AccessVerdict.WIDENED,
                    access,
                    declaring,
                    "字节码访问位 " + describe(access) + "，但 access widener 允许访问（accessible "
                            + (kind == UmIr.AccessTargetKind.METHOD ? "method" : "field") + " " + declaring + "#"
                            + memberName + "）");
        }
        return new AccessDecision(
                AccessVerdict.NOT_ACCESSIBLE,
                access,
                declaring,
                "字节码访问位 " + describe(access) + "，且 access widener 没有放宽它");
    }

    /** {@code public} 或 {@code protected}：跨包可访问，不需要放宽。 */
    private static boolean isVisibleOutsidePackage(int access) {
        return (access & (Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED)) != 0;
    }

    private static int accessOf(
            Optional<HostClassIndex.ClassFacts> facts, String memberText, UmIr.AccessTargetKind kind) {
        if (facts.isEmpty()) {
            return Integer.MIN_VALUE;
        }
        HostClassIndex.ClassFacts value = facts.get();
        String key = kind == UmIr.AccessTargetKind.FIELD ? memberText : memberText;
        Integer access = kind == UmIr.AccessTargetKind.FIELD
                ? value.fieldAccess().get(key)
                : value.methodAccess().get(key);
        return access == null ? Integer.MIN_VALUE : access;
    }

    private static Optional<String> declaringClassOf(HostClassIndex index, String dotted, String memberText) {
        Set<String> visited = new TreeSet<>();
        Set<String> pending = new TreeSet<>();
        pending.add(dotted);
        while (!pending.isEmpty()) {
            String current = pending.iterator().next();
            pending.remove(current);
            if (!visited.add(current)) {
                continue;
            }
            Optional<HostClassIndex.ClassFacts> facts = index.facts(current);
            if (facts.isPresent() && (facts.get().methods().contains(memberText) || facts.get().fields().contains(memberText))) {
                return Optional.of(current);
            }
            index.superTypes(current).ifPresent(pending::addAll);
        }
        return Optional.empty();
    }

    private static String nameOf(String memberText) {
        int paren = memberText.indexOf('(');
        if (paren >= 0) {
            return memberText.substring(0, paren);
        }
        int colon = memberText.indexOf(':');
        return colon >= 0 ? memberText.substring(0, colon) : memberText;
    }

    private static String describe(int access) {
        StringBuilder text = new StringBuilder();
        if ((access & Opcodes.ACC_PUBLIC) != 0) {
            text.append("public ");
        }
        if ((access & Opcodes.ACC_PROTECTED) != 0) {
            text.append("protected ");
        }
        if ((access & Opcodes.ACC_PRIVATE) != 0) {
            text.append("private ");
        }
        if ((access & Opcodes.ACC_STATIC) != 0) {
            text.append("static ");
        }
        if ((access & Opcodes.ACC_FINAL) != 0) {
            text.append("final ");
        }
        String rendered = text.toString().trim();
        return rendered.isEmpty() ? "包私有(0x" + Integer.toHexString(access) + ")" : rendered;
    }
}
