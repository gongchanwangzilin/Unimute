package dev.unimute.host;

import dev.unimute.failure.CapabilityGapCodes;
import dev.unimute.failure.HostCodes;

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
 * <h2>两件事走同一张表、同一个定义期钩子</h2>
 *
 * <p>表里的 {@code addedInterfaces} 与 {@code superChanged} 两列由这里**同一个** {@link #apply} 消费：
 * 补接口与换超类都必须在 {@code defineClass} 之前完成，而两条路径各自改一份字节迟早会在某个类上互相覆盖，
 * 那种覆盖不报错、只让其中一条静默失效。所以它们共用一次改写、一次计数、一次自证。
 *
 * <p>{@code superChanged} 换的是超类：{@code class_1799} 等四个原版类改成继承
 * {@code net/minecraftforge/common/capabilities/CapabilityProvider}，那是真有状态的容器（挂载 key → 提供者、
 * {@code LazyOptional} 生命周期、成批失效/复活、NBT 序列化），不是空壳。
 *
 * <p><b>唯一不能换的那一条</b>：{@code class_1508}（{@code EnderDragonPart}）→ {@code PartEntity}。
 * 原版构造器调的是 {@code super(EntityType, Level)}，而 {@code PartEntity} 只有 {@code (T parent)}；
 * 只换超类会把构造期调用变成 {@code NoSuchMethodError}，而症状落在龙身上。这条逐行打出
 * {@code INTERFACE_INJECTION_SUPER_UNSUPPORTED}，不静默跳过。
 */
final class InterfaceInjection {

    /** 表里声明了某个类要补接口、而字节最终没变：表与字节对不上，按加载器缺陷响亮失败。 */
    // 本族诊断码一律引用 failure/HostCodes 里的常量（码的字符串只在登记表里定义一次）；
    // 算我方债的那几枚走 failure/CapabilityGapCodes。这里各持一份同名常量迟早分出两个字面值。

    private static final String TABLE_RESOURCE = "dev/unimute/host/forge-interface-injection.tsv";
    private static final String PROVENANCE_RESOURCE = "dev/unimute/host/forge-interface-injection.properties";

    private static final AtomicInteger INJECTED = new AtomicInteger();
    private static final AtomicInteger CLASSES = new AtomicInteger();
    private static final AtomicInteger SUPERS = new AtomicInteger();
    private static final Set<String> APPLIED = ConcurrentHashMap.newKeySet();
    private static final Set<String> SUPER_GAPS = ConcurrentHashMap.newKeySet();
    /** 第几次加载：每次 {@link #install} 换代一次，自证行里印出来，免得两次加载的计数混成一份账。 */
    private static final AtomicInteger LOAD = new AtomicInteger();

    /** 表里针对一个原版类的两件事：要补的接口、要换成的超类（后者没写就是 {@code null}）。 */
    record Row(List<String> addedInterfaces, String superClass) {}

    /**
     * 换超类做不到的那一条，以及**为什么**。
     *
     * <p>这不是「暂时懒得做」的名单：换超类只改 {@code super_class} 这一个字段，改不了构造器里那句
     * {@code super(...)} 的实参。{@code EnderDragonPart} 的构造器传的是 {@code (EntityType, Level)}，
     * 而 {@code PartEntity} 声明的是 {@code (T parent)}——字段换了，构造期调用就对不上，报的是
     * {@code NoSuchMethodError} 且栈指向龙自己。要让这条成立必须改写构造器字节（L4 的地盘），
     * 或者补丁面（我们没有），所以这里显式记缺口。
     */
    private static final Map<String, String> SUPER_UNSUPPORTED = Map.of(
            "net/minecraftforge/entity/PartEntity",
            "原版构造器调 super(EntityType, Level)，PartEntity 只有 (T parent)：换 super_class 会把构造期调用变成 NoSuchMethodError");

    /** 内部名 → 要补的接口内部名。{@code null} 表示本次启动没装表（与「装了空表」不是一回事）。 */
    private static volatile Map<String, Row> table;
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
                throw new IOException(HostCodes.INTERFACE_INJECTION_ABSENT + ": classpath 上找不到 " + TABLE_RESOURCE
                        + "——表没随加载器发出去；「表不在」与「表是空的」是两件事，前者必须响亮");
            }
            tsv = stream.readAllBytes();
        }
        Properties declared = new Properties();
        try (InputStream stream = own.getResourceAsStream(PROVENANCE_RESOURCE)) {
            if (stream == null) {
                throw new IOException(HostCodes.INTERFACE_INJECTION_ABSENT + ": classpath 上找不到 " + PROVENANCE_RESOURCE
                        + "——没有指纹就无法判断这份表是不是我们发布的");
            }
            declared.load(stream);
        }
        String expected = declared.getProperty("product.sha256", "");
        String actual = sha256(tsv);
        if (expected.isEmpty() || !expected.equalsIgnoreCase(actual)) {
            throw new IllegalStateException(HostCodes.INTERFACE_INJECTION_PROVENANCE_MISMATCH
                    + ": 表 sha256=" + actual + "，properties 记的是 " + (expected.isEmpty() ? "(空)" : expected)
                    + "——拿着来历不明的表去补接口，错会落在模组头上");
        }
        install(parse(tsv), "product=" + actual.substring(0, 8)
                + " generator=" + declared.getProperty("generator.sha256", "").substring(0, 8)
                + " delta-classes=" + declared.getProperty("delta.classes", "?"));
    }

    /** 装表；同一份表重复安装是执行器缺陷，直接抛。 */
    static synchronized void install(Map<String, Row> source) {
        install(source, "external");
    }

    /**
     * 装表，并把它当作**一次加载的开始**：表与四个计数一起换代。
     *
     * <p>此前这里是「表装了第二次就抛」——那等于假定「一个 JVM 只加载一次」。测试里两条用例就互相打死，
     * 生产里也没人写下过这条假设。现在的口径是显式的：**一次 install 打开一代（{@code load=N}）**，
     * 同一次加载里再装第二份表才带码拒——判据是宿主加载器句柄在不在（{@code runHost} 登记、结束清掉），
     * 那是「本次加载已经开始」的唯一现成信号。
     */
    private static synchronized void install(Map<String, Row> source, String origin) {
        if (HostLoaderHandle.present()) {
            throw new IllegalStateException(HostCodes.INTERFACE_INJECTION_TABLE_TWICE + ": 本次加载已经开始"
                    + "（宿主加载器已登记），再装一份接口注入表会让「命中了几条」分不清是谁的账");
        }
        Map<String, Row> copy = new LinkedHashMap<>();
        for (Map.Entry<String, Row> entry : source.entrySet()) {
            List<String> interfaces = new ArrayList<>(new LinkedHashSet<>(entry.getValue().addedInterfaces()));
            String superClass = entry.getValue().superClass();
            if (interfaces.isEmpty() && superClass == null) {
                throw new IllegalArgumentException(HostCodes.INTERFACE_INJECTION_TABLE_EMPTY_ROW + ": " + entry.getKey()
                        + " 这一行既没有接口也没有超类——空行会把「声明了要改」变成「改了个寂寞」，必须在读表时就拒");
            }
            copy.put(entry.getKey(), new Row(List.copyOf(interfaces), superClass));
        }
        table = Map.copyOf(copy);
        provenance = origin;
        // 换代：上一条加载的计数不许跟到这一条里来——`interface-injection=3/78` 混着两条加载的命中数，
        // 读者无从知道这 3 条属于哪一次。行里带 `load=` 就是为这件事。
        LOAD.incrementAndGet();
        INJECTED.set(0);
        CLASSES.set(0);
        SUPERS.set(0);
        APPLIED.clear();
        SUPER_GAPS.clear();
    }

    /** 读 TSV：{@code 原版名<TAB>intermediary 名<TAB>加上的接口,…<TAB>换掉的超类<TAB>说明}。 */
    static Map<String, Row> parse(byte[] content) {
        Map<String, Row> parsed = new LinkedHashMap<>();
        for (String raw : new String(content, StandardCharsets.UTF_8).split("\n")) {
            String line = raw.strip();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            String[] cells = line.split("\t", -1);
            if (cells.length < 3) {
                throw new IllegalArgumentException(HostCodes.INTERFACE_INJECTION_TABLE_MALFORMED + ": 行不足三列: " + line);
            }
            List<String> interfaces = new ArrayList<>();
            if (!cells[2].isBlank()) {
                for (String name : cells[2].split(",")) {
                    String internal = name.strip().replace('.', '/');
                    if (!internal.isEmpty()) {
                        interfaces.add(internal);
                    }
                }
            }
            String superClass = null;
            if (cells.length > 3 && !cells[3].isBlank()) {
                // 第四列后面跟着「(vanilla …)」这样的注记：取第一个词，注记不参与判据。
                String first = cells[3].strip().split("\\s+", 2)[0];
                superClass = first.replace('.', '/');
            }
            if (!interfaces.isEmpty() || superClass != null) {
                parsed.put(cells[1].strip(), new Row(interfaces, superClass));
            }
        }
        return parsed;
    }

    /** 读外部文件（同一套五列格式），用于验证与试验。 */
    static Map<String, Row> read(Path file) throws IOException {
        return parse(Files.readAllBytes(file));
    }

    /**
     * 给一份字节补上表里声明给它的接口。
     *
     * @return 补完的字节；表里没有这个类、或接口本来就在，返回原字节
     */
    static byte[] apply(String internalName, byte[] original, java.util.function.Predicate<String> resolvable) {
        Map<String, Row> current = table;
        if (current == null) {
            return original;
        }
        Row row = current.get(internalName);
        if (row == null) {
            return original;
        }
        ClassReader reader = new ClassReader(original);
        Set<String> present = new LinkedHashSet<>(List.of(reader.getInterfaces()));
        List<String> missing = new ArrayList<>();
        for (String name : row.addedInterfaces()) {
            if (!present.contains(name)) {
                missing.add(name);
            }
        }
        String superNext = null;
        String wantedSuper = row.superClass();
        if (wantedSuper != null && !wantedSuper.equals(reader.getSuperName())) {
            String unsupported = SUPER_UNSUPPORTED.get(wantedSuper);
            if (unsupported != null) {
                if (SUPER_GAPS.add(internalName)) {
                    System.out.println("interface-injection super-unsupported class=" + internalName
                            + " target=" + wantedSuper + " reason=" + unsupported
                            + " (" + CapabilityGapCodes.Code.INTERFACE_INJECTION_SUPER_UNSUPPORTED.code() + ")");
                }
            } else if (!resolvable.test(wantedSuper)) {
                // 换上去就等于把一个取不到的父类写进字节：类能定义（延迟解析），第一次实例化才炸，
                // 而那时候栈在我们替原版类换的构造器上。宁可在定义期带码拒。
                throw new IllegalStateException(HostCodes.INTERFACE_INJECTION_SUPER_UNRESOLVED + ": " + internalName
                        + " 的超类要换成 " + wantedSuper + "，但宿主加载器里取不到这个类");
            } else {
                superNext = wantedSuper;
            }
        }
        if (missing.isEmpty() && superNext == null) {
            return original;
        }
        if (!APPLIED.add(internalName)) {
            throw new IllegalStateException(HostCodes.INTERFACE_INJECTION_APPLIED_TWICE + ": " + internalName
                    + " 被补了两次接口——同一个类只能有一次，否则 JVM 报 ClassFormatError 而栈指向别处");
        }
        ClassWriter writer = new ClassWriter(reader, 0);
        List<String> added = List.copyOf(missing);
        String replacedSuper = superNext;
        ClassVisitor adder = new ClassVisitor(Opcodes.ASM9, writer) {
            @Override
            public void visit(int version, int access, String name, String signature, String superName,
                    String[] interfaces) {
                Set<String> merged = new LinkedHashSet<>();
                if (interfaces != null) {
                    merged.addAll(List.of(interfaces));
                }
                merged.addAll(added);
                super.visit(version, access, name, signature, replacedSuper == null ? superName : replacedSuper,
                        merged.toArray(new String[0]));
            }
        };
        reader.accept(adder, 0);
        INJECTED.addAndGet(added.size());
        if (replacedSuper != null) {
            SUPERS.incrementAndGet();
        }
        CLASSES.incrementAndGet();
        return writer.toByteArray();
    }

    /**
     * 能力容器是否真的成了某个原版类的超类。
     *
     * <p>它回答的是「能力数据不落盘」这条缺口**有没有受影响者**：容器没注入，就没有对象挂着能力可丢，
     * 这条不该作为本次启动的缺口出现（不打印的缺口与没人读的常量一样，是噪音）。
     */
    static boolean capabilityContainerInjected() {
        // 「表还没建」与「建了但没补容器」在这里是同一个结局：没有表就没有容器进过类，本次没有能力可丢。
        // 写成 Optional 链而不是 null 早退，是因为本类的 {@link #line} 已经在用同一形状表达同一个状态
        // （table=absent 那一行），两处对「缺席」的说法必须一致。
        return Optional.ofNullable(table)
                .map(current -> current.values().stream()
                        .anyMatch(row -> "net/minecraftforge/common/capabilities/CapabilityProvider"
                                .equals(row.superClass())))
                .orElse(false);
    }

    /**
     * 启动摘要里的自证行：命中几条、**分母是谁**、覆盖几个类、表在不在、来历是什么。
     *
     * <p><b>为什么带 {@code phase}</b>：计数器只在 {@code defineClass} 前逐类累加，所以加载器构造期印出来的那一行
     * 必然全是 0——那不是「一条没注入」，是「还没开始定义」。同一行在 {@code phase=loading}（构造期）与
     * {@code phase=loaded}（入口点跑完之后）各印一次，读者才分得出「还没走到」与「走了但没命中」。
     *
     * <p><b>分母为什么印两个</b>：{@code rows} 是**表里的条数**（{@code table} 里所有行声明的接口数之和），
     * {@code classes} 是**本次真正被我们改写的类数**。运行时只有被定义到的类会命中，所以
     * {@code injected/rows} 天然小于 1；只印一个分数时，{@code 0/78} 分不清「一条没注入」与「一个类都没加载到」。
     */
    static String line(String phase) {
        Map<String, Row> current = table;
        if (current == null) {
            return "interface-injection=0/0 rows=0 classes=0 table=absent phase=" + phase
                    + "（本次启动没有接口注入表：Forge 的 IForge* 家族一个都没补进原版类，"
                    + "引用它们的模组会在链接期响亮失败）";
        }
        int rows = current.values().stream().mapToInt(row -> row.addedInterfaces().size()).sum();
        long superRows = current.values().stream().filter(row -> row.superClass() != null).count();
        return "interface-injection=" + INJECTED.get() + "/" + rows
                + " rows=" + rows + " classes=" + CLASSES.get()
                + " super-injection=" + SUPERS.get() + "/" + superRows
                + " super-gaps=" + SUPER_GAPS.size()
                + " table=present provenance=" + provenance + " load=" + LOAD.get() + " phase=" + phase;
    }

    /**
     * 自证：加载之后反射看 {@code class_1799}（{@code ItemStack}）的接口表里到底有没有 {@code IForgeItemStack}。
     *
     * <p>只有这一条能把「表读了」与「类真被改了」分开——{@link #line()} 数的是我们改了几份字节，
     * 读者一侧看到的变化必须由读者自己证明。
     */
    static String selfProof(HostClassLoader loader) {
        String probe = "net/minecraft/class_1799";
        String wanted = "net/minecraftforge/common/extensions/IForgeItemStack";
        Map<String, Row> current = table;
        if (current == null) {
            return "interface-injection self-proof class_1799=" + probe + " implements " + wanted
                    + "=no reason=table-absent load=" + LOAD.get();
        }
        if (!loader.supplies("net.minecraft.class_1799")) {
            // 「宿主里没有这个类」不是「自证失败」：没有可证的对象。把它折成 SELF_PROOF_FAILED 并抛出，
            // 等于让一次看不见变成一次判决、把整次加载打死——夹具里的宿主本来就不含这个类。
            // 判据是加载器自己的提供清单（一个返回布尔的查询），不是「反射抛了没有」：
            // 用异常当判据时，「没有这个类」与「有这个类但加载失败」长得一模一样。
            return "interface-injection self-proof class_1799=" + probe + " implements " + wanted
                    + "=unknown selfProof=not-applicable reason=host-class-absent load=" + LOAD.get()
                    + "（宿主里没有这个类：本次没有可证的对象，记我方缺口，继续加载）";
        }
        Class<?> type;
        try {
            type = Class.forName("net.minecraft.class_1799", false, loader);
        } catch (ClassNotFoundException inconsistent) {
            // 提供清单说它在、加载却抛：清单与加载器不一致，这才是我们坏了，得让人看见。
            throw new IllegalStateException(HostCodes.INTERFACE_INJECTION_SELF_PROOF_FAILED
                    + ": 提供清单里有 class_1799，加载却抛 ClassNotFoundException——索引与加载器不一致",
                    inconsistent);
        }
        boolean found = false;
        for (Class<?> implemented : type.getInterfaces()) {
            if (implemented.getName().replace('.', '/').equals(wanted)) {
                found = true;
                break;
            }
        }
        if (!found) {
            throw new IllegalStateException(HostCodes.INTERFACE_INJECTION_SELF_PROOF_FAILED
                    + ": class_1799 的接口表里没有 " + wanted + "，实际有 " + type.getInterfaces().length
                    + " 个——表装了却没生效，接口注入那一步没走到定义期");
        }
        // 第二条自证：换超类有没有真的落到类上。只看「我们改了几份字节」证明不了读者的视角，
        // 所以这里反射问一遍 class_1799 的父类是谁——它必须是那个真容器，不是 java.lang.Object。
        Class<?> actualSuper = type.getSuperclass();
        String superName = actualSuper == null ? "" : actualSuper.getName().replace('.', '/');
        String expectedSuper = "net/minecraftforge/common/capabilities/CapabilityProvider";
        if (!superName.equals(expectedSuper)) {
            throw new IllegalStateException(HostCodes.INTERFACE_INJECTION_SELF_PROOF_FAILED
                    + ": class_1799 的父类是 " + (superName.isEmpty() ? "(无)" : superName)
                    + "，表里要求的是 " + expectedSuper + "——换超类那一步没走到定义期，"
                    + "能力容器不在继承链上，getCapability 永远是空");
        }
        return "interface-injection self-proof class_1799=" + probe + " implements " + wanted + "=yes"
                + " interfaces=" + type.getInterfaces().length
                + " super=" + superName + " expected=" + expectedSuper + " ok=yes load=" + LOAD.get();
    }

    /** 表里所有被补上去的接口（内部名），给「模组引用了表里没有的接口」那条缺口用。 */
    static Set<String> declaredInterfaces() {
        Map<String, Row> current = table;
        if (current == null) {
            throw new IllegalStateException(HostCodes.INTERFACE_INJECTION_ABSENT
                    + ": 接口注入表还没装就问「补了哪些接口」——这个调用只该发生在装表之后，空集会让缺口漏报");
        }
        Set<String> all = new LinkedHashSet<>();
        current.values().forEach(row -> all.addAll(row.addedInterfaces()));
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
