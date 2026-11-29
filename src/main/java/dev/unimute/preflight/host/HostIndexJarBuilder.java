package dev.unimute.preflight.host;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 把真实客户端 jar 投影成「宿主类结构索引 jar」：每个宿主类只保留
 * <b>类名、父类、字节码里声明的方法 name+descriptor</b>，并按给定的命名空间对照表改名。
 *
 * <h2>为什么是投影而不是可运行的重映射 jar</h2>
 *
 * <p>{@link HostClassIndex} 只读上面这三类事实（它按 {@code SKIP_CODE|SKIP_DEBUG|SKIP_FRAMES} 解析，
 * 代码与注解本来就不进索引）。因此产物与「用 ASM 完整重映射客户端 jar」对索引的输入完全等价，却不需要把
 * 一份 23 MB 混淆字节码的代码段、注解、调试信息重写一遍——那部分重写一旦有偏差，索引里看不出来，
 * 却会让后来想直接用这份 jar 的人踩坑。产物因此<b>明确不是可运行宿主</b>，只作索引输入；这一点写在
 * jar 的 {@code META-INF/unimute-host-index.properties} 里，也写在这里。
 *
 * <h2>一次只投影一个命名空间</h2>
 *
 * <p>一份索引对应一个命名空间（本仓库用 {@code mojmap} 给 NeoForge 制品、{@code intermediary} 给 Fabric 制品），
 * 因为同一个类在两个命名空间里的事实并不总是相同：客户端 jar 里有 13 个类 intermediary 不给对照
 * （例如 {@code com/mojang/blaze3d/systems/RenderSystem}），它们的类名在两个命名空间里相同，而方法名一边是
 * 混淆名、一边是 mojmap 名。把两套硬合进一个 jar 只能靠「谁先写谁算」或者求方法集并集——
 * 前者静默偏袒一边，后者凭空多出一批谁也不声明的方法。所以这里只投影一份，命名空间由调用方选定，
 * 宿主进程本来就只活在一个命名空间里。
 *
 * <h2>确定性</h2>
 *
 * <p>条目按名字排序，时间戳固定，同一个客户端 jar + 同一份映射两次投影得到逐字节相同的产物（sha256 相等）。
 */
public final class HostIndexJarBuilder {

    private static final String CLASS_SUFFIX = ".class";
    private static final String JAR_SUFFIX = ".jar";
    private static final String JAR_METADATA_PREFIX = "META-INF/";
    private static final String PROVENANCE_ENTRY = "META-INF/unimute-host-index.properties";
    private static final String MODULE_INFO = "module-info";
    private static final int FLAGS = ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES;
    private static final LocalDateTime FIXED_ENTRY_TIME = LocalDateTime.of(1980, 1, 1, 0, 0);
    private static final String GENERATOR = "dev.unimute.preflight.host.HostIndexJarBuilder";

    private HostIndexJarBuilder() {}

    /** 投影结果：产物路径、内容 sha256、命名空间、源 jar 里的类数、该命名空间投影出的类数。 */
    public record Projection(Path jar, String sha256, String namespace, int sourceClasses, int mappedClasses) {

        public Projection {
            Objects.requireNonNull(jar, "产物路径不得为空");
            Objects.requireNonNull(sha256, "产物 sha256 不得为空");
            Objects.requireNonNull(namespace, "命名空间不得为空");
        }
    }

    /** 一个客户端类在建索引时要的事实；{@code superName} 为 null 表示没有父类（模块描述符）。 */
    private record SourceClass(
            String name,
            String superName,
            boolean declaredInterface,
            List<String> methods,
            List<String> fields,
            List<String> interfaces) {}

    public static Projection project(Path clientJar, Path outputJar, HostNameMappings naming) throws IOException {
        Path source = requireFile(clientJar, "clientJar");
        Path target = requireTarget(outputJar, "outputJar");
        Objects.requireNonNull(naming, "命名空间对照不得为空");

        Map<String, SourceClass> sources = readClasses(source);
        Map<String, byte[]> entries = new TreeMap<>();
        Map<String, String> ownerByEntry = new LinkedHashMap<>();
        for (SourceClass sourceClass : sources.values()) {
            String mappedName = naming.classNameOrSame(sourceClass.name());
            String entryName = mappedName + CLASS_SUFFIX;
            String previous = ownerByEntry.putIfAbsent(entryName, sourceClass.name());
            if (previous != null) {
                throw new IllegalStateException("两个宿主类投影成同一个条目 " + entryName + ": " + previous + " 与 "
                        + sourceClass.name() + "，映射口径自相矛盾");
            }
            entries.put(entryName, emit(naming, sourceClass, mappedName));
        }
        entries.put(PROVENANCE_ENTRY, provenance(source, sources, naming));

        writeJar(target, entries);
        return new Projection(target, sha256(target), naming.namespace(), sources.size(), sources.size());
    }

    /**
     * 投影到输出目录，并按<b>内容寻址</b>命名：{@code <源 jar 名>-<命名空间>-<sha8>.jar}。
     *
     * <p>为什么不再用固定文件名：这个产物只有内容可言、没有版本可言。同一个路径被多方重写时，
     * 「我验的是哪一份」就永远说不清——实测出现过写完两分钟被别的线程换回旧版。
     * 先写临时文件、算 sha、再改名；目标文件已存在就不再改名（内容寻址下同名必同内容，重写只会制造锁冲突）。
     */
    public static Projection projectAddressed(Path clientJar, Path outputDirectory, HostNameMappings naming)
            throws IOException {
        Path directory = requireDirectory(outputDirectory, "outputDirectory");
        Path temporary = Files.createTempFile(directory, "host-index-", ".tmp.jar");
        Projection written;
        try {
            written = project(clientJar, temporary, naming);
            Path addressed = directory.resolve(contentAddressedName(clientJar, naming, written.sha256()));
            if (Files.exists(addressed)) {
                Files.delete(temporary);
            } else {
                Files.move(temporary, addressed, StandardCopyOption.REPLACE_EXISTING);
            }
            return new Projection(addressed, written.sha256(), written.namespace(), written.sourceClasses(),
                    written.mappedClasses());
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    /** 内容寻址文件名：{@code <源 jar 名去掉 .jar>-<命名空间>-<sha256 前 8 位>.jar}。 */
    public static String contentAddressedName(Path clientJar, HostNameMappings naming, String sha256) {
        Objects.requireNonNull(naming, "命名空间对照不得为空");
        String digest = requireText(sha256, "sha256");
        if (digest.length() < 8) {
            throw new IllegalArgumentException("sha256 长度不足以命名产物: " + digest);
        }
        String stem = requireText(clientJar.getFileName().toString(), "clientJar");
        if (stem.toLowerCase(java.util.Locale.ROOT).endsWith(JAR_SUFFIX)) {
            stem = stem.substring(0, stem.length() - JAR_SUFFIX.length());
        }
        return stem + "-" + naming.namespace() + "-" + digest.substring(0, 8) + JAR_SUFFIX;
    }

    /**
     * 读产物的 provenance，核对「这份产物能不能被消费」：五项必须齐全，且生成器指纹必须与当前生成器一致。
     *
     * <p>按内容寻址命名时文件名已经钉住内容，这一步是给**没有按内容命名**的旧产物兜底：
     * 指纹不匹配说明它是别的生成器版本产出的，拿它当基准得出的结论会集体指向模组。
     */
    public static Map<String, String> verifyProvenance(Path jar) throws IOException {
        Path file = requireFile(jar, "jar");
        Map<String, String> properties = new LinkedHashMap<>();
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(file.toFile())) {
            ZipEntry entry = zip.getEntry(PROVENANCE_ENTRY);
            if (entry == null) {
                throw new IllegalStateException("索引 jar 里没有 " + PROVENANCE_ENTRY + "，无法自证来源: " + file);
            }
            try (InputStream raw = zip.getInputStream(entry)) {
                for (String line : new String(raw.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                    String text = line.trim();
                    if (text.isEmpty() || text.startsWith("#") || !text.contains("=")) {
                        continue;
                    }
                    int eq = text.indexOf('=');
                    properties.put(text.substring(0, eq), text.substring(eq + 1));
                }
            }
        }
        for (String key : List.of(
                "source.classes",
                "source.interfaces",
                "source.classes.with.fields",
                "generator",
                "generator.class.sha256")) {
            if (!properties.containsKey(key)) {
                throw new IllegalStateException(
                        "索引 jar 的 provenance 缺 " + key + "，无法分辨「接口本来没字段」与「我们写漏了」: " + file);
            }
        }
        String recorded = properties.get("generator.class.sha256");
        String current = generatorFingerprint();
        if (!current.equals(recorded)) {
            throw new IllegalStateException("索引 jar 由另一个生成器版本产出（记录 " + recorded + "，当前 " + current
                    + "）：拿过期索引当基准会得出「模组声明不存在」的假缺口，拒绝消费 " + file);
        }
        return Map.copyOf(properties);
    }

    /** 产物的 sha256（小写十六进制），用于把「验过哪一份索引」写进文档而不是写路径。 */
    public static String sha256(Path file) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException unsupported) {
            throw new IllegalStateException("JVM 必须提供 SHA-256", unsupported);
        }
        try (InputStream in = Files.newInputStream(requireFile(file, "file"))) {
            byte[] buffer = new byte[1 << 16];
            int read = in.read(buffer);
            while (read > 0) {
                digest.update(buffer, 0, read);
                read = in.read(buffer);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static Map<String, SourceClass> readClasses(Path clientJar) throws IOException {
        Map<String, SourceClass> sources = new TreeMap<>();
        try (InputStream raw = Files.newInputStream(clientJar);
                ZipInputStream zip = new ZipInputStream(raw)) {
            ZipEntry entry = zip.getNextEntry();
            while (entry != null) {
                String name = entry.getName();
                if (!entry.isDirectory() && name.endsWith(CLASS_SUFFIX) && !name.startsWith(JAR_METADATA_PREFIX)) {
                    ClassFactsReader reader = read(zip, name);
                    if (!MODULE_INFO.equals(reader.className())) {
                        sources.put(
                                reader.className(),
                                new SourceClass(
                                        reader.className(),
                                        reader.superName(),
                                        reader.isInterface(),
                                        reader.methods(),
                                        reader.fields(),
                                        reader.interfaces()));
                    }
                }
                zip.closeEntry();
                entry = zip.getNextEntry();
            }
        }
        if (sources.isEmpty()) {
            throw new IllegalArgumentException("客户端 jar 里没有任何 class 条目，无法投影: " + clientJar.getFileName());
        }
        return sources;
    }

    private static ClassFactsReader read(ZipInputStream zip, String origin) throws IOException {
        byte[] bytes = zip.readAllBytes();
        ClassReader reader;
        try {
            reader = new ClassReader(bytes);
        } catch (RuntimeException malformed) {
            throw new HostClassIndex.CorruptClassException(origin, malformed);
        }
        ClassFactsReader facts = new ClassFactsReader();
        try {
            reader.accept(facts, FLAGS);
        } catch (RuntimeException malformed) {
            throw new HostClassIndex.CorruptClassException(origin, malformed);
        }
        return facts;
    }

    private static byte[] emit(HostNameMappings naming, SourceClass sourceClass, String mappedName) {
        ClassWriter writer = new ClassWriter(0);
        int classAccess = sourceClass.declaredInterface()
                ? Opcodes.ACC_PUBLIC | Opcodes.ACC_INTERFACE | Opcodes.ACC_ABSTRACT
                : Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER;
        String superName = sourceClass.superName() == null ? null : naming.classNameOrSame(sourceClass.superName());
        String[] mappedInterfaces = sourceClass.interfaces().stream()
                .map(naming::classNameOrSame)
                .sorted()
                .toArray(String[]::new);
        writer.visit(Opcodes.V21, classAccess, mappedName, null, superName, mappedInterfaces);
        for (String method : sourceClass.methods()) {
            int paren = method.indexOf('(');
            String name = naming.methodName(sourceClass.name(), method.substring(0, paren), method.substring(paren));
            String descriptor = naming.remapDescriptor(method.substring(paren));
            int methodAccess = sourceClass.declaredInterface()
                    ? Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT
                    : Opcodes.ACC_PUBLIC;
            MethodVisitor visitor = writer.visitMethod(methodAccess, name, descriptor, null, null);
            visitor.visitEnd();
        }
        for (String field : sourceClass.fields()) {
            int colon = field.indexOf(':');
            String name = naming.fieldName(sourceClass.name(), field.substring(0, colon), field.substring(colon + 1));
            String descriptor = naming.remapDescriptor(field.substring(colon + 1));
            writer.visitField(Opcodes.ACC_PUBLIC, name, descriptor, null, null).visitEnd();
        }
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] provenance(Path clientJar, Map<String, SourceClass> sources, HostNameMappings naming)
            throws IOException {
        StringBuilder text = new StringBuilder();
        text.append("# 宿主类结构索引投影：只含类名、父类、声明方法/字段 name+descriptor，不是可运行宿主 jar\n");
        text.append("format=unimute-host-index/1\n");
        text.append("source.jar=").append(clientJar.getFileName()).append('\n');
        text.append("source.jar.sha256=").append(sha256(clientJar)).append('\n');
        text.append("source.classes=").append(sources.size()).append('\n');
        // 接口在 class 文件里的 super_class 就是 java/lang/Object，字段表通常为空。这两个数写在这里，
        // 读的人一眼就能分清「这批类本来就没有父类与字段（接口）」和「我们写漏了父类与字段」。
        text.append("source.interfaces=")
                .append(sources.values().stream().filter(SourceClass::declaredInterface).count())
                .append('\n');
        text.append("source.classes.with.fields=")
                .append(sources.values().stream()
                        .filter(sourceClass -> !sourceClass.declaredInterface() && !sourceClass.fields().isEmpty())
                        .count())
                .append('\n');
        text.append("generator=").append(GENERATOR).append('\n');
        text.append("generator.class.sha256=").append(generatorFingerprint()).append('\n');
        text.append("namespace=").append(naming.namespace()).append('\n');
        text.append("namespace.mapped.classes=").append(naming.classCount()).append('\n');
        text.append("namespace.mapped.methods=").append(naming.methodCount()).append('\n');
        text.append("namespace.mapped.fields=").append(naming.fieldCount()).append('\n');
        return text.toString().getBytes(StandardCharsets.UTF_8);
    }

    /**
     * 生成器自己的指纹：本类 {@code .class} 字节的 sha256。
     *
     * <p>只写 {@code source.jar.sha256} 时，产物只能自证「从哪份客户端 jar 来」，不能自证「由哪一版生成器产出」——
     * 生成器改过（例如字段投影修好之后）却拿到旧产物时，sha 对不上源 jar 这件事根本不会出现，
     * 于是大家继续拿着过期索引当基准。指纹读不到就抛，不写一行「未知」蒙过去。
     */
    public static String generatorFingerprint() throws IOException {
        try (InputStream raw = HostIndexJarBuilder.class.getResourceAsStream("HostIndexJarBuilder.class")) {
            if (raw == null) {
                throw new IllegalStateException("读不到生成器自身的 class 字节，产物无法自证由哪一版产出: " + GENERATOR);
            }
            byte[] bytes = raw.readAllBytes();
            MessageDigest digest;
            try {
                digest = MessageDigest.getInstance("SHA-256");
            } catch (NoSuchAlgorithmException unsupported) {
                throw new IllegalStateException("JVM 必须提供 SHA-256", unsupported);
            }
            return HexFormat.of().formatHex(digest.digest(bytes));
        }
    }

    private static void writeJar(Path target, Map<String, byte[]> entries) throws IOException {
        Path temporary = target.resolveSibling(target.getFileName() + ".tmp");
        try (OutputStream raw = Files.newOutputStream(temporary);
                ZipOutputStream zip = new ZipOutputStream(raw)) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                ZipEntry zipEntry = new ZipEntry(entry.getKey());
                zipEntry.setTimeLocal(FIXED_ENTRY_TIME);
                zip.putNextEntry(zipEntry);
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
    }

    private static Path requireFile(Path path, String field) {
        Objects.requireNonNull(path, "路径不得为空: " + field);
        Path absolute = path.toAbsolutePath().normalize();
        if (!Files.isRegularFile(absolute)) {
            throw new IllegalArgumentException("文件不存在或不是普通文件: " + field + " = " + absolute);
        }
        return absolute;
    }

    private static Path requireDirectory(Path path, String field) {
        Objects.requireNonNull(path, "路径不得为空: " + field);
        Path absolute = path.toAbsolutePath().normalize();
        try {
            Files.createDirectories(absolute);
        } catch (IOException failure) {
            throw new IllegalStateException("无法创建目录 " + absolute, failure);
        }
        if (!Files.isDirectory(absolute)) {
            throw new IllegalArgumentException("不是目录: " + field + " = " + absolute);
        }
        return absolute;
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("字段不得为空: " + field);
        }
        return value;
    }

    private static Path requireTarget(Path path, String field) {
        Objects.requireNonNull(path, "路径不得为空: " + field);
        Path absolute = path.toAbsolutePath().normalize();
        Path parent = absolute.getParent();
        if (parent == null) {
            throw new IllegalArgumentException("产物路径缺少父目录: " + field + " = " + absolute);
        }
        try {
            Files.createDirectories(parent);
        } catch (IOException failure) {
            throw new IllegalStateException("无法创建产物目录 " + parent, failure);
        }
        return absolute;
    }

    private static final class ClassFactsReader extends ClassVisitor {

        private final List<String> methods = new ArrayList<>();
        private final List<String> fields = new ArrayList<>();
        private final List<String> interfaces = new ArrayList<>();
        private String className;
        private String superName;
        private boolean declaredInterface;

        ClassFactsReader() {
            super(Opcodes.ASM9);
        }

        @Override
        public void visit(
                int version, int access, String name, String signature, String superName, String[] interfaces) {
            this.className = name;
            this.superName = superName;
            this.declaredInterface = (access & Opcodes.ACC_INTERFACE) != 0;
            if (interfaces != null) {
                this.interfaces.addAll(List.of(interfaces));
            }
        }

        @Override
        public MethodVisitor visitMethod(
                int access, String name, String descriptor, String signature, String[] exceptions) {
            methods.add(name + descriptor);
            return null;
        }

        String className() {
            return className;
        }

        String superName() {
            return superName;
        }

        boolean isInterface() {
            return declaredInterface;
        }

        @Override
        public org.objectweb.asm.FieldVisitor visitField(
                int access, String name, String descriptor, String signature, Object value) {
            fields.add(name + ":" + descriptor);
            return null;
        }

        List<String> methods() {
            return methods;
        }

        List<String> fields() {
            return fields;
        }

        List<String> interfaces() {
            return interfaces;
        }
    }
}
