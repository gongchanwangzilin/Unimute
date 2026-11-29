package dev.unimute.inject;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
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
 * <p>查找顺序按 JVM 的成员解析直觉：本类 → 父类链（最近的先）→ 接口（宽度优先，接口名升序）。
 * 找到多处声明不叫"随便挑一个"：{@link Lookup#ambiguous} 带出全部候选，由调用方拒绝。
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
    }

    /** 一条类的结构事实。 */
    private record ClassInfo(String internalName, String superName, java.util.List<String> interfaces,
            Set<String> methods) {}

    private final Map<String, ClassInfo> classes;

    private HostMembers(Map<String, ClassInfo> classes) {
        this.classes = Map.copyOf(classes);
    }

    static HostMembers of(Map<String, byte[]> hostClasses) {
        Map<String, ClassInfo> read = new LinkedHashMap<>();
        for (Map.Entry<String, byte[]> entry : hostClasses.entrySet()) {
            Set<String> methods = new TreeSet<>();
            String[] names = new String[2];
            java.util.List<String> interfaces = new java.util.ArrayList<>();
            new ClassReader(entry.getValue()).accept(new ClassVisitor(Opcodes.ASM9) {
                @Override
                public void visit(int version, int access, String name, String signature, String superName,
                        String[] implemented) {
                    names[0] = name;
                    names[1] = superName;
                    if (implemented != null) {
                        interfaces.addAll(java.util.List.of(implemented));
                    }
                }

                @Override
                public MethodVisitor visitMethod(
                        int access, String name, String descriptor, String signature, String[] exceptions) {
                    methods.add(name + descriptor);
                    return null;
                }
            }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            interfaces.sort(String::compareTo);
            read.put(names[0], new ClassInfo(names[0], names[1], java.util.List.copyOf(interfaces), methods));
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
        Deque<String> queue = new ArrayDeque<>();
        Set<String> seen = new TreeSet<>();
        java.util.List<String> found = new java.util.ArrayList<>();
        Set<String> unreadable = new TreeSet<>();
        queue.add(internalName);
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
                found.add(current);
            }
            if (info.superName() != null) {
                queue.add(info.superName());
            }
            queue.addAll(info.interfaces());
        }
        if (found.size() == 1) {
            return new Lookup.Found(found.get(0), member);
        }
        if (found.size() > 1) {
            return new Lookup.Ambiguous(java.util.List.copyOf(found));
        }
        if (!unreadable.isEmpty()) {
            return new Lookup.Missing("继承链上这些类的字节码不在本次输入里：" + unreadable
                    + "；缺链条目就无法证明声明者，不能改成按名字猜");
        }
        return new Lookup.Missing("类 " + internalName + " 及其可见父类型都没有声明 " + member);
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
            ClassInfo info = classes.get(current);
            if (info == null) {
                continue;
            }
            visible.addAll(info.methods());
            if (info.superName() != null) {
                queue.add(info.superName());
            }
            queue.addAll(info.interfaces());
        }
        return visible;
    }

    /** 某个类自己声明的全部成员（{@code name+descriptor}），供字段形态按名字唯一匹配。 */
    Optional<Set<String>> declaredMembers(String internalName) {
        ClassInfo info = classes.get(internalName);
        return info == null ? Optional.empty() : Optional.of(info.methods());
    }
}
