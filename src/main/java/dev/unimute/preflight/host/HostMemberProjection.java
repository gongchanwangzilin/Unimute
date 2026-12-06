package dev.unimute.preflight.host;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.objectweb.asm.Type;

/**
 * 成员级命名空间投影：intermediary ↔ mojmap 双向，并把「投影不到」落成有码的原因。
 *
 * <h2>为什么必须有成员级</h2>
 *
 * <p>Fabric 制品里对原版成员的引用写的是 <b>intermediary</b> 名（{@code method_3257}、{@code field_3649}），
 * 而宿主索引（{@link HostClassIndex}）是按 mojmap 字节码建的。只换真 jar 而不做成员级命名空间转换，
 * 类级解析率会涨，成员级一条也不会动——类名对上了，成员名还是两个世界。
 *
 * <h2>联结口径</h2>
 *
 * <p>两个命名空间的映射文档都来自同一套混淆坐标（Mojang {@code client.txt} 的 obf 名，Fabric Tiny 的
 * official 列），所以这里按 {@code 混淆owner|混淆名|混淆描述符} 做一次联结，得到两条反向的表：
 * {@code mojmap → intermediary} 与 {@code intermediary → mojmap}。一侧有、另一侧没有的成员不编造：
 * 跳过并如实记录数量（{@link #unjoinedCount()}）。
 *
 * <h2>类名与成员名可以来自不同命名空间</h2>
 *
 * <p>真实数据里两者经常混着写：清单给的类名已经是官方名（{@code com/mojang/blaze3d/vertex/PoseStack}），
 * 成员名还是制品字节码里的 {@code method_22903}。只按「整行一个命名空间」解析，这类行会被整体误判成
 * 「成员不在映射表」——这正是旧口径下渲染组成员级只解析到 40/156 的主因。所以 {@link #resolve} 分开收
 * 类名命名空间与成员名命名空间。
 *
 * <h2>只有名字、没有描述符的引用</h2>
 *
 * <p>制品里真实存在 {@code Lnet/minecraft/class_761;method_22714} 这种写法：类与成员都只有名字。
 * 这种引用不是畸形，它是<b>引用形态不完整</b>；补描述符的依据只能是宿主字节码本身。所以：
 *
 * <ul>
 *   <li>按名字在宿主父类型链上取候选，<b>唯一</b>命中即补全描述符，并标
 *       {@link Projection#REFERENCE_SHAPE_INCOMPLETE}——这是我们自己的写法要补，不是模组缺陷；</li>
 *   <li>同名多候选给出 {@link Reason#MEMBER_NAME_AMBIGUOUS} 并列出全部候选，<b>绝不猜</b>；</li>
 *   <li>一个都没有就是 {@link Reason#MEMBER_NOT_MAPPED}。</li>
 * </ul>
 *
 * <h2>查不到时的原因</h2>
 *
 * <p>每种原因的修法不同，不能压成一枚笼统码：
 *
 * <ol>
 *   <li>{@link Reason#MEMBER_MALFORMED}：成员既不是 {@code name(descriptor)} / {@code name:descriptor}，
 *       也不是一个合法的裸名字。</li>
 *   <li>{@link Reason#CLASS_MAPPED_BUT_NOT_INDEXED}：类在映射表里，宿主索引却没有——索引覆盖面缺口。</li>
 *   <li>{@link Reason#CLASS_NOT_MAPPED_AND_NOT_INDEXED}：类既不在映射表也不在索引——不是宿主提供的类。</li>
 *   <li>{@link Reason#MEMBER_NOT_MAPPED}：类在索引里，但这个成员在映射表里没有对照，按原名查字节码也没有。</li>
 *   <li>{@link Reason#MEMBER_NOT_IN_CLASS}：成员映射到了，但目标类（含整条父类型链）没声明它。</li>
 *   <li>{@link Reason#MEMBER_NAME_AMBIGUOUS}：只有名字的引用在宿主里对应多个成员，缺描述符无法定夺。</li>
 * </ol>
 */
public final class HostMemberProjection {

    /** 投影不到的精确原因。 */
    public enum Reason {
        MEMBER_MALFORMED,
        CLASS_MAPPED_BUT_NOT_INDEXED,
        CLASS_NOT_MAPPED_AND_NOT_INDEXED,
        MEMBER_NOT_MAPPED,
        MEMBER_NOT_IN_CLASS,
        MEMBER_NAME_AMBIGUOUS
    }

    /** 命中的是哪一种写法。 */
    public enum Projection {
        /** 整条对照命中：名字与描述符都换过。 */
        MAPPED,
        /** 名字已经是最终名，只把描述符里的类型换掉。 */
        DESCRIPTOR_ONLY,
        /** 两个命名空间同名，原样命中。 */
        IDENTITY,
        /** 引用里没有描述符，描述符是按宿主字节码唯一补出来的。 */
        REFERENCE_SHAPE_INCOMPLETE
    }

    /** 一条成员坐标：类（内部名）+ 成员名 + 成员描述符。 */
    private record Key(String owner, String name, String descriptor) {}

    /** 只有名字时的坐标：类（内部名）+ 成员名。 */
    private record NameKey(String owner, String name) {}

    /** 投影结果的两态：解析成功，或带码的未解析。 */
    public sealed interface Resolution {

        /** 在宿主字节码里真实存在：给出目标命名空间坐标与真实声明者。 */
        record Resolved(
                String fromNamespace,
                String toNamespace,
                String className,
                String member,
                HostNameMappings.MemberKind kind,
                Projection projection,
                String declaredBy,
                String origin)
                implements Resolution {}

        /** 解析不到：码 + 证据。 */
        record Unresolved(Reason reason, String className, String member, String detail)
                implements Resolution {}

        /**
         * 裸名引用在父类型链上命中多个成员：**不是歧义，是上游允许的形态**。
         *
         * <p>Mixin 对「只写名字」的选择器语义是**所有同名成员全部命中、全部注入**；把它记成
         * {@link Reason#MEMBER_NAME_AMBIGUOUS} 等于把玩家本来该有的几处注入删掉，而日志里只剩一行
         * 「我们不知道选哪个」。每条命中都带真实声明者（来自宿主字节码，不是猜的），调用方逐条落地
         * 并把 {@link #matches()} 的条数如实报到台账与摘要里。
         */
        record Multiple(List<Resolved> matches) implements Resolution {
            public Multiple {
                Objects.requireNonNull(matches, "matches");
                if (matches.size() < 2) {
                    // 一条命中就是 Resolved：让它走这一档，调用方会以为「多命中」是常态而不再核对计数。
                    throw new IllegalArgumentException(
                            "Multiple 至少有两条命中；一条命中的情形是 Resolved：" + matches.size());
                }
                matches = List.copyOf(matches);
            }
        }
    }

    /**
     * 两套命名空间的规范拼写。{@link MappingProfile} 的 {@code artifactNamespace}／{@code runtimeNamespace}
     * 落地后由档案给值，装配点不再从这里取；在那之前这里是唯一的一份。
     */
    public static final String MOJMAP = "mojmap";

    public static final String INTERMEDIARY = "intermediary";
    private static final String ROOT_CLASS = "java.lang.Object";
    private static final int MAX_LISTED_CANDIDATES = 8;
    private static final java.util.regex.Pattern BARE_NAME = java.util.regex.Pattern.compile("[A-Za-z0-9_$<>]+");

    private final HostNameMappings toMojmapSide;
    private final HostNameMappings toIntermediarySide;
    /**
     * SRG 这一侧（{@code m_117118_} / {@code f_12345_}）：同一个条目的第三种拼写，不是第四张表。
     *
     * <p>Forge 侧 refmap 的值就是 SRG 形（键是 mojmap 全称）。不接这一侧，20 件 Forge 制品的注入目标
     * 一条都进不了计划——那是我们的债，不是模组写错。
     */
    private final Optional<HostSrgMappings> srgNames;

    private final String mojmapNamespace;
    private final String intermediaryNamespace;
    private final Map<Key, Key> mojmapToIntermediary;
    private final Map<Key, Key> intermediaryToMojmap;
    private final Map<NameKey, Set<String>> nameOnlyToIntermediary;
    private final Map<NameKey, Set<String>> nameOnlyToMojmap;
    private final int unjoinedCount;
    private final Set<String> unjoinedEntries;

    private HostMemberProjection(
            HostNameMappings mojmapSide,
            HostNameMappings intermediarySide,
            Map<Key, Key> mojmapToIntermediary,
            Map<Key, Key> intermediaryToMojmap,
            Map<NameKey, Set<String>> nameOnlyToIntermediary,
            Map<NameKey, Set<String>> nameOnlyToMojmap,
            int unjoinedCount,
            Set<String> unjoinedEntries,
            Optional<HostSrgMappings> srgNames) {
        this.toMojmapSide = mojmapSide;
        this.toIntermediarySide = intermediarySide;
        this.mojmapNamespace = mojmapSide.namespace();
        this.intermediaryNamespace = intermediarySide.namespace();
        this.mojmapToIntermediary = Map.copyOf(mojmapToIntermediary);
        this.intermediaryToMojmap = Map.copyOf(intermediaryToMojmap);
        this.nameOnlyToIntermediary = Map.copyOf(nameOnlyToIntermediary);
        this.nameOnlyToMojmap = Map.copyOf(nameOnlyToMojmap);
        this.unjoinedCount = unjoinedCount;
        this.unjoinedEntries = Collections.unmodifiableSet(new TreeSet<>(unjoinedEntries));
        this.srgNames = srgNames;
    }

    /**
     * 最小装配：两份映射文档 → 一个可用投影。宿主加载器装配时调这一处，不必自己拼解析器 + join。
     *
     * <p>调用之后，翻译任意成员坐标只有一种形状：
     * {@code projection.resolve(index, 类名命名空间, 成员命名空间, 类名, 成员)}。
     * 索引由调用方建（{@link HostClassIndex#ofSources}，宿主 jar + 库清单 + 参评集制品），
     * 投影不认识索引，只认识映射表——两件事分开，装配方才不会把「谁说类在哪」搞混。
     *
     * @param mojmapMappings        Mojang 的 ProGuard 文本（{@code client.txt}）
     * @param intermediaryMappings  Fabric 的 Tiny v2（{@code .tiny} 或 {@code intermediary-<version>-v2.jar}）
     */
    public static HostMemberProjection fromMappings(Path mojmapMappings, Path intermediaryMappings)
            throws IOException {
        Objects.requireNonNull(mojmapMappings, "mojmap 映射文档不得为空");
        Objects.requireNonNull(intermediaryMappings, "intermediary 映射文档不得为空");
        return join(
                HostNameMappings.fromProguardText(MOJMAP, mojmapMappings),
                HostNameMappings.fromTinyV2(INTERMEDIARY, intermediaryMappings));
    }

    /**
     * 带 SRG 一侧的入口：Forge 制品的 refmap 值是 SRG 形，这一侧缺席时那些目标只能记成缺口。
     *
     * <p>数据来源（本机已验）：{@code ~/.gradle/caches/forge_gradle/minecraft_user_repo/de/oceanlabs/mcp/
     * mcp_config/<版本>/srg_to_official_<mc>.tsrg}——tsrg2，7436 类 / 80654 个成员（49651 方法 + 31003 字段）。
     */
    public static HostMemberProjection fromMappings(
            Path mojmapMappings, Path intermediaryMappings, Path srgMappings) throws IOException {
        Objects.requireNonNull(srgMappings, "SRG 映射文档不得为空");
        return join(
                HostNameMappings.fromProguardText(MOJMAP, mojmapMappings),
                HostNameMappings.fromTinyV2(INTERMEDIARY, intermediaryMappings),
                Optional.of(HostSrgMappings.fromTsrg(srgMappings)));
    }

    /**
     * 把两份映射表联结成双向成员投影。
     *
     * @param mojmapSide       混淆 → mojmap 的映射（Mojang {@code client.txt}）
     * @param intermediarySide 混淆 → intermediary 的映射（Fabric Tiny v2）
     */
    public static HostMemberProjection join(HostNameMappings mojmapSide, HostNameMappings intermediarySide) {
        return join(mojmapSide, intermediarySide, Optional.empty());
    }

    /** 三侧联结：mojmap / intermediary / SRG（SRG 一侧可以缺席，缺席时行为与两侧联结一致）。 */
    public static HostMemberProjection join(
            HostNameMappings mojmapSide,
            HostNameMappings intermediarySide,
            Optional<HostSrgMappings> srgNames) {
        Objects.requireNonNull(srgNames, "SRG 槽位不得为空，没有 SRG 表用 Optional.empty()");
        Objects.requireNonNull(mojmapSide, "mojmap 侧映射不得为空");
        Objects.requireNonNull(intermediarySide, "intermediary 侧映射不得为空");
        if (mojmapSide.namespace().equals(intermediarySide.namespace())) {
            throw new IllegalArgumentException(
                    "两侧映射的命名空间相同（" + mojmapSide.namespace() + "），联结没有意义");
        }
        Map<Key, Key> forward = new HashMap<>();
        Map<Key, Key> backward = new HashMap<>();
        Map<NameKey, Set<String>> forwardNames = new HashMap<>();
        Map<NameKey, Set<String>> backwardNames = new HashMap<>();
        int unjoined = 0;
        Set<String> unjoinedEntries = new TreeSet<>();
        for (HostNameMappings.MemberEntry entry : mojmapSide.memberEntries()) {
            // 两张表的键都在**各自 ns0（源命名空间）**里：proguard 侧是 official，mojmap->intermediary 侧是 mojmap。
            // 拿 official 坐标去查 mojmap 键的表，只有「official 名恰等于 mojmap 名」的成员能命中——今天那 25 个
            // DontObfuscate 类那一族。所以查之前先把这一条翻到 mojmap 坐标：owner 与描述符都要翻，名字取 mappedName。
            Optional<String> intermediaryName = intermediarySide.mappedMember(
                    mojmapSide.classNameOrSame(entry.owner()),
                    entry.mappedName(),
                    mojmapSide.remapDescriptor(entry.descriptor()),
                    entry.kind());
            if (intermediaryName.isEmpty()) {
                // 仓里存在两种 intermediary 表形态：产品路喂 `mojmap -> intermediary`（ns0 = mojmap，上面那次查得到），
                // 合成/历史表喂 `official -> intermediary`（ns0 = official，键就是 official 坐标）。
                // 两种形态对同一份事实必须给出同一结论，所以查不到时按原坐标再查一次——这是同一条判据的第二种输入，
                // 不是第二套判据；命中的写进下面同一张 forward 表，不另开分支。
                intermediaryName =
                        intermediarySide.mappedMember(entry.owner(), entry.name(), entry.descriptor(), entry.kind());
            }
            if (intermediaryName.isEmpty()) {
                unjoined++;
                String owner = mojmapSide.classNameOrSame(entry.owner());
                String text = entry.kind() == HostNameMappings.MemberKind.FIELD
                        ? entry.mappedName() + ":" + mojmapSide.remapDescriptor(entry.descriptor())
                        : entry.mappedName() + mojmapSide.remapDescriptor(entry.descriptor());
                unjoinedEntries.add(owner + "#" + text);
                continue;
            }
            Key mojmapKey = new Key(
                    mojmapSide.classNameOrSame(entry.owner()),
                    entry.mappedName(),
                    mojmapSide.remapDescriptor(entry.descriptor()));
            Key intermediaryKey = new Key(
                    intermediarySide.classNameOrSame(entry.owner()),
                    intermediaryName.get(),
                    intermediarySide.remapDescriptor(entry.descriptor()));
            forward.put(mojmapKey, intermediaryKey);
            backward.put(intermediaryKey, mojmapKey);
            collect(forwardNames, new NameKey(mojmapKey.owner(), mojmapKey.name()), intermediaryKey.name());
            collect(backwardNames, new NameKey(intermediaryKey.owner(), intermediaryKey.name()), mojmapKey.name());
        }
        return new HostMemberProjection(
                mojmapSide,
                intermediarySide,
                forward,
                backward,
                forwardNames,
                backwardNames,
                unjoined,
                unjoinedEntries,
                srgNames);
    }

    private static void collect(Map<NameKey, Set<String>> sink, NameKey key, String name) {
        sink.computeIfAbsent(key, ignored -> new TreeSet<>()).add(name);
    }

    /** mojmap 侧映射本体：装配方要让索引换到宿主命名空间时用它，不必自己再解析一遍文档。 */
    public HostNameMappings mojmapMappings() {
        return toMojmapSide;
    }

    /** intermediary 侧映射本体。 */
    public HostNameMappings intermediaryMappings() {
        return toIntermediarySide;
    }

    public String mojmapNamespace() {
        return mojmapNamespace;
    }

    public String intermediaryNamespace() {
        return intermediaryNamespace;
    }

    /**
     * mojmap 那一侧的类名表（与 preview 用的是同一份，不另建）。
     *
     * <p>给 {@link HostClassIndex#answering} 用：索引的一份条目要同时答真实名、intermediary、mojmap，
     * 而这三套拼写的唯一来源就是这两张表——两处各自持有映射，就会出现「投影认得、索引不认得」。
     */
    public HostNameMappings mojmapSide() {
        return toMojmapSide;
    }

    /** intermediary 那一侧的类名表，同上。 */
    public HostNameMappings intermediarySide() {
        return toIntermediarySide;
    }

    /** {@code mojmap → intermediary} 方向的成员坐标条数。 */
    public int mojmapToIntermediaryCount() {
        return mojmapToIntermediary.size();
    }

    /** {@code intermediary → mojmap} 方向的成员坐标条数。 */
    public int intermediaryToMojmapCount() {
        return intermediaryToMojmap.size();
    }

    /** 一侧映射有、另一侧没有、因此没有编造进来的成员条数。 */
    public int unjoinedCount() {
        return unjoinedCount;
    }

    /**
     * 未联结的成员坐标（{@code owner#name+descriptor}，mojmap 侧），升序。
     *
     * <p>只给坐标不给“结论”：这些成员在两侧映射里对不上，就是没有对照，不推测它们在另一边叫什么。
     * 暴露出来是为了能回答“这个缺口有多大、被引到多少条”，而不是让它停在一个计数里。
     */
    public Set<String> unjoinedEntries() {
        return Collections.unmodifiableSet(unjoinedEntries);
    }

    /** 未联结成员的描述符直方图（描述符 → 条数），降序在前由调用方决定。 */
    public Map<String, Integer> unjoinedDescriptorHistogram() {
        Map<String, Integer> histogram = new TreeMap<>();
        for (String entry : unjoinedEntries) {
            int separator = entry.indexOf('#');
            String member = separator < 0 ? entry : entry.substring(separator + 1);
            int open = member.indexOf('(');
            int colon = member.indexOf(':');
            String descriptor;
            if (open >= 0) {
                descriptor = member.substring(open);
            } else if (colon >= 0) {
                descriptor = member.substring(colon + 1);
            } else {
                descriptor = "?";
            }
            histogram.merge(descriptor, 1, Integer::sum);
        }
        return Map.copyOf(histogram);
    }

    /** 确定性快照：两向条目数与未联结数，用于把报告口径写死而不是口头描述。 */
    public Map<String, Integer> snapshotCounts() {
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put(mojmapNamespace + "->" + intermediaryNamespace, mojmapToIntermediary.size());
        counts.put(intermediaryNamespace + "->" + mojmapNamespace, intermediaryToMojmap.size());
        counts.put("unjoined", unjoinedCount);
        return Map.copyOf(counts);
    }

    /** 制品侧成员引用 → 我们侧的同一个成员；两个方向都靠投影，不靠两份重载。 */
    public sealed interface Reference {

        /** 归位成功：{@code owner} 与描述符都已在我们侧的命名空间里。 */
        record Resolved(String owner, String member, String declaredBy, Projection projection) implements Reference {}

        /** 归不到位：原因与证据，消费方据此带码拒绝，不许自己再猜一次。 */
        record Unresolved(Reason reason, String detail) implements Reference {}
    }

    /**
     * 把制品侧的成员引用（{@code owner} 与{@code descriptor} 都可能写着 mojmap）归位到我们侧（intermediary）。
     *
     * <h2>为什么必须有这一处</h2>
     *
     * <p>真实 Forge 制品里，字节码引用的是 mojmap 名与 mojmap 描述符，例如
     * {@code net/minecraftforge/registries/IForgeRegistry#getKey(Ljava/lang/Object;)Lnet/minecraft/resources/ResourceLocation;}
     * （13 件语料里出现 26 次）、{@code NetworkRegistry#newSimpleChannel(Lnet/minecraft/resources/ResourceLocation;…)}。
     * 而我们的垫片按 intermediary 声明。**同一个语义在一份 classpath 上是同一个方法**——
     * 写两份重载在 JVM 里是两个方法，模组拿到的是链接错误，而错误信息会指向垫片本身。
     *
     * <h2>三种输入，一个答案</h2>
     *
     * <ol>
     *   <li><b>MC 类型 + 在索引里</b>：成员名与描述符都过投影，成员名还要沿继承链归位；</li>
     *   <li><b>MC 类型 + 不在索引里</b>：{@link Reference.Unresolved}，理由是「我们有映射但没索引到它」，
     *       <b>不是</b>「这个成员不存在」；</li>
     *   <li><b>非 MC 类型</b>（我们自己的垫片、库、模组自身）：类名与成员名原样，只把<b>描述符</b>换到
     *       intermediary —— 那些类型不在映射表里，它们的名字本身就是最终名。</li>
     * </ol>
     *
     * @param owner      制品侧写的类型，内部名（{@code net/minecraftforge/network/NetworkRegistry}）或点分都可
     * @param memberName 成员名（制品侧写法）
     * @param descriptor 描述符（制品侧写法：里面的 MC 类型可能是 mojmap）
     */
    public Reference locateReference(
            HostClassIndex index, String owner, String memberName, String descriptor, HostNameMappings.MemberKind kind) {
        Objects.requireNonNull(index, "宿主索引不得为空");
        Objects.requireNonNull(owner, "成员引用的 owner 不得为空");
        Objects.requireNonNull(memberName, "成员名不得为空");
        Objects.requireNonNull(descriptor, "描述符不得为空");
        String ownerIntermediary = projectClassTo(intermediaryNamespace, owner);
        String descriptorIntermediary = remapDescriptorTo(intermediaryNamespace, descriptor);
        String memberIntermediary = kind == HostNameMappings.MemberKind.METHOD
                ? memberName + descriptorIntermediary
                : memberName + ":" + descriptorIntermediary;
        String ownerDotted = ownerIntermediary.replace('/', '.');

        if (index.facts(ownerDotted).isEmpty() && !index.facts(owner.replace('/', '.')).isPresent()) {
            if (!isMappedClass(mojmapNamespace, ownerDotted) && !isMappedClass(intermediaryNamespace, ownerDotted)) {
                // 非 MC 类型：名字是最终名，只有描述符需要翻译。
                return new Reference.Resolved(
                        ownerIntermediary, memberIntermediary, ownerDotted, Projection.IDENTITY);
            }
            return new Reference.Unresolved(
                    Reason.CLASS_MAPPED_BUT_NOT_INDEXED,
                    "映射表认得 " + owner + "，但宿主索引里没有它：这是我们没索引到，" +
                            "不是这条引用不存在");
        }

        // MC 类型的成员名也要换（{@code getBlockState} → {@code method_8320}），所以把**原文**交给解析器，
        // 由它按 mojmap → intermediary 归位；描述符的翻译在候选构造里已经覆盖。
        String memberText = kind == HostNameMappings.MemberKind.METHOD
                ? memberName + descriptor
                : memberName + ":" + descriptor;
        Resolution resolved = resolve(index, mojmapNamespace, intermediaryNamespace, owner, memberText);
        if (resolved instanceof Resolution.Resolved hit) {
            return new Reference.Resolved(
                    hit.className().replace('.', '/'), hit.member(), hit.declaredBy(), hit.projection());
        }
        if (resolved instanceof Resolution.Multiple multiple) {
            // 引用这一档是单值的（refmap 一条键对应一条坐标），多命中在这里表达不了：如实记成歧义，
            // 不挑一条。裸名选择器不走这条路径，它由 {@code JarInjectionTargetRegistry} 按 Multiple 展开。
            return new Reference.Unresolved(
                    Reason.MEMBER_NAME_AMBIGUOUS,
                    "引用 " + memberName + " 在 " + owner + " 上对应 " + multiple.matches().size()
                            + " 个成员: " + describe(multiple.matches().stream()
                                    .map(Resolution.Resolved::member)
                                    .collect(java.util.stream.Collectors.toCollection(TreeSet::new))));
        }
        Resolution.Unresolved miss = (Resolution.Unresolved) resolved;
        return new Reference.Unresolved(miss.reason(), miss.detail());
    }

    /**
     * 类级投影：把 {@code fromNamespace} 里的类名换到另一命名空间。
     *
     * <p>查不到对照时原样返回——未混淆的类（JDK、libraries、模组自身）两个命名空间同名，这是恒等而不是猜测。
     */
    public String projectClass(String fromNamespace, String className) {
        Objects.requireNonNull(className, "类名不得为空");
        requireNamespace(fromNamespace);
        String internal = className.trim().replace('.', '/');
        if (fromNamespace.equals(mojmapNamespace)) {
            Optional<String> obf = toMojmapSide.sourceClassName(internal);
            return obf.isPresent() ? toIntermediarySide.classNameOrSame(obf.get()) : internal;
        }
        Optional<String> obf = toIntermediarySide.sourceClassName(internal);
        return obf.isPresent() ? toMojmapSide.classNameOrSame(obf.get()) : internal;
    }

    /**
     * 同一个类在三种命名空间里的写法：{@code official}（混淆名）、{@code intermediary}、{@code mojmap}。
     *
     * <p>为什么要有这一张：拒绝理由里那句「映射表里也没有这个类型」必须是真断言。索引键可能被建成
     * official，而选择器写的是 intermediary —— 那时映射表明明认得它，只是三种写法里我们只试了两种，
     * 于是把「接线错位」说成了「这个类不存在」，读的人就会把它记成模组的问题。
     *
     * <p>只做名字换算，不改任何判据：能换出几种写法就返回几种，换不出的不出现在结果里（空表示映射表不认）。
     *
     * @return 命名空间 → 点分类名；不含无法确定的项
     */
    public Map<String, String> namespaceSpellings(String className) {
        Objects.requireNonNull(className, "类名不得为空");
        String internal = className.trim().replace('.', '/');
        Optional<String> obf = toMojmapSide.sourceClassName(internal);
        if (obf.isEmpty()) {
            obf = toIntermediarySide.sourceClassName(internal);
        }
        Map<String, String> spellings = new java.util.LinkedHashMap<>();
        obf.ifPresent(official -> {
            spellings.put("official", official.replace('/', '.'));
            spellings.put(mojmapNamespace, toMojmapSide.classNameOrSame(official).replace('/', '.'));
            spellings.put(intermediaryNamespace, toIntermediarySide.classNameOrSame(official).replace('/', '.'));
        });
        return Map.copyOf(spellings);
    }

    /** 类名投影到某一指定命名空间。 */
    public String projectClassTo(String targetNamespace, String className) {
        requireNamespace(targetNamespace);
        return projectClass(
                targetNamespace.equals(mojmapNamespace) ? intermediaryNamespace : mojmapNamespace, className);
    }

    /**
     * SRG 形成员名（{@code m_117118_} / {@code f_12345_}）换成官方名：同一个成员的第三种拼写。
     *
     * <p>只在唯一命中时换。一条都对不上、或同一个 SRG 名对应多个官方名时原样返回——
     * 那种情况由下游既有的码回答（不是「不存在」，是「这张表没覆盖/不唯一」）。
     */
    private String srgSpelling(String className, String member) {
        if (!HostSrgMappings.looksSrg(member)) {
            return member;
        }
        return srgNames
                .map(names -> names.officialCandidates(className.replace('/', '.'), member))
                .filter(candidates -> candidates.size() == 1)
                .map(candidates -> candidates.get(0))
                .orElse(member);
    }

    /** 类名与成员名在同一命名空间的解析。 */
    public Resolution resolve(HostClassIndex index, String fromNamespace, String className, String member) {
        return resolve(index, fromNamespace, fromNamespace, className, member);
    }

    /**
     * 同一个解析，但允许<b>类名与成员名分别落在不同命名空间</b>——真实制品与真实清单都长这样。
     *
     * <h2>为什么按「候选形态」判定而不是先断言命名空间</h2>
     *
     * <p>一行目标可能同时混着两种写法：类名是官方名、成员名是 intermediary；也可能只混了一半——
     * 名字已经是 {@code getBuffer} 而描述符里的类型还是 {@code Lnet/minecraft/class_1921;}。
     * 先给整行指派一个命名空间，第二种行必然判错。所以这里把「整条对照命中」「名字已是最终名、只把
     * 描述符里的类型换掉」「两个命名空间同名」都算成<b>候选</b>，逐个拿宿主字节码核对——命中是字节码事实，
     * 不是猜出来的名字。
     *
     * @param classNamespace  目标类名所在命名空间
     * @param memberNamespace 成员声明所在命名空间
     */
    public Resolution resolve(
            HostClassIndex index,
            String classNamespace,
            String memberNamespace,
            String className,
            String member) {
        Objects.requireNonNull(index, "宿主索引不得为空");
        if (className == null || className.isBlank()) {
            throw new IllegalArgumentException("目标类名不得为空");
        }
        if (member == null || member.isBlank()) {
            throw new IllegalArgumentException("成员声明不得为空");
        }
        requireNamespace(classNamespace);
        requireNamespace(memberNamespace);
        member = srgSpelling(className, member.trim());
        String mojmapClass = projectClassTo(mojmapNamespace, className);
        String dotted = mojmapClass.replace('/', '.');

        MemberText text;
        try {
            text = parseMember(member.trim());
        } catch (IllegalArgumentException malformed) {
            return refuse(
                    Reason.MEMBER_MALFORMED,
                    dotted,
                    member,
                    "成员 \"" + member + "\" 既不是 name(descriptor)、name:descriptor，也不是一个合法的裸名字（"
                            + malformed.getMessage() + "）");
        }

        Set<String> visited = new LinkedHashSet<>();
        Set<String> unindexed = new TreeSet<>();
        if (text.descriptor() == null) {
            return resolveByName(index, classNamespace, memberNamespace, dotted, member, text, visited);
        }

        String toNamespace = memberNamespace.equals(mojmapNamespace) ? intermediaryNamespace : mojmapNamespace;
        List<Candidate> candidates = candidates(index, mojmapClass, memberNamespace, text);
        for (Candidate candidate : candidates) {
            Optional<String> declaring = declaringClass(index, dotted, candidate.member(), visited, unindexed);
            if (declaring.isPresent()) {
                return new Resolution.Resolved(
                        memberNamespace,
                        toNamespace,
                        dotted,
                        candidate.member(),
                        text.kind(),
                        candidate.projection(),
                        declaring.get(),
                        index.originOf(declaring.get()).orElse("?"));
            }
        }

        if (index.facts(dotted).isEmpty()) {
            boolean mappedClass = isMappedClass(classNamespace, dotted);
            Reason reason = mappedClass ? Reason.CLASS_MAPPED_BUT_NOT_INDEXED : Reason.CLASS_NOT_MAPPED_AND_NOT_INDEXED;
            return refuse(
                    reason,
                    dotted,
                    candidates.get(0).member(),
                    describeAbsentClass(index, classNamespace, dotted, mappedClass));
        }
        Reason reason = candidates.stream().anyMatch(candidate -> candidate.projection() != Projection.IDENTITY)
                ? Reason.MEMBER_NOT_IN_CLASS
                : Reason.MEMBER_NOT_MAPPED;
        return refuse(reason, dotted, candidates.get(0).member(), describeAbsentMember(
                index, memberNamespace, dotted, member, candidates, text, visited, unindexed));
    }

    /**
     * 只有名字的引用的解析：按名字在父类型链上取候选，唯一才补描述符。
     *
     * <p>补出来的描述符来自宿主字节码本身，不是猜的；多候选时不猜，直接把候选列出来。
     */
    private Resolution resolveByName(
            HostClassIndex index,
            String classNamespace,
            String memberNamespace,
            String dotted,
            String member,
            MemberText text,
            Set<String> visited) {
        String toNamespace = memberNamespace.equals(mojmapNamespace) ? intermediaryNamespace : mojmapNamespace;
        if (index.facts(dotted).isEmpty()) {
            boolean mappedClass = isMappedClass(classNamespace, dotted);
            Reason reason = mappedClass ? Reason.CLASS_MAPPED_BUT_NOT_INDEXED : Reason.CLASS_NOT_MAPPED_AND_NOT_INDEXED;
            return refuse(
                    reason, dotted, text.name(), describeAbsentClass(index, classNamespace, dotted, mappedClass));
        }
        Set<String> mojmapNames = mojmapNamesOf(index, dotted, memberNamespace.equals(mojmapNamespace), text.name());
        Set<String> matches = new TreeSet<>();
        Set<String> unindexed = new TreeSet<>();
        for (String name : mojmapNames) {
            matches.addAll(membersNamed(index, dotted, name, visited, unindexed));
        }
        if (matches.size() == 1) {
            String member2 = matches.iterator().next();
            Optional<String> declaring = declaringClass(index, dotted, member2, new LinkedHashSet<>(), unindexed);
            if (declaring.isPresent()) {
                return new Resolution.Resolved(
                        memberNamespace,
                        toNamespace,
                        dotted,
                        member2,
                        member2.contains("(") ? HostNameMappings.MemberKind.METHOD : HostNameMappings.MemberKind.FIELD,
                        Projection.REFERENCE_SHAPE_INCOMPLETE,
                        declaring.get(),
                        index.originOf(declaring.get()).orElse("?"));
            }
        }
        if (matches.size() > 1) {
            // 多命中不是歧义：上游语义是全部命中。逐条给出真实声明者（宿主字节码），交回调用方落地。
            List<Resolution.Resolved> all = new ArrayList<>(matches.size());
            for (String match : matches) {
                HostNameMappings.MemberKind kind = match.contains("(")
                        ? HostNameMappings.MemberKind.METHOD
                        : HostNameMappings.MemberKind.FIELD;
                Optional<String> declaring = declaringClass(index, dotted, match, visited, unindexed);
                if (declaring.isEmpty()) {
                    // 有一条命中说不出声明者，就不再声称这是「全部命中」：那会把一部分命中说成全部。
                    return refuse(
                            Reason.MEMBER_NAME_AMBIGUOUS,
                            dotted,
                            text.name(),
                            "只有名字的引用 \"" + text.name() + "\" 在宿主 " + dotted + " 的父类型链上对应 "
                                    + matches.size() + " 个成员: " + describe(matches)
                                    + "；其中 " + match + " 的声明者没查到，不敢声称这是全部命中");
                }
                all.add(new Resolution.Resolved(
                        memberNamespace,
                        toNamespace,
                        dotted,
                        match,
                        kind,
                        Projection.REFERENCE_SHAPE_INCOMPLETE,
                        declaring.get(),
                        index.originOf(declaring.get()).orElse("?")));
            }
            return new Resolution.Multiple(all);
        }
        return refuse(
                Reason.MEMBER_NOT_MAPPED,
                dotted,
                text.name(),
                "只有名字的引用 \"" + text.name() + "\" 在映射表里没有对照（候选名 " + describe(mojmapNames)
                        + "），宿主 " + dotted + " 的父类型链上也没有同名成员"
                        + (unindexed.isEmpty() ? "" : "；链上未索引因而没探: " + describe(unindexed)));
    }

    /**
     * 只有名字的引用可能对应的 mojmap 名字：同一命名空间就是它自己，跨命名空间查名字表。
     *
     * <p>原名字始终是候选之一：名字表里没有对照的成员（构造器 {@code <init>}/{@code <clinit>}、未映射成员）
     * 在两个命名空间里同名——这是恒等，不是猜测。
     */
    private Set<String> mojmapNamesOf(HostClassIndex index, String dotted, boolean sameNamespace, String name) {
        if (sameNamespace) {
            return Set.of(name);
        }
        Map<NameKey, Set<String>> table = nameOnlyToMojmap;
        Set<String> names = new TreeSet<>();
        names.add(name);
        Set<String> pending = new LinkedHashSet<>(List.of(dotted));
        Set<String> visited = new LinkedHashSet<>();
        while (!pending.isEmpty()) {
            String current = pending.iterator().next();
            pending.remove(current);
            if (!visited.add(current)) {
                continue;
            }
            String inIntermediary = projectClassTo(intermediaryNamespace, current);
            names.addAll(table.getOrDefault(new NameKey(inIntermediary, name), Set.of()));
            index.superTypes(current).ifPresent(pending::addAll);
        }
        return names;
    }

    /**
     * 宿主父类型链上所有叫这个名字的成员（方法与字段都算，写法带描述符）。
     *
     * <p>链上某一环不在索引内时不再向上——这不是静默降级：调用方已经核过目标类存在，且最终「一个都没命中」
     * 由 {@link #resolveByName} 带码拒绝，探查过的类也全部写进 detail。
     */
    private static List<String> membersNamed(
            HostClassIndex index, String dotted, String name, Set<String> visited, Set<String> unindexed) {
        List<String> matches = new ArrayList<>();
        Set<String> pending = new LinkedHashSet<>(List.of(dotted));
        Set<String> seen = new LinkedHashSet<>();
        while (!pending.isEmpty()) {
            String current = pending.iterator().next();
            pending.remove(current);
            if (!seen.add(current)) {
                continue;
            }
            visited.add(current);
            Optional<HostClassIndex.ClassFacts> facts = index.facts(current);
            if (facts.isPresent()) {
                for (String method : facts.get().methods()) {
                    if (method.startsWith(name + "(")) {
                        matches.add(method);
                    }
                }
                for (String field : facts.get().fields()) {
                    int separator = field.indexOf(':');
                    if (separator > 0 && field.substring(0, separator).equals(name)) {
                        matches.add(field);
                    }
                }
                index.superTypes(current).ifPresent(pending::addAll);
            } else {
                unindexed.add(current);
            }
        }
        return matches;
    }

    /** 一种成员写法：目标命名空间里的 {@code name+descriptor} 加上它由哪种投影得来。 */
    private record Candidate(String member, Projection projection) {}

    private List<Candidate> candidates(
            HostClassIndex index, String mojmapClass, String memberNamespace, MemberText text) {
        List<Candidate> candidates = new ArrayList<>();
        // 两个方向都要走，因为「成员写在哪套命名空间」不由类名决定，也不由调用方声明的
        // memberNamespace 决定：制品常把类写成 intermediary、成员写成 mojmap（refmap 产物），也常反过来。
        // 两张表各自按自己的拼写建键（forward 是 mojmap、backward 是 intermediary），查不中的那条自然是空，
        // 所以两条都试没有代价。此前 forward 只在 memberNamespace==intermediary 时试——而那正是它的键
        // （mojmap 名字 + mojmap 描述符）永远对不上的那一格，于是「类名与成员名都写 mojmap」这一类
        // 只能落到 IDENTITY，再被报成 MEMBER_NOT_MAPPED（假缺口，责任还翻给模组）。
        Key mapped = lookupWithAncestors(index, mojmapClass, text);
        if (mapped == null) {
            mapped = lookupIntermediaryWithAncestors(index, mojmapClass, text);
        }
        if (mapped != null) {
            candidates.add(new Candidate(
                    memberOf(mapped.name(), mapped.descriptor(), text.kind()), Projection.MAPPED));
        }
        // 名字已经是最终名、只有描述符里的类型还在另一套命名空间 —— **两个方向都要试**。
        // 真实制品里大量如此（Botania 的构造器目标就是：类名已经是 intermediary，描述符还是
        // Lnet/minecraft/tags/TagKey; 这一套）。只试一个方向时，这种行永远落不到任何候选上，
        // 于是被说成「同名不同描述符」——而事实是同一条签名，只是我们没换过去。
        for (String target : List.of(mojmapNamespace, intermediaryNamespace)) {
            String descriptorInTarget = remapDescriptorTo(target, text.descriptor());
            if (descriptorInTarget.equals(text.descriptor())) {
                continue;
            }
            String member = memberOf(text.name(), descriptorInTarget, text.kind());
            if (candidates.stream().noneMatch(candidate -> candidate.member().equals(member))) {
                candidates.add(new Candidate(member, Projection.DESCRIPTOR_ONLY));
            }
        }
        String identity = memberOf(text.name(), text.descriptor(), text.kind());
        if (candidates.stream().noneMatch(candidate -> candidate.member().equals(identity))) {
            candidates.add(new Candidate(identity, Projection.IDENTITY));
        }
        return candidates;
    }

    /**
     * 沿宿主父类型链（父类 + 接口）把成员对照查一遍。
     *
     * <p>投影表按「声明类」记账，而制品常常写子类：{@code LocalPlayer#method_24515} 的对照在
     * {@code Entity} 上，{@code Level#method_8314} 的在 {@code LevelAccessor} 接口上。
     */
    private Key lookupWithAncestors(HostClassIndex index, String mojmapClass, MemberText text) {
        // 整条链统一用 intermediary 走：投影表按 (intermediary 声明类, mojmap 名字, mojmap 描述符) 记账，
        // 而 index.superTypes(...) 给的也是条目自己的写法。混着两种写法走链，第二层开始就查错类
        // （曾经因此把 Level#getBlockState 判成「成员不存在」，而它就在 BlockGetter 上）。
        Set<String> pending = new LinkedHashSet<>(List.of(mojmapClass.replace('/', '.')));
        Set<String> visited = new LinkedHashSet<>();
        while (!pending.isEmpty()) {
            String current = pending.iterator().next();
            pending.remove(current);
            if (!visited.add(current)) {
                continue;
            }
            // 用 forward（mojmap → intermediary）：这张表的键是「mojmap 类名 + mojmap 名字 + mojmap 描述符」。
            // 拿 backward 去查（键是 intermediary 名与描述符）永远查不到——那正是这条路径此前从不产出
            // MAPPED 候选的原因，而它上游掩在 DESCRIPTOR_ONLY 后面看不出来。
            // 键里的类名必须是**内部名（斜杠）**：两张成员表都由映射表的类名建成，而映射表里类名是
            // `net/minecraft/...` 这种内部名。链在索引的写法（点分）上爬，查表时换回内部名。
            Key hit = mojmapToIntermediary.get(new Key(current.replace('.', '/'), text.name(), text.descriptor()));
            if (hit != null) {
                return hit;
            }
            // index.superTypes 按条目自己的写法（intermediary）返回父类型；换回 mojmap 才能继续走同一张表。
            index.superTypes(projectClassTo(intermediaryNamespace, current))
                    .ifPresent(parents -> parents.forEach(parent ->
                            pending.add(projectClassTo(mojmapNamespace, parent))));
        }
        return null;
    }

    /**
     * 反向走链：输入是 <b>intermediary</b> 成员名时，查 {@code intermediaryToMojmap} 换回 mojmap 写法。
     *
     * <p>为什么键要换成 intermediary 类名：这张表的键是「intermediary 类 + intermediary 名 + intermediary 描述符」，
     * 而链上的 {@code index.superTypes} 本来就按条目自己的写法（intermediary）给父类型——两者同源，
     * 不需要再投影一次。混用会在第二层开始查错类，和 forward 那条注释里说的是同一个坑。
     */
    private Key lookupIntermediaryWithAncestors(HostClassIndex index, String mojmapClass, MemberText text) {
        // 键的拼写必须是**内部名**（斜杠）：两张成员表都由映射表的名字建成，
        // 而映射表里类名是 `net/minecraft/class_1` 这种形式。用点分名去查会永远落空，
        // 主查询路径再落回 IDENTITY——那正是「表里明明有这一行」被报成未映射的原因。
        // 链要在**索引的写法**上爬（`index.superTypes` 按条目自己的拼写给父类型，这里索引是 mojmap 名），
        // 每一跳再换成中介写法去查反向表——反过来做（从中介名开始爬）在第一步就断了：
        // `superTypes(net/minecraft/class_3)` 在 mojmap 键的索引里一条父类型也找不到，
        // 于是「映射挂在父类上」的那一档永远解不出来（LocalPlayer#method_1 就是这一档）。
        Set<String> pending = new LinkedHashSet<>(List.of(mojmapClass.replace('/', '.')));
        Set<String> visited = new LinkedHashSet<>();
        while (!pending.isEmpty()) {
            String current = pending.iterator().next();
            pending.remove(current);
            if (!visited.add(current)) {
                continue;
            }
            // 键的拼写必须是**内部名**（斜杠）：两张成员表都由映射表的名字建成，
            // 映射表里类名是 `net/minecraft/class_1` 这种形式；用点分名去查会永远落空，
            // 主查询路径再落回 IDENTITY——那正是「表里明明有这一行」被报成未映射的原因。
            Key hit = intermediaryToMojmap.get(new Key(
                    projectClassTo(intermediaryNamespace, current), text.name(), text.descriptor()));
            if (hit != null) {
                return hit;
            }
            index.superTypes(current.replace('.', '/'))
                    .ifPresent(parents -> parents.forEach(parent -> pending.add(parent.replace('/', '.'))));
        }
        return null;
    }

    /**
     * 沿宿主父类型链（父类 + 接口）找声明该成员的类。
     *
     * <p>链上某一环不在索引内时不再向上；探查过的类都写进 {@code visited}，最终「没找到」与「没查完」
     * 都由调用方的带码拒绝区分，不在这里静默返回成功。
     */
    private static Optional<String> declaringClass(
            HostClassIndex index, String dotted, String member, Set<String> visited, Set<String> unindexed) {
        Set<String> pending = new LinkedHashSet<>(List.of(dotted));
        while (!pending.isEmpty()) {
            String current = pending.iterator().next();
            pending.remove(current);
            if (!visited.add(current)) {
                continue;
            }
            Optional<HostClassIndex.ClassFacts> facts = index.facts(current);
            if (facts.isPresent() && (facts.get().methods().contains(member)
                    || facts.get().fields().contains(member))) {
                return Optional.of(current);
            } else if (facts.isPresent()) {
                index.superTypes(current).ifPresent(pending::addAll);
            } else {
                unindexed.add(current);
            }
        }
        return Optional.empty();
    }

    /** 带码的未解析：所有否定分支都经这里，静态检查据此认定「生成了拒绝记录」而不是静默兜底。 */
    private static Resolution.Unresolved refuse(Reason reason, String className, String member, String detail) {
        return new Resolution.Unresolved(reason, className, member, detail);
    }

    private static String memberOf(String name, String descriptor, HostNameMappings.MemberKind kind) {
        return kind == HostNameMappings.MemberKind.METHOD ? name + descriptor : name + ":" + descriptor;
    }

    /** 把描述符里的每个对象类型投影到目标命名空间；未混淆的类型原样保留。 */
    public String remapDescriptorTo(String targetNamespace, String descriptor) {
        Objects.requireNonNull(descriptor, "描述符不得为空");
        requireNamespace(targetNamespace);
        if (descriptor.startsWith("(")) {
            Type method;
            try {
                method = Type.getMethodType(descriptor);
            } catch (RuntimeException malformed) {
                throw new IllegalArgumentException("方法描述符不合法: " + descriptor, malformed);
            }
            StringBuilder text = new StringBuilder("(");
            for (Type argument : method.getArgumentTypes()) {
                text.append(remapTypeTo(targetNamespace, argument));
            }
            return text.append(')').append(remapTypeTo(targetNamespace, method.getReturnType())).toString();
        }
        Type type;
        try {
            type = Type.getType(descriptor);
        } catch (RuntimeException malformed) {
            throw new IllegalArgumentException("字段描述符不合法: " + descriptor, malformed);
        }
        return remapTypeTo(targetNamespace, type);
    }

    private String remapTypeTo(String targetNamespace, Type type) {
        if (type.getSort() == Type.OBJECT) {
            return "L" + projectClassTo(targetNamespace, type.getInternalName()) + ";";
        }
        if (type.getSort() == Type.ARRAY) {
            String prefix = "[".repeat(type.getDimensions());
            Type element = type.getElementType();
            if (element.getSort() == Type.OBJECT) {
                return prefix + "L" + projectClassTo(targetNamespace, element.getInternalName()) + ";";
            }
            return prefix + element.getDescriptor();
        }
        return type.getDescriptor();
    }

    private void requireNamespace(String namespace) {
        if (!namespace.equals(mojmapNamespace) && !namespace.equals(intermediaryNamespace)) {
            throw new IllegalArgumentException("未知命名空间 \"" + namespace + "\"：只有 " + mojmapNamespace
                    + " 与 " + intermediaryNamespace + " 两向");
        }
    }

    private boolean isMappedClass(String classNamespace, String dotted) {
        HostNameMappings side = classNamespace.equals(mojmapNamespace) ? toMojmapSide : toIntermediarySide;
        return side.sourceClassName(dotted.replace('.', '/')).isPresent();
    }

    private String describeAbsentClass(HostClassIndex index, String classNamespace, String dotted, boolean mappedClass) {
        String origin = index.originOf(dotted).orElse("");
        if (mappedClass) {
            return "类 " + dotted + " 在 " + classNamespace + " 映射表里有对照，但宿主索引（" + index.classCount()
                    + " 个类）没有它" + (origin.isEmpty() ? "" : "（来源 " + origin + "）")
                    + "：索引覆盖面缺口，不是模组写错";
        }
        return "类 " + dotted + " 既不在 " + classNamespace + " 映射表里、也不在宿主索引（" + index.classCount()
                + " 个类）里：它不是宿主提供的类（模组自身、未收录的 libraries 或 JDK），补索引之前解析不到";
    }

    private String describeAbsentMember(
            HostClassIndex index,
            String memberNamespace,
            String dotted,
            String inputMember,
            List<Candidate> candidates,
            MemberText text,
            Set<String> visited,
            Set<String> unindexed) {
        StringBuilder detail = new StringBuilder();
        detail.append("输入 ").append(memberNamespace).append(" 成员 ").append(inputMember);
        detail.append("；尝试过的写法: ");
        List<String> forms = new ArrayList<>();
        for (Candidate candidate : candidates) {
            forms.add(candidate.member() + "(" + candidate.projection() + ")");
        }
        detail.append(String.join("、", forms));
        detail.append("；已探查的父类型链: ").append(String.join(" → ", visited));
        Optional<HostClassIndex.ClassFacts> target = index.facts(dotted);
        if (target.isPresent()) {
            Set<String> sameName = new TreeSet<>();
            for (String method : target.get().methods()) {
                if (method.startsWith(text.name() + "(")) {
                    sameName.add(method);
                }
            }
            for (String field : target.get().fields()) {
                int separator = field.indexOf(':');
                if (separator > 0 && field.substring(0, separator).equals(text.name())) {
                    sameName.add(field);
                }
            }
            detail.append("；").append(dotted).append(" 的同类同名候选: ").append(describe(sameName));
        }
        return detail.toString();
    }

    private static String describe(Set<String> candidates) {
        if (candidates.isEmpty()) {
            return "（无）";
        }
        List<String> listed = new ArrayList<>();
        for (String candidate : candidates) {
            if (listed.size() == MAX_LISTED_CANDIDATES) {
                return String.join("、", listed) + "…（共 " + candidates.size() + " 个）";
            }
            listed.add(candidate);
        }
        return String.join("、", listed);
    }

    /** 成员字面量；只有名字时描述符与种类都是 {@code null}（未知，不是任意值）。 */
    private record MemberText(String name, String descriptor, HostNameMappings.MemberKind kind) {}

    private static MemberText parseMember(String text) {
        int paren = text.indexOf('(');
        if (paren > 0) {
            String descriptor = text.substring(paren);
            Type method;
            try {
                method = Type.getMethodType(descriptor);
            } catch (RuntimeException malformed) {
                throw new IllegalArgumentException("方法描述符不合法: " + descriptor, malformed);
            }
            String canonical = Type.getMethodDescriptor(method.getReturnType(), method.getArgumentTypes());
            if (!canonical.equals(descriptor)) {
                throw new IllegalArgumentException("方法描述符夹带了多余内容: " + descriptor);
            }
            return new MemberText(text.substring(0, paren), descriptor, HostNameMappings.MemberKind.METHOD);
        }
        int colon = text.indexOf(':');
        if (colon > 0) {
            String descriptor = text.substring(colon + 1);
            Type field;
            try {
                field = Type.getType(descriptor);
            } catch (RuntimeException malformed) {
                throw new IllegalArgumentException("字段描述符不合法: " + descriptor, malformed);
            }
            if (!field.getDescriptor().equals(descriptor)) {
                throw new IllegalArgumentException("字段描述符夹带了多余内容: " + descriptor);
            }
            return new MemberText(text.substring(0, colon), descriptor, HostNameMappings.MemberKind.FIELD);
        }
        if (paren == 0) {
            throw new IllegalArgumentException("括号出现在成员名之前");
        }
        if (BARE_NAME.matcher(text).matches()) {
            return new MemberText(text, null, null);
        }
        throw new IllegalArgumentException("既没有 '(' 也没有 ':'，且不是合法的成员名");
    }
}
