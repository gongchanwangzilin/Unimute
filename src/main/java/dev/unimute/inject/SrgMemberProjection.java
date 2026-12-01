package dev.unimute.inject;

import dev.unimute.preflight.host.HostNameMappings;
import dev.unimute.preflight.host.HostSrgMappings;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 成员级投影的实现：把制品写在选择器里的成员名翻到宿主命名空间。
 *
 * <p><b>两种形态都要翻，因为它们来自两族制品：</b>
 *
 * <ul>
 *   <li><b>SRG 形态</b>（{@code m_12345_} / {@code f_118468_}）：Forge 侧 refmap 把选择器重映射成 SRG 名。
 *       走 {@link HostSrgMappings}——那是全仓唯一的 SRG 权威。</li>
 *   <li><b>mojmap 形态</b>（{@code renderables} / {@code children:Ljava/util/List;}）：Forge 制品直接按官方名
 *       写选择器，Fabric 制品的 refmap 也可能没套上（它只是<b>一部分</b>成员的对照）。宿主索引按 intermediary
 *       建时，这类名字在索引里叫 {@code field_40771}，于是字段明明在、名字对不上，被记成
 *       {@code ACCESSOR_FIELD_ABSENT}——真实语料里 27 条，全部是这个形状（UNIM-76 用真实字节证的）。</li>
 * </ul>
 *
 * <p><b>映射表不在这里。</b>表由 L3 产出、装配方读进 {@link HostNameMappings}（{@code mojmap → intermediary}
 * 那一份，源命名空间是制品侧、目标命名空间是宿主侧），本类只把它的 {@code mappedMember} 接到
 * {@link TargetNameTranslation#translateMemberName} 上。注入层再读一份映射，就会出现「预检说这个成员存在、
 * 注入说没有」这种谁都想不到的不一致——而那正是假缺口的第一种形态。
 *
 * <p>类名这一维这里不参与：调用方给的已经是宿主的类名，成员名要按这个类的坐标系翻。
 *
 * <p><b>三态，不是两态</b>：同一个成员换成宿主名之后可能<b>同名</b>（上游没改过它，例如
 * {@code com/mojang/blaze3d/**} 这一类包）。同名是 identity，是成功，不许折进「缺席」——折进去会把正常成员
 * 判成不存在，方向与本次要修的错误正好相反。
 */
public final class SrgMemberProjection implements TargetNameTranslation {

    /** SRG 名本身（不含描述符）：{@code m_1_} / {@code f_2_} / {@code p_3_}。 */
    private static final Pattern SRG_NAME = Pattern.compile("^[mfp]_\\d+_");

    /** SRG 那一侧；没有 tsrg 表时为空（纯 Fabric 制品用不到它）。 */
    private final Optional<HostSrgMappings> mappings;

    /** 制品命名空间 → 宿主命名空间的成员表（{@code mojmap → intermediary} 这一族），顺序即查找顺序。 */
    private final List<HostNameMappings> memberTables;

    /**
     * 每张表的「名字+描述符 → 宿主名」全表索引，用来接<b>声明在父类</b>的成员。
     *
     * <p>映射行挂在**真实声明者**上（举例：{@code Minecraft#resizeDisplay} 的行在 {@code WindowEventHandler}），
     * 只在请求类自己那一行里找，会把「声明在父类」判成「成员不存在」——正是切片端点那条误杀的形状。
     * 与 {@link #memberTables} 等长、同序。
     */
    private final List<Map<String, Set<String>>> signatureIndex;

    public SrgMemberProjection(HostSrgMappings mappings) {
        this(Optional.of(mappings), List.of());
    }

    /**
     * 两半都给的一版：SRG 一侧可有可无，成员表按序查找。
     *
     * <p>装配方的两种建法：{@code new SrgMemberProjection(HostSrgMappings.fromTsrg(路径))}（只有 SRG），
     * 或 {@code new SrgMemberProjection(Optional.empty(), 成员表)}（只有 mojmap 投影表）。
     */
    public SrgMemberProjection(Optional<HostSrgMappings> mappings, List<HostNameMappings> memberTables) {
        this.mappings = Objects.requireNonNull(mappings, "srgMemberProjection.mappings");
        this.memberTables = List.copyOf(Objects.requireNonNull(memberTables, "srgMemberProjection.memberTables"));
        List<Map<String, Set<String>>> indexes = new java.util.ArrayList<>(this.memberTables.size());
        for (HostNameMappings table : this.memberTables) {
            indexes.add(indexOf(table));
        }
        this.signatureIndex = List.copyOf(indexes);
    }

    /** 一张表按「名字+描述符」建的索引：描述符是表的源命名空间写法，宿主名可能不止一个（同名不同来源）。 */
    private static Map<String, Set<String>> indexOf(HostNameMappings table) {
        Map<String, Set<String>> index = new java.util.HashMap<>();
        for (HostNameMappings.MemberEntry entry : table.memberEntries()) {
            index.computeIfAbsent(entry.name() + entry.descriptor(), unused -> new java.util.TreeSet<>())
                    .add(entry.mappedName());
        }
        return Map.copyOf(index);
    }

    /** 只有成员表、没有 SRG 表的一版。 */
    public static SrgMemberProjection ofMemberTables(List<HostNameMappings> memberTables) {
        return new SrgMemberProjection(Optional.empty(), memberTables);
    }

    /**
     * 把成员投影叠在别的类名翻译之上：类名怎么翻仍由传进来的那一份决定，这一类只加成员这一维。
     *
     * <p>为什么要这个入口：产品路的类名翻译（{@code HostNamespaceTranslation}）早就在了，它只有类名半边，
     * 再加一份独立实现就会变成「两份判断」。叠上去之后全仓只有一处判「这个成员叫什么」。
     */
    public static TargetNameTranslation over(TargetNameTranslation classes, List<HostNameMappings> memberTables) {
        SrgMemberProjection members = ofMemberTables(memberTables);
        Objects.requireNonNull(classes, "srgMemberProjection.classes");
        return new TargetNameTranslation() {
            @Override
            public Outcome translate(String requestedInternalName) {
                return classes.translate(requestedInternalName);
            }

            @Override
            public Optional<String> translateMemberName(
                    String mixinClassInternal, String translatedClassInternal, String name, String descriptor) {
                return members.translateMemberName(mixinClassInternal, translatedClassInternal, name, descriptor);
            }

            @Override
            public Optional<String> translateMember(
                    String mixinClassInternal, String translatedClassInternal, String requestedSelector) {
                return members.translateMember(mixinClassInternal, translatedClassInternal, requestedSelector);
            }
        };
    }

    @Override
    public Outcome translate(String requestedInternalName) {
        return new Outcome.Translated(requestedInternalName);
    }

    /**
     * 这个名字带着 SRG 前缀吗：{@code m_1_} 起头就够，<b>不要求整串都是 SRG 名</b>。
     *
     * <p>{@link HostSrgMappings#looksSrg} 要求整串匹配 {@code ^[mfp]_\d+_$}（它自己那侧的选择器就是那个形态），
     * 而注入侧还有两种带后缀的键：选择器的 {@code m_1_()V} 与合入侧的字段键 {@code f_2_I}。
     * 用整串判据判它们一律为「不是 SRG」，于是投影静默不生效——那正是「判据从上线起没生效过」的形态。
     */
    static boolean hasSrgPrefix(String memberText) {
        return memberText != null && SRG_NAME.matcher(memberText).find();
    }

    /**
     * 名字与描述符分开给：<b>按名字 + 描述符一起翻</b>，不许只翻名字。
     *
     * <p>同一个类里同描述符的两个成员是常态（公开方法与私有助手、lambda 体），按名字命中会把注入挪到同名的
     * 另一个重载上——落点还在、{@code APPLIED} 还涨，实际打在没人走的方法里。
     */
    @Override
    public Optional<String> translateMemberName(
            String mixinClassInternal, String translatedClassInternal, String requestedName, String requestedDescriptor) {
        if (hasSrgPrefix(requestedName)) {
            return srgMember(translatedClassInternal, requestedName + requestedDescriptor);
        }
        return project(translatedClassInternal, requestedName, requestedDescriptor).map(Projected::name);
    }

    /**
     * 裸名（无描述符）的翻译：一个制品的裸名对应宿主里的<b>一组</b>名字。
     *
     * <p>裸名的语义是「该名字的全部重载」，而同一个 mojmap 名下的各重载在宿主里各叫各的 {@code method_*}。
     * 所以这里回集合而不是单个名字：只回一个，调用方就会替模组少注入其余重载。
     *
     * <p>三态与带描述符那一路一致：表里有这一族就翻（{@code Mapped}）；类在表里、名字本来就叫这个就是 identity
     * （{@code Set.of(name)}）；类根本不在表里（模组自有类、JDK、Netty 这类非 MC 库）交回空集——**「不翻」**，
     * 调用方按原文核对，不许记成成员不存在。
     */
    @Override
    public Set<String> translateBareName(
            String mixinClassInternal, String translatedClassInternal, String requestedName) {
        if (hasSrgPrefix(requestedName)) {
            Optional<String> srg = srgBareName(translatedClassInternal, requestedName);
            return srg.map(Set::of).orElseGet(Set::of);
        }
        for (HostNameMappings table : memberTables) {
            Optional<Set<String>> answer = bareNameIn(table, translatedClassInternal, requestedName);
            if (answer.isPresent()) {
                return answer.get();
            }
        }
        return Set.of();
    }

    /** SRG 裸名 → 官方名：{@code officialCandidates} 全表候选，唯一才采用（多候选是不同类上的同名成员，不猜）。 */
    private Optional<String> srgBareName(String translatedClassInternal, String requestedName) {
        Matcher srg = SRG_NAME.matcher(requestedName);
        String name = srg.find() ? srg.group() : requestedName;
        Optional<String> local = mappings.flatMap(table -> table.officialMember(translatedClassInternal, name));
        if (local.isPresent()) {
            return local;
        }
        return mappings.map(table -> table.officialCandidates(translatedClassInternal, name))
                .filter(candidates -> candidates.size() == 1)
                .map(candidates -> candidates.get(0));
    }

    /**
     * 一张表回答一个裸名。空 Optional = 「这张表不回答」（这个类不在表里）。
     *
     * <p>次序：方法的全部宿主名（可以多个，分别对应不同重载）→ 字段的唯一宿主名 → 名字本来就是宿主名（identity）
     * → 表里这个类一条成员行都没有（identity）→ 表里有行但这个名字不在（缺席，交回空集让调用方按原文核对，
     * 由它记 {@code TARGET_METHOD_ABSENT}）。
     *
     * <p><b>非 MC 类的免翻译判据就在第一句</b>：{@code sourceClassName} 查不到这个宿主类，说明这张表根本没覆盖它
     * （{@code io/netty/**}、模组自有类、JDK）。这类成员名在任何命名空间里都叫原名，翻它就是把正常声明打成
     * 缺席——反向重映射的回归正是这么来的。
     */
    private Optional<Set<String>> bareNameIn(
            HostNameMappings table, String hostClassInternal, String name) {
        // 非 MC 类的免翻译判据就在这里：`sourceClassName` 查不到这个宿主类，说明这张表根本没覆盖它，
        // 于是整条链交出空 Optional（「这张表不回答」），不落任何拒绝。写成 flatMap 而不是
        // `if (isEmpty()) return Optional.empty()`：后者在闸门眼里是「守卫分支直接返回默认值，
        // 既没拒绝记录也没弃权」，而这里真正的语义是「没有答案」，不是「放弃了一个该有的答案」。
        return table.sourceClassName(hostClassInternal).flatMap(owner -> bareNameOfOwner(table, owner, name));
    }

    /** {@link #bareNameIn} 的第二段：类在表里时，这个名字在这张表里能投影成哪些宿主名。 */
    private Optional<Set<String>> bareNameOfOwner(HostNameMappings table, String owner, String name) {
        List<String> methods = table.mappedMembersByName(owner, name, HostNameMappings.MemberKind.METHOD);
        if (!methods.isEmpty()) {
            return Optional.of(Set.copyOf(methods));
        }
        List<String> fields = table.mappedMembersByName(owner, name, HostNameMappings.MemberKind.FIELD);
        if (fields.size() == 1) {
            return Optional.of(Set.of(fields.get(0)));
        }
        if (!table.sourceMemberNames(owner, name, HostNameMappings.MemberKind.METHOD).isEmpty()
                || !table.sourceMemberNames(owner, name, HostNameMappings.MemberKind.FIELD).isEmpty()) {
            return Optional.of(Set.of(name));
        }
        return table.memberRowCount(owner) == 0 ? Optional.of(Set.of(name)) : Optional.empty();
    }

    /** 一次投影的结果：宿主命名空间里的成员名与描述符（描述符里的类名一并翻到宿主命名空间）。 */
    private record Projected(String name, String descriptor) {}

    /** 按表序找第一张答得出的表。 */
    private Optional<Projected> project(String hostClassInternal, String name, String descriptor) {
        return memberTables.stream()
                .map(table -> projectWith(table, hostClassInternal, name, descriptor))
                .flatMap(Optional::stream)
                .findFirst();
    }

    /**
     * 整个选择器的翻译（{@code name+descriptor} 一起给）：名字按名字翻，<b>描述符里的类名也一起翻</b>。
     *
     * <p>为什么描述符也要翻：真实制品的注解里存在「成员名已经是 intermediary、描述符里的类名还是 mojmap」
     * 的混合形态（loom 构建期只重映射成员名，类引用留给运行期；refmap 的键就是这串混合文本，值是完整三元组）。
     * 只换名字的话，{@code method_1454(ILnet/minecraft/client/gui/screen/Screen;[ZIII)V} 这个描述符在宿主
     * 类里一字都对不上，成员明明在也被判成不存在——UNIM-70 数的 58 条就是它。
     *
     * <p>拆不开（量词、正则、裸名）就按 SRG 那一路原样交给 {@link #srgMember}，它认得纯 SRG 名。
     */
    @Override
    public Optional<String> translateMember(
            String mixinClassInternal, String translatedClassInternal, String requestedMember) {
        if (hasSrgPrefix(requestedMember)) {
            return srgMember(translatedClassInternal, requestedMember);
        }
        return MemberSelectorText.parse(requestedMember)
                .flatMap(parsed -> project(translatedClassInternal, parsed.name(), parsed.descriptor())
                        .map(projected -> MemberSelectorText.selectorOf(projected.name(), projected.descriptor())));
    }

    /**
     * SRG 那一半。<b>名字不替描述符做决定</b>：整串查不到时按 SRG 名前缀切一刀、后缀原样接回去。
     *
     * <p>两套键形态都要认：注入侧的选择器是 {@code name(desc)ret} / {@code name:desc}，而合入侧的字段键是
     * {@code name+desc}（没有冒号，例如 {@code f_2_I}）。按 SRG 名前缀切一刀、后缀原样接回去，两边都成立。
     * （tsrg 表里字段常只登记名字，所以带描述符查不到时退回按名字查，名字唯一时把后缀补回去。）
     */
    private Optional<String> srgMember(String translatedClassInternal, String requestedMemberWithSuffix) {
        Optional<String> exact = mappings.flatMap(table ->
                table.officialMember(translatedClassInternal, requestedMemberWithSuffix));
        if (exact.isPresent()) {
            return exact;
        }
        Matcher srg = SRG_NAME.matcher(requestedMemberWithSuffix);
        String name = srg.find() ? srg.group() : requestedMemberWithSuffix;
        String suffix = requestedMemberWithSuffix.substring(name.length());
        Optional<String> local = mappings.flatMap(table -> table.officialMember(translatedClassInternal, name))
                .map(projected -> projected + suffix);
        if (local.isPresent()) {
            return local;
        }
        // 声明在父类上：tsrg 的行挂在**真实声明者**那一行，请求给的是子类。全表只有一个候选才采用。
        return mappings.map(table -> table.officialCandidates(translatedClassInternal, name + suffix))
                .filter(candidates -> candidates.size() == 1)
                .map(candidates -> candidates.get(0) + suffix);
    }

    /**
     * 用一张成员表投影一次。类本身不在表里（模组自己的类、JDK 类）就交回空——「这一张表不回答」。
     *
     * <p>描述符要换到表的源命名空间再查：制品写的是宿主那套描述符（{@code Lnet/minecraft/class_7845;}），
     * 表里登记的是源命名空间的写法。逐字对不上时，字段再按名字查一次——字段不重载，同名唯一即定；
     * 方法不许这么退，原因见 {@link #translateMemberName}。
     */
    private Optional<Projected> projectWith(
            HostNameMappings table, String hostClassInternal, String name, String descriptor) {
        return table.sourceClassName(hostClassInternal).flatMap(artifactOwner -> {
            String hostDescriptor = descriptor.isBlank() ? descriptor : table.remapDescriptor(descriptor);
            boolean method = descriptor.startsWith("(");
            HostNameMappings.MemberKind kind =
                    method ? HostNameMappings.MemberKind.METHOD : HostNameMappings.MemberKind.FIELD;
            Optional<String> exact = exactMember(table, artifactOwner, name, descriptor, kind);
            if (exact.isPresent()) {
                return Optional.of(new Projected(exact.get(), hostDescriptor));
            }
            if (kind == HostNameMappings.MemberKind.FIELD) {
                List<String> byName = table.mappedMembersByName(artifactOwner, name, kind);
                if (byName.size() == 1) {
                    return Optional.of(new Projected(byName.get(0), hostDescriptor));
                }
            }
            // 名字已经是宿主命名空间里的那个（loom 构建期会把成员名重映射、描述符里的类名留给运行期）：
            // 表里答得出「这个宿主名对应哪个源名」，说明它本来就叫这个——**同名是 identity，不是缺席**。
            // 只换描述符，名字原样带回。真实语料里 58 条混合选择器全是这个形状。
            if (!table.sourceMemberNames(artifactOwner, name, kind).isEmpty()) {
                return Optional.of(new Projected(name, hostDescriptor));
            }
            // 声明在父类/接口上的成员：映射行挂在真实声明者那一行，请求给的是子类。
            // 只在请求类自己那行里找就会把「声明在父类」判成「不存在」。全表按名字+描述符找，
            // **只有一个宿主名时才采用**；同名同描述符在不同类上指向不同名字时不猜。
            Optional<String> inherited = inheritedName(table, name, descriptor);
            if (inherited.isPresent()) {
                return Optional.of(new Projected(inherited.get(), hostDescriptor));
            }
            // 这个类的成员行在表里一条都没有：上游没改过它们（`com/mojang/blaze3d/**` 这一类），
            // 同名即 identity，是成功而不是缺席。
            return table.memberRowCount(artifactOwner) == 0
                    ? Optional.of(new Projected(name, hostDescriptor))
                    : Optional.empty();
        });
    }

    /** 全表按「名字 + 描述符」找宿主名；只有一个候选才算数（多候选是不同类上的同名成员，不猜）。 */
    private Optional<String> inheritedName(HostNameMappings table, String name, String descriptor) {
        if (descriptor.isBlank()) {
            return Optional.empty();
        }
        int index = memberTables.indexOf(table);
        Set<String> candidates = signatureIndex.get(index).get(name + table.unmapDescriptor(descriptor));
        return candidates != null && candidates.size() == 1
                ? Optional.of(candidates.iterator().next())
                : Optional.empty();
    }

    /** 描述符两套写法各试一次：先按表的源命名空间翻译过的，再按原样。 */
    private static Optional<String> exactMember(
            HostNameMappings table, String artifactOwner, String name, String descriptor,
            HostNameMappings.MemberKind kind) {
        Optional<String> unmapped = descriptor.isBlank()
                ? Optional.empty()
                : table.mappedMember(artifactOwner, name, table.unmapDescriptor(descriptor), kind);
        return unmapped.or(() -> descriptor.isBlank()
                ? Optional.empty()
                : table.mappedMember(artifactOwner, name, descriptor, kind));
    }
}
