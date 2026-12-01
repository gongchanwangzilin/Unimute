package dev.unimute.inject;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 混入类自己的 {@code @Intrinsic} 成员，以及其中「会真的合并进这个目标类」的那一部分。
 *
 * <p><b>为什么注入解析需要知道这件事</b>：上游把 {@code @Intrinsic} 成员合并进目标类的动作发生在注入点扫描
 * <b>之前</b>。阶段顺序是 MAIN（合并方法与字段）→ INJECT_PREPARE（枚举注入器、扫注入点）→ INJECT_PREINJECT
 * → INJECT_APPLY（{@code MixinApplicatorStandard.java:96} 的 {@code ApplicatorPass} 声明、{@code :291}
 * {@code applyMixin} 的 switch 分派）。合并本身落在 {@code mergeMethod}（{@code :479}）的
 * {@code :509 this.targetClass.methods.add(method)} 上，所以扫注入点时它<b>已经是目标类的成员</b>。
 * {@code mergeIntrinsic}（{@code :606}）只在「目标类本来就有这个成员」时才被调到（{@code mergeMethod:489}
 * 的 {@code target != null} 分支），{@code displace=false}（默认）时打印 {@code Skipping Intrinsic mixin method}
 * 并保留目标类那一份 —— 所以本类的判据是「{@code @Intrinsic} 且目标类当前没有该成员」。
 *
 * <p>上游的选择器解析（{@code MixinPreProcessorStandard}）对 {@code Intrinsic} 零引用：它看得见这个成员，
 * 纯粹是因为 MAIN 阶段已经把它塞进目标类了。我们的解析期现在就能看见同一份事实（混入类字节 + 宿主成员表），
 * 所以候选集由这份合并计划给出，而不是把 {@code TARGET_MEMBER_UNRESOLVED} 放宽成「裸名对上就算」——
 * 那样会把真缺口一起吃掉。
 *
 * <p><b>看不见就不算</b>：目标类不在我们的成员表里时，本类对那个目标类交出<b>空集</b>。
 * 「我们没取到」与「目标类真的没有」是两件事，把前者当成合并前提，等于在一个我们看不全的类上凭空新增成员。
 */
final class IntrinsicMembers {

    private static final String INTRINSIC_DESCRIPTOR = "Lorg/spongepowered/asm/mixin/Intrinsic;";

    /** 一个 {@code @Intrinsic} 成员：{@code name+descriptor} 与 {@code displace}。 */
    record Declaration(String member, boolean displace) {

        Declaration {
            if (member == null || member.isBlank()) {
                throw new IllegalArgumentException("intrinsic.member 不得为空");
            }
        }
    }

    /** 混入类里带 {@code @Intrinsic} 的全部成员（含 {@code displace=true} 的，判据交给调用方）。 */
    static List<Declaration> declared(MixinScanner.Scan scan) {
        List<Declaration> declared = new ArrayList<>();
        for (MixinScanner.Handler handler : scan.handlers()) {
            for (MixinScanner.Annotated annotation : handler.annotations()) {
                if (!INTRINSIC_DESCRIPTOR.equals(annotation.descriptor())) {
                    continue;
                }
                // displace 缺省 false：写了 true 才是「替换目标已有的同一成员」，那条归 @Overwrite 那条路，
                // 不进「会新增进目标类」的候选集。
                boolean displace = annotation.elements().flag("displace").orElse(false);
                declared.add(new Declaration(handler.name() + handler.descriptor(), displace));
            }
        }
        return List.copyOf(declared);
    }

    /**
     * 本混入类会真的合并进每个目标类的成员（{@code name+descriptor}）。
     *
     * @param targetClasses 翻译之后的目标类（点分或内部名都行）
     * @param inventory     宿主成员表；里面没有某个目标类时，那个目标类在结果里缺席而不是「全都会合并」
     */
    static SelfMerged compute(
            MixinScanner.Scan scan, Collection<String> targetClasses, TargetMethodInventory inventory) {
        List<Declaration> declared = declared(scan);
        Map<String, Set<String>> byTargetClass = new TreeMap<>();
        for (String targetClass : targetClasses) {
            Optional<Set<String>> present = inventory.declaredMethods(targetClass);
            if (present.isEmpty()) {
                continue;
            }
            Set<String> merged = new TreeSet<>();
            for (Declaration declaration : declared) {
                if (!declaration.displace() && !present.get().contains(declaration.member())) {
                    merged.add(declaration.member());
                }
            }
            if (!merged.isEmpty()) {
                byTargetClass.put(dotted(targetClass), Set.copyOf(merged));
            }
        }
        return new SelfMerged(byTargetClass);
    }

    /** 按目标类收好的自合并成员集；键是点分类名。 */
    record SelfMerged(Map<String, Set<String>> byTargetClass) {

        /** 没有 {@code @Intrinsic} 成员（或目标类都有）时的空集。 */
        static final SelfMerged NONE = new SelfMerged(Map.of());

        SelfMerged {
            Map<String, Set<String>> copy = new TreeMap<>();
            byTargetClass.forEach((key, value) -> copy.put(dotted(key), Set.copyOf(value)));
            byTargetClass = Map.copyOf(copy);
        }

        /**
         * 这个目标类上，名字命中 {@code names} 的自合并成员。
         *
         * <p>按<b>名字</b>命中而不是整串相等：裸名的语义就是「同名全部重载」（上游 {@code MemberInfo.parse}
         * 把描述符留空、注入时用 {@code Configure.SELECT_MEMBER}），所以这里与宿主展开用的是同一套口径。
         */
        Set<String> named(String targetClass, Collection<String> names) {
            Set<String> members = byTargetClass.get(dotted(targetClass));
            if (members == null || members.isEmpty()) {
                return Set.of();
            }
            Set<String> matched = new TreeSet<>();
            for (String member : members) {
                for (String name : names) {
                    if (member.startsWith(name + "(")) {
                        matched.add(member);
                        break;
                    }
                }
            }
            return Set.copyOf(matched);
        }

        boolean isEmpty() {
            return byTargetClass.isEmpty();
        }
    }

    private static String dotted(String className) {
        return className.replace('/', '.');
    }

    private IntrinsicMembers() {}
}
