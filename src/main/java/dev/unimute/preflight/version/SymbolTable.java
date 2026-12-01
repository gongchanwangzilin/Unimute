package dev.unimute.preflight.version;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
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

    private SymbolTable(Identity identity, Map<String, ClassFacts> classes,
            Map<String, List<MemberFacts>> members, List<Prefix> coverage) {
        this.identity = identity;
        this.classes = classes;
        this.members = members;
        this.coverage = coverage;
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
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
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

    private static int parseAccess(String text, Path file, int line) {
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException error) {
            throw new TableRejected(XVersionCodes.TABLE_REJECTED,
                    file.getFileName() + ":" + line + " access 不是十进制数：" + text, error);
        }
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
        if (!outOfScopeSeen.isEmpty()) {
            String jdkOwner = jdkDeclares(outOfScopeSeen, kind, name, descriptor);
            if (jdkOwner != null) {
                return new MemberStatus.Present(jdkOwner, java.lang.reflect.Modifier.PUBLIC);
            }
            if (!onlyJdk(outOfScopeSeen)) {
                return new MemberStatus.Unchecked(owner,
                        "继承链上有兼容垫片（" + outOfScopeSeen.get(0) + "），那里有哪些成员我们答不上来");
            }
        }
        if (!identity.hierarchy()) {
            return new MemberStatus.Unchecked(owner,
                    "这张表没有记父子关系，继承来的成员查不出来：只能是「没查到」，不是「不存在」");
        }
        return new MemberStatus.Absent(owner);
    }

    /** JDK 前缀：这一族我们能就地枚举，不是「不知道」。 */
    private static boolean isJdk(String internalName) {
        return internalName.startsWith("java/") || internalName.startsWith("javax/")
                || internalName.startsWith("jdk/") || internalName.startsWith("sun/")
                || internalName.startsWith("com/sun/");
    }

    private static boolean onlyJdk(List<String> internalNames) {
        for (String internalName : internalNames) {
            if (!isJdk(internalName)) {
                return false;
            }
        }
        return true;
    }

    /**
     * 这一族继承链上的 JDK 类里，有没有这个成员。**问的是运行这次判定的 JVM**：JDK 不在版本表里，但它在这儿。
     *
     * <p>为什么需要这一步：枚举的 {@code ordinal()}、{@code Object#toString()} 这类成员由 JDK 提供，
     * 一个覆盖完整的 net/minecraft 链上查不到它们。既不查又不记「链上出现过 JDK」，就会把它们报成
     * 「模组引用了不存在的成员」——true 语料上 sodium 打自己那张 1.20.1 表报出的 6 条正是 {@code ordinal()I}。
     *
     * <p>只回答「在不在」；回答不了（类加载不到）就返回 null，让调用方按未核处理。
     */
    private static String jdkDeclares(List<String> candidates, String kind, String name, String descriptor) {
        boolean field = "FIELD".equals(kind);
        for (String candidate : candidates) {
            if (!isJdk(candidate)) {
                continue;
            }
            Optional<Class<?>> loaded = loadJdkClass(candidate);
            Class<?> current = loaded.orElse(null);
            while (current != null) {
                if (field ? declaresField(current, name, descriptor) : declaresMethod(current, name, descriptor)) {
                    return candidate;
                }
                current = current.getSuperclass();
            }
        }
        return null;
    }

    /**
     * 加载一个 JDK 类；加载不到就返回空。
     *
     * <p>「加载不到」在这里**是有意义的答案**，不是被吞掉的错误：它说明这个前缀不在 JVM 里
     * （打包名写错、或根本是我们自己的垫片），调用方据此按「未核」处理。所以这条分支返回
     * {@code Optional.empty()} 而不是空 catch——空 catch 是「假装没发生」，这里是「记下结论」。
     */
    private static Optional<Class<?>> loadJdkClass(String internalName) {
        try {
            return Optional.of(Class.forName(internalName.replace('/', '.'), false,
                    ClassLoader.getSystemClassLoader()));
        } catch (ClassNotFoundException notInThisJvm) {
            return Optional.empty();
        } catch (LinkageError brokenClass) {
            return Optional.empty();
        }
    }

    private static boolean declaresMethod(Class<?> type, String name, String descriptor) {
        for (java.lang.reflect.Method method : type.getDeclaredMethods()) {
            if (method.getName().equals(name)
                    && org.objectweb.asm.Type.getMethodDescriptor(method).equals(descriptor)) {
                return true;
            }
        }
        return false;
    }

    private static boolean declaresField(Class<?> type, String name, String descriptor) {
        for (java.lang.reflect.Field field : type.getDeclaredFields()) {
            if (field.getName().equals(name) && org.objectweb.asm.Type.getDescriptor(field.getType()).equals(descriptor)) {
                return true;
            }
        }
        return false;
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
