package dev.unimute.inject;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 字节码取证入口：给（制品、类、方法）出「变换前后的 {@code javap -c} 片段 + 对应台账行 + 判定」。
 *
 * <p>存在理由：{@code @Redirect} 曾经静默不写字节码而台账记 {@code APPLIED}——那种「自述与事实脱钩」
 * 只有把落点处的指令 dump 出来与台账对照才看得见。台账是自述，字节码是事实。
 *
 * <p>用法（不跑 gradle，javac 编一次即可复跑）：
 * <pre>
 * java -cp build/classes/java/main:build/classes/java/test:&lt;asm&gt;:&lt;jackson&gt; \
 *      dev.unimute.inject.BytecodeEvidence \
 *      --jar &lt;制品.jar&gt; --host &lt;宿主索引.jar&gt; --libs &lt;库清单.txt&gt; \
 *      --class &lt;混响类或宿主类的全限定名&gt; --method &lt;名字+描述符&gt; --out &lt;取证.md&gt;
 * </pre>
 *
 * <p>三种结局分开写，不许合并：类不在制品的改写结果里（{@code NOT_REWRITTEN}）、
 * 改写了但该方法指令一模一样（{@code APPLIED_BUT_UNCHANGED}）、指令变了（{@code BYTECODE_CHANGED}）。
 * 第二种就是「静默少做」，是本工具存在的唯一目的。
 */
public final class BytecodeEvidence {

    public static void main(String[] args) throws Exception {
        Map<String, String> a = parse(args);
        Path jar = Path.of(require(a, "jar"));
        Path host = Path.of(require(a, "host"));
        Path libs = Path.of(require(a, "libs"));
        String className = require(a, "class");
        String method = require(a, "method");
        Path out = Path.of(require(a, "out"));

        Map<String, byte[]> hostClasses = new TreeMap<>(classesOf(new ZipFile(host.toFile())));
        List<String> libLines = Files.readAllLines(libs);
        for (String line : libLines) {
            String entry = line.trim();
            if (!entry.isEmpty() && !entry.startsWith("#")) {
                hostClasses.putAll(classesOf(new ZipFile(entry)));
            }
        }

        Map<String, byte[]> modClasses = new LinkedHashMap<>();
        List<Path> nested = new ArrayList<>();
        Map<String, byte[]> all = new LinkedHashMap<>();
        try (ZipFile outer = new ZipFile(jar.toFile())) {
            for (Enumeration<? extends ZipEntry> en = outer.entries(); en.hasMoreElements();) {
                ZipEntry e = en.nextElement();
                if (!e.getName().startsWith("META-INF/jars/") || !e.getName().endsWith(".jar")) {
                    continue;
                }
                Path tmp = Files.createTempFile("evidence-", ".jar");
                try (InputStream in = outer.getInputStream(e)) {
                    Files.copy(in, tmp, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
                nested.add(tmp);
                all.putAll(classesOf(new ZipFile(tmp.toFile())));
            }
            all.putAll(classesOf(outer));
        }
        for (Map.Entry<String, byte[]> e : all.entrySet()) {
            if (isMixin(e.getValue())) {
                modClasses.put(e.getKey(), e.getValue());
            }
        }

        List<InjectionEngine.MixinSource> mixins = new ArrayList<>();
        for (Map.Entry<String, byte[]> e : modClasses.entrySet()) {
            mixins.add(new InjectionEngine.MixinSource(e.getKey(), e.getValue()));
        }
        InjectionEngine.Outcome outcome = InjectionEngine.apply(mixins,
                new InjectionEngine.Targets(hostClasses, all));

        String internal = className.replace('.', '/');
        byte[] before = all.get(internal);
        if (before == null) {
            before = hostClasses.get(internal);
        }
        byte[] after = outcome.transformedClasses().get(internal);

        String verdict;
        if (before == null) {
            verdict = "CLASS_BYTES_ABSENT";
        } else if (after == null) {
            verdict = "NOT_REWRITTEN";
        } else {
            verdict = java.util.Arrays.equals(before, after) ? "APPLIED_BUT_UNCHANGED" : "BYTECODE_CHANGED";
        }

        Path tmp = Files.createTempDirectory("evidence-classes-");
        Path beforeDir = tmp.resolve("before");
        Path afterDir = tmp.resolve("after");
        String beforeText = "<类字节不在制品里>";
        String afterText = "<该类没有出现在 transformedClasses 里>";
        if (before != null) {
            beforeText = javap(beforeDir, internal, before, className, method);
        }
        if (after != null) {
            afterText = javap(afterDir, internal, after, className, method);
        }

        StringBuilder b = new StringBuilder();
        b.append("# 字节码取证 ").append(jar.getFileName()).append(" · `").append(className).append('#')
                .append(method).append("`\n\n");
        b.append("判定：**").append(verdict).append("**");
        if ("APPLIED_BUT_UNCHANGED".equals(verdict)) {
            b.append(" —— 台账说改了、字节码没变，属「静默少做」，不许记交付");
        }
        b.append("\n\n");
        if (before != null && after != null) {
            b.append("- 指令数：before=").append(instructionCount(before, method) < 0 ? "未知" : instructionCount(before, method))
                    .append("，after=").append(instructionCount(after, method) < 0 ? "未知" : instructionCount(after, method)).append('\n');
        }
        b.append("\n## 台账（与本类/本方法相关的行）\n\n");
        int shown = 0;
        int mentioned = 0;
        for (InjectionEngine.LedgerEntry e : outcome.ledger()) {
            String blob = (e.targetClass() + " " + e.mixinClass() + " " + e.site() + " " + e.detail() + " "
                    + e.targetMember()).replace('.', '/');
            if (blob.contains(internal)) {
                mentioned++;
            }
            boolean hit = blob.contains(internal);
            boolean memberHit = !method.contains("(") || blob.contains(method)
                    || blob.contains(method.substring(0, method.indexOf('(')));
            if (hit && memberHit) {
                b.append("- `").append(e.status()).append('`').append(" kind=").append(e.kind())
                        .append(" code=").append(e.code()).append(" at=").append(e.at())
                        .append(" site=").append(e.site()).append(" detail=").append(e.detail()).append('\n');
                shown++;
            }
        }
        if (shown == 0) {
            b.append("- <没有任何台账行指向这个类/方法>\n");
        }
        b.append("\n## 变换前 `javap -c`\n\n```\n").append(beforeText).append("\n```\n\n");
        b.append("## 变换后 `javap -c`\n\n```\n").append(afterText).append("\n```\n\n");
        Files.write(out, b.toString().getBytes(StandardCharsets.UTF_8));
        System.out.println("verdict=" + verdict + " ledgerRows=" + shown + " -> " + out);
        for (Path p : nested) {
            Files.deleteIfExists(p);
        }
    }

    /** 从 {@code javap} 输出里切出目标方法的段落；切不到就把整份输出带回去，绝不静默返回空。 */
    static String javap(Path dir, String internal, byte[] bytes, String className, String method) throws Exception {
        Path file = dir.resolve(internal + ".class");
        Files.createDirectories(file.getParent());
        Files.write(file, bytes);
        String simple = method.contains("(") ? method.substring(0, method.indexOf('(')) : method;
        Process p = new ProcessBuilder(javapBinary(), "-c", "-p", "-cp", dir.toString(), className)
                .redirectErrorStream(true).start();
        String text = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        p.waitFor();
        List<String> keep = new ArrayList<>();
        boolean in = false;
        for (String line : text.split("\n")) {
            if (line.stripLeading().startsWith("private ") || line.stripLeading().startsWith("public ")
                    || line.stripLeading().startsWith("protected ") || line.stripLeading().startsWith("static ")
                    || line.stripLeading().startsWith("final ")) {
                in = line.contains(simple) && (method.contains("(") ? line.contains(method) : true);
            }
            if (in) {
                keep.add(line);
            }
        }
        return keep.isEmpty() ? text : String.join("\n", keep);
    }

    static int instructionCount(byte[] bytes, String method) {
        org.objectweb.asm.tree.ClassNode cn = new org.objectweb.asm.tree.ClassNode();
        new org.objectweb.asm.ClassReader(bytes)
                .accept(cn, org.objectweb.asm.ClassReader.SKIP_FRAMES);
        for (org.objectweb.asm.tree.MethodNode m : cn.methods) {
            boolean hit = method.contains("(") ? (m.name + m.desc).equals(method) : m.name.equals(method);
            if (hit) {
                return m.instructions.size();
            }
        }
        return -1;
    }

    static String javapBinary() {
        Path bin = Path.of(System.getProperty("java.home"), "bin", "javap");
        return Files.exists(Path.of(bin + ".exe")) ? bin + ".exe" : bin.toString();
    }

    static Map<String, byte[]> classesOf(ZipFile zip) throws Exception {
        Map<String, byte[]> out = new TreeMap<>();
        for (Enumeration<? extends ZipEntry> en = zip.entries(); en.hasMoreElements();) {
            ZipEntry e = en.nextElement();
            if (e.isDirectory() || !e.getName().endsWith(".class") || e.getName().startsWith("META-INF/")) {
                continue;
            }
            try (InputStream in = zip.getInputStream(e)) {
                out.put(e.getName().substring(0, e.getName().length() - 6), in.readAllBytes());
            }
        }
        return out;
    }

    static boolean isMixin(byte[] bytes) {
        return new String(bytes, StandardCharsets.ISO_8859_1)
                .contains("Lorg/spongepowered/asm/mixin/Mixin;");
    }

    static Map<String, String> parse(String[] args) {
        Map<String, String> out = new LinkedHashMap<>();
        for (int i = 0; i + 1 < args.length; i += 2) {
            out.put(args[i].replaceFirst("^--", ""), args[i + 1]);
        }
        return out;
    }

    static String require(Map<String, String> a, String key) {
        return Objects.requireNonNull(a.get(key), "缺少参数 --" + key);
    }
}
