package dev.unimute.host;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

/**
 * Forge 的 <b>interface injection</b>：给原版类补上 {@code implements IForge*}。
 *
 * <h2>这不是补方法，也没有方法可补</h2>
 *
 * <p>{@code ItemStack#getBurnTime} 是 {@code IForgeItemStack} 上的 {@code default} 方法，
 * {@code isCorrectToolForDrops} 挂在 {@code IForgeItem} 上、接收者是 {@code Item}。上游自己就是这么编的：
 * {@code IForgeItemStack.getBurnTime} 的字节码是 {@code invokeinterface} → {@code invokevirtual Item.getBurnTime}，
 * 而 JVMS 5.4.3.3 的方法解析在类里找不到时会去搜「maximally-specific superinterface methods」。
 * 所以**只要接收者类真的 implements 那个接口**，一条 {@code default} 就能解析成功，方法体一行都不用写。
 *
 * <h2>表的身份只有内容</h2>
 *
 * <p>表随加载器发布在 classpath 上（{@code dev/unimute/host/forge-interface-injection.tsv}），
 * 旁边一份 properties 写着产物自身的 sha256 与四个输入 jar 的 sha256。读表时先核产物指纹，
 * 不符就带码拒——这份产物被并发改写过一次，拿着来历不明的表去补接口，结论会集体错在别人身上。
 *
 * <h2>阶段一 / 阶段二</h2>
 *
 * <p>本轮只做阶段一：<b>只补 {@code interfaces}</b>。表里另有 5 条 {@code superChanged}
 * （{@code Entity}/{@code ItemStack}/{@code Level}/{@code BlockEntity} → {@code CapabilityProvider}，
 * {@code EnderDragonPart} → {@code PartEntity}）**只登记不实现**：换超类要求 {@code CapabilityProvider}
 * 是真有状态的容器（capability map、{@code LazyOptional} 生命周期、序列化），那是 capabilities 整链的第一步，
 * 现在硬换只会让 {@code getCapability} 拿到一个空壳——那比缺更贵。
 */
final class InterfaceInjection {

    /** 表里声明了某个类要补接口、而字节最终没变：表与字节对不上，按加载器缺陷响亮失败。 */
    static final String INTERFACE_INJECTION_ABSENT = "INTERFACE_INJECTION_ABSENT";

    /** 表的产物指纹与 properties 记的不一致：这份数据不是我们发布的那一份。 */
    static final String INTERFACE_INJECTION_PROVENANCE_MISMATCH = "INTERFACE_INJECTION_PROVENANCE_MISMATCH";

    /** 表装了、类也定义了，但自证（反射看接口）没看到那个接口：注入没生效。 */
    static final String INTERFACE_INJECTION_SELF_PROOF_FAILED = "INTERFACE_INJECTION_SELF_PROOF_FAILED";

    private static final String TABLE_RESOURCE = "dev/unimute/host/forge-interface-injection.tsv";
    private static final String PROVENANCE_RESOURCE = "dev/unimute/host/forge-interface-injection.properties";

    private static final AtomicInteger INJECTED = new AtomicInteger();
    private static final AtomicInteger CLASSES = new AtomicInteger();
    private static final Set<String> APPLIED = ConcurrentHashMap.newKeySet();

    /** 内部名 → 要补的接口内部名。{@code null} 表示本次启动没装表（与「装了空表」不是一回事）。 */
    private static volatile Map<String, List<String>> table;
    /** 装表时记下的来历（properties 里的指纹摘要），只进报告不进玩家摘要。 */
    private static volatile String provenance = "none";

    private InterfaceInjection() {
    }

    /** 从 classpath 读随加载器发布的表；先把产物指纹核一遍。 */
    static void loadDefault() throws IOException {
        ClassLoader own = InterfaceInjection.class.getClassLoader();
        byte[] tsv;
        try (InputStream stream = own.getResourceAsStream(TABLE_RESOURCE)) {
            if (stream == null) {
                throw new IOException(INTERFACE_INJECTION_ABSENT + ": classpath 上找不到 " + TABLE_RESOURCE
                        + "——表没随加载器发出去；「表不在」与「表是空的」是两件事，前者必须响亮");
            }
            tsv = stream.readAllBytes();
        }
        Properties declared = new Properties();
        try (InputStream stream = own.getResourceAsStream(PROVENANCE_RESOURCE)) {
            if (stream == null) {
                throw new IOException(INTERFACE_INJECTION_ABSENT + ": classpath 上找不到 " + PROVENANCE_RESOURCE
                        + "——没有指纹就无法判断这份表是不是我们发布的");
            }
            declared.load(stream);
        }
        String expected = declared.getProperty("product.sha256", "");
        String actual = sha256(tsv);
        if (expected.isEmpty() || !expected.equalsIgnoreCase(actual)) {
            throw new IllegalStateException(INTERFACE_INJECTION_PROVENANCE_MISMATCH
                    + ": 表 sha256=" + actual + "，properties 记的是 " + (expected.isEmpty() ? "(空)" : expected)
                    + "——拿着来历不明的表去补接口，错会落在模组头上");
        }
        install(parse(tsv), "product=" + actual.substring(0, 8)
                + " generator=" + declared.getProperty("generator.sha256", "").substring(0, 8)
                + " delta-classes=" + declared.getProperty("delta.classes", "?"));
    }

    /** 装表；同一份表重复安装是执行器缺陷，直接抛。 */
    static synchronized void install(Map<String, List<String>> source) {
        install(source, "external");
    }

    private static synchronized void install(Map<String, List<String>> source, String origin) {
        if (table != null) {
            throw new IllegalStateException("INTERFACE_INJECTION_TABLE_TWICE: 本次启动已经装过接口注入表，"
                    + "第二次安装会让「命中了几条」分不清是谁的账");
        }
        Map<String, List<String>> copy = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> entry : source.entrySet()) {
            List<String> interfaces = new ArrayList<>(new LinkedHashSet<>(entry.getValue()));
            if (interfaces.isEmpty()) {
                throw new IllegalArgumentException("INTERFACE_INJECTION_TABLE_EMPTY_ROW: " + entry.getKey()
                        + " 这一行没有接口名——空行会把「声明了要补」变成「补了个寂寞」，必须在读表时就拒");
            }
            copy.put(entry.getKey(), List.copyOf(interfaces));
        }
        table = Map.copyOf(copy);
        provenance = origin;
    }

    /** 读 TSV：{@code 原版名<TAB>intermediary 名<TAB>加上的接口,…<TAB>换掉的超类<TAB>说明}。 */
    static Map<String, List<String>> parse(byte[] content) {
        Map<String, List<String>> parsed = new LinkedHashMap<>();
        for (String raw : new String(content, StandardCharsets.UTF_8).split("\n")) {
            String line = raw.strip();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            String[] cells = line.split("\t", -1);
            if (cells.length < 3) {
                throw new IllegalArgumentException("INTERFACE_INJECTION_TABLE_MALFORMED: 行不足三列: " + line);
            }
            if (!cells[2].isBlank()) {
                List<String> interfaces = new ArrayList<>();
                for (String name : cells[2].split(",")) {
                    String internal = name.strip().replace('.', '/');
                    if (!internal.isEmpty()) {
                        interfaces.add(internal);
                    }
                }
                parsed.put(cells[1].strip(), interfaces);
            }
        }
        return parsed;
    }

    /** 读外部文件（同一套五列格式），用于验证与试验。 */
    static Map<String, List<String>> read(Path file) throws IOException {
        return parse(Files.readAllBytes(file));
    }

    /**
     * 给一份字节补上表里声明给它的接口。
     *
     * @return 补完的字节；表里没有这个类、或接口本来就在，返回原字节
     */
    static byte[] apply(String internalName, byte[] original) {
        Map<String, List<String>> current = table;
        if (current == null) {
            return original;
        }
        List<String> wanted = current.get(internalName);
        if (wanted == null) {
            return original;
        }
        ClassReader reader = new ClassReader(original);
        Set<String> present = new LinkedHashSet<>(List.of(reader.getInterfaces()));
        List<String> missing = new ArrayList<>();
        for (String name : wanted) {
            if (!present.contains(name)) {
                missing.add(name);
            }
        }
        if (missing.isEmpty()) {
            return original;
        }
        if (!APPLIED.add(internalName)) {
            throw new IllegalStateException("INTERFACE_INJECTION_APPLIED_TWICE: " + internalName
                    + " 被补了两次接口——同一个类只能有一次，否则 JVM 报 ClassFormatError 而栈指向别处");
        }
        ClassWriter writer = new ClassWriter(reader, 0);
        ClassVisitor adder = new ClassVisitor(Opcodes.ASM9, writer) {
            @Override
            public void visit(int version, int access, String name, String signature, String superName,
                    String[] interfaces) {
                Set<String> merged = new LinkedHashSet<>();
                if (interfaces != null) {
                    merged.addAll(List.of(interfaces));
                }
                merged.addAll(missing);
                super.visit(version, access, name, signature, superName, merged.toArray(new String[0]));
            }
        };
        reader.accept(adder, 0);
        INJECTED.addAndGet(missing.size());
        CLASSES.incrementAndGet();
        return writer.toByteArray();
    }

    /** 启动摘要里的自证行：命中几条/表里几条、覆盖几个类、表在不在、来历是什么。 */
    static String line() {
        Map<String, List<String>> current = table;
        if (current == null) {
            return "interface-injection=0/0 classes=0 table=absent"
                    + "（本次启动没有接口注入表：Forge 的 IForge* 家族一个都没补进原版类，"
                    + "引用它们的模组会在链接期响亮失败）";
        }
        int declared = current.values().stream().mapToInt(List::size).sum();
        return "interface-injection=" + INJECTED.get() + "/" + declared + " classes=" + CLASSES.get()
                + " table=present provenance=" + provenance;
    }

    /**
     * 自证：加载之后反射看 {@code class_1799}（{@code ItemStack}）的接口表里到底有没有 {@code IForgeItemStack}。
     *
     * <p>只有这一条能把「表读了」与「类真被改了」分开——{@link #line()} 数的是我们改了几份字节，
     * 读者一侧看到的变化必须由读者自己证明。
     */
    static String selfProof(ClassLoader loader) {
        String probe = "net/minecraft/class_1799";
        String wanted = "net/minecraftforge/common/extensions/IForgeItemStack";
        Map<String, List<String>> current = table;
        if (current == null) {
            return "interface-injection self-proof class_1799=" + probe + " implements " + wanted
                    + "=no reason=table-absent";
        }
        Class<?> type;
        try {
            type = Class.forName("net.minecraft.class_1799", false, loader);
        } catch (ClassNotFoundException absent) {
            throw new IllegalStateException(INTERFACE_INJECTION_SELF_PROOF_FAILED
                    + ": 自证要用 class_1799，但宿主加载器里取不到它", absent);
        }
        boolean found = false;
        for (Class<?> implemented : type.getInterfaces()) {
            if (implemented.getName().replace('.', '/').equals(wanted)) {
                found = true;
                break;
            }
        }
        if (!found) {
            throw new IllegalStateException(INTERFACE_INJECTION_SELF_PROOF_FAILED
                    + ": class_1799 的接口表里没有 " + wanted + "，实际有 " + type.getInterfaces().length
                    + " 个——表装了却没生效，接口注入那一步没走到定义期");
        }
        return "interface-injection self-proof class_1799=" + probe + " implements " + wanted + "=yes"
                + " interfaces=" + type.getInterfaces().length;
    }

    /** 表里所有被补上去的接口（内部名），给「模组引用了表里没有的接口」那条缺口用。 */
    static Set<String> declaredInterfaces() {
        Map<String, List<String>> current = table;
        if (current == null) {
            throw new IllegalStateException(INTERFACE_INJECTION_ABSENT
                    + ": 接口注入表还没装就问「补了哪些接口」——这个调用只该发生在装表之后，空集会让缺口漏报");
        }
        Set<String> all = new LinkedHashSet<>();
        current.values().forEach(all::addAll);
        return all;
    }

    private static final Pattern FORGE_INTERFACE = Pattern.compile("net/minecraftforge/[A-Za-z0-9_/$]*I[A-Z][A-Za-z0-9_$]*");

    /**
     * 模组字节里引用了哪些 {@code net/minecraftforge} 包下以 {@code I} 开头的接口 接口，而表里没有任何原版类被补成实现它们。
     *
     * <p>这是一条**粗判据**（常量池文本扫描，取首段 {@code I} 开头的大驼峰名），它只用来在启动摘要里
     * 点名「这个制品引用了我们没铺好的接口」，不构成「我们会解析它」的声明。
     */
    static List<String> unreachedInterfaces(Map<String, byte[]> classes) {
        Set<String> declared = declaredInterfaces();
        if (declared.isEmpty()) {
            return List.of();
        }
        Set<String> missing = new LinkedHashSet<>();
        for (byte[] bytes : classes.values()) {
            Matcher matcher = FORGE_INTERFACE.matcher(new String(bytes, StandardCharsets.ISO_8859_1));
            while (matcher.find()) {
                String found = matcher.group();
                if (!declared.contains(found)) {
                    missing.add(found);
                }
            }
        }
        return new ArrayList<>(missing);
    }

    static String sha256(byte[] content) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(content);
            StringBuilder text = new StringBuilder(64);
            for (byte value : digest) {
                text.append(String.format(Locale.ROOT, "%02x", value));
            }
            return text.toString();
        } catch (NoSuchAlgorithmException absent) {
            throw new IllegalStateException("JDK 没有 SHA-256，无法核对表的来历", absent);
        }
    }

    /** 已经装表了吗（给「装配」与「装了但没命中」分开用）。 */
    static Optional<String> installedProvenance() {
        return table == null ? Optional.empty() : Optional.of(provenance);
    }
}
