package dev.unimute.preflight.host;

import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.Refusals;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 宿主类结构索引：从宿主字节码（jar 或 classes 目录）读出「类 → 父类 + 该类字节码里声明的方法
 * name+descriptor」。
 *
 * <p>四条诚实性约定：
 *
 * <ol>
 *   <li><b>只记录真实事实</b>。方法集合全部来自 ASM 读到的字节码方法表，不读宿主源码、不推断继承方法或桥接方法；
 *       父类名是字节码 {@code superName} 常量池事实，索引里没有的成员就是没有，绝不用"类存在"推导"成员存在"。</li>
 *   <li><b>父类只是一条指向，不是推断</b>。本索引只记录"这个类的直接父类是谁"，是否沿父类继续查找由注册表决定，
 *       且 v1 只走一层（见 {@link JarInjectionTargetRegistry}）。</li>
 *   <li><b>任何一个 class 解析失败就中止整次建索引</b>（{@link CorruptClassException}），绝不跳过损坏的类继续。
 *       跳过会让「注入目标缺失」与「宿主字节码损坏」这两种归因完全不同的结论混成同一种。</li>
 *   <li><b>结果确定</b>。类名与成员名都存放在排序结构里，同一宿主两次索引得到相等的快照，
 *       与 zip 条目顺序、目录遍历顺序无关。</li>
 * </ol>
 *
 * <p>范围：本索引只描述字节码事实，不持有"哪些是合法注入目标"的策略——那是
 * {@link JarInjectionTargetRegistry} 的事。
 *
 * <p>显式的范围边界（写出来而不是悄悄跳过）：jar 里 {@code META-INF/} 下的条目一律不参与索引，
 * 包括 jar 签名等元数据与 multi-release 变体（{@code META-INF/versions/N/...}）。宿主游戏 jar 不含
 * multi-release 条目；若将来需要支持，必须把"变体选择"定义成显式规则，而不是在这里猜。
 */
public final class HostClassIndex {

    private static final String CLASS_SUFFIX = ".class";
    private static final String JAR_METADATA_PREFIX = "META-INF/";
    private static final String NESTED_JAR_SUFFIX = ".jar";
    private static final int MAX_NESTED_DEPTH = 4;
    private static final String ROOT_CLASS_NAME = "java.lang.Object";
    private static final int FLAGS = ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES;

    /**
     * 一个宿主类在字节码里的事实：直接父类、声明的方法、声明的字段，以及**成员与类的访问位**。
     *
     * <p>访问位是给访问裁决用的（{@code public} / {@code private} / {@code protected} / 包私有，以及
     * {@code final}）。没有它，「这个成员能不能被注入」就只能靠猜；有了它，access widener 的
     * {@code accessible}/{@code extendable}/{@code mutable} 才有可判定的对象。
     *
     * @param classAccess 类本身的 ASM 访问位
     * @param methodAccess {@code name+descriptor} → 访问位
     * @param fieldAccess  {@code name:descriptor} → 访问位
     */
    public record ClassFacts(
            Optional<String> superClassName,
            Set<String> methods,
            Set<String> fields,
            int classAccess,
            Map<String, Integer> methodAccess,
            Map<String, Integer> fieldAccess) {
        public ClassFacts {
            Objects.requireNonNull(superClassName, "superClassName 槽位不得为空，无父类用 Optional.empty()");
            methods = Collections.unmodifiableSet(new TreeSet<>(Objects.requireNonNull(methods, "methods")));
            fields = Collections.unmodifiableSet(new TreeSet<>(Objects.requireNonNull(fields, "fields")));
            methodAccess = Collections.unmodifiableMap(new TreeMap<>(Objects.requireNonNull(methodAccess, "methodAccess")));
            fieldAccess = Collections.unmodifiableMap(new TreeMap<>(Objects.requireNonNull(fieldAccess, "fieldAccess")));
        }

        /**
         * 这个类在 class 文件里标记为接口吗（{@code ACC_INTERFACE}）。
         *
         * <p>判成员表缺没缺必须能分开这件事：接口的字段表天然为空、抽象方法在方法表里仍然占位，
         * 所以「字段为空」在接口上是常态、在具体类上才是可疑。把两者并成一个判据，
         * 要么把接口读成残废类，要么把丢表的具体类读成健康。
         */
        public boolean isInterface() {
            return (classAccess & Opcodes.ACC_INTERFACE) != 0;
        }

        /** 不带访问位的老构造：只有名字事实时用，访问裁决会因缺访问位而无法判定。 */
        public ClassFacts(Optional<String> superClassName, Set<String> methods, Set<String> fields) {
            this(superClassName, methods, fields, 0, Map.of(), Map.of());
        }

        /** 只关心方法事实时的构造：字段集为空集。 */
        public ClassFacts(Optional<String> superClassName, Set<String> methods) {
            this(superClassName, methods, Set.of(), 0, Map.of(), Map.of());
        }
    }

    /**
     * 一个类由谁提供：宿主（客户端 jar 与 libraries）、我们自己的垫片 jar，还是参评集里的某个制品。
     *
     * <p>这三者的失败含义完全不同：宿主/库里查不到是<b>我们索引漏了</b>；垫片里有但成员不全，
     * 是<b>我们的垫片面按构造就不完整</b>（{@code ForgeHooksClient} 我们只有 2 个方法、上游数百个）；
     * 制品里查不到是<b>模组自己缺类</b>。混成一栏，缺口就永远说不清归谁。
     *
     * <p>实测形态：8 个垫片类、54 条 mixin 点名在索引里查不到，索引自证写着
     * {@code coverage=HOST_INCOMPLETE libs=68 source=client-jar+libraries}——垫片 jar 不在来源里。
     * 把垫片并进来之后，它们的成员覆盖仍然是 {@link MemberCoverage#PARTIAL}，不许冒充 COMPLETE。
     */
    public enum SourceKind { HOST, LIBRARY, SHIM, SHIM_VERIFIED, ARTIFACT }

    /**
     * 一个类的**成员覆盖**：这个类的成员表是不是全的。
     *
     * <p>与「类在不在场」是两条轴：类在场（我们发得出这个类）不等于成员覆盖完整。
     * 只有 {@link #COMPLETE} 才允许把「成员 X 不存在」判给模组；{@link #PARTIAL} 一律落「我们没证」。
     */
    public enum MemberCoverage {
        /** 宿主 jar / 库 jar：成员表就是字节里的全部成员。 */
        COMPLETE,
        /** 垫片 jar，且这个类的垫片面没有逐成员核对过：缺的成员不代表宿主里没有。 */
        PARTIAL,
        /** 这个类不在任何索引源里。 */
        ABSENT
    }

    /** 归因强弱：同一个类出现在多个源里且字节码事实一致时，取更强的那一种。 */
    private static int rank(SourceKind kind) {
        return switch (kind) {
            case HOST -> 5;
            case LIBRARY -> 4;
            // 核对过的垫片面与库同级：它的成员表也被逐成员核过，但同名时仍让给宿主与库（那两份是字节原文）。
            case SHIM_VERIFIED -> 3;
            // 垫片与宿主同名时宿主赢：宿主那份成员表是全的，用它判「成员不存在」才成立。
            case SHIM -> 2;
            case ARTIFACT -> 1;
        };
    }

    /**
     * 一个索引源：标签（诊断用）、种类、路径。标签必须由调用方给，不从文件名猜——
     * 「sodium-fabric-0.5.13+mc1.20.1.jar 属于模组 sodium」是调用方的知识，不是文件名的知识。
     */
    public record IndexSource(String label, SourceKind kind, Path path) {
        public IndexSource {
            if (label == null || label.isBlank()) {
                throw new IllegalArgumentException("索引源标签不得为空");
            }
            Objects.requireNonNull(kind, "索引源种类不得为空");
            Objects.requireNonNull(path, "索引源路径不得为空");
        }

        /** 宿主源：客户端索引 jar 或 libraries 里的 jar。 */
        public static IndexSource host(Path jar) {
            return new IndexSource(jar.toAbsolutePath().normalize().getFileName().toString(), SourceKind.HOST, jar);
        }

        /** 库源：版本 json 解析出来的 libraries。与宿主源分开是为了冲突口径（库↔库可遮蔽，宿主↔任何都抛）。 */
        public static IndexSource library(Path jar) {
            return new IndexSource(jar.toAbsolutePath().normalize().getFileName().toString(), SourceKind.LIBRARY, jar);
        }

        /** 参评集里的制品源：标签是模组 id，用于把「别的制品提供」与我们自己区分开。 */
        public static IndexSource artifact(String modId, Path jar) {
            return new IndexSource(modId, SourceKind.ARTIFACT, jar);
        }

        /**
         * 我们自己的垫片源（{@code build/loader-dist/unimute-loader.jar}）。
         *
         * <p>单独一种来源而不是并进宿主：垫片类的成员表<b>按构造不全</b>，与宿主 jar 的成员表不能等价使用。
         * 混进 HOST 会让「成员不存在」的结论指向模组，而那只是我们的垫片面没写全。
         */
        public static IndexSource shim(Path jar) {
            return new IndexSource(jar.toAbsolutePath().normalize().getFileName().toString(), SourceKind.SHIM, jar);
        }
    }

    private final Map<String, ClassFacts> classes;
    private final Map<String, String> origins;
    private final Map<String, SourceKind> kinds;
    private final Map<String, Set<String>> interfaces;
    private final List<Shadowed> shadowed;

    /**
     * 别名 → 条目键：同一条目在别的命名空间里的写法。
     *
     * <p>宿主名字不由我们决定：一件制品可能整包写 intermediary、另一件整包写 mojmap，
     * 还有一件两边都写（BadOptimizations 的 fabric 与 forge 两套 mixin）。一份条目答三个名字，
     * 才不用把「制品用另一个命名空间」判成「模组写错」。
     */
    private final Map<String, String> aliases;

    private HostClassIndex(
            Map<String, ClassFacts> classes,
            Map<String, String> origins,
            Map<String, SourceKind> kinds,
            Map<String, Set<String>> interfaces,
            List<Shadowed> shadowed) {
        this(classes, origins, kinds, interfaces, shadowed, Map.of());
    }

    private HostClassIndex(
            Map<String, ClassFacts> classes,
            Map<String, String> origins,
            Map<String, SourceKind> kinds,
            Map<String, Set<String>> interfaces,
            List<Shadowed> shadowed,
            Map<String, String> aliases) {
        this.classes = Collections.unmodifiableMap(classes);
        this.origins = Collections.unmodifiableMap(origins);
        this.kinds = Collections.unmodifiableMap(kinds);
        this.interfaces = Collections.unmodifiableMap(interfaces);
        this.shadowed = List.copyOf(shadowed);
        this.aliases = Collections.unmodifiableMap(aliases);
    }

    /**
     * 让这份索引「一份条目答三个名字」：运行期真实名、intermediary、mojmap 任一写法都能查到同一条。
     *
     * <p>为什么不是三张表：三张表就有三个「查不到」的可能，而每个「查不到」都会被写成
     * 「模组的目标不存在」。合并成一张表加别名，同一事实只有一个落点，命中与不命中都只有一个答案。
     *
     * <p>别名的键不覆盖真实条目名：真条目优先，别名只在真名查不到时生效。
     */
    public HostClassIndex answering(HostNameMappings... namespaces) {
        Objects.requireNonNull(namespaces, "命名空间列表不得为空");
        Map<String, String> built = new TreeMap<>();
        for (Map.Entry<String, ClassFacts> entry : classes.entrySet()) {
            String canonical = entry.getKey();
            String internal = canonical.replace('.', '/');
            for (HostNameMappings naming : namespaces) {
                Objects.requireNonNull(naming, "映射表不得为空");
                String spelling = normalizeClassName(naming.classNameOrSame(internal));
                if (!spelling.equals(canonical) && !classes.containsKey(spelling)) {
                    built.put(spelling, canonical);
                }
            }
        }
        return new HostClassIndex(classes, origins, kinds, interfaces, shadowed, built);
    }

    /**
     * 用命名空间投影建别名：**条目键在哪个命名空间都要能答另外两种写法**。
     *
     * <p>为什么不能只用手上的映射表（{@link #answering(HostNameMappings...)}）：那几张表的 source 侧都是
     * official（混淆名），拿一份 **intermediary 键**的索引去问，什么也换不出来——实测
     * {@code minecraft-1.20.1-intermediary.jar}：7436 个类、**0 个别名**，于是任何一个 mojmap 名都答
     * 「索引里没有这个类」。而产品消费的正是这一份，所以那条消息对 ALL mojmap 名都成立，
     * 只是先由一个内部类（{@code net.minecraft.client.gui.Font$StringRenderOutput}）把它暴露出来。
     *
     * <p>投影本身已经有「三种写法互相换算」这一步（{@code mojmap ↔ official ↔ intermediary}），别名只能建在它上面：
     * 键是 intermediary 时，它先反查到 official，再换到 mojmap。
     */
    public HostClassIndex answering(HostMemberProjection projection) {
        Objects.requireNonNull(projection, "投影不得为空");
        Map<String, String> built = new TreeMap<>(aliases);
        for (String canonical : classes.keySet()) {
            for (String spelling : projection.namespaceSpellings(canonical.replace('.', '/')).values()) {
                String normalized = normalizeClassName(spelling);
                if (!normalized.equals(canonical) && !classes.containsKey(normalized)) {
                    built.put(normalized, canonical);
                }
            }
        }
        return new HostClassIndex(classes, origins, kinds, interfaces, shadowed, built);
    }

    /**
     * 用索引 jar 自带的「同一类型的两个名字」表补别名（{@link HostTypeAliases}）。
     *
     * <p>为什么需要它：索引的键是 intermediary（{@code net/minecraft/class_7833}），而模组音器里写的是
     * mojmap 或 yarn 名（{@code com.mojang.math.Axis}）。779 条 {@code TARGET_CLASS_ABSENT} 逐条重算过：
     * 只按字面名查解析 390 条，加这张表 556 条——**多出来的 166 条一次都没被判「类存在」，不是类不存在，是表少了一层**。
     *
     * <p>三条边界，全部落在代码里而不是口头上：
     * <ol>
     *   <li><b>真名优先</b>：只有该写法还不是条目键时才建别名，条目键永远答自己；</li>
     *   <li><b>目标必须在索引里</b>：别名的靶子不是条目键就不建，计入 {@code target.absent}——没有靶子
     *       的别名只会把「我这里没有这个类」拖到下一步，不如当场数出来；</li>
     *   <li><b>只用于类，不用于成员</b>：成员能否命中仍由 {@link HostMemberProjection} 与名字+描述符判，
     *       别名表没有成员行。</li>
     * </ol>
     *
     * <p>不做反方向投影：一个 intermediary 名可能对应多个别名（实测 {@code class_1017} 同时对应
     * {@code BlendState} 与 {@code BlendFuncState}），反推要在它们之间挑一个，挑错会让下游按错名字判成员。
     */
    public HostClassIndex answering(HostTypeAliases aliases) {
        return answeringWithAudit(aliases).index();
    }

    /** 同 {@link #answering(HostTypeAliases)}，但把「建了几条、跳过几条、为什么跳」一起带出来。 */
    public AliasOutcome answeringWithAudit(HostTypeAliases aliases) {
        Objects.requireNonNull(aliases, "别名表不得为空");
        Map<String, String> built = new TreeMap<>(this.aliases);
        // 顺序就是优先级：名字表（生成式、完整）→ 旧 mojmap 表 → yarn 表。
        // 先落的先赢，后面的遇到同一个写法只计数不覆盖，所以「三张表各建了几条」能分开报。
        int[] name = applyTable(built, aliases.nameIndex());
        int[] mojmap = applyTable(built, aliases.mojmap());
        int[] yarn = applyTable(built, aliases.yarn());
        return new AliasOutcome(
                new HostClassIndex(classes, origins, kinds, interfaces, shadowed, built),
                name[0], name[1], name[2],
                mojmap[0], mojmap[1], mojmap[2],
                yarn[0], yarn[1], yarn[2]);
    }

    /** 把一张表落进别名：返回 {建成, 靶子不在索引, 被真名或已有别名挡住}。 */
    private int[] applyTable(Map<String, String> built, Map<String, String> table) {
        int applied = 0;
        int targetAbsent = 0;
        int shadowed = 0;
        for (Map.Entry<String, String> row : table.entrySet()) {
            String spelling = normalizeClassName(row.getKey());
            String canonical = normalizeClassName(row.getValue());
            if (!classes.containsKey(canonical)) {
                targetAbsent++;
                continue;
            }
            if (classes.containsKey(spelling)) {
                shadowed++;
                continue;
            }
            String previous = built.get(spelling);
            if (previous != null) {
                if (!previous.equals(canonical)) {
                    shadowed++;
                }
                continue;
            }
            built.put(spelling, canonical);
            applied++;
        }
        return new int[] {applied, targetAbsent, shadowed};
    }

    /**
     * 一次别名落地的账：每张表各建了几条、因为靶子不在索引里跳过几条、因为真名或已有别名挡住几条。
     *
     * <p>{@code target.absent} 不是「忽略」而是「我们的索引里没有这个类的条目」——它是下一层缺口，
     * 必须显式带出来，否则「名字表装了 N 行」会被误读成「N 个名字都能查到」。
     */
    public record AliasOutcome(
            HostClassIndex index,
            int nameIndexApplied,
            int nameIndexTargetAbsent,
            int nameIndexShadowed,
            int applied,
            int targetAbsent,
            int literalShadowed,
            int yarnApplied,
            int yarnTargetAbsent,
            int yarnLiteralShadowed) {

        public String describe() {
            return "alias.applied nameIndex=" + nameIndexApplied
                    + " mojmap=" + applied + " yarn=" + yarnApplied
                    + " skipped target.absent=" + (nameIndexTargetAbsent + targetAbsent + yarnTargetAbsent)
                    + " literal.shadowed=" + (nameIndexShadowed + literalShadowed + yarnLiteralShadowed);
        }
    }

    /** 这条条目还被多少个别名答到（报表里看「一份条目答几个名字」用）。 */
    public int aliasCount() {
        return aliases.size();
    }

    /** 任一命名空间写法 → 条目键（点分）；不在索引里时原样返回。 */
    public String canonicalName(String className) {
        return canonicalOf(normalizeClassName(className));
    }

    /** 这个写法指向的条目键；本身就是条目键时返回自己。 */
    private String canonicalOf(String className) {
        return aliases.getOrDefault(className, className);
    }

    /**
     * 被遮蔽的类：同一个类出现在两个**非宿主**源里且字节码事实不同，按源顺序先到者胜，后者记一行。
     *
     * <p>为什么库↔库不抛：真启动时两个 gson 都在 classpath 上，JVM 用第一个能加载到的，第二个永远用不到。
     * 我们比 JVM 更严格，等于把一个能跑的启动判成崩溃。但**不许静默**——静默丢类会让人以为某个库
     * 压根没被索引到，那是一笔假账。
     *
     * @param className        被遮蔽的类（点分二进制名）
     * @param keptSource       实际提供它的源
     * @param discardedSource  被丢弃的源
     */
    public record Shadowed(String className, String keptSource, String discardedSource) {

        /** 台账行：一行一个被遮蔽的类。 */
        public String line() {
            return "shadowed " + className + " from " + discardedSource + "（保留 " + keptSource + "）";
        }
    }

    /** 被遮蔽的类（非宿主源之间先到者胜的那些），按被丢弃的顺序排列，供报表逐行打印。 */
    public List<Shadowed> shadowed() {
        return shadowed;
    }

    /** 两份宿主 jar 里同名 class 的字节码事实不一致：合并只能靠取舍，所以拒绝。 */
    public static final class ConflictingClassException extends IllegalStateException {

        private static final long serialVersionUID = 1L;

        ConflictingClassException(String className, String firstOrigin, String secondOrigin) {
            super("宿主类 " + className + " 同时出现在两份宿主源里且字节码事实不一致（" + firstOrigin + " / "
                    + secondOrigin + "）；拒绝合并而不是静默选中一份");
        }
    }

    /** 宿主的 class 字节码无法解析：建索引中止，而不是跳过该 class。 */
    public static final class CorruptClassException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        private final String origin;

        CorruptClassException(String origin, RuntimeException cause) {
            super("宿主 class 无法解析，中止建索引（不跳过损坏的 class）: " + origin + "；原因: " + cause, cause);
            this.origin = origin;
        }

        /** 出问题的 class 在宿主内的定位（jar 条目路径或相对 classes 目录的路径）。 */
        public String origin() {
            return origin;
        }
    }

    /** 从宿主 jar 建索引；条目顺序不影响结果。 */
    public static HostClassIndex ofJar(Path jarPath) throws IOException {
        return ofJars(List.of(jarPath));
    }

    /**
     * 从一组宿主 jar 建一份合并索引（客户端索引 jar + {@code libraries} 下真正被宿主加载的 jar）。
     *
     * <p>合并判据是「同名类必须字节码事实完全一致」：同名但事实不同意味着两份 jar 不是同一代宿主字节码，
     * 或者其中一份没按命名空间投影；那种情况下合并只能靠取舍，取舍会把错误埋进索引，所以直接抛
     * {@link ConflictingClassException} 并写出两个来源。
     *
     * <p>每个类的来源记在 {@link #originOf} 里：诊断「这个类是从哪儿来的」不能靠猜。
     */
    public static HostClassIndex ofJars(List<Path> jarPaths) throws IOException {
        Objects.requireNonNull(jarPaths, "宿主 jar 列表不得为空");
        if (jarPaths.isEmpty()) {
            throw new IllegalArgumentException("宿主 jar 列表不得为空");
        }
        List<IndexSource> sources = new ArrayList<>();
        for (Path candidate : jarPaths) {
            sources.add(IndexSource.host(candidate));
        }
        return ofSources(sources);
    }

    /**
     * 从一组**带标签的**索引源建一份合并索引：宿主源与参评集里的制品源可以混在一起。
     *
     * <p>为什么要把别的制品并进来：iris 注 sodium、indium 注 sodium 是渲染组最常见的跨模组注入，
     * 这些目标类<b>永远不在宿主 jar 里</b>，靠宿主索引一辈子解不到。并进来之后仍然能分清是谁提供的
     * （{@link #kindOf}），所以「宿主漏了」与「模组缺类」不会混成一栏。
     *
     * <p>合并判据沿用同名类必须字节码事实完全一致：不一致就是两份不是同一代字节码，只能靠取舍合并，
     * 而取舍会把错误埋进索引，所以抛 {@link ConflictingClassException} 并写出两个来源。
     *
     * <p>宿主优先：一个类同时出现在宿主源与制品源里且事实一致时，归类记 {@link SourceKind#HOST}——
     * 「宿生提供了它」是更强的事实，不该因为制品里也有一份就降级成制品提供。
     *
     * <p>内嵌 jar：Fabric 的 bundle 制品（例如 {@code fabric-api}）把子模块放在
     * {@code META-INF/jars/*.jar} 里，类不在外层 jar 的条目上。所以扫 jar 时对 {@code META-INF/jars/}
     * 下的 {@code .jar} 条目递归进去，最多 {@value #MAX_NESTED_DEPTH} 层；超过就抛异常而不是猜一层。
     */
    public static HostClassIndex ofSources(List<IndexSource> sources) throws IOException {
        Objects.requireNonNull(sources, "索引源列表不得为空");
        if (sources.isEmpty()) {
            throw new IllegalArgumentException("索引源列表不得为空");
        }
        Map<String, ClassFacts> index = new TreeMap<>();
        Map<String, String> origins = new TreeMap<>();
        Map<String, SourceKind> kinds = new TreeMap<>();
        Map<String, Set<String>> interfaces = new TreeMap<>();
        List<Shadowed> shadowed = new ArrayList<>();
        Set<String> declaredShims = new TreeSet<>();
        Set<String> declaredVerifiedShims = new TreeSet<>();
        for (IndexSource source : sources) {
            Path jar = requirePath(source.path(), "source.path");
            if (!Files.isRegularFile(jar)) {
                throw new IllegalArgumentException("索引源不是文件: " + source.label());
            }
            try (InputStream raw = Files.newInputStream(jar)) {
                indexJarStream(raw, 0, source, index, origins, kinds, interfaces, shadowed, false);
            }
            // 索引 jar 自己带着「哪些类是垫片」的两张表（由 HostIndexJarBuilder 写）。读它才算消费了产出方的事实：
            // 不读的话，从索引 jar 建出来的索引一律把垫片类当成宿主字节原文，于是「垫片少一个成员」会被判成
            // 「宿主没有这个成员」，最后记到模组头上。老格式产物没有这两张表，那就是空集合——不影响任何判据。
            declaredShims.addAll(HostIndexJarBuilder.shimClassesOf(jar));
            declaredVerifiedShims.addAll(HostIndexJarBuilder.verifiedShimClassesOf(jar));
        }
        return new HostClassIndex(index, origins, kinds, interfaces, shadowed)
                .withShimClasses(declaredShims)
                .withVerifiedShimClasses(declaredVerifiedShims);
    }

    /**
     * 从**本批制品**建索引：同名类先到者胜，被丢的那份进 {@link #shadowed()}。
     *
     * <p>为什么制品之间允许先到者胜，而宿主源之间不允许：Fabric 给每个模组各自的类加载器，
     * 两个模组各带一份同名类、字节不同，在运行期都是合法的（各自加载自己那份）。索引只是一张查表，
     * 取先到的那份不改变任何模组的解析结果，而抛异常会把一个能跑的批次判死——那正是「把我们的判据错误
     * 算成模组的问题」的老路。取舍不是静默的：被丢的那份逐条记 {@link Shadowed}。
     */
    public static ArtifactIndex ofArtifacts(List<IndexSource> sources) throws IOException {
        Objects.requireNonNull(sources, "制品索引源不得为空");
        if (sources.isEmpty()) {
            throw new IllegalArgumentException("制品索引源不得为空");
        }
        Map<String, ClassFacts> index = new TreeMap<>();
        Map<String, String> origins = new TreeMap<>();
        Map<String, SourceKind> kinds = new TreeMap<>();
        Map<String, Set<String>> interfaces = new TreeMap<>();
        List<Shadowed> shadowed = new ArrayList<>();
        List<FailedSource> failed = new ArrayList<>();
        for (IndexSource source : sources) {
            if (source.kind() != SourceKind.ARTIFACT) {
                throw new IllegalArgumentException(
                        "ofArtifacts 只收制品源，收到 " + source.kind() + "（" + source.label() + "）");
            }
            Path jar = requirePath(source.path(), "source.path");
            if (!Files.isRegularFile(jar)) {
                throw new IllegalArgumentException("索引源不是文件: " + source.label());
            }
            // 逐源独立读，成功才合并：读到一半挂掉的 jar 一个条目都不许留下。
            // 留在索引里的半份数据会让某个类的 super 链来自一个我们其实拒绝了的制品，
            // 那种错最后表现为「注入打到了不该打的地方」，而且查不出来源。
            Map<String, ClassFacts> one = new TreeMap<>();
            Map<String, String> oneOrigins = new TreeMap<>();
            Map<String, SourceKind> oneKinds = new TreeMap<>();
            Map<String, Set<String>> oneInterfaces = new TreeMap<>();
            List<Shadowed> oneShadowed = new ArrayList<>();
            try (InputStream raw = Files.newInputStream(jar)) {
                indexJarStream(raw, 0, source, one, oneOrigins, oneKinds, oneInterfaces, oneShadowed, true);
            } catch (IOException | CorruptClassException unreadable) {
                // 只接这两种：读不动（IO/坏 zip）与类字节坏。别的 RuntimeException 是**我们自己的**缺陷，
                // 在这里接住就等于把它伪装成「模组 jar 读不了」，那正是本项目最贵的一类误判。
                // 记录走唯一拒绝汇：`Refusals.capabilityGap` 决定这个码归谁（MOD_ARCHIVE_UNREADABLE → 模组缺陷），
                // 调用方原样收下这条记录去打印，不必从异常消息里再解析一遍码。
                failed.add(new FailedSource(source, Refusals.capabilityGap(
                        "host-index",
                        "制品索引源必须可读：读不动的那一件一个类都不进表",
                        "CLS-006",
                        Refusals.MOD_ARCHIVE_UNREADABLE,
                        source.label(),
                        unreadable.getClass().getSimpleName() + ": " + unreadable.getMessage(),
                        // 这一条讲的是「那一件制品读不动」，不是「我们对宿主看过多少」：MOD_ARCHIVE_UNREADABLE
                        // 没有视野降级对家（它在 AttributionTable 里定死为模组缺陷），带视野也不会改判。
                        // 所以这里如实给出「没有视野可表态」，而不是借一台别的证据把话说圆。
                        dev.unimute.failure.ViewEvidence.unknown())));
                continue;
            }
            for (Map.Entry<String, ClassFacts> entry : one.entrySet()) {
                ClassFacts previous = index.putIfAbsent(entry.getKey(), entry.getValue());
                if (previous != null && !previous.equals(entry.getValue())) {
                    shadowed.add(new Shadowed(entry.getKey(), origins.get(entry.getKey()), source.label()));
                }
                origins.putIfAbsent(entry.getKey(), oneOrigins.get(entry.getKey()));
                SourceKind incoming = oneKinds.get(entry.getKey());
                kinds.merge(entry.getKey(), incoming,
                        (existing, candidate) -> rank(existing) >= rank(candidate) ? existing : candidate);
                interfaces.computeIfAbsent(entry.getKey(), key -> new TreeSet<>())
                        .addAll(oneInterfaces.getOrDefault(entry.getKey(), Set.of()));
            }
            shadowed.addAll(oneShadowed);
        }
        return new ArtifactIndex(new HostClassIndex(index, origins, kinds, interfaces, shadowed), failed);
    }

    /**
     * 读「库清单」：一行一个 jar 的绝对路径，空行与 {@code #} 开头的注释行忽略。
     *
     * <p>为什么清单由外部给、我们不解析版本 json：版本 json 的库解析归宿主加载器，两处各解析一遍
     * 就是两套判据，迟早对不上——对不上的表现是「某个库类型不在索引里」，看起来像索引的错。
     * 这里只认路径列表这一种形态；清单里少一个 jar 就直接抛，不跳过，
     * 因为「索引少了一个 jar」等于「一堆注入目标被判成声明在宿主之外」。
     */
    public static List<IndexSource> readLibraryList(Path listFile) throws IOException {
        Path file = requirePath(listFile, "libraryList");
        if (!Files.isRegularFile(file)) {
            throw new IllegalArgumentException("库清单不是文件: " + file.getFileName());
        }
        List<IndexSource> sources = new ArrayList<>();
        for (String raw : Files.readAllLines(file, java.nio.charset.StandardCharsets.UTF_8)) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            Path jar = Path.of(line);
            if (!Files.isRegularFile(jar)) {
                throw new IllegalArgumentException("库清单里的 jar 不存在: " + line);
            }
            sources.add(IndexSource.library(jar));
        }
        if (sources.isEmpty()) {
            throw new IllegalArgumentException("库清单是空的: " + file.getFileName());
        }
        return sources;
    }

    /**
     * 用「本次加载真正会定义的全部制品类」建索引：外层制品 + 全部嵌套模块（JiJ）合成<b>一个</b>集合。
     *
     * <p>为什么必须在这一处合成：注入目标可能声明在同制品的另一模块里（c2me 的
     * {@code c2me.…ChunkDataSerializer} 就是这样），运行期它由 {@code ModClassLoader} 定义出来，
     * 静态模型却只看得见外层 jar。两个模块各拼一半表时，先拼到的那一半决定谁被报成「类不存在」——
     * 而「类不存在」是唯一一个会把责任推给模组的结论。
     *
     * <p>入参刻意是「名字集合 + 取字节的函数」而不是某个加载器类型：调用方
     * （{@code LoaderPipeline}，只有那一个地方）把 {@code ModClassLoader.loadedClassNames()} 与
     * {@code classBytesOf(internalName)} 直接传进来，L3 这层不认识加载器，也不该认识。
     *
     * <p>名字集合里有、却取不到字节，说明调用方给的是一份自相矛盾的清单：直接抛，不跳过。
     * 跳过会让「这个类不存在」与「我们没取到它」在报表上长得一模一样。
     *
     * @param modId     制品 id（作为索引里的来源标签，出码时能指出这个类是谁提供的）
     * @param artifact  该制品在磁盘上的 jar（嵌套模块的字节物理上就在它里面，所以路径是真的）
     * @param classNames 本次加载会定义的全部类（内部名，{@code a/b/C}）
     * @param bytesOf   按内部名取字节；取不到返回 {@code null}
     */
    public static HostClassIndex ofLoadedClasses(
            String modId, Path artifact, Set<String> classNames, Function<String, byte[]> bytesOf) {
        if (modId == null || modId.isBlank()) {
            throw new IllegalArgumentException("制品 id 不得为空");
        }
        String label = modId;
        Path jar = requirePath(artifact, "artifact");
        Objects.requireNonNull(classNames, "classNames 不得为空");
        Objects.requireNonNull(bytesOf, "bytesOf 不得为空");
        Map<String, ClassFacts> index = new TreeMap<>();
        Map<String, String> origins = new TreeMap<>();
        Map<String, SourceKind> kinds = new TreeMap<>();
        Map<String, Set<String>> interfaces = new TreeMap<>();
        IndexSource source = IndexSource.artifact(label, jar);
        for (String internalName : new TreeSet<>(classNames)) {
            byte[] bytes = bytesOf.apply(internalName);
            if (bytes == null) {
                throw new IllegalStateException("制品 " + label + " 的类清单包含 " + internalName
                        + "，但取不到它的字节：清单与字节不是同一份快照，不能拿它当索引基准");
            }
            indexClass(bytes, internalName + CLASS_SUFFIX, source, index, origins, kinds, interfaces, List.<Shadowed>of(),
                    false);
        }
        return new HostClassIndex(index, origins, kinds, interfaces, List.of());
    }

    /**
     * 把一批制品类并进这份索引：仍是<b>一张表</b>，不是第二张表。
     *
     * <p>为什么必须能并：一次加载的类集合 = 宿主 + 库 + 若干制品（每个制品还带嵌套模块）。
     * 「每个来源各建一份索引」看起来整齐，实际是把「查不到」变成三个可能的来源，而每个都会被写成
     * 「模组的目标不存在」。所以只有一张表，来源之间的取合一并把事情。
     *
     * <p>冲突口径沿用既有约定：宿主↔任何、制品↔制品同名且事实不同即抛（{@link ConflictingClassException}）；
     * 别名表原样保留，并入的条目会补上它在各命名空间里的写法。
     */
    public HostClassIndex plusLoadedClasses(
            String modId, Path artifact, Set<String> classNames, Function<String, byte[]> bytesOf) {
        if (modId == null || modId.isBlank()) {
            throw new IllegalArgumentException("制品 id 不得为空");
        }
        Path jar = requirePath(artifact, "artifact");
        Objects.requireNonNull(classNames, "classNames 不得为空");
        Objects.requireNonNull(bytesOf, "bytesOf 不得为空");
        Map<String, ClassFacts> merged = new TreeMap<>(classes);
        Map<String, String> mergedOrigins = new TreeMap<>(origins);
        Map<String, SourceKind> mergedKinds = new TreeMap<>(kinds);
        Map<String, Set<String>> mergedInterfaces = new TreeMap<>();
        interfaces.forEach((key, value) -> mergedInterfaces.put(key, new TreeSet<>(value)));
        List<Shadowed> mergedShadowed = new ArrayList<>(shadowed);
        IndexSource source = IndexSource.artifact(modId, jar);
        for (String internalName : new TreeSet<>(classNames)) {
            byte[] bytes = bytesOf.apply(internalName);
            if (bytes == null) {
                throw new IllegalStateException("制品 " + modId + " 的类清单包含 " + internalName
                        + "，但取不到它的字节：清单与字节不是同一份快照，不能拿它当索引基准");
            }
            indexClass(bytes, internalName + CLASS_SUFFIX, source, merged, mergedOrigins, mergedKinds,
                    mergedInterfaces, mergedShadowed, false);
        }
        return new HostClassIndex(merged, mergedOrigins, mergedKinds, mergedInterfaces, mergedShadowed, aliases);
    }

    /** 从宿主 classes 目录（例如 {@code build/classes/java/test}）建索引；遍历顺序不影响结果。 */
    public static HostClassIndex ofClassesDirectory(Path classesRoot) throws IOException {
        Path root = requirePath(classesRoot, "classesRoot");
        if (!Files.isDirectory(root)) {
            throw new IllegalArgumentException("宿主 classes 目录不存在或不是目录: " + root.getFileName());
        }
        Map<String, ClassFacts> index = new TreeMap<>();
        Map<String, String> origins = new TreeMap<>();
        Map<String, SourceKind> kinds = new TreeMap<>();
        Map<String, Set<String>> interfaces = new TreeMap<>();
        IndexSource source = new IndexSource(root.getFileName().toString(), SourceKind.HOST, root);
        try (Stream<Path> files = Files.walk(root)) {
            for (Path file : files.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(CLASS_SUFFIX))
                    .sorted()
                    .toList()) {
                indexClass(
                        Files.readAllBytes(file),
                        relativeEntry(root, file),
                        source,
                        index,
                        origins,
                        kinds,
                        interfaces,
                        List.<Shadowed>of(),
                        false);
            }
        }
        return new HostClassIndex(index, origins, kinds, interfaces, List.of());
    }

    /**
     * 把整份索引换到另一套命名空间（例如宿主 jar 是混淆名、选择器写的是 intermediary）。
     *
     * <p>为什么不是「查的时候再翻译一次」：解析器要沿继承链走、要按成员文本比对，
     * 每一处都翻译一次意味着每处都可能漏翻一次——而漏翻的表现正是「索引里没有这个类」，
     * 一句与事实相反的结论。**把命名换一次，之后所有判据都在同一套名字里工作。**
     *
     * <p>换名只改名字，不改事实：方法/字段集合、访问位、父类、接口、来源全部照旧，只是拼写换成本命名空间。
     * 映射表里没有对照的类保留原名（JDK、libraries 与本来就未混淆的类）。
     */
    public HostClassIndex inNamespace(HostNameMappings naming) {
        Objects.requireNonNull(naming, "映射表不得为空");
        Map<String, ClassFacts> renamed = new LinkedHashMap<>();
        Map<String, String> renamedOrigins = new LinkedHashMap<>();
        Map<String, SourceKind> renamedKinds = new LinkedHashMap<>();
        Map<String, Set<String>> renamedInterfaces = new LinkedHashMap<>();
        for (Map.Entry<String, ClassFacts> entry : classes.entrySet()) {
            String source = entry.getKey();
            String sourceInternal = source.replace('.', '/');
            String target = normalizeClassName(naming.classNameOrSame(sourceInternal));
            renamed.put(target, factsIn(naming, sourceInternal, entry.getValue()));
            renamedOrigins.put(target, origins.getOrDefault(source, target));
            Optional.ofNullable(kinds.get(source)).ifPresent(kind -> renamedKinds.put(target, kind));
            Set<String> declared = interfaces.get(source);
            if (declared != null) {
                Set<String> mapped = new TreeSet<>();
                for (String declaredInterface : declared) {
                    mapped.add(normalizeClassName(naming.classNameOrSame(declaredInterface.replace('.', '/'))));
                }
                renamedInterfaces.put(target, mapped);
            }
        }
        return new HostClassIndex(renamed, renamedOrigins, renamedKinds, renamedInterfaces, shadowed);
    }

    private static ClassFacts factsIn(HostNameMappings naming, String source, ClassFacts facts) {
        Set<String> methods = new TreeSet<>();
        Map<String, Integer> methodAccess = new TreeMap<>();
        for (String method : facts.methods()) {
            int paren = method.indexOf('(');
            String name = paren > 0 ? method.substring(0, paren) : method;
            String descriptor = paren > 0 ? method.substring(paren) : "";
            String renamed = naming.methodName(source, name, descriptor) + naming.remapDescriptor(descriptor);
            methods.add(renamed);
            Optional.ofNullable(facts.methodAccess().get(method))
                    .ifPresent(access -> methodAccess.put(renamed, access));
        }
        Set<String> fields = new TreeSet<>();
        Map<String, Integer> fieldAccess = new TreeMap<>();
        for (String field : facts.fields()) {
            int colon = field.indexOf(':');
            String name = colon > 0 ? field.substring(0, colon) : field;
            String descriptor = colon > 0 ? field.substring(colon + 1) : "";
            String renamed = naming.fieldName(source, name, descriptor) + ":" + naming.remapDescriptor(descriptor);
            fields.add(renamed);
            Optional.ofNullable(facts.fieldAccess().get(field))
                    .ifPresent(access -> fieldAccess.put(renamed, access));
        }
        return new ClassFacts(
                facts.superClassName().map(name -> normalizeClassName(naming.classNameOrSame(name.replace('.', '/')))),
                methods,
                fields,
                facts.classAccess(),
                methodAccess,
                fieldAccess);
    }

    public Set<String> classNames() {
        return Collections.unmodifiableSet(new TreeSet<>(classes.keySet()));
    }

    public int classCount() {
        return classes.size();
    }

    public boolean declaresClass(String className) {
        return classes.containsKey(normalizeClassName(className));
    }

    /**
     * 该类的字节码事实：直接父类名与声明的方法（含 {@code <init>} / {@code <clinit>}，原样保留字面名称）。
     *
     * <p>入参先归一到条目键的点分写法再查——{@code net/minecraft/class_1} 与
     * {@code net.minecraft.class_1} 是同一个类的两种写法，只有一种能命中就会让「我们查了」变成
     * 「没有这个类」。这条缺口在 {@code HostIndexJarBuilderTest} 两条用例上各露过一次。
     *
     * @return 空 Optional 表示宿主里没有这个类
     */
    public Optional<ClassFacts> facts(String className) {
        return Optional.ofNullable(classes.get(canonicalOf(normalizeClassName(className))));
    }

    /**
     * 该类字节码里声明的方法（含 {@code <init>} / {@code <clinit>}，原样保留字面名称）。
     *
     * @return 空 Optional 表示宿主里没有这个类；有类但没有方法时返回空集合
     */
    public Optional<Set<String>> declaredMethods(String className) {
        return facts(className).map(ClassFacts::methods);
    }

    /**
     * 该类字节码里声明的字段（{@code name+descriptor}）。
     *
     * @return 空 Optional 表示宿主里没有这个类；有类但没有字段时返回空集合
     */
    public Optional<Set<String>> declaredFields(String className) {
        return facts(className).map(ClassFacts::fields);
    }

    /**
     * 这份索引里是否有<b>任何一个</b>类声明了字段。
     *
     * <p>它是「字段表有没有被采到」的全局自证：一份真实的客户端 jar 上「所有类零字段」不可能成立，
     * 所以这个值为假时，任何「这个字段不存在」的结论都没有依据——那是我们的视野缺了一整列，
     * 不是模组写错了。调用方只在成员查不到时才问它，所以不做缓存：一次全表遍历，
     * 比多存一份可能与索引不同步的布尔安全。
     */
    public boolean declaresFieldsAnywhere() {
        for (ClassFacts facts : classes.values()) {
            if (!facts.fields().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /**
     * 这个类的事实来自哪份宿主源（jar 文件名或 classes 目录名）。
     *
     * @return 空 Optional 表示宿主里没有这个类
     */
    public Optional<String> originOf(String className) {
        return Optional.ofNullable(origins.get(canonicalOf(normalizeClassName(className))));
    }

    /**
     * 这个类是宿主提供的，还是参评集里某个制品提供的。
     *
     * @return 空 Optional 表示这个类不在索引里（哪个源都没有）
     */
    public Optional<SourceKind> kindOf(String className) {
        return Optional.ofNullable(kinds.get(canonicalOf(normalizeClassName(className))));
    }

    /**
     * 这个类的**成员表**全不全：只有宿主 jar 与库 jar 里的类才是 {@link MemberCoverage#COMPLETE}。
     *
     * <p>这条判据只回答「成员」，不回答「类在不在场」：垫片类是我们在场的证据（我们发得出这个类），
     * 但它的成员表按构造不全，所以「它没有成员 X」不许当结论。
     */
    public MemberCoverage memberCoverage(String className) {
        return switch (kindOf(className).orElse(null)) {
            case HOST, LIBRARY, SHIM_VERIFIED -> MemberCoverage.COMPLETE;
            case SHIM -> MemberCoverage.PARTIAL;
            case null, default -> MemberCoverage.ABSENT;
        };
    }

    /**
     * 把一批类标成垫片来源，返回新索引（同一份事实表）。
     *
     * <p>为什么需要这条：从**索引 jar** 建索引时，一个 jar 只有一个来源种类，读不到每个类原来的来源。
     * 索引 jar 因此自带 {@code META-INF/unimute-shim-classes.tsv}，消费方按那张表把对应类重标成
     * {@link SourceKind#SHIM}——不改任何字节码事实，只改「这个类的成员表算不算全」。
     */
    public HostClassIndex withShimClasses(java.util.Set<String> dottedClassNames) {
        return relabelShim(dottedClassNames, SourceKind.SHIM);
    }

    /**
     * 把一批垫片类标成**已核对**：它们的成员表按上游 API 面逐成员核过，覆盖可以当 {@link MemberCoverage#COMPLETE}。
     *
     * <p>为什么需要第二档：{@link #withShimClasses} 把整个垫片面按 {@code PARTIAL} 处理是对的——我们手写的
     * 垫片类普遍不全。但垫片面是会补齐的（L5e 正在按类补），补完之后「这个类没有成员 X」就已经是真结论了。
     * 没有这一档，{@code cov(shim)} 永远只有 PARTIAL 一个值，那个刻度就不是判据，只是一个数。
     *
     * <p>核对的事实由**产出方**声明（loader-dist 里的 {@code META-INF/unimute-shim-complete.tsv}），不由消费方猜：
     * 索引自己不许把一个类升级成 COMPLETE，它没有核对上游 API 面的能力。
     */
    public HostClassIndex withVerifiedShimClasses(java.util.Set<String> dottedClassNames) {
        return relabelShim(dottedClassNames, SourceKind.SHIM_VERIFIED);
    }

    /**
     * 重标来源种类。名单**只由产出方给**（索引 jar 里的两张垫片表），这里不再判「这个类像不像垫片」：
     * 从索引 jar 建索引时全部条目都只有一个来源（HOST），判不出来，而判错的方向是把我们自己的垫片面
     * 当成字节原文——那正是这一整条线要修的病。
     */
    private HostClassIndex relabelShim(java.util.Set<String> dottedClassNames, SourceKind target) {
        Objects.requireNonNull(dottedClassNames, "垫片类名单不得为空");
        if (dottedClassNames.isEmpty()) {
            return this;
        }
        Map<String, SourceKind> relabelled = new TreeMap<>(kinds);
        int relabelledCount = 0;
        for (String name : dottedClassNames) {
            String key = canonicalOf(normalizeClassName(name));
            if (!classes.containsKey(key)) {
                continue;
            }
            if (relabelled.get(key) != target) {
                relabelled.put(key, target);
                relabelledCount++;
            }
        }
        if (relabelledCount == 0) {
            return this;
        }
        return new HostClassIndex(classes, origins, relabelled, interfaces, shadowed, aliases);
    }

    /**
     * 这些成员选择器里，哪些**不在这份索引的这个类上**（{@code name(desc)} 或裸名）。
     *
     * <p>给 {@link ShimCoverage} 回答「差哪些成员」用：只给计数的话，下一次要补垫片面的人还得再查一遍。
     * 判据只看这个类自己的成员表（方法键是 {@code name+descriptor}），不走继承链——这里要的是
     * 「我们手上有没有写这个成员」，不是「运行期能不能调到它」。
     *
     * <p>类不在索引里时，被要过的每一个成员都答不上——这是 {@code ABSENT} 那一档的本义。
     */
    public java.util.List<String> absentMembers(String className, java.util.Collection<String> selectors) {
        Optional<ClassFacts> facts = facts(className);
        Set<String> methods = facts.map(ClassFacts::methods).orElseGet(Set::of);
        Set<String> fields = facts.map(ClassFacts::fields).orElseGet(Set::of);
        java.util.List<String> missing = new ArrayList<>();
        for (String selector : selectors) {
            String text = selector.trim();
            int paren = text.indexOf('(');
            boolean present = paren >= 0
                    ? methods.contains(text.substring(0, paren) + text.substring(paren))
                    : methods.stream().anyMatch(key -> key.startsWith(text + "(")) || fields.contains(text);
            if (!present) {
                missing.add(text);
            }
        }
        return java.util.List.copyOf(missing);
    }

    /**
     * 垫片面的**库存**：索引里被标成垫片的类数（含已核对过的那一批）。
     *
     * <p>只作库存，**不进任何比值**：垫片面越大，「已核对面 / 垫片面」越不动，谁看都会以为没进展。
     * 真正的刻度是 {@link ShimCoverage}（分母取需求面）。
     */
    public int shimFaceClasses() {
        return (int) kinds.values().stream()
                .filter(kind -> kind == SourceKind.SHIM || kind == SourceKind.SHIM_VERIFIED)
                .count();
    }

    /**
     * 垫片面库存的**自证行**：有就是既给条数又点名，没有就写清为什么没有。
     *
     * <p>为什么不许只印一个 {@code 0}：{@code 0} 分不清「这次加载确实没有垫片源」与「垫片源并了但没人读」
     * ——后者是我们自己的判据没接上，看报表的人会以为垫片面本来是空的。两种形态在今天各出现过一次，
     * 所以缺席必须带 {@code state=absent} 与原因，在场必须点名到具体类。
     *
     * <p>这条只是库存，**不进任何比值**：刻度是 {@link ShimCoverage}（分母取需求面）。
     */
    public String shimFaceLine() {
        int sample = 12;
        List<String> shimNames = new ArrayList<>();
        for (Map.Entry<String, SourceKind> entry : kinds.entrySet()) {
            if (entry.getValue() == SourceKind.SHIM || entry.getValue() == SourceKind.SHIM_VERIFIED) {
                shimNames.add(entry.getKey());
            }
        }
        Collections.sort(shimNames);
        if (shimNames.isEmpty()) {
            return "shim.face.classes=0 state=absent reason=no-shim-source"
                    + " detail=本次索引里没有任何垫片来源：调用方没有并 --shim 的 loader-dist jar，"
                    + "或那份索引 jar 是老格式（没有 META-INF/unimute-shim-classes.tsv）";
        }
        int shown = Math.min(shimNames.size(), sample);
        String tail = shimNames.size() > shown ? ",…(+" + (shimNames.size() - shown) + ")" : "";
        return "shim.face.classes=" + shimNames.size() + " state=present classes=["
                + String.join(",", shimNames.subList(0, shown)) + tail + "]";
    }

    /**
     * 该类字节码里声明的直接接口（点分）。
     *
     * <p>接口是独立的一栏而不是塞进 {@link ClassFacts}：父类只有一条，接口有多条，而且注入目标经接口继承
     * 解析是常态（{@code Level#method_8314} 这类成员声明在 {@code LevelAccessor} 一层的接口上）。
     * 不索引接口，这类目标会被误判成「成员确实不存在」。
     *
     * @return 空 Optional 表示宿主里没有这个类；有类但没有直接接口时返回空集合
     */
    public Optional<Set<String>> declaredInterfaces(String className) {
        return Optional.ofNullable(interfaces.get(canonicalOf(normalizeClassName(className))));
    }

    /**
     * 该类的全部直接父类型：直接父类（非 {@code java.lang.Object}）+ 全部直接接口。
     *
     * @return 空 Optional 表示宿主里没有这个类
     */
    public Optional<Set<String>> superTypes(String className) {
        // 必须先过别名：调用方常常拿另一命名空间的写法来问（mojmap / official），
        // 只做 normalize 会让「有别名但查不到父类型」——继承链在那里被静默截断。
        String name = canonicalOf(normalizeClassName(className));
        if (!classes.containsKey(name)) {
            return Optional.empty();
        }
        Set<String> types = new TreeSet<>();
        classes.get(name).superClassName().filter(superName -> !ROOT_CLASS_NAME.equals(superName)).ifPresent(types::add);
        types.addAll(interfaces.getOrDefault(name, Set.of()));
        return Optional.of(types);
    }

    /**
     * 「{@code from} 能不能赋给 {@code to}」的三个答案。**只有三个，没有第四个**：
     * 凡是查不全的都必须落在 {@link #UNKNOWN} 上，让消费方走缺口码——默认成 YES 会让一段注定失败的
     * 注入在运行期抛 {@code ClassCastException}，而那时症状出现在别人身上。
     */
    public enum Assignability {
        YES,
        NO,
        UNKNOWN
    }

    /**
     * 类型层级查询：{@code from} 能否赋给 {@code to}（沿父类链 + 接口闭包，走 {@link #superTypes(String)} 这一份数据）。
     *
     * <p>只回答这一个问题，故意不提供「取父类」「取接口列表」那类通用查询：通用查询很快就会被拿来自造第二张层级表，
     * 而两张表迟早不一致——那时「能不能赋值」会有两个答案，且谁也说不清哪个对。
     *
     * <p>三档判据：
     * <ul>
     *   <li>{@code to} 是 {@code java.lang.Object}：{@link Assignability#YES}——这是 JVM 层面的事实，不需要索引支撑；</li>
     *   <li>两个类都在索引里、闭包走完没遇到 {@code to}：{@link Assignability#NO}；</li>
     *   <li>任一类不在索引里，或闭包在某个索引外的类型处断掉：{@link Assignability#UNKNOWN}——
     *       断掉的链不能拿来证明「不是父子」。</li>
     * </ul>
     */
    public Assignability assignable(String from, String to) {
        String target = canonicalOf(normalizeClassName(to));
        String source = canonicalOf(normalizeClassName(from));
        if (source.equals(target)) {
            return Assignability.YES;
        }
        if (ROOT_CLASS_NAME.equals(target)) {
            return Assignability.YES;
        }
        if (!classes.containsKey(source) || !classes.containsKey(target)) {
            return Assignability.UNKNOWN;
        }
        Deque<String> pending = new ArrayDeque<>();
        Set<String> seen = new HashSet<>();
        pending.add(source);
        boolean closureComplete = true;
        while (!pending.isEmpty()) {
            String name = pending.poll();
            if (!seen.add(name)) {
                continue;
            }
            if (name.equals(target)) {
                return Assignability.YES;
            }
            Optional<Set<String>> supers = superTypes(name);
            if (supers.isEmpty()) {
                // 链断在一个索引里没有的类型上：这条链没走完，NO 就无从谈起。
                closureComplete = false;
                continue;
            }
            pending.addAll(supers.get());
        }
        return closureComplete ? Assignability.NO : Assignability.UNKNOWN;
    }

    /**
     * 建制品索引的结果：能读的进索引，读不动的**逐条连原因**回去。
     *
     * <p>为什么不整体抛：一张读不动的制品是<b>那一件</b>的问题（`MOD_ARCHIVE_UNREADABLE` 那一族），
     * 把整次启动打死会把「一件坏 jar」变成「加载器崩了」——那个形状我们花了两轮才消掉。
     *
     * <p>{@link #complete()} 为假时，调用方不许据此声称自己的制品视野是完整的：
     * 少看一件就等于少看一批，而这正是「目标是模组的缺陷」那一档归因的举证门槛。
     */
    public record ArtifactIndex(HostClassIndex index, List<FailedSource> failed) {
        public ArtifactIndex {
            Objects.requireNonNull(index, "artifactIndex.index 不得为空");
            failed = List.copyOf(failed);
        }

        public boolean complete() {
            return failed.isEmpty();
        }
    }

    /**
     * 一个读不动的索引源：哪一份、为什么（原因原文带上，别让调用方只能猜）。
     *
     * <p>为什么带 {@link LoadRefusal} 而不是一个字符串：这条失败必须走**唯一的拒绝汇**产出
     * （{@code Refusals.capabilityGap}），归属才与别的拒绝同源；抱一个裸串出去，报表按码聚合时它既不是
     * 拒绝也不是缺口，一条真实的失败就这么消失在「其它」里。拒绝记录只在这里**构造**，不进 tally：
     * 同一件制品的判决由它自己的转换阶段给（{@code SourceJar} 那条路），这里只负责让「没进表」这件事可读。
     */
    public record FailedSource(IndexSource source, LoadRefusal refusal) {}

    /** 确定性快照：类名升序，每个类的方法升序，均为不可变结构。 */
    public Map<String, ClassFacts> snapshot() {
        Map<String, ClassFacts> copy = new LinkedHashMap<>();
        for (Map.Entry<String, ClassFacts> entry : classes.entrySet()) {
            ClassFacts facts = entry.getValue();
            copy.put(
                    entry.getKey(),
                    new ClassFacts(
                            facts.superClassName(),
                            new TreeSet<>(facts.methods()),
                            new TreeSet<>(facts.fields()),
                            facts.classAccess(),
                            new TreeMap<>(facts.methodAccess()),
                            new TreeMap<>(facts.fieldAccess())));
        }
        return Collections.unmodifiableMap(copy);
    }

    /**
     * 扫一个 jar 流：普通 class 条目建事实，{@code META-INF/jars/} 下的内嵌 jar 递归进去。
     *
     * <p>{@code META-INF/} 下的**类**条目依旧跳过（multi-release 变体、签名等），只有内嵌 jar 例外：
     * 那是 Fabric bundle 的排布，子模块的类只在那儿。层数超过 {@value #MAX_NESTED_DEPTH} 直接抛，
     * 不猜「大概就在第一层」。
     */
    private static void indexJarStream(
            InputStream raw,
            int depth,
            IndexSource source,
            Map<String, ClassFacts> sink,
            Map<String, String> origins,
            Map<String, SourceKind> kinds,
            Map<String, Set<String>> interfaces,
            List<Shadowed> shadowed,
            boolean tolerateArtifactClash)
            throws IOException {
        if (depth > MAX_NESTED_DEPTH) {
            throw new IllegalStateException("jar 内嵌层数超过 " + MAX_NESTED_DEPTH + " 层，无法确定该走哪一层: "
                    + source.label());
        }
        try (ZipInputStream zip = new ZipInputStream(raw)) {
            ZipEntry entry = zip.getNextEntry();
            while (entry != null) {
                String name = entry.getName();
                if (!entry.isDirectory() && name.startsWith(JAR_METADATA_PREFIX) && name.endsWith(NESTED_JAR_SUFFIX)) {
                    byte[] nested = readEntry(zip);
                    indexJarStream(
                            new ByteArrayInputStream(nested), depth + 1, source, sink, origins, kinds, interfaces,
                            shadowed, tolerateArtifactClash);
                } else if (!entry.isDirectory() && name.endsWith(CLASS_SUFFIX) && !name.startsWith(JAR_METADATA_PREFIX)) {
                    indexClass(readEntry(zip), name, source, sink, origins, kinds, interfaces, shadowed,
                            tolerateArtifactClash);
                }
                zip.closeEntry();
                entry = zip.getNextEntry();
            }
        }
    }

    private static void indexClass(
            byte[] bytes,
            String entryName,
            IndexSource source,
            Map<String, ClassFacts> sink,
            Map<String, String> origins,
            Map<String, SourceKind> kinds,
            Map<String, Set<String>> interfaces,
            List<Shadowed> shadowed,
            boolean tolerateArtifactClash) {
        ClassReader reader;
        try {
            reader = new ClassReader(bytes);
        } catch (RuntimeException malformed) {
            throw new CorruptClassException(entryName, malformed);
        }
        ClassFactsCollector collector = new ClassFactsCollector();
        try {
            reader.accept(collector, FLAGS);
        } catch (RuntimeException malformed) {
            throw new CorruptClassException(entryName, malformed);
        }
        String className = reader.getClassName().replace('/', '.');
        ClassFacts facts = collector.facts();
        ClassFacts previous = sink.putIfAbsent(className, facts);
        if (previous != null && !previous.equals(facts)) {
            SourceKind existingKind = kinds.get(className);
            boolean libraryOnlyPair = existingKind == SourceKind.LIBRARY && source.kind() == SourceKind.LIBRARY;
            boolean artifactOnlyPair = tolerateArtifactClash
                    && existingKind == SourceKind.ARTIFACT && source.kind() == SourceKind.ARTIFACT;
            if (!libraryOnlyPair && !artifactOnlyPair) {
                // 宿主与任何源重名、或两份制品重名且事实不同：classpath 语义解释不了，必须人看。
                throw new ConflictingClassException(className, origins.get(className), source.label());
            }
            // 两个库 jar 重名：真启动时 JVM 也只加载第一个，先到者胜，被丢弃的记一行台账，绝不静默。
            shadowed.add(new Shadowed(className, origins.get(className), source.label()));
            return;
        }
        origins.putIfAbsent(className, source.label());
        kinds.merge(className, source.kind(),
                (existing, incoming) -> rank(existing) >= rank(incoming) ? existing : incoming);
        Set<String> declared = interfaces.computeIfAbsent(className, key -> new TreeSet<>());
        declared.addAll(collector.interfaces());
    }

    private static byte[] readEntry(ZipInputStream zip) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        zip.transferTo(buffer);
        return buffer.toByteArray();
    }

    private static String relativeEntry(Path root, Path file) {
        return root.relativize(file).toString().replace('\\', '/');
    }

    private static Path requirePath(Path path, String field) {
        if (path == null) {
            throw new IllegalArgumentException("宿主路径不得为空: " + field);
        }
        return path.toAbsolutePath().normalize();
    }

    private static String normalizeClassName(String className) {
        if (className == null || className.isBlank()) {
            throw new IllegalArgumentException("查询类名不得为空");
        }
        return className.replace('/', '.');
    }

    private static final class ClassFactsCollector extends ClassVisitor {

        private final Set<String> methods = new TreeSet<>();
        private final Set<String> fields = new TreeSet<>();
        private final Set<String> interfaces = new TreeSet<>();
        private final Map<String, Integer> methodAccess = new TreeMap<>();
        private final Map<String, Integer> fieldAccess = new TreeMap<>();
        private int classAccess;
        private String superClassName;

        ClassFactsCollector() {
            super(Opcodes.ASM9);
        }

        @Override
        public void visit(
                int version, int access, String name, String signature, String superName, String[] declaredInterfaces) {
            classAccess = access;
            superClassName = superName == null ? null : superName.replace('/', '.');
            if (declaredInterfaces != null) {
                for (String declaredInterface : declaredInterfaces) {
                    interfaces.add(declaredInterface.replace('/', '.'));
                }
            }
        }

        Set<String> interfaces() {
            return interfaces;
        }

        @Override
        public MethodVisitor visitMethod(
                int access, String name, String descriptor, String signature, String[] exceptions) {
            methods.add(name + descriptor);
            methodAccess.put(name + descriptor, access);
            return null;
        }

        @Override
        public org.objectweb.asm.FieldVisitor visitField(
                int access, String name, String descriptor, String signature, Object value) {
            fields.add(name + ":" + descriptor);
            fieldAccess.put(name + ":" + descriptor, access);
            return null;
        }

        ClassFacts facts() {
            return new ClassFacts(
                    Optional.ofNullable(superClassName), methods, fields, classAccess, methodAccess, fieldAccess);
        }
    }
}
