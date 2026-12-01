package dev.unimute.preflight.host;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Forge patch 面差集：原版客户端 vs 打完二进制补丁的客户端，按类与成员三态出表。
 *
 * <p>为什么必须有它：Forge 的补丁会给原版类**加成员、改可见性**（`MinecraftServer#nextTickTime` 这类），
 * 模组按补丁后的签名写着，我们的垫片照原版写就没有那些成员。没有这张差集表，我们只能说
 * 「垫片缺成员是我们的债」，既没有总量，也分不清「我们没实现」和「这个成员根本不该存在」。
 *
 * <p>两侧命名空间不同：原版侧用的是 intermediary（{@code libs/minecraft-1.20.1-intermediary.jar}），
 * 补丁侧是安装器产出的**混淆名** jar，所以补丁侧的类名与描述符都要先按
 * official→intermediary 表投影，再按「名字 + 描述符」比较——只按名字比会撞上同描述符的重载。
 *
 * <p>产物按内容寻址（文件名带 sha8），旁边 {@code .properties} 写清两侧源的 sha、生成者类指纹、
 * 三态计数与跳过计数；跳过必须带原因，不许静默。
 */
public final class ForgePatchSurfaceMain {

    /**
     * 名字对照走过的档位。查不到就按原名放行会让差集里凭空多出「新增」——所以每一档都要计数，
     * 报表才能回答「这些新增里有多少其实是我们没对上」。
     */
    private enum Tier {
        /** 本类 + 描述符，精确命中：表里就是这个类声明的名字。 */
        SCOPED,
        /** 全表同名 + 描述符：继承来的成员挂在**声明者**名下，选择器给的是子类。 */
        GLOBAL_DESCRIPTOR,
        /** 全表同名且只有一个对照：唯一解。 */
        GLOBAL_NAME_ONLY,
        /** 没有对照。 */
        NONE
    }

    /**
     * 一侧的读法：原版侧按原样读（它本来就是 intermediary），补丁侧要投两跳。
     *
     * <p>用 {@code projecting} 这个原始布尔区分，而不是让三张表为 {@code null}——上一版用
     * {@code requireNonNull} 把 null 判据挪进构造器，结果原版侧一读就 NPE（本类当时根本跑不起来）：
     * 「这一侧不需要投影」和「表本该有却没有」是两件事，前者是正常形态，后者要炸。
     */
    private record Projection(
            boolean projecting, HostNameMappings toTarget, HostNameMappings memberNames, HostNameMappings toSrg) {

        static Projection raw() {
            return new Projection(false, null, null, null);
        }

        static Projection projecting(HostNameMappings toTarget, HostNameMappings memberNames, HostNameMappings toSrg) {
            return new Projection(
                    true,
                    java.util.Objects.requireNonNull(toTarget, "目标命名空间表不得为空（缺表就没有投影可言）"),
                    java.util.Objects.requireNonNull(memberNames, "成员表不得为空（缺表就分不清 identity 与没对上）"),
                    toSrg);
        }
    }

    private enum Kind {
        CLASS_ADDED,
        CLASS_REMOVED,
        CLASS_ACCESS_CHANGED,
        MEMBER_ADDED,
        MEMBER_REMOVED,
        MEMBER_ACCESS_CHANGED,
        MEMBER_UNRESOLVED
    }

    /** 一个成员：名字 + 描述符（两侧都投影到 intermediary 之后再比）。 */
    private record Member(String name, String descriptor, int access, String unresolvedReason) {}

    private record ClassFacts(String name, int access, String superName, Map<String, Member> members) {}

    /**
     * Forge 给原版成员分配的 SRG 名：{@code m_118228_} / {@code f_90981_}。
     *
     * <p>看到这个形态就不能再猜「原名就是目标名」：它天然属于「映射表本该有一行」的那一类。
     * 用字符判断而不是正则，只是为了让这段判据在读的时候一眼能看完。
     */
    private static boolean isSrgName(String name) {
        if (name.length() < 4 || (name.charAt(0) != 'm' && name.charAt(0) != 'f') || name.charAt(1) != '_') {
            return false;
        }
        if (name.charAt(name.length() - 1) != '_') {
            return false;
        }
        for (int index = 2; index < name.length() - 1; index++) {
            if (!Character.isDigit(name.charAt(index))) {
                return false;
            }
        }
        return true;
    }

    /** Forge 给原版成员分配的 SRG 名：`m_118228_` / `f_90981_`。看到它就不能再猜「原名就是目标名」。 */

    private ForgePatchSurfaceMain() {}

    public static void main(String[] args) throws IOException {
        Map<String, String> options = options(args);
        Path vanillaJar = Path.of(single(options, "vanilla"));
        Path patchedJar = Path.of(single(options, "patched"));
        Path mappings = Path.of(single(options, "mappings"));
        boolean partial = options.getOrDefault("mode", "partial").equals("partial");
        Path out = Path.of(single(options, "out"));

        HostNameMappings toIntermediary = HostNameMappings.fromTinyV2("intermediary", mappings);
        // 补丁 jar 的类名是 mojmap、成员名是 SRG（实测 `Minecraft` 里是 `f_90981_` 这类），
        // 所以类与描述符走 mojmap→intermediary，成员名还要再走一跳 SRG→intermediary。
        // 只给一张表 = 九成成员按原名放行，差集看起来「全加全删」。
        HostNameMappings memberNames = options.containsKey("member-mappings")
                ? HostNameMappings.fromTinyV2("intermediary", Path.of(single(options, "member-mappings")))
                : null;
        // SRG 表里成员描述符用的是 SRG 自己的类名（`Lnet/minecraft/src/C_3391_;`，不是 mojmap），
        // 所以按成员名查之前还要把 owner 与描述符先投到 SRG——这三跳缺一跳就全落空（实测 Optional.empty）。
        HostNameMappings toSrg = options.containsKey("to-srg")
                ? HostNameMappings.fromTinyV2("srg", Path.of(single(options, "to-srg")))
                : null;

        Map<String, ClassFacts> vanilla = read(vanillaJar, Projection.raw(), null, null);
        int[] unmappedMembers = new int[1];
        int[] tiers = new int[Tier.values().length];
        Map<String, ClassFacts> patched = read(
                patchedJar, Projection.projecting(toIntermediary, memberNames, toSrg), unmappedMembers, tiers);

        TreeSet<String> skipped = new TreeSet<>();
        TreeSet<String> forgeOwn = new TreeSet<>();
        for (String name : patched.keySet()) {
            if (vanilla.containsKey(name)) {
                continue;
            }
            if (toIntermediary.covers(name)) {
                continue;
            }
            // 补丁 jar 是个子集：里面既有「补丁改过的原版类」，也有 Forge 自己的 API 类。
            // 后者（net/minecraftforge/**）不是 patch 面，单列一桶，不许混进「新增类」。
            (name.startsWith("net/minecraftforge/") || name.startsWith("net/neoforged/")
                            ? forgeOwn
                            : skipped)
                    .add(name);
        }

        TreeMap<String, List<String>> rows = new TreeMap<>();
        int classAdded = 0;
        int classRemoved = 0;
        int classAccess = 0;
        int memberAdded = 0;
        int memberRemoved = 0;
        int memberAccess = 0;
        int memberCompared = 0;
        int memberUnresolved = 0;

        for (ClassFacts patchedFacts : patched.values()) {
            ClassFacts original = vanilla.get(patchedFacts.name());
            if (original == null) {
                if (skipped.contains(patchedFacts.name()) || forgeOwn.contains(patchedFacts.name())) {
                    continue;
                }
                rows.computeIfAbsent(patchedFacts.name(), ignored -> new ArrayList<>())
                        .add(row(Kind.CLASS_ADDED, patchedFacts.name(), "", "", "", patchedFacts.access(), ""));
                classAdded++;
                continue;
            }
            List<String> classRows = new ArrayList<>();
            if (original.access() != patchedFacts.access()) {
                classRows.add(row(
                        Kind.CLASS_ACCESS_CHANGED,
                        patchedFacts.name(),
                        "",
                        "",
                        "",
                        original.access(),
                        Integer.toString(patchedFacts.access())));
                classAccess++;
            }
            for (Member member : patchedFacts.members().values()) {
                if (member.unresolvedReason() != null) {
                    // 名字没投影成功就不能当成「补丁新增」——那是我们自己没对上，不许算进差集。
                    classRows.add(row(
                            Kind.MEMBER_UNRESOLVED,
                            patchedFacts.name(),
                            member.name(),
                            member.descriptor(),
                            member.unresolvedReason(),
                            0,
                            Integer.toString(member.access())));
                    memberUnresolved++;
                    continue;
                }
                Member before = original.members().get(member.name() + member.descriptor());
                if (before == null) {
                    classRows.add(row(
                            Kind.MEMBER_ADDED,
                            patchedFacts.name(),
                            member.name(),
                            member.descriptor(),
                            "",
                            0,
                            Integer.toString(member.access())));
                    memberAdded++;
                    continue;
                }
                memberCompared++;
                if (before.access() != member.access()) {
                    classRows.add(row(
                            Kind.MEMBER_ACCESS_CHANGED,
                            patchedFacts.name(),
                            member.name(),
                            member.descriptor(),
                            "",
                            before.access(),
                            Integer.toString(member.access())));
                    memberAccess++;
                }
            }
            for (Member member : original.members().values()) {
                if (partial) {
                    // 子集 jar 里「没有」不等于「被删」——这条判据只有在拿到完整 patched jar 时才成立。
                    continue;
                }
                if (!patchedFacts.members().containsKey(member.name() + member.descriptor())) {
                    classRows.add(row(
                            Kind.MEMBER_REMOVED,
                            patchedFacts.name(),
                            member.name(),
                            member.descriptor(),
                            "",
                            member.access(),
                            ""));
                    memberRemoved++;
                }
            }
            if (!classRows.isEmpty()) {
                rows.put(patchedFacts.name(), classRows);
            }
        }
        for (ClassFacts original : vanilla.values()) {
            if (partial) {
                break;
            }
            if (!patched.containsKey(original.name())) {
                rows.computeIfAbsent(original.name(), ignored -> new ArrayList<>())
                        .add(row(Kind.CLASS_REMOVED, original.name(), "", "", "", original.access(), ""));
                classRemoved++;
            }
        }

        StringBuilder text = new StringBuilder(
                "# forge patch surface: vanilla vs patched\n"
                        + "# columns: kind\tclass\tmember\tdescriptor\tnote\tvanillaAccess\tpatchedAccess\n");
        int written = 0;
        for (Map.Entry<String, List<String>> entry : rows.entrySet()) {
            entry.getValue().sort(String::compareTo);
            for (String line : entry.getValue()) {
                text.append(line).append('\n');
                written++;
            }
        }
        byte[] bytes = text.toString().getBytes(StandardCharsets.UTF_8);
        String sha = sha256(bytes);
        Files.createDirectories(out);
        Path table = out.resolve("forge-47.4.28-surface-" + sha.substring(0, 8) + ".tsv");
        Files.write(table, bytes);

        int classesChanged = classAccess + countClassesWithMemberChanges(rows);
        String provenance = String.join(
                "\n",
                "surface=" + table.getFileName(),
                "surface.sha256=" + sha,
                "format=tsv",
                "columns=kind,class,member,descriptor,note,vanillaAccess,patchedAccess",
                "access.encoding=asm-opcodes-decimal",
                "namespace=intermediary",
                "source.vanilla.name=" + vanillaJar.getFileName(),
                "source.vanilla.sha256=" + sha256(Files.readAllBytes(vanillaJar)),
                "source.vanilla.classes=" + vanilla.size(),
                "source.patched.name=" + patchedJar.getFileName(),
                "source.patched.sha256=" + sha256(Files.readAllBytes(patchedJar)),
                "source.patched.classes=" + patched.size(),
                "source.patched.namespace=official->intermediary",
                "source.mappings.name=" + mappings.getFileName(),
                "source.mappings.sha256=" + sha256(Files.readAllBytes(mappings)),
                "source.to.srg=" + (options.containsKey("to-srg") ? options.get("to-srg") : "none"),
                "source.member.mappings=" + (options.containsKey("member-mappings")
                        ? options.get("member-mappings") + " (sha256="
                                + sha256(Files.readAllBytes(Path.of(single(options, "member-mappings")))) + ")"
                        : "none（成员名按原名比）"),
                "generator=" + ForgePatchSurfaceMain.class.getName(),
                "generator.class.sha256=" + generatorSha(),
                "surface.classes.added=" + classAdded,
                "surface.classes.removed=" + classRemoved,
                "surface.classes.access.changed=" + classAccess,
                "surface.classes.changed=" + classesChanged,
                "surface.members.added=" + memberAdded,
                "surface.members.removed=" + memberRemoved,
                "surface.members.access.changed=" + memberAccess,
                "surface.members.compared=" + memberCompared,
                // 表里每一行都是**差集**：两侧都有且 access 相同的成员是 identity，不出行。
                // 不把这个数写出来，读的人只能看到「表小了」，分不清「少了」与「本来就不该有」。
                "surface.members.identity=" + (memberCompared - memberAccess),
                "surface.row.rule=只出一行差集：identity（原版已有且 access 相同）不出行，计数见 surface.members.identity；"
                        + "未解析的行整条列出并带原因；不存在第三种静默丢弃",
                "surface.members.unresolved.name=" + memberUnresolved,
                "surface.rows=" + written,
                "surface.members.unmapped.names=" + unmappedMembers[0],
                "surface.members.resolved.scoped=" + tiers[Tier.SCOPED.ordinal()],
                "surface.members.resolved.global.descriptor=" + tiers[Tier.GLOBAL_DESCRIPTOR.ordinal()],
                "surface.members.resolved.global.name.only=" + tiers[Tier.GLOBAL_NAME_ONLY.ordinal()],
                "surface.mode=" + (partial ? "patch-subset" : "full"),
                "surface.forge.own.classes=" + forgeOwn.size(),
                "surface.not.compared=" + (partial ? "removed 类与成员在子集模式下不比" : "none"),
                "surface.skipped=" + skipped.size(),
                "skipped.reason=" + (skipped.isEmpty() ? "none" : "补丁侧的类名投影不成 intermediary（无对照）"),
                "");
        Path properties = out.resolve(table.getFileName().toString().replace(".tsv", ".properties"));
        ProvenancePaths.requireNoAbsolutePaths(provenance, properties.getFileName().toString());
        Files.write(properties, provenance.getBytes(StandardCharsets.UTF_8));

        System.out.println("surface resolved scoped=" + tiers[Tier.SCOPED.ordinal()]
                + " globalDesc=" + tiers[Tier.GLOBAL_DESCRIPTOR.ordinal()]
                + " globalNameOnly=" + tiers[Tier.GLOBAL_NAME_ONLY.ordinal()]);
        System.out.println("surface classes+" + classAdded + " members+" + memberAdded + " unresolved=" + memberUnresolved
                + " changed=" + classesChanged
                + " removed=" + (classRemoved + memberRemoved) + " skipped=" + skipped.size()
                + " reasons:" + (skipped.isEmpty() ? "none" : "unmapped-class-name"));
        for (String line : provenance.split("\n")) {
            if (!line.isBlank()) {
                System.out.println("  " + line);
            }
        }
        System.out.println("surface " + table);
        System.out.println("properties " + properties);
    }

    private static int countClassesWithMemberChanges(TreeMap<String, List<String>> rows) {
        int count = 0;
        for (List<String> classRows : rows.values()) {
            for (String line : classRows) {
                if (!line.startsWith("CLASS_")) {
                    count++;
                    break;
                }
            }
        }
        return count;
    }

    private static String row(
            Kind kind, String owner, String member, String descriptor, String note, int vanilla, String patched) {
        return kind + "\t" + owner + "\t" + member + "\t" + descriptor + "\t" + note + "\t" + vanilla + "\t" + patched;
    }

    /**
     * 读一个 jar 的类事实。
     *
     * @param toTarget 为 {@code null} 时按原样读（原版侧已经是 intermediary）；否则把类名与描述符投影到目标命名空间
     */
    private static Map<String, ClassFacts> read(
            Path jar,
            Projection projection,
            int[] unmappedOut,
            int[] tierOut)
            throws IOException {
        Map<String, ClassFacts> classes = new TreeMap<>();
        int unmapped = 0;
        int skippedEntries = 0;
        int skippedFacts = 0;
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (!entry.getName().endsWith(".class")) {
                    skippedEntries++;
                    continue;
                }
                byte[] bytes = zip.getInputStream(entry).readAllBytes();
                Collector collector = new Collector(projection, tierOut);
                new ClassReader(bytes).accept(
                        collector,
                        ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
                ClassFacts facts = collector.facts();
                if (facts != null) {
                    classes.put(facts.name(), facts);
                } else {
                    skippedFacts++;
                }
                unmapped += collector.unmappedMembers();
            }
        }
        if (unmappedOut != null) {
            unmappedOut[0] = unmapped;
        }
        System.out.println("read " + jar.getFileName() + ": classes=" + classes.size()
                + " skipped=" + (skippedEntries + skippedFacts) + " reasons:not-a-class=" + skippedEntries
                + ",no-class-facts=" + skippedFacts);
        return classes;
    }

    private static final class Collector extends ClassVisitor {
        private final boolean projecting;
        private final HostNameMappings toTarget;
        private final HostNameMappings memberNames;
        private final HostNameMappings toSrg;
        private final int[] tierOut;
        private String rawName;
        private String name;
        private int access;
        private String superName;
        private final Map<String, Member> members = new TreeMap<>();
        private int unmappedMembers;

        Collector(Projection projection, int[] tierOut) {
            super(Opcodes.ASM9);
            this.projecting = projection.projecting();
            this.toTarget = projection.toTarget();
            this.memberNames = projection.memberNames();
            this.toSrg = projection.toSrg();
            this.tierOut = tierOut;
        }

        @Override
        public void visit(int version, int access, String name, String signature, String superName, String[] interfaces) {
            this.rawName = name;
            this.name = project(name);
            this.access = access;
            this.superName = superName == null ? null : project(superName);
        }

        @Override
        public FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
            add(name, descriptor, access, HostNameMappings.MemberKind.FIELD);
            return null;
        }

        @Override
        public MethodVisitor visitMethod(
                int access, String name, String descriptor, String signature, String[] exceptions) {
            add(name, descriptor, access, HostNameMappings.MemberKind.METHOD);
            return null;
        }

        private void add(String name, String descriptor, int access, HostNameMappings.MemberKind kind) {
            String reason = unresolvedReason(name, descriptor, kind);
            String projected = projectMember(name, descriptor, kind);
            String projectedDescriptor = project(descriptor);
            members.put(projected + projectedDescriptor, new Member(projected, projectedDescriptor, access, reason));
        }

        /**
         * 名字投影失败时，说清缺的是哪一跳、缺哪张表——这一栏不进差集，但必须能回答
         * 「这些里面有没有真的新增成员藏在里面」。
         */
        private String unresolvedReason(String name, String descriptor, HostNameMappings.MemberKind kind) {
            if (name.startsWith("<")) {
                // `<init>` / `<clinit>` 在上游成员表里没有行，这不是「没对上」。
                return null;
            }
            if (!projecting) {
                // 原版侧本来就是目标命名空间，没有「对不上」这回事。
                return null;
            }
            if (toSrg != null && !toSrg.covers(rawName)) {
                return "owner-not-in-mojmap-srg";
            }
            // owner 必须先投到成员表的源命名空间再查行数：`srg-intermediary` 的键是 SRG 类名，
            // 拿 mojmap 原名去数永远得 0，于是每个类都被判成 identity、差集里凭空多出几千条「新增」。
            String ownerKey = toSrg == null ? rawName : toSrg.classNameOrSame(rawName);
            String descriptorKey = toSrg == null ? descriptor : toSrg.remapDescriptor(descriptor);
            if (memberNames.memberRowCount(ownerKey) == 0) {
                // 这个类在成员表里一条行都没有 ⇒ 上游没改过它的成员名 ⇒ 原名就是目标名。
                // 这是 identity，不是「我们没对上」：`com/mojang/blaze3d/**` 整包都是这个形态。
                //
                // 但 identity 只对**非 SRG 名**成立：`m_118228_` / `f_90981_` 是 Forge 给原版成员起的
                // SRG 名，它天然属于「本该有行」的那一类。表里没行时不能推成 identity——上一版这么推，
                // 差集里凭空多出 160 条「新增」（实测 added 91→251，全是桥接/合成成员）。
                return isSrgName(name)
                        ? "srg-name-without-intermediary-row（SRG 名却查不到行：桥接/合成成员，计入我方缺口）"
                        : null;
            }
            if (resolve(name, descriptor, kind) != Tier.NONE) {
                return null;
            }
            if (ambiguousGlobally(name, kind)) {
                return "name-ambiguous-globally（全表同名多个对照，不猜：放大 owner 范围会让注入落错成员）";
            }
            if (toSrg != null && descriptorTypesUncovered(descriptor)) {
                return "descriptor-type-not-in-mojmap-srg";
            }
            return "name-not-in-srg（SRG 只登记原版成员，所以这一档只能是补丁自己加的名字）";
        }

        private boolean descriptorTypesUncovered(String descriptor) {
            int index = 0;
            while (index < descriptor.length()) {
                char c = descriptor.charAt(index);
                if (c == 'L') {
                    int end = descriptor.indexOf(';', index);
                    if (end < 0) {
                        return true;
                    }
                    if (!toSrg.covers(descriptor.substring(index + 1, end))) {
                        return true;
                    }
                    index = end + 1;
                    continue;
                }
                index++;
            }
            return false;
        }

        private java.util.Optional<String> lookup(String name, String descriptor, HostNameMappings.MemberKind kind) {
            if (!projecting) {
                return java.util.Optional.empty();
            }
            HostNameMappings table = memberNames;
            String ownerKey = toSrg == null ? rawName : toSrg.classNameOrSame(rawName);
            String descriptorKey = toSrg == null ? descriptor : toSrg.remapDescriptor(descriptor);
            java.util.Optional<String> scoped = table.mappedMember(ownerKey, name, descriptorKey, kind);
            if (scoped.isPresent()) {
                return scoped;
            }
            java.util.Optional<String> globalDescriptor = table.mappedMemberGlobally(name, descriptorKey, kind);
            if (globalDescriptor.isPresent()) {
                return globalDescriptor;
            }
            java.util.List<String> byName = table.mappedMembersGlobally(name, kind);
            return byName.size() == 1 ? java.util.Optional.of(byName.get(0)) : java.util.Optional.empty();
        }

        private Tier tierOf(String name, String descriptor, HostNameMappings.MemberKind kind) {
            if (!projecting) {
                return Tier.NONE;
            }
            HostNameMappings table = memberNames;
            String ownerKey = toSrg == null ? rawName : toSrg.classNameOrSame(rawName);
            String descriptorKey = toSrg == null ? descriptor : toSrg.remapDescriptor(descriptor);
            if (table.mappedMember(ownerKey, name, descriptorKey, kind).isPresent()) {
                return Tier.SCOPED;
            }
            if (table.mappedMemberGlobally(name, descriptorKey, kind).isPresent()) {
                return Tier.GLOBAL_DESCRIPTOR;
            }
            return table.mappedMembersGlobally(name, kind).size() == 1 ? Tier.GLOBAL_NAME_ONLY : Tier.NONE;
        }

        private Tier resolve(String name, String descriptor, HostNameMappings.MemberKind kind) {
            Tier tier = tierOf(name, descriptor, kind);
            if (tier != Tier.NONE && tierOut != null) {
                tierOut[tier.ordinal()]++;
            }
            return tier;
        }

        private boolean ambiguousGlobally(String name, HostNameMappings.MemberKind kind) {
            return projecting && memberNames.mappedMembersGlobally(name, kind).size() > 1;
        }

        /**
         * 成员名也要投影：混淆侧的方法名是 {@code a}/{@code b} 这种，只投影描述符等于什么都没对齐。
         * 查不到对照就按原名放行并计数——静默按原名放行正是「两侧都对不上而看起来都对」的来源。
         */
        private String projectMember(String name, String descriptor, HostNameMappings.MemberKind kind) {
            if (!projecting || name.startsWith("<")) {
                return name;
            }
            java.util.Optional<String> mapped = lookup(name, descriptor, kind);
            if (mapped.isEmpty()) {
                unmappedMembers++;
                return name;
            }
            return mapped.get();
        }

        ClassFacts facts() {
            return name == null ? null : new ClassFacts(name, access, superName, members);
        }

        int unmappedMembers() {
            return unmappedMembers;
        }

        private String project(String text) {
            if (!projecting) {
                return text;
            }
            return text.startsWith("(") || text.startsWith("L") || text.contains(";")
                    ? toTarget.remapDescriptor(text)
                    : toTarget.classNameOrSame(text);
        }
    }

    private static Map<String, String> options(String[] args) {
        Map<String, String> parsed = new TreeMap<>();
        String key = null;
        for (String argument : args) {
            if (argument.startsWith("--")) {
                key = argument.substring(2).toLowerCase(Locale.ROOT);
                continue;
            }
            if (key == null) {
                throw new IllegalArgumentException("参数 " + argument + " 前面没有 --键");
            }
            if (parsed.put(key, argument) != null) {
                throw new IllegalArgumentException("--" + key + " 给了不止一次");
            }
        }
        return parsed;
    }

    private static String single(Map<String, String> options, String key) {
        String value = options.get(key);
        if (value == null) {
            throw new IllegalArgumentException("--" + key + " 必须给");
        }
        return value;
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException missing) {
            throw new IllegalStateException("JVM 没有 SHA-256，产物无法按内容寻址", missing);
        }
    }

    /** 生成者本体的指纹：消费方据此分辨「这张表是这一版生成器产的吗」。 */
    private static String generatorSha() throws IOException {
        String resource = ForgePatchSurfaceMain.class.getSimpleName() + ".class";
        java.net.URL location = ForgePatchSurfaceMain.class.getResource(resource);
        if (location == null) {
            throw new IllegalStateException("拿不到 " + resource + " 的位置，生成者指纹无从算起");
        }
        if (!"file".equals(location.getProtocol())) {
            throw new IllegalStateException("生成器类文件不在文件系统上（" + location + "），指纹算不了");
        }
        try {
            return sha256(Files.readAllBytes(Path.of(location.toURI())));
        } catch (java.net.URISyntaxException broken) {
            throw new IllegalStateException("生成器类文件位置不是合法 URI: " + location, broken);
        }
    }
}
