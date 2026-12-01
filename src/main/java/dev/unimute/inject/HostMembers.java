package dev.unimute.inject;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 宿主类的成员声明索引：一个成员到底由哪一层声明。
 *
 * <p>注入落点不能用"请求里的类名"直接定位——Mixin 的目标常常继承自父类或接口（渲染组 156 条里有 7 条
 * 走继承，例如 {@code method_8314} 声明在 {@code BlockAndTintGetter} 上）。拿子类字节码去找到不存在的声明，
 * 只会把一个合法注入误判成"目标不存在"。
 *
 * <p>查找按<b>层级</b>推进：本类 → 直接父类型 → 再上一层（宽度优先）。同一成员在子类覆写了父类实现时，
 * 是<b>子类那一层先命中</b>，取最具体的那个声明——覆写不是歧义。只有同一层里出现多个候选才算歧义
 * （例如两个接口各自声明了同名同描述符的成员），那时由调用方拒绝并列全候选。
 *
 * <p>只读本层已经拿到的 class 字节；链上缺类时返回 {@link Lookup#missing}，不猜也不联网补。
 */
final class HostMembers {

    /** 一次查找的结果。 */
    sealed interface Lookup {

        /** 唯一声明者。 */
        record Found(String declaredBy, String member) implements Lookup {}

        /** 本类与可见的父类/接口都没有声明这个成员。 */
        record Missing(String detail) implements Lookup {}

        /** 多个父类型各声明了一份；调用方必须拒绝，不能挑第一个。 */
        record Ambiguous(java.util.List<String> declaredBy) implements Lookup {}

        /**
         * 目标类自己没有同名声明，但按<b>覆写关系</b>能唯一确定实现：{@code member} 是目标类里那个
         * 同描述符的方法，{@code viaName} 是选择器写的那份名字（声明在某个父类型上）。
         *
         * <p>这不是猜：JVM 解析方法调用用的就是这条关系（父类型声明的名字 + 实现类按同描述符覆写），
         * 两个字节事实都在我们手里。{@code @Shadow} 实例字段尤其需要它——字段挂在实现类上，
         * 而选择器写的是接口那边的名字。
         */
        record Override(String declaredBy, String member, String viaName) implements Lookup {}
    }

    /** 一条类的结构事实。 */
    private record ClassInfo(String internalName, String superName, java.util.List<String> interfaces,
            Set<String> methods, java.util.Map<String, Integer> methodAccess, boolean isInterface) {}

    private final Map<String, ClassInfo> classes;

    private HostMembers(Map<String, ClassInfo> classes) {
        this.classes = Map.copyOf(classes);
    }

    static HostMembers of(Map<String, byte[]> hostClasses) {
        Map<String, ClassInfo> read = new LinkedHashMap<>();
        for (Map.Entry<String, byte[]> entry : hostClasses.entrySet()) {
            Set<String> methods = new TreeSet<>();
            java.util.Map<String, Integer> methodAccess = new java.util.LinkedHashMap<>();
            String[] names = new String[2];
            boolean[] isInterface = new boolean[1];
            java.util.List<String> interfaces = new java.util.ArrayList<>();
            new ClassReader(entry.getValue()).accept(new ClassVisitor(Opcodes.ASM9) {
                @Override
                public void visit(int version, int access, String name, String signature, String superName,
                        String[] implemented) {
                    names[0] = name;
                    names[1] = superName;
                    isInterface[0] = (access & Opcodes.ACC_INTERFACE) != 0;
                    if (implemented != null) {
                        interfaces.addAll(java.util.List.of(implemented));
                    }
                }

                @Override
                public MethodVisitor visitMethod(
                        int access, String name, String descriptor, String signature, String[] exceptions) {
                    methods.add(name + descriptor);
                    methodAccess.put(name + descriptor, access);
                    return null;
                }
            }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            interfaces.sort(String::compareTo);
            read.put(names[0], new ClassInfo(names[0], names[1], java.util.List.copyOf(interfaces), methods,
                    java.util.Map.copyOf(methodAccess), isInterface[0]));
        }
        return new HostMembers(read);
    }

    /**
     * 找出成员的真实声明者。
     *
     * @param internalName 请求的类（内部名）
     * @param member       {@code name+descriptor}
     */
    Lookup declaringClass(String internalName, String member) {
        if (!member.contains("(")) {
            return fieldDeclaringClass(internalName, member);
        }
        // 构造器与静态初始化器**不参与继承**（JVMS 4.4.2 / 5.4.3.3：`<init>` / `<clinit>` 只在命名的那个类上解析，
        // 父类的构造器不会成为子类的成员）。沿父链找会把 `@Inject(method = "<init>")` 挪到某个父类的构造器上，
        // 而那条构造器根本不会被模组的目标类调用：落点还在、台账看着有进展，实际打在一个没人走的方法里。
        // 真实样本（krypton 0.2.3，`flushconsolidation.ClientConnectionMixin`）：`@Mixin(class_2535)`、
        // `method = "<init>"` 在本类只匹配到 `<init>(Lnet/minecraft/class_2598;)V` 时还正常，而
        // `<init>()V` 这套在 `class_2535` 上不存在，父链把它归位到 `io/netty/channel/SimpleChannelInboundHandler`，
        // 于是该 Mixin 的 `@Shadow field_11651` 在归位后的类里当然不存在，报成 `MERGE_SHADOW_MEMBER_ABSENT`——
        // 一条把我们的归位错误写成「模组声明不存在」的假缺口。
        if (member.startsWith("<init>") || member.startsWith("<clinit>")) {
            ClassInfo self = classes.get(internalName);
            if (self == null) {
                return new Lookup.Missing("请求的类 " + internalName + " 的字节码不在本次输入里，无法核对 " + member);
            }
            return self.methods().contains(member)
                    ? new Lookup.Found(internalName, member)
                    : new Lookup.Missing("类 " + internalName + " 自己没有声明 " + member
                            + "（构造器与静态初始化器不继承，父类上的同名成员不是它的成员）");
        }
        Set<String> unreadable = new TreeSet<>();
        java.util.List<String> level = new java.util.ArrayList<>();
        java.util.List<String> next = new java.util.ArrayList<>();
        Set<String> seen = new TreeSet<>();
        level.add(internalName);
        while (!level.isEmpty()) {
            java.util.List<String> declaredByClass = new java.util.ArrayList<>();
            java.util.List<String> declaredByInterface = new java.util.ArrayList<>();
            for (String current : level) {
                if (!seen.add(current)) {
                    continue;
                }
                ClassInfo info = classes.get(current);
                if (info == null) {
                    unreadable.add(current);
                    continue;
                }
                if (info.methods().contains(member)) {
                    (info.isInterface() ? declaredByInterface : declaredByClass).add(current);
                }
                if (info.superName() != null) {
                    next.add(info.superName());
                }
                next.addAll(info.interfaces());
            }
            if (!declaredByClass.isEmpty() || !declaredByInterface.isEmpty()) {
                java.util.List<String> candidates = declaredByClass.isEmpty() ? declaredByInterface : declaredByClass;
                if (candidates.size() == 1) {
                    return new Lookup.Found(candidates.get(0), member);
                }
                java.util.List<String> sorted = new java.util.ArrayList<>(candidates);
                sorted.sort(String::compareTo);
                return new Lookup.Ambiguous(java.util.List.copyOf(sorted));
            }
            level = next;
            next = new java.util.ArrayList<>();
        }
        if (!unreadable.isEmpty()) {
            return new Lookup.Missing("继承链上这些类的字节码不在本次输入里：" + unreadable
                    + "；缺链条目就无法证明声明者，不能改成按名字猜");
        }
        return new Lookup.Missing("类 " + internalName + " 及其可见父类型都没有声明 " + member);
    }

    /**
     * 字段声明者：<b>只沿超类链走，不走接口</b>。
     *
     * <p>接口没有实例字段。沿着 {@code interfaces} 找出一个「声明了这个字段」的接口，看着像找到了归属，
     * 实际是把注入点挂到了一个装不下它的地方——{@code @Shadow} 实例字段落上去必然找不到，
     * 而记录下来的理由会被读成「模组声明不存在」。sodium 的 5 条就是这么来的：字段在
     * {@code class_1095} 的字节里明明存在，归位却顺着 {@code implements class_1087} 走到了接口。
     *
     * <p>所以字段只看本类与超类链；接口上确实有同名同描述符的字段时，把这件事写进拒绝理由——
     * 让下一个人一眼看出「字段在实现类上，是 {@code @Mixin} 的目标指错了类」，而不是去翻我们的索引。
     */
    private Lookup fieldDeclaringClass(String internalName, String member) {
        Set<String> unreadable = new TreeSet<>();
        java.util.List<String> interfaceDeclarers = new java.util.ArrayList<>();
        String current = internalName;
        while (current != null) {
            ClassInfo info = classes.get(current);
            if (info == null) {
                unreadable.add(current);
                break;
            }
            if (info.methods().contains(member)) {
                return new Lookup.Found(current, member);
            }
            for (String implemented : info.interfaces()) {
                if (declaresMemberAt(implemented, member)) {
                    interfaceDeclarers.add(implemented);
                }
            }
            current = info.superName();
        }
        if (!unreadable.isEmpty()) {
            return new Lookup.Missing("字段声明者要沿 " + internalName + " 的超类链核对，但链条上这些类不在本次输入里："
                    + unreadable + "；缺链条目就无法证明声明者，不猜");
        }
        if (!interfaceDeclarers.isEmpty()) {
            return new Lookup.Missing("字段 " + member + " 在 " + internalName
                    + " 的超类链上没有声明，只在接口 " + interfaceDeclarers
                    + " 上出现过：接口不承载实例字段，影子字段无处可挂；若该字段声明在实现类上，"
                    + "@Mixin 的目标应指向那个实现类");
        }
        return new Lookup.Missing("类 " + internalName + " 及其超类链都没有声明字段 " + member);
    }

    /**
     * 按覆写关系找实现：目标类自己没有同名声明的成员时，看它有没有<b>恰好一个</b>同描述符的方法，
     * 而这个描述符在某个父类型上确实以选择器写的名字声明过。
     *
     * <p>三条判据缺一不可：①目标类自己恰好一个同描述符方法；②该描述符在父类型上以那个名字存在
     * （否则只是同签名巧合，不是覆写）；③多于一个候选不挑，交回调用方拒绝。
     */
    Lookup overridingDeclarer(String internalName, String member) {
        return overridingDeclarer(internalName, member, false);
    }

    /**
     * 同上，但父类型声明这一条由调用方保证。
     *
     * <p>归位时如果已经沿父类型找到了「以这个名字 + 描述符声明」的那一份（判据②的字节证据在手），
     * 就不必再走一遍链去找它——那一步还会因为链上夹着不在类表里的库类而失败，
     * 把已经证明过的事实重新判成「证明不了」。
     *
     * @param supertypeDeclarationProven 调用方是否已经证明了②
     */
    Lookup overridingDeclarer(String internalName, String member, boolean supertypeDeclarationProven) {
        if (!member.contains("(")) {
            return new Lookup.Missing("字段 " + member + " 不走覆写关系：字段没有覆写语义");
        }
        String name = member.substring(0, member.indexOf('('));
        String descriptor = member.substring(member.indexOf('('));
        ClassInfo target = classes.get(internalName);
        if (target == null) {
            return new Lookup.Missing("目标类 " + internalName + " 的字节码不在本次输入里，无法核对覆写关系");
        }
        // 接口方法在实现类上的覆写，按 JVM 规范必然是「公共实例方法」：接口方法隐含 public，
        // 而静态方法不能实现接口方法，bridge/synthetic 是由编译器生成的转发体、不是实现本身。
        // 同一个描述符上常有「公共实现 + 私有合成助手」（脱糖的 lambda 体就长这样，例如
        // class_7764$class_7765 上的 a(II)V 与 b(II)V），只看描述符会把两者配成「多候选」，
        // 于是唯一覆写判不出来。这里按 access 收窄，判据是规范而不是「这样能过」。
        java.util.List<String> candidates = new java.util.ArrayList<>();
        for (String declared : target.methods()) {
            if (!declared.endsWith(descriptor) || declared.indexOf('(') != declared.length() - descriptor.length()) {
                continue;
            }
            int access = target.methodAccess().getOrDefault(declared, 0);
            boolean implementsInterfaceMethod = (access & Opcodes.ACC_PUBLIC) != 0
                    && (access & (Opcodes.ACC_STATIC | Opcodes.ACC_BRIDGE | Opcodes.ACC_SYNTHETIC)) == 0;
            if (implementsInterfaceMethod) {
                candidates.add(declared);
            }
        }
        if (candidates.isEmpty()) {
            return new Lookup.Missing("目标类 " + internalName + " 没有描述符为 " + descriptor
                    + " 的公共实例方法（只有私有/静态/合成的同描述符方法时，它不是接口方法的实现）");
        }
        if (candidates.size() > 1) {
            java.util.List<String> sorted = new java.util.ArrayList<>(candidates);
            sorted.sort(String::compareTo);
            return new Lookup.Ambiguous(java.util.List.copyOf(sorted));
        }
        if (supertypeDeclarationProven) {
            return new Lookup.Override(internalName, candidates.get(0), name);
        }
        SupertypeCheck check = declaredBySupertype(target, name + descriptor);
        if (!check.unreadable().isEmpty()) {
            return new Lookup.Missing("覆写关系要沿 " + internalName + " 的父类型链核对，但链上这些类不在本次输入里："
                    + check.unreadable() + "；缺链条目无法证明覆写关系，不猜");
        }
        if (!check.declared()) {
            return new Lookup.Missing("描述符 " + descriptor + " 在 " + internalName
                    + " 的父类型上没有以 " + name + " 声明过，不属于覆写关系");
        }
        return new Lookup.Override(internalName, candidates.get(0), name);
    }

    /** 这个类自己声明了这个成员吗（{@code name+descriptor} 或 {@code name:descriptor}）。 */
    boolean declares(String internalName, String member) {
        ClassInfo info = classes.get(internalName);
        return info != null && info.methods().contains(member);
    }

    /** 这个类在本次输入里是不是接口。 */
    boolean isInterface(String internalName) {
        ClassInfo info = classes.get(internalName);
        return info != null && info.isInterface();
    }

    /**
     * 这个类自己声明的这个方法是不是 abstract（没有方法体）。
     *
     * <p>接口上 {@code abstract} 的方法只有声明、没有字节码：往它上面注入、用它承载 {@code @Overwrite} 都没有落点。
     * 静态接口方法与 {@code default} 方法有方法体，与类的普通方法一样可以承载改写——所以判据是
     * 「这一份声明有没有方法体」，不是「宿主是不是接口」。
     */
    boolean isAbstractMethod(String internalName, String member) {
        ClassInfo info = classes.get(internalName);
        if (info == null || !info.methods().contains(member)) {
            throw new IllegalStateException("类表里没有 " + internalName + "#" + member
                    + " 这一份声明：判它有没有方法体的前提是它刚刚被同一份类表找出来");
        }
        return (info.methodAccess().getOrDefault(member, 0) & Opcodes.ACC_ABSTRACT) != 0;
    }

    /**
     * 父类型链（含接口）里有没有以这个名字 + 描述符声明的成员。
     *
     * <p>链上缺类时不能当「没有声明」：那会把「我们没看清」变成「不是覆写关系」，进而把一条本来
     * 能落的注入判死。缺了就如实报出来，由调用方带码拒绝。
     */
    private SupertypeCheck declaredBySupertype(ClassInfo start, String member) {
        Deque<String> queue = new ArrayDeque<>();
        if (start.superName() != null) {
            queue.add(start.superName());
        }
        queue.addAll(start.interfaces());
        Set<String> seen = new TreeSet<>();
        Set<String> unreadable = new TreeSet<>();
        while (!queue.isEmpty()) {
            String current = queue.poll();
            if (!seen.add(current)) {
                continue;
            }
            ClassInfo info = classes.get(current);
            if (info == null) {
                unreadable.add(current);
                continue;
            }
            if (info.methods().contains(member)) {
                return new SupertypeCheck(true, unreadable);
            }
            if (info.superName() != null) {
                queue.add(info.superName());
            }
            queue.addAll(info.interfaces());
        }
        return new SupertypeCheck(false, unreadable);
    }

    /** 父类型链核对的结果：声明与否，以及链上读不到的类。 */
    private record SupertypeCheck(boolean declared, Set<String> unreadable) {}

    /** 这个类自己（不看父类）声明了这个成员吗。 */
    private boolean declaresMemberAt(String internalName, String member) {
        ClassInfo info = classes.get(internalName);
        return info != null && info.methods().contains(member);
    }

    /**
     * 一个类可见的全部成员：本类声明 + 父类链 + 接口，按 JVM 成员解析口径合并。
     *
     * <p>计划解析阶段要核对"宿主有没有这个成员"，继承来的成员同样算有；声明者的判定留给
     * {@link #declaringClass}，两件事不混在一起。
     */
    Set<String> visibleMembers(String internalName) {
        Set<String> visible = new TreeSet<>();
        Deque<String> queue = new ArrayDeque<>();
        Set<String> seen = new TreeSet<>();
        queue.add(internalName);
        while (!queue.isEmpty()) {
            String current = queue.poll();
            if (!seen.add(current)) {
                continue;
            }
            if (!classes.containsKey(current)) {
                continue;
            }
            ClassInfo info = classes.get(current);
            visible.addAll(info.methods());
            if (info.superName() != null) {
                queue.add(info.superName());
            }
            queue.addAll(info.interfaces());
        }
        return visible;
    }
}
