package dev.unimute.preflight.host;

import dev.unimute.failure.CapabilityGapCodes;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.Refusals;
import dev.unimute.preflight.InjectionTargetRegistry;
import dev.unimute.preflight.selector.SelectorResolver;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.objectweb.asm.Type;

/**
 * 由宿主字节码索引驱动的注入目标注册表：回答「这个注入目标在宿主里真实存在吗」。
 *
 * <p>解析顺序固定：目标类声明的方法 → 继承链上声明的方法（**含接口且传递**：类 → 全部直接接口 →
 * 父类的全部接口 …… → {@code java.lang.Object}；命中时把真实声明者作为
 * {@link Resolution.Resolved#declaredBy()} 带出去）→ 整条链探完仍不命中才判否定。匹配条件是
 * <b>逐个字符相同</b>的 {@code name+descriptor}（{@code tick()V} 与 {@code tick(I)V} 是不同目标）。
 *
 * <p>接口在这条链上不是可选项：{@code Level#method_8314} 这类成员声明在 {@code LevelAccessor} 接口上，
 * 接口的 {@code default} 方法更是完全不在父类链上。只走父类会把它们判成「成员确实不存在」——**假缺口**。
 *
 * <p>否定分支按证据形态给具体码（全部经 {@link Refusals#capabilityGap}，条款 CLS-005）：
 *
 * <ul>
 *   <li>{@code MIXIN_TARGET_MEMBER_MALFORMED}：成员声明不是合法的 name+descriptor。</li>
 *   <li>{@code MIXIN_TARGET_SCOPE_UNSUPPORTED}：构造器 {@code <init>} / 静态初始化器 {@code <clinit>}，
 *       v1 不做语义推断。</li>
 *   <li>{@code MIXIN_TARGET_CLASS_UNRESOLVED}：宿主索引里没有这个类。</li>
 *   <li>{@code MIXIN_TARGET_SIGNATURE_MISMATCH}：目标类里存在同名方法但描述符不同；
 *       detail 列出同类已声明的同名候选。绝不退化成"成员缺失"。</li>
 *   <li>{@code MIXIN_TARGET_MEMBER_UNRESOLVED}：**整条**继承链（含接口、传递）都探查过、仍不存在。
 *       detail 列出探过的类型数与前若干个类型名，供复核。这是"成员确实没有"的强证据。</li>
 *   <li>{@code MIXIN_TARGET_INHERITED_UNSUPPORTED}：继承链上有类型不在索引内，无法判定。
 *       detail 写出未索引的类型与已探类型清单。「我没探到」不许写成「它不存在」。
 *       这类拒绝是能力缺口，不是模组缺陷。</li>
 * </ul>
 *
 * <p>能力边界（CLS-005：解析不到即我们的插槽代数不完备，属加载器缺陷）：只覆盖方法级注入目标
 * （{@code @Inject} 语义）；成员描述缺方法名或描述符时不按名字猜，直接拒绝。
 */
public final class JarInjectionTargetRegistry implements InjectionTargetRegistry {

    public static final String COMPONENT = "mixin-preflight";
    private static final String CLAUSE = "CLS-005";
    private static final String INVARIANT =
            "宿主注入目标必须是宿主类或其直接父类字节码中真实声明的方法：类名存在且 name+descriptor 精确匹配";
    private static final int MAX_LISTED_METHODS = 8;
    /**
     * 通配选择器的能力缺口码。
     *
     * <p>写成字面量而不是枚举常量：{@code CapabilityGapCodes} 属于契约层，登记由主做；
     * 在它登记之前 {@code isCapabilityGap} 会返回 false，这条会临时落进加载器缺陷桶——
     * 这是可见的、待偿的，不是藏起来的。
     */
    private static final String WILDCARD_UNSUPPORTED = "MIXIN_TARGET_WILDCARD_UNSUPPORTED";

    /** 正则选择器的能力缺口码，与通配分开：修复动作不同（正则要改写，通配可以补精确名）。 */
    private static final String REGEX_UNSUPPORTED = "MIXIN_TARGET_SELECTOR_REGEX_UNSUPPORTED";

    /** 裸名/ SRG 名在继承链上对应多个成员；主已在整合分支登记，本分支用字面量，合并后切常量。 */
    private static final String MEMBER_AMBIGUOUS = "MIXIN_TARGET_MEMBER_AMBIGUOUS";

    private static final String CONSTRUCTOR = "<init>";
    private static final String STATIC_INITIALIZER = "<clinit>";
    private static final String ROOT_CLASS = "java.lang.Object";

    private final HostClassIndex index;
    private final Optional<HostMemberProjection> projection;
    private final Optional<HostSrgMappings> srgNames;
    private final AccessWidenerView accessWideners;

    public JarInjectionTargetRegistry(HostClassIndex index) {
        this(index, null, null, AccessWidenerView.empty());
    }

    /**
     * 带命名空间投影的注册表：目标类名或成员名来自另一命名空间时，先投影再判定。
     *
     * <p>不带投影时行为与既有版本逐字相同——投影不是「放宽判据」，它是把另一种写法的同一个目标
     * 翻译成宿主索引认得的坐标；翻译不到时仍然走原来的具体拒绝码与证据。
     */
    public JarInjectionTargetRegistry(HostClassIndex index, HostMemberProjection projection) {
        this(index, projection, null, AccessWidenerView.empty());
    }

    public JarInjectionTargetRegistry(
            HostClassIndex index, HostMemberProjection projection, AccessWidenerView accessWideners) {
        this(index, projection, null, accessWideners);
    }

    /**
     * 带 SRG 成员名表的注册表。
     *
     * <p>Forge 侧的 refmap 产出 SRG 名（{@code m_267606_}），Fabric 侧产出 intermediary，宿主索引是 mojmap。
     * 只接 intermediary 时，Forge 制品的注入目标整片落在我们没接的命名空间里，解析率恒为 0——
     * 那不是模组的问题，是我们少接了一列。
     */
    public JarInjectionTargetRegistry(
            HostClassIndex index,
            HostMemberProjection projection,
            HostSrgMappings srgNames,
            AccessWidenerView accessWideners) {
        this.index = Objects.requireNonNull(index, "宿主索引不得为空");
        this.projection = Optional.ofNullable(projection);
        this.srgNames = Optional.ofNullable(srgNames);
        this.accessWideners = Objects.requireNonNull(accessWideners, "访问放宽视图不得为空");
    }

    /**
     * 解析之后再判一次访问：这条目标能不能碰。
     *
     * <p>独立的入口而不是塞进 Resolution：解析与访问是两件事，硬塞进去会让所有既有调用点跟着改形状，
     * 而预检只需要在拿到 Resolved 之后多问一句。返回空表示解析就没命中——那时谈访问没有意义，
     * 也不该给出任何一种访问结论。
     *
     * <p>WIDENED 这一档是给 L4 的 NOT_ACCESSIBLE 复核用的：它证明「这条拒绝在 AW 生效后不成立」。
     */
    public Optional<HostMemberAccess.AccessDecision> accessOf(String targetClass, String member) {
        Resolution resolution = resolve(targetClass, member);
        if (resolution instanceof Resolution.Resolved resolved) {
            return Optional.of(
                    HostMemberAccess.decide(index, accessWideners, resolved.declaredBy(), resolved.member()));
        }
        return Optional.empty();
    }

    /** 这份注册表带的访问放宽视图；没有 AW 时是空视图。 */
    public AccessWidenerView accessWideners() {
        return accessWideners;
    }


    public static JarInjectionTargetRegistry fromHostJar(Path jarPath) throws IOException {
        return new JarInjectionTargetRegistry(HostClassIndex.ofJar(jarPath));
    }

    /**
     * 生产入口：宿主索引 jar + 两套映射文档 → 带双向成员投影的注册表。
     *
     * <p>Fabric 制品里的 {@code @Mixin} 目标写的是 intermediary 名，宿主索引是 mojmap 字节码；
     * 没有这一步，类级判定会假通过、成员级判定会全数落空。
     */
    public static JarInjectionTargetRegistry fromHostJarWithProjection(
            Path hostJar, Path mojmapMappings, Path intermediaryMappings) throws IOException {
        HostNameMappings mojmapSide = HostNameMappings.fromProguardText("mojmap", mojmapMappings);
        HostNameMappings intermediarySide = HostNameMappings.fromTinyV2("intermediary", intermediaryMappings);
        return new JarInjectionTargetRegistry(
                HostClassIndex.ofJar(hostJar), HostMemberProjection.join(mojmapSide, intermediarySide));
    }

    /**
     * 生产入口（带 SRG）：宿主索引 jar + 官方映射 + intermediary + SRG 的 tsrg。
     *
     * <p>Forge 制品的 refmap 产出 SRG 名，没这一路的时候它们的注入目标解析率是 0，与模组质量无关。
     */
    public static JarInjectionTargetRegistry fromHostJarWithProjections(
            Path hostJar, Path mojmapMappings, Path intermediaryMappings, Path srgMappings)
            throws IOException {
        HostNameMappings mojmapSide = HostNameMappings.fromProguardText("mojmap", mojmapMappings);
        HostMemberProjection intermixed = HostMemberProjection.join(
                mojmapSide, HostNameMappings.fromTinyV2("intermediary", intermediaryMappings));
        return new JarInjectionTargetRegistry(
                HostClassIndex.ofJar(hostJar), intermixed, HostSrgMappings.fromTsrg(srgMappings),
                AccessWidenerView.empty());
    }

    /**
     * 用**已经建好的**索引与投影造注册表。
     *
     * <p>为什么要这个入口：模组把自己的 mixin 打在自己的类上是极常见写法（sodium 的 {@code FluidRenderer}、
     * indium 的 {@code ColorHelper}），那些类永远不在宿主 jar 里。只索引宿主的话，这类目标在真实链路上
     * 必然被拒——**不是我们解析不到，是我们没把加载集算进去**。
     * 调用方用 {@link HostClassIndex#ofSources} 把宿主源与参评集里的制品源一起建索引，再从这里传进来；
     * 归因靠 {@link HostClassIndex#kindOf} 分清「宿主提供」与「某个制品提供」。
     */
    public static JarInjectionTargetRegistry withIndex(
            HostClassIndex index, HostMemberProjection projection) {
        Objects.requireNonNull(index, "索引不得为空");
        return new JarInjectionTargetRegistry(index, projection);
    }

    /**
     * 生产入口（宿主 jar 是混淆名、选择器是另一套命名）：按映射表把整份索引换到该命名空间。
     *
     * <p>这是「索引里没有 class_7947」那类假缺口的根治：那不是目标不存在，是索引的键与选择器的名字
     * 不在同一套命名空间里。换一次名之后，索引、继承链、成员文本全在同一套名字里，所有既有判据原样适用。
     *
     * @param namespace 映射表里目标命名空间的列名（例如 {@code intermediary}）
     */
    public static JarInjectionTargetRegistry fromClientJarWithMappings(
            Path clientJar, Path mappings, String namespace) throws IOException {
        HostNameMappings naming = mappings.getFileName().toString().endsWith(".tiny")
                        || mappings.getFileName().toString().endsWith(".jar")
                ? HostNameMappings.fromTinyV2(namespace, mappings)
                : HostNameMappings.fromProguardText(namespace, mappings);
        return new JarInjectionTargetRegistry(HostClassIndex.ofJar(clientJar).inNamespace(naming));
    }

    /**
     * 生产入口（真客户端 jar）：官方映射把索引换到 mojmap，intermediary 表负责成员级投影。
     *
     * <p>为什么这一条要单独存在：宿主 jar 是混淆名，而选择器可能是 mojmap、也可能是 intermediary。
     * 只把索引换成 mojmap 而不给投影，intermediary 选择器会落成「索引里没有这个类」——
     * 那是假缺口。两条一起给，索引在自己的命名空间里答复，投影负责把另一种写法翻过去。
     */
    public static JarInjectionTargetRegistry fromClientJar(
            Path clientJar, Path mojmapMappings, Path intermediaryMappings) throws IOException {
        HostNameMappings mojmapSide = HostNameMappings.fromProguardText("mojmap", mojmapMappings);
        HostMemberProjection projection = HostMemberProjection.join(
                mojmapSide, HostNameMappings.fromTinyV2("intermediary", intermediaryMappings));
        return new JarInjectionTargetRegistry(
                HostClassIndex.ofJar(clientJar).inNamespace(mojmapSide), projection);
    }

    public static JarInjectionTargetRegistry fromClassesDirectory(Path classesRoot) throws IOException {
        return new JarInjectionTargetRegistry(HostClassIndex.ofClassesDirectory(classesRoot));
    }

    /** 这份注册表带不带投影；不带时 {@link #resolve} 的行为与投影出现之前逐字相同。 */
    public boolean hasProjection() {
        return projection.isPresent();
    }

    @Override
    public Resolution resolve(String targetClass, String member) {
        return resolveIn(targetClass, member, Namespace.ANY);
    }

    /**
     * 选择器自己的成员命名空间决定「同名」的范围。
     *
     * <p>{@code @Inject(method = "innerTexture")} 只可能落在方法上，但同名成员里还有一个字段——
     * 按 {@code ANY} 判就是歧义，按 {@code METHOD} 判就是唯一命中。Mixin 自己也是这么分开的；
     * 这里不是放宽唯一性，是把选择器本来就说了的信息用上。
     */
    public enum Namespace {
        ANY,
        METHOD,
        FIELD
    }

    /** 带命名空间限定的解析；不带限定时等价于 {@link #resolve(String, String)}。 */
    public Resolution resolveIn(String targetClass, String member, Namespace namespace) {
        String className = requireText(targetClass, "targetClass").replace('/', '.');
        String memberText = requireText(member, "member");
        Objects.requireNonNull(namespace, "成员命名空间不得为空");

        // SRG 名先翻成宿主命名空间的名字：Forge 侧 refmap 产出的就是这一套。
        String srgCandidate = memberText;
        List<String> srgMatches =
                srgNames.map(names -> names.officialCandidates(className, srgCandidate)).orElse(List.of());
        if (srgMatches.size() > 1) {
            return unresolved(refuseSrgAmbiguous(className, memberText, srgMatches));
        }
        if (srgMatches.isEmpty() && HostSrgMappings.looksSrg(memberText)) {
            return unresolved(refuseSrgNotMapped(className, memberText));
        }
        memberText = srgMatches.isEmpty() ? memberText : srgMatches.get(0);

        Optional<Resolution> projected = projectedResolution(className, memberText);
        if (projected.isPresent()) {
            return projected.get();
        }

        // 形态判定只有一套实现：分类交给 SelectorResolver，本类只负责「对着宿主索引解出来」。
        // 两套并存时哪套生效取决于调用顺序，那是最难查的一类不一致。
        SelectorResolver.Parsed parsed = SelectorResolver.parse(memberText);
        if (parsed instanceof SelectorResolver.Parsed.Malformed) {
            // 唯一的例外是 refmap 丢描述符留下的空壳（name: / name()）：它不是「模组写坏了」，
            // 是「我们没拿到描述符」，按裸名重判一次形态而不是直接判畸形。
            Optional<String> shell = descriptorlessShell(memberText);
            if (shell.isEmpty()) {
                if (isTypeReference(memberText)) {
                    return unresolved(refuseTypeReference(className, memberText));
                }
                if (memberText.startsWith("(")) {
                    // 只有描述符、没有名字的选择器就是构造器：refmap 这么记录 <init>。
                    return resolveConstructor(className, memberText);
                }
                return unresolved(refuseMemberShape(className, memberText, "选择器语法不成立，既不是 name(descriptor) 也不是裸名"));
            }
            parsed = new SelectorResolver.Parsed.Descriptorless(shell.get());
        }
        if (parsed instanceof SelectorResolver.Parsed.Regex regex) {
            return unresolved(refuseRegexUnsupported(className, memberText, regex.pattern()));
        }
        if (parsed instanceof SelectorResolver.Parsed.Wildcard wildcard) {
            return resolveWildcard(className, wildcard.prefix() + "*");
        }
        if (parsed instanceof SelectorResolver.Parsed.Qualified qualified) {
            if (qualified.member().isBlank()) {
                return unresolved(refuseMemberShape(className, memberText, "只有声明者前缀、没有成员名"));
            }
            // 前缀是更强的主张：成员声明在 owner 上。查找范围随之收窄到那个类型，而不是丢掉前缀。
            return resolveIn(qualified.owner(), qualified.member(), namespace);
        }
        if (parsed instanceof SelectorResolver.Parsed.Descriptorless descriptorless) {
            if (CONSTRUCTOR.equals(descriptorless.name())) {
                return resolveConstructor(className, null);
            }
            if (STATIC_INITIALIZER.equals(descriptorless.name())) {
                return resolveStaticInitializer(className);
            }
            return resolveBareName(className, descriptorless.name(), namespace);
        }

        int paren = memberText.indexOf('(');
        if (paren <= 0) {
            return unresolved(refuseMemberShape(className, memberText, "缺少方法名或描述符括号"));
        }
        String methodName = memberText.substring(0, paren);
        String descriptor = memberText.substring(paren);
        try {
            if (!canonicalDescriptor(descriptor).equals(descriptor)) {
                return unresolved(refuseMemberShape(className, memberText, "描述符含多余内容，不是规范的 name+descriptor"));
            }
        } catch (IllegalArgumentException | IndexOutOfBoundsException malformed) {
            // ASM 的两种失败点：描述符语法错误抛 IllegalArgumentException，截断到没有返回类型
            // （例如 "tick("）抛 StringIndexOutOfBoundsException。只捕获前者会让后者以运行时异常
            // 逃出生产入口；两者都是「描述符不成立」的证据，落同一条 MALFORMED 拒绝记录。
            return unresolved(refuseMemberShape(className, memberText, "描述符不合法（"
                    + malformed.getClass().getSimpleName() + ": " + malformed.getMessage() + "）"));
        }

        if (CONSTRUCTOR.equals(methodName)) {
            return resolveConstructor(className, descriptor);
        }
        if (STATIC_INITIALIZER.equals(methodName)) {
            return resolveStaticInitializer(className);
        }

        Optional<HostClassIndex.ClassFacts> declared = index.facts(className);
        if (declared.isEmpty()) {
            return unresolved(refuseClassUnresolved(className, memberText));
        }
        HostClassIndex.ClassFacts facts = declared.get();
        if (facts.methods().contains(memberText)) {
            return new Resolution.Resolved(className, memberText, className);
        }

        Set<String> candidates = sameNameCandidates(facts.methods(), methodName);
        if (!candidates.isEmpty()) {
            return unresolved(refuseSignatureMismatch(className, memberText, candidates));
        }

        // 继承链**含接口且传递**：类 → 全部直接接口 → 父类的全部接口 …… → java.lang.Object。
        // 只走直接父类会把接口 default 方法判成「成员确实不存在」，而那句措辞只有在整条链都探过时才成立。
        Set<String> explored = new TreeSet<>();
        Set<String> unindexed = new TreeSet<>();
        java.util.Deque<String> pending = new java.util.ArrayDeque<>();
        pending.add(className);
        while (!pending.isEmpty()) {
            String current = pending.poll();
            if (visited(explored, current)) {
                continue;
            }
            Optional<HostClassIndex.ClassFacts> currentFacts = index.facts(current);
            if (currentFacts.isEmpty()) {
                unindexed.add(current);
                continue;
            }
            if (!current.equals(className) && currentFacts.get().methods().contains(memberText)) {
                return new Resolution.Resolved(className, memberText, current);
            }
            index.superTypes(current).ifPresent(pending::addAll);
        }
        if (!unindexed.isEmpty()) {
            return unresolved(refuseHierarchyIncomplete(className, memberText, explored, unindexed));
        }
        return unresolved(refuseMemberUnresolved(className, memberText, explored, facts.methods()));
    }

    /**
     * 只有成员名的目标（Mixin 允许这么写）：沿**含接口的传递继承链**找同名成员。
     *
     * <p>三态，没有第四态：
     * <ol>
     *   <li>全链去重后<b>唯一</b>一个同名成员 → 解析成功，把它真实的 {@code name+descriptor} 带出去；</li>
     *   <li>同名多载 → 拒绝并要求补描述符，<b>候选全列</b>，绝不取第一个；</li>
     *   <li>一个都没有 → 链上有未索引类型就报 {@code INHERITED_UNSUPPORTED}，全探过才报 {@code MEMBER_UNRESOLVED}。</li>
     * </ol>
     *
     * <p>去重按成员文本做：同一个 {@code tick()V} 同时由接口与实现类声明，它是<b>一个</b>成员，不是一个歧义。
     */
    /**
     * 通配选择器（{@code setupAnim*}）的全部落点，按成员文本排序。
     *
     * <p>Mixin 的语义是「匹配该类所有以该前缀开头的方法，全部应用」，所以它是一个<b>集合</b>，
     * 不能压成「解析成功/歧义/畸形」里的任何一格。字段不参与：方法选择器够不到字段，
     * 把它算进来只会凭空造出歧义（ArmorTrim 的 innerTexture 就是字段与方法同名）。
     */
    public List<Resolution.Resolved> resolvePrefix(String targetClass, String pattern) {
        return expandPrefix(targetClass, pattern).matches();
    }

    /** 通配展开连同「探过哪些类型」一起带出——零命中时要靠它说清我们探了哪儿。 */
    private PrefixExpansion expandPrefix(String targetClass, String pattern) {
        String className = requireText(targetClass, "targetClass").replace('/', '.');
        String prefix = wildcardPrefix(requireText(pattern, "pattern"));
        Set<String> explored = new TreeSet<>();
        Set<String> unindexed = new TreeSet<>();
        Map<String, String> declarers = new TreeMap<>();
        java.util.Deque<String> pending = new java.util.ArrayDeque<>();
        pending.add(className);
        while (!pending.isEmpty()) {
            String current = pending.poll();
            if (visited(explored, current)) {
                continue;
            }
            Optional<HostClassIndex.ClassFacts> facts = index.facts(current);
            if (facts.isPresent()) {
                for (String member : facts.get().methods()) {
                    if (member.startsWith(prefix + "(")) {
                        declarers.putIfAbsent(member, current);
                    }
                }
                index.superTypes(current).ifPresent(pending::addAll);
            } else {
                unindexed.add(current);
            }
        }
        List<Resolution.Resolved> matches = new java.util.ArrayList<>();
        for (Map.Entry<String, String> entry : declarers.entrySet()) {
            matches.add(new Resolution.Resolved(className, entry.getKey(), entry.getValue()));
        }
        return new PrefixExpansion(List.copyOf(matches), Set.copyOf(explored), Set.copyOf(unindexed));
    }

    /** 通配展开的结果：命中集合 + 探过的类型 + 其中没有索引的类型。 */
    private record PrefixExpansion(
            List<Resolution.Resolved> matches, Set<String> probed, Set<String> unindexed) {}

    /**
     * 单值入口遇到通配时的去向：恰好一个就当成单值解析，其余两档各自明说。
     *
     * <p>多于一个不能伪装成「歧义」——歧义是「缺描述符无法定夺」，而通配的多个落点是确定要全应用的；
     * 也不能伪装成「畸形」，模组没写错。这是一条我们的未承载，所以给专门的码，并把全部落点列在理由里，
     * 让调用方立刻能改用 {@link #resolvePrefix} 拿到集合。
     */
    private Resolution resolveWildcard(String className, String memberText) {
        PrefixExpansion expansion = expandPrefix(className, memberText);
        List<Resolution.Resolved> matches = expansion.matches();
        if (matches.size() == 1) {
            return matches.get(0);
        }
        if (matches.isEmpty()) {
            return unresolved(
                    refuseMemberUnresolved(className, memberText, expansion.probed(), factsAt(className)));
        }
        Set<String> names = new TreeSet<>();
        for (Resolution.Resolved match : matches) {
            names.add(match.member() + " @" + match.declaredBy());
        }
        return unresolved(Refusals.capabilityGap(
                COMPONENT,
                INVARIANT,
                CLAUSE,
                WILDCARD_UNSUPPORTED,
                className + "#" + memberText,
                "通配选择器 \"" + memberText + "\" 在 " + className + " 上命中 " + matches.size()
                        + " 个方法: " + describe(names)
                        + "；Mixin 语义要求全部应用，单值解析入口表达不了多个落点——"
                        + "这是我们没实现（不是模组写错，也不是歧义），调用方改用 resolvePrefix 取集合"));
    }

    private static String wildcardPrefix(String pattern) {
        int star = pattern.indexOf('*');
        return pattern.substring(0, star).trim();
    }

    private Resolution resolveBareName(String className, String memberText, Namespace namespace) {
        if (CONSTRUCTOR.equals(memberText) || STATIC_INITIALIZER.equals(memberText)) {
            return unresolved(refuseOutOfScopeMember(className, memberText, memberText));
        }
        Set<String> explored = new TreeSet<>();
        Set<String> unindexed = new TreeSet<>();
        Map<String, Set<String>> declarers = new TreeMap<>();
        java.util.Deque<String> pending = new java.util.ArrayDeque<>();
        pending.add(className);
        while (!pending.isEmpty()) {
            String current = pending.poll();
            if (visited(explored, current)) {
                continue;
            }
            Optional<HostClassIndex.ClassFacts> facts = index.facts(current);
            if (facts.isEmpty()) {
                unindexed.add(current);
                continue;
            }
            for (String member : namedMembers(facts.get(), memberText, namespace)) {
                declarers.computeIfAbsent(member, ignored -> new TreeSet<>()).add(current);
            }
            index.superTypes(current).ifPresent(pending::addAll);
        }
        if (declarers.size() == 1) {
            String member = declarers.keySet().iterator().next();
            String declaring = declarers.get(member).contains(className)
                    ? className
                    : declarers.get(member).iterator().next();
            return new Resolution.Resolved(className, member, declaring);
        }
        if (declarers.size() > 1) {
            Set<String> candidates = new TreeSet<>();
            for (Map.Entry<String, Set<String>> entry : declarers.entrySet()) {
                for (String declaring : entry.getValue()) {
                    candidates.add(entry.getKey() + " @" + declaring);
                }
            }
            return unresolved(refuseBareNameAmbiguous(className, memberText, candidates));
        }
        if (!unindexed.isEmpty()) {
            return unresolved(refuseHierarchyIncomplete(className, memberText, explored, unindexed));
        }
        return unresolved(refuseMemberUnresolved(className, memberText, explored, factsAt(className)));
    }

    private static final java.util.regex.Pattern BARE_NAME =
            java.util.regex.Pattern.compile("[A-Za-z0-9_$<>]+");

    /**
     * 把「没写描述符」的三种写法归一成裸名：{@code name}、{@code name:}（空字段描述符）、
     * {@code name()}（空参数表）。
     *
     * <p>后两种是 refmap 重映射丢掉描述符后留下的空壳。按形态判会把它们打成 MALFORMED，
     * 也就是把「我们没拿到描述符」写成「模组写坏了」——那是最典型的一类假阳性。
     *
     * @return 空表示这条成员文本不是「没写描述符」形态，走描述符路径
     */
    private static Optional<String> descriptorlessShell(String memberText) {
        String candidate = memberText.trim();
        if (candidate.endsWith("()")) {
            candidate = candidate.substring(0, candidate.length() - 2);
        } else if (candidate.endsWith(":")) {
            candidate = candidate.substring(0, candidate.length() - 1);
        }
        if (candidate.indexOf('(') >= 0 || candidate.indexOf(':') >= 0 || candidate.isEmpty()) {
            return Optional.empty();
        }
        return BARE_NAME.matcher(candidate).matches() ? Optional.of(candidate) : Optional.empty();
    }

    /**
     * 继承链去重，同时充当环检测：同一个类型第二次出现就不再展开。
     *
     * <p>这是**去重与环检测**，不是静默丢弃：链上每个类型都会被访问一次，缺成员时的结论
     * （{@code INHERITED_UNSUPPORTED} / {@code MEMBER_UNRESOLVED}）正是基于这份「已探过的类型集合」
     * 给出的，跳过第二次出现不减少任何信息。
     */
    private static boolean visited(Set<String> explored, String current) {
        return !explored.add(current);
    }

    /** 继承链上一个类型里名字相同的全部成员（方法按 {@code name(} 前缀，字段按 {@code name:} 前缀）。 */
    private static Set<String> namedMembers(
            HostClassIndex.ClassFacts facts, String memberName, Namespace namespace) {
        Set<String> members = new TreeSet<>();
        if (namespace != Namespace.FIELD) {
            members.addAll(sameNameCandidates(facts.methods(), memberName));
        }
        String fieldPrefix = memberName + ":";
        if (namespace != Namespace.METHOD) {
            for (String field : facts.fields()) {
                if (field.startsWith(fieldPrefix)) {
                    members.add(field);
                }
            }
        }
        return members;
    }

    private Set<String> factsAt(String className) {
        return index.facts(className).map(HostClassIndex.ClassFacts::methods).orElseGet(TreeSet::new);
    }

    /** 裸名多候选：候选全列，要求补描述符。 */
    private LoadRefusal refuseBareNameAmbiguous(String className, String member, Set<String> candidates) {
        return Refusals.capabilityGap(
                COMPONENT,
                INVARIANT,
                CLAUSE,
                CapabilityGapCodes.Code.MIXIN_TARGET_SIGNATURE_MISMATCH.code(),
                className + "#" + member,
                "只有成员名的目标 \"" + member + "\" 在 " + className + " 的继承链上对应 " + candidates.size()
                        + " 个成员: " + describe(candidates)
                        + "；缺描述符无法唯一确定落点，拒绝而不是取第一个——注错重载比注入失败更糟");
    }

    public HostClassIndex index() {
        return index;
    }

    /**
     * 先按命名空间投影把目标翻译成宿主索引的坐标，能翻译&命中就直接算解析成功。
     *
     * <p>两种写法都要试：类名与成员名可以同时是 intermediary，也可以只有成员是（类名已被还原）。
     * 都不命中时返回空，交回原来的判据——投影绝不把「确实不存在」变成「通过」。
     */
    private Optional<Resolution> projectedResolution(String className, String memberText) {
        return projection.flatMap(translator -> {
            for (String memberNamespace :
                    List.of(translator.intermediaryNamespace(), translator.mojmapNamespace())) {
                HostMemberProjection.Resolution candidate = translator.resolve(
                        index, translator.mojmapNamespace(), memberNamespace, className, memberText);
                if (candidate instanceof HostMemberProjection.Resolution.Resolved resolved) {
                    return Optional.of(new Resolution.Resolved(
                            resolved.className(), resolved.member(), resolved.declaredBy()));
                }
            }
            return Optional.empty();
        });
    }

    private static Resolution unresolved(LoadRefusal refusal) {
        return new Resolution.Unresolved(refusal);
    }

    private LoadRefusal refuseClassUnresolved(String className, String member) {
        return Refusals.capabilityGap(
                COMPONENT,
                INVARIANT,
                CLAUSE,
                CapabilityGapCodes.Code.MIXIN_TARGET_CLASS_UNRESOLVED.code(),
                className + "#" + member,
                "宿主字节码索引中不存在类 " + className + "（索引共 " + index.classCount() + " 个类），"
                        + "注入目标 " + member + " 无法解析"
                        + namespaceMismatchHint(className));
    }

    /**
     * 名字像是 intermediary（{@code class_1234}）、而索引里这种形态一个都没有时，说清楚缺的是什么。
     *
     * <p>「索引里不存在 X」这句在索引与选择器不同命名空间时是**与事实相反**的结论：X 在宿主里，
     * 只是键不叫那个名字。这时缺的是映射表，不是这个类——把话说对，比让下一个人去追一个不存在的类值钱。
     */
    private String namespaceMismatchHint(String className) {
        if (!className.matches("^(?:[a-z0-9_]+\\.)*class_\\d+.*")) {
            return "";
        }
        long intermediaryNamed = index.classNames().stream()
                .filter(name -> name.matches("^(?:[a-z0-9_]+\\.)*class_\\d+.*"))
                .count();
        if (intermediaryNamed > 0) {
            return "";
        }
        return "；另外：这个名字是 intermediary 形态，而索引里一个这种形态都没有（0/" + index.classCount()
                + "），说明索引建在混淆命名空间、选择器是 intermediary——缺的是映射表，"
                + "不是这个类不存在";
    }

    /**
     * 整条继承链（含接口、传递）都探查过、仍然没有这个成员——这才是「确实不存在」的强证据。
     *
     * <p>措辞里带上探过的类型清单：拒绝理由要能被审阅者复核，而不是让他相信一句「已完整探查」。
     */
    private LoadRefusal refuseMemberUnresolved(
            String className, String member, Set<String> explored, Set<String> declared) {
        return Refusals.capabilityGap(
                COMPONENT,
                INVARIANT,
                CLAUSE,
                CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_UNRESOLVED.code(),
                className + "#" + member,
                "宿主类 " + className + " 的继承链已完整探查（" + explored.size() + " 个类型，含接口与其父类型: "
                        + describe(explored) + "），成员 " + member + " 确实不存在；"
                        + "该类已声明的方法: " + describe(declared));
    }

    /**
     * 继承链上有类型不在索引里——**「我没探到」不是「它不存在」**。
     *
     * <p>这条边界比修 bug 本身重要：把未探到的层级写成「确实不存在」，会让拒绝理由失去被信任的资格。
     */
    private LoadRefusal refuseHierarchyIncomplete(
            String className, String member, Set<String> explored, Set<String> unindexed) {
        return Refusals.capabilityGap(
                COMPONENT,
                INVARIANT,
                CLAUSE,
                CapabilityGapCodes.Code.MIXIN_TARGET_INHERITED_UNSUPPORTED.code(),
                className + "#" + member,
                "宿主类 " + className + " 未声明 " + member + "，继承链上有 " + unindexed.size()
                        + " 个类型不在宿主索引内（" + describe(unindexed) + "），无法判定该成员是声明在更上层还是确实不存在；"
                        + "已探查 " + explored.size() + " 个类型: " + describe(explored));
    }

    private LoadRefusal refuseSignatureMismatch(String className, String member, Set<String> candidates) {
        return Refusals.capabilityGap(
                COMPONENT,
                INVARIANT,
                CLAUSE,
                CapabilityGapCodes.Code.MIXIN_TARGET_SIGNATURE_MISMATCH.code(),
                className + "#" + member,
                "宿主类 " + className + " 声明了 " + describe(candidates) + "，与目标 " + member
                        + " 描述符不一致：名+描述符必须逐字符匹配，同名不代表同一注入目标");
    }

    /**
     * 构造器目标：真实生态在用（{@code method = "<init>"} 是构造器注入的主流写法），所以不再是「不做」，
     * 而是按目标类里真实存在的 {@code <init>} 解析。不带描述符时唯一才定，多个按歧义列全——
     * 与裸名的三态一致，不取第一个。
     *
     * @param descriptor 空表示选择器没写描述符
     */
    private Resolution resolveConstructor(String className, String descriptor) {
        Optional<HostClassIndex.ClassFacts> facts = index.facts(className);
        if (facts.isEmpty()) {
            return unresolved(refuseClassUnresolved(className, CONSTRUCTOR));
        }
        Set<String> constructors = sameNameCandidates(facts.get().methods(), CONSTRUCTOR);
        if (constructors.isEmpty()) {
            return unresolved(refuseMemberUnresolved(className, CONSTRUCTOR, Set.of(className), factsAt(className)));
        }
        if (descriptor == null) {
            if (constructors.size() == 1) {
                return new Resolution.Resolved(className, constructors.iterator().next(), className);
            }
            return unresolved(refuseSrgAmbiguous(className, CONSTRUCTOR, List.copyOf(constructors)));
        }
        // 构造器选择器把返回类型写成被构造的类（(args)L类;），而字节码里 <init> 的描述符是 (args)V。
        // 这不是模组写错：Mixin 的构造器选择器本来就这么写（refmap 也照抄）。不换成本就不能比。
        int close = descriptor.indexOf(')');
        String text = CONSTRUCTOR + (close > 0 ? descriptor.substring(0, close + 1) + "V" : descriptor);
        if (constructors.contains(text)) {
            return new Resolution.Resolved(className, text, className);
        }
        return unresolved(refuseSignatureMismatch(className, text, constructors));
    }

    /**
     * 静态初始化器：目标类里有且只有一个 {@code <clinit>()V} 就能定。
     *
     * <p>它没有重载，也就没有「多个候选」这一档；类里没有静态初始化器才是真没有。
     * 能不能注入（静态上下文里不能用 this、实例处理器要拒绝）是 L4 的判断，不是解析层替它做的判断——
     * 「我们不做」可以带码说，但不能说成「它没有意义」。
     */
    private Resolution resolveStaticInitializer(String className) {
        Optional<HostClassIndex.ClassFacts> facts = index.facts(className);
        if (facts.isEmpty()) {
            return unresolved(refuseClassUnresolved(className, STATIC_INITIALIZER));
        }
        for (String member : facts.get().methods()) {
            if (member.startsWith(STATIC_INITIALIZER + "(")) {
                return new Resolution.Resolved(className, member, className);
            }
        }
        return unresolved(refuseMemberUnresolved(
                className, STATIC_INITIALIZER, Set.of(className), factsAt(className)));
    }

    private LoadRefusal refuseOutOfScopeMember(String className, String member, String methodName) {
        String kind = CONSTRUCTOR.equals(methodName) ? "构造函数" : "静态初始化器";
        return Refusals.capabilityGap(
                COMPONENT,
                INVARIANT,
                CLAUSE,
                CapabilityGapCodes.Code.MIXIN_TARGET_SCOPE_UNSUPPORTED.code(),
                className + "#" + member,
                "成员 " + member + " 在宿主类 " + className + " 上是" + kind
                        + "，v1 注入目标只覆盖方法级目标，不做构造器/初始化器语义推断");
    }

    private LoadRefusal refuseSrgNotMapped(String className, String member) {
        return Refusals.capabilityGap(
                COMPONENT,
                INVARIANT,
                CLAUSE,
                CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_UNRESOLVED.code(),
                className + "#" + member,
                "成员名 \"" + member + "\" 是 SRG 形态，但 SRG 表里没有 " + className + " 这个类的这条对照"
                        + "（表覆盖 " + srgNames.map(HostSrgMappings::classCount).orElse(0) + " 个类）；"
                        + "这是我们那张表没覆盖到，不是宿主里没有这个成员");
    }

    private LoadRefusal refuseSrgAmbiguous(String className, String member, List<String> candidates) {
        return Refusals.capabilityGap(
                COMPONENT,
                INVARIANT,
                CLAUSE,
                MEMBER_AMBIGUOUS,
                className + "#" + member,
                "SRG 名 \"" + member + "\" 在 " + className + " 里对应 " + candidates.size() + " 个成员: "
                        + String.join("、", candidates)
                        + "；SRG 表里同一个名字带不同描述符，需要选择器带上描述符才能定落点");
    }

    /** refmap 里会记录类型引用（整条 class 路径，没有分号与括号）：它不是成员选择器。 */
    private static boolean isTypeReference(String memberText) {
        return memberText.indexOf('/') > 0 && memberText.indexOf('(') < 0 && memberText.indexOf(';') < 0;
    }

    private LoadRefusal refuseTypeReference(String className, String member) {
        return Refusals.capabilityGap(
                COMPONENT,
                INVARIANT,
                CLAUSE,
                CapabilityGapCodes.Code.MIXIN_TARGET_SCOPE_UNSUPPORTED.code(),
                className + "#" + member,
                "这一条是类型引用（" + member + "），不是成员选择器：refmap 会为目标类自身的类型记录条目，"
                        + "它没有成员名也没有描述符。属我们这一版不处理的形态，不是选择器写错");
    }

    private LoadRefusal refuseRegexUnsupported(String className, String member, String pattern) {
        return Refusals.capabilityGap(
                COMPONENT,
                INVARIANT,
                CLAUSE,
                REGEX_UNSUPPORTED,
                className + "#" + member,
                "正则选择器 /" + pattern + "/ 需要宿主方法表之外的匹配语义，我们不做正则匹配推断；"
                        + "这是「我们不解释这种形态」，不是「宿主里没有这个成员」");
    }

    private LoadRefusal refuseMemberShape(String className, String member, String reason) {
        return Refusals.capabilityGap(
                COMPONENT,
                INVARIANT,
                CLAUSE,
                CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_MALFORMED.code(),
                className + "#" + member,
                "注入成员 \"" + member + "\" 不是合法的 name+descriptor（" + reason + "），"
                        + "无法在不猜测的前提下解析宿主类 " + className);
    }

    /** 目标类里与方法名相同、但描述符不同的候选；升序且去重。 */
    private static Set<String> sameNameCandidates(Set<String> declared, String methodName) {
        String prefix = methodName + "(";
        Set<String> candidates = new TreeSet<>();
        for (String method : declared) {
            if (method.startsWith(prefix)) {
                candidates.add(method);
            }
        }
        return candidates;
    }

    /** 按 ASM 重新拼出的规范描述符：与原文不相等即原文夹带了多余内容。 */
    private static String canonicalDescriptor(String descriptor) {
        Type methodType = Type.getMethodType(descriptor);
        return Type.getMethodDescriptor(methodType.getReturnType(), methodType.getArgumentTypes());
    }

    private static String describe(Set<String> declared) {
        if (declared.isEmpty()) {
            return "（无）";
        }
        StringBuilder text = new StringBuilder();
        int listed = 0;
        for (String method : declared) {
            if (listed == MAX_LISTED_METHODS) {
                text.append("…（共 ").append(declared.size()).append(" 个）");
                break;
            }
            if (listed > 0) {
                text.append("、");
            }
            text.append(method);
            listed++;
        }
        return text.toString();
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("注入目标字段不得为空: " + field);
        }
        return value;
    }
}
