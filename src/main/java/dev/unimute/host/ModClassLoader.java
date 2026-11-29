package dev.unimute.host;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/**
 * 每个模组一份的独立类加载器：制品里的类只在这里定义，因此两个模组可以各自带一份同名类而互不覆盖。
 *
 * <p>可见性顺序是父优先（{@link URLClassLoader} 的默认语义），理由是宿主与模组必须看到<b>同一份</b>
 * 宿主 API 类——如果让模组自带副本优先，「模组实现的接口」与「我们用来反射调用的接口」会是两个不同的
 * {@code Class} 对象，反射会以 {@code IllegalArgumentException} 收场。代价是模组自带的库副本会被宿主
 * 已加载的版本遮蔽；这是 v1 的声明边界，不是静默行为：{@link #open} 的调用方在文档里写明。
 *
 * <p>失败一律折算成 {@link HostFailure}，不把 {@code ClassNotFoundException} / {@code NoClassDefFoundError}
 * 抛给调用点：
 * <ul>
 *   <li>类既不在制品里、也不在父加载器可见范围内 → {@link HostFailure#MOD_CLASS_UNRESOLVED}（CLS-004：
 *       证据不足以判定是模组缺依赖还是宿主缺 API，默认拒绝并归加载器缺陷）；</li>
 *   <li>类在制品里但 JVM 拒绝装载/链接 → {@link HostFailure#MOD_CLASS_LINK_FAILED}（缺陷在制品内部）。</li>
 * </ul>
 *
 * <p>本类只做装载，不触发静态初始化：{@link #load} 用 {@code initialize=false}，
 * 静态初始化器的失败留给入口点调用方按 {@link HostFailure#MOD_CLASS_INIT_FAILED} 定责——
 * 「装载失败」和「模组自己的 {@code <clinit>} 抛异常」是两种事实，不能混成一个码。
 */
public final class ModClassLoader extends URLClassLoader implements ClassDefiner {

    private static final String COMPONENT = "class-loading";
    private static final String CLAUSE = "CLS-004";

    private final String modId;
    private final Path jar;

    private ModClassLoader(String modId, Path jar, ClassLoader parent) throws IOException {
        super("mod:" + modId, new URL[] {jar.toUri().toURL()}, parent);
        this.modId = modId;
        this.jar = jar;
    }

    /**
     * 打开一个模组的独立加载器。
     *
     * @param parent 宿主 API 的可见来源；模组类一旦引用它，解析结果必须与宿主自己用的是同一个 Class 对象
     */
    public static ModClassLoader open(String modId, Path jar, ClassLoader parent) throws IOException {
        Objects.requireNonNull(modId, "modId");
        Objects.requireNonNull(jar, "jar");
        Objects.requireNonNull(parent, "parent");
        if (!jar.toFile().isFile()) {
            throw new IOException("模组制品不存在或不是普通文件: " + jar.getFileName());
        }
        return new ModClassLoader(modId, jar, parent);
    }

    public String modId() {
        return modId;
    }

    /** 该模组被装载的制品（只用于诊断，不进入任何可比输出）。 */
    public Path jar() {
        return jar;
    }

    /** 该模组能提供的全部类（内部名，斜杠）；首次调用时枚举一次并缓存，之后只读。 */
    private java.util.Set<String> classNames;

    /**
     * 这个加载器能服务的**全部**类（内部名，如 {@code net/minecraft/client/Minecraft}）。
     *
     * <p>为什么要有整集而不是只给「按名字能查到的」：索引与注入视野要回答「这批制品里到底有哪些类」，
     * 靠逐个猜名字去问，漏掉的类会被读成「不存在」，而那正是把正常模组判成缺陷的那条路。
     *
     * <p>枚举发生在打开的那个制品上（就是它真正服务的那个 jar），第一次调用时读一次并缓存——
     * 不在这里另拼第二张与制品无关的表。
     */
    public synchronized java.util.Set<String> loadedClassNames() {
        if (classNames == null) {
            java.util.TreeSet<String> names = new java.util.TreeSet<>();
            try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(jar.toFile())) {
                java.util.Enumeration<? extends java.util.zip.ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    String name = entries.nextElement().getName();
                    if (name.endsWith(".class") && !name.endsWith("module-info.class")) {
                        names.add(name.substring(0, name.length() - ".class".length()));
                    }
                }
            } catch (java.io.IOException unreadable) {
                throw new IllegalStateException(
                        "模组制品在打开之后读不开，无法给出它服务的类集合: " + modId + " " + jar.getFileName(),
                        unreadable);
            }
            classNames = java.util.Collections.unmodifiableSortedSet(names);
        }
        return classNames;
    }

    /**
     * 这个加载器服务的某个类的字节码。
     *
     * <p>约定：**查不到返回 {@code null}**（与 {@code ClassLoader#getResourceAsStream} 一族同一风格），
     * 不抛——调用方要先能问「有没有」，把「没有」写成异常会逼着每个调用点去 catch。
     * 想区分「制品里没有」与「我们的视野不全」，读 {@link #loadedClassNames()} 的整集判断。
     */
    public byte[] classBytesOf(String internalName) {
        java.util.Objects.requireNonNull(internalName, "internalName");
        if (!loadedClassNames().contains(internalName)) {
            return null;
        }
        try (java.io.InputStream in = getResourceAsStream(internalName + ".class")) {
            // 整集里有的名字，加载器却给不出流：两份视图对不上（制品在两次读取之间变了，或整集口径写错）。
            // 这不是「查不到」，而是我们自己的矛盾，必须响亮，不许返回 null 混进「没有这个类」。
            Objects.requireNonNull(in, () -> "整集里有 " + internalName + " 但加载器取不到它的字节：两份视图不一致");
            return in.readAllBytes();
        } catch (java.io.IOException unreadable) {
            throw new IllegalStateException(
                    "类字节读不出来: " + modId + " " + internalName, unreadable);
        }
    }

    /** 制品内部是否有这个类的字节码条目；回答「类该在制品里却没在」与「宿主没有这个类」的区别。 */
    public boolean contains(String binaryName) {
        return findResource(binaryName.replace('.', '/') + ".class") != null;
    }

    /**
     * 按二进制名装载（不初始化）。
     *
     * @throws HostFailureException 装载失败，携带 {@link HostFailure#MOD_CLASS_UNRESOLVED} 或
     *                              {@link HostFailure#MOD_CLASS_LINK_FAILED}
     */
    public Class<?> load(String binaryName) {
        Objects.requireNonNull(binaryName, "binaryName");
        try {
            return Class.forName(binaryName, false, this);
        } catch (ClassNotFoundException missing) {
            throw new HostFailureException(HostFailure.refuseLoaderGap(
                    COMPONENT,
                    HostFailure.MOD_CLASS_UNRESOLVED,
                    CLAUSE,
                    modId,
                    "模组 " + modId + " 引用的类 " + binaryName + " 既不在制品内，也不在父加载器可见范围内："
                            + "宿主当前没有提供这个类（能力缺口），拒绝继续执行而不是让 JVM 抛裸的 "
                            + "NoClassDefFoundError"));
        } catch (LinkageError broken) {
            throw new HostFailureException(classifyLinkage(
                    modId,
                    jar,
                    getParent(),
                    broken,
                    "模组 " + modId + " 的类 " + binaryName + " 在装载/链接阶段被 JVM 拒绝",
                    java.util.List.of(binaryName.replace('.', '/') + ".class")));
        }
    }

    /**
     * 把一次链接失败定责：缺的是宿主没提供的类型 → 加载器缺口，缺的是制品自己的问题 → 模组缺陷。
     *
     * <p>JVM 抛 {@code NoClassDefFoundError} 时消息就是内部名（斜杠分隔），这是唯一能区分
     * 「宿主 API 没到位」与「制品字节码坏了」的硬证据。不做名字猜测：点不出名字的链接错误一律
     * 按模组缺陷报，因为那才是「模组自己的字节码不自洽」的形态。
     *
     * @param jar       该模组的制品；为 {@code null} 表示这一层看不到制品（例如生成的类），此时不判缺口
     * @param parent    宿主可见范围；为 {@code null} 时只查制品
     * @param locations 失败定位（制品条目），进拒绝证据
     */
    public static HostFailure classifyLinkage(
            String modId, Path jar, ClassLoader parent, LinkageError broken, String what, List<String> locations) {
        Objects.requireNonNull(modId, "modId");
        Objects.requireNonNull(broken, "broken");
        Objects.requireNonNull(what, "what");
        String absent = absentType(broken);
        if (!absent.isBlank() && !inArtifact(jar, absent) && !visibleTo(parent, absent)) {
            return HostFailure.refuseLoaderGap(
                    COMPONENT,
                    HostFailure.MOD_CLASS_UNRESOLVED,
                    CLAUSE,
                    modId,
                    what + "：缺少类型 " + absent
                            + "，它既不在制品内，也不在宿主可见范围内（宿主没有提供这个 API）");
        }
        return HostFailure.refuseModDefect(
                modId,
                HostFailure.MOD_CLASS_LINK_FAILED,
                "CLS-022",
                what + ": " + broken.getClass().getName() + ": " + broken.getMessage(),
                List.copyOf(locations));
    }

    /**
     * 链接错误里被点到名的类型（二进制名）；点不出名字时返回空串，不硬凑一个名字。
     */
    private static String absentType(LinkageError broken) {
        Throwable current = broken;
        while (current != null) {
            if (current instanceof NoClassDefFoundError notFound) {
                String name = notFound.getMessage();
                if (name != null && !name.isBlank()) {
                    return name.replace('/', '.');
                }
            }
            current = current.getCause();
        }
        return "";
    }

    /** 制品里是否有这个类的字节码条目；制品为 {@code null} 时回答「没有」。 */
    @dev.unimute.check.ExplicitAbstain(clause = "CLS-004", reason = "jar 为 null 表示这一层看不到制品（例如我们生成的类），不是「制品里没有这个类」以外的断言：\n     * 缺失在 classifyLinkage 里已经按「既不在制品也不可见」定责，信息不丢")
    private static boolean inArtifact(Path jar, String binaryName) {
        if (jar == null || !jar.toFile().isFile()) {
            return false;
        }
        try (java.util.zip.ZipFile archive = new java.util.zip.ZipFile(jar.toFile())) {
            return archive.getEntry(binaryName.replace('.', '/') + ".class") != null;
        } catch (IOException unreadable) {
            // 读不出制品字节是环境故障，不许在这里降级成「没有这个类」：那会把坏 jar 变成静默缺口。
            throw new java.io.UncheckedIOException(
                    "制品 " + jar.getFileName() + " 无法读取，无法判定 " + binaryName + " 是否在其内部", unreadable);
        }
    }

    /**
     * 父加载器能否看见这个类：只查资源，不触发装载，因此探测本身不会变成一次失败。
     *
     * <p>宿主加载器要单独问一次：原版 jar 的条目是混淆名，{@code getResource(intermediary)} 恒为空，
     * 直接查资源会把「真存在的游戏类」判成缺口。
     */
    private static boolean visibleTo(ClassLoader parent, String binaryName) {
        if (parent instanceof HostClassLoader host) {
            return host.supplies(binaryName);
        }
        return parent != null && parent.getResource(binaryName.replace('.', '/') + ".class") != null;
    }

    /**
     * 在宿主执行期内定义一个由我们生成的类（例如宿主补齐的 API 垫片）。
     *
     * <p>与 {@link #load} 同一个 loader，因此生成类与制品里的类共享包级可见性；
     * 同一个名字只允许定义一次，重复定义是执行器自己的缺陷而不是模组缺陷。
     */
    public Class<?> define(String binaryName, byte[] bytecode) {
        Objects.requireNonNull(binaryName, "binaryName");
        Objects.requireNonNull(bytecode, "bytecode");
        synchronized (getClassLoadingLock(binaryName)) {
            Class<?> already = findLoadedClass(binaryName);
            if (already != null) {
                return already;
            }
            try {
                return defineClass(binaryName, bytecode, 0, bytecode.length);
            } catch (LinkageError broken) {
                throw new HostFailureException(HostFailure.refuseModDefect(
                        modId,
                        HostFailure.MOD_CLASS_LINK_FAILED,
                        "CLS-022",
                        "生成的类 " + binaryName + " 无法定义: "
                                + broken.getClass().getName() + ": " + broken.getMessage(),
                        java.util.List.of(binaryName.replace('.', '/') + ".class")));
            }
        }
    }

    @Override
    public void close() throws IOException {
        super.close();
    }

    /** 执行层的受检失败：把 {@link HostFailure} 带过调用栈，不携带任何模组可控的字符串以外的状态。 */
    @SuppressWarnings("serial")
    public static final class HostFailureException extends RuntimeException {

        private final transient HostFailure failure;

        HostFailureException(HostFailure failure) {
            super(failure.code() + " " + failure.detail());
            this.failure = failure;
        }

        public HostFailure failure() {
            return failure;
        }
    }
}
