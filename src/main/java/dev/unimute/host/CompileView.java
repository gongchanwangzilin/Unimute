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
 *      --out    build/at-view/minecraft-1.20.1-intermediary-forge-widened.jar
 * </pre>
 * 映射表也可以走 {@code --mappings}，等价于设那个系统属性（AT 的类名按 mojmap 写，必须翻到 intermediary 才能命中）。
 */
public final class CompileView {

    private static final String PROVENANCE = "META-INF/unimute-compile-view.properties";

    private CompileView() {}

    public static void main(String[] args) throws IOException {
        Path source = null;
        Path out = null;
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
                default -> throw new IllegalArgumentException(
                        "未知参数: " + argument + "（只接受 --source / --out / --mappings）");
            }
        }
        if (source == null || out == null) {
            throw new IllegalArgumentException("用法: CompileView --source <原版索引 jar> --out <输出 jar> [--mappings <a;b;c>]");
        }
        Report report = generate(source, out);
        System.out.println("compile-view out=" + out + " entries=" + report.entries() + " classes=" + report.classes()
                + " widened=" + report.widened() + " rules-sources=" + report.ruleSources()
                + " source.sha256=" + report.sourceSha() + " at.sha256=" + report.rulesSha());
    }

    /** 生成一次，返回自证数据（调用方打印；测试可以直接读）。 */
    static Report generate(Path source, Path out) throws IOException {
        AccessTransformers transformers = AccessTransformers.parse(List.of());
        // 指纹算一次：provenance 里写的和返回给调用方的必须是同一个值，否则两边各算一遍就成了两份判断。
        String rulesSha = AccessTransformers.bundledFingerprint();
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
                    if (transformers.covers(internalNameOf(bytes))) {
                        byte[] transformed = transformers.apply(internalNameOf(bytes), bytes);
                        requireOnlyAccessDiffers(entry.getName(), bytes, transformed);
                        if (transformed != bytes) {
                            widened++;
                            written = transformed;
                        }
                    }
                }
                ZipEntry copy = new ZipEntry(entry.getName());
                copy.setTime(0L);
                result.putNextEntry(copy);
                result.write(written);
                result.closeEntry();
            }
            result.putNextEntry(new ZipEntry(PROVENANCE));
            result.write(provenance(source, sourceSha, rulesSha, entryOrder.size(), classes, widened, transformers)
                    .getBytes(StandardCharsets.UTF_8));
            result.closeEntry();
        }
        return new Report(entryOrder.size() + 1, classes, widened, transformers.summary(), sourceSha, rulesSha);
    }

    /** 一份自证数据的形状（{@code entries} 含 provenance 文件本身）。 */
    record Report(int entries, int classes, int widened, String ruleSources, String sourceSha, String rulesSha) {}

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
