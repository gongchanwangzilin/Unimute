package dev.unimute.inject;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 裸名选择器（{@code method = "tick"}：没有括号也没有描述符）的展开规则：按名字取目标类的<b>全部</b>重载。
 *
 * <p>上游 {@code MemberInfo.parse} 在没有 {@code (} 也没有 {@code :} 时把描述符留成 {@code null}
 * （{@code MemberInfo.java:871-913}），注入时用 {@code Configure.SELECT_MEMBER} 按名字匹配全部重载。
 * 所以「挑一个重载」不是保守做法，是替模组少注入。
 *
 * <p><b>为什么单独一个类</b>：{@code @Inject} 一族与 {@code @ModifyArg} 一族都要这条规则，两边各写一份
 * 就会在「哪些方法算同一个名字」上分叉（今天已经出现过一次：一边挑公开方法、一边展开全集）。判据一处、
 * 载体各一：展开规则只有这一份，怎么建计划（{@link InjectionPlan} 还是 {@code ArgPlan}）归各自的族。
 *
 * <p><b>不按访问标志收窄</b>：private 方法与合成 lambda 体（{@code lambda$tick$0}）都是上游合法的注入落点。
 * 用 {@code ACC_PUBLIC} 一类条件收窄会把注入静默挪到同名的公开方法上——落点还在、台账 {@code APPLIED}
 * 也在涨，实际打在没人走的方法里。
 *
 * <p><b>三态互斥</b>，相加等于被问到的全部裸名声明：
 *
 * <ul>
 *   <li>{@link Result.Expanded}：展开出 N ≥ 1 条重载；</li>
 *   <li>{@link Result.Absent}：目标类在、连同名方法都没有 —— 归模组（{@code TARGET_METHOD_ABSENT}）；</li>
 *   <li>{@link Result.Unresolvable}：目标类本身解析不到 —— 归 L3 的类表。</li>
 * </ul>
 *
 * <p>「展开为 0 条」就是 {@link Result.Absent}，<b>没有静默返回空列表这一态</b>。
 */
public final class BareNameExpansion {

    private BareNameExpansion() {}

    /** 一次展开的结局，三态互斥，没有第四态。 */
    public sealed interface Result {

        /**
         * 展开成 N ≥ 1 条重载，调用方逐条建自己的计划。
         *
         * @param targetClass 目标类的内部名
         * @param methods     匹配到的成员，{@code name+descriptor} 形态，按字典序
         */
        record Expanded(String targetClass, List<String> methods) implements Result {
            public Expanded {
                if (methods == null || methods.isEmpty()) {
                    throw new IllegalArgumentException(
                            "Expanded.methods 不得为空：零命中就是 Absent，不许静默返回空列表");
                }
                methods = List.copyOf(methods);
            }
        }

        /**
         * 目标类在、但连同名方法都没有：该类的成员表在我们手里，这是成员真的不存在，归模组。
         *
         * @param declaredMethods 这个类可见的方法条数，写进拒绝理由让人能复核我们确实查过
         */
        record Absent(String targetClass, String name, int declaredMethods) implements Result {}

        /** 目标类本身拿不到或读不了：归 L3 的类表，不是模组的问题。 */
        record Unresolvable(String targetClass, String reason) implements Result {
            public Unresolvable {
                if (reason == null || reason.isBlank()) {
                    throw new IllegalArgumentException("Unresolvable.reason 不得为空：读不了必须说清为什么");
                }
            }
        }
    }

    /**
     * 按单个类的字节展开：只看<b>这个类自己声明</b>的方法。
     *
     * <p>调用方手里有合并过父类与接口的成员表时，改调
     * {@link #expand(TargetMethodInventory, String, String)}——只凭一个类的字节看不到继承来的成员，
     * 那会把「声明在父类上」的裸名判成模组缺陷。
     *
     * @param targetClassBytes 目标类字节；{@code null} 或不是 class 文件时返回 {@link Result.Unresolvable}
     * @param name             制品里写的裸名，逐字
     */
    public static Result expand(byte[] targetClassBytes, String name) {
        List<String> members = new ArrayList<>();
        String[] className = new String[1];
        try {
            new ClassReader(targetClassBytes)
                    .accept(new MemberCollector(members, className), ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG
                            | ClassReader.SKIP_FRAMES);
        } catch (RuntimeException unreadable) {
            return refuseUnreadable(String.valueOf(className[0]), unreadable);
        }
        return select(className[0], members, name);
    }

    /**
     * 字节读不了：**不猜**，转成 {@link Result.Unresolvable}（调用方按缺口记，不算模组缺陷）。
     *
     * <p>单独成方法是为了让「读不了」这件事只有一个出口——catch 里直接拼字符串的话，
     * 这句话迟早会在别处再写一遍，然后两处不一致。
     */
    private static Result refuseUnreadable(String className, RuntimeException unreadable) {
        return new Result.Unresolvable(className,
                "目标类字节读不了：" + unreadable.getClass().getSimpleName() + ": " + unreadable.getMessage());
    }

    /**
     * 按合并过的成员表展开（宿主字节合并父类与接口得来），{@link SelectorParser} 走这一条。
     *
     * @param targetClass 目标类（点分或内部名都行，清单实现自己规范化）
     */
    public static Result expand(TargetMethodInventory inventory, String targetClass, String name) {
        Optional<Set<String>> declared = inventory.declaredMethods(targetClass);
        if (declared.isEmpty()) {
            return new Result.Unresolvable(targetClass,
                    "宿主清单里没有这个类：这与「类里没有这个方法」是两件事，归我们的类表而不是模组");
        }
        return select(targetClass, declared.get().stream().sorted().toList(), name);
    }

    private static Result select(String targetClass, List<String> members, String name) {
        List<String> matched = members.stream()
                .filter(member -> member.startsWith(name + "("))
                .sorted()
                .toList();
        if (matched.isEmpty()) {
            return new Result.Absent(targetClass, name, members.size());
        }
        return new Result.Expanded(targetClass, matched);
    }

    /** 收集全部方法（{@code name+descriptor}），<b>不看访问标志</b>：private 与 synthetic 都要。 */
    private static final class MemberCollector extends ClassVisitor {

        private final List<String> members;
        private final String[] className;

        MemberCollector(List<String> members, String[] className) {
            super(Opcodes.ASM9);
            this.members = members;
            this.className = className;
        }

        @Override
        public void visit(int version, int access, String name, String signature, String superName,
                String[] interfaces) {
            className[0] = name;
        }

        @Override
        public MethodVisitor visitMethod(
                int access, String name, String descriptor, String signature, String[] exceptions) {
            members.add(name + descriptor);
            return null;
        }
    }
}
