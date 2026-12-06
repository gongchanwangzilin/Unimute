package dev.unimute.symtab;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * 只读查询入口：给定版本与一个符号，回答四件事。
 *
 * <ol>
 *   <li>这个版本里有没有这个类；</li>
 *   <li>这个版本里有没有这个成员（名字 + 描述符，缺一不可）；</li>
 *   <li>这个符号是这个版本新增的，还是在这之前就存在（{@link Origin}）；</li>
 *   <li>这份数据是怎么来的（版本、命名空间、内容指纹；来源文件在随包的 {@code *.provenance.json} 里）。</li>
 * </ol>
 *
 * <h2>「没有」有两种，不许混成一个 false</h2>
 *
 * <p>{@link PresenceStatus#ABSENT_IN_VERSION} 是「查过了，表里确实没有」；
 * {@link PresenceStatus#VERSION_NOT_COVERED} 是「我们根本没有这个版本的表，没查」。
 * 二者带不同的码。把它们混起来，下游会把「我们没数据」当成「上游没有这个符号」，
 * 然后把这个错觉写进对模组的判决里——这是我们最贵的一类错。
 *
 * <h2>「新增」什么时候可以答，什么时候不许答</h2>
 *
 * <p>只有拿到一份**命名空间相同**的更早版本的表，才谈得上「新增」还是「既有」。命名空间不同时
 * （1.20.1 的符号叫 {@code class_310}，26.3 的符号叫 {@code net/minecraft/client/Minecraft}），
 * 硬比会把每一个符号都判成新增，所以这里返回 {@link OriginStatus#NOT_COMPARABLE_NAMESPACE} 并点名两侧的命名空间。
 * 版本谱系里它本来就是最早的那个，返回 {@link OriginStatus#EARLIEST_KNOWN}——「没有更早的表可比」，
 * 同样不是「新增」。
 *
 * <p>表按需加载：一个消费方通常只问一个版本，把所有表一次性读进内存是白花内存。
 */
public final class SymbolLookup {

    /** 查「有没有」的三种结局。 */
    public enum PresenceStatus {
        /** 表里有。 */
        PRESENT,
        /** 表在这个版本上覆盖了，但确实没有这个符号。 */
        ABSENT_IN_VERSION,
        /** 没有这个版本的表——没查，不是没有。 */
        VERSION_NOT_COVERED
    }

    /** 查「新增还是既有」的六种结局。 */
    public enum OriginStatus {
        /** 目标版本里有，紧邻的可比更早版本里没有。 */
        ADDED_IN_VERSION,
        /** 目标版本里有，紧邻的可比更早版本里也有。 */
        PRESENT_SINCE,
        /** 目标版本里有，但谱系里没有更早的表可比——不下结论。 */
        EARLIEST_KNOWN,
        /** 有更早的表，但命名空间不同，硬比会把每个符号算成新增。 */
        NOT_COMPARABLE_NAMESPACE,
        /** 目标版本里根本没有这个符号，无从谈新增。 */
        ABSENT_IN_VERSION,
        /** 没有这个版本的表。 */
        VERSION_NOT_COVERED
    }

    /** 一次「有没有」的回答。{@code owner} 是类；{@code name}/{@code descriptor} 对类查询为空串。 */
    public record Presence(String version, String owner, SymbolKind kind, String name, String descriptor,
                           PresenceStatus status, String code, String detail) {}

    /** 一次「新增还是既有」的回答。{@code baselineVersion} 是与它比的那一版，没比时为空串。 */
    public record Origin(String version, String owner, SymbolKind kind, String name, String descriptor,
                         OriginStatus status, String baselineVersion, String code, String detail) {}

    private static final String RESOURCE_PREFIX = "/symtab/";

    private final VersionLineage lineage;
    private final Function<String, SymbolTable> opener;
    private final Map<String, SymbolTable> loaded = new HashMap<>();

    private SymbolLookup(VersionLineage lineage, Function<String, SymbolTable> opener) {
        this.lineage = lineage;
        this.opener = opener;
    }

    /** 从随包的 {@code /symtab/**} 读：这是产品走的那条路。 */
    public static SymbolLookup fromClasspath() throws IOException {
        VersionLineage lineage = VersionLineage.fromClasspath();
        return new SymbolLookup(lineage, version -> {
            String file = lineage.tableFile(version);
            try (InputStream stream = SymbolLookup.class.getResourceAsStream(RESOURCE_PREFIX + file)) {
                if (stream == null) {
                    throw new UncheckedSymtab(SymtabCodes.LINEAGE_MALFORMED
                            + ": 谱系指向 " + file + "，classpath 上没有这份表");
                }
                return SymbolTable.load(RESOURCE_PREFIX + file, stream);
            } catch (IOException error) {
                throw new UncheckedSymtab(error.getMessage(), error);
            }
        });
    }

    /** 从目录读（离线核查与用例用）。 */
    public static SymbolLookup fromDirectory(Path directory) throws IOException {
        VersionLineage lineage = VersionLineage.fromDirectory(directory);
        return new SymbolLookup(lineage, version -> {
            Path file = directory.resolve(lineage.tableFile(version));
            try {
                return SymbolTable.load(file);
            } catch (IOException error) {
                throw new UncheckedSymtab(error.getMessage(), error);
            }
        });
    }

    /** 谱系声明的版本，按声明顺序。 */
    public List<String> versions() {
        return lineage.versions();
    }

    /** 一份表的规模与身份。给报表与命令行用：表有多大、是哪一份。 */
    public record TableFacts(String version, String namespace, String contentSha256,
                             long classes, long members, long aliases) {}

    public TableFacts facts(String version) {
        if (!lineage.covers(version)) {
            throw new IllegalArgumentException(SymtabCodes.VERSION_NOT_COVERED + ": 没有版本 " + version + " 的表");
        }
        SymbolTable table = table(version);
        return new TableFacts(version, table.namespace(), table.contentSha256(),
                table.classCount(), table.memberCount(), table.aliasCount());
    }

    public Presence presenceOfClass(String version, String owner) {
        return presence(version, SymbolKind.CLASS, owner, "", "");
    }

    public Presence presenceOfMember(String version, SymbolKind kind, String owner, String name, String descriptor) {
        Objects.requireNonNull(kind, "kind");
        if (kind == SymbolKind.CLASS) {
            throw new IllegalArgumentException("presenceOfMember 不接受 CLASS：问类用 presenceOfClass");
        }
        if (name.isEmpty() || descriptor.isEmpty()) {
            throw new IllegalArgumentException("成员必须「名字 + 描述符」一起给：name=「" + name + "」 descriptor=「" + descriptor + "」");
        }
        return presence(version, kind, owner, name, descriptor);
    }

    public Origin originOfClass(String version, String owner) {
        return origin(version, SymbolKind.CLASS, owner, "", "");
    }

    public Origin originOfMember(String version, SymbolKind kind, String owner, String name, String descriptor) {
        Objects.requireNonNull(kind, "kind");
        if (kind == SymbolKind.CLASS) {
            throw new IllegalArgumentException("originOfMember 不接受 CLASS：问类用 originOfClass");
        }
        if (name.isEmpty() || descriptor.isEmpty()) {
            throw new IllegalArgumentException("成员必须「名字 + 描述符」一起给：name=「" + name + "」 descriptor=「" + descriptor + "」");
        }
        return origin(version, kind, owner, name, descriptor);
    }

    private Presence presence(String version, SymbolKind kind, String owner, String name, String descriptor) {
        if (!lineage.covers(version)) {
            return new Presence(version, owner, kind, name, descriptor, PresenceStatus.VERSION_NOT_COVERED,
                    SymtabCodes.VERSION_NOT_COVERED,
                    "这份数据没有版本 " + version + " 的表；已覆盖：" + lineage.versions() + "。这是「没查」，不是「没有」");
        }
        boolean present = contains(table(version), kind, owner, name, descriptor);
        if (present) {
            return new Presence(version, owner, kind, name, descriptor, PresenceStatus.PRESENT, "",
                    "在 " + version + " 的表里");
        }
        return new Presence(version, owner, kind, name, descriptor, PresenceStatus.ABSENT_IN_VERSION,
                SymtabCodes.SYMBOL_ABSENT,
                "在 " + version + " 的表里没有 " + describe(kind, owner, name, descriptor)
                        + "（表已覆盖该版本，类数 " + table(version).classCount() + "）");
    }

    private Origin origin(String version, SymbolKind kind, String owner, String name, String descriptor) {
        if (!lineage.covers(version)) {
            return new Origin(version, owner, kind, name, descriptor, OriginStatus.VERSION_NOT_COVERED, "",
                    SymtabCodes.VERSION_NOT_COVERED,
                    "这份数据没有版本 " + version + " 的表；已覆盖：" + lineage.versions());
        }
        SymbolTable target = table(version);
        if (!contains(target, kind, owner, name, descriptor)) {
            return new Origin(version, owner, kind, name, descriptor, OriginStatus.ABSENT_IN_VERSION, "",
                    SymtabCodes.SYMBOL_ABSENT, describe(kind, owner, name, descriptor) + " 不在 " + version + " 里");
        }
        List<String> earlier = lineage.earlierVersions(version);
        if (earlier.isEmpty()) {
            return new Origin(version, owner, kind, name, descriptor, OriginStatus.EARLIEST_KNOWN, "",
                    "", "谱系里 " + version + " 就是最早的一版，没有更早的表可比，因此不下「新增」结论");
        }
        List<String> skipped = new ArrayList<>();
        for (String candidate : earlier) {
            SymbolTable baseline = table(candidate);
            if (!baseline.namespace().equals(target.namespace())) {
                skipped.add(candidate + "(" + baseline.namespace() + ")");
                continue;
            }
            boolean existed = contains(baseline, kind, owner, name, descriptor);
            return existed
                    ? new Origin(version, owner, kind, name, descriptor, OriginStatus.PRESENT_SINCE, candidate, "",
                            describe(kind, owner, name, descriptor) + " 在 " + candidate + " 里已经存在（" + baseline.namespace() + "）")
                    : new Origin(version, owner, kind, name, descriptor, OriginStatus.ADDED_IN_VERSION, candidate, "",
                            describe(kind, owner, name, descriptor) + " 在 " + candidate + " 里没有（" + baseline.namespace() + "）");
        }
        return new Origin(version, owner, kind, name, descriptor, OriginStatus.NOT_COMPARABLE_NAMESPACE, "",
                SymtabCodes.NOT_COMPARABLE_NAMESPACE,
                "没有可比的更早版本：本版命名空间是 " + target.namespace() + "，跳过的表是 " + skipped
                        + "。跨命名空间硬比会把每个符号都算成新增");
    }

    private static boolean contains(SymbolTable table, SymbolKind kind, String owner, String name, String descriptor) {
        if (kind == SymbolKind.CLASS) {
            return table.hasClass(owner);
        }
        return table.hasMember(kind, owner, name, descriptor);
    }

    private static String describe(SymbolKind kind, String owner, String name, String descriptor) {
        return kind == SymbolKind.CLASS ? "类 " + owner : kind.wireName() + " " + owner + "." + name + descriptor;
    }

    private SymbolTable table(String version) {
        SymbolTable cached = loaded.get(version);
        if (cached != null) {
            return cached;
        }
        SymbolTable fresh = opener.apply(version);
        loaded.put(version, fresh);
        return fresh;
    }

    /** 把读取期的受检异常带成非受检，供表按需加载时穿过 {@link Function}。消息里已经带了码。 */
    static final class UncheckedSymtab extends RuntimeException {
        private static final long serialVersionUID = 1L;

        UncheckedSymtab(String message) {
            super(message);
        }

        UncheckedSymtab(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
