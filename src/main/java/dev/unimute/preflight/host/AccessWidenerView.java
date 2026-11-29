package dev.unimute.preflight.host;

import dev.unimute.ir.UmIr;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * {@code accessWideners} 的宿主侧视图：把 UMIR 里逐条的访问放宽声明，变成「这个类/成员被放宽了没有」。
 *
 * <h2>为什么需要一层视图</h2>
 *
 * <p>IR 里的目标是**模组声明的写法**（多半是 mojmap 或 intermediary 名），而访问裁决发生在宿主命名空间的
 * 字节码事实上。直接拿两边字符串比，命中与否取决于巧合。所以这里把目标归一到宿主命名空间再比对。
 *
 * <h2>成员按名字匹配，不带描述符</h2>
 *
 * <p>access widener 的成员目标本来就不带描述符（{@code accessible field net.minecraft.Foo#bar}）。
 * 一个名字命中多个重载时放宽的是**全部**重载——这与 Fabric 的行为一致，不是我们的宽松；要收紧就必须改
 * 文件格式，而那不是我们定义的格式。
 *
 * <h2>两条不做的</h2>
 *
 * <ol>
 *   <li><b>不推断</b>：类级 {@code accessible} 不等于它的成员都 accessible（Fabric 语义如此），
 *       所以成员放宽必须有成员条目，缺就是缺。</li>
 *   <li><b>不兜底</b>：查不到就返回 false，由调用方给出「未放宽」的裁决与证据，而不是在这里放行。</li>
 * </ol>
 */
public final class AccessWidenerView {

    private static final String METHOD_PREFIX = "M|";
    private static final String FIELD_PREFIX = "F|";

    private final Set<String> classesByModifier = new TreeSet<>();
    private final Set<String> membersByModifier = new TreeSet<>();
    /**
     * 把宿主命名空间里的类名换到条目记的另一个命名空间；没有投影时是恒等。
     *
     * <p>用恒等函数而不是 {@code null} 判断：这样查询路径里没有「因为没配投影所以提前返回」的分支，
     * 也就没有一条看起来像静默降级的空返回——恒等本身就是正确语义（两边同名）。
     */
    private final java.util.function.UnaryOperator<String> ownerAlias;

    private AccessWidenerView(java.util.function.UnaryOperator<String> ownerAlias) {
        this.ownerAlias = ownerAlias;
    }

    /** 空视图：任何访问都不被放宽。等价于「这个模组没有 access widener」。 */
    public static AccessWidenerView empty() {
        return new AccessWidenerView(owner -> owner);
    }

    public static AccessWidenerView of(List<UmIr.AccessWidener> wideners) {
        return of(wideners, null, null);
    }

    /**
     * 建视图，并可选地把目标归一到宿主命名空间。
     *
     * @param projection      为 null 表示目标已经是宿主命名空间的名字，不做投影
     * @param targetNamespace 要投影到的命名空间（通常是宿主索引的命名空间）
     */
    public static AccessWidenerView of(
            List<UmIr.AccessWidener> wideners, HostMemberProjection projection, String targetNamespace) {
        Objects.requireNonNull(wideners, "accessWideners 不得为空（没有就传空列表）");
        if (projection == null ^ targetNamespace == null) {
            throw new IllegalArgumentException("投影与目标命名空间必须同时给或同时不给");
        }
        java.util.function.UnaryOperator<String> alias = projection == null
                ? owner -> owner
                : owner -> normalize(projection.projectClassTo(
                        targetNamespace.equals(projection.mojmapNamespace())
                                ? projection.intermediaryNamespace()
                                : projection.mojmapNamespace(),
                        owner));
        AccessWidenerView view = new AccessWidenerView(alias);
        for (UmIr.AccessWidener widener : wideners) {
            for (UmIr.AccessWidenerDeclaration declaration : widener.declarations()) {
                view.record(declaration);
            }
        }
        return view;
    }

    /** 类级条目：{@code accessible class X} 这类。 */
    public boolean widenedClass(String className, UmIr.AccessModifier modifier) {
        return classesByModifier.contains(classKey(modifier, normalize(className)));
    }

    /**
     * 成员级条目：{@code accessible field X#y} 这类，按名字匹配不带描述符。
     *
     * @param memberName 方法名或字段名
     */
    public boolean widenedMember(
            UmIr.AccessTargetKind kind, UmIr.AccessModifier modifier, String className, String memberName) {
        String owner = normalize(className);
        String member = memberName.trim();
        if (membersByModifier.contains(memberKey(modifier, kind, owner, member))) {
            return true;
        }
        String alias = ownerAlias.apply(owner);
        return !alias.equals(owner) && membersByModifier.contains(memberKey(modifier, kind, alias, member));
    }

    private void record(UmIr.AccessWidenerDeclaration declaration) {
        String target = declaration.target().trim();
        int hash = target.indexOf('#');
        String owner = normalize(hash < 0 ? target : target.substring(0, hash));
        if (hash < 0) {
            if (declaration.kind() != UmIr.AccessTargetKind.CLASS) {
                throw new IllegalArgumentException("access widener 目标 '" + target + "' 没有 #成员名，"
                        + "但声明的是 " + declaration.kind() + "；类目标必须写 kind=CLASS，成员目标必须带 #成员名");
            }
            classesByModifier.add(classKey(declaration.modifier(), owner));
            return;
        }
        String memberName = target.substring(hash + 1).trim();
        if (memberName.isEmpty()) {
            throw new IllegalArgumentException("access widener 目标 '" + target + "' 的成员名为空");
        }
        if (declaration.kind() == UmIr.AccessTargetKind.CLASS) {
            throw new IllegalArgumentException("access widener 目标 '" + target + "' 带了 #成员名，"
                    + "但声明的是 CLASS；成员目标必须写 METHOD 或 FIELD");
        }
        membersByModifier.add(memberKey(declaration.modifier(), declaration.kind(), owner, memberName));
    }

    private static String classKey(UmIr.AccessModifier modifier, String owner) {
        return modifier.name() + "|" + owner;
    }

    private static String memberKey(
            UmIr.AccessModifier modifier, UmIr.AccessTargetKind kind, String owner, String memberName) {
        return modifier.name() + "|" + (kind == UmIr.AccessTargetKind.METHOD ? METHOD_PREFIX : FIELD_PREFIX) + owner
                + "#" + memberName;
    }

    private static String normalize(String className) {
        String trimmed = className.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("access widener 目标类名不得为空");
        }
        return trimmed.replace('/', '.');
    }
}
