package dev.unimute.convert;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * SRG → 官方名（mojmap）的<b>成员级</b>投影，数据源是 Forge 的 {@code srg_to_official_1.20.1.tsrg}（TSRG2）。
 *
 * <h2>为什么需要它</h2>
 *
 * <p>Forge 制品的 refmap 把成员映射到 SRG（{@code m_8119_} / {@code f_1234_}），而宿主索引是 intermediary。
 * 在接入这份投影之前，转换层只能对这一类选择器记一条「不属于任何可解析命名空间」的缺口并跳过——
 * 一件正常 Forge 模组因此掉一整个注入目标的落点，看起来像模组写错，其实是我们的投影缺一块。
 *
 * <h2>一个投影器，一个产出方</h2>
 *
 * <p>SRG 一侧只有这一份实现：{@link RefMap} 在解析成员条目时调用 {@link #projectMember}，
 * 其余地方不许再写第二份（两份必然出现「一处折出官方名、一处保留 SRG」这种只表现为解析率不同的错配）。
 * 它产出的名字是<b>官方名</b>（mojmap）：intermediary 那一侧的投影属于索引侧（{@code preflight/host}），
 * 这里把 SRG 变成它认得的形态就停手，不跨界替它做第二段映射。
 *
 * <h2>映射表从哪来，以及「表不在」与「表坏了」的区别</h2>
 *
 * <p>位置按序取第一个存在的：{@code -Dunimute.srgMapping=<路径>}、环境变量 {@code UNIMUTE_SRG_MAPPING}、
 * 仓库 {@code libs/srg_to_official_1.20.1.tsrg}、Forge 的 gradle 缓存。四种都没有 ⇒ {@link Optional#empty()}，
 * 调用方保留「我们投影不了、逐条记缺口」的旧行为。
 *
 * <p><b>表在但读不出来是另一回事</b>：那是我们自己的数据坏了，不许降级成「表不存在」
 * （那会把加载器缺陷算成制品缺陷）。所以这种情况显式抛 {@link UncheckedIOException}，
 * 由调用方在<b>制品缺陷判定之外</b>接住，归 {@code LOADER_DEFECT}。
 */
public final class SrgMapping {

    private static final String TSRG_HEADER = "tsrg2";

    /** 成员键：类（内部名）+ 名字 + 描述符，用空格拼成一条键，避免嵌套 Map 的分配。 */
    private final Map<String, String> methods;

    /** 字段没有描述符，键是类（内部名）+ 名字。 */
    private final Map<String, String> fields;

    private SrgMapping(Map<String, String> methods, Map<String, String> fields) {
        this.methods = methods;
        this.fields = fields;
    }

    /**
     * 进程内共享的那一份：第一次真正用到时才读盘。
     *
     * <p>为什么共享而不是每个制品读一遍：一份 Forge 制品的 refmap 可能几万条，每个制品重读 9 MB 映射表
     * 会在 45 件语料上放大成分钟级开销；映射表是只读常量数据，且内容随文件而不随制品变化。
     */
    private static final class Holder {
        private static final Optional<SrgMapping> SHARED = loadShared();
    }

    /** 共享实例；四种候选位置都不存在时为空（调用方据此保留「我们投影不了」的如实记账）。 */
    public static Optional<SrgMapping> shared() {
        return Holder.SHARED;
    }

    private static Optional<SrgMapping> loadShared() {
        return resolveSource().map(path -> {
            try {
                return parse(path);
            } catch (IOException | RuntimeException unreadable) {
                throw new UncheckedIOException(
                        new IOException("SRG 映射表 " + path + " 读不出来（" + unreadable.getMessage()
                                + "）：表在但解析失败是我们的数据问题，归加载器缺陷；"
                                + "显式失败是唯一诚实的选择——把它当成「表不存在」会让全部 Forge 制品背假缺口", unreadable));
            }
        });
    }

    /** 映射表的位置：显式配置优先，其次是仓库与 Forge 缓存里的约定路径。 */
    private static Optional<Path> resolveSource() {
        return explicitSource().or(SrgMapping::repositorySource).or(SrgMapping::cacheSource);
    }

    private static Optional<Path> explicitSource() {
        return Optional.ofNullable(System.getProperty("unimute.srgMapping"))
                .filter(value -> !value.isBlank())
                .or(() -> Optional.ofNullable(System.getenv("UNIMUTE_SRG_MAPPING"))
                        .filter(value -> !value.isBlank()))
                .map(Path::of);
    }

    private static Optional<Path> repositorySource() {
        return existing(Path.of("libs", "srg_to_official_1.20.1.tsrg"));
    }

    private static Optional<Path> cacheSource() {
        Path cache = Path.of(System.getProperty("user.home"), ".gradle", "caches", "forge_gradle",
                "minecraft_user_repo", "de", "oceanlabs", "mcp", "mcp_config");
        return existingIn(cache).stream().filter(Files::isRegularFile).findFirst();
    }

    private static Optional<Path> existing(Path candidate) {
        return Files.isRegularFile(candidate) ? Optional.of(candidate) : Optional.empty();
    }

    /** 缓存目录下各版本的 {@code srg_to_official_1.20.1.tsrg}，按路径倒序（新的优先）。 */
    private static List<Path> existingIn(Path cache) {
        if (!Files.isDirectory(cache)) {
            return List.of();
        }
        List<Path> found = new ArrayList<>();
        try (java.util.stream.Stream<Path> versions = Files.list(cache)) {
            versions.map(version -> version.resolve("srg_to_official_1.20.1.tsrg"))
                    .sorted(java.util.Comparator.comparing(Path::toString).reversed())
                    .forEach(found::add);
        } catch (IOException unreadable) {
            throw new UncheckedIOException(
                    new IOException("映射表缓存目录 " + cache + " 列不出来（" + unreadable.getMessage()
                            + "）：这是环境问题，不能当成「没有映射表」", unreadable));
        }
        return List.copyOf(found);
    }

    /**
     * 解析一份 TSRG2 文本。
     *
     * <p>三种行必须分开：顶层 {@code <srg 类> <官方 类>}、成员行（一个制表符）{@code <srg 名> <描述符> <官方名>}
     * 或字段 {@code <srg 名> <官方名>}、参数行（两个制表符，本类不需要）。把成员行当成类行读，
     * 表里会多出一堆不存在的类名，而真实成员一条都查不到——「查得到但永远对不上号」是最难查的一种坏。
     *
     * @throws IOException 文件读不出来
     * @throws IllegalStateException 表结构不成立（成员行出现在任何类行之前）：这是坏表，不是空表
     */
    public static SrgMapping parse(Path file) throws IOException {
        Map<String, String> methods = new HashMap<>(1 << 17);
        Map<String, String> fields = new HashMap<>(1 << 16);
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        String currentClass = null;
        for (int index = 0; index < lines.size(); index++) {
            String line = lines.get(index).stripTrailing();
            if (line.isBlank() || line.startsWith(TSRG_HEADER)) {
                continue;
            }
            int depth = leadingTabs(line);
            if (depth == 0) {
                currentClass = line.split(" ")[0];
                continue;
            }
            if (depth == 1) {
                currentClass = requireOwningClass(currentClass, file, index);
                String[] parts = line.substring(1).split(" ");
                if (parts.length >= 3) {
                    methods.put(key(currentClass, parts[0], parts[1]), parts[2]);
                } else if (parts.length == 2) {
                    fields.put(key(currentClass, parts[0], ""), parts[1]);
                }
            }
            // depth >= 2 是参数行（{@code 0 p_1_}）：本类不投影参数名，跳过不是丢数据。
        }
        return new SrgMapping(Map.copyOf(methods), Map.copyOf(fields));
    }

    private static String requireOwningClass(String currentClass, Path file, int index) {
        if (currentClass == null) {
            throw new IllegalStateException("映射表 " + file + " 第 " + (index + 1)
                    + " 行是成员行，但它前面没有任何类行：表结构不成立，按坏表拒绝而不是当成空表");
        }
        return currentClass;
    }

    private static int leadingTabs(String line) {
        int tabs = 0;
        while (tabs < line.length() && line.charAt(tabs) == '\t') {
            tabs++;
        }
        return tabs;
    }

    /**
     * 把一个 SRG 成员投影成官方名。
     *
     * <p>三种输入形态都认（它们都真实出现在 refmap 里）：{@code m_8119_}、{@code m_8119_()V}、
     * {@code f_1234_:Lnet/minecraft/world/item/Item;}。方法按键里带描述符精确匹配：
     * 同名不同描述符是两个成员，按名字兜底会把注入挪到另一个方法上。
     *
     * <p>没有目标类（字段条目在 refmap 里不带声明类）时返回空：那不是「查不到」，
     * 是「不知道该去哪个类里查」——调用方拿 {@code @Mixin} 的目标当 owner 再问一次。
     *
     * @param owner  目标类，斜杠或点分都行
     * @param member SRG 成员原文
     * @return 官方名形态的成员（保留描述符后缀）；表里没有就是空——查不到不等于不存在，交给调用方记缺口
     */
    public Optional<String> projectMember(String owner, String member) {
        return Optional.ofNullable(owner)
                .flatMap(declaringClass -> Optional.ofNullable(member)
                        .filter(text -> !text.isEmpty())
                        .flatMap(text -> lookup(declaringClass.replace('.', '/'), text)));
    }

    private Optional<String> lookup(String className, String member) {
        // `f_92940_F` 是 MCP 的「SRG + 类型后缀」写法（Jade 的五个 @Shadow 都是这个形态）。
        // 映射表里没有带后缀的键，所以先剥掉那一段再查；别的形态 `srgBase` 原样返回。
        String normalized = MemberNamespace.srgBase(member);
        int colon = normalized.indexOf(':');
        if (colon > 0) {
            String name = normalized.substring(0, colon);
            return Optional.ofNullable(fields.get(key(className, name, "")))
                    .map(official -> official + normalized.substring(colon));
        }
        int paren = normalized.indexOf('(');
        if (paren > 0) {
            String name = normalized.substring(0, paren);
            String descriptor = normalized.substring(paren);
            return Optional.ofNullable(methods.get(key(className, name, descriptor)))
                    .map(official -> official + descriptor);
        }
        return Optional.ofNullable(fields.get(key(className, normalized, "")));
    }

    private static String key(String className, String name, String descriptor) {
        return className + ' ' + name + ' ' + descriptor;
    }
}
