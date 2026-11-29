package dev.unimute.host;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Access Transformer（{@code META-INF/accesstransformer.cfg}）：把模组声明的可见性放宽**真的应用到宿主侧原版类**。
 *
 * <h2>为什么这是机制级的债</h2>
 *
 * <p>Forge 生态里模组**假设** AT 已经生效：它声明 {@code public net.minecraft.client.gui.Font m_92863_}，
 * 然后直接 {@code getfield}。我们不应用 AT，运行期就是
 * {@code IllegalAccessError: tried to access private field net.minecraft.class_7706.field_40200}——
 * **报错指向模组，真相是我们少做了一步**。所以「解析不到」必须留痕（{@link #UNRESOLVED}）。
 *
 * <h2>命名是混的</h2>
 *
 * <p>真机原文（create 的 {@code accesstransformer.cfg}）：
 * <pre>
 * public net.minecraft.client.gui.Font m_92863_(Lnet/minecraft/resources/ResourceLocation;)… # getFontSet
 * public net.minecraft.client.gui.screens.TitleScreen f_96729_ # panorama
 * </pre>
 * 类名是**官方拼写**、成员名是 **SRG**。所以解析时翻两次：官方类名 → intermediary（投影表正向），
 * SRG 成员名 → intermediary（srg 表；SRG 名全工程唯一，这是名字级查找成立的依据）。
 * **翻译在装配期做完**，运行期 {@link #apply} 只做一次名字比对——热路径上不再查表。
 *
 * <h2>作用面</h2>
 *
 * <p>只作用于**宿主侧原版类**。模组自己的类不经过这里：AT 放宽的是原版的可见性。
 */
final class AccessTransformers {

    /** AT 目标解析不到：写明哪件制品、哪一行原文、断在哪一跳。 */
    static final String UNRESOLVED = "ACCESS_TRANSFORMER_UNRESOLVED";

    /** 配置文件在制品里的位置（JiJ 嵌套 jar 各自同名的一份也算）。 */
    private static final String CONFIG = "META-INF/accesstransformer.cfg";

    private static final String NESTED_PREFIX = "META-INF/jarjar/";

    private static final String JAR_SUFFIX = ".jar";

    /** 已翻译到 intermediary 的一条规则：成员名也是 intermediary（整类规则时 {@code member} 为空）。 */
    private record Rule(String member, String descriptor, boolean method, String access, String raw) {}

    /** intermediary 类名 → 该类上的规则（文件顺序）。 */
    private final Map<String, List<Rule>> byClass;

    private final List<String> sources;

    private AccessTransformers(Map<String, List<Rule>> byClass, List<String> sources) {
        this.byClass = byClass;
        this.sources = List.copyOf(sources);
    }

    /**
     * 收集这些制品（含 JiJ 嵌套 jar）里的 AT 声明并翻译到 intermediary。
     *
     * @param jars 制品路径
     * @return 声明表；一件都没有时是一张空表（{@link #summary()} 会把「0 条」与「读过几处」一起报出来）
     */
    static AccessTransformers parse(List<Path> jars) {
        Map<String, List<Rule>> byClass = new LinkedHashMap<>();
        List<String> sources = new ArrayList<>();
        for (Path jar : jars) {
            readConfig(jar, byClass, sources);
        }
        return new AccessTransformers(byClass, sources);
    }

    private static void readConfig(Path jar, Map<String, List<Rule>> byClass, List<String> sources) {
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            if (zip.getEntry(CONFIG) != null) {
                parseLines(readAll(zip, CONFIG), jar.getFileName() + "!" + CONFIG, byClass, sources);
            }
            for (String name : zipNames(zip)) {
                if (name.startsWith(NESTED_PREFIX) && name.endsWith(JAR_SUFFIX)) {
                    readNested(jar, zip, name, byClass, sources);
                }
            }
        } catch (IOException unreadable) {
            throw new IllegalStateException("制品读不出来（AT 解析）：" + jar + " → " + unreadable, unreadable);
        }
    }

    /** JiJ 嵌套 jar 里自己的 AT：嵌套要按 ZipFile 打开，先落临时文件（ZipInputStream 不支持整包枚举）。 */
    private static void readNested(Path jar, ZipFile zip, String entry, Map<String, List<Rule>> byClass,
            List<String> sources) {
        Path temp;
        try {
            temp = Files.createTempFile("unimute-at-", ".jar");
            temp.toFile().deleteOnExit();
            Files.write(temp, readAll(zip, entry));
        } catch (IOException failed) {
            throw new IllegalStateException("嵌套制品落盘失败（AT）：" + jar + "!" + entry, failed);
        }
        try (ZipFile inner = new ZipFile(temp.toFile())) {
            if (inner.getEntry(CONFIG) != null) {
                parseLines(readAll(inner, CONFIG), jar.getFileName() + "!" + entry + "!" + CONFIG, byClass, sources);
            }
        } catch (IOException unreadable) {
            throw new IllegalStateException("嵌套制品解析失败（AT）：" + jar + "!" + entry, unreadable);
        }
    }

    private static List<String> zipNames(ZipFile zip) {
        List<String> names = new ArrayList<>();
        var entries = zip.entries();
        while (entries.hasMoreElements()) {
            names.add(entries.nextElement().getName());
        }
        return names;
    }

    private static byte[] readAll(ZipFile zip, String name) throws IOException {
        ZipEntry entry = zip.getEntry(name);
        try (InputStream input = zip.getInputStream(entry)) {
            return input.readAllBytes();
        }
    }

    private static void parseLines(byte[] content, String source, Map<String, List<Rule>> byClass,
            List<String> sources) {
        sources.add(source);
        Optional<ModByteProjection.SrgBridge> bridge = ModByteProjection.srgBridge();
        for (String line : new String(content, StandardCharsets.UTF_8).split("\n")) {
            String stripped = strip(line);
            if (stripped.isEmpty()) {
                continue;
            }
            String[] parts = stripped.split("\\s+");
            if (parts.length < 2) {
                HostBridge.recordGap(UNRESOLVED, "AT 行语法不认识（来自 " + source + "）：" + stripped);
                continue;
            }
            String access = parts[0];
            String officialClass = parts[1].replace('.', '/');
            Optional<String> intermediaryClass = bridge.flatMap(index -> index.intermediaryClassOf(officialClass));
            if (intermediaryClass.isEmpty()) {
                HostBridge.recordGap(UNRESOLVED, "AT 目标类定位不到：" + stripped + "（来自 " + source
                        + "，官方类名 " + officialClass + "；" + (bridge.isEmpty()
                                ? "本次启动没有映射表" : "投影表里没有这一行") + "）");
                continue;
            }
            String target = intermediaryClass.get();
            ruleOf(parts.length >= 3 ? parts[2] : "", access, stripped, bridge.get())
                    .ifPresent(rule -> byClass.computeIfAbsent(target, unused -> new ArrayList<>()).add(rule));
        }
    }

    /** {@code #} 之后是注释（真机那份文件每行都带一句原文注释）。 */
    private static String strip(String line) {
        int hash = line.indexOf('#');
        String head = hash < 0 ? line : line.substring(0, hash);
        return head.trim();
    }

    /**
     * 成员名翻译成 intermediary；翻不出来记一条缺口并返回 null（这条规则不应用，但必须留痕）。
     *
     * <p><b>只按名字翻，不按描述符</b>：AT 文件里的描述符是官方拼写、字节里是 intermediary 拼写，
     * 而 SRG 名全工程唯一——名字已经定得下这个成员，描述符这一跳只会多一个归一化点。
     * 原文（含描述符）仍写进 {@link Rule#raw()}，出问题时要贴的就是它。
     */
    private static java.util.Optional<Rule> ruleOf(String member, String access, String raw,
            ModByteProjection.SrgBridge bridge) {
        if (member.isEmpty()) {
            return java.util.Optional.of(new Rule("", "", false, access, raw));
        }
        int paren = member.indexOf('(');
        String name = paren < 0 ? member : member.substring(0, paren);
        boolean method = paren >= 0 || name.startsWith("m_");
        String translated = method ? bridge.methodName(name) : bridge.fieldName(name);
        if (translated.isEmpty()) {
            HostBridge.recordGap(UNRESOLVED, "AT 成员定位不到：" + raw + "（" + (method ? "方法" : "字段")
                    + " " + name + "）");
            return java.util.Optional.empty();
        }
        return java.util.Optional.of(new Rule(translated, "", method, access, raw));
    }

    /** 一句话说明读过多少处、多少条、多少类（0 也要带自证：`files=` 就是「真的读了」）。 */
    String summary() {
        return "access-transformers files=" + sources.size() + " classes=" + byClass.size()
                + " rules=" + byClass.values().stream().mapToInt(List::size).sum()
                + " sources=" + String.join(",", sources);
    }

    /** 类名（intermediary 内部名）→ 是否有规则；没有就跳过 ASM。 */
    boolean covers(String intermediaryClass) {
        return byClass.containsKey(intermediaryClass);
    }

    /**
     * 对一份宿主侧原版字节应用 AT。
     *
     * @param intermediaryClass 目标类的 intermediary 内部名（规则表按它索引）
     * @param bytes 原版字节
     * @return 放宽了可见性的字节；没有规则命中时原样返回**同一个数组**
     */
    byte[] apply(String intermediaryClass, byte[] bytes) {
        List<Rule> rules = byClass.get(intermediaryClass);
        boolean[] changed = {false};
        ClassReader reader = new ClassReader(bytes);
        ClassWriter writer = new ClassWriter(0);
        reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
            @Override
            public void visit(int version, int access, String name, String signature, String superName,
                    String[] interfaces) {
                super.visit(version, widenClass(access, rules), name, signature, superName, interfaces);
            }

            @Override
            public FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
                int widened = widenMember(access, rules, name, descriptor, false);
                changed[0] |= widened != access;
                return super.visitField(widened, name, descriptor, signature, value);
            }

            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor, String signature,
                    String[] exceptions) {
                int widened = widenMember(access, rules, name, descriptor, true);
                changed[0] |= widened != access;
                return super.visitMethod(widened, name, descriptor, signature, exceptions);
            }
        }, 0);
        return changed[0] ? writer.toByteArray() : bytes;
    }

    private static int widenClass(int access, List<Rule> rules) {
        int widened = access;
        for (Rule rule : rules) {
            if (rule.member().isEmpty()) {
                widened = widen(widened, rule.access());
            }
        }
        return widened;
    }

    private static int widenMember(int access, List<Rule> rules, String name, String descriptor, boolean method) {
        int widened = access;
        for (Rule rule : rules) {
            if (rule.member().isEmpty() || !rule.member().equals(name) || rule.method() != method) {
                continue;
            }
            if (!rule.descriptor().isEmpty() && !rule.descriptor().equals(descriptor)) {
                continue;
            }
            widened = widen(widened, rule.access());
        }
        return widened;
    }

    /** 上游四种写法；{@code public}/{@code protected} 同时清 {@code final}（放宽可见性时 final 一并松开）。 */
    private static int widen(int access, String level) {
        int cleared = access & ~(Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED | Opcodes.ACC_PRIVATE);
        return switch (level) {
            case "public" -> (cleared | Opcodes.ACC_PUBLIC) & ~Opcodes.ACC_FINAL;
            case "protected" -> (cleared | Opcodes.ACC_PROTECTED) & ~Opcodes.ACC_FINAL;
            case "private" -> cleared | Opcodes.ACC_PRIVATE;
            default -> cleared;
        };
    }
}
