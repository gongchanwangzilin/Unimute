package dev.unimute.host;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InnerClassNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * 生成「加宽后的编译视图」：把随加载器发布的 Forge AT 应用到原版索引 jar 上，只改访问标志，产出一份供
 * {@code build.gradle} 的 {@code compileOnly} 使用的 jar。
 *
 * <h2>它解决的是什么</h2>
 * 原版索引 jar 里有些类型的访问标志是包内可见，而 Forge 的 AT（我们原封不动捆着的那 457 条，例如
 * {@code forge-47.4.28.cfg:98} 把 {@code ParticleEngine$SpriteParticleRegistration} 放宽成 {@code public}）
 * 在**运行期**会把它们加宽。也就是说：**运行期是 public，编译面是包内可见**——源码里写不出那个类型，
 * 于是垫片要么缺一档、要么被迫用 {@code Object} 改描述符（后者会让模组按上游签名调用时仍然
 * {@code NoSuchMethodError}）。
 *
 * <p>正确做法是让**运行期与编译面消费同一份 AT、同一个函数**，而不是另写一份「加宽索引」——
 * 两份真相必然在某天分叉（L3 已经为这类事付过一次账）。
 *
 * <h2>不变式（生成时逐类校验，违反就抛）</h2>
 * <ol>
 *   <li><b>条目集合与顺序完全一致</b>：输出 jar 的条目列表与源 jar 逐个相同（副本条目按原顺序）；</li>
 *   <li><b>除访问标志外字节等价</b>：把两边的类模型里的 access 清零后重新序列化，字节必须逐字节相同——
 *       这条比「看起来一样」强：常量池、指令、注解、签名、帧，任何一项不同都会被它抓住；</li>
 *   <li><b>只放宽、不收紧</b>：每个被改的成员，新的可见性不低于原来的（AT 语义是 widening）；</li>
 *   <li>provenance：源 jar 与 AT 数据资产的 sha256 写进 {@value #PROVENANCE}，消费方可以核对。</li>
 * </ol>
 *
 * <h2>用法</h2>
 * <pre>
 * java -Dunimute.modMappings='mojmap-intermediary.tiny;srg-intermediary.tiny;mojmap-srg.tiny' \
 *      -cp … dev.unimute.host.CompileView \
 *      --source build/…/minecraft-1.20.1-intermediary.jar \
 *      --out    build/at-view/minecraft-1.20.1-intermediary-forge-widened.jar \
 *      --at     src/main/resources/dev/unimute/host/at/forge-47.4.28.cfg
 * </pre>
 *
 * <p>{@code --at} 是构建期必须给的那一项：构建用的 source set（例如 `atgen`）往往只编代码、不带
 * {@code src/main/resources}，靠 classpath 读 AT 会读到 0 条规则，于是产出与源 jar 逐字节相同——
 * 而它看起来完全正常。给了文件路径，「从哪儿读」就不再取决于打包形状。
 * 映射表也可以走 {@code --mappings}，等价于设那个系统属性（AT 的类名按 mojmap 写，必须翻到 intermediary 才能命中）。
 */
public final class CompileView {

    private static final String PROVENANCE = "META-INF/unimute-compile-view.properties";

    private CompileView() {}

    public static void main(String[] args) throws IOException {
        Path source = null;
        Path out = null;
        Path mappingsDir = null;
        Path atAsset = null;
        Path verify = null;
        for (int index = 0; index < args.length; index++) {
            String argument = args[index];
            String value = index + 1 < args.length ? args[index + 1] : "";
            switch (argument) {
                case "--source" -> {
                    source = Path.of(value);
                    index++;
                }
                case "--out" -> {
                    out = Path.of(value);
                    index++;
                }
                case "--mappings" -> {
                    System.setProperty(ModByteProjection.SETTING_PROPERTY, value);
                    index++;
                }
                case "--mappings-dir" -> {
                    mappingsDir = Path.of(value);
                    index++;
                }
                case "--at" -> {
                    atAsset = Path.of(value);
                    index++;
                }
                case "--verify" -> {
                    verify = Path.of(value);
                    index++;
                }
                default -> throw new IllegalArgumentException(
                        "未知参数: " + argument
                                + "（只接受 --source / --out / --mappings / --mappings-dir / --at / --verify）");
            }
        }
        if (verify != null) {
            verify(verify, source, atAsset);
            return;
        }
        if (source == null || out == null) {
            throw new IllegalArgumentException("用法: CompileView --source <原版索引 jar> --out <输出 jar>"
                    + " [--mappings <a;b;c> | --mappings-dir <目录>]；核对既有产物用 --verify <widened jar>");
        }
        if (System.getProperty(ModByteProjection.SETTING_PROPERTY) == null) {
            System.setProperty(ModByteProjection.SETTING_PROPERTY, mappingsFrom(mappingsDir));
        }
        Report report = generate(source, out, atAsset);
        System.out.println("compile-view out=" + out + " entries=" + report.entries() + " classes=" + report.classes()
                + " widened=" + report.widened() + " at-innerclasses=" + report.innerEntries() + " entries"
                + " at-skips=" + report.skippedClass() + "(类)/"
                + report.skippedMember() + "(成员)" + " rules-sources=" + report.ruleSources()
                + " source.sha256=" + report.sourceSha() + " at.sha256=" + report.rulesSha());
    }

    /**
     * 映射表从哪儿来：AT 文件的类名是 mojmap（{@code net.minecraft.client.particle.ParticleEngine}），
     * jar 里是 intermediary（{@code net/minecraft/class_702}），没有映射表就一条规则都命不中——
     * 产出的 jar 与源 jar 一模一样，而**它看起来完全正常**（条目数、类数都对，只有 {@code widened=0}）。
     * 所以这里缺失就带码拒，绝不静默产出「没加宽的加宽视图」。
     *
     * @param dir 显式目录（{@code --mappings-dir}）；{@code null} 时取系统属性 {@code unimute.mappingsDir}，
     *            再退到 {@code ~/.capy/work/host-jar/maps/derived}
     */
    private static String mappingsFrom(Path dir) throws IOException {
        Path resolved = dir;
        if (resolved == null) {
            String configured = System.getProperty("unimute.mappingsDir");
            resolved = configured == null
                    ? Path.of(System.getProperty("user.home"), ".capy", "work", "host-jar", "maps", "derived")
                    : Path.of(configured);
        }
        if (!Files.isDirectory(resolved)) {
            throw new IllegalStateException("COMPILE_VIEW_MAPPINGS_ABSENT: 映射表目录不存在 " + resolved
                    + "（AT 的类名是 mojmap、jar 里是 intermediary，没有映射表就一条规则都命不中；"
                    + "用 --mappings 或 --mappings-dir 指定）");
        }
        List<String> chosen = new ArrayList<>();
        for (String prefix : List.of("mojmap-intermediary-", "srg-intermediary-", "mojmap-srg-")) {
            List<Path> matches = new ArrayList<>();
            try (var listing = Files.list(resolved)) {
                for (Path candidate : (Iterable<Path>) listing::iterator) {
                    String name = candidate.getFileName().toString();
                    if (name.startsWith(prefix) && name.endsWith(".tiny")) {
                        matches.add(candidate);
                    }
                }
            }
            matches.sort(java.util.Comparator.comparing(Path::toString));
            if (matches.isEmpty()) {
                throw new IllegalStateException("COMPILE_VIEW_MAPPINGS_ABSENT: " + resolved + " 里没有 " + prefix
                        + "*.tiny —— 缺这一张表，AT 里那部分规则会整批命不中");
            }
            if (matches.size() > 1) {
                throw new IllegalStateException("COMPILE_VIEW_MAPPINGS_AMBIGUOUS: " + resolved + " 里有 " + matches.size()
                        + " 份 " + prefix + "*.tiny（" + matches + "）：映射表按内容寻址，"
                        + "「取最新那一份」在这个位置没有意义，请用 --mappings 明确指定");
            }
            chosen.add(matches.get(0).toString());
        }
        return String.join(java.io.File.pathSeparator, chosen);
    }

    /**
     * 核对一份既有产物：provenance 里的源 jar 与 AT 指纹必须与**现在**这一份对得上，且它确实加宽过。
     *
     * <p>为什么需要它：{@code build.gradle} 里那份 jar 是生成物，稍有 stale 就会让源码引用到一份旧的访问标志。
     * 这里不重新生成，只回答「它是不是由当前的源与 AT 产出、有没有真的加宽」——{@code widened=0} 是
     * 「AT 一条都没命中」的直接证据，那种产物必须拒，不能被当成合格的编译视图。
     */
    private static void verify(Path jar, Path source, Path atAsset) throws IOException {
        if (!Files.isRegularFile(jar)) {
            throw new IllegalStateException("COMPILE_VIEW_ABSENT: 找不到 " + jar);
        }
        java.util.Properties recorded = new java.util.Properties();
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            ZipEntry entry = zip.getEntry(PROVENANCE);
            if (entry == null) {
                throw new IllegalStateException("COMPILE_VIEW_UNPROVENANCED: " + jar + " 里没有 " + PROVENANCE
                        + "，它不是 CompileView 的产物");
            }
            try (InputStream input = zip.getInputStream(entry)) {
                recorded.load(new java.io.InputStreamReader(input, StandardCharsets.UTF_8));
            }
        }
        String atSha = AccessTransformers.bundledFingerprint(atAsset);
        if (!atSha.equals(recorded.getProperty("at.sha256"))) {
            throw new IllegalStateException("COMPILE_VIEW_STALE: " + jar + " 的 AT 指纹是 "
                    + recorded.getProperty("at.sha256") + "，现在是 " + atSha + "——AT 资产变了，重新生成");
        }
        if (source != null) {
            String sourceSha = sha256(source);
            if (!sourceSha.equals(recorded.getProperty("source.sha256"))) {
                throw new IllegalStateException("COMPILE_VIEW_STALE: " + jar + " 的源 jar 指纹是 "
                        + recorded.getProperty("source.sha256") + "，现在是 " + sourceSha + "——源 jar 变了，重新生成");
            }
        }
        int widened = Integer.parseInt(recorded.getProperty("classes.widened", "0"));
        if (widened == 0) {
            throw new IllegalStateException("COMPILE_VIEW_UNWIDENED: " + jar + " 的 classes.widened=0，"
                    + "说明生成时 AT 一条都没命中（通常是缺映射表）——它不能当编译视图用");
        }
        // 加宽只能是**超集**：AT 就语义而言只放宽访问位、不改成员集，补丁面只加成员、绝不减成员。
        // 少了成员的视图会让 javac 报 cannot find symbol，而那条错误看起来像「我们缺这个垫片」——
        // 于是修的人去改垫片，真正的原因（视图丢了成员）永远没人查。这条判据就是为那种情形立的。
        Optional<SupersetReport> superset = source == null
                ? Optional.empty()
                : Optional.of(requireSuperset(source, jar));
        System.out.println("compile-view verify=ok jar=" + jar + " widened=" + widened
                + " classes.checked=" + superset.map(SupersetReport::classes).orElse(-1)
                + " members.checked=" + superset.map(SupersetReport::members).orElse(-1)
                + " superset=" + (superset.isPresent() ? "yes" : "unchecked(未给 --source)")
                + " at.sha256=" + recorded.getProperty("at.sha256")
                + " source.sha256=" + recorded.getProperty("source.sha256"));
    }

    /** 核对的自证数据：比过几个类、几个成员。{@code -1} 表示没比（未给源 jar）。 */
    record SupersetReport(int classes, int members) {}

    /**
     * 加宽视图必须是源 jar 的**超集**：类条目逐个都在，且每个类的「名字+描述符」成员集一个不少。
     *
     * <p>只允许两处不同：成员的 access 位更宽（AT 的语义），以及多出成员（补丁面）。**少一个成员就是缺陷**——
     * 这条判据的读者不是生成器，是 javac：它只看得见我们给它的那份视图。
     *
     * @param source  源索引 jar
     * @param widened 加宽后的视图
     * @return 比过的类数与成员数（报告里原样打出来，0 与「没比」必须能分开）
     */
    static SupersetReport requireSuperset(Path source, Path widened) throws IOException {
        List<String> problems = new ArrayList<>();
        int classes = 0;
        int members = 0;
        try (ZipFile from = new ZipFile(source.toFile()); ZipFile to = new ZipFile(widened.toFile())) {
            java.util.Set<String> present = new java.util.LinkedHashSet<>();
            for (ZipEntry entry : java.util.Collections.list(to.entries())) {
                present.add(entry.getName());
            }
            for (ZipEntry entry : java.util.Collections.list(from.entries())) {
                String name = entry.getName();
                if (!name.endsWith(".class")) {
                    continue;
                }
                if (!present.contains(name)) {
                    problems.add("缺类条目 " + name);
                    continue;
                }
                ClassNode original = parse(from.getInputStream(entry).readAllBytes());
                ClassNode view = parse(to.getInputStream(to.getEntry(name)).readAllBytes());
                classes++;
                java.util.Set<String> viewMembers = memberKeys(view);
                for (String key : memberKeys(original)) {
                    members++;
                    if (!viewMembers.contains(key)) {
                        problems.add(name + " 少了成员 " + key);
                    }
                }
            }
        }
        if (!problems.isEmpty()) {
            throw new IllegalStateException("COMPILE_VIEW_NARROWED: 加宽视图比源 jar 少了东西（前几条："
                    + String.join("；", problems.subList(0, Math.min(problems.size(), 5)))
                    + "，共 " + problems.size() + " 条）——AT 只放宽 access、补丁面只加成员，"
                    + "少了成员的视图会让 javac 报 cannot find symbol，而那条错误看起来像「我们缺垫片」");
        }
        return new SupersetReport(classes, members);
    }

    /** 一个类的成员键集（{@code 名字+描述符}；字段与方法同表，同名不同描述符算两个）。 */
    private static java.util.Set<String> memberKeys(ClassNode node) {
        java.util.Set<String> keys = new java.util.LinkedHashSet<>();
        for (FieldNode field : node.fields) {
            keys.add("F:" + field.name + field.desc);
        }
        for (MethodNode method : node.methods) {
            keys.add("M:" + method.name + method.desc);
        }
        return keys;
    }

    /** 生成一次，返回自证数据（调用方打印；测试可以直接读）。 */
    /**
     * 生成一次。
     *
     * @param atAsset 显式 AT 文件；{@code null} 时从 classpath 资源读。构建期必须给文件——
     *                `atgen` 那个 source set 不带 resources，靠 classpath 会读到 0 条规则
     */
    static Report generate(Path source, Path out, Path atAsset) throws IOException {
        AccessTransformers transformers = AccessTransformers.parse(List.of(), atAsset);
        if (transformers.ruleCount() == 0) {
            throw new IllegalStateException("COMPILE_VIEW_UNWIDENED: AT 表里一条规则都没落到 intermediary 名上"
                    + "（at=" + (atAsset == null ? "classpath" : atAsset) + "，映射=" 
                    + System.getProperty(ModByteProjection.SETTING_PROPERTY) + "）。"
                    + "两种成因：AT 资产没读到（classpath 上缺 resources），或映射表缺失/不匹配。"
                    + "无论哪种，产物都与源 jar 逐字节相同却被当成加宽视图——源码里照样写不出被 AT 放宽的类型");
        }
        // 指纹算一次：provenance 里写的和返回给调用方的必须是同一个值，否则两边各算一遍就成了两份判断。
        String rulesSha = AccessTransformers.bundledFingerprint(atAsset);
        String sourceSha = sha256(source);
        List<String> entryOrder = new ArrayList<>();
        int classes = 0;
        int widened = 0;
        Files.createDirectories(out.toAbsolutePath().getParent());
        try (ZipFile in = new ZipFile(source.toFile());
                ZipOutputStream result = new ZipOutputStream(Files.newOutputStream(out))) {
            Enumeration<? extends ZipEntry> entries = in.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                entryOrder.add(entry.getName());
                byte[] bytes;
                try (InputStream input = in.getInputStream(entry)) {
                    bytes = input.readAllBytes();
                }
                byte[] written = bytes;
                if (entry.getName().endsWith(".class")) {
                    classes++;
                    if (transformers.needsTransform(internalNameOf(bytes), bytes)) {
                        byte[] transformed = transformers.apply(internalNameOf(bytes), bytes);
                        requireOnlyAccessDiffers(entry.getName(), bytes, transformed);
                        if (transformed != bytes) {
                            widened++;
                            written = transformed;
                        }
                    }
                    // AW 与 AT 同一条链上的相邻两步：编译视图里也必须落地，否则「编译期能过、运行期不能过」。
                    // 同一条不变式（只许访问位变化）对这一步同样成立，所以在写回之前再校验一次。
                    byte[] awWidenedBytes = AccessWidenerEngine.apply(internalNameOf(bytes), written);
                    if (awWidenedBytes != written) {
                        requireOnlyAccessDiffers(entry.getName(), written, awWidenedBytes);
                        written = awWidenedBytes;
                    }
                }
                ZipEntry copy = new ZipEntry(entry.getName());
                copy.setTime(0L);
                result.putNextEntry(copy);
                result.write(written);
                result.closeEntry();
            }
            // 时间戳也是确定性的一部分：其余条目都写了 setTime(0)，provenance 这一条也必须写，
            // 否则同一份输入两次生成的 jar 只有这一条的时间不同——sha 变了，看起来像「产物不稳定」。
            ZipEntry provenanceEntry = new ZipEntry(PROVENANCE);
            provenanceEntry.setTime(0L);
            result.putNextEntry(provenanceEntry);
            result.write(provenance(source, sourceSha, rulesSha, entryOrder.size(), classes, widened, transformers)
                    .getBytes(StandardCharsets.UTF_8));
            result.closeEntry();
        }
        return new Report(entryOrder.size() + 1, classes, widened, transformers.innerEntriesRewritten(),
                transformers.skippedClassRules(),
                transformers.skippedMemberRules(), transformers.summary(), sourceSha, rulesSha);
    }

    /** 一份自证数据的形状（{@code entries} 含 provenance 文件本身）。 */
    record Report(int entries, int classes, int widened, int innerEntries, int skippedClass, int skippedMember,
            String ruleSources, String sourceSha, String rulesSha) {}

    private static String provenance(Path source, String sourceSha, String rulesSha, int entries, int classes,
            int widened, AccessTransformers transformers) {
        return String.join("\n",
                "# 加宽后的编译视图（生成物，不入库）",
                "generator=dev.unimute.host.CompileView",
                "invariant=entries-identical;access-only-differs",
                "source.jar=" + source.getFileName(),
                "source.sha256=" + sourceSha,
                "at.sha256=" + rulesSha,
                "at.sources=" + transformers.summary(),
                "entries=" + entries,
                "classes=" + classes,
                "classes.widened=" + widened,
                "at.innerclasses=" + transformers.innerEntriesRewritten(),
                "") + "\n";
    }

    private static String internalNameOf(byte[] bytes) {
        return new ClassReader(bytes).getClassName();
    }

    /**
     * 不变式 2 与 3：除访问标志外逐字节等价；且每一次改动都是**放宽**。
     *
     * <p>为什么要求「逐字节等价」而不是「看起来一样」：这个产物会被 javac 当真相读，
     * 一旦哪次 AT 改写顺手动了常量池或指令（例如将来有人给 {@link AccessTransformers#apply} 加了
     * {@code COMPUTE_FRAMES}），那编译面与运行期就不再是同一份字节，而症状是「编译过了、运行期 NoSuchMethodError」。
     */
    private static void requireOnlyAccessDiffers(String entry, byte[] before, byte[] after) {
        if (before == after) {
            return;
        }
        ClassNode original = parse(before);
        ClassNode changed = parse(after);
        // Arrays.equals，不是 byte[].equals：后者比的是数组身份，任何一份字节都会判「不等」，
        // 于是这条不变式会永远报错——「判据恒假」与「判据恒真」一样，等于没有判据。
        if (!java.util.Arrays.equals(canonical(original), canonical(changed))) {
            throw new IllegalStateException("AT 改动了访问标志之外的东西: " + entry
                    + "（不变式：只许改 access；内容包括类头、成员表、签名、指令、注解）");
        }
        requireNotNarrowed(entry, original, changed);
    }

    private static void requireNotNarrowed(String entry, ClassNode before, ClassNode after) {
        requireNotNarrowed(entry, "类", before.access, after.access);
        for (int index = 0; index < before.fields.size(); index++) {
            FieldNode left = before.fields.get(index);
            FieldNode right = after.fields.get(index);
            requireNotNarrowed(entry, "字段 " + left.name, left.access, right.access);
        }
        for (int index = 0; index < before.methods.size(); index++) {
            MethodNode left = before.methods.get(index);
            MethodNode right = after.methods.get(index);
            requireNotNarrowed(entry, "方法 " + left.name, left.access, right.access);
        }
        for (int index = 0; index < before.innerClasses.size(); index++) {
            InnerClassNode left = before.innerClasses.get(index);
            InnerClassNode right = after.innerClasses.get(index);
            requireNotNarrowed(entry, "内层条目 " + left.name, left.access, right.access);
        }
    }

    private static void requireNotNarrowed(String entry, String what, int before, int after) {
        int beforeRank = visibilityRank(before);
        int afterRank = visibilityRank(after);
        if (afterRank < beforeRank) {
            throw new IllegalStateException("AT 收窄了可见性: " + entry + " 的 " + what
                    + "（" + beforeRank + " → " + afterRank + "）；AT 的语义是 widening，收紧会让运行期多出 IllegalAccessError");
        }
    }

    private static int visibilityRank(int access) {
        if ((access & Opcodes.ACC_PUBLIC) != 0) {
            return 3;
        }
        if ((access & Opcodes.ACC_PROTECTED) != 0) {
            return 2;
        }
        if ((access & Opcodes.ACC_PRIVATE) != 0) {
            return 1;
        }
        return 0;
    }

    /**
     * 类模型 → 去掉访问标志后的规范字节（用于「只有 access 不同」的判定）。
     *
     * <p>{@code innerClasses} 的 access 也要清零：嵌套类的可见性在 {@code InnerClasses} 条目里另有一份，
     * AT 放宽它同样是「只改 access」。漏掉这一处，正确的 AT 会被判成「改了访问标志之外的东西」。
     */
    private static byte[] canonical(ClassNode node) {
        for (FieldNode field : node.fields) {
            field.access = 0;
        }
        for (MethodNode method : node.methods) {
            method.access = 0;
        }
        for (InnerClassNode inner : node.innerClasses) {
            inner.access = 0;
        }
        node.access = 0;
        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        return writer.toByteArray();
    }

    private static ClassNode parse(byte[] bytes) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);
        return node;
    }

    static String sha256(Path path) throws IOException {
        MessageDigest digest = digest();
        try (InputStream input = new DigestInputStream(Files.newInputStream(path), digest)) {
            input.transferTo(OutputStream.nullOutputStream());
        }
        return hex(digest.digest());
    }

    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException absent) {
            throw new IllegalStateException("这个 JVM 没有 SHA-256：加宽编译视图的 provenance 无法生成", absent);
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder text = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            text.append(Character.forDigit((value >> 4) & 0xF, 16)).append(Character.forDigit(value & 0xF, 16));
        }
        return text.toString();
    }
}
