package dev.unimute.inject.injectAt;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

/**
 * 栈帧重算用的类型层级：先查宿主类表，再退回 classpath，两边都没有就抛 {@link Unresolved}。
 *
 * <p>为什么必须有表：渲染组与 MC 自己的父类链（{@code class_124 → class_3542 …}）不在我们的
 * classpath 上，只靠 {@code Class.forName} 必然解析不到，而结果是"我们算不出帧"——
 * 那不是模组的问题，是我们没把宿主表带进来。
 *
 * <p>{@code @Inject} 插入 {@code CallbackInfo}、{@code @Overwrite} 整块换方法体，都会让原栈帧表失效，
 * 所以两者共用这一份层级与 writer：口径一处，拒绝码自然也只有一种。
 */
public final class FrameHierarchy {

    private final Map<String, byte[]> table;

    public FrameHierarchy(Map<String, byte[]> table) {
        this.table = Map.copyOf(table);
    }

    /** 需要重算帧与 maxs 的 writer：公共父类按本层级推断。 */
    public ClassWriter writer() {
        return new Writer(this);
    }

    public String commonSuperClass(String first, String second) {
        if (first.equals(second)) {
            return first;
        }
        if (first.startsWith("[") || second.startsWith("[")) {
            return "java/lang/Object";
        }
        if ("java/lang/Object".equals(first) || "java/lang/Object".equals(second)) {
            return "java/lang/Object";
        }
        Set<String> leftChain = chain(first);
        if (leftChain.contains(second)) {
            return second;
        }
        for (String candidate : chain(second)) {
            if (leftChain.contains(candidate)) {
                return candidate;
            }
        }
        throw new Unresolved(first, second, "两条父链只有 java/lang/Object 相交");
    }

    /** 自身 + 父类链 + 所有接口（广度优先，去重）。链上任何一环解析不到就抛。 */
    private Set<String> chain(String internalName) {
        Set<String> seen = new LinkedHashSet<>();
        Deque<String> queue = new ArrayDeque<>();
        queue.add(internalName);
        while (!queue.isEmpty()) {
            String current = queue.removeFirst();
            if (!seen.add(current)) {
                continue;
            }
            if ("java/lang/Object".equals(current)) {
                continue;
            }
            Clazz clazz = resolve(current).orElseThrow(() -> new Unresolved(internalName, current,
                    "父链上的类型 " + current + " 在宿主类表与 classpath 里都没有"));
            if (clazz.superName() != null) {
                queue.add(clazz.superName());
            }
            queue.addAll(clazz.interfaces());
        }
        return seen;
    }

    private Optional<Clazz> resolve(String internalName) {
        return Optional.ofNullable(table.get(internalName))
                .or(() -> readFromClasspath(internalName))
                .map(FrameHierarchy::parse);
    }

    private static Optional<byte[]> readFromClasspath(String internalName) {
        try (java.io.InputStream stream = Thread.currentThread().getContextClassLoader()
                .getResourceAsStream(internalName + ".class")) {
            return Optional.ofNullable(stream).map(FrameHierarchy::readAll);
        } catch (java.io.IOException unreadable) {
            throw new Unresolved(internalName, internalName, "classpath 上的这段字节读不了: " + unreadable);
        }
    }

    private static byte[] readAll(java.io.InputStream stream) {
        try {
            return stream.readAllBytes();
        } catch (java.io.IOException unreadable) {
            throw new Unresolved("<classpath>", "<classpath>", "读 classpath 字节失败: " + unreadable);
        }
    }

    private static Clazz parse(byte[] bytes) {
        Clazz[] clazz = {null};
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public void visit(int version, int access, String name, String signature, String superName,
                    String[] interfaces) {
                clazz[0] = new Clazz(superName, interfaces == null ? List.of() : List.of(interfaces));
            }
        }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return clazz[0];
    }

    private record Clazz(String superName, List<String> interfaces) {}

    /** 层级解析不到：带两个类名与断在哪一步，由调用方转成带码拒绝。 */
    public static final class Unresolved extends RuntimeException {

        Unresolved(String left, String right, String reason) {
            super("栈帧重算解析不到类型层级：" + left + " / " + right + " —— " + reason);
        }
    }

    private static final class Writer extends ClassWriter {

        private final FrameHierarchy hierarchy;

        private Writer(FrameHierarchy hierarchy) {
            super(ClassWriter.COMPUTE_FRAMES);
            this.hierarchy = hierarchy;
        }

        @Override
        protected String getCommonSuperClass(String first, String second) {
            return hierarchy.commonSuperClass(first, second);
        }
    }
}
