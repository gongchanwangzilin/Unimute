package dev.unimute.preflight.host;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import org.objectweb.asm.Opcodes;

/**
 * 成员改名：一个成员在目标命名空间里叫什么，判据只有这一处。
 *
 * <h2>为什么不能只查 (owner, name, descriptor)</h2>
 *
 * <p>映射表把名字登记在<b>声明者</b>名下，覆盖实现那一行往往根本不存在。1.20.1 的真实形态
 * （`AbstractMethodError` 的那次）：
 *
 * <pre>
 *   fux (class_1061, 接口)   m ()V e -&gt; method_4622      &lt;- 表里有
 *   fuu (class_1059, 实现)   m ()V e -&gt; （没有这一行）   &lt;- 表里没有
 *   fug (class_1044, 父类)   m ()V e -&gt; method_22604      &lt;- private，不可继承
 * </pre>
 *
 * <p>逐类查表的结果是：接口方法被改名成 {@code method_4622}，而实现类那个同名同描述符的方法仍叫 {@code e}——
 * 覆盖关系断了，运行期 {@code AbstractMethodError}。所以查不到时必须<b>沿覆盖链取声明者的名字并应用到本成员</b>，
 * 这不是「退一步找找看」，这是改名唯一正确的语义（tiny-remapper 同样这么做）。
 *
 * <h2>次序与两条不许含糊的地方</h2>
 *
 * <ol>
 *   <li><b>先本类</b>：(owner,name,desc) 在表里就返回它，不再看链；</li>
 *   <li><b>再沿链，按派生程度</b>：本类 → 直接父类/接口 → 上一层的父类/接口……同层有答案就定；</li>
 *   <li><b>跳过 private / static 的上层声明</b>：它们不被继承。上面那个 {@code fug.e()V} 是 private
 *       且有自己名字 {@code method_22604}，不过滤就会让 {@code fuu.e()} 看到两个候选——
 *       而正确答案只有一个（接口那个）；</li>
 *   <li><b>同层多个不同答案不猜</b>：返回 {@link Resolution.Ambiguous}，由调用方响亮地报。
 *       「不唯一不许静默」和判断成员落点是同一条规矩。</li>
 * </ol>
 *
 * <p>另注：本类的三个方法都<b>不做全表按名查</b>。实测 {@code mappedMemberGlobally("e","()V")} 在真实映射表上
 * 返回的是第三个类（{@code method_51452}）的名字——按名查会串到别人家，那条路在本项目里不许用。
 */
public final class HostMemberNames {

    /** 一次改名结论。三态，没有第四态：「没有答案」与「有多个答案」必须分开，否则调用方只能猜。 */
    public sealed interface Resolution {

        /** 有唯一答案：目标命名空间里的名字，以及这个答案来自哪个声明者。 */
        record Mapped(String name, String declaredBy) implements Resolution {}

        /** 链上没有任何映射：这个成员本来就该原样保留（合成方法、lambda 体、未被映射的私有助手）。 */
        record Unmapped() implements Resolution {}

        /** 同一派生层上有多个不同答案：不猜，交由调用方报出候选。 */
        record Ambiguous(String requested, Set<String> candidates) implements Resolution {}
    }

    private final HostNameMappings naming;
    private final HostClassIndex index;

    private HostMemberNames(HostNameMappings naming, HostClassIndex index) {
        this.naming = naming;
        this.index = index;
    }

    /**
     * @param naming 映射表（混淆 → 目标命名空间）
     * @param index  <b>同一套映射所描述的</b>那份类结构索引：链、声明与访问位都从这里读
     */
    public static HostMemberNames of(HostNameMappings naming, HostClassIndex index) {
        Objects.requireNonNull(naming, "映射表不得为空");
        Objects.requireNonNull(index, "类结构索引不得为空");
        return new HostMemberNames(naming, index);
    }

    /** 成员坐标：{@code owner} 是混淆内部名（{@code fuu}），{@code name} 与 {@code descriptor} 同表里的键。 */
    public Resolution resolve(
            String owner, String name, String descriptor, HostNameMappings.MemberKind kind) {
        Objects.requireNonNull(owner, "owner 不得为空");
        Objects.requireNonNull(name, "name 不得为空");
        Objects.requireNonNull(descriptor, "descriptor 不得为空");
        Objects.requireNonNull(kind, "kind 不得为空");

        String ownName = mapped(owner, name, descriptor, kind);
        if (!ownName.equals(name)) {
            return new Resolution.Mapped(ownName, owner);
        }

        // 只有「能被覆盖的成员」才谈得上沿链取名：本成员自己是 private/static 时它不是任何人的覆盖，
        // 给它安上接口/父类的名字会把两个不同的成员合成一个（静默的错误改名，比不改名贵得多）。
        Optional<HostClassIndex.ClassFacts> ownerFacts = index.facts(owner);
        Boolean ownerStatic = null;
        if (ownerFacts.isPresent() && declares(ownerFacts.get(), name, descriptor, kind)) {
            Integer ownerAccess = access(ownerFacts.get(), name, descriptor, kind);
            if (ownerAccess == null || (ownerAccess & Opcodes.ACC_PRIVATE) != 0) {
                // private 成员不可能被别处引用：它没有覆盖关系，给它安上别人的名字会把两个成员合成一个。
                return new Resolution.Unmapped();
            }
            ownerStatic = (ownerAccess & Opcodes.ACC_STATIC) != 0;
        } else if (ownerFacts.isEmpty()) {
            return new Resolution.Unmapped();
        }

        Set<String> seen = new LinkedHashSet<>();
        seen.add(owner);
        Set<String> frontier = new LinkedHashSet<>();
        frontier.add(owner);
        while (!frontier.isEmpty()) {
            Set<String> nextLevel = new LinkedHashSet<>();
            for (String type : frontier) {
                for (String superType : index.superTypes(type).orElse(Set.of())) {
                    if (seen.add(superType)) {
                        nextLevel.add(superType);
                    }
                }
            }
            Map<String, String> nameToDeclarer = new LinkedHashMap<>();
            // lambda 里要引用，先定住（ownerStatic 在上面按 owner 的访问位赋值过）。
            final Boolean sameFamily = ownerStatic;
            for (String type : nextLevel) {
                // 这一层看不清它的声明与访问位，就不在这一层下结论：往上继续找，别拿看不见的层猜。
                // 写成 filter 链而不是「守卫 + continue」：后者的几个出口在静态检查里与静默跳过长得一样，
                // 读的人分不清「这层没声明」「这层我们没看到」「这层是 private / 不是同一成员族」。
                index.facts(type)
                        .filter(declared -> declares(declared, name, descriptor, kind))
                        .filter(declared -> inheritableThrough(declared, name, descriptor, kind, sameFamily))
                        .ifPresent(declared -> {
                            String mappedHere = mapped(type, name, descriptor, kind);
                            if (!mappedHere.equals(name)) {
                                nameToDeclarer.putIfAbsent(mappedHere, type);
                            }
                        });
            }
            if (nameToDeclarer.size() == 1) {
                Map.Entry<String, String> only = nameToDeclarer.entrySet().iterator().next();
                return new Resolution.Mapped(only.getKey(), only.getValue());
            }
            if (nameToDeclarer.size() > 1) {
                return new Resolution.Ambiguous(name, new TreeSet<>(nameToDeclarer.keySet()));
            }
            frontier = nextLevel;
        }
        return new Resolution.Unmapped();
    }

    /** 便利方法：只回答「改不改」，{@link Resolution.Ambiguous} 与 {@link Resolution.Unmapped} 都原样保留。 */
    public String appliedName(String owner, String name, String descriptor, HostNameMappings.MemberKind kind) {
        Resolution resolution = resolve(owner, name, descriptor, kind);
        return resolution instanceof Resolution.Mapped mapped ? mapped.name() : name;
    }

    private String mapped(String owner, String name, String descriptor, HostNameMappings.MemberKind kind) {
        // 索引里的类名是点分写法，映射表的键是内部写法（a/b/C）：这里换一次，调用方两边随便给。
        // 描述符本来就是内部写法（Lfoo/bar;），不做任何替换。
        String internalOwner = owner.replace('.', '/');
        return kind == HostNameMappings.MemberKind.METHOD
                ? naming.methodName(internalOwner, name, descriptor)
                : naming.fieldName(internalOwner, name, descriptor);
    }

    /**
     * 这一层的声明能否把名字摊到子类成员头上：非 private、且与调用点同属一个成员族（静态/实例不串）。
     *
     * <p>访问位读不到按「不能」处理——宁可这条链暂时取不到名字，也不要把一个私有声明的名字摊到子类成员上；
     * 「static 与实例不是同一个成员族」同理，串过去就是把两个成员合成一个。
     */
    private static boolean inheritableThrough(
            HostClassIndex.ClassFacts facts,
            String name,
            String descriptor,
            HostNameMappings.MemberKind kind,
            Boolean ownerStatic) {
        return Optional.ofNullable(access(facts, name, descriptor, kind))
                .filter(superAccess -> (superAccess & Opcodes.ACC_PRIVATE) == 0)
                .filter(superAccess -> ownerStatic == null
                        || ((superAccess & Opcodes.ACC_STATIC) != 0) == ownerStatic)
                .isPresent();
    }

    private static boolean declares(
            HostClassIndex.ClassFacts facts, String name, String descriptor, HostNameMappings.MemberKind kind) {
        return kind == HostNameMappings.MemberKind.METHOD
                ? facts.methods().contains(name + descriptor)
                : facts.fields().contains(name + ":" + descriptor);
    }

    /**
     * 这个上层声明能不能被继承：{@code private} 与 {@code static} 都不能。
     *
     * <p>访问位读不到时按「不能继承」处理：宁可这条链暂时取不到名字，也不要把一个私有声明的名字
     * 摊到子类成员头上——那会把一个可诊断的「没改名」变成一次静默的错误改名。
     */
    private static Integer access(
            HostClassIndex.ClassFacts facts, String name, String descriptor, HostNameMappings.MemberKind kind) {
        return kind == HostNameMappings.MemberKind.METHOD
                ? facts.methodAccess().get(name + descriptor)
                : facts.fieldAccess().get(name + ":" + descriptor);
    }
}
