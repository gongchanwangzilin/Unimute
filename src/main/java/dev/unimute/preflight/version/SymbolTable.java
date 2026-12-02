package dev.unimute.preflight.version;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.GZIPInputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * 一张「某版本某命名空间里有哪些符号」的表：只回答两个问题，别的都不回答。
 *
 * <p>形状与查询口径见 {@code handoffs/version-table-consumer-contract.md}。三条实现约束直接来自契约：
 *
 * <ol>
 *   <li><b>成员按 name + descriptor 定位</b>，不按名字单查：同描述符/同名的私有助手与合成 lambda 体是常态，
 *       只按名字查会命中另一条，而症状是「判定说它不存在」；</li>
 *   <li><b>沿 super 与 interfaces 解析</b>：继承来的成员也算存在。判「覆写既有 API」正是靠这一条——
 *       模组类 {@code extends net/minecraft/class_310} 并声明 {@code method_1551()V}，只要问
 *       {@code class_310} 有没有该成员即可；</li>
 *   <li><b>{@code ABSENT} 与 {@code UNCHECKED}/{@code UNCOVERED} 绝不折叠</b>：前者是我方唯一可以写
 *       「制品碰了不存在的东西」的依据，后两者只能写「我方未证」。折起来就是把我们的视野缺口算到模组头上。</li>
 * </ol>
 *
 * <p>表格一行对应一个类或一个成员；本类只负责读与查，不判断内容对不对（那是产出方的账）。
 */
public final class SymbolTable {

    /** 一个类的声明事实。{@code membersIndexed=false} 表示这个类只收了名字（库类那一档）。 */
    public record ClassFacts(String owner, String superName, List<String> interfaces, int access, boolean membersIndexed) {
        public List<String> supertypes() {
            List<String> all = new ArrayList<>(interfaces.size() + 1);
            if (superName != null) {
                all.add(superName);
            }
            all.addAll(interfaces);
            return all;
        }
    }

    /** 一个成员的声明事实。 */
    public record MemberFacts(String kind, String owner, String name, String descriptor, int access) {}

    /** 一次类查询的结局。三态互斥。 */
    public sealed interface ClassStatus {
        /** 类在这个版本的这份命名空间里存在。 */
        record Present(ClassFacts facts) implements ClassStatus {}

        /** 类不存在，且这个包前缀的类名是完整的——这是可以写进结论的否定。 */
        record Absent(String owner) implements ClassStatus {}

        /** 这个包前缀不在表的覆盖范围内：我方没看过，不是不存在。 */
        record Uncovered(String owner) implements ClassStatus {}
    }

    /** 一次成员查询的结局。四态互斥。 */
    public sealed interface MemberStatus {
        /** 成员存在；{@code declaredIn} 是真正声明它的类（可能不是 owner 本身）。 */
        record Present(String declaredIn, int access) implements MemberStatus {}

        /** owner 及其全部超类型都没有这个成员，且它们的成员表是完整的。 */
        record Absent(String owner) implements MemberStatus {}

        /** owner 链上有类的成员表没被索引（库类、JDK、垫片）：未核，不是不存在。 */
        record Unchecked(String owner, String reason) implements MemberStatus {}

        /** owner 链上有类的包前缀不在覆盖范围内：我方没看过。 */
        record Uncovered(String owner, String firstUncovered) implements MemberStatus {}
    }

    /** 一个包前缀的覆盖档位。 */
    public record Prefix(String prefix, boolean members) {}

    /**
     * 表自述：谁是它、它覆盖了什么、它有没有记父子关系。进报表，进证据行。
     *
     * <p>{@code hierarchy=false} 说的是「这张表只记每个类自己声明的成员，没有 super/interfaces 链」。
     * 它**不是**缺陷，是一种数据形态（上游只发布「某版本有哪些符号」时就是这样），但它决定了
     * 「查不到」能不能写成「不存在」：没有链，继承来的成员本来就查不到。
     */
    public record Identity(String version, String namespace, String sha256, int classes, int members,
            boolean hierarchy) {}

    /**
     * 与版本无关的「不在我们判定范围内」的包前缀：JDK 与兼容垫片。
     *
     * <p>它们不是 MC 版本的一部分：JDK 由运行时的 JVM 提供，垫片是我们自己冻结的 API 面
     * （{@code handoffs/cross-version-architecture.md} §2 的 A/B 类）。清单只有这一处，判定侧与
     * 于继承链解析共用同一份——两处各写一份，判定与解析迟早对同一件制品给出两种结论。
     */
    private static final List<String> OUT_OF_SCOPE_PREFIXES = List.of(
            "java/", "javax/", "jdk/", "sun/", "com/sun/",
            "net/fabricmc/", "net/minecraftforge/", "net/neoforged/", "org/spongepowered/",
            "org/apache/logging/", "com/electronwill/", "cpw/mods/");

    /** 这个类名是否落在「版本无关」的那些前缀下（JDK 与垫片）。 */
    public static boolean outOfScope(String internalName) {
        for (String prefix : OUT_OF_SCOPE_PREFIXES) {
            if (internalName.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private final Identity identity;
    private final Map<String, ClassFacts> classes;
    private final Map<String, List<MemberFacts>> members;
    private final List<Prefix> coverage;
    /** 简单名 → 表里第一个同名不同包的类：「改包了」与「没了」要能分开说。 */
    private final Map<String, String> bySimpleName;

    private SymbolTable(Identity identity, Map<String, ClassFacts> classes,
            Map<String, List<MemberFacts>> members, List<Prefix> coverage) {
        this.identity = identity;
        this.classes = classes;
        this.members = members;
        this.coverage = coverage;
        Map<String, String> simple = new TreeMap<>();
        for (String internalName : classes.keySet()) {
            simple.putIfAbsent(simpleName(internalName), internalName);
        }
        this.bySimpleName = Map.copyOf(simple);
    }

    private static String simpleName(String internalName) {
        int slash = internalName.lastIndexOf('/');
        return slash < 0 ? internalName : internalName.substring(slash + 1);
    }

    public Identity identity() {
        return identity;
    }

    public int classCount() {
        return classes.size();
    }

    /** 表的覆盖声明（最长前缀优先）。报表把它原样带走：读者要能看出否定的凭据是哪些前缀。 */
    public List<Prefix> coverage() {
        return coverage;
    }

    /**
     * 读一张表文件。
     *
     * <p>行的列固定为 {@code kind owner member descriptor super interfaces access coverage}，未用列写 {@code -}。
     * 任何一行读不动就整次中止（{@link TableRejected}）：跳过坏行会让「宿主没有这个成员」凭空成立。
     */
    public static SymbolTable read(Path file, Identity identity, List<Prefix> coverage) throws IOException {
        Objects.requireNonNull(file, "file");
        Objects.requireNonNull(identity, "identity");
        Map<String, ClassFacts> classes = new TreeMap<>();
        Map<String, List<MemberFacts>> members = new LinkedHashMap<>();
        List<String> lines = List.of(new String(bytesOf(file), StandardCharsets.UTF_8).split("\n", -1));
        int index = 0;
        for (String line : lines) {
            index++;
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            String[] cells = line.split("\t", -1);
            if (cells.length != 8) {
                throw new TableRejected(XVersionCodes.TABLE_REJECTED,
                        file.getFileName() + ":" + index + " 列数 " + cells.length + " != 8");
            }
            switch (cells[0]) {
                case "CLASS" -> classes.put(cells[1], new ClassFacts(
                        cells[1],
                        "-".equals(cells[4]) ? null : cells[4],
                        "-".equals(cells[5]) ? List.of() : List.of(cells[5].split(",")),
                        parseAccess(cells[6], file, index),
                        "full".equals(cells[7])));
                case "METHOD", "FIELD" -> members
                        .computeIfAbsent(cells[1], key -> new ArrayList<>())
                        .add(new MemberFacts(
                                cells[0], cells[1], cells[2], cells[3], parseAccess(cells[6], file, index)));
                default -> throw new TableRejected(XVersionCodes.TABLE_REJECTED,
                        file.getFileName() + ":" + index + " 不认识的 kind「" + cells[0] + "」（只认 CLASS/METHOD/FIELD）");
            }
        }
        return new SymbolTable(identity, classes, members, coverage);
    }

    /**
     * 读一张表文件的字节：`.tsv.gz` 与 `.tsv` 都收（看不清扩展名时按是否 gzip 头判断，两种写法同一份内容）。
     *
     * <p>为什么两种都收：一张表十几到二十几兆，压过之后仓库里小一个数量级，而解压一张 21MB 的表只要 0.075 秒；
     * 但**指纹始终是解压后那份字节的 sha256**——文件名与 manifest 里的 sha256 指的都是内容本身，
     * 不是压缩产物。所以调用方（含校验的那一处）必须拿这个方法取字节，不要自己对文件算哈希。
     */
    static byte[] bytesOf(Path file) throws IOException {
        byte[] raw = Files.readAllBytes(file);
        boolean gzip = file.getFileName().toString().endsWith(".gz")
                || (raw.length >= 2 && (raw[0] & 0xFF) == 0x1F && (raw[1] & 0xFF) == 0x8B);
        if (!gzip) {
            return raw;
        }
        try (InputStream input = new GZIPInputStream(new java.io.ByteArrayInputStream(raw));
             ByteArrayOutputStream output = new ByteArrayOutputStream(raw.length * 8)) {
            input.transferTo(output);
            return output.toByteArray();
        }
    }

    private static int parseAccess(String text, Path file, int line) {
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException error) {
            throw new TableRejected(XVersionCodes.TABLE_REJECTED,
                    file.getFileName() + ":" + line + " access 不是十进制数：" + text, error);
        }
    }

    /**
     * 内层类名在注解里常被写成点号（{@code Outer.Inner}），我们转内部名时就成了 {@code Outer/Inner}——
     * 那个名字在表里永远查不到，可它其实存在。真语料上 create 的
     * {@code SkyLightSectionStorage/SkyDataLayerStorageMap} 就是这么来的，而它让整行判定从「边界」
     * 变成了「模组碰了不存在的类」。
     *
     * <p>这里只做一件事：把最右边的 {@code /} 逐个换成 {@code $} 试一遍，试到了就用它。**不猜别的**：
     * 换不出来的名字原样返回，交给「覆盖范围内不存在」那一路去判——猜多了就是把「确实不存在」也抹平。
     */
    public String canonicalClass(String internalName) {
        if (classes.containsKey(internalName)) {
            return internalName;
        }
        String candidate = internalName;
        int cut = candidate.lastIndexOf('/');
        while (cut > 0) {
            candidate = candidate.substring(0, cut) + '$' + candidate.substring(cut + 1);
            if (classes.containsKey(candidate)) {
                return candidate;
            }
            cut = candidate.lastIndexOf('/', cut - 1);
        }
        return internalName;
    }

    /** 表里出现过的全部类名（只读快照：候选关系要确定性）。 */
    public Set<String> classNames() {
        return Set.copyOf(classes.keySet());
    }

    /** 某个类**自己声明的**成员；没有就返回空表。供改名候选比对「成员形状」用。 */
    public List<MemberFacts> memberFactsOf(String internalName) {
        return List.copyOf(members.getOrDefault(internalName, List.of()));
    }

    /**
     * 表里有没有「简单名一样、包不一样」的类。
     *
     * <p>这是「换了个位置」与「没了」之间唯一不靠猜的分界线。
     */
    public java.util.Optional<String> classWithSameSimpleName(String internalName) {
        String hit = bySimpleName.get(simpleName(internalName));
        return hit == null || hit.equals(internalName) ? java.util.Optional.empty() : java.util.Optional.of(hit);
    }

    /**
     * 沿 owner 链找一个**同 kind、同描述符、名字不同**的成员。
     *
     * <p>用途只有一个：一次「成员查不到」到底是改名还是消失。真语料上 srg 表把
     * {@code Entity#getServer()} 记成 {@code cI}，而制品调的是 {@code m_20194_}——按名字查当然查不到，
     * 按描述符却能找到同一格，那就是改名（或我们没映射出规范名），不是这一版没有这个方法。
     */
    public java.util.Optional<String> memberNameWithDescriptor(String kind, String owner, String descriptor) {
        Deque<String> queue = new ArrayDeque<>();
        Set<String> visited = new HashSet<>();
        queue.add(owner);
        while (!queue.isEmpty()) {
            String current = queue.removeFirst();
            if (visited.add(current)) {
                for (MemberFacts candidate : members.getOrDefault(current, List.of())) {
                    if (candidate.kind().equals(kind) && candidate.descriptor().equals(descriptor)) {
                        return java.util.Optional.of(candidate.name());
                    }
                }
                ClassFacts facts = classes.get(current);
                if (facts != null && facts.membersIndexed()) {
                    queue.addAll(facts.supertypes());
                }
            }
        }
        return java.util.Optional.empty();
    }

    /** 这个类名落在哪一档覆盖；没有任何前缀匹配时返回空（= 我方没看过这个包）。 */
    public java.util.Optional<Prefix> coverageOf(String internalName) {
        for (Prefix prefix : coverage) {
            if (internalName.startsWith(prefix.prefix())) {
                return java.util.Optional.of(prefix);
            }
        }
        return java.util.Optional.empty();
    }

    /**
     * 类存在吗。
     *
     * <p>三态的分界：查得到 → 存在；查不到但覆盖到 → 不存在；查不到且没覆盖到 → 未证。
     * 中间那一步是本类存在的全部理由。
     */
    public ClassStatus classStatus(String internalName) {
        ClassFacts facts = classes.get(internalName);
        if (facts != null) {
            return new ClassStatus.Present(facts);
        }
        java.util.Optional<Prefix> covered = coverageOf(internalName);
        if (covered.isPresent()) {
            return new ClassStatus.Absent(internalName);
        }
        return new ClassStatus.Uncovered(internalName);
    }

    /**
     * 成员存在吗：从 owner 起沿 super 与 interfaces 逐层找，命中即停。
     *
     * <p>遍历用正条件写入（{@code if (visited.add(c)) { … }}），没有 null 守卫的早退：
     * 「查不到就返回默认值」的形态在这个类里一次也不许出现，否则「不存在」就有了两条来路。
     */
    public MemberStatus memberStatus(String kind, String owner, String name, String descriptor) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(descriptor, "descriptor");
        Deque<String> queue = new ArrayDeque<>();
        Set<String> visited = new HashSet<>();
        List<String> unchecked = new ArrayList<>();
        List<String> uncovered = new ArrayList<>();
        List<String> outOfScopeSeen = new ArrayList<>();
        String declaredIn = null;
        int declaredAccess = 0;
        queue.add(owner);
        while (!queue.isEmpty()) {
            String current = queue.removeFirst();
            if (visited.add(current)) {
                if (declaredIn == null) {
                    ClassFacts facts = classes.get(current);
                    if (facts == null) {
                        // JDK 与兼容垫片不在表里是常态，也不是「我们没看过 MC」：把它们记成 uncovered 会让
                        // 任何一条走到 java/lang/Object 的成员查询都返回「未证」——那等于把「这个成员不存在」
                        // 整类结论永久堵死（真语料上 493 条能查到的缺席全被压成未证）。
                        if (outOfScope(current)) {
                            // 链走过了 JDK / 兼容垫片：成员可能就继承自那里（枚举的 ordinal()、Object 的 toString()）。
                            outOfScopeSeen.add(current);
                        } else if (coverageOf(current).isEmpty()) {
                            uncovered.add(current);
                        }
                    } else if (!facts.membersIndexed()) {
                        unchecked.add(current + " 只收了类名");
                    } else {
                        MemberFacts hit = find(members.getOrDefault(current, List.of()), kind, name, descriptor);
                        if (hit != null) {
                            declaredIn = current;
                            declaredAccess = hit.access();
                        } else {
                            queue.addAll(facts.supertypes());
                        }
                    }
                }
            }
        }
        if (declaredIn != null) {
            return new MemberStatus.Present(declaredIn, declaredAccess);
        }
        if (!uncovered.isEmpty()) {
            return new MemberStatus.Uncovered(owner, uncovered.get(0));
        }
        if (!unchecked.isEmpty()) {
            return new MemberStatus.Unchecked(owner, String.join("；", unchecked));
        }
        if (outOfScope(owner)) {
            return new MemberStatus.Unchecked(owner, "JDK 或兼容垫片，不在版本判定范围内");
        }
        if (!outOfScopeSeen.isEmpty() && !resolvableThroughObjectOnly(outOfScopeSeen, name, descriptor)) {
            return new MemberStatus.Unchecked(owner,
                    "继承链上有 JDK 或兼容垫片（" + outOfScopeSeen.get(0) + "），那里的成员我们答不上来");
        }
        if (!identity.hierarchy()) {
            return new MemberStatus.Unchecked(owner,
                    "这张表没有记父子关系，继承来的成员查不出来：只能是「没查到」，不是「不存在」");
        }
        return new MemberStatus.Absent(owner);
    }

    /**
     * {@code java/lang/Object} 的成员——这一族我们**认得完**，不用去问 JVM，也不用 catch 任何异常。
     *
     * <p>其余 JDK 类型（{@code java/lang/Enum} 的 {@code ordinal()}、{@code java/lang/Record} 的访问器…）
     * 一律不枚举：链上出现过它们，就只能记「未核」。真语料上 sodium 打自己那张表报过 6 条「成员不存在」，
     * 全是 {@code class_2350#ordinal()I} 这类继承自 Enum 的成员——把它们记成缺席就是拿我们的视野缺口指控模组。
     */
    private static final Set<String> OBJECT_MEMBERS = Set.of(
            "equals(Ljava/lang/Object;)Z", "hashCode()I", "toString()Ljava/lang/String;",
            "getClass()Ljava/lang/Class;", "clone()Ljava/lang/Object;", "notify()V", "notifyAll()V",
            "wait()V", "wait(J)V", "wait(JI)V", "finalize()V");

    /** 链上出现过的 out-of-scope 类是否只有 {@code java/lang/Object}，且成员不是 Object 自带的那几个。 */
    private static boolean resolvableThroughObjectOnly(List<String> seen, String name, String descriptor) {
        boolean onlyObject = true;
        for (String internalName : seen) {
            if (!"java/lang/Object".equals(internalName)) {
                onlyObject = false;
                break;
            }
        }
        return onlyObject && !OBJECT_MEMBERS.contains(name + descriptor);
    }

    private static MemberFacts find(List<MemberFacts> candidates, String kind, String name, String descriptor) {
        for (MemberFacts candidate : candidates) {
            if (candidate.kind().equals(kind) && candidate.name().equals(name) && candidate.descriptor().equals(descriptor)) {
                return candidate;
            }
        }
        return null;
    }
}
