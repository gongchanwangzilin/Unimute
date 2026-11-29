package dev.unimute.preflight.host;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 宿主类结构索引：从宿主字节码（jar 或 classes 目录）读出「类 → 父类 + 该类字节码里声明的方法
 * name+descriptor」。
 *
 * <p>四条诚实性约定：
 *
 * <ol>
 *   <li><b>只记录真实事实</b>。方法集合全部来自 ASM 读到的字节码方法表，不读宿主源码、不推断继承方法或桥接方法；
 *       父类名是字节码 {@code superName} 常量池事实，索引里没有的成员就是没有，绝不用"类存在"推导"成员存在"。</li>
 *   <li><b>父类只是一条指向，不是推断</b>。本索引只记录"这个类的直接父类是谁"，是否沿父类继续查找由注册表决定，
 *       且 v1 只走一层（见 {@link JarInjectionTargetRegistry}）。</li>
 *   <li><b>任何一个 class 解析失败就中止整次建索引</b>（{@link CorruptClassException}），绝不跳过损坏的类继续。
 *       跳过会让「注入目标缺失」与「宿主字节码损坏」这两种归因完全不同的结论混成同一种。</li>
 *   <li><b>结果确定</b>。类名与成员名都存放在排序结构里，同一宿主两次索引得到相等的快照，
 *       与 zip 条目顺序、目录遍历顺序无关。</li>
 * </ol>
 *
 * <p>范围：本索引只描述字节码事实，不持有"哪些是合法注入目标"的策略——那是
 * {@link JarInjectionTargetRegistry} 的事。
 *
 * <p>显式的范围边界（写出来而不是悄悄跳过）：jar 里 {@code META-INF/} 下的条目一律不参与索引，
 * 包括 jar 签名等元数据与 multi-release 变体（{@code META-INF/versions/N/...}）。宿主游戏 jar 不含
 * multi-release 条目；若将来需要支持，必须把"变体选择"定义成显式规则，而不是在这里猜。
 */
public final class HostClassIndex {

    private static final String CLASS_SUFFIX = ".class";
    private static final String JAR_METADATA_PREFIX = "META-INF/";
    private static final String ROOT_CLASS_NAME = "java.lang.Object";
    private static final int FLAGS = ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES;

    /**
     * 一个宿主类在字节码里的事实：直接父类（点分；{@code java.lang.Object} 或无父类时为空）、声明的方法、
     * 声明的字段。
     *
     * <p>方法集与字段集都是 {@code name+descriptor} 字面量，来自字节码声明表本身；两者分开放是因为
     * 同一个名字可以同时是方法和字段（{@code foo()V} 与 {@code foo:I}），合并会丢掉「这是哪一种成员」。
     */
    public record ClassFacts(Optional<String> superClassName, Set<String> methods, Set<String> fields) {
        public ClassFacts {
            Objects.requireNonNull(superClassName, "superClassName 槽位不得为空，无父类用 Optional.empty()");
            methods = Collections.unmodifiableSet(new TreeSet<>(Objects.requireNonNull(methods, "methods")));
            fields = Collections.unmodifiableSet(new TreeSet<>(Objects.requireNonNull(fields, "fields")));
        }

        /** 只关心方法事实时的构造：字段集为空集。 */
        public ClassFacts(Optional<String> superClassName, Set<String> methods) {
            this(superClassName, methods, Set.of());
        }
    }

    private final Map<String, ClassFacts> classes;
    private final Map<String, String> origins;
    private final Map<String, Set<String>> interfaces;

    private HostClassIndex(
            Map<String, ClassFacts> classes, Map<String, String> origins, Map<String, Set<String>> interfaces) {
        this.classes = Collections.unmodifiableMap(classes);
        this.origins = Collections.unmodifiableMap(origins);
        this.interfaces = Collections.unmodifiableMap(interfaces);
    }

    /** 两份宿主 jar 里同名 class 的字节码事实不一致：合并只能靠取舍，所以拒绝。 */
    public static final class ConflictingClassException extends IllegalStateException {

        private static final long serialVersionUID = 1L;

        ConflictingClassException(String className, String firstOrigin, String secondOrigin) {
            super("宿主类 " + className + " 同时出现在两份宿主源里且字节码事实不一致（" + firstOrigin + " / "
                    + secondOrigin + "）；拒绝合并而不是静默选中一份");
        }
    }

    /** 宿主的 class 字节码无法解析：建索引中止，而不是跳过该 class。 */
    public static final class CorruptClassException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        private final String origin;

        CorruptClassException(String origin, RuntimeException cause) {
            super("宿主 class 无法解析，中止建索引（不跳过损坏的 class）: " + origin + "；原因: " + cause, cause);
            this.origin = origin;
        }

        /** 出问题的 class 在宿主内的定位（jar 条目路径或相对 classes 目录的路径）。 */
        public String origin() {
            return origin;
        }
    }

    /** 从宿主 jar 建索引；条目顺序不影响结果。 */
    public static HostClassIndex ofJar(Path jarPath) throws IOException {
        return ofJars(List.of(jarPath));
    }

    /**
     * 从一组宿主 jar 建一份合并索引（客户端索引 jar + {@code libraries} 下真正被宿主加载的 jar）。
     *
     * <p>合并判据是「同名类必须字节码事实完全一致」：同名但事实不同意味着两份 jar 不是同一代宿主字节码，
     * 或者其中一份没按命名空间投影；那种情况下合并只能靠取舍，取舍会把错误埋进索引，所以直接抛
     * {@link ConflictingClassException} 并写出两个来源。
     *
     * <p>每个类的来源记在 {@link #originOf} 里：诊断「这个类是从哪儿来的」不能靠猜。
     */
    public static HostClassIndex ofJars(List<Path> jarPaths) throws IOException {
        Objects.requireNonNull(jarPaths, "宿主 jar 列表不得为空");
        if (jarPaths.isEmpty()) {
            throw new IllegalArgumentException("宿主 jar 列表不得为空");
        }
        Map<String, ClassFacts> index = new TreeMap<>();
        Map<String, String> origins = new TreeMap<>();
        Map<String, Set<String>> interfaces = new TreeMap<>();
        for (Path candidate : jarPaths) {
            Path jar = requirePath(candidate, "jarPath");
            String origin = jar.getFileName().toString();
            try (InputStream raw = Files.newInputStream(jar);
                    ZipInputStream zip = new ZipInputStream(raw)) {
                ZipEntry entry = zip.getNextEntry();
                while (entry != null) {
                    String name = entry.getName();
                    if (!entry.isDirectory() && name.endsWith(CLASS_SUFFIX) && !name.startsWith(JAR_METADATA_PREFIX)) {
                        indexClass(readEntry(zip), name, origin, index, origins, interfaces);
                    }
                    zip.closeEntry();
                    entry = zip.getNextEntry();
                }
            }
        }
        return new HostClassIndex(index, origins, interfaces);
    }

    /** 从宿主 classes 目录（例如 {@code build/classes/java/test}）建索引；遍历顺序不影响结果。 */
    public static HostClassIndex ofClassesDirectory(Path classesRoot) throws IOException {
        Path root = requirePath(classesRoot, "classesRoot");
        if (!Files.isDirectory(root)) {
            throw new IllegalArgumentException("宿主 classes 目录不存在或不是目录: " + root.getFileName());
        }
        Map<String, ClassFacts> index = new TreeMap<>();
        Map<String, String> origins = new TreeMap<>();
        Map<String, Set<String>> interfaces = new TreeMap<>();
        String origin = root.getFileName().toString();
        try (Stream<Path> files = Files.walk(root)) {
            for (Path file : files.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(CLASS_SUFFIX))
                    .sorted()
                    .toList()) {
                indexClass(Files.readAllBytes(file), relativeEntry(root, file), origin, index, origins, interfaces);
            }
        }
        return new HostClassIndex(index, origins, interfaces);
    }

    /** 已索引的宿主类名（点分二进制名），升序。 */
    public Set<String> classNames() {
        return Collections.unmodifiableSet(new TreeSet<>(classes.keySet()));
    }

    public int classCount() {
        return classes.size();
    }

    public boolean declaresClass(String className) {
        return classes.containsKey(normalizeClassName(className));
    }

    /**
     * 该类的字节码事实：直接父类名与声明的方法（含 {@code <init>} / {@code <clinit>}，原样保留字面名称）。
     *
     * @return 空 Optional 表示宿主里没有这个类
     */
    public Optional<ClassFacts> facts(String className) {
        return Optional.ofNullable(classes.get(normalizeClassName(className)));
    }

    /**
     * 该类字节码里声明的方法（含 {@code <init>} / {@code <clinit>}，原样保留字面名称）。
     *
     * @return 空 Optional 表示宿主里没有这个类；有类但没有方法时返回空集合
     */
    public Optional<Set<String>> declaredMethods(String className) {
        return facts(className).map(ClassFacts::methods);
    }

    /**
     * 该类字节码里声明的字段（{@code name+descriptor}）。
     *
     * @return 空 Optional 表示宿主里没有这个类；有类但没有字段时返回空集合
     */
    public Optional<Set<String>> declaredFields(String className) {
        return facts(className).map(ClassFacts::fields);
    }

    /**
     * 这个类的事实来自哪份宿主源（jar 文件名或 classes 目录名）。
     *
     * @return 空 Optional 表示宿主里没有这个类
     */
    public Optional<String> originOf(String className) {
        return Optional.ofNullable(origins.get(normalizeClassName(className)));
    }

    /**
     * 该类字节码里声明的直接接口（点分）。
     *
     * <p>接口是独立的一栏而不是塞进 {@link ClassFacts}：父类只有一条，接口有多条，而且注入目标经接口继承
     * 解析是常态（{@code Level#method_8314} 这类成员声明在 {@code LevelAccessor} 一层的接口上）。
     * 不索引接口，这类目标会被误判成「成员确实不存在」。
     *
     * @return 空 Optional 表示宿主里没有这个类；有类但没有直接接口时返回空集合
     */
    public Optional<Set<String>> declaredInterfaces(String className) {
        return Optional.ofNullable(interfaces.get(normalizeClassName(className)));
    }

    /**
     * 该类的全部直接父类型：直接父类（非 {@code java.lang.Object}）+ 全部直接接口。
     *
     * @return 空 Optional 表示宿主里没有这个类
     */
    public Optional<Set<String>> superTypes(String className) {
        String name = normalizeClassName(className);
        if (!classes.containsKey(name)) {
            return Optional.empty();
        }
        Set<String> types = new TreeSet<>();
        classes.get(name).superClassName().filter(superName -> !ROOT_CLASS_NAME.equals(superName)).ifPresent(types::add);
        types.addAll(interfaces.getOrDefault(name, Set.of()));
        return Optional.of(types);
    }

    /** 确定性快照：类名升序，每个类的方法升序，均为不可变结构。 */
    public Map<String, ClassFacts> snapshot() {
        Map<String, ClassFacts> copy = new LinkedHashMap<>();
        for (Map.Entry<String, ClassFacts> entry : classes.entrySet()) {
            ClassFacts facts = entry.getValue();
            copy.put(
                    entry.getKey(),
                    new ClassFacts(
                            facts.superClassName(), new TreeSet<>(facts.methods()), new TreeSet<>(facts.fields())));
        }
        return Collections.unmodifiableMap(copy);
    }

    private static void indexClass(
            byte[] bytes,
            String entryName,
            String origin,
            Map<String, ClassFacts> sink,
            Map<String, String> origins,
            Map<String, Set<String>> interfaces) {
        ClassReader reader;
        try {
            reader = new ClassReader(bytes);
        } catch (RuntimeException malformed) {
            throw new CorruptClassException(entryName, malformed);
        }
        ClassFactsCollector collector = new ClassFactsCollector();
        try {
            reader.accept(collector, FLAGS);
        } catch (RuntimeException malformed) {
            throw new CorruptClassException(entryName, malformed);
        }
        String className = reader.getClassName().replace('/', '.');
        ClassFacts facts = collector.facts();
        ClassFacts previous = sink.putIfAbsent(className, facts);
        if (previous != null && !previous.equals(facts)) {
            throw new ConflictingClassException(className, origins.get(className), origin);
        }
        origins.putIfAbsent(className, origin);
        Set<String> declared = interfaces.computeIfAbsent(className, key -> new TreeSet<>());
        declared.addAll(collector.interfaces());
    }

    private static byte[] readEntry(ZipInputStream zip) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        zip.transferTo(buffer);
        return buffer.toByteArray();
    }

    private static String relativeEntry(Path root, Path file) {
        return root.relativize(file).toString().replace('\\', '/');
    }

    private static Path requirePath(Path path, String field) {
        if (path == null) {
            throw new IllegalArgumentException("宿主路径不得为空: " + field);
        }
        return path.toAbsolutePath().normalize();
    }

    private static String normalizeClassName(String className) {
        if (className == null || className.isBlank()) {
            throw new IllegalArgumentException("查询类名不得为空");
        }
        return className.replace('/', '.');
    }

    private static final class ClassFactsCollector extends ClassVisitor {

        private final Set<String> methods = new TreeSet<>();
        private final Set<String> fields = new TreeSet<>();
        private final Set<String> interfaces = new TreeSet<>();
        private String superClassName;

        ClassFactsCollector() {
            super(Opcodes.ASM9);
        }

        @Override
        public void visit(
                int version, int access, String name, String signature, String superName, String[] declaredInterfaces) {
            superClassName = superName == null ? null : superName.replace('/', '.');
            if (declaredInterfaces != null) {
                for (String declaredInterface : declaredInterfaces) {
                    interfaces.add(declaredInterface.replace('/', '.'));
                }
            }
        }

        Set<String> interfaces() {
            return interfaces;
        }

        @Override
        public MethodVisitor visitMethod(
                int access, String name, String descriptor, String signature, String[] exceptions) {
            methods.add(name + descriptor);
            return null;
        }

        @Override
        public org.objectweb.asm.FieldVisitor visitField(
                int access, String name, String descriptor, String signature, Object value) {
            fields.add(name + ":" + descriptor);
            return null;
        }

        ClassFacts facts() {
            return new ClassFacts(Optional.ofNullable(superClassName), methods, fields);
        }
    }
}
