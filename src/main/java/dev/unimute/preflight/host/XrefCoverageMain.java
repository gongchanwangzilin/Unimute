package dev.unimute.preflight.host;

import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * 跨命名空间引用（xref）覆盖率：一件制品里有多少条「按另一套命名空间引用原版类/成员」的引用，
 * 每条能不能翻进宿主命名空间、翻到的名字在宿主索引里在不在。
 *
 * <h2>它回答的问题是哪个</h2>
 *
 * <p>Forge 制品的常量池按 mojmap 名引用原版类与成员，运行期只有一个规范宿主命名空间，
 * 所以这些引用**必须在装载期翻过去**。整体不通时，「全都不通」与「个别不通」的修法完全不同：
 * 前者说明这条路根本没接，后者说明表缺行。这个工具把两者分开数：
 *
 * <ul>
 *   <li>{@code xref.class.*}：类引用（类头、父类、接口、字段/方法描述符、指令里的 owner 与 type）；</li>
 *   <li>{@code xref.member.*}：成员引用（SRG 形状的 {@code m_…}/{@code f_…}，按 owner+name+描述符查表）；</li>
 *   <li>每一类都分三档：可翻 / 表里没有（{@code unmapped}）/ 翻了但宿主索引里没有（{@code absent}）。
 *       三档互斥且相加等于总数——不许把「没翻」折进「翻了」里。</li>
 * </ul>
 *
 * <h2>为什么它自己解析两张表</h2>
 *
 * <p>两份 tiny 的方向不同：{@code mojmap-intermediary} 是 mojmap→intermediary，
 * {@code mojmap-srg} 是 mojmap→srg（SRG 是制品里的写法，要反着查）。本工具只读这两份文本，
 * 不复用 {@link HostNameMappings}：那套 API 没有「srg→mojmap」这个方向，为它临时加一个反向工厂
 * 会让测量工具反过来改产品测的类。读数与产品路共用同一份表内容，判据（查得到 / 查不到）也同一份。
 *
 * <p>用法：
 * <pre>
 * XrefCoverageMain &lt;mojmap-intermediary.tiny&gt; &lt;mojmap-srg.tiny&gt; &lt;host-index.jar&gt; &lt;artifact.jar&gt;...
 * </pre>
 * 作为 classpath 使用时用 {@link HostClassIndex} 读索引 jar 的类集合（只读类名，不读成员）。
 */
public final class XrefCoverageMain {

    private static final String VANILLA_PACKAGE = "net/minecraft/";
    private static final String OBFUSCATED_CLASS = "class_";
    private static final String SRG_METHOD_PREFIX = "m_";
    private static final String SRG_FIELD_PREFIX = "f_";

    private XrefCoverageMain() {}

    public static void main(String[] args) throws IOException {
        if (args.length < 4) {
            PrintStream err = new PrintStream(System.err, true, StandardCharsets.UTF_8);
            err.println("用法: XrefCoverageMain <mojmap-intermediary.tiny> <mojmap-srg.tiny>"
                    + " <host-index.jar> <artifact.jar>…");
            System.exit(2);
            return;
        }
        Map<String, String> mojmapToIntermediary = classRows(Path.of(args[0]));
        MemberTable srgToMojmap = memberRows(Path.of(args[1]));
        Set<String> hostClasses = classNames(Path.of(args[2]));
        PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        out.println("host.index.classes=" + hostClasses.size());
        Counts total = new Counts();
        for (int index = 3; index < args.length; index++) {
            Path artifact = Path.of(args[index]);
            Counts per = measure(artifact, mojmapToIntermediary, srgToMojmap, hostClasses);
            total = total.plus(per);
            out.println("artifact " + artifact.getFileName()
                    + " class.refs=" + per.classRefs
                    + " class.translated=" + per.classTranslated
                    + " class.unmapped=" + per.classUnmapped.size()
                    + " class.absent=" + per.classAbsent.size()
                    + " member.refs=" + per.memberRefs
                    + " member.translated=" + per.memberTranslated
                    + " member.unmapped=" + per.memberUnmapped.size()
                    + " member.absent=" + per.memberAbsent.size());
            for (String name : per.sample(per.classUnmapped)) {
                out.println("  CLASS-UNMAPPED " + name);
            }
            for (String name : per.sample(per.classAbsent)) {
                out.println("  CLASS-ABSENT " + name);
            }
            for (String name : per.sample(per.memberUnmapped)) {
                out.println("  MEMBER-UNMAPPED " + name);
            }
            for (String name : per.sample(per.memberAbsent)) {
                out.println("  MEMBER-ABSENT " + name);
            }
        }
        out.println("total class.refs=" + total.classRefs
                + " translated=" + total.classTranslated
                + " unmapped=" + total.classUnmapped.size()
                + " absent=" + total.classAbsent.size());
        out.println("total member.refs=" + total.memberRefs
                + " translated=" + total.memberTranslated
                + " unmapped=" + total.memberUnmapped.size()
                + " absent=" + total.memberAbsent.size());
        if (!total.classUnmapped.isEmpty()) {
            out.println("total.class.unmapped.names=" + String.join(",", sorted(total.classUnmapped)));
        }
        if (!total.classAbsent.isEmpty()) {
            out.println("total.class.absent.names=" + String.join(",", sorted(total.classAbsent)));
        }
    }

    private static List<String> sorted(Set<String> names) {
        List<String> copy = new ArrayList<>(names);
        copy.sort(null);
        return copy;
    }

    /** 一件制品的计数。三档互斥：每条引用只进一个集合。 */
    private static final class Counts {
        int classRefs;
        int classTranslated;
        final Set<String> classUnmapped = new LinkedHashSet<>();
        final Set<String> classAbsent = new LinkedHashSet<>();
        int memberRefs;
        int memberTranslated;
        final Set<String> memberUnmapped = new LinkedHashSet<>();
        final Set<String> memberAbsent = new LinkedHashSet<>();

        List<String> sample(Set<String> names) {
            List<String> head = new ArrayList<>();
            for (String name : names) {
                if (head.size() >= 10) {
                    break;
                }
                head.add(name);
            }
            return head;
        }

        Counts plus(Counts other) {
            Counts sum = new Counts();
            sum.classRefs = classRefs + other.classRefs;
            sum.classTranslated = classTranslated + other.classTranslated;
            sum.classUnmapped.addAll(classUnmapped);
            sum.classUnmapped.addAll(other.classUnmapped);
            sum.classAbsent.addAll(classAbsent);
            sum.classAbsent.addAll(other.classAbsent);
            sum.memberRefs = memberRefs + other.memberRefs;
            sum.memberTranslated = memberTranslated + other.memberTranslated;
            sum.memberUnmapped.addAll(memberUnmapped);
            sum.memberUnmapped.addAll(other.memberUnmapped);
            sum.memberAbsent.addAll(memberAbsent);
            sum.memberAbsent.addAll(other.memberAbsent);
            return sum;
        }
    }

    private static Counts measure(
            Path artifact,
            Map<String, String> mojmapToIntermediary,
            MemberTable srgToMojmap,
            Set<String> hostClasses)
            throws IOException {
        Counts counts = new Counts();
        try (ZipFile zip = new ZipFile(artifact.toFile())) {
            List<? extends ZipEntry> entries = zip.stream()
                    .filter(entry -> !entry.isDirectory() && entry.getName().endsWith(".class"))
                    .toList();
            for (ZipEntry entry : entries) {
                byte[] bytes;
                try (InputStream input = zip.getInputStream(entry)) {
                    bytes = input.readAllBytes();
                }
                visit(bytes, mojmapToIntermediary, srgToMojmap, hostClasses, counts);
            }
        }
        return counts;
    }

    private static void visit(
            byte[] bytes,
            Map<String, String> mojmapToIntermediary,
            MemberTable srgToMojmap,
            Set<String> hostClasses,
            Counts counts) {
        ClassReader reader;
        try {
            reader = new ClassReader(bytes);
        } catch (RuntimeException malformed) {
            // 畸形类字节不是本次测量的问题，但那一条要自己说出来：静默少算会让分母变小、结论变好看。
            counts.classUnmapped.add("<malformed>:" + malformed.getClass().getSimpleName());
            return;
        }
        reader.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public void visit(
                    int version, int access, String name, String signature, String superName, String[] interfaces) {
                classRef(counts, name, mojmapToIntermediary, hostClasses);
                classRef(counts, superName, mojmapToIntermediary, hostClasses);
                if (interfaces != null) {
                    for (String iface : interfaces) {
                        classRef(counts, iface, mojmapToIntermediary, hostClasses);
                    }
                }
            }

            @Override
            public FieldVisitor visitField(
                    int access, String name, String descriptor, String signature, Object value) {
                descriptorRefs(counts, descriptor, mojmapToIntermediary, hostClasses);
                return null;
            }

            @Override
            public MethodVisitor visitMethod(
                    int access, String name, String descriptor, String signature, String[] exceptions) {
                descriptorRefs(counts, descriptor, mojmapToIntermediary, hostClasses);
                if (exceptions != null) {
                    for (String exception : exceptions) {
                        classRef(counts, exception, mojmapToIntermediary, hostClasses);
                    }
                }
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitTypeInsn(int opcode, String type) {
                        classRef(counts, type, mojmapToIntermediary, hostClasses);
                    }

                    @Override
                    public void visitFieldInsn(int opcode, String owner, String fieldName, String fieldDescriptor) {
                        classRef(counts, owner, mojmapToIntermediary, hostClasses);
                        descriptorRefs(counts, fieldDescriptor, mojmapToIntermediary, hostClasses);
                        memberRef(counts, owner, fieldName, fieldDescriptor, false,
                                mojmapToIntermediary, srgToMojmap, hostClasses);
                    }

                    @Override
                    public void visitMethodInsn(
                            int opcode, String owner, String methodName, String methodDescriptor, boolean isInterface) {
                        classRef(counts, owner, mojmapToIntermediary, hostClasses);
                        descriptorRefs(counts, methodDescriptor, mojmapToIntermediary, hostClasses);
                        memberRef(counts, owner, methodName, methodDescriptor, true,
                                mojmapToIntermediary, srgToMojmap, hostClasses);
                    }
                };
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
    }

    /** 类引用：只数「另一套命名空间的原版类」——intermediary 名与模组自己的类不进分母。 */
    private static void classRef(
            Counts counts, String internalName, Map<String, String> mojmapToIntermediary, Set<String> hostClasses) {
        if (internalName == null || internalName.startsWith("[")) {
            if (internalName != null && internalName.startsWith("[")) {
                descriptorRefs(counts, internalName, mojmapToIntermediary, hostClasses);
            }
            return;
        }
        if (!internalName.startsWith(VANILLA_PACKAGE) || internalName.contains(OBFUSCATED_CLASS)) {
            return;
        }
        counts.classRefs++;
        String target = mojmapToIntermediary.get(internalName);
        if (target == null) {
            counts.classUnmapped.add(internalName);
            return;
        }
        counts.classTranslated++;
        if (!hostClasses.contains(target)) {
            counts.classAbsent.add(target);
        }
    }

    private static void descriptorRefs(
            Counts counts, String descriptor, Map<String, String> mojmapToIntermediary, Set<String> hostClasses) {
        if (descriptor == null || descriptor.isEmpty()) {
            return;
        }
        try {
            Type type = Type.getType(descriptor);
            for (Type argument : type.getArgumentTypes()) {
                classRef(counts, argument.getInternalName(), mojmapToIntermediary, hostClasses);
            }
            if (type.getSort() == Type.OBJECT) {
                classRef(counts, type.getInternalName(), mojmapToIntermediary, hostClasses);
            } else if (type.getSort() == Type.ARRAY) {
                Type element = type;
                while (element.getSort() == Type.ARRAY) {
                    element = element.getElementType();
                }
                if (element.getSort() == Type.OBJECT) {
                    classRef(counts, element.getInternalName(), mojmapToIntermediary, hostClasses);
                }
            }
        } catch (RuntimeException malformed) {
            counts.classUnmapped.add("<descriptor>:" + descriptor);
        }
    }

    /**
     * 成员引用：只数 SRG 形状（{@code m_…}/{@code f_…}）且 owner 在原版包里的那些——
     * 制品的自有成员不需要翻，翻它们才是伪造。
     */
    private static void memberRef(
            Counts counts,
            String owner,
            String name,
            String descriptor,
            boolean method,
            Map<String, String> mojmapToIntermediary,
            MemberTable srgToMojmap,
            Set<String> hostClasses) {
        if (owner == null || !owner.startsWith(VANILLA_PACKAGE) || owner.contains(OBFUSCATED_CLASS)) {
            return;
        }
        boolean srgShaped = method ? name.startsWith(SRG_METHOD_PREFIX) : name.startsWith(SRG_FIELD_PREFIX);
        if (!srgShaped) {
            return;
        }
        counts.memberRefs++;
        String key = owner + "#" + name + (method ? descriptor : ":" + descriptor);
        String mojmapOwner = srgToMojmap.ownerOf(owner, name, descriptor, method);
        if (mojmapOwner == null) {
            counts.memberUnmapped.add(key);
            return;
        }
        String intermediaryOwner = mojmapToIntermediary.get(mojmapOwner);
        if (intermediaryOwner == null) {
            counts.memberUnmapped.add(key + " owner=" + mojmapOwner + " reason=owner-not-in-class-table");
            return;
        }
        counts.memberTranslated++;
        if (!hostClasses.contains(intermediaryOwner)) {
            counts.memberAbsent.add(intermediaryOwner + " <- " + key);
        }
    }

    /** {@code mojmap-intermediary} 的类行：mojmap 内部名 → intermediary 内部名。 */
    private static Map<String, String> classRows(Path tiny) throws IOException {
        Map<String, String> rows = new TreeMap<>();
        for (String line : Files.readAllLines(tiny, StandardCharsets.UTF_8)) {
            if (line.startsWith("c\t")) {
                String[] cells = line.split("\t", -1);
                if (cells.length >= 3) {
                    rows.put(cells[1], cells[2]);
                }
            }
        }
        if (rows.isEmpty()) {
            throw new IllegalStateException("类表里一条 c 行都没有: " + tiny);
        }
        return rows;
    }

    /**
     * {@code mojmap-srg} 的成员行：**(srg owner, srg 名, 描述符) → mojmap owner**。
     *
     * <p>制品里写的是 SRG 名，表里存的是 mojmap→srg，所以键要按 srg 那一列建。
     */
    private static MemberTable memberRows(Path tiny) throws IOException {
        Map<String, String> classes = new TreeMap<>();
        Map<String, String> keys = new LinkedHashMap<>();
        String mojmapOwner = null;
        for (String line : Files.readAllLines(tiny, StandardCharsets.UTF_8)) {
            if (line.startsWith("c\t")) {
                String[] cells = line.split("\t", -1);
                if (cells.length >= 3) {
                    String mojmapName = cells[1];
                    String srgName = cells[2];
                    classes.put(srgName, mojmapName);
                    mojmapOwner = mojmapName;
                }
                continue;
            }
            if (!line.startsWith("\t")) {
                continue;
            }
            String[] cells = line.substring(1).split("\t", -1);
            if (cells.length >= 5 && (cells[0].equals("m") || cells[0].equals("f")) && mojmapOwner != null) {
                boolean method = cells[0].equals("m");
                String descriptor = cells[1];
                String mojmapName = cells[2];
                String srgName = cells[3];
                keys.put(memberKey(mojmapOwner, srgName, descriptor, method), mojmapName);
            }
        }
        return new MemberTable(classes, keys);
    }

    private static String memberKey(String owner, String name, String descriptor, boolean method) {
        return owner + "#" + name + (method ? descriptor : ":" + descriptor);
    }

    /** srg→mojmap 的两层查表：先按 srg owner 找回 mojmap owner，再按成员的 srg 名查。 */
    private record MemberTable(Map<String, String> mojmapOwnerOfSrgOwner, Map<String, String> mojmapMemberOfSrgKey) {

        String ownerOf(String srgOwner, String srgName, String descriptor, boolean method) {
            String mojmapOwner = mojmapOwnerOfSrgOwner.get(srgOwner);
            if (mojmapOwner == null) {
                return null;
            }
            return mojmapMemberOfSrgKey.containsKey(memberKey(mojmapOwner, srgName, descriptor, method))
                    ? mojmapOwner
                    : null;
        }
    }

    /** 宿主索引 jar 里的类名集合（内部名，与 map 的键同一形态：查表不能一边斜杠一边点号）。 */
    private static Set<String> classNames(Path indexJar) throws IOException {
        Set<String> names = new LinkedHashSet<>();
        try (ZipFile zip = new ZipFile(indexJar.toFile())) {
            for (ZipEntry entry : zip.stream().toList()) {
                String name = entry.getName();
                if (!entry.isDirectory() && name.endsWith(".class")) {
                    names.add(name.substring(0, name.length() - ".class".length()));
                }
            }
        }
        return names;
    }
}
