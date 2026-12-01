package dev.unimute.convert;

import com.fasterxml.jackson.databind.JsonNode;
import dev.unimute.preflight.host.MappingProfile;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Mixin 的 {@code refmap}：把混合类里写的<em>命名成员</em>换成宿主索引里的 intermediary 成员。
 *
 * <h2>为什么必须消费它</h2>
 *
 * <p>refmap 格式是 {@code {"mappings": {"<mixin 类内部名>": {"<原名+描述符>": "L<class_xxx>;method_yyy(...)"}}}}。
 * 以前这里把 {@code refmap} 放进「已识别但对 v1 无影响」的白名单，理由写的是「v1 已把解析后的名称写死」——
 * 审查员在四件真实制品上核过，那句话不成立：sodium 36 条、lithium 209 条、iris 66 条、create 57 条注入目标
 * 以命名成员下发，而宿主索引里只有 intermediary 名，于是解析率被压到 2–11%。
 *
 * <p>白名单的理由必须能被验证：这条理由验不过，就改成真的消费 refmap。
 */
public final class RefMap {


    /** 一个混合类自己的映射表：原名选择器 → {@code L<class>;member}。 */
    private record Entry(String targetClass, String member) {}

    private final Map<String, Map<String, Entry>> byMixinClass = new LinkedHashMap<>();

    /**
     * 类映射：混合类 → （原始类名 → 映射后类名），键值都是点分名。
     *
     * <p>refmap 里有一类条目<b>没有描述符、没有成员名</b>，值也不是 {@code L<class>;member} 而是裸类名：
     * {@code "net.minecraft.block.ComposterBlock$ComposterInventory": "net/minecraft/class_3962$class_3963"}。
     * 这是 <b>类级重命名</b>，不是成员映射。真实制品（lithium 0.11.4 等）的 {@code @Mixin} 目标写的是
     * yarn 名，只有套上这张表才落到 intermediary，索引才找得到——漏掉它，目标会停在 yarn 名上，
     * 预检报「vanilla 类解析不到」，看起来像索引缺类，其实是我们的转换没贴映射。
     */
    private final Map<String, Map<String, String>> classRenames = new LinkedHashMap<>();
    private final Map<MemberNamespace, Integer> namespaceCounts = new LinkedHashMap<>();

    /**
     * 值形态读不懂的条目（{@code <mixin 类> <键> -> <值>}，按字典序）。
     *
     * <p>留着是为了不静默丢：一份表里有 N 条我们读不懂，就必须出现在报表里，而不是让那些选择器
     * 悄悄退回原始名、再由预检报成「目标不存在」。
     */
    private final java.util.TreeSet<String> unreadableValues = new java.util.TreeSet<>();

    /**
     * 落在 SRG、且投影表里查不到的成员条目（{@code <目标类> <成员>}，按字典序）。
     *
     * <p>它们留在表里但保持 SRG 形态，下游按命名空间记账——每条都有自己的原文，
     * 而不是把整张表笼统地说成「SRG 表我们不认」。投影成功的条目不会进这里：
     * 那些已经变成官方名，交给索引侧的官方名↔intermediary 投影，不再是我们的债。
     */
    private final java.util.TreeSet<String> unprojectedSrg = new java.util.TreeSet<>();

    /** 这一份表用的 SRG 投影（调用方给；为空表示映射表不在，SRG 条目只能逐条记缺口）。 */
    private java.util.Optional<SrgMapping> srgMapping = java.util.Optional.empty();

    private RefMap() {}

    /**
     * 没有 {@code refmap} 键时按约定找文件名。
     *
     * <p>Forge / MixinGradle 的约定是「配置名去掉 {@code .mixins} 再加 {@code .refmap.json}」，
     * create 就是这样：{@code create.mixins.json} 旁边放着 {@code create.refmap.json}，配置里一个字都不提。
     * 只认声明不看约定，等于让这类制品的命名成员永远解析不到。
     */
    public static List<String> conventionalCandidates(String configEntry) {
        String base = configEntry.endsWith(".json")
                ? configEntry.substring(0, configEntry.length() - ".json".length())
                : configEntry;
        int slash = base.lastIndexOf('/');
        String directory = slash < 0 ? "" : base.substring(0, slash + 1);
        String name = slash < 0 ? base : base.substring(slash + 1);
        List<String> candidates = new ArrayList<>();
        if (name.endsWith(".mixins")) {
            candidates.add(directory + name.substring(0, name.length() - ".mixins".length()) + ".refmap.json");
        }
        candidates.add(base + ".refmap.json");
        if (name.startsWith("mixins.")) {
            candidates.add(directory + "mixin." + name.substring("mixins.".length()) + ".json");
        }
        return List.copyOf(candidates);
    }

    /** 空表：制品没声明 refmap，或声明的文件不在制品里。 */
    public static RefMap empty() {
        return new RefMap();
    }

    /** 解析一份 refmap 文本；形态不对时返回空表（形态问题在别处报，这里不重复拒绝）。 */
    public static RefMap parse(byte[] json) throws IOException {
        return parse(json, SrgMapping.shared());
    }

    /**
     * 解析一份 refmap 文本，SRG 投影表由调用方给出。
     *
     * <p>为什么要显式传：映射表读不出来是<b>加载器</b>的问题，而调用方那个
     * 「refmap 解析失败 → 制品缺陷」的 try 块紧贴着这里。表在加载处就显式失败（见 {@link SrgMapping}），
     * 不能让它落进制品缺陷那条通道。
     */
    public static RefMap parse(byte[] json, java.util.Optional<SrgMapping> srgMapping) throws IOException {
        return parse(json, srgMapping, MappingProfile.minecraft1201());
    }

    /**
     * 同 {@link #parse(byte[], java.util.Optional)}，但「哪张表是运行期那张」由版本档案给出。
     *
     * <p>为什么不能写死一张表名：{@code data} 的键是「源:运行期」两个命名空间，运行期那一侧随版本变
     * （1.20.1 是 intermediary，去混淆期就是 official 真名）。写死 {@code named:intermediary} 等于把
     * 「哪个版本」钉在转换层里，加一个版本就得改这里。
     *
     * <p>多张表都声称产出运行期名时，先用档案声明的<b>制品侧命名空间</b>收窄（{@code named} 是 Mixin
     * 自己的标签，不在档案里）；收窄后仍不唯一就抛——猜一个的后果是整批目标名按另一套空间解析，
     * 而报错会指向模组。
     */
    public static RefMap parse(byte[] json, java.util.Optional<SrgMapping> srgMapping, MappingProfile profile)
            throws IOException {
        JsonNode root = new ObjectMapper().readTree(json);
        RefMap refMap = new RefMap();
        refMap.srgMapping = srgMapping;
        JsonNode mappings = root.path("mappings");
        if (!mappings.isObject()) {
            return refMap;
        }
        java.util.Optional<JsonNode> runtimeTable = runtimeTable(root.path("data"), profile);
        boolean hasNamedTable = runtimeTable.isPresent();
        JsonNode table = hasNamedTable ? runtimeTable.get() : root.path("data");
        for (Map.Entry<String, JsonNode> mixin : sorted(mappings)) {
            Map<String, Entry> entries = new LinkedHashMap<>();
            JsonNode named = hasNamedTable ? table.path(mixin.getKey()) : null;
            for (Map.Entry<String, JsonNode> item : sorted(mixin.getValue())) {
                JsonNode value = named != null && named.has(item.getKey()) ? named.get(item.getKey()) : item.getValue();
                if (!value.isTextual()) {
                    continue;
                }
                Optional<String> renamed = classTarget(item.getKey(), value.asText());
                if (renamed.isPresent()) {
                    refMap.classRenames
                            .computeIfAbsent(dotted(mixin.getKey()), key -> new LinkedHashMap<>())
                            .put(dotted(item.getKey()), renamed.get());
                    continue;
                }
                Optional<String> constructor = constructorAlias(item.getKey(), value.asText());
                if (constructor.isPresent()) {
                    // 构造器别名：键与值都是描述符本身（`"(Ljava/util/Map;)L…;"`），意思是「这个构造器存在」。
                    // 它是 identity，不是「读不懂」——记成缺口会让 modernfix / Steam_Rails 这类正常制品
                    // 无端背一条永远清不掉的债，也会让 `<init>(…)` 选择器查不到自己。
                    entries.put(constructor.get(), new Entry(null, constructor.get()));
                    continue;
                }
                Entry entry = split(value.asText());
                if (entry != null) {
                    // 命名空间按**原文**统计：{@link #mapsToSrgOnly()} 说的是「这张表本身写的是 SRG」，
                    // 投影之后每条都变成官方名，用投影后的形态统计会让那个判据永远为假。
                    refMap.namespaceCounts.merge(
                            MemberNamespace.classify(entry.member(), List.of()), 1, Integer::sum);
                    entries.put(item.getKey(), refMap.projectSrg(entry));
                } else {
                    refMap.unreadableValues.add(mixin.getKey() + " " + item.getKey() + " -> " + value.asText());
                }
            }
            if (!entries.isEmpty()) {
                refMap.byMixinClass.put(mixin.getKey(), entries);
            }
        }
        return refMap;
    }

    /**
     * {@code data} 里「运行期那一侧等于本档案」的那张表。
     *
     * <p>三种结局分明：没有 {@code data} → 空（退回顶层 {@code mappings}，那是真实 refmap 的常规形态）；
     * 恰好一张 → 用它；两张以上都声称产出运行期名 → 先用档案声明的制品侧命名空间收窄，
     * 仍不唯一就<b>抛</b>，不猜。
     */
    private static java.util.Optional<JsonNode> runtimeTable(JsonNode data, MappingProfile profile) {
        if (!data.isObject()) {
            return java.util.Optional.empty();
        }
        java.util.List<String> matching = new java.util.ArrayList<>();
        java.util.Iterator<String> names = data.fieldNames();
        while (names.hasNext()) {
            String key = names.next();
            int colon = key.lastIndexOf(':');
            if (colon > 0 && key.substring(colon + 1).equals(profile.runtimeNamespace())) {
                matching.add(key);
            }
        }
        java.util.Collections.sort(matching);
        if (matching.size() > 1) {
            java.util.Set<String> artifactSides = new java.util.HashSet<>(profile.artifactNamespaces().values());
            java.util.List<String> narrowed = new java.util.ArrayList<>();
            for (String key : matching) {
                if (artifactSides.contains(key.substring(0, key.lastIndexOf(':')))) {
                    narrowed.add(key);
                }
            }
            if (narrowed.size() == 1) {
                return java.util.Optional.of(data.path(narrowed.get(0)));
            }
            throw new IllegalStateException("refmap 里有 " + matching.size() + " 张表都产出运行期命名空间 \""
                    + profile.runtimeNamespace() + "\"：" + matching
                    + "，按档案声明的制品命名空间 " + artifactSides + " 收窄后仍是 "
                    + narrowed.size() + " 张：不知道哪张该用，不做选择");
        }
        return matching.isEmpty() ? java.util.Optional.empty() : java.util.Optional.of(data.path(matching.get(0)));
    }

    /**
     * 一条类级重命名。
     *
     * <p>判据必须排掉成员条目，两种形态长得很像：成员条目的键带描述符（{@code getX()V}）或值以 {@code L}
     * 开头并以 {@code ;} 分段（{@code L<class>;member}）；类条目的键是裸类名、值是裸类名。
     *
     * @param key   refmap 的键原文
     * @param value refmap 的值原文
     * @return 映射后的点分类名；不是类条目就是空
     */
    private static Optional<String> classTarget(String key, String value) {
        // 冒号是「这是成员」的铁证：字段条目 {@code seed -> field_35125:J} 的键和值都不带括号、不带分号、
        // 也不以 L 开头，只看前三个条件会把它们当成类级重命名——那样字段条目会从成员表里整批消失，
        // 而类映射表里多出一堆 "field_35125:J" 这种不存在的类名（c2me 的 13 条 @Accessor 就这么丢的）。
        boolean bareKey = !key.contains("(") && !key.contains(";") && !key.contains(":") && !key.startsWith("L");
        boolean bareValue = !value.contains("(") && !value.contains(";") && !value.contains(":") && !value.startsWith("L");
        if (!bareKey || !bareValue || !looksLikeClassName(key) || !looksLikeClassName(value)) {
            return Optional.empty();
        }
        return Optional.of(dotted(value));
    }

    /**
     * 类名形态：点分或斜杠分段的标识符，不含空格、问号这类字符。
     *
     * <p>这一步是必要的：refmap 的普通文本值（形态坏掉的条目、或我们还不认识的写法）如果不看形态，
     * 会被当成「类级重命名」收进类映射表，等于往表里塞一个不存在的类名——查得到但永远对不上号。
     */
    private static boolean looksLikeClassName(String text) {
        if (text.isBlank()) {
            return false;
        }
        for (int index = 0; index < text.length(); index++) {
            char current = text.charAt(index);
            boolean allowed = Character.isLetterOrDigit(current)
                    || current == '_'
                    || current == '$'
                    || current == '.'
                    || current == '/';
            if (!allowed) {
                return false;
            }
        }
        return true;
    }

    private static String dotted(String name) {
        return name.replace('/', '.');
    }

    /**
     * 构造器别名条目：键是只有描述符的形态 {@code (Ljava/util/Map;)L…;}，值是同一个串。
     *
     * <p>MixinGradle 给「按描述符选构造器」写成这样（键里没有 {@code <init>}）。它携带的事实是
     * 「这个构造器存在、不改名」，因此按 {@code <init>+描述符} 收进成员表：选择器 {@code <init>(…)…}
     * 查得到自己，而不是被当成一句读不懂的原文。
     *
     * <p>键是描述符、值却不是同一个串时返回空——那种形态我们在真语料里没见过，不猜。
     */
    private static Optional<String> constructorAlias(String key, String value) {
        if (!key.startsWith("(") || !key.equals(value) || !looksLikeMethodDescriptor(key)) {
            return Optional.empty();
        }
        return Optional.of("<init>" + key);
    }

    /**
     * 按 refmap 的类映射改一个目标类名。
     *
     * <p>没有命中就<b>原样返回</b>：没命中映射是「这张表没管这个类」，不是「这个类不存在」，
     * 由预检按缺口报，不许在这里猜一个名字。
     *
     * @param mixinClass  混合类的点分名（refmap 的键就是它）
     * @param targetClass 目标类名（点分）
     */
    public String renameClass(String mixinClass, String targetClass) {
        // 已经是运行命名空间（intermediary）的形态不再改写：制品这样写就是对的，翻译一次反而会把它挪走。
        // 实测 45 件里有 10 件（krypton 18/18、trinkets 15/15、continuity-forge 13/13、appleskin 7/8 …）
        // 的 targets 本来就是 class_ 名——refmap 只补制品没写的那一半，不改写它已经写对的形态。
        if (MemberNamespace.classify(targetClass, List.of()) == MemberNamespace.INTERMEDIARY) {
            return targetClass;
        }
        String mapped = classRenames.getOrDefault(dotted(mixinClass), Map.of()).get(dotted(targetClass));
        return mapped == null ? targetClass : mapped;
    }

    /**
     * 改名一个成员键：先逐字命中，再按「裸名键 + 描述符相容」唯一命中。
     *
     * <p>为什么需要第二步：refmap 的字段键常常只写名字（{@code "x": "f_40220_:I"}、{@code "wrapped": …}），
     * 而调用方给的是 {@code name+descriptor}（{@code "x:I"}）。逐字匹配在这种情况下永远不中——balm 的
     * {@code setX/setY}、modernfix 的 {@code waterHeight} 等 127 条 @Shadow 因此停在源码名上，
     * 合入阶段再看宿主就是「成员不存在」（{@code MERGE_SHADOW_MEMBER_ABSENT}），把我们的换名缺口算到模组头上。
     *
     * <p>兜底的边界与 {@link #resolve} 一致，且更严：只认「键就是裸名字」的条目（键自己带描述符时描述符不同
     * 就是另一个成员，逐字匹配已经做过），并且当值与请求都带描述符时两者必须相等；同名多条一律不猜。
     *
     * @param mixinClassInternalName 混合类的内部名（refmap 的键就是它）
     * @param member                 {@code name+descriptor}（字段 {@code name:descriptor}），与 refmap 的键同形
     */
    public java.util.Optional<String> renameMemberExact(String mixinClassInternalName, String member) {
        Map<String, Entry> entries = byMixinClass.getOrDefault(mixinClassInternalName, Map.of());
        Entry entry = entries.get(member);
        if (entry != null) {
            return java.util.Optional.of(entry.member());
        }
        String name = methodName(member);
        String descriptor = descriptorOf(member);
        Entry unique = null;
        for (Map.Entry<String, Entry> item : entries.entrySet()) {
            if (!item.getKey().equals(name)) {
                continue;
            }
            if (!descriptorCompatible(descriptor, descriptorOf(item.getValue().member()))) {
                return java.util.Optional.empty();
            }
            if (unique != null) {
                return java.util.Optional.empty();
            }
            unique = item.getValue();
        }
        return unique == null ? java.util.Optional.empty() : java.util.Optional.of(unique.member());
    }

    /**
     * 批量按精确成员键改名，命中就换成运行命名空间的名字，没命中保留原文。
     *
     * <p>输出仍按字典序去重（UMIR 的 {@code shadowMembers} 是排序集合）：两条原始键可能落到同一个
     * 映射后成员，重复项会让合入阶段算两遍。
     */
    public List<String> renameMembersExact(String mixinClassInternalName, List<String> members) {
        java.util.TreeSet<String> renamed = new java.util.TreeSet<>();
        for (String member : members) {
            renamed.add(renameMemberExact(mixinClassInternalName, member).orElse(member));
        }
        return List.copyOf(renamed);
    }

    /** 有没有任何类级映射条目：报表要能区分「refmap 只有成员映射」与「带了类映射」。 */
    public boolean hasClassRenames() {
        return !classRenames.isEmpty();
    }

    /**
     * 这张表本身是否<b>整张</b>落在 SRG（按原文统计，不受投影影响）。Forge 制品的 refmap 就是这种。
     *
     * <p>它描述的是<b>输入形态</b>，不是结论：结论看 {@link #unprojectedSrg()}——
     * 整表 SRG 但每条都投影成功时，一件正常制品不该背任何债。两个判据都要有读者：
     * 报表用它区分「整表 SRG」与「混合命名空间」，转换层用后者决定记不记缺口。
     */
    public boolean mapsToSrgOnly() {
        int srg = namespaceCounts.getOrDefault(MemberNamespace.SRG, 0);
        return srg > 0 && srg == namespaceCounts.values().stream().mapToInt(Integer::intValue).sum();
    }

    /**
     * 落在 SRG 且<b>投影不出来</b>的成员条目原文（排序、去重）；投影成功的不在里面。
     *
     * <p>这是转换层记账的唯一依据：一条都投影不出来与「表里有三条查不到」是两种不同的债，
     * 报表要能分开数。它们是「我们没做到」，不是「成员不存在」。
     */
    public List<String> unprojectedSrg() {
        return List.copyOf(unprojectedSrg);
    }

    /**
     * 一条成员条目的 SRG 投影：{@link SrgMapping} 是 SRG→官方名的唯一实现，这里只负责调用与记账。
     *
     * <p>三种结局都要能区分：本来就<b>不是</b> SRG（原样返回）、投影<b>成功</b>（换成官方名）、
     * 投影<b>失败</b>（保留 SRG 原文并逐条登记）。把失败悄悄当成成功会让选择器落到一个不存在的官方名上，
     * 而把成功当成失败会让一件正常的 Forge 制品背着一条永不清零的债。
     */
    private Entry projectSrg(Entry entry) {
        if (MemberNamespace.classify(entry.member(), List.of()) != MemberNamespace.SRG) {
            return entry;
        }
        if (entry.targetClass() == null) {
            // 值里没写声明类（@Accessor/@Invoker 表就是这种形态，82 条真语料）：SRG→官方名按「声明类 + 成员」查，
            // 没有声明类就查不了。这不是投影失败，是**这一步缺输入**——owner 在转换器手里（@Mixin 的目标类），
            // 那里已有 `mixinSelector.srg` 那条带 owner 的投影。在这里记一笔债等于给正常制品记一条永不清零的账。
            return entry;
        }
        java.util.Optional<String> official =
                srgMapping.flatMap(mapping -> mapping.projectMember(entry.targetClass(), entry.member()));
        if (official.isPresent()) {
            return new Entry(entry.targetClass(), official.get());
        }
        unprojectedSrg.add((entry.targetClass() == null ? "<未写声明类>" : entry.targetClass()) + " " + entry.member());
        return entry;
    }

    /** 是否有任何映射条目：制品声明了 refmap 却是空表时，下游要知道它没提供任何信息。 */
    public boolean isEmpty() {
        return byMixinClass.isEmpty() && classRenames.isEmpty();
    }

    /**
     * 值形态读不懂的条目原文（排序、去重）。
     *
     * <p>调用方据此记一条能力缺口：这些条目不参与解析，等于那张表在这几行上是空的。
     * 数量本身也是证据——一条读不懂说明我们少支持一种写法，一百条说明这个制品的表我们基本没读懂。
     */
    public List<String> unreadableValues() {
        return List.copyOf(unreadableValues);
    }

    /**
     * 一次成员解析结果。
     *
     * @param member      intermediary 成员（{@code name(descriptor)} 或 {@code name:descriptor}）
     * @param ownerClass  映射表声明的真实声明类（可能不是 {@code @Mixin} 写的那一层）；没给就是 {@code null}
     */
    public record Resolved(String member, String ownerClass, boolean wildcard, String prefix) {

        /**
         * {@code prefix} 是通配前缀（键去掉 {@code *}）；非通配时是空串。
         *
         * <p>用空串而不是 {@code null} 表示「没有前缀」：{@code null} 在这个类型里只留给
         * 「没写」这一种含义（{@link #resolve} 返回 {@code null} 表示查不到），
         * 两种含义混成一个值会让下游分不清「没有」和「不知道」。
         */
        public Resolved {
            prefix = prefix == null ? "" : prefix;
        }

        /** 精确命中的便捷构造：没有通配。 */
        public Resolved(String member, String ownerClass) {
            this(member, ownerClass, false, "");
        }
    }

    /**
     * 在某个混合类的表里查一个选择器。
     *
     * <p>先按原样匹配（refmap 的键就是源码里写的形态）；原样没有时按「方法名 + 描述符同名」兜底：
     * 一份 refmap 里同名方法重载到不同目标的概率远低于「我们引用时省略了参数名」。兜底只在<b>唯一</b>时成立，
     * 多条候选一律视为查不到——猜错了会把注入挪到另一个方法。
     */
    public Resolved resolve(String mixinClassInternalName, String selector) {
        // 没有这张表时取空表：查不到就是查不到，结论从下面的候选判定里自然得出，不做空分支早退。
        Map<String, Entry> entries = byMixinClass.getOrDefault(mixinClassInternalName, Map.of());
        Entry exact = entries.get(selector);
        if (exact != null) {
            // 键以 * 结尾是 Mixin 的前缀通配（"setupAnim*" 命中所有同前缀方法），
            // 这个事实必须在返回里活下来：下游要据此记「多值入口缺口」，而不是当成成员不存在。
            return new Resolved(
                    exact.member(),
                    exact.targetClass(),
                    selector.endsWith("*"),
                    selector.endsWith("*") ? selector.substring(0, selector.length() - 1) : "");
        }
        for (Map.Entry<String, Entry> item : entries.entrySet()) {
            String key = item.getKey();
            if (key.endsWith("*") && selector.startsWith(key.substring(0, key.length() - 1))) {
                return new Resolved(
                        item.getValue().member(),
                        item.getValue().targetClass(),
                        true,
                        key.substring(0, key.length() - 1));
            }
        }
        String wanted = methodName(selector);
        String descriptor = descriptorOf(selector);
        List<Entry> candidates = new ArrayList<>();
        for (Map.Entry<String, Entry> item : entries.entrySet()) {
            if (methodName(item.getKey()).equals(wanted)) {
                candidates.add(item.getValue());
            }
        }
        if (candidates.size() > 1 && !descriptor.isEmpty()) {
            // 同名多条时，选择器自己带的描述符是我们唯一的区分依据；相容的恰好一条才用它，
            // 一条都不相容或多于一条都返回空——猜错了会把注入挪到另一个重载上。
            List<Entry> compatible = new ArrayList<>();
            for (Entry candidate : candidates) {
                if (descriptorCompatible(descriptor, descriptorOf(candidate.member()))) {
                    compatible.add(candidate);
                }
            }
            candidates = compatible;
        }
        if (candidates.size() == 1) {
            return new Resolved(candidates.get(0).member(), candidates.get(0).targetClass());
        }
        return null;
    }

    /**
     * refmap 的值拆成「真实声明类 + 成员」。
     *
     * <p>两种形态都是真实的，必须都认：
     *
     * <ul>
     *   <li><b>方法条目</b> {@code L<class_3215>;method_12121(IILnet/minecraft/class_2806;Z)L…;}
     *       —— 值自带声明类，于是同时给出 owner；</li>
     *   <li><b>字段条目</b> {@code field_34556:Lnet/minecraft/class_7522;} —— 值<b>不带</b> {@code L…;}
     *       前缀，owner 由 {@code @Accessor}/{@code @Shadow} 所在混合类的目标类给出。</li>
     * </ul>
     *
     * <p><b>曾经只认方法形态</b>，字段条目因此被判「值不是 L…;」而<b>静默丢弃</b>：c2me 的
     * {@code @Accessor} 选择器（{@code biomeContainer} 这类字段名）全部查不到映射，预检把它们报成
     * 「目标成员解析不到」——看起来像模组写错，其实是我们把映射表读丢了一半。字段条目现在照样进表，
     * owner 留 {@code null} 表示「这张表没写它属于谁」。
     *
     * <p>形态还是不认识时返回 {@code null}，由调用方记一条「表里有条目我们读不懂」，
     * 不许静默丢——那条正是「查不到 ≠ 不存在」这条判据要守住的地方。
     */
    private static Entry split(String mapped) {
        if (mapped.startsWith("L")) {
            int semicolon = mapped.indexOf(';');
            if (semicolon > 0 && semicolon + 1 < mapped.length()) {
                String owner = mapped.substring(1, semicolon).replace('/', '.');
                return new Entry(owner, mapped.substring(semicolon + 1));
            }
            return null;
        }
        int colon = mapped.indexOf(':');
        if (colon > 0 && colon + 1 < mapped.length() && isDescriptor(mapped.substring(colon + 1))) {
            return new Entry(null, mapped);
        }
        // 无声明类的成员形态：`method_31727(Lnet/minecraft/class_5562;)V`。
        // Forge/NeoForge 的 @Accessor/@Invoker 表（MixinGradle 生成）就是这么写的：真语料 18 件、82 条
        // （lithium 的 `setWrapped`/`set`、create 的 13 条、journeymap 的 11 条…）。此前它落进「读不懂」，
        // 于是 @Invoker 的选择器停在源码名上，预检报成员不存在——看起来像模组写错，其实是我们把表读丢了一半。
        // owner 留 null：这张表没说它属于谁，拿 @Mixin 的目标类当 owner 的投影在转换器里做。
        int paren = mapped.indexOf('(');
        if (paren > 0
                && looksLikeMemberName(mapped.substring(0, paren))
                && looksLikeMethodDescriptor(mapped.substring(paren))) {
            return new Entry(null, mapped);
        }
        return null;
    }

    /** 成员名前半段：标识符，或构造器名字面量 {@code <init>}/{@code <clinit>}。 */
    private static boolean looksLikeMemberName(String name) {
        if (name.equals("<init>") || name.equals("<clinit>")) {
            return true;
        }
        if (name.isEmpty() || !Character.isJavaIdentifierStart(name.charAt(0))) {
            return false;
        }
        return name.chars().allMatch(Character::isJavaIdentifierPart);
    }

    /** 方法描述符形态：{@code (...)} 加一个返回类型（基本类型首字符、{@code L…;}、{@code […}、{@code V}）。 */
    private static boolean looksLikeMethodDescriptor(String descriptor) {
        int close = descriptor.indexOf(')');
        if (!descriptor.startsWith("(") || close < 0 || close + 1 >= descriptor.length()) {
            return false;
        }
        String returned = descriptor.substring(close + 1);
        return returned.length() == 1 && "VZBCSIJFD".indexOf(returned.charAt(0)) >= 0
                || returned.startsWith("L") && returned.endsWith(";")
                || returned.startsWith("[");
    }

    /** 字段描述符形态：{@code L…;}、{@code […}，或单字符基本类型（{@code I}/{@code J}/{@code Z} 等）。 */
    private static boolean isDescriptor(String descriptor) {
        if (descriptor.isEmpty()) {
            return false;
        }
        char first = descriptor.charAt(0);
        return first == 'L' ? descriptor.endsWith(";") : first == '[' || "ZBCSIJFD".indexOf(first) >= 0;
    }

    /**
     * 取选择器里的方法名：{@code add(Ljava/lang/Object;)V} → {@code add}，{@code add:()V} → {@code add}。
     *
     * <p>refmap 的键有三种真实写法，键与调用方给的选择器未必同形，所以两边都先归一到方法名再比：
     * 裸名（{@code initWidgets}）、名字带描述符（{@code initWidgets()V}）、冒号分隔（{@code initWidgets:()V}）。
     * 冒号只在右边<b>确实是描述符</b>时才切——否则 {@code foo:bar} 这种名字会被我们腰斩，
     * 变成「查不到」而模组是对的。
     */
    private static String methodName(String selector) {
        String text = selector;
        if (text.startsWith("L")) {
            int semicolon = text.indexOf(';');
            if (semicolon > 0 && semicolon + 1 < text.length()) {
                text = text.substring(semicolon + 1);
            }
        }
        int cut = text.length();
        int paren = text.indexOf('(');
        if (paren >= 0) {
            cut = paren;
        }
        int colon = text.indexOf(':');
        if (colon > 0 && colon < cut) {
            String after = text.substring(colon + 1);
            // 方法描述符以 '(' 开头（`initWidgets:()V`），字段描述符走 isDescriptor（`level:I`）。
            if (after.startsWith("(") || isDescriptor(after)) {
                cut = colon;
            }
        }
        return text.substring(0, cut);
    }

    /**
     * 成员键里的描述符部分；没有就是空串。
     *
     * <p>三种写法都是真语料里有的：{@code name(desc)ret}、{@code name:desc}、{@code Lowner;name(desc)ret}。
     * 空串表示「这份数据没带描述符」，与「描述符不匹配」是两件事——前者不能拿来当否决依据。
     */
    private static String descriptorOf(String member) {
        String text = member;
        if (text.startsWith("L")) {
            int semicolon = text.indexOf(';');
            if (semicolon > 0 && semicolon + 1 < text.length()) {
                text = text.substring(semicolon + 1);
            }
        }
        int paren = text.indexOf('(');
        if (paren >= 0) {
            return text.substring(paren);
        }
        int colon = text.indexOf(':');
        return colon >= 0 ? text.substring(colon + 1) : "";
    }

    /** 描述符相容：任一侧没写描述符就无法否决，两侧都写了就必须相等。 */
    private static boolean descriptorCompatible(String left, String right) {
        return left.isEmpty() || right.isEmpty() || left.equals(right);
    }

    private static List<Map.Entry<String, JsonNode>> sorted(JsonNode node) {
        List<Map.Entry<String, JsonNode>> items = new ArrayList<>();
        node.fields().forEachRemaining(items::add);
        items.sort(Comparator.comparing(Map.Entry::getKey));
        return items;
    }
}
