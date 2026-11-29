package dev.unimute.inject.injectAt;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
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
 *
 * <p><b>平台类型是叶子。</b>父链走到 {@code java/}、{@code javax/}、{@code jdk/}、{@code sun/}、
 * {@code com/sun/} 就停：那里按规范就是继承链的终点，帧计算不需要平台类的父链。继续往里读会
 * 读到运行 JDK 自己的 {@code class} 字节——那是当前 JVM 的 class file 版本（本机 Java 25 = major 69），
 * 与我们的 ASM 版本无关，一旦 ASM 不认识就抛 {@code IllegalArgumentException}，把「我们边界判错」
 * 伪装成「模组字节读不了」。所以这里的判断不是「读不到就算了」，而是「规范上到此为止」。
 */
public final class FrameHierarchy {

    private static final List<String> PLATFORM_PREFIXES =
            List.of("java/", "javax/", "jdk/", "sun/", "com/sun/");

    private final Map<String, byte[]> table;

    public FrameHierarchy(Map<String, byte[]> table) {
        this.table = Map.copyOf(table);
    }

    /** 需要重算帧与 maxs 的 writer：公共父类按本层级推断。 */
    public ClassWriter writer() {
        return new Writer(this);
    }

    /**
     * 重算帧过程中「算不出来」的那一次失败，以值的形式交出去。
     *
     * <p>为什么不是一个异常：{@code ClassWriter} 在 accept 的回调里问公共父类，那时没有返回值可用；
     * 让 {@link Writer} 把失败记在这里、仍然返回 {@code java/lang/Object} 把这一遍走完，调用方**丢掉
     * 这一份字节码**并带码拒绝。这样「算不出层级」是返回值而不是控制流，也不需要任何 catch。
     * 关键是不许把返回的 {@code Object} 当成结论交出去——那等于替我们编了一个父类。
     */
    public Optional<String> frameFailure() {
        return Optional.ofNullable(frameFailure);
    }

    private String frameFailure;

    /**
     * {@code sub} 能不能直接当成 {@code superType} 用——上游 {@code Injector.canCoerce} 的对象分支就是这个判断
     * （{@code to.hasSuperClass(from, Traversal.ALL, true)}，见 {@code Injector.java:738}）。
     *
     * <p>父链与接口链都读不出来时返回 {@link Assignability#UNKNOWN}，不抛也不并进 {@code NO}：
     * 「读不出层级」既不构成「可以当超类型用」，也不构成「模组签名写错」。
     */
    public Assignability assignability(String sub, String superType) {
        if (sub.equals(superType) || "java/lang/Object".equals(superType)) {
            return Assignability.YES;
        }
        if (sub.startsWith("[")) {
            return "java/lang/Cloneable".equals(superType) || "java/io/Serializable".equals(superType)
                    ? Assignability.YES
                    : Assignability.NO;
        }
        // 「读不出」是返回值，不是异常，也不是一条 if 守卫：两条链都用 Optional 组合成值，
        // 任一侧读不到就整体落到 UNKNOWN。用 catch 或 isEmpty 守卫接它，都是拿「缺席」当控制流。
        return superChain(sub)
                .flatMap(supers -> interfaceClosure(sub).map(names ->
                        supers.contains(superType) || names.contains(superType)
                                ? Assignability.YES
                                : Assignability.NO))
                .orElse(Assignability.UNKNOWN);
    }

    /**
     * 「能不能当超类型用」的三态。
     *
     * <p><b>读不出层级不许并进 NO。</b>并进去之后上层只能报「处理器签名写错了」，而那件事是模组的；
     * 真相是我们的索引没覆盖这条父链——把我们的缺口记成模组的错，正是「假缺口比真缺口更贵」的那种。
     * 三态逼调用方为「我们不知道」单独选一条出口（本项目里是带 {@code FRAME_HIERARCHY_UNRESOLVED}
     * 拒绝并写明索引范围），而不是让它悄悄落进模组缺陷那一桶。
     */
    public enum Assignability {
        YES,
        NO,
        /** 父链/接口链在我们能读到的范围内解析不到，判不了。 */
        UNKNOWN
    }

    /**
     * 两类的公共父类型：<b>先父类链，后接口</b>，与 {@code ClassWriter#getCommonSuperClass} 的顺序一致。
     *
     * <p>父类链求得的公共类（最差是 {@code java/lang/Object}）已经足够校验；接口只在父类链上没有交汇时兜底
     * （例如两侧的父类都在宿主表之外）。顺序反过来的后果是拿一个更粗的类型去顶替父类链上真实的公共祖先，
     * 帧里就会出现「本该是 {@code class_124} 的槽写成 {@code Object}」——校验通过但类型信息丢失，
     * 下游读帧的优化器与反射会看到错的东西。
     */
    public String commonSuperClass(String first, String second) {
        return commonSuperClassIfResolved(first, second)
                .orElseThrow(() -> new Unresolved(first, second, "父类链与接口链都没有公共类型"));
    }

    /**
     * 与 {@link #commonSuperClass} 同一份判据，算不出来时返回空而不是抛。
     *
     * <p>同一个事实两个出口：抛的那一个给「必须算出帧」的调用方，返回空的那一个给「算不出就拒绝」
     * 的调用方。两层判据不许各写一份。
     */
    public Optional<String> commonSuperClassIfResolved(String first, String second) {
        if (first.equals(second)) {
            return Optional.of(first);
        }
        if (first.startsWith("[") || second.startsWith("[")) {
            return Optional.of("java/lang/Object");
        }
        if ("java/lang/Object".equals(first) || "java/lang/Object".equals(second)) {
            return Optional.of("java/lang/Object");
        }
        Optional<List<String>> left = superChain(first);
        Optional<List<String>> right = superChain(second);
        Optional<Set<String>> leftInterfaces = interfaceClosure(first);
        Optional<Set<String>> rightInterfaces = interfaceClosure(second);
        // 四份证据缺一就答不了——写成 Optional 链，而不是「守卫 + 直接返回默认值」。
        // 后者在静态检查里是禁形（SC006）：读的人无法区分「这里算得出来」与「这里悄悄放弃了」。
        return left.flatMap(firstChain -> right.flatMap(secondChain -> leftInterfaces.flatMap(
                firstInterfaces -> rightInterfaces.flatMap(
                        secondInterfaces -> commonSuperClassOf(firstChain, secondChain, firstInterfaces,
                                secondInterfaces)))));
    }

    /** 四份证据齐了之后的公共父类型；都没有就是答不了（走值通道，由调用方带码拒绝）。 */
    private static Optional<String> commonSuperClassOf(
            List<String> left,
            List<String> right,
            Set<String> leftInterfaces,
            Set<String> rightInterfaces) {
        Set<String> rightSupers = new TreeSet<>(right);
        for (String candidate : left) {
            if (rightSupers.contains(candidate)) {
                return Optional.of(candidate);
            }
        }
        for (String candidate : leftInterfaces) {
            if (rightInterfaces.contains(candidate)) {
                return Optional.of(candidate);
            }
        }
        return Optional.empty();
    }

    /**
     * 自身 + 父类链（不含接口），从自身往上；遇到平台类型就停，它按规范是叶子。
     *
     * <p>停在平台类型上时补一个 {@code java/lang/Object}：平台类型的父链我们不读，但它们的祖先链按规范
     * 一定通向 {@code Object}，而 {@code Object} 正是两条链交汇时可以交出的答案。少了这一步，
     * 两个各自继承平台类型的类会被判成「没有公共类型」——那不是严谨，是把「我们不读平台字节」
     * 错当成了「平台类型没有祖先」。
     */
    private Optional<List<String>> superChain(String internalName) {
        List<String> chain = new ArrayList<>();
        Optional<String> cursor = Optional.of(internalName);
        while (cursor.isPresent()) {
            String current = cursor.get();
            chain.add(current);
            if ("java/lang/Object".equals(current)) {
                return Optional.of(chain);
            }
            if (isPlatformType(current) && !table.containsKey(current)) {
                chain.add("java/lang/Object");
                return Optional.of(chain);
            }
            // 下一步：解析不到父类时游标变空、循环结束，走到末尾的 Optional.empty()——
            // 「链在中途断了」与「链正常走到 Object」由出口不同来分，不靠中途的守卫返回。
            cursor = resolve(current).map(Clazz::superName);
        }
        return Optional.empty();
    }

    /** 整条父类链上出现过的接口及其父接口（广度优先，去重）；平台接口是叶子，只记名不读字节。 */
    private Optional<Set<String>> interfaceClosure(String internalName) {
        return superChain(internalName).map(this::interfaceClosureOf);
    }

    private Set<String> interfaceClosureOf(List<String> chain) {
        Set<String> seen = new LinkedHashSet<>();
        Deque<String> queue = new ArrayDeque<>();
        for (String member : chain) {
            queue.addAll(interfacesOf(member));
        }
        while (!queue.isEmpty()) {
            String current = queue.removeFirst();
            if (!seen.add(current)) {
                continue;
            }
            queue.addAll(interfacesOf(current));
            String parent = superNameOf(current);
            while (parent != null && !"java/lang/Object".equals(parent) && seen.add(parent)) {
                queue.addAll(interfacesOf(parent));
                parent = superNameOf(parent);
            }
        }
        return seen;
    }

    private List<String> interfacesOf(String internalName) {
        if (isPlatformType(internalName) && !table.containsKey(internalName)) {
            return List.of();
        }
        return resolve(internalName).map(Clazz::interfaces).orElse(List.of());
    }

    private String superNameOf(String internalName) {
        if (isPlatformType(internalName) && !table.containsKey(internalName)) {
            return null;
        }
        return resolve(internalName).map(Clazz::superName).orElse(null);
    }

    /** 平台类型：继承链在规范上就终止于此，本机 classpath 上的同名字节是当前 JDK 的，不是模组要的。 */
    private static boolean isPlatformType(String internalName) {
        for (String prefix : PLATFORM_PREFIXES) {
            if (internalName.startsWith(prefix)) {
                return true;
            }
        }
        return false;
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
            Optional<String> resolved = hierarchy.commonSuperClassIfResolved(first, second);
            if (resolved.isEmpty()) {
                if (hierarchy.frameFailure == null) {
                    hierarchy.frameFailure = "重算栈帧要 " + first + " 与 " + second + " 的公共父类，"
                            + "而这条层级在我们能读到的范围内解析不到";
                }
                // 这一份字节码会被调用方丢掉；返回 Object 只是让这一遍能走完，不是结论。
                return "java/lang/Object";
            }
            return resolved.get();
        }
    }
}
