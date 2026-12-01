package dev.unimute.host;

import dev.unimute.convert.RefMap;
import dev.unimute.inject.TargetNameTranslation;
import dev.unimute.preflight.host.HostNameMappings;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 把「制品或我们自己的垫片写的类名」翻到**本次宿主类的命名空间**：注入目标的唯一翻译入口。
 *
 * <p>为什么必须有这一层：宿主索引有两种命名空间——Fabric 族跑 intermediary 索引
 * （{@code 1.20.1-47.4.28-intermediary-*.jar}），Forge 族跑 mojmap 索引（{@code …-mojmap-*.jar}）。
 * 我们自己的 5 个内置钩子把目标类写死成 {@code net.minecraft.class_310} 这类 intermediary 名，
 * 于是 <b>mojmap 路径上一条都装不上</b>：语料实测 {@code TARGET_CLASS_ABSENT} 25 条全是它们
 * （UNIM-70）。钩子是门面的一部分，装不上不是「少个功能」，是「Forge 路径上没有门面」。
 *
 * <p>判据只有一条：<b>名字落不进本次宿主类表，就说明它不在这个命名空间里</b>，此时去两张表里翻——
 * 先按源→目标（模组写的 mojmap/SRG 名 → intermediary），再按目标→源（intermediary → mojmap）。
 * 两个方向都翻不出来才拒绝，且结局要区分「它在别的命名空间」（{@link Outcome.NotIndexed}，我方视野问题）
 * 与「它不是我们的类」（{@link Outcome.ModOwnClass}）。
 *
 * <p><b>只翻类名，不翻包前缀的可见性</b>：这一层不参与 {@code HostClassLoader#loadClass} 的三个解析域，
 * 也不改变任何包对模组可见或不可见——类与注册表的可见性不随身份收窄。
 */
final class HostNamespaceTranslation implements TargetNameTranslation {

    /** 本次宿主类表里的内部名（{@code HostClassLoader#readClasses} 的键）。 */
    private final Map<String, byte[]> hostClasses;

    /** 投影表（{@code mojmap↔intermediary} 这一族）；没有表时为空清单，此时只能按纯名字回答。 */
    private final List<HostNameMappings> tables;

    /**
     * 制品自己的 refmap（混合类内部名 → 表）。成员名的第一顺位对照。
     *
     * <p>为什么成员这一维必须用制品自己的表：refmap 是制品构建期为<b>自己的注解字符串</b>写下的对照，
     * 它把 {@code babyHeadScale} 这类 mojmap 名指到 {@code field_20918}。没有它时我们拿 mojmap 名去
     * intermediary 索引里找，真实存在的成员会被报成不存在——那是把我们的视野缺口算到模组头上。
     */
    private final Map<String, RefMap> refMaps;

    /** SRG 成员名形态（{@code m_12345_} / {@code f_118468_}）：与 {@code inject/SrgMemberProjection} 同一判据。 */
    private static final Pattern SRG_MEMBER = Pattern.compile("^[mfp]_\\d+_");

    /** 成员翻译的请求数与翻出数：接线是否真的在生产路径上生效，只能靠这两个数证明。 */
    private static final java.util.concurrent.atomic.AtomicLong MEMBER_REQUESTED =
            new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong MEMBER_TRANSLATED =
            new java.util.concurrent.atomic.AtomicLong();
    /** refmap 命中数：与 translated 分开计，否则「表里没翻出」与「refmap 根本没读到」分不清。 */
    private static final java.util.concurrent.atomic.AtomicLong MEMBER_FROM_REFMAP =
            new java.util.concurrent.atomic.AtomicLong();

    private HostNamespaceTranslation(
            Map<String, byte[]> hostClasses, List<HostNameMappings> tables, Map<String, RefMap> refMaps) {
        this.hostClasses = Map.copyOf(hostClasses);
        this.tables = List.copyOf(tables);
        this.refMaps = Map.copyOf(refMaps);
    }

    /** 本次运行成员翻译的自证行：请求 N 次、翻出 M 条。0 也照打，否则「没接上」与「接了但没命中」分不清。 */
    static String memberProjectionLine() {
        return "injection member-projection requested=" + MEMBER_REQUESTED.get() + " translated=" + MEMBER_TRANSLATED.get()
                + " via-refmap=" + MEMBER_FROM_REFMAP.get()
                + " tables=" + ModByteProjection.srgBridge().map(bridge -> bridge.tables().size()).orElse(0)
                + (MEMBER_REQUESTED.get() == 0 ? "（本次一条成员选择器都没走到翻译：接线没生效）" : "");
    }

    /**
     * 按本次宿主类表与已加载的投影表造一份翻译。
     *
     * @param hostClasses 宿主类字节表：内部名 → 字节（判定「这个名字在这个命名空间里存不存在」只认它）
     */
    static TargetNameTranslation forHost(Map<String, byte[]> hostClasses) {
        return forHost(hostClasses, Map.of());
    }

    /**
     * 同一份翻译，再叠上制品自己的 refmap（成员名这一维）。
     *
     * @param hostClasses 宿主类字节表：内部名 → 字节
     * @param refMaps     混合类 → 该制品声明的 refmap；没有就传空表，此时成员按表与原文核对
     */
    static TargetNameTranslation forHost(Map<String, byte[]> hostClasses, Map<String, RefMap> refMaps) {
        Objects.requireNonNull(hostClasses, "hostNamespaceTranslation.hostClasses");
        Objects.requireNonNull(refMaps, "hostNamespaceTranslation.refMaps");
        MEMBER_REQUESTED.set(0);
        MEMBER_TRANSLATED.set(0);
        MEMBER_FROM_REFMAP.set(0);
        List<HostNameMappings> tables = ModByteProjection.srgBridge()
                .map(ModByteProjection.SrgBridge::tables)
                .orElse(List.of());
        // 类级翻译与成员级投影是两段，必须叠在同一个实例上：预检按类名问、注入按成员名问，
        // 两条路看到的「宿主叫什么」必须是同一份答案（各建一份就是「预检说在、注入说不在」）。
        return dev.unimute.inject.SrgMemberProjection.over(
                new HostNamespaceTranslation(hostClasses, tables, refMaps), tables);
    }

    /**
     * 成员名这一维：制品写的名字 → 本次宿主成员表里的名字。
     *
     * <p>三顺位，每一顺位都能说出「凭什么是它」：
     * <ol>
     *   <li><b>制品自己的 refmap</b>：它按混合类为每条注解字符串写了对照（{@code babyHeadScale → field_20918}），
     *       是唯一能证明「这个名字指的是哪一格」的数据；</li>
     *   <li><b>SRG 名</b>（{@code m_1_}）：SRG 名全工程唯一，按名字在 SRG 表里查一次就够，不经过第二跳；</li>
     *   <li><b>投影表</b>：名字在 mojmap 命名空间、宿主在另一侧时按「类 + 名字 + 描述符」翻过去。</li>
     * </ol>
     *
     * <p>三顺位都没命中时返回空——那是「这一处我不翻」，调用方按原文核对，<b>不是</b>「成员不存在」。
     * 返回空与返回原名在调用方看来等价，所以这里不编一个默认值出来。
     */
    @Override
    public Optional<String> translateMemberName(
            String mixinClassInternal, String translatedClassInternal, String name, String descriptor) {
        Objects.requireNonNull(mixinClassInternal, "translateMemberName.mixinClassInternal");
        Objects.requireNonNull(translatedClassInternal, "translateMemberName.translatedClassInternal");
        Objects.requireNonNull(name, "translateMemberName.name");
        String shape = descriptor == null ? "" : descriptor;
        MEMBER_REQUESTED.incrementAndGet();
        Optional<String> fromRefMap = refMapName(mixinClassInternal, name, shape);
        fromRefMap.ifPresent(ignored -> MEMBER_FROM_REFMAP.incrementAndGet());
        String candidate = fromRefMap.orElse(name);
        Optional<String> projected = srgName(candidate, shape).or(() -> tableName(translatedClassInternal, candidate, shape));
        if (projected.isPresent()) {
            MEMBER_TRANSLATED.incrementAndGet();
            return projected;
        }
        return fromRefMap.filter(translated -> !translated.equals(name));
    }

    /** refmap 的键是**混合类**；制品里两种写法（点分 / 内部名）都试，因为 JSON 的键没有统一形态。 */
    private Optional<String> refMapName(String mixinClassInternal, String name, String descriptor) {
        // 「这个混合类没有 refmap」与「refmap 里没有这一条」都是正常缺席，用 Optional 链表达：
        // null 守卫一旦返回空，读代码的人分不清它是「缺席」还是「漏了」。
        return Optional.ofNullable(refMaps.get(mixinClassInternal))
                .or(() -> Optional.ofNullable(refMaps.get(mixinClassInternal.replace('/', '.'))))
                .flatMap(map -> List.of(mixinClassInternal, mixinClassInternal.replace('/', '.')).stream()
                        .flatMap(mixinKey -> List.of(name + descriptor, name + ":" + descriptor, name).stream()
                                .map(key -> map.renameMemberExact(mixinKey, key)))
                        .flatMap(Optional::stream)
                        .findFirst());
    }

    /** SRG 名 → 本次宿主命名空间：表里登记的就是这个形态，按名字查一次（SRG 名全工程唯一）。 */
    private static Optional<String> srgName(String name, String descriptor) {
        if (!SRG_MEMBER.matcher(name).find()) {
            return Optional.empty();
        }
        return ModByteProjection.srgBridge().flatMap(bridge -> {
            boolean method = descriptor.startsWith("(");
            String mapped = method ? bridge.methodName(name) : bridge.fieldName(name);
            return mapped.isEmpty() ? Optional.empty() : Optional.of(mapped);
        });
    }

    /**
     * 按投影表翻成员名：「宿主类在这张表的目标侧」才用这张表，源侧成员坐标由 {@code unmapDescriptor} 给出。
     *
     * <p>描述符翻不回来时退回按名字查（tsrg 本来就不给字段描述符），名字重载不唯一时 {@code mappedMemberByName}
     * 自己会返回空——名字不替描述符做决定，这条与 {@code HostSrgMappings} 同一条判据。
     */
    private Optional<String> tableName(String translatedClassInternal, String name, String descriptor) {
        HostNameMappings.MemberKind kind = descriptor.startsWith("(")
                ? HostNameMappings.MemberKind.METHOD
                : HostNameMappings.MemberKind.FIELD;
        for (HostNameMappings table : tables) {
            Optional<String> mapped = table.sourceClassName(translatedClassInternal)
                    .flatMap(owner -> descriptor.isEmpty()
                            ? table.mappedMemberByName(owner, name, kind)
                            : table.mappedMember(owner, name, table.unmapDescriptor(descriptor), kind));
            if (mapped.isPresent()) {
                return mapped;
            }
        }
        return Optional.empty();
    }

    @Override
    public Outcome translate(String requestedInternalName) {
        Objects.requireNonNull(requestedInternalName, "requestedInternalName");
        if (hostClasses.containsKey(requestedInternalName)) {
            return new Outcome.Translated(requestedInternalName);
        }
        // 源→目标：模组按 mojmap / SRG 写的名字，投影到 intermediary（宿主是那套命名空间时命中）。
        for (HostNameMappings table : tables) {
            if (!table.covers(requestedInternalName)) {
                continue;
            }
            String mapped = table.classNameOrSame(requestedInternalName);
            if (hostClasses.containsKey(mapped)) {
                return new Outcome.Translated(mapped);
            }
        }
        // 目标→源：我们自己写的 intermediary 名，宿主是 mojmap 时命中。同名的恒等行也算命中
        // （`MinecraftServer` 这类从未混淆的类在表里有一行、两侧同名），所以判据用 reverse 表而不是「名字变了」。
        for (HostNameMappings table : tables) {
            Optional<String> reversed = table.sourceClassName(requestedInternalName);
            if (reversed.isPresent() && hostClasses.containsKey(reversed.get())) {
                return new Outcome.Translated(reversed.get());
            }
        }
        if (requestedInternalName.startsWith(ModByteProjection.officialPrefix())) {
            // 是原版类的形态，但两张表都落不进本次宿主类表：我们的视野没覆盖它，不是模组写错。
            return new Outcome.NotIndexed(requestedInternalName,
                    "映射表 tables=" + tables.size() + "、宿主类表 classes=" + hostClasses.size()
                            + "，两个方向都翻不出这个类；宿主索引的命名空间可能与制品不一致");
        }
        return new Outcome.ModOwnClass(requestedInternalName);
    }
}
