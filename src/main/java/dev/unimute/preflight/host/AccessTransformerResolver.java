package dev.unimute.preflight.host;

import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Access Transformer 的**判据侧**：把 cfg 里写的名字翻到宿主命名空间，并回答「这个目标到底在不在」。
 *
 * <h2>为什么要单独一层，而不是塞进解析器</h2>
 *
 * <p>cfg 的写法是混合命名空间：真机 Forge 制品的 49 行里，<b>类名与描述符是 mojmap、成员名是 SRG</b>
 * （{@code public net.minecraft.world.item.crafting.RecipeManager m_44054_(L…/RecipeType;)Ljava/util/Map;}），
 * 而字节里全是 intermediary。两种名字要分别走两条链：
 *
 * <ul>
 *   <li>类名与描述符：{@code mojmap → intermediary}（描述符里的每个类型逐个投影）；</li>
 *   <li>成员名 SRG：{@code srg → intermediary}（SRG 名全工程唯一，按名字查成立）；</li>
 *   <li>成员名 mojmap（有的模组这么写）：{@code mojmap → intermediary}，同名重载返回候选集合，
 *       由应用侧用描述符消歧。</li>
 * </ul>
 *
 * <p><b>不按 {@link HostNameMappings#namespace()} 区分表</b>：{@code pair(from,to)} 产出的表把 namespace
 * 记成目标列（两张表都叫 {@code intermediary}）。区分靠<b>名字本身在表里查得到查不到</b>——
 * 那也正是判据本身，比给表贴标签更不容易错。
 *
 * <h2>三种结局，不许折成两种</h2>
 *
 * <p>{@link ClassTarget} / {@link MemberTarget} 都带 {@code present} 与 {@code reason}：翻过去了但宿主里没有
 * 这个类，与「表里根本没有这一行」是两件事——前者是我们发出去的实现面缺类，后者是投影表缺行，
 * 两者都要带码进缺口，但读的人要知道断在哪一跳。
 */
public final class AccessTransformerResolver {

    private static final Pattern SRG_NAME = Pattern.compile("[mf]_\\d+_");

    private static final Pattern INTERMEDIARY_NAME = Pattern.compile("(method|field)_\\d+");

    /** 一次类名解析的结局。{@code present=false} 时 {@code reason} 说明断在哪一跳。 */
    public record ClassTarget(String intermediary, boolean present, String reason) {

        public ClassTarget {
            java.util.Objects.requireNonNull(intermediary, "intermediary");
            java.util.Objects.requireNonNull(reason, "reason");
        }
    }

    /**
     * 一次成员名解析的结局。
     *
     * @param names intermediary 命名空间下的候选名（同名重载可能多个；描述符在场时由应用侧消歧）
     * @param present false 表示这一行在我们的表里没有对照（缺口），{@code reason} 写明查了哪张表
     */
    public record MemberTarget(Set<String> names, boolean present, String reason) {

        public MemberTarget {
            names = Set.copyOf(names);
            java.util.Objects.requireNonNull(reason, "reason");
        }
    }

    private final List<HostNameMappings> tables;

    private final Set<String> knownClasses;

    /**
     * @param tables 按查找顺序：先 {@code mojmap → intermediary}，再 {@code srg → intermediary}
     * @param knownClasses 宿主类表（intermediary 内部名）；空集合表示「本次没有类表」，只按投影表判存在性
     */
    public AccessTransformerResolver(List<HostNameMappings> tables, Set<String> knownClasses) {
        this.tables = List.copyOf(tables);
        this.knownClasses = Set.copyOf(knownClasses);
    }

    /**
     * 从启动行给的那张映射表装配解析器。
     *
     * @param mappingsTiny 启动行 {@code --mappings} 给的表；{@code null} 表示本次没给（调用方据此记来源缺口）
     * @param knownClasses 宿主类表（intermediary 内部名）
     * @throws IOException 表读不出来：那是我们自己的数据问题，不许降级成「没有表」
     */
    public static AccessTransformerResolver of(Path mappingsTiny, Set<String> knownClasses) throws IOException {
        if (mappingsTiny == null) {
            return new AccessTransformerResolver(List.of(), knownClasses);
        }
        ModProjectionTables.Assembled assembled = ModProjectionTables.assemble(mappingsTiny);
        return new AccessTransformerResolver(assembled.projectionTables(), knownClasses);
    }

    /** 本次有没有可用的投影表：0 张时解析必然整批落缺口，调用方要把这句话打出来。 */
    public boolean hasTables() {
        return !tables.isEmpty();
    }

    /**
     * 类名 → intermediary。
     *
     * <p>查找顺序写死：<b>先宿主类表，再投影表</b>。反过来的话，一个本来就叫 intermediary 的名字会被投影表
     * 当成「源命名空间里没有这一行」判成缺口——而那正是宿主里真实存在的类。
     */
    public ClassTarget resolveClass(String written) {
        String internal = written.replace('.', '/');
        if (knownClasses.contains(internal)) {
            return new ClassTarget(internal, true, "identity：宿主类表里已有这个名字");
        }
        for (HostNameMappings table : tables) {
            HostNameMappings.ClassResolution resolution = table.resolveClass(internal);
            if (resolution instanceof HostNameMappings.ClassResolution.Mapped mapped) {
                if (knownClasses.isEmpty() || knownClasses.contains(mapped.target())) {
                    return new ClassTarget(mapped.target(), true,
                            "mapped：投影表（" + table.classCount() + " 类）里有这一条");
                }
                return new ClassTarget(mapped.target(), false, "映射到 " + mapped.target()
                        + "，但宿主类表里没有它（投影表 " + table.classCount() + " 类）");
            }
            if (resolution instanceof HostNameMappings.ClassResolution.Identity) {
                return new ClassTarget(internal, true, "identity：投影表登记为同名");
            }
        }
        return new ClassTarget(internal, false, (knownClasses.isEmpty()
                ? "投影表里没有这个类名"
                : "宿主类表与投影表里都没有这个类名") + "（表数=" + tables.size() + "）");
    }

    /**
     * 成员名 → intermediary 候选。
     *
     * @param officialOwner cfg 里的类名（内部名形态；SRG 表的源列就是这套拼写）
     * @param writtenName cfg 里的成员名
     * @param kind 方法 / 字段：同名 {@code foo()V} 与 {@code foo:I} 不得混成一条
     */
    public MemberTarget resolveMember(String officialOwner, String writtenName, MemberKind kind) {
        if ("<init>".equals(writtenName) || "<clinit>".equals(writtenName)) {
            // 构造器在字节码里就叫 <init>，映射表不重命名它（真机 Forge 的 AT 里有这个形态）。
            return new MemberTarget(Set.of(writtenName), true, "identity：构造器/静态初始化器不重命名");
        }
        if (INTERMEDIARY_NAME.matcher(writtenName).matches()) {
            return new MemberTarget(Set.of(writtenName), true, "identity：已经是 intermediary 名");
        }
        boolean srg = SRG_NAME.matcher(writtenName).matches();
        for (HostNameMappings table : tables) {
            java.util.Optional<String> byOwner = table.mappedMemberByName(officialOwner, writtenName, kind.table());
            if (byOwner.isPresent()) {
                return new MemberTarget(Set.of(byOwner.get()), true,
                        (srg ? "mapped：srg 表" : "mapped：mojmap 表") + "按 owner 命中");
            }
            List<String> byOwnerAll = table.mappedMembersByName(officialOwner, writtenName, kind.table());
            if (!byOwnerAll.isEmpty()) {
                return new MemberTarget(new LinkedHashSet<>(byOwnerAll), true,
                        "mapped：同名候选 " + byOwnerAll.size() + " 个（描述符消歧交给应用侧）");
            }
            if (!srg) {
                // mojmap 名（getItem 这类）在不同类里大量重名，全局查会命中别的类；只有 SRG 名全工程唯一，
                // 「继承成员挂在声明者名下」这条兜底才成立。
                continue;
            }
            List<String> anywhere = table.mappedMembersGlobally(writtenName, kind.table());
            if (anywhere.size() == 1) {
                // 继承来的成员挂在声明者名下：所有者是子类时按 owner 查不到，而 SRG 名全工程唯一。
                return new MemberTarget(Set.of(anywhere.get(0)), true, "mapped：按全局唯一名命中");
            }
            if (anywhere.size() > 1) {
                return new MemberTarget(new LinkedHashSet<>(anywhere), true,
                        "mapped：按全局名有 " + anywhere.size() + " 个候选（描述符消歧交给应用侧）");
            }
        }
        for (HostNameMappings table : tables) {
            // 只认「源列是本类」的那张表（mojmap 表）；srg 表的源列是 net/minecraft/src/C_66_ 这类名字，
            // 拿它对 mojmap owner 数行数永远是 0，会把所有未解析成员误判成 identity。
            if (table.covers(officialOwner) && table.memberRowCount(officialOwner) == 0) {
                // 上游从未混淆这个类（com/mojang/blaze3d/** 这类）：成员名两边一样，identity 不是缺席。
                return new MemberTarget(Set.of(writtenName), true,
                        "identity：投影表里 " + officialOwner + " 没有任何成员行（未混淆类）");
            }
        }
        return new MemberTarget(Set.of(), false, "成员名 " + writtenName + " 在 "
                + (srg ? "srg → intermediary" : "mojmap → intermediary") + " 表里没有对照（owner="
                + officialOwner + "）");
    }

    /**
     * 描述符里的类型逐个投影：{@code (Lnet/minecraft/world/item/ItemStack;)V} →
     * {@code (Lnet/minecraft/class_1799;)V}。
     *
     * <p>查不到的类保留原名（java/lang/String、模组自己的类型本来就不在投影表里）。这条不是静默降级：
     * 描述符里出现宿主没有的类型时，匹配失败会在应用侧以具名缺口出现。
     */
    public String projectDescriptor(String descriptor) {
        if (descriptor.isEmpty()) {
            return descriptor;
        }
        StringBuilder projected = new StringBuilder(descriptor.length());
        int index = 0;
        while (index < descriptor.length()) {
            char head = descriptor.charAt(index);
            if (head != 'L') {
                projected.append(head);
                index++;
                continue;
            }
            int semi = descriptor.indexOf(';', index + 1);
            if (semi < 0) {
                throw new IllegalArgumentException("描述符里的对象类型没有收尾分号：" + descriptor);
            }
            String internal = descriptor.substring(index + 1, semi);
            projected.append('L').append(resolveClass(internal).intermediary()).append(';');
            index = semi + 1;
        }
        return projected.toString();
    }

    /** 成员种类：与应用侧的规则种类解耦，避免两个包互相 import 枚举。 */
    public enum MemberKind {
        METHOD,
        FIELD;

        HostNameMappings.MemberKind table() {
            return this == METHOD ? HostNameMappings.MemberKind.METHOD : HostNameMappings.MemberKind.FIELD;
        }
    }

}
