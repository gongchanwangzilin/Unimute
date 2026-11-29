package dev.unimute.preflight.host;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 联结表缺口的**曝光量**：两侧映射里 {@code projection.unjoined=27946} 这 27946 条，
 * 到底有多少被真实制品引用到了。
 *
 * <h2>为什么先量不先修</h2>
 *
 * <p>“缺 27946 条”不是决策依据：没人引用的缺口，修它是纯粹的浪费；被几百个制品引用的缺口，
 * 说明联结键本身要重做，那是另一件事。所以先给数，再决定「只修被引用的那几条键」还是「重做联结」。
 *
 * <h2>口径</h2>
 *
 * <p>从语料 jar 里收集**真实引用**，两种形态都要收：
 *
 * <ul>
 *   <li><b>字节码引用</b>：{@code invokevirtual/field} 的目标，owner 与成员都已知，最硬。</li>
 *   <li><b>注解字符串</b>：Mixin 的 {@code @Inject(method=...)} 这类目标写在注解值里，
 *       不产生字节码引用。归属类取自同一个类上的 {@code @Mixin(targets/value=...)}。</li>
 * </ul>
 *
 * <p>然后把每条引用放进投影里解析，按 {@link HostMemberProjection.Reason} 分桶。
 * {@code MEMBER_NOT_MAPPED} 就是“被引用到了、但联结表里没有对照”——这才是要修的那部分，
 * 它是 27946 的**曝光子集**（上界，因为引用可能指向根本不存在的成员）。
 *
 * <p>intermediary 名跨版本稳定，所以 1.21.1 语料撞 1.20.1 联结表是有意义的：同一个
 * {@code method_NNNNN} 在不同版本指的是同一个方法。
 */
public final class HostUnjoinedExposureMain {

    private static final String CLASS_SUFFIX = ".class";
    private static final String NESTED_JAR_PREFIX = "META-INF/jars/";
    private static final int MAX_LISTED = 60;

    private HostUnjoinedExposureMain() {}

    public static void main(String[] args) throws IOException {
        Map<String, List<String>> options = parseOptions(args);
        Path skeleton = Path.of(require(options, "skeleton-jar"));
        Path mojmap = Path.of(require(options, "mojmap"));
        Path intermediary = Path.of(require(options, "intermediary"));

        List<Path> corpusDirs = new ArrayList<>();
        for (String dir : all(options, "corpus-dir")) {
            corpusDirs.add(Path.of(dir));
        }
        if (corpusDirs.isEmpty()) {
            throw new IllegalArgumentException("至少给一个 --corpus-dir");
        }
        List<Path> jars = collectJars(corpusDirs);

        HostClassIndex skeletonIndex = HostClassIndex.ofJars(List.of(skeleton));
        HostMemberProjection projection = HostMemberProjection.join(
                HostNameMappings.fromProguardText("mojmap", mojmap),
                HostNameMappings.fromTinyV2("intermediary", intermediary));

        References references = new References();
        for (Path jar : jars) {
            scanJar(jar, references);
        }

        Map<String, TreeSet<String>> byReason = new TreeMap<>();
        int attributed = 0;
        for (Map.Entry<String, TreeSet<String>> entry : references.byOwner.entrySet()) {
            attributed += entry.getValue().size();
            String owner = entry.getKey();
            String classNamespace = HostIndexCoverageMain.classNamespace(projection, owner);
            for (String member : entry.getValue()) {
                String memberNamespace =
                        HostIndexCoverageMain.memberNamespace(projection, member, classNamespace);
                HostMemberProjection.Resolution resolution =
                        projection.resolve(skeletonIndex, classNamespace, memberNamespace, owner, member);
                String reason = resolution instanceof HostMemberProjection.Resolution.Resolved
                        ? "RESOLVED"
                        : ((HostMemberProjection.Resolution.Unresolved) resolution).reason().name();
                byReason.computeIfAbsent(reason, ignored -> new TreeSet<>()).add(owner + "#" + member);
            }
        }
        int unattributed = references.unattributed.size();

        StringBuilder out = new StringBuilder();
        out.append("corpus.jars=").append(jars.size()).append('\n');
        out.append("corpus.classes.scanned=").append(references.classesScanned).append('\n');
        out.append("references.intermediary.distinct=").append(attributed).append('\n');
        out.append("references.srg.distinct=")
                .append(references.srgNames.size())
                .append('\n');
        out.append("references.unattributed.distinct=").append(unattributed).append('\n');
        out.append("projection.unjoined=").append(projection.unjoinedCount()).append('\n');
        Map<String, Integer> histogram = new TreeMap<>(projection.unjoinedDescriptorHistogram());
        List<Map.Entry<String, Integer>> topDescriptors = new ArrayList<>(histogram.entrySet());
        topDescriptors.sort((left, right) -> right.getValue().compareTo(left.getValue()));
        out.append("projection.unjoined.voidNoArg=")
                .append(histogram.getOrDefault("()V", 0))
                .append('\n');
        int shown = 0;
        for (Map.Entry<String, Integer> entry : topDescriptors) {
            if (shown++ >= 10) {
                break;
            }
            out.append("  unjoined.descriptor=")
                    .append(entry.getKey())
                    .append(" = ")
                    .append(entry.getValue())
                    .append('\n');
        }
        for (Map.Entry<String, TreeSet<String>> entry : byReason.entrySet()) {
            out.append("exposure.").append(entry.getKey()).append('=').append(entry.getValue().size()).append('\n');
        }
        TreeSet<String> notIndexed = byReason.getOrDefault("CLASS_NOT_MAPPED_AND_NOT_INDEXED", new TreeSet<>());
        int classSamples = 0;
        for (String entry : notIndexed) {
            if (classSamples++ >= 15) {
                break;
            }
            out.append("  class-not-indexed.sample=").append(entry).append('\n');
        }
        TreeSet<String> notMapped = byReason.getOrDefault("MEMBER_NOT_MAPPED", new TreeSet<>());
        out.append("exposed.unjoined.members=").append(notMapped.size()).append('\n');
        int listed = 0;
        for (String entry : notMapped) {
            if (listed++ >= MAX_LISTED) {
                out.append("  ... 余下 ").append(notMapped.size() - MAX_LISTED).append(" 条省略\n");
                break;
            }
            out.append("  exposed=").append(entry).append('\n');
        }
        if (options.containsKey("report")) {
            Path report = Path.of(require(options, "report"));
            List<String> lines = new ArrayList<>();
            lines.add("# 被语料引用到、但两侧映射联结表里没有对照的成员（unjoined 的曝光子集）");
            lines.add("# corpus.jars=" + jars.size() + " references.attributed=" + attributed
                    + " projection.unjoined=" + projection.unjoinedCount());
            lines.add("owner\tmember");
            for (String entry : notMapped) {
                lines.add(entry);
            }
            Path parent = report.toAbsolutePath().normalize().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.write(report, lines, StandardCharsets.UTF_8);
            out.append("report=").append(report).append('\n');
        }
        System.out.print(out);
    }

    private static final class References {

        private final Map<String, TreeSet<String>> byOwner = new TreeMap<>();
        private final TreeSet<String> unattributed = new TreeSet<>();
        private final TreeSet<String> srgNames = new TreeSet<>();
        private int classesScanned;
    }

    private static void scanJar(Path jar, References references) throws IOException {
        try (InputStream raw = Files.newInputStream(jar); ZipInputStream zip = new ZipInputStream(raw)) {
            ZipEntry entry = zip.getNextEntry();
            while (entry != null) {
                String name = entry.getName();
                if (!entry.isDirectory() && name.endsWith(CLASS_SUFFIX) && !name.startsWith("META-INF/")) {
                    scanClass(readEntry(zip), references);
                } else if (!entry.isDirectory() && name.startsWith(NESTED_JAR_PREFIX) && name.endsWith(".jar")) {
                    Path nested = Files.createTempFile("unjoined-nested", ".jar");
                    Files.write(nested, readEntry(zip));
                    scanJar(nested, references);
                    Files.deleteIfExists(nested);
                }
                zip.closeEntry();
                entry = zip.getNextEntry();
            }
        }
    }

    private static void scanClass(byte[] bytes, References references) {
        ClassReader reader;
        try {
            reader = new ClassReader(bytes);
        } catch (RuntimeException malformed) {
            throw new IllegalStateException("语料 class 无法解析: " + malformed, malformed);
        }
        references.classesScanned++;
        reader.accept(new ReferenceCollector(references), ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
    }

    private static final class ReferenceCollector extends ClassVisitor {

        private final References references;
        private final List<String> mixinTargets = new ArrayList<>();

        ReferenceCollector(References references) {
            super(Opcodes.ASM9);
            this.references = references;
        }

        @Override
        public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
            if (!"Lorg/spongepowered/asm/mixin/Mixin;".equals(descriptor)) {
                return null;
            }
            return new AnnotationVisitor(Opcodes.ASM9) {
                @Override
                public AnnotationVisitor visitArray(String name) {
                    return this;
                }

                @Override
                public void visit(String name, Object value) {
                    if (value instanceof String text) {
                        mixinTargets.add(text);
                        return;
                    }
                    if (value instanceof org.objectweb.asm.Type type) {
                        mixinTargets.add(type.getInternalName());
                    }
                }
            };
        }

        @Override
        public MethodVisitor visitMethod(
                int access, String name, String descriptor, String signature, String[] exceptions) {
            return new MethodVisitor(Opcodes.ASM9) {
                @Override
                public void visitMethodInsn(
                        int opcode, String owner, String name, String descriptor, boolean isInterface) {
                    record(owner, name + descriptor);
                }

                @Override
                public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
                    record(owner, name + ":" + descriptor);
                }

                @Override
                public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
                    return memberStringVisitor();
                }

                @Override
                public AnnotationVisitor visitAnnotationDefault() {
                    return memberStringVisitor();
                }
            };
        }

        @Override
        public FieldVisitor visitField(
                int access, String name, String descriptor, String signature, Object value) {
            return new FieldVisitor(Opcodes.ASM9) {
                @Override
                public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
                    return memberStringVisitor();
                }
            };
        }

        /**
         * 注解里的成员目标：{@code method = "method_1234()V"} 这种字符串。
         *
         * <p>归属类取同一个类上的 {@code @Mixin(targets/value=...)}；没有就记进「无法归属」，
         * 不拿“大概是某个类”去硬套——硬套出来的数字看不出真假。
         */
        private AnnotationVisitor memberStringVisitor() {
            return new AnnotationVisitor(Opcodes.ASM9) {
                @Override
                public AnnotationVisitor visitArray(String name) {
                    return this;
                }

                @Override
                public void visit(String name, Object value) {
                    if (!(value instanceof String text)) {
                        return;
                    }
                    for (String member : normalizeMember(text).stream().toList()) {
                        if (mixinTargets.isEmpty()) {
                            references.unattributed.add(member);
                            continue;
                        }
                        for (String target : mixinTargets) {
                            record(target.replace('.', '/'), member);
                        }
                    }
                }
            };
        }

        /**
         * 收到一条引用。
         *
         * <p>**必须按名字的命名空间分栏**：Forge / NeoForge 制品引用的是 SRG 名（{@code m_126645_}），
         * Fabric 制品引用的是 intermediary 名（{@code method_1234}）。这份联结表只覆盖
         * mojmap ↔ intermediary，所以 SRG 引用根本不在它的适用范围里——把它们算成「联结缺口」，
         * 数字会虚高好几千条，据此去改联结键就是照着一个假缺口动刀。
         */
        private void record(String owner, String member) {
            if (owner.isBlank()) {
                // ASM 的 owner 不会是 null；空串只可能是我们自己的归属逻辑算错了，
                // 这种「该读到却没读到」必须炸出来，静默跳过会让统计悄悄少算一批引用。
                throw new IllegalStateException("语料引用里出现空的 owner，成员为 " + member);
            }
            if (isSrgMember(member)) {
                references.srgNames.add(owner.replace('/', '.') + "#" + member);
                return;
            }
            if (!isMinecraftMember(member) && !isMinecraftClass(owner)) {
                return;
            }
            if (!isMinecraftMember(member)) {
                references.unattributed.add(owner + "#" + member);
                return;
            }
            references.byOwner.computeIfAbsent(owner, ignored -> new TreeSet<>()).add(member);
        }
    }

    /**
     * 注解里的目标可能是 {@code Lnet/minecraft/class_1;method_2(...)V} 或直接 {@code method_2(...)V}。
     *
     * <p>返回 {@code Optional} 而不是 null：这里的「不是 MC 成员」是<b>分类结果</b>，不是缺失。
     * 用 null 表达分类结果，读代码的人分不清它是「没有」还是「不要」。空集合语义更准：
     * 零个候选就零次记录，调用方也不必写守卫。
     */
    private static Optional<String> normalizeMember(String raw) {
        String text = raw.trim();
        int semicolon = text.lastIndexOf(';');
        if (semicolon >= 0) {
            text = text.substring(semicolon + 1);
        }
        if (text.startsWith("L") && text.endsWith(";")) {
            return Optional.empty();
        }
        return isMinecraftMember(text) ? Optional.of(text) : Optional.empty();
    }

    private static boolean isMinecraftMember(String member) {
        return member.startsWith("method_") || member.startsWith("field_");
    }

    /** SRG（MCP 中间名）：{@code m_126645_} / {@code f_132476_}。Forge 系制品引用的是这一套。 */
    private static boolean isSrgMember(String member) {
        return member.matches("[mf]_\\d+_.*");
    }

    private static boolean isMinecraftClass(String owner) {
        return owner.startsWith("net/minecraft/");
    }

    private static byte[] readEntry(ZipInputStream zip) throws IOException {
        java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
        zip.transferTo(buffer);
        return buffer.toByteArray();
    }

    private static List<Path> collectJars(List<Path> dirs) throws IOException {
        List<Path> jars = new ArrayList<>();
        for (Path dir : dirs) {
            if (!Files.isDirectory(dir)) {
                throw new IllegalArgumentException("语料目录不存在: " + dir);
            }
            try (Stream<Path> walk = Files.walk(dir)) {
                for (Path file : walk.filter(Files::isRegularFile)
                        .filter(path -> path.getFileName().toString().endsWith(".jar"))
                        .sorted()
                        .toList()) {
                    jars.add(file);
                }
            }
        }
        return jars;
    }

    private static Map<String, List<String>> parseOptions(String[] args) {
        Map<String, List<String>> options = new LinkedHashMap<>();
        for (int index = 0; index < args.length; index++) {
            String arg = args[index];
            if (!arg.startsWith("--")) {
                throw new IllegalArgumentException("无法识别的参数（选项必须以 -- 开头）: " + arg);
            }
            if (index + 1 >= args.length) {
                throw new IllegalArgumentException("选项缺少取值: " + arg);
            }
            options.computeIfAbsent(arg.substring(2), key -> new ArrayList<>()).add(args[++index]);
        }
        return options;
    }

    private static List<String> all(Map<String, List<String>> options, String key) {
        List<String> values = options.get(key);
        return values == null ? List.of() : values;
    }

    private static String require(Map<String, List<String>> options, String key) {
        List<String> values = options.get(key);
        if (values == null || values.isEmpty() || values.get(0).isBlank()) {
            throw new IllegalArgumentException("缺少必需选项 --" + key);
        }
        return values.get(0);
    }
}
