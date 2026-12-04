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
 *   <li>读不出来的那一格（不是 class 文件、ASM 拒收、畸形描述符）不进上面任何一档，单列
 *       {@code UNREAD <artifact>!/<entry> reason=…}，并让整次测量以 {@code exit 1} 收尾。
 *       「没读到」与「读到了、表里没有」是两种事实：把它们并成一个数，分母会变小、结论会变好看，
 *       而缺口是我们的视野缺口，不是制品的。</li>
 * </ul>
 *
 * <h2>{@link #measure} 里那些检查为什么一个都不能省</h2>
 *
 * <p>两个实测形态，都是「测量看起来完整、其实不完整」——覆盖率工具最赔不起的错法，所以写在代码旁边：
 *
 * <ol>
 *   <li><b>截断描述符 {@code (I}</b>。逐字符跳过的扫描要跳到串尾就返回，既不要求配对的 {@code )}，
 *       也不要求返回类型，于是 {@code unread} 空着、打出 {@code VERDICT COMPLETE}、退出码 0。
 *       现在按游标解析：字段描述符必须整串消费完，方法描述符必须 {@code (…)返回}，
 *       {@code V} 只许出现在返回位，{@code [} 后面必须有元素类型；任一条不成立就 {@link #refuse}。</li>
 *   <li><b>常量池索引 0</b>。它能从 ASM 手里换回一个 {@code null} 类名或 {@code null} 描述符。
 *       合法的 {@code null} 只有一处——类头上省略的父类（{@code java/lang/Object}），那一路由
 *       {@code visit} 自己数 {@code class.no-super}；其余位置的 {@code null} 与空描述符一律 {@link #refuse}，
 *       否则一件畸形制品会以「没有父类 / 没有引用可数」的样子混进合法数字。</li>
 *   <li><b>只有四个字节 {@code CAFEBABE} 的条目</b>。魔数检查放它过去，而 {@code ClassReader} 在
 *       <em>构造期</em>就因为越界抛 {@link ArrayIndexOutOfBoundsException}——不是
 *       {@link IllegalArgumentException}，旧写法只收后者，异常会穿出 {@code measure}，
 *       连这件制品的 {@code UNREAD} 记录都留不下。构造与 {@code accept} 两处都要收
 *       {@link RuntimeException} 并 {@link #refuse}：{@code reason=class-parse:} 与 {@code class-visit:}。</li>
 * </ol>
 *
 * <p>推论：这个类里每一处 {@code catch} 都只许通向 unread，不许就地 return 一个「还行」的结果；
 * 每一处提前返回都要么带一条 unread，要么是判据本身定义的范围（例如模组自有类不进分母）。</p>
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
            err.println("REFUSED/USAGE: 至少需要 4 个参数 —— 用法: XrefCoverageMain"
                    + " <mojmap-intermediary.tiny> <mojmap-srg.tiny> <host-index.jar> <artifact.jar>…");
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
                    + " member.absent=" + per.memberAbsent.size()
                    + " class.no-super=" + per.classWithoutSuper
                    + " unread=" + per.unread.size());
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
            for (String unread : sortedList(per.unread)) {
                out.println("  UNREAD " + unread);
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
        out.println("total unread=" + total.unread.size());
        for (String unread : sortedList(total.unread)) {
            out.println("  UNREAD " + unread);
        }
        if (total.unread.isEmpty()) {
            out.println("VERDICT COMPLETE unread=0");
        } else {
            out.println("VERDICT INCOMPLETE unread=" + total.unread.size()
                    + "——上面每一格都没读到，三档的数字不含它们，这份覆盖率不能当结论用");
            System.exit(1);
        }
    }

    private static List<String> sorted(Set<String> names) {
        List<String> copy = new ArrayList<>(names);
        copy.sort(null);
        return copy;
    }

    private static List<String> sortedList(List<String> names) {
        List<String> copy = new ArrayList<>(names);
        copy.sort(null);
        return copy;
    }

    /** 一件制品的计数。三档互斥：每条引用只进一个集合；{@code unread} 与三档并列，不参与它们的和。 */
    private static final class Counts {
        int classRefs;
        int classTranslated;
        final Set<String> classUnmapped = new LinkedHashSet<>();
        final Set<String> classAbsent = new LinkedHashSet<>();
        /** 类头没有父类的那些（JVM 里只有 {@code java/lang/Object} 是这个形态），单列以便与「漏读 super」分辨。 */
        int classWithoutSuper;

        int memberRefs;
        int memberTranslated;
        final Set<String> memberUnmapped = new LinkedHashSet<>();
        final Set<String> memberAbsent = new LinkedHashSet<>();
        /** 读不出来的格子，形态 {@code <artifact>!/<entry> reason=…}。非空即整次测量不完整。 */
        final List<String> unread = new ArrayList<>();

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
            sum.classWithoutSuper = classWithoutSuper + other.classWithoutSuper;
            sum.unread.addAll(unread);
            sum.unread.addAll(other.unread);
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
                visit(bytes, artifact.getFileName() + "!/" + entry.getName(),
                        mojmapToIntermediary, srgToMojmap, hostClasses, counts);
            }
        }
        return counts;
    }

    private static void visit(
            byte[] bytes,
            String subject,
            Map<String, String> mojmapToIntermediary,
            MemberTable srgToMojmap,
            Set<String> hostClasses,
            Counts counts) {
        if (!hasClassMagic(bytes)) {
            refuse(counts, subject, "not-a-class-file");
            return;
        }
        ClassReader reader;
        try {
            reader = new ClassReader(bytes);
        } catch (RuntimeException malformed) {
            // 只有四个字节 CAFEBABE 的条目过得了魔数这一关，ClassReader 仍在构造期越界（不是
            // IllegalArgumentException）。它和其它「读不出来」一格一样进 unread：整次测量因此不完整。
            refuse(counts, subject, "class-parse:" + malformed.getClass().getSimpleName());
            return;
        }
        try {
            reader.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public void visit(
                    int version, int access, String name, String signature, String superName, String[] interfaces) {
                classRef(counts, subject, name, mojmapToIntermediary, hostClasses);
                if (superName == null) {
                    // 省略父类只有两处合法：java/lang/Object 自己，和 module-info（super_class 恒为 0）。
                    // 其它类 head 上出现 0 号常量池索引是畸形——记 unread，不许混进「本来没有父类」。
                    if ("java/lang/Object".equals(name) || "module-info".equals(name)) {
                        counts.classWithoutSuper++;
                    } else {
                        refuse(counts, subject, "null-super-name");
                    }
                } else {
                    classRef(counts, subject, superName, mojmapToIntermediary, hostClasses);
                }
                if (interfaces != null) {
                    for (String iface : interfaces) {
                        classRef(counts, subject, iface, mojmapToIntermediary, hostClasses);
                    }
                }
            }

            @Override
            public FieldVisitor visitField(
                    int access, String name, String descriptor, String signature, Object value) {
                descriptorRefs(counts, subject, descriptor, mojmapToIntermediary, hostClasses);
                return null;
            }

            @Override
            public MethodVisitor visitMethod(
                    int access, String name, String descriptor, String signature, String[] exceptions) {
                descriptorRefs(counts, subject, descriptor, mojmapToIntermediary, hostClasses);
                if (exceptions != null) {
                    for (String exception : exceptions) {
                        classRef(counts, subject, exception, mojmapToIntermediary, hostClasses);
                    }
                }
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitTypeInsn(int opcode, String type) {
                        classRef(counts, subject, type, mojmapToIntermediary, hostClasses);
                    }

                    @Override
                    public void visitFieldInsn(int opcode, String owner, String fieldName, String fieldDescriptor) {
                        classRef(counts, subject, owner, mojmapToIntermediary, hostClasses);
                        descriptorRefs(counts, subject, fieldDescriptor, mojmapToIntermediary, hostClasses);
                        memberRef(counts, owner, fieldName, fieldDescriptor, false,
                                mojmapToIntermediary, srgToMojmap, hostClasses);
                    }

                    @Override
                    public void visitMethodInsn(
                            int opcode, String owner, String methodName, String methodDescriptor, boolean isInterface) {
                        classRef(counts, subject, owner, mojmapToIntermediary, hostClasses);
                        descriptorRefs(counts, subject, methodDescriptor, mojmapToIntermediary, hostClasses);
                        memberRef(counts, owner, methodName, methodDescriptor, true,
                                mojmapToIntermediary, srgToMojmap, hostClasses);
                    }
                };
            }
            }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        } catch (RuntimeException malformed) {
            // 头四字节对得上、正文被截断的类会在这里越界。前面已数进去的引用留在桶里，但整次测量
            // 带 exit 1 与非空 unread 收尾——「读了一半」不许冒充「读全了」。
            refuse(counts, subject, "class-visit:" + malformed.getClass().getSimpleName());
        }
    }

    /** 类引用：只数「另一套命名空间的原版类」——intermediary 名与模组自己的类不进分母。 */
    private static void classRef(
            Counts counts,
            String subject,
            String internalName,
            Map<String, String> mojmapToIntermediary,
            Set<String> hostClasses) {
        if (internalName == null) {
            // 常量池索引 0 会让 ASM 回 null。合法的 null 只有一处：类头上省略的父类（java/lang/Object），
            // 那一路由 visit 自己数 classWithoutSuper。其余位置的 null 是畸形，不许冒充「这个类没有父类」。
            refuse(counts, subject, "null-class-name");
            return;
        }
        if (internalName.isEmpty()) {
            // 空名不可能是 any 原版类的合法写法，也不会命中 VANILLA_PACKAGE——不在这里拦，它就被当
            // 「不在分母里」悄悄丢掉，与描述符里的 `L;` 同一个坑。
            refuse(counts, subject, "empty-class-name");
            return;
        }
        if (internalName.startsWith("[")) {
            descriptorRefs(counts, subject, internalName, mojmapToIntermediary, hostClasses);
            return;
        }
        if (internalName.startsWith(VANILLA_PACKAGE) && !internalName.contains(OBFUSCATED_CLASS)) {
            countVanillaClassRef(counts, internalName, mojmapToIntermediary, hostClasses);
        }
    }

    /** 一条原版类引用的三种结局：翻到了且在索引里 / 翻到了但索引里没有 / 表里没有这一行。 */
    private static void countVanillaClassRef(
            Counts counts, String internalName, Map<String, String> mojmapToIntermediary, Set<String> hostClasses) {
        counts.classRefs++;
        String target = mojmapToIntermediary.get(internalName);
        if (target != null) {
            counts.classTranslated++;
            if (!hostClasses.contains(target)) {
                counts.classAbsent.add(target);
            }
            return;
        }
        counts.classUnmapped.add(internalName);
    }

    private static void descriptorRefs(
            Counts counts,
            String subject,
            String descriptor,
            Map<String, String> mojmapToIntermediary,
            Set<String> hostClasses) {
        if (descriptor == null || descriptor.isEmpty()) {
            // 字段与方法都必然带描述符；缺席只可能是常量池坏了。记 unread，别当「没有引用可数」放过去。
            refuse(counts, subject, "descriptor-absent");
            return;
        }
        for (String objectName : objectNamesOf(counts, subject, descriptor)) {
            classRef(counts, subject, objectName, mojmapToIntermediary, hostClasses);
        }
    }

    /**
     * 描述符里的对象类型名（字段描述符与 {@code (…)返回} 方法描述符共用一份扫描）。
     *
     * <p>手写扫描而不用 {@code Type.getType}：后者对畸形描述符抛 {@link IllegalArgumentException}，
     * 而这个工具对「读不出来」只有一条出口——unread 桶。用 catch 兜住再往下走，等于把
     * 「这一格没读到」悄悄换成「这一格读到了、没问题」，正是这一栏要拦的形态。
     */
    private static List<String> objectNamesOf(Counts counts, String subject, String descriptor) {
        List<String> names = new ArrayList<>();
        int cursor = 0;
        if (descriptor.startsWith("(")) {
            cursor = 1;
            while (cursor < descriptor.length() && descriptor.charAt(cursor) != ')') {
                cursor = consumeType(counts, subject, descriptor, cursor, false, names);
            }
            if (cursor >= descriptor.length()) {
                refuse(counts, subject, "missing-parameter-close:" + descriptor);
                return names;
            }
            cursor++;
        }
        int end = consumeType(counts, subject, descriptor, cursor, descriptor.startsWith("("), names);
        if (end != descriptor.length()) {
            refuse(counts, subject, "trailing-bytes:" + descriptor);
        }
        return names;
    }

    /**
     * 读掉一个类型（可带若干 {@code [}），返回下一个位置；读不出来时记 unread 并返回串尾。
     *
     * <p>{@code allowVoid} 只在返回类型那一格为真：{@code V} 出现在形参或字段描述符里是畸形，
     * 而「整串必须被消费完」「{@code (} 必须有配对的 {@code )}」两条由调用方核对——
     * 少这两条，{@code (I} 这种截断描述符会被当成读全了，一份 INCOMPLETE 的测量就此冒充 COMPLETE。
     */
    private static int consumeType(
            Counts counts, String subject, String descriptor, int start, boolean allowVoid, List<String> names) {
        int cursor = start;
        while (cursor < descriptor.length() && descriptor.charAt(cursor) == '[') {
            cursor++;
        }
        if (cursor >= descriptor.length()) {
            refuse(counts, subject, "truncated-type:" + descriptor);
            return descriptor.length();
        }
        char cell = descriptor.charAt(cursor);
        if (cell == 'L') {
            int end = descriptor.indexOf(';', cursor);
            if (end < 0) {
                refuse(counts, subject, "unterminated-object:" + descriptor);
                return descriptor.length();
            }
            if (end == cursor + 1) {
                // `L;`：名字是空的，JVMS 不认。放进 names 只会被 classRef 当成「不在分母里」丢掉，
                // 于是又是一份「没读到却记成读全了」。
                refuse(counts, subject, "empty-object-name:" + descriptor);
                return descriptor.length();
            }
            names.add(descriptor.substring(cursor + 1, end));
            return end + 1;
        }
        // `V` 只在返回位合法，且不许带数组维度 —— `()[V` 是畸形，别让它整串走完还记成读全。
        if (isPrimitiveOrVoid(cell) && (cell != 'V' || (allowVoid && cursor == start))) {
            return cursor + 1;
        }
        refuse(counts, subject, "unexpected-char:" + cell + ":" + descriptor);
        return descriptor.length();
    }

    private static boolean isPrimitiveOrVoid(char cell) {
        return cell == 'B' || cell == 'C' || cell == 'D' || cell == 'F' || cell == 'I'
                || cell == 'J' || cell == 'S' || cell == 'Z' || cell == 'V';
    }

    /** class 文件头四字节 {@code 0xCAFEBABE}；不是它就根本不该交给 ClassReader。 */
    private static boolean hasClassMagic(byte[] bytes) {
        return bytes.length >= 4
                && bytes[0] == (byte) 0xCA
                && bytes[1] == (byte) 0xFE
                && bytes[2] == (byte) 0xBA
                && bytes[3] == (byte) 0xBE;
    }

    /**
     * 「这一格读不出来」的唯一出口：进 unread 桶，{@code main} 结束时印出来并以非零退出码收尾。
     *
     * <p>它不许把读不出来的东西写进 {@code unmapped}/{@code translated}——那两个桶说的是
     * 「读到了、判成什么」，混进去会让分母变小、结论变好看，而缺口是我们自己的视野问题。
     */
    private static void refuse(Counts counts, String subject, String reason) {
        counts.unread.add(subject + " reason=" + reason);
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
        boolean countedOwner = owner != null && owner.startsWith(VANILLA_PACKAGE) && !owner.contains(OBFUSCATED_CLASS);
        boolean srgShaped = method ? name.startsWith(SRG_METHOD_PREFIX) : name.startsWith(SRG_FIELD_PREFIX);
        if (!countedOwner || !srgShaped) {
            return;
        }
        counts.memberRefs++;
        String key = owner + "#" + name + (method ? descriptor : ":" + descriptor);
        String mojmapOwner = srgToMojmap.ownerOf(owner, name, descriptor, method);
        if (mojmapOwner == null) {
            counts.memberUnmapped.add(key + " reason=no-srg-row");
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
            boolean rowKnown = mojmapOwner != null
                    && mojmapMemberOfSrgKey.containsKey(memberKey(mojmapOwner, srgName, descriptor, method));
            return rowKnown ? mojmapOwner : null;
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
