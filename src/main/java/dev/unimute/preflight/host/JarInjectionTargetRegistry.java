package dev.unimute.preflight.host;

import dev.unimute.failure.CapabilityGapCodes;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.Refusals;
import dev.unimute.failure.ViewEvidence;
import dev.unimute.preflight.InjectionTargetRegistry;
import dev.unimute.preflight.selector.SelectorResolver;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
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
 * <p>本类承载四类落点：方法、字段、构造器 {@code <init>} 与静态初始化器 {@code <clinit>}。后两类不是特例，
 * 走 {@link #resolveInitializer}，按目标类里真实的成员表解析，结局与裸名同一套：命中即
 * {@link Resolution.Resolved}（带真实 {@code declaredBy}），多条即 {@link Resolution.Multiple}
 * （{@code chooseFirst} 全列、不取第一条），不命中才 {@link Resolution.Unresolved} 加下面的具体码。
 * **没有一个「选择器形态超出承载范围」的总兜底码**——每一种不承载的形态都有自己的码，因为它们的修复动作
 * 不同（补精确名 / 改写选择器 / 换成成员选择器）。
 *
 * <p>否定分支按证据形态给具体码（全部经 {@link Refusals#capabilityGap}，条款 CLS-005）：
 *
 * <ul>
 *   <li>{@code MIXIN_TARGET_MEMBER_MALFORMED}：成员声明不是合法的 name+descriptor。</li>
 *   <li>{@code MIXIN_TARGET_TYPE_REFERENCE_UNSUPPORTED}：refmap 里的**类型引用**条目（整条类型路径，
 *       没有成员名与描述符），不是成员选择器。</li>
 *   <li>{@code MIXIN_TARGET_WILDCARD_UNSUPPORTED}：通配选择器在单值入口上命中多处。命中的每一条都是确定要
 *       全应用的，单值入口表达不了多个落点，调用方改用 {@link #resolvePrefix} 取集合——不是歧义（歧义是
 *       「缺描述符无法定夺」），也不是模组写错。</li>
 *   <li>{@code MIXIN_TARGET_SELECTOR_REGEX_UNSUPPORTED}：选择器写成正则。正则的匹配语义不在本类推断。</li>
 *   <li>{@code MIXIN_TARGET_NAME_NOT_PROJECTED}：目标写的是官方名，而本次没有 mojmap↔intermediary 投影，
 *       「在不在」无从判定——归我方债，不记模组缺陷。</li>
 *   <li>{@code MIXIN_TARGET_CLASS_UNRESOLVED}：宿主索引里没有这个类。</li>
 *   <li>{@code MIXIN_TARGET_DESCRIPTOR_UNTRANSLATED}：描述符里的类型我们换不到宿主命名空间，
 *       于是「描述符对不上」这个结论不成立，记我方债；</li>
 *   <li>{@code MIXIN_TARGET_SIGNATURE_MISMATCH}：换算完成后目标类里确实只有同名但描述符不同的方法（模组缺陷）；
 *   <li>{@code MIXIN_TARGET_MEMBER_AMBIGUOUS}：模组只写了成员名，继承链上却有多个同名候选，我们不替它挑；
 *       detail 列出同类已声明的同名候选。绝不退化成"成员缺失"。</li>
 *   <li>{@code MIXIN_TARGET_MEMBER_UNRESOLVED}：**整条**继承链（含接口、传递）都探查过、仍不存在。
 *       detail 列出探过的类型数与前若干个类型名，供复核。这是"成员确实没有"的强证据。</li>
 *   <li>{@code MIXIN_TARGET_INHERITED_UNSUPPORTED}：继承链上有类型不在索引内，无法判定。
 *       detail 写出未索引的类型与已探类型清单。「我没探到」不许写成「它不存在」。
 *       这类拒绝是能力缺口，不是模组缺陷。</li>
 * </ul>
 *
 * <p>能力边界（CLS-005：解析不到即我们的插槽代数不完备，属加载器缺陷）：只判<b>成员选择</b>——方法、字段、
 * 构造器与静态初始化器的 {@code name+descriptor} 在宿主索引里到底真不真实。{@code @At} 的 kind 与
 * {@code @Slice} 的端点指令不在本类判（归 {@code inject/AtReader}、{@code inject/SliceReader} 那一侧）；
 * 成员描述缺方法名或描述符时不按名字猜，直接拒绝。
 */
public final class JarInjectionTargetRegistry implements InjectionTargetRegistry {

    public static final String COMPONENT = "mixin-preflight";
    private static final String CLAUSE = "CLS-005";
    private static final String INVARIANT =
            "宿主注入目标必须是宿主类或其直接父类字节码中真实声明的方法：类名存在且 name+descriptor 精确匹配";
    private static final int MAX_LISTED_METHODS = 8;
    /**
     * 通配选择器的能力缺口码，引用登记处的常量。
     *
     * <p>此前这里是一份字面量的第二定义，理由是「登记由主做，登记前 isCapabilityGap 返回 false」——
     * 那个理由已经过期：码在 {@link CapabilityGapCodes.Code} 里登记了。两份并存时，产出点写裸串的那一条
     * 在报表里会被算成「未登记码」，一次真实拒绝就这么消失在「其它」里。
     */
    private static final String WILDCARD_UNSUPPORTED =
            CapabilityGapCodes.Code.MIXIN_TARGET_WILDCARD_UNSUPPORTED.code();

    /** 正则选择器的能力缺口码，与通配分开：修复动作不同（正则要改写，通配可以补精确名）。 */
    private static final String REGEX_UNSUPPORTED =
            CapabilityGapCodes.Code.MIXIN_TARGET_SELECTOR_REGEX_UNSUPPORTED.code();

    /** 裸名 / SRG 名在继承链上对应多个成员：归我方债，修法是补精确名或补继承解析。 */
    private static final String MEMBER_AMBIGUOUS = CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_AMBIGUOUS.code();

    private static final String CONSTRUCTOR = "<init>";
    private static final String STATIC_INITIALIZER = "<clinit>";
    private static final String ROOT_CLASS = "java.lang.Object";

    /**
     * 索引的建源：决定这份索引能回答什么，也决定「为什么算完整」这句话写得出哪一半。
     *
     * <p>取值是**建源类型**，不是「我们以为的完整度」——只有
     * {@link BuildSource#CLIENT_JAR_WITH_LIBRARIES} 才可能配 {@link ClassCoverage#COMPLETE}。
     */
    public enum BuildSource {
        CLIENT_JAR_WITH_LIBRARIES("client-jar+libraries"),
        CLIENT_JAR("client-jar"),
        HOST_JAR("host-jar"),
        /**
         * 索引 jar，且产物**自报**「版本清单声明的库全并进来了」（{@code libraries.declared == libraries.resolved > 0}）。
         * 与 {@link #HOST_JAR} 分开：后者没有库清单，永远说不了「本版本确实没有这个类」。
         */
        HOST_INDEX_WITH_LIBRARIES("host-index+libraries"),
        CLASSES_DIRECTORY("classes-dir"),
        CALLER_INDEX("caller-index");

        private final String label;

        BuildSource(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** 索引 jar 的自证状态：三态而不是布尔——「过期索引」不是「没有指纹」。 */
    public enum ProvenanceState {
        PRESENT("present"),
        ABSENT("none"),
        MISMATCH("mismatch");

        private final String label;

        ProvenanceState(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /**
     * 一份索引的来源自述：**当我们把责任推给模组时，同时说明我们的视野是从哪儿来的**。
     *
     * <p>与覆盖度、库 jar 数一起由 {@link #attributionEvidence} 一次成行；分开取会出现
     * 「coverage=COMPLETE」配着另一份索引的来源——那种行看起来像证据，比没有更糟。
     */
    public record IndexProvenance(BuildSource source, ProvenanceState provenance, Optional<String> sourceDigest) {

        public IndexProvenance {
            Objects.requireNonNull(source, "建源类型不得为空");
            Objects.requireNonNull(provenance, "provenance 状态不得为空");
            Objects.requireNonNull(sourceDigest, "sourceDigest不得为空（没有就给 Optional.empty）");
            if (provenance == ProvenanceState.PRESENT
                    && source == BuildSource.CLIENT_JAR_WITH_LIBRARIES
                    && sourceDigest.isEmpty()) {
                // 这条取值的 present 是我们自己算的：没有 digest 就不可核对。
                // 宿主索引 jar 那一条的 present 由它自带的清单作证，不需要这个 digest。
                throw new IllegalArgumentException(
                        "从客户端 jar + 库清单建的索引声明 provenance=present 却没有 digest：这一句话将无法核对");
            }
            if (sourceDigest.isPresent() && provenance != ProvenanceState.PRESENT) {
                throw new IllegalArgumentException(
                        "有 digest 却声明 provenance=" + provenance + "：指纹在手上就不能再说「没有可核对的东西」");
            }
        }

        /** 两参数版本：与「没有指纹」同义。 */
        public IndexProvenance(BuildSource source, ProvenanceState provenance) {
            this(source, provenance, Optional.empty());
        }

        /** 形如 {@code source=client-jar+libraries provenance=present digest=sha256:...}。 */
        public String line() {
            return "source=" + source.label() + " provenance=" + provenance.label()
                    + sourceDigest.map(digest -> " digest=sha256:" + digest).orElse("");
        }
    }

    /**
     * 版本清单那一格的两种事实：<b>声明了几条</b>、<b>我们实际解析出几件</b>。
     *
     * <p>为什么要两个数：{@code libs} 那一栏是归因行的依据，而「我们塞进索引的 jar 数」与「版本 json 声明的
     * 库数」今天碰巧相等。哪一件解析失败就偏——那时只印一个数，读者会以为「声明 8 条、索引 8 条」，
     * 实际是「声明 8 条、拿到 7 条」。两个数分开印，缺口自己会说话。
     *
     * <p>「拿到了清单，但清单是空的」是这一档里合法的取值（{@code declared=0, resolved=0}）：
     * 版本 json 说这一版没有库，那正是正面证据。与「根本没拿到清单」（{@code Optional<LibraryInventory>}
     * 为 empty）是相反的两句话，不许用 0 冒充后者。
     *
     * <p>{@code resolved} 记的是<b>清单里这一条解析成了文件</b>的件数，不是去重之后真正进索引的件数：
     * 「这一条没取到」（我们少了一件）与「这一条与别人重复」（不是缺口）是两件事，混成一格就都看不出来。
     * 去重的结果由索引自己的 {@code shadowed} 台账另说。
     */
    public record LibraryInventory(int declared, int resolved) {

        public LibraryInventory {
            if (declared < 0) {
                throw new IllegalArgumentException("清单声明条数不得为负: " + declared);
            }
            if (resolved < 0) {
                throw new IllegalArgumentException("清单解析成功条数不得为负: " + resolved);
            }
            if (resolved > declared) {
                throw new IllegalArgumentException(
                        "解析成功 " + resolved + " 件多于声明 " + declared + " 条：这两个数不是同一份清单的事实");
            }
        }
    }

    private final HostClassIndex index;
    /**
     * 本批加载的**制品**（模组 jar）的类索引：空表示调用方没给，与「这批里没有这个类」是两件事。
     *
     * <p>为什么要这一层：真实制品会往<b>另一个制品</b>的内部类里注入（oculus 打 fabric-api 的
     * {@code indigo} 渲染类）。那些字节就在我们手上，只查宿主索引会把它们记成「我们视野不完整」——
     * 一条指向我们自己的假债。
     */
    private final Optional<HostClassIndex> artifactIndex;
    private final Optional<HostMemberProjection> projection;
    private final Optional<HostSrgMappings> srgNames;
    private final AccessWidenerView accessWideners;
    /**
     * 版本清单那一格；空表示**我们没拿到清单**（条数是未知），与「拿到了、里面是 0 条」是两件事。
     *
     * <p>存整条 {@link LibraryInventory}（声明数 + 解析数）而不是只存一个数：`libs` 印的是解析数，
     * 而「声明几条」是它旁边那句话的依据。两件事分开存，才印得出「声明 8 条 / 解析 7 条」。
     */
    private final Optional<LibraryInventory> libraryInventory;
    private final ClassCoverage coverage;
    private final IndexProvenance indexProvenance;
    /**
     * 类与成员「在不在」的唯一视图（三结局 {@code Hit} / {@code Absent} / {@code Uncovered}）。
     *
     * <p>成员零命中之后由它再答一次：只有它能说出「我们没索引到这个名字」，
     * 而这句话必须与「这个名字确实不存在」在数据里是两个值——把前一句写成后一句，
     * 就是把这套系统里最贵的一类错（把我们的视野缺口记成模组的缺陷）写进拒绝理由。
     */
    private final HostClassView memberView;
    /**
     * 因为没有成员投影而无从判定的成员目标（{@code targetClass#member}，升序）。
     *
     * <p>它们是「制品级一条缺口」的分子：由 {@link #unresolvedProjectionRefusal(String)} 一次说完，
     * 不逐条进拒绝清单。注册表按一次加载建一份、解析是单线程的，所以这里不加同步。
     */
    private final Set<String> unjudgedMembers = new TreeSet<>();
    /**
     * 「这次请求命中了哪几条、按什么次序」的那一类行。
     *
     * <p>目前只有一处产出：裸名多候选。它**不是拒绝**，所以不进拒绝码表；观测码用
     * {@code MIXIN_TARGET_FIRST_CANDIDATE_CHOSEN}，其中 {@code chosen} 是<b>兼容字段</b>（次序上的第一条），
     * 判决本身是 {@link Resolution.Multiple}，交给注入层决定怎么用。
     * 一次加载建一份、解析是单线程的，列表不加同步。
     */
    private final List<Choice> choices = new ArrayList<>();
    /**
     * 「同名成员」那一档的自证行（{@code target=<类>#<请求> matches=N members=[…]}）。
     *
     * <p>与 {@link #choices} 的分工：那一条记「我们替上游选了哪一条」，这一条记「这个请求在宿主里到底
     * 对上了几条」。零命中的行<b>不过滤</b>——「一条都没对上」正是下游要判断的那一格，滤掉它，
     * 报表上「没对上」就会与「我们没问过」长得一模一样。一次加载建一份、解析是单线程的，列表不加同步。
     */
    private final List<String> hitLines = new ArrayList<>();
    /**
     * 别名表的落地账（{@code alias.applied mojmap=… yarn=… skipped …}）。
     *
     * <p>只有一个写入点：{@link #answeringEveryName(HostClassIndex, HostMemberProjection, Path)} 在返回前
     * 设置一次，之后只读。放在这里而不是返回一个包装类型，是因为调用方要的就是注册表本身；
     * 而「装了几行别名」必须能被启动摘要打印出来，否则别名表就是又一次「定义了但没人看」。
     */
    private Optional<String> aliasAudit = Optional.empty();
    /**
     * 「声明者前缀用的是哪种写法」的台账行（{@code MIXIN_TARGET_QUALIFIER_FORM …}）。
     *
     * <p>两种写法语义相同、来源不同；不记的话，将来只能回答「我们认得」，答不出「按哪种理解的」。
     * 一次加载建一份、解析是单线程的，列表不加同步。
     */
    private final List<String> qualifierForms = new ArrayList<>();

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
        this(
                index,
                Optional.empty(),
                projection,
                srgNames,
                accessWideners,
                Optional.empty(),
                ClassCoverage.UNKNOWN,
                new IndexProvenance(BuildSource.CALLER_INDEX, ProvenanceState.ABSENT));
    }

    private JarInjectionTargetRegistry(
            HostClassIndex index,
            Optional<HostClassIndex> artifactIndex,
            HostMemberProjection projection,
            HostSrgMappings srgNames,
            AccessWidenerView accessWideners,
            Optional<LibraryInventory> libraryInventory,
            ClassCoverage coverage,
            IndexProvenance indexProvenance) {
        this.index = Objects.requireNonNull(index, "宿主索引不得为空");
        this.artifactIndex = Objects.requireNonNull(artifactIndex, "制品索引不得为空（没有就给 Optional.empty）");
        this.projection = Optional.ofNullable(projection);
        this.srgNames = Optional.ofNullable(srgNames);
        this.accessWideners = Objects.requireNonNull(accessWideners, "访问放宽视图不得为空");
        this.libraryInventory = Objects.requireNonNull(libraryInventory, "库清单不得为空（没拿到就给 Optional.empty）");
        this.coverage = Objects.requireNonNull(coverage, "覆盖度不得为空");
        this.indexProvenance = Objects.requireNonNull(indexProvenance, "建源自述不得为空");
        this.memberView = LoadedHostClasses.indexOnly(this.index, this.projection);
        if (coverage == ClassCoverage.COMPLETE && libraryInventory.isEmpty()) {
            // 闸判的是「清单解析过了」，不是「数大于零」：「版本 json 说这一版没有库」是正面证据，
            // 而「我们没拿到清单」不是。压成 `> 0` 之后，零库版本会在建索引时抛异常——
            // 一次正常启动落进 EXIT=3 那一档，外部看起来是我们崩了。
            throw new IllegalArgumentException(
                    "COMPLETE 必须有正面证据：库清单解析过了（零条也算），否则「本版本没有这个类」这句话没有依据");
        }
        if (coverage == ClassCoverage.COMPLETE
                && indexProvenance.source() != BuildSource.CLIENT_JAR_WITH_LIBRARIES
                && indexProvenance.source() != BuildSource.CLIENT_JAR
                && indexProvenance.source() != BuildSource.HOST_INDEX_WITH_LIBRARIES) {
            throw new IllegalArgumentException(
                    "COMPLETE 只允许来自「客户端 jar + 已解析库清单」这一种建源，实际是 "
                            + indexProvenance.source() + "：别的建源证明不了库全在索引里");
        }
    }

    /**
     * 类与成员「在不在」的唯一视图，交给运行期加载方（宿主层）用，不是第二份。
     *
     * <p>为什么要有这个出口：宿主线程手里只有 {@code LoadClassSet}，拿不到这里的视图；而另一条路——把索引再传一份下去、
     * 在那边重建成第二个 {@code HostClassView}——就是「同一个世界两份视图」，桥从一份答、加载器拿另一份验，
     * 分歧最后会读成「这个类在这边存在、在那边不存在」，而这正是本项目最贵的一类错。
     *
     * <p>返回的就是 {@link #memberView}：实例注入预检的成员级判定（{@link HostClassView#resolveMember}）
     * 走的是同一个对象。跨过 {@link #withArtifactClasses} 会得到一个新的注册表与一份新视图（同一份 {@code index}
     * 之上），所以取视图时要从<b>真正拿去校验的那个注册表</b>上取，别从旧的那个上取。
     */
    public HostClassView hostView() {
        return memberView;
    }

    /**
     * 覆盖度：三档的产出条件都可指着说清。
     *
     * <p>{@link ClassCoverage#COMPLETE} 只由两个入口产出：{@link #fromClientJarWithLibraries}（读一份库清单文件）
     * 与 {@link #fromClientSources}(…, {@link LibraryInventory})（调用方把「声明几条 / 解析几条」一起交进来）。
     * 两个入口的共同前提都是<b>清单解析过了</b>——客户端 jar 已索引、清单里每一个 jar 都成功打开并进了索引
     * （缺文件直接抛）。清单解析过但一条库都没有，仍然算完整：那是版本清单自己说的事实。
     * <p><b>三档分界按「缺的东西能不能点名」划</b>：
     * <ul>
     *   <li>{@code COMPLETE}：宿主索引完整 + 库清单解析过（含零条）+ 制品表问过 + 建源有指纹；</li>
     *   <li>{@code INCOMPLETE}：缺的东西<b>能点名</b>——只有客户端 jar、没拿到库清单、没接制品表；</li>
     *   <li>{@code UNKNOWN}：连缺什么都说不出（调用方自建索引、类目录、直接 new）。</li>
     * </ul>
     *
     * <p>这一格的后果很重：只有 {@code COMPLETE} 能拄「本版本确实没有这个类」；拿 {@code UNKNOWN} 去当那句话的凭据，
     * 就是把「我们没能力判」混进「模组写错了」。
     */
    @Override
    public ClassCoverage classCoverage(String targetClass) {
        // 判据只有一份（{@link #coverage()}）：这一档是三处结论的共同前提——归因给谁、理由怎么写、
        // 拒绝码换不换。两个公开入口各算一遍，就会漂移成「日志说 COMPLETE、归因按 INCOMPLETE 判」，
        // 而真漂移时谁也说不清是哪一边错。所以这里只把那份判据按接口形态交出去。
        return coverageEvidence(targetClass).coverage();
    }

    /** 覆盖度判据本体：三档的产出条件都在这里，别在别处再判一次。 */
    private ClassCoverage coverage() {
        if (coverage != ClassCoverage.COMPLETE) {
            return coverage;
        }
        if (artifactIndex.isEmpty()) {
            // 宿主那份再完整，也证不了「这批里没有这个类」——我们没看过制品表：缺的是哪一件点得出来，所以是 INCOMPLETE。
            return ClassCoverage.INCOMPLETE;
        }
        if (indexProvenance.provenance() != ProvenanceState.PRESENT) {
            // 缺指纹：同样点得出名字，也就不该声称「本版本确实没有」。
            return ClassCoverage.INCOMPLETE;
        }
        return ClassCoverage.COMPLETE;
    }

    /**
     * 并入索引的库 jar 数：<b>没取到就是空</b>，不是 {@code 0}。
     *
     * <p>{@code 0} 是一个事实（「一条库都没并」），而这一栏在归因行里的用途恰恰是「我们凭什么说索引完整」。
     * 把缺席落成 {@code 0} 会让同一行字支持两个相反的结论：读者分不清「确实零个库」和「我们没取到这个数」。
     * 所以用类型表达缺席，{@link CoverageEvidence#describe()} 印成 {@code libs=?}；
     * 这一行仍然只有它一个产出方，本类不自己拼同义的字符串。
     */
    /**
     * 库 jar 条数：空表示**我们没取到**，与「取到了、是 0」不是一回事。
     *
     * <p>契约（{@code InjectionTargetRegistry#libraryJarCount()}）就要这个三态：归因行靠它区分两种结论，
     * 落成 {@code 0} 会让同一行字支持相反的两句话。{@link CoverageEvidence#describe()} 印成 {@code libs=?}。
     */
    @Override
    public OptionalInt libraryJarCount() {
        return libraryInventory.map(inventory -> OptionalInt.of(inventory.resolved())).orElseGet(OptionalInt::empty);
    }

    /**
     * 版本清单那一格的原样事实：<b>声明几条、解析成功几条</b>；空表示我们没拿到清单。
     *
     * <p>{@link #libraryJarCount()} 只印解析数，而「声明几条」是它旁边那句话的依据。两者分开印，
     * 「声明 8 条 / 解析 7 条」这种缺口自己会说话；合成一个数就只能靠猜。
     */
    public Optional<LibraryInventory> libraryInventory() {
        return libraryInventory;
    }

    /**
     * 接上本批制品的类索引：**制品之间的注入目标**（模组往另一个模组的类里注入）才算在我们手上。
     *
     * <p>不接的时候行为逐字不变——没给类表就不许假装「这批里没有这个类」，
     * {@link #targetOrigin} 会答 {@code UNKNOWN}，那与 {@code ABSENT} 是两个值。
     */
    /**
     * 建源的指纹：逐个文件的 sha256 按名排序串起来再哈一次。
     *
     * <p>为什么要它：「这个版本没有这个类」是我们敢把责任推给模组的那句话，而它的依据是
     * 「索引从哪几份字节建的」。没有指纹时这句话只能是推测；一个从没被证实的推测不该变成
     * 拒绝玩家的理由。
     */
    private static String sourceDigest(List<HostClassIndex.IndexSource> sources) throws IOException {
        List<String> lines = new java.util.ArrayList<>();
        for (HostClassIndex.IndexSource source : sources) {
            lines.add(source.label() + "\t" + sha256Of(source.path()));
        }
        lines.sort(String::compareTo);
        return sha256Of((String.join("\n", lines) + "\n").getBytes(StandardCharsets.UTF_8));
    }

    private static String sha256Of(Path file) throws IOException {
        try (java.io.InputStream input = Files.newInputStream(file)) {
            java.security.MessageDigest digest;
            try {
                digest = java.security.MessageDigest.getInstance("SHA-256");
            } catch (java.security.NoSuchAlgorithmException missing) {
                throw new IllegalStateException("JVM 没有 SHA-256", missing);
            }
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) > 0) {
                digest.update(buffer, 0, read);
            }
            return java.util.HexFormat.of().formatHex(digest.digest());
        }
    }

    private static String sha256Of(byte[] bytes) {
        try {
            return java.util.HexFormat.of()
                    .formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException missing) {
            throw new IllegalStateException("JVM 没有 SHA-256", missing);
        }
    }

    public JarInjectionTargetRegistry withArtifactClasses(HostClassIndex artifacts) {
        Objects.requireNonNull(artifacts, "制品索引不得为空（没有就别调这个方法）");
        return new JarInjectionTargetRegistry(
                index,
                Optional.of(artifacts),
                projection.orElse(null),
                srgNames.orElse(null),
                accessWideners,
                libraryInventory,
                coverage,
                indexProvenance);
    }

    /**
     * 这个目标类的字节在我们手上的哪一层：宿主 / 本批某个制品 / 平台 / 确实没有 / 不知道。
     *
     * <p>归因要的是这一格，不是 {@link #classCoverage}：后者答的是「宿主那份索引完不完整」，
     * 而「目标是另一个制品的内部类」既不是宿主缺，也不是模组写错——两句话压成一句，就会出一条指向我们自己的假债。
     */
    public HostClassBoundary.Origin targetOrigin(String className) {
        Objects.requireNonNull(className, "目标类名不得为空");
        return HostClassBoundary.originOf(index, artifactIndex, className);
    }

    /**
     * 视野证据的唯一产出点：三档判据都从这里出去，别在产出点再造一个「不知道」。
     *
     * <p>闸要的是 coverage，不是 provenance：{@code coverage} 是「这个命名空间的索引完整」——只有它能为
     * 「宿主里没有某物」这类否定背书；{@code provenance} 只是索引能自证来源，与看没看全正交。实测那一格是：
     * provenance 自证得很好，而索引里 {@code net/minecraftforge/**} 0 条、{@code libs=0}——挂在 provenance
     * 上就会把它放行。
     *
     * <p><b>为什么不允许在产出点写 {@code ViewEvidence.unknown()}：</b>那是「我们没表态」，而每个拒绝点其实都
     * 有一份确定的事实可依（整命名空间覆盖度 / 那个类自己的事实表 / 我们缺的是哪张表）。拿「没表态」去顶，
     * 等于让有证据的否定也退化成「我们没证」——{@code coverage=COMPLETE} 也会被记成我方债，报表上说我们
     * 看不清的东西，比我们实际看不清的多得多。
     */
    private ViewEvidence viewOf(ViewEvidence.Completeness completeness) {
        return new ViewEvidence(
                completeness,
                libraryInventory.map(LibraryInventory::resolved).orElse(-1),
                indexSource().kind());
    }

    /** 整命名空间的视野：由 {@link #coverage()} 那一份判据换算，本类不自造第二份。 */
    private ViewEvidence viewForNamespace() {
        return viewOf(switch (coverage()) {
            case COMPLETE -> ViewEvidence.Completeness.COMPLETE;
            case INCOMPLETE -> ViewEvidence.Completeness.INCOMPLETE;
            case UNKNOWN -> ViewEvidence.Completeness.UNKNOWN;
        });
    }

    /**
     * 「这个类不在索引里」这一句的归因**不在本类**，所以这里不做降级改写。
     *
     * <p>本方法表达的是「我扫过的这份索引里没有它」——那是关于索引内容的事实，与整命名空间覆盖度无关；
     * 消费者 {@code MixinPreflight} 拿 {@link #classCoverage(String)} 决定记模组
     * （{@code MIXIN_REQUIRED_TARGET_UNRESOLVED}）还是记我们（{@code …_NOT_PROVEN_ABSENT}），两档用例见
     * {@code MixinRequiredTargetAttributionTest#completeIndexBlamesTheMod / #incompleteIndexKeepsTheBlameOnUs}，
     * 唯一变量就是覆盖率。本类若在这里先把 {@code MIXIN_TARGET_CLASS_UNRESOLVED} 改写成
     * {@code MIXIN_TARGET_COVERAGE_UNPROVEN}，消费者就再也看不到它该判的那个码——同一件事两处判决，
     * 而多余的那处只会遮住答案（实测：`assertRequiredCode` 拿到的码与归因表对不上）。
     */
    private ViewEvidence viewForIndexContents() {
        return viewOf(ViewEvidence.Completeness.COMPLETE);
    }

    /**
     * 关于**某个类的成员**的否定，凭据与整命名空间的覆盖度不是同一件事。
     *
     * <p>整命名空间的 {@code coverage} 回答的是「这个版本有没有这个类」——它需要库都并进来才算完整。
     * 而「这个成员不在 {@code X} 与它的父类型链上」这条否定，凭据是<b>那个类自己的事实表</b>：我们读过它的
     * 方法表与字段表，成员名与描述符就在手上。把它也押在 {@code coverage} 上，会让一份只装了宿主 jar、
     * 没有任何库的索引说不出「这个成员不存在」——而那句话此刻是有据可查的。
     *
     * <p>继承链上有类型没索引到时走不到这里（那条路是 {@code refuseHierarchyIncomplete}），
     * 所以到达本方法时链已完整探查，降级只会把有证据的否定改写成「我们没证」。
     *
     * <p><b>第三条轴：成员覆盖</b>（2026-12-05 主导者裁定）。「事实表在手上」还要问一句「这张表全不全」：
     * 宿主 jar 与库 jar 里的类，成员表就是字节里的全部成员（{@link HostClassIndex.MemberCoverage#COMPLETE}）；
     * 我们自己的垫片 jar 里的类，成员表<b>按构造不全</b>（{@code ForgeHooksClient} 我们只有 2 个方法、
     * 上游数百个），所以它的「没有成员 X」只能记我方未证。
     * <b>垫片类仍然在场</b>——它确实是我们发的类，{@code CLASS_UNRESOLVED} 对它不该出现，这一条不改。
     */
    private ViewEvidence viewForFactsInHand(String targetClass) {
        if (index.facts(targetClass).isEmpty()) {
            return viewForNamespace();
        }
        if (index.memberCoverage(targetClass) == HostClassIndex.MemberCoverage.PARTIAL) {
            return viewOf(ViewEvidence.Completeness.INCOMPLETE);
        }
        return viewOf(ViewEvidence.Completeness.COMPLETE);
    }

    /**
     * 成员级拒绝的随行自述：这个类的成员覆盖与事实来源。
     *
     * <p>没有这一行，读日志的人分不出「模组写错的成员」与「我们垫片面没写到的成员」——两者的修法完全相反。
     * 只有成员覆盖不是 {@code COMPLETE} 时才加，避免把每一行都撑长。
     */
    private String memberCoverageNote(String className) {
        HostClassIndex.MemberCoverage coverage = index.memberCoverage(className);
        if (coverage == HostClassIndex.MemberCoverage.COMPLETE) {
            return "";
        }
        String source = index.kindOf(className).map(Enum::name).orElse("ABSENT").toLowerCase(java.util.Locale.ROOT);
        return "；member-coverage=" + coverage + " source=" + source;
    }

    /** 建源自述（建源类型 + provenance 三态）。 */
    public IndexProvenance indexProvenance() {
        return indexProvenance;
    }

    @Override
    public InjectionTargetRegistry.IndexSource indexSource() {
        return new InjectionTargetRegistry.IndexSource(
                indexProvenance.source().label(), indexProvenance.provenance() == ProvenanceState.PRESENT);
    }

    /**
     * 判归因那一行的随行证据：**委托**给 {@link CoverageEvidence#describe()}，本类不自己拼。
     *
     * <p>同一个事实两个产出方必定漂移：这边曾经自己拼 libs=- ，接口那边印 libs=? ——两个不同的字面量
     * 表达同一句「我们不知道」，合并之后谁的断言红都说不清。所以这一行只有一个产出方。
     */
    public String attributionEvidence(String targetClass) {
        return coverageEvidence(targetClass).describe();
    }

    @Override
    public CoverageEvidence coverageEvidence(String targetClass) {
        Objects.requireNonNull(targetClass, "目标类名不得为空");
        // 覆盖度那一格由 {@link #coverage()} 算一次：{@link #classCoverage(String)} 现在转调这里，
        // 两边若各算一遍，就会在「日志说 COMPLETE、归因按 INCOMPLETE 判」时谁也说不清哪边错。
        return new CoverageEvidence(coverage(), libraryJarCount(), indexSource());
    }

    /**
     * 索引 jar 的自证状态：三态。
     *
     * <p>{@code present} 只给「清单里记的生成器指纹与当前生成器一致」这一种；清单里没有指纹或指纹不一致
     * 都是 {@code mismatch}——把「过期索引」印成 {@code none}，会把最危险的那种情形藏进一行看起来正常的归因里。
     */
    /**
     * 产物自报的库清单：{@code declared} / {@code resolved} 两格都在才有值。
     *
     * <p>缺一格就是「不知道」（旧产物），不许折成 0：那一栏的用途是「凭什么说索引完整」，
     * 一个没取到的 0 会被读成「一条库都没并」。
     */
    private static Optional<LibraryInventory> declaredLibraries(Map<String, String> properties) {
        return Optional.ofNullable(properties.get(HostIndexJarBuilder.LIBRARIES_DECLARED))
                .flatMap(declared -> Optional.ofNullable(properties.get(HostIndexJarBuilder.LIBRARIES_RESOLVED))
                        .map(resolved -> inventory(declared, resolved)));
    }

    /** 两格都在时的换算：数读不出来只可能是产物格式变了，**不许**当成「没有库」。 */
    private static LibraryInventory inventory(String declared, String resolved) {
        try {
            return new LibraryInventory(Integer.parseInt(declared.trim()), Integer.parseInt(resolved.trim()));
        } catch (NumberFormatException unreadable) {
            throw new IllegalStateException("索引 jar 的库清单两格不是整数（"
                    + HostIndexJarBuilder.LIBRARIES_DECLARED + "=" + declared + "，"
                    + HostIndexJarBuilder.LIBRARIES_RESOLVED + "=" + resolved + "）", unreadable);
        }
    }

    private static ProvenanceState provenanceStateOf(Path jar) {
        // 判据只有一份，在产出方那里（HostIndexJarBuilder.provenanceState）。本类只把它翻译成自己的枚举：
        // 两份判断并存时，「有清单但缺必填项」这一形态就会一边算 ABSENT、一边算 MISMATCH，
        // 而这两种标签在归因行里的意思相反——前者说「没有可核对的指纹」，后者说「自称过又对不上」。
        try {
            return switch (HostIndexJarBuilder.provenanceState(jar)) {
                case PRESENT -> ProvenanceState.PRESENT;
                case ABSENT -> ProvenanceState.ABSENT;
                case FOREIGN -> ProvenanceState.MISMATCH;
            };
        } catch (IOException unreadable) {
            throw new IllegalStateException("读不了索引 jar 的 provenance（" + jar.getFileName() + "）", unreadable);
        }
    }

    /** 当前生成器类的 sha256（给自证核对用，不许另存一份常量）。 */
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


    /**
     * 读一份宿主索引 jar 之前先让它自证：**自称是我们的索引、指纹却对不上当前生成器，就带码拒绝**。
     *
     * <p>两种「没有指纹」必须分开，这里只拒掉危险的那一种：
     *
     * <ul>
     *   <li><b>根本没有 provenance 清单</b>：这是原始客户端 jar，是我们合法的建源（{@code LoaderMain} 传进来的
     *       就是它）。它没有可核对的指纹，不是「自称过又对不上」——拒绝它等于拒绝每一条真实启动。
     *       这一种由 {@code provenance=none} 在归因行里如实说出来。</li>
     *   <li><b>有清单，指纹缺失或不同</b>：它自称是我们的产物却又证明不了是哪一版生成的。拿它当基准，
     *       每一条解析不到的结论都会指向模组，而模组是对的。这一种带 {@code HOST_INDEX_PROVENANCE_MISMATCH} 拒绝。</li>
     * </ul>
     *
     * <p>核对的判据只有 {@link HostIndexJarBuilder#verifyProvenance} 一处，本方法不另写一份比较。
     */
    private static void requireVerifiedIndex(Path jar) throws IOException {
        Optional<Map<String, String>> claimed = HostIndexJarBuilder.provenanceIfPresent(jar);
        // 「没有清单」不是放弃，而是这类建源本来就没有指纹可核对（原始客户端 jar），
        // 它由归因行里的 provenance=none 如实说出来。核对整段放进「有清单」那一支，
        // 「守卫 + return」在静态检查里与静默降级长得一样，读的人分不出两者。
        if (claimed.isPresent()) {
            try {
                HostIndexJarBuilder.verifyProvenance(jar);
            } catch (IllegalStateException mismatch) {
                throw new HostIndexProvenanceMismatch(indexMismatchRefusal(jar, claimed.get()), mismatch);
            }
        }
    }

    /** 指纹对不上时的拒绝记录：码 + 期望/实际指纹 + 索引路径 + 类数，四样缺一不可（少了期望值，读日志的人分不清是索引旧还是生成器变了）。 */
    private static LoadRefusal indexMismatchRefusal(Path jar, Map<String, String> claimed) throws IOException {
        String expected = HostIndexJarBuilder.generatorFingerprint();
        String recorded = claimed.getOrDefault("generator.class.sha256", "none");
        String classes = claimed.getOrDefault("source.classes", "?");
        String format = claimed.getOrDefault("format", "none");
        String detail = "generator.class.sha256 期望 " + expected + "，索引里记的是 " + recorded
                + "；index.format 期望 " + HostIndexJarBuilder.INDEX_FORMAT + "，索引里记的是 " + format
                + "；索引文件 " + jar.toAbsolutePath() + "；类数 " + classes
                + "。指纹或格式对不上说明这份索引不是本版生成器按本版判据产出的，"
                + "拿它当基准会把我们的索引缺口读成「模组声明不存在」";
        return Refusals.capabilityGap(
                "host-index",
                "索引 jar 的自证指纹必须与当前生成器一致",
                "CLS-004",
                CapabilityGapCodes.Code.HOST_INDEX_PROVENANCE_MISMATCH.code(),
                jar.getFileName().toString(),
                detail,
                // 核对发生在注册表建起来之前（静态入口，还没有实例可算 coverage），所以这里没有视野可表态。
                // 这条码也没有降级对家：指纹对不上是「这份索引自称过又证明不了」，归因与我们的视野无关。
                ViewEvidence.unknown());
    }

    /**
     * 用产物自带的索引建注册表，并把名字表接上。
     *
     * <p>为什么接在这里而不是让调用方接：索引改成**单键**存同一类之后（一个类只留一条条目），
     * 按另一个命名空间查类的写法只能靠名字表换回规范键。调用方拿到的是「一份索引」，它没有理由知道
     * 这个类的条目是用哪个名字存的，所以这一步必须由建注册表的人做，漏一个调用点就漏一批命中。
     *
     * <p>不是索引的普通 jar（没有名字表）读出来是空表，行为与之前逐字相同。
     */
    private record AliasedIndex(HostClassIndex index, Optional<String> audit) {}

    private static AliasedIndex aliasedIndex(Path jarPath) throws IOException {
        // 来源维度：产物自带垫片类清单时，把这些类重标成 SHIM——它们的成员覆盖是 PARTIAL，
        // 「它没有成员 X」不许当结论。老格式产物没有这张表，读出来是空集合，行为与上一版逐字相同。
        HostClassIndex base = HostClassIndex.ofJar(jarPath)
                .withShimClasses(HostIndexJarBuilder.shimClassesOf(jarPath))
                .withVerifiedShimClasses(HostIndexJarBuilder.verifiedShimClassesOf(jarPath));
        HostTypeAliases aliases = HostTypeAliases.ofJar(jarPath);
        if (aliases.isEmpty()) {
            return new AliasedIndex(base, Optional.empty());
        }
        HostClassIndex.AliasOutcome outcome = base.answeringWithAudit(aliases);
        return new AliasedIndex(outcome.index(), Optional.of(outcome.describe()));
    }

    /**
     * 用产物自带的索引建注册表。
     *
     * <p><b>coverage 由产物自报，不由这条入口硬编码</b>：这一路此前写死 {@link ClassCoverage#INCOMPLETE}，
     * 于是哪怕索引 jar 把「客户端 jar + 版本声明的全部库」都并进去了、生成器指纹也对得上，
     * 判据仍然只能说「我们没证」——「目标类不存在」永远落成我方债（sodium 那 15 个
     * {@code MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT} 就是这么来的）。产物用
     * {@link HostIndexJarBuilder#LIBRARIES_DECLARED} / {@link HostIndexJarBuilder#LIBRARIES_RESOLVED}
     * 自报库清单：两数相等且大于 0 才允许 COMPLETE；旧产物没有这两格，仍按 INCOMPLETE（不许静默升级）。
     */
    public static JarInjectionTargetRegistry fromHostJar(Path jarPath) throws IOException {
        return fromHostJar(jarPath, Optional.empty());
    }

    /**
     * 同上，外加「调用方手上的版本清单」。
     *
     * <p>为什么要两个证人：产物自报的两格证明「生成时并了几个库」，调用方的清单证明「这个版本声明了几个库」。
     * 只有两者**同时**说齐（且产物自报 resolved == declared > 0），COMPLETE 才有依据——单靠产物自报，
     * 一份「生成时就少并了库」的索引会自我认证成完整；单靠调用方清单，一份没并库的索引会被说成完整。
     */
    public static JarInjectionTargetRegistry fromHostJar(
            Path jarPath, Optional<LibraryInventory> declaredByVersionJson) throws IOException {
        requireVerifiedIndex(jarPath);
        AliasedIndex aliased = aliasedIndex(jarPath);
        Optional<Map<String, String>> properties = HostIndexJarBuilder.provenanceIfPresent(jarPath);
        Objects.requireNonNull(declaredByVersionJson, "版本清单（没有就传 Optional.empty）不得为空");
        Optional<LibraryInventory> libraries = properties.flatMap(JarInjectionTargetRegistry::declaredLibraries);
        boolean artifactMerged =
                libraries.filter(each -> each.resolved() > 0 && each.resolved() == each.declared()).isPresent();
        // 调用方清单：`resolved == declared` 才成立（0 条也算——「这一版没有库」是正面事实）。
        // 调用方清单只做**否决**：缺席时以产物自报为准（产物按内容寻址、生成器指纹已校验），
        // 在场但自己没解析齐（resolved < declared）时不许升级——那说明「这个版本要的库我们没全拿到」。
        boolean callerVetoes = declaredByVersionJson
                .filter(each -> each.resolved() != each.declared())
                .isPresent();
        boolean complete = artifactMerged && !callerVetoes;
        Optional<LibraryInventory> recorded = declaredByVersionJson.isPresent() ? declaredByVersionJson : libraries;
        JarInjectionTargetRegistry registry = new JarInjectionTargetRegistry(
                aliased.index(),
                Optional.empty(),
                null,
                null,
                AccessWidenerView.empty(),
                recorded,
                complete ? ClassCoverage.COMPLETE : ClassCoverage.INCOMPLETE,
                new IndexProvenance(
                        complete ? BuildSource.HOST_INDEX_WITH_LIBRARIES : BuildSource.HOST_JAR,
                        provenanceStateOf(jarPath)));
        registry.aliasAudit = aliased.audit();
        return registry;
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
    /** 别名表的落地账；没有别名表时为空。 */
    public Optional<String> aliasAudit() {
        return aliasAudit;
    }

    private JarInjectionTargetRegistry withAliasAudit(String audit) {
        JarInjectionTargetRegistry copy = withIndex(index, projection.orElse(null));
        copy.aliasAudit = Optional.of(audit);
        return copy;
    }

    public static JarInjectionTargetRegistry withIndex(
            HostClassIndex index, HostMemberProjection projection) {
        Objects.requireNonNull(index, "索引不得为空");
        return new JarInjectionTargetRegistry(index, projection);
    }

    /**
     * 生产入口：一份索引条目同时答三个名字（运行期真实名 / intermediary / mojmap），成员级再按投影走。
     *
     * <p>为什么必须三答：命名空间由<b>制品怎么编译</b>决定。45 件语料里 10 件的 mixin 目标一个 mojmap 名都没有，
     * 一件（BadOptimizations）同包里双写 fabric 与 forge 两套目标。只答一套，等于把「制品用另一个命名空间」
     * 判成「模组写错」——那是误杀，而且是最贵的一类。
     *
     * <p>三张表不行：三张表就有三个「查不到」，每一个都会被写成「目标不存在」。这里是一张表加别名，
     * 命中与不命中都只有一个答案。
     */
    public static JarInjectionTargetRegistry answeringEveryName(
            HostClassIndex index, HostMemberProjection projection) {
        Objects.requireNonNull(projection, "投影不得为空");
        return withIndex(index.answering(projection), projection);
    }

    /**
     * 生产入口：三答 + 索引 jar 自带的别名表。
     *
     * <p>为什么只能从产物里读、不能现场重算：别名表是产物的一部分（按内容寻址，与索引同一份 sha），
     * 现场重算要再拿一次 mojmap 映射与 yarn jar，两处版本一错位，「同一份索引」就有了两套别名。
     * 读出来之后与产物自述的 {@code type.alias.rows} 对账，不相等直接抛（见 {@link HostTypeAliases#declaresMismatch()}）。
     *
     * <p>缺这张表的旧产物不报错：读到 0 行，账里写明 {@code mojmap=0 yarn=0 declared=-1/-1}，
     * 于是「查不到」仍有一个可读的原因，而不是悄悄退化成「类不存在」。
     */
    public static JarInjectionTargetRegistry answeringEveryName(
            HostClassIndex index, HostMemberProjection projection, Path indexJar) throws IOException {
        Objects.requireNonNull(index, "索引不得为空");
        Objects.requireNonNull(projection, "投影不得为空");
        Objects.requireNonNull(indexJar, "索引 jar 路径不得为空");
        HostTypeAliases aliases = HostTypeAliases.ofJar(indexJar);
        if (aliases.declaresMismatch()) {
            throw new IllegalStateException(
                    "别名表与产物自述不一致，拒绝用这张表答名字：" + aliases.describe());
        }
        HostClassIndex.AliasOutcome outcome = index.answering(projection).answeringWithAudit(aliases);
        return withIndex(outcome.index(), projection).withAliasAudit(outcome.describe());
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
        return new JarInjectionTargetRegistry(
                HostClassIndex.ofJar(clientJar).inNamespace(naming),
                Optional.empty(),
                null,
                null,
                AccessWidenerView.empty(),
                Optional.empty(),
                ClassCoverage.INCOMPLETE,
                new IndexProvenance(BuildSource.CLIENT_JAR, ProvenanceState.ABSENT));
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
        HostMemberProjection projection = HostMemberProjection.fromMappings(mojmapMappings, intermediaryMappings);
        return new JarInjectionTargetRegistry(
                HostClassIndex.ofJar(clientJar).inNamespace(projection.mojmapMappings()),
                Optional.empty(),
                projection,
                null,
                AccessWidenerView.empty(),
                // 这条入口的参数表里没有「库清单」这一类东西，它从不在能知道库数量的位置上：
                // 报 0 是在说一件我们没被告知的事。空才是诚实的答复，与「类不存在 / 我们看不见它」
                // 是同一组区分（0 只属于「拿到了一张不含库的清单」那一路）。
                Optional.empty(),
                ClassCoverage.INCOMPLETE,
                new IndexProvenance(BuildSource.CLIENT_JAR, ProvenanceState.ABSENT));
    }

    /**
     * 生产入口（真客户端 jar + 库清单）：宿主索引 = 客户端 jar + 版本 json 解析出的 libraries。
     *
     * <p>为什么库要进索引：继承链会经过 {@code io.netty.channel.SimpleChannelInboundHandler} 这类库类型，
     * 不进索引就断在那里，注入目标会被判成「继承推断不支持」——而那明明是一句我们自己的边界。
     * 为什么只进 libraries、不进 JDK：平台类由 {@link PlatformFacts} 按需从运行期 JVM 读，
     * 六千个 JDK 类混进索引会让 {@code classCount} 失去含义。
     *
     * <p>清单只认「一行一个 jar 绝对路径」，由宿主加载器给（它已经在解析版本 json）：
     * 我们不再解析一遍，避免两套判据。
     */
    public static JarInjectionTargetRegistry fromClientJarWithLibraries(
            Path clientJar, Path mojmapMappings, Path intermediaryMappings, Path srgMappings, Path libraryList)
            throws IOException {
        List<HostClassIndex.IndexSource> sources = new java.util.ArrayList<>();
        sources.add(HostClassIndex.IndexSource.host(clientJar));
        List<HostClassIndex.IndexSource> libraries = HostClassIndex.readLibraryList(libraryList);
        sources.addAll(libraries);
        HostMemberProjection projection = HostMemberProjection.fromMappings(mojmapMappings, intermediaryMappings);
        return new JarInjectionTargetRegistry(
                HostClassIndex.ofSources(sources).inNamespace(projection.mojmapMappings()),
                Optional.empty(),
                projection,
                HostSrgMappings.fromTsrg(srgMappings),
                AccessWidenerView.empty(),
                // 这条入口收到的**就是清单本身**：声明数与解析数同源（同一次读入），所以两栏相等。
                Optional.of(new LibraryInventory(libraries.size(), libraries.size())),
                ClassCoverage.COMPLETE,
                new IndexProvenance(
                        BuildSource.CLIENT_JAR_WITH_LIBRARIES,
                        ProvenanceState.PRESENT,
                        Optional.of(sourceDigest(sources))));
    }

    /**
     * 生产入口（装配层用它建「客户端 jar + 版本 json 声明的全部库」这份索引）。
     *
     * <p><b>这一档答不了「完不完整」</b>：它只收到一堆源，收不到「版本清单声明了几条库」这个事实。
     * 于是 coverage 只能是 {@link ClassCoverage#INCOMPLETE}、库条数是未知（{@code libs=?}）——
     * 「我们塞进来几个 jar」不等于「本版本声明了几条库」，拿它俩互相顶替，报表上就分不出
     * 「这一版没有库」与「我们没拿到清单」。要声称完整，用带 {@link LibraryInventory} 的那个重载。
     *
     * @param sources    索引源：第一个必须是客户端 jar（或它的索引 jar），其余是同一份版本 json 声明里解析出的库
     * @param naming     索引换到哪个命名空间
     * @param projection 成员投影；给 {@code null} 表示这条路不做成员级命名空间换算
     */
    public static JarInjectionTargetRegistry fromClientSources(
            List<HostClassIndex.IndexSource> sources,
            HostNameMappings naming,
            HostMemberProjection projection)
            throws IOException {
        return fromClientSources(sources, naming, projection, null);
    }

    /**
     * 生产入口（装配层用它建「客户端 jar + 版本 json 声明的全部库」这份索引）：
     * <b>清单解析过了</b>才允许声称 {@link ClassCoverage#COMPLETE}。
     *
     * <p>凭什么声称完整：调用方把「版本清单声明几条、我们解析出几件」一起交进来，provenance 走 PRESENT
     * 并把源的摘要记进去——「我们看过这些文件」与「本版本确实没有这个类」是同一句话的两半。
     * <b>零条也是完整</b>：版本 json 说这一版没有库，那正是正面证据；「我们没拿到清单」（{@code null}）
     * 与此相反，只能记 INCOMPLETE，且库条数是未知而不是 0。
     *
     * <p>为什么不让调用方自己拼：coverage 是个断言，不是个字段。谁建索引谁就该同时说出它完不完整；
     * 分成两步（先建索引、再补一个 coverage）时，第二步忘了就是「完整」被静默声称，而这种错在报表上看不出来。
     *
     * <p><b>coverage 由这对数推，不由「有没有传清单」推</b>：{@code resolved == declared} 才 COMPLETE；
     * {@code declared=8, resolved=7}（清单里有一件没取到）是真实可达的状态，那时声称完整就是替
     * 「本版本没有这个类」伪造证据。两个数都照存，{@link #libraryInventory()} 因此仍印得出那条缺口。
     *
     * @param sources    索引源：第一个必须是客户端 jar（或它的索引 jar），其余是同一份版本 json 声明里解析出的库
     * @param naming     索引换到哪个命名空间
     * @param projection 成员投影；给 {@code null} 表示这条路不做成员级命名空间换算
     * @param inventory  版本清单那一格：声明几条 + 解析成功几条；{@code null} 表示<b>没拿到清单</b>
     */
    public static JarInjectionTargetRegistry fromClientSources(
            List<HostClassIndex.IndexSource> sources,
            HostNameMappings naming,
            HostMemberProjection projection,
            LibraryInventory inventory)
            throws IOException {
        Objects.requireNonNull(sources, "索引源不得为空");
        if (sources.isEmpty()) {
            throw new IllegalArgumentException("索引源不得为空");
        }
        HostClassIndex index = HostClassIndex.ofSources(sources).inNamespace(naming);
        // 覆盖度从证据算，不从「走了这条工厂」推：只有客户端 jar、没有库清单时，索引里缺的类可能是
        // 「库里有而我们没并」——那时说 COMPLETE 就是把我们的视野缺口判成模组没有这个类。
        Optional<String> digest = Optional.of(sourceDigest(sources));
        if (inventory == null) {
            // 没拿到清单：源是我们真读过的（provenance 照实说 present），但「本版本还有没有别的库」
            // 我们答不上来。这一档只翻 coverage 与库条数，不冒充「这一版没有库」。
            return new JarInjectionTargetRegistry(
                    index,
                    Optional.empty(),
                    projection,
                    null,
                    AccessWidenerView.empty(),
                    Optional.empty(),
                    ClassCoverage.INCOMPLETE,
                    new IndexProvenance(
                            sources.size() > 1 ? BuildSource.CLIENT_JAR_WITH_LIBRARIES : BuildSource.CLIENT_JAR,
                            ProvenanceState.PRESENT,
                            digest));
        }
        // coverage 由数据推，不由「有没有传 inventory」推：declared=8 / resolved=7 是真实可达的状态
        // （清单里有一件没取到），那时声称 COMPLETE 就等于替「本版本没有这个类」伪造证据。
        ClassCoverage claim =
                inventory.resolved() == inventory.declared() ? ClassCoverage.COMPLETE : ClassCoverage.INCOMPLETE;
        return new JarInjectionTargetRegistry(
                index,
                Optional.empty(),
                projection,
                null,
                AccessWidenerView.empty(),
                Optional.of(inventory),
                claim,
                new IndexProvenance(
                        // 一条库都没有时，建源就是客户端 jar 本身：`source=client-jar+libraries` 会让人以为
                        // 索引里有库条目，而它一条都没有。
                        inventory.resolved() > 0 ? BuildSource.CLIENT_JAR_WITH_LIBRARIES : BuildSource.CLIENT_JAR,
                        ProvenanceState.PRESENT,
                        digest));
    }

    public static JarInjectionTargetRegistry fromClassesDirectory(Path classesRoot) throws IOException {
        return new JarInjectionTargetRegistry(
                HostClassIndex.ofClassesDirectory(classesRoot),
                Optional.empty(),
                null,
                null,
                AccessWidenerView.empty(),
                Optional.empty(),
                ClassCoverage.UNKNOWN,
                new IndexProvenance(BuildSource.CLASSES_DIRECTORY, ProvenanceState.ABSENT));
    }

    /**
     * 索引里的类数量（宿主 jar + 纳入的 libraries；不含按需从运行期 JVM 读的平台类）。
     *
     * <p>给宿主加载器打 `indexed=N` 那一行用：调用方要的是一个数，不是我的内部字段。
     * 这个数和 {@code HostClassIndex.classCount()} 一致，且因为平台类不进索引，它始终是「宿主字节码的规模」。
     */
    public int size() {
        return index.classCount();
    }

    /** 这份注册表带不带投影；不带时 {@link #resolve} 的行为与投影出现之前逐字相同。 */
    public boolean hasProjection() {
        return projection.isPresent();
    }

    /**
     * 本次加载里「因为没有成员投影而无从判定」的成员目标数。
     *
     * <p>制品级缺口就是给它报数的：一条说清 N 个目标无从判定，而不是逐条升成 N 条拒绝——
     * N 条会把「我们少了一整列视野」报成 N 个模组目标落空，数字上看起来像模组坏了很多处。
     */
    public int unjudgedMemberCount() {
        return unjudgedMembers.size();
    }

    /**
     * 制品级缺口：投影缺席时，成员的「查不到」不许记成模组缺陷，也不许逐条升成拒绝。
     *
     * <p>投影在场、或本次没有任何这类目标时返回空——这一条只在两种情形同时成立时才有话可说：
     * 索引里的成员名与我们手里的名字不是同一套拼写，而我们没有换名表。
     *
     * @param subject 制品的标识（制品文件名或 modId），这条缺口只写一次、挂在这个制品上
     */
    public Optional<LoadRefusal> unresolvedProjectionRefusal(String subject) {
        if (unjudgedMembers.isEmpty()) {
            return Optional.empty();
        }
        List<String> sample = unjudgedMembers.stream().limit(10).toList();
        String listed = String.join("、", sample)
                + (unjudgedMembers.size() > sample.size() ? " …（共 " + unjudgedMembers.size() + " 个）" : "");
        return Optional.of(Refusals.capabilityGap(
                COMPONENT,
                INVARIANT,
                CLAUSE,
                CapabilityGapCodes.Code.MIXIN_TARGET_COVERAGE_UNPROVEN.code(),
                subject,
                "本次没有可用的成员投影（索引覆盖 " + index.classCount() + " 个类，成员名换不到索引的拼写里），"
                        + unjudgedMembers.size() + " 个成员目标无从判定: " + listed
                        + "；这不是它们不存在，是我们的视野不足，归我方债",
                // 缺的是投影表，不是命名空间：视野在这里有确定的名字可以点出来，所以是 INCOMPLETE（点得出缺什么），
                // 不是 UNKNOWN（连缺什么都说不出来）。
                viewOf(ViewEvidence.Completeness.INCOMPLETE)));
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
        // 目标类名先换到索引的命名空间：换一次名之后，继承链、成员文本、全部既有判据都在同一套名字里工作。
        // 不换的后果是「索引里没有这个类」去冒充「这个类不存在」——假缺口的第二种形态。
        String className = intoIndexNamespace(requireText(targetClass, "targetClass").replace('/', '.'));
        String memberText = requireText(member, "member");
        Objects.requireNonNull(namespace, "成员命名空间不得为空");

        // SRG 名先翻成宿主命名空间的名字：Forge 侧 refmap 产出的就是这一套。
        String srgCandidate = memberText;
        List<String> srgMatches =
                srgNames.map(names -> names.officialCandidates(className, srgCandidate)).orElse(List.of());
        if (srgMatches.size() > 1) {
            return resolveSrgCandidates(className, memberText, srgMatches, namespace);
        }
        if (srgMatches.isEmpty() && HostSrgMappings.looksSrg(memberText)) {
            return unresolved(refuseSrgNotMapped(className, memberText));
        }
        memberText = srgMatches.isEmpty() ? memberText : srgMatches.get(0);

        Optional<Resolution> projected = projectedResolution(className, memberText);
        if (projected.isPresent()) {
            if (projected.get() instanceof Resolution.Resolved resolved) {
                // 投影命中也是一条命中：访问位取真实声明处，自证行与本地命中同一种写法。
                noteHits(new MemberHits.Fetched(
                        className, memberText, List.of(hitOf(resolved.member(), resolved.declaredBy()))));
            }
            return projected.get();
        }
        // 投影给过拒绝理由就留着：形态判定只能回答「这串写法成不成立」，
        // 回答不了「宿主里有没有」。把投影的结论丢掉、改说「语法不成立」，
        // 就是把「我们没索引到这个类/成员」说成「模组写坏了」——c2me 那 63 条字段选择器就是这么被误判的。
        Optional<HostMemberProjection.Resolution.Unresolved> projectedRefusal =
                projectedRefusal(className, memberText);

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
                    // 只有描述符、没有名字：这是「缺少方法名」，不是构造器。
                    // 上游的构造器目标是**明写** <init> 的（refmap 也写 <init>），把 "(I)V" 当成构造器，
                    // 等于我们替模组推断了一个它没写的名字——那种推断正是本文件到处在避免的东西。
                    return unresolved(refuseMemberShape(className, memberText, "缺少方法名"));
                }
                if (projectedRefusal.isPresent()) {
                    // 分类器说不认识这个形态，但投影已经在宿主字节码里查过了——那才是真结论。
                    return unresolved(refuseProjectedMember(className, memberText, projectedRefusal.get()));
                }
                return unresolved(refuseMemberShape(className, memberText, "选择器语法不成立，既不是 name(descriptor) 也不是裸名"));
            }
            parsed = new SelectorResolver.Parsed.Descriptorless(shell.get());
        }
        if (parsed instanceof SelectorResolver.Parsed.ExplicitField field) {
            // 字段选择器：名字与描述符都齐了，形态这一关成立，剩下的问题只可能是「索引里有没有」——
            // 所以这里必须**真的去查字段**，不能直接下否定结论。
            if (projectedRefusal.isPresent()) {
                return unresolved(refuseProjectedMember(className, memberText, projectedRefusal.get()));
            }
            return resolveField(className, memberText);
        }
        if (parsed instanceof SelectorResolver.Parsed.Regex regex) {
            return unresolved(refuseRegexUnsupported(className, memberText, regex.pattern()));
        }
        if (parsed instanceof SelectorResolver.Parsed.Wildcard wildcard) {
            return resolveWildcard(className, wildcard.selector(), wildcard.quantifier());
        }
        if (parsed instanceof SelectorResolver.Parsed.Qualified qualified) {
            if (qualified.member().isBlank()) {
                return unresolved(refuseMemberShape(className, memberText, "只有声明者前缀、没有成员名"));
            }
            // 前缀是更强的主张：成员声明在 owner 上。查找范围随之收窄到那个类型，而不是丢掉前缀。
            // 留痕：两种前缀写法语义相同但来源不同，台账里必须能看出这次用的是哪一种。
            qualifierForms.add("MIXIN_TARGET_QUALIFIER_FORM target=" + className + "#" + memberText
                    + " form=" + qualified.form().name().toLowerCase(java.util.Locale.ROOT)
                    + " owner=" + qualified.owner() + " member=" + qualified.member());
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

        if (factsOf(className).isEmpty()) {
            return unresolved(refuseClassUnresolved(className, memberText));
        }
        // 整条链（含接口、传递）先找**逐字符相同**的成员。同名不同描述符只是线索，
        // 不能先于继承链就当作「真实签名的否定证据」：那个签名可能就声明在父类上。
        // 描述符里的类型名可能仍在另一套命名空间里（真实制品大量如此：类名已经翻过、描述符没翻）。
        // 只按原文比对会把它判成「描述符不一致」，而那句话在这里是与事实相反的结论。
        Set<String> wanted = memberTextVariants(memberText);
        ChainWalk walk = walkChain(
                className,
                wanted::contains,
                text -> text.startsWith(methodName + "("));
        noteHits(hitView(className, memberText, walk, wanted));
        for (String variant : wanted) {
            if (walk.declarers().containsKey(variant)) {
                return new Resolution.Resolved(className, variant, walk.declarers().get(variant));
            }
        }
        if (!walk.broken().isEmpty()) {
            return unresolved(refuseHierarchyIncomplete(className, memberText, walk));
        }
        if (!walk.sameName().isEmpty()) {
            return unresolved(refuseSignatureMismatch(className, memberText, walk.sameName()));
        }
        return concludeMemberAbsent(className, memberText, walk.explored(), factsAt(className));
    }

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

    /** 通配展开连同继承链遍历的事实一起带出——零命中时要靠它说清我们探了哪儿、断在谁身上。 */
    private PrefixExpansion expandPrefix(String targetClass, String pattern) {
        String className = intoIndexNamespace(requireText(targetClass, "targetClass").replace('/', '.'));
        String prefix = wildcardPrefix(requireText(pattern, "pattern"));
        // 前缀为空是裸量词（* / +）的合法取值：上游语义是「全部方法」，不是「没有方法」。
        ChainWalk walk = walkChain(
                className,
                member -> prefix.isEmpty() || member.startsWith(prefix + "("),
                member -> false);
        List<Resolution.Resolved> matches = new java.util.ArrayList<>();
        for (Map.Entry<String, String> entry : walk.declarers().entrySet()) {
            matches.add(new Resolution.Resolved(className, entry.getKey(), entry.getValue()));
        }
        return new PrefixExpansion(List.copyOf(matches), walk);
    }

    /** 通配展开的结果：命中集合 + 那一趟继承链遍历的全部事实。 */
    private record PrefixExpansion(List<Resolution.Resolved> matches, ChainWalk walk) {}

    /**
     * 单值入口遇到通配时的去向：恰好一个就当成单值解析，其余两档各自明说。
     *
     * <p>多于一个不能伪装成「歧义」——歧义是「缺描述符无法定夺」，而通配的多个落点是确定要全应用的；
     * 也不能伪装成「畸形」，模组没写错。这是一条我们的未承载，所以给专门的码，并把全部落点列在理由里，
     * 让调用方立刻能改用 {@link #resolvePrefix} 拿到集合。
     */
    private Resolution resolveWildcard(
            String className, String memberText, SelectorResolver.Quantifier quantifier) {
        PrefixExpansion expansion = expandPrefix(className, memberText);
        List<Resolution.Resolved> matches = expansion.matches();
        noteHits(bareHitView(className, memberText, expansion.walk()));
        if (matches.size() == 1) {
            return matches.get(0);
        }
        if (matches.isEmpty()) {
            if (!expansion.walk().broken().isEmpty()) {
                return unresolved(refuseHierarchyIncomplete(className, memberText, expansion.walk()));
            }
            return concludeMemberAbsent(className, memberText, expansion.walk().explored(), factsAt(className));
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
                "通配选择器 \"" + memberText + "\"（量词 " + quantifier.marker() + "，"
                        + (quantifier == SelectorResolver.Quantifier.PLUS ? "至少一个匹配" : "全部匹配")
                        + "）在 " + className + " 上命中 " + matches.size()
                        + " 个方法: " + describe(names)
                        + "；Mixin 语义要求全部应用，单值解析入口表达不了多个落点——"
                        + "这是我们没实现（不是模组写错，也不是歧义），调用方改用 resolvePrefix 取集合",
                // 这里与视野无关：命中是数出来的（names 就在上面），缺的是「多值入口」。带整命名空间视野是如实陈述，
                // 不是给这条码降级找理由——它没有降级对家。
                viewForNamespace()));
    }

    /** 通配前缀：末尾的量词字符去掉，遇到不认识的形态就按整串当前缀（不猜）。 */
    private static String wildcardPrefix(String pattern) {
        String text = pattern.trim();
        if (text.endsWith("*") || text.endsWith("+")) {
            return text.substring(0, text.length() - 1).trim();
        }
        return text;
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
    private Resolution resolveBareName(String className, String memberText, Namespace namespace) {
        if (CONSTRUCTOR.equals(memberText) || STATIC_INITIALIZER.equals(memberText)) {
            // 走到这里的是裸名路径上的初始化器：与选择器的 Descriptorless 分支同一套解析，不许退回「范围不支持」。
            return resolveInitializer(
                    className, memberText, CONSTRUCTOR.equals(memberText) ? null : "()V");
        }
        if (factsOf(className).isEmpty()) {
            // 目标类自己不在索引里，是「我们没这个类」，不是「继承链探不到」。
            // 两种混在一起会让读日志的人先去查继承推断，方向从一开始就错了。
            return unresolved(refuseClassUnresolved(className, memberText));
        }
        ChainWalk walk = walkChain(
                className,
                member -> isNamed(member, memberText, namespace),
                member -> false);
        noteHits(bareHitView(className, memberText, walk));
        if (walk.declarers().size() == 1) {
            Map.Entry<String, String> only = walk.declarers().entrySet().iterator().next();
            return new Resolution.Resolved(className, only.getKey(), only.getValue());
        }
        if (walk.declarers().size() > 1) {
            Set<String> candidates = new TreeSet<>();
            walk.declarers().forEach((member, declaring) -> candidates.add(member + " @" + declaring));
            if (!walk.broken().isEmpty()) {
                // 链上有类型没索引到：候选之间的连带关系确认不了，这时连「第一条」都取不了。
                return unresolved(refuseBareNameAmbiguous(className, memberText, candidates));
            }
            if (spansBothKinds(walk.declarers().keySet())) {
                // 同一个名字既是方法又是字段：上游的「取第一条」只针对**同名重载**（都是方法），
                // 跨命名空间的同名不是重载。`@Inject(method=)` 只能是方法、`@Shadow` 只能是字段，
                // 拿 ANY 来问的时候我们并不知道调用方要哪种，替它挑一个等于替它决定语义。
                return unresolved(refuseBareNameAmbiguous(className, memberText, candidates));
            }
            return chooseFirst(className, memberText, walk.declarers());
        }
        if (!walk.broken().isEmpty()) {
            return unresolved(refuseHierarchyIncomplete(className, memberText, walk));
        }
        // 裸名（成员选择器只写名字，Mixin 上游允许）：唯一命中即定，多义列候选，一处都没命中才谈得上不存在。
        // 零命中不判 MALFORMED——那是语法真坏的串（"tick(" / "tick()Vx"）才用的码。
        return concludeMemberAbsent(className, memberText, walk.explored(), factsAt(className));
    }

    /**
     * 候选里方法与字段同名并存。判据看的是成员文本自己的形态（{@code name(} / {@code name:}），
     * 不看命名空间参数——正因为命名空间是 ANY 才会走到这里。
     */
    private static boolean spansBothKinds(Set<String> members) {
        boolean method = false;
        boolean field = false;
        for (String member : members) {
            method |= member.indexOf('(') >= 0;
            field |= member.indexOf(':') >= 0;
        }
        return method && field;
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
     * 上游 Mixin 0.8.5 的口径：**取第一条，其余不注入，且不报错**。
     *
     * <p>源码依据：{@code Quantifier.DEFAULT = new Quantifier(0, -1)}，{@code getClampedMax()} 把负数夹成
     * <b>1</b>；{@code MemberInfo.matches} 在没有描述符时「名字全等即 {@code EXACT_MATCH}」；
     * {@code InjectionInfo.findRootTargets} 里 {@code if (matchCount >= maxCount) break scan;} 到第一条就停，
     * 而 {@code getMinMatchCount()} 是 0，所以不抛。也就是说上游既不看重载先后之后的候选，也不报错。
     *
     * <p>次序：先「声明在目标类自己身上」的（上游只扫目标类的 {@code methods}），再按成员文本升序。
     * <b>字节码声明顺序没有保留在索引里</b>——当同一层有多个候选时我们按确定性顺序取，差异写进
     * {@link Choice} 行（{@code order=index-text-ascending}）而不是藏着。
     *
     * <p>这不是拒绝，所以不进拒绝码表；观测码 {@code MIXIN_TARGET_FIRST_CANDIDATE_CHOSEN}。
     */
    private Resolution chooseFirst(String className, String memberText, Map<String, String> declarers) {
        List<Map.Entry<String, String>> ordered = new ArrayList<>(declarers.entrySet());
        ordered.sort(Comparator
                .comparing((Map.Entry<String, String> entry) -> entry.getValue().equals(className) ? 0 : 1)
                .thenComparing(Map.Entry::getKey));
        Map.Entry<String, String> chosen = ordered.get(0);
        List<String> skipped = new ArrayList<>();
        List<String> expanded = new ArrayList<>();
        for (int index = 0; index < ordered.size(); index++) {
            String member = ordered.get(index).getKey();
            // expanded 存的是**成员文本**（name+descriptor），skipped 才带声明者：
            // 「展开成几处注入」用的是成员文本，声明者只是让人看清它在哪一层声明。
            expanded.add(member);
            if (index > 0) {
                skipped.add(member + " @" + ordered.get(index).getValue());
            }
        }
        choices.add(new Choice(
                className + "#" + memberText,
                chosen.getKey() + " @" + chosen.getValue(),
                skipped,
                ordered.size(),
                expanded));
        if (ordered.size() < 2) {
            return new Resolution.Resolved(className, chosen.getKey(), chosen.getValue());
        }
        // 裸名多命中不是我们该替上游拍板的事：契约给的是「命中了几条、分别是谁」，选择权在注入层。
        // 唯一的映射是既有的 hitsOf（取数原语）；declaredBy 是我们的内部出处，不进契约。
        List<Resolution.Member> matches = new ArrayList<>(ordered.size());
        for (Hit hit : hitsOf(declarers)) {
            matches.add(new Resolution.Member(hit.name(), hit.descriptor(), hit.access()));
        }
        return new Resolution.Multiple(className, memberText, matches);
    }

    private Set<String> factsAt(String className) {
        return factsOf(className).map(HostClassIndex.ClassFacts::methods).orElseGet(TreeSet::new);
    }

    /**
     * 裸名多候选、且**继承链没探全**时的拒绝。
     *
     * <p>语义已收窄：多候选本身**不再是**这里的触发条件——那一种是 {@link Resolution.Multiple}（全部命中、
     * 全部交给注入层）。这里只剩下「候选之间的连带关系确认不了」这一种形态：继承链上有类型没被索引，
     * 取哪一个是猜的，所以不取。
     */
    private LoadRefusal refuseBareNameAmbiguous(String className, String member, Set<String> candidates) {
        return Refusals.capabilityGap(
                COMPONENT,
                INVARIANT,
                CLAUSE,
                CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_AMBIGUOUS.code(),
                className + "#" + member,
                "只有成员名的目标 \"" + member + "\" 在 " + className + " 的继承链上对应 " + candidates.size()
                        + " 个成员: " + describe(candidates)
                        + "；缺描述符无法唯一确定落点，拒绝而不是取第一个——注错重载比注入失败更糟",
                // 触发条件就是继承链上有类型没被索引（取哪一个是猜的），所以视野确实是 INCOMPLETE，且点得出断在哪。
                viewOf(ViewEvidence.Completeness.INCOMPLETE));
    }

    public HostClassIndex index() {
        return index;
    }

    /**
     * 一次加载里裸名多候选的次序账（{@code chosen} 是兼容字段，判决是 {@link Resolution.Multiple}）。
     *
     * <p>消费者（L4 的注入台账 / L5 的启动摘要）负责把 {@link #choiceLines()} 原样印出来——
     * 这一栏的意义是「这次请求命中了哪几条、按什么次序」，玩家与模组作者都能看见；把它藏起来正是
     * 项目口径里最贵的那类错。
     */
    public List<Choice> choices() {
        return List.copyOf(choices);
    }

    /** 观测行：{@code MIXIN_TARGET_FIRST_CANDIDATE_CHOSEN target=<t>#<m> chosen=<name+desc> skipped=N}。 */
    /** 声明者前缀写法的台账行（见 {@link #qualifierForms}）。 */
    public List<String> qualifierFormLines() {
        return List.copyOf(qualifierForms);
    }

    public List<String> choiceLines() {
        List<String> lines = new ArrayList<>();
        for (Choice choice : choices) {
            lines.add("MIXIN_TARGET_FIRST_CANDIDATE_CHOSEN target=" + choice.target()
                    + " candidates=" + choice.candidates()
                    + " chosen=" + choice.chosen()
                    + " order=index-text-ascending"
                    + " expanded=" + choice.expandCount()
                    + " members=" + String.join("; ", choice.expanded())
                    + " skipped=" + choice.skipped().size()
                    + (choice.skipped().isEmpty() ? "" : " (" + String.join("; ", choice.skipped()) + ")"));
        }
        return lines;
    }

    /**
     * 上游替我们选的那一条，以及它没注入的其余候选。
     *
     * <p>{@code skipped} 写的是 {@code name+descriptor @声明类}：只有名字+描述符才是定位键，
     * 单写名字或单写描述符都会让人以为「同一个成员」。
     */
    public record Choice(String target, String chosen, List<String> skipped, int candidates, List<String> expanded) {

        public Choice {
            Objects.requireNonNull(target, "目标不得为空");
            Objects.requireNonNull(chosen, "选中的成员不得为空");
            skipped = List.copyOf(skipped);
            expanded = List.copyOf(expanded);
        }

        /**
         * 这条选择要展开成几处注入。
         *
         * <p><b>静态计划与实际注入必须报同一个数</b>：上游在裸名多候选时按 {@code Quantifier.DEFAULT}
         * 取第一条即停，而 L4 真写字节码那侧是<b>全部展开</b>（探针 {@code @Inject(method="tick")} 对两个重载
         * {@code applied=2}）。计划只报一个插槽、实际注入 N 处，就是自述与事实不一致。
         * 本字段给出 N 与全部成员文本，由计划装配方逐条展开——{@link #chosen()} 保留第一条只为向后兼容。
         */
        public int expandCount() {
            return expanded.size();
        }
    }

    /**
     * 「同名成员」这一档：一次查询要么取到了成员表（命中数可以是 0），要么根本没取到。
     *
     * <p>为什么必须是两种结局、不许都用空列表表达：<b>空列表是事实</b>（宿主里确实没有同名成员），
     * <b>没取到是视野</b>（这个类不在索引里、继承链断了、这一档答不了这种形态）。合成一个空列表，
     * 下游只能把「我们没看见」当成「它不存在」——那是本项目最贵的一类误判。
     * 所以 {@link NotFetched} 的自证行印 {@code matches=?}，只有 {@link Fetched} 才印 {@code matches=N}，
     * 而 {@code N=0} 照样印出来。
     */
    public sealed interface MemberHits permits MemberHits.Fetched, MemberHits.NotFetched {

        /** 目标类（索引命名空间里的写法）。 */
        String target();

        /** 请求原文（裸名或 name+descriptor）：自证行印这一串，读的人才看得出问的是哪一条。 */
        String requested();

        /** 自证行：{@code target=<类>#<请求> matches=N|? members=[…]}。 */
        String line();

        /** 取到了成员表：{@code members} 是过滤后的命中，{@code matches()==0} 也是一个事实。 */
        record Fetched(String target, String requested, List<Hit> members) implements MemberHits {

            public Fetched {
                Objects.requireNonNull(target, "target");
                Objects.requireNonNull(requested, "requested");
                members = List.copyOf(members);
            }

            /** 命中条数：带描述符的请求最多 1，裸名可以更多，0 也照数。 */
            public int matches() {
                return members.size();
            }

            @Override
            public String line() {
                StringBuilder rendered = new StringBuilder();
                for (Hit hit : members) {
                    if (rendered.length() > 0) {
                        rendered.append(", ");
                    }
                    rendered.append(hit.text()).append(" access=").append(hit.accessText());
                }
                return "MIXIN_TARGET_MATCHES target=" + target + "#" + requested
                        + " matches=" + members.size() + " members=[" + rendered + "]";
            }
        }

        /** 没取到成员表：{@code reason} 写清卡在哪一步。这一档<b>不许</b>印 {@code matches=0}。 */
        record NotFetched(String target, String requested, String reason) implements MemberHits {

            public NotFetched {
                Objects.requireNonNull(target, "target");
                Objects.requireNonNull(requested, "requested");
                Objects.requireNonNull(reason, "reason");
            }

            @Override
            public String line() {
                return "MIXIN_TARGET_MATCHES target=" + target + "#" + requested
                        + " matches=? members=[] unavailable=" + reason;
            }
        }
    }

    /**
     * 一个命中：{@code name + descriptor + access}，外加真实声明者。
     *
     * <p>{@code access} 是 {@code Integer} 而不是 {@code int}：这份索引可能没有访问位（只装了名字事实的
     * 构造），那时「没取到」与「取到 0」是两件事——印 {@code access=?}，不印 {@code access=0x0}。
     */
    public record Hit(String name, String descriptor, Integer access, String declaredBy) {

        /** 成员文本：方法 {@code name(desc)}，字段 {@code name:desc}（描述符里不含那个冒号）。 */
        public String text() {
            return descriptor.startsWith("(") ? name + descriptor : name + ":" + descriptor;
        }

        /** 访问位的日志写法；没取到印 {@code ?}。 */
        public String accessText() {
            return access == null ? "?" : "0x" + Integer.toHexString(access);
        }
    }

    /**
     * 命中列表的固定次序：<b>描述符升序，访问位次键</b>，两者相等时按声明者定序。
     *
     * <p>次序不是风格问题：多命中要被抓成计划里的多个注入点，顺序一变注入点的位置就变，
     * 同一份制品在两次运行里会得到两份不同的字节码。声明者只在前两键相等时用到（同一描述符在不同层
     * 各声明一次），它不参与主序。
     */
    private static final Comparator<Hit> HIT_ORDER = Comparator.comparing(Hit::descriptor)
            .thenComparing(hit -> hit.access() == null ? Integer.valueOf(Integer.MAX_VALUE) : hit.access())
            .thenComparing(Hit::declaredBy);

    /**
     * 「同名成员」查询：把这个请求在宿主继承链上对上的成员<b>全部</b>给出来，每一项带描述符与访问位。
     *
     * <p>两条口径写死在这里：
     * <ol>
     *   <li><b>带描述符的请求按描述符过滤，只剩一条</b>（{@code matches=1} 是常态）；只有裸名才给全部
     *       同名成员——裸名本来就没有描述符可供取舍；</li>
     *   <li>次序按 {@link #HIT_ORDER}：描述符升序，访问位次键。</li>
     * </ol>
     *
     * <p>这一档<b>不改解析结论</b>：{@link #resolveIn} 仍按上游口径取第一条并记 {@link Choice}。
     * 两者回答的是不同问题——「能落到几处」与「这一次落在哪一处」。
     */
    public MemberHits hitsIn(String targetClass, String member) {
        String className = intoIndexNamespace(requireText(targetClass, "targetClass").replace('/', '.'));
        String request = requireText(member, "member");
        // SRG 名先在注册表侧换算：与 resolveIn 同一处判据。多候选 / 未映射都是「没取到」，不许报成 matches=0。
        List<String> srgMatches =
                srgNames.map(names -> names.officialCandidates(className, request)).orElse(List.of());
        if (srgMatches.size() > 1) {
            return noteHits(new MemberHits.NotFetched(
                    className,
                    request,
                    "SRG 名对应 " + srgMatches.size() + " 个成员: " + String.join("、", srgMatches)
                            + "；换算不成一个名字，这一格无从判定"));
        }
        if (srgMatches.isEmpty() && HostSrgMappings.looksSrg(request)) {
            return noteHits(new MemberHits.NotFetched(
                    className,
                    request,
                    "SRG 表里没有 " + className + " 的这条对照（表覆盖 "
                            + srgNames.map(HostSrgMappings::classCount).orElse(0) + " 个类）：是表没覆盖到，不是宿主里没有"));
        }
        String memberText = srgMatches.isEmpty() ? request : srgMatches.get(0);

        if (factsOf(className).isEmpty()) {
            return noteHits(new MemberHits.NotFetched(
                    className,
                    request,
                    "宿主索引里没有类 " + className + "（索引共 " + index.classCount() + " 个类）"));
        }

        Optional<String> bare = descriptorlessShell(memberText);
        if (bare.isPresent()) {
            ChainWalk walk = walkChain(
                    className,
                    candidate -> isNamed(candidate, bare.get(), Namespace.ANY),
                    candidate -> false);
            if (walk.declarers().isEmpty() && unjudgedForLackOfProjection(className, memberText)) {
                return noteHits(new MemberHits.NotFetched(
                        className,
                        request,
                        "本次没有成员投影，而这个名字的拼写风格与索引不同：这一格无从判定（不是它不存在）"));
            }
            return noteHits(bareHitView(className, request, walk));
        }

        int paren = memberText.indexOf('(');
        if (paren > 0 || memberText.indexOf(':') > 0) {
            String name = memberNameOf(memberText);
            Set<String> wanted = memberTextVariants(memberText);
            ChainWalk walk = walkChain(className, wanted::contains, candidate -> candidate.startsWith(name + "("));
            if (walk.declarers().isEmpty() && unjudgedForLackOfProjection(className, memberText)) {
                return noteHits(new MemberHits.NotFetched(
                        className,
                        request,
                        "本次没有成员投影，描述符换算不到索引的拼写里：这一格无从判定（不是它不存在）"));
            }
            return noteHits(hitView(className, request, walk, wanted));
        }

        return noteHits(new MemberHits.NotFetched(
                className,
                request,
                "这一档只回答裸名与 name+descriptor 两种形态；\"" + memberText + "\" 是别的形态，不在这里猜"));
    }

    /** 已经产出的「同名成员」自证行，按产生顺序。消费方（注入台账 / 启动摘要）原样印；零命中的行也在里面。 */
    public List<String> hitLines() {
        return List.copyOf(hitLines);
    }

    /**
     * 一次走链之后的命中视图：原文优先的那一条命中 → 空列表；链走不全 → 「没取到」。
     *
     * <p>「带描述符的请求只剩一条」正是这里的循环：{@code wanted} 的次序就是原文优先，
     * 命中第一条就停——与 {@link #resolveIn} 取第一条同一条判据，不另写一份。
     */
    private MemberHits hitView(String className, String request, ChainWalk walk, Set<String> wanted) {
        for (String variant : wanted) {
            if (walk.declarers().containsKey(variant)) {
                return new MemberHits.Fetched(
                        className, request, hitsOf(Map.of(variant, walk.declarers().get(variant))));
            }
        }
        if (!walk.broken().isEmpty()) {
            return new MemberHits.NotFetched(
                    className, request, "继承链上有未索引的类型: " + describeBroken(walk.broken()));
        }
        return new MemberHits.Fetched(className, request, List.of());
    }

    /** 裸名路径的命中视图：所有同名成员；一个都没对上且链走不全时是「没取到」。 */
    private MemberHits bareHitView(String className, String request, ChainWalk walk) {
        if (walk.declarers().isEmpty() && !walk.broken().isEmpty()) {
            return new MemberHits.NotFetched(
                    className, request, "继承链上有未索引的类型: " + describeBroken(walk.broken()));
        }
        return new MemberHits.Fetched(className, request, hitsOf(walk.declarers()));
    }

    /** 把「成员文本 → 声明者」逐条变成命中（带访问位），按 {@link #HIT_ORDER} 定序。 */
    private List<Hit> hitsOf(Map<String, String> declarers) {
        List<Hit> hits = new ArrayList<>(declarers.size());
        for (Map.Entry<String, String> entry : declarers.entrySet()) {
            hits.add(hitOf(entry.getKey(), entry.getValue()));
        }
        hits.sort(HIT_ORDER);
        return List.copyOf(hits);
    }

    private Hit hitOf(String memberText, String declaredBy) {
        return new Hit(
                memberNameOf(memberText),
                memberDescriptorOf(memberText),
                accessAt(declaredBy, memberText),
                declaredBy);
    }

    /** 声明处的访问位；这份索引没有访问位时返回 {@code null}（「没取到」不是 0）。 */
    private Integer accessAt(String declaringClass, String memberText) {
        return factsOf(declaringClass)
                .map(facts -> memberText.indexOf('(') >= 0
                        ? facts.methodAccess().get(memberText)
                        : facts.fieldAccess().get(memberText))
                .orElse(null);
    }

    private MemberHits noteHits(MemberHits hits) {
        hitLines.add(hits.line());
        return hits;
    }

    /** 断在哪些类型上、各在第几层：一条「继承不支持」要能直接指到该去查索引还是查映射表。 */
    private static String describeBroken(Map<String, Integer> broken) {
        List<String> listed = new ArrayList<>();
        broken.forEach((type, level) -> listed.add(type + "(第" + level + "层)"));
        return String.join("、", listed);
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
                if (candidate instanceof HostMemberProjection.Resolution.Multiple multiple) {
                    // 投影侧的裸名多命中与直查同一条语义：全部命中、全部交出去，不在这里挑。
                    List<Hit> hits = new ArrayList<>(multiple.matches().size());
                    List<Resolution.Member> matches = new ArrayList<>(multiple.matches().size());
                    for (HostMemberProjection.Resolution.Resolved resolved : multiple.matches()) {
                        Hit hit = hitOf(resolved.member(), resolved.declaredBy());
                        hits.add(hit);
                        matches.add(new Resolution.Member(hit.name(), hit.descriptor(), hit.access()));
                    }
                    noteHits(new MemberHits.Fetched(className, memberText, hits));
                    return Optional.of(new Resolution.Multiple(className, memberText, matches));
                }
            }
            return Optional.empty();
        });
    }

    private static Resolution unresolved(LoadRefusal refusal) {
        return new Resolution.Unresolved(refusal);
    }

    private LoadRefusal refuseClassUnresolved(String className, String member) {
        if (projection.isEmpty()
                && LoadedHostClasses.isMinecraftName(className)
                && !LoadedHostClasses.isIntermediaryClassName(className)) {
            // 官方名 + 没有 mojmap↔intermediary 投影：我们连「它在不在」都判不了。
            // 记成 CLASS_UNRESOLVED 会把「我们少了一整张投影表」说成「模组指向的类不存在」——归因翻向模组，最贵的一类。
            return Refusals.capabilityGap(
                    COMPONENT,
                    INVARIANT,
                    CLAUSE,
                    CapabilityGapCodes.Code.MIXIN_TARGET_NAME_NOT_PROJECTED.code(),
                    className + "#" + member,
                    "目标写的是官方名 " + className + "，而本次索引是 intermediary 命名且没有 mojmap↔intermediary"
                            + " 投影可查（索引共 " + index.classCount() + " 个类）：判不了它在不在，"
                            + "缺的是我们那张投影表，不是模组写错了"
                            + "；MIXIN_TARGET_CLASS_UNRESOLVED 的判据在此降级成「名字没投过去」"
                            + "（这个类在索引里查不到，但我们并没有把 " + className + " 投到索引的拼写里去查过）",
                    // 缺的是我们那张投影表：点得出缺什么，所以是 INCOMPLETE；这条码本身没有降级对家，
                    // 证据只是如实地把「凭什么说判不了」摆在旁边。
                    viewOf(ViewEvidence.Completeness.INCOMPLETE));
        }
        return Refusals.capabilityGap(
                COMPONENT,
                INVARIANT,
                CLAUSE,
                CapabilityGapCodes.Code.MIXIN_TARGET_CLASS_UNRESOLVED.code(),
                className + "#" + member,
                "宿主字节码索引里没有类 " + className + "（索引共 " + index.classCount() + " 个类），"
                        + "注入目标 " + member + " 无法解析"
                        + classAbsenceReason(className),
                viewForIndexContents());
    }


    /**
     * 「这个类不在索引里」有几种完全不同的原因，读日志的人必须能当场分清：
     * <ol>
     *   <li>映射表认得它、索引里也真有它的另一种写法 → 缺的是把索引建到那套命名（接线问题）；</li>
     *   <li>映射表给不出这个 Minecraft 名的对照 → 不是本版本宿主的类名；</li>
     *   <li>映射表里根本没有 → 宿主之外的类（模组自己的类，或本层没纳入索引的库）。</li>
     * </ol>
     *
     * <p>把这三条压成一句「类不存在」，读的人第一件事就是去查一个不存在的类——那正是假缺口最贵的代价。
     */
    private String classAbsenceReason(String className) {
        Map<String, String> spellings = projection
                .map(names -> names.namespaceSpellings(className))
                .orElse(Map.of());
        List<String> inIndex = new java.util.ArrayList<>();
        for (Map.Entry<String, String> spelling : spellings.entrySet()) {
            if (index.facts(spelling.getValue()).isPresent()) {
                inIndex.add(spelling.getKey() + " = " + spelling.getValue());
            }
        }
        if (!inIndex.isEmpty()) {
            return "；映射表认得这个类，索引里也真有它（" + String.join("，", inIndex) + "），"
                    + "而选择器写的是 " + className + "——索引键与选择器的命名空间错位（这是接线问题），不是类不存在";
        }
        if (!spellings.isEmpty()) {
            return "；映射表认得这个类（" + describeSpellings(spellings) + "），但索引里这三种写法都没有：索引没覆盖它";
        }
        if (projection.isPresent() && isMinecraftName(className)) {
            return "；映射表给不出这个 Minecraft 名的任何写法（official / intermediary / mojmap 都查不到）：不是本版本宿主的类名";
        }
        return "；映射表里也没有这个类型，判定为宿主之外的类（模组自己的类，或本层没纳入索引的库）";
    }

    /** 三种命名空间写法的可读形式，供拒绝理由引用。 */
    private static String describeSpellings(Map<String, String> spellings) {
        StringBuilder text = new StringBuilder();
        for (Map.Entry<String, String> spelling : spellings.entrySet()) {
            if (text.length() > 0) {
                text.append("、");
            }
            text.append(spelling.getKey()).append(" = ").append(spelling.getValue());
        }
        return text.toString();
    }

    private static boolean isMinecraftName(String className) {
        return className.startsWith("net.minecraft.") || className.startsWith("com.mojang.");
    }

    /** 同一个类在另一套命名空间里的写法，且那个写法在索引里确实存在。 */
    private Optional<String> otherNamespaceSpelling(String className) {
        return projection.flatMap(names -> {
            for (String target : List.of(names.mojmapNamespace(), names.intermediaryNamespace())) {
                String candidate = names.projectClassTo(target, className).replace('/', '.');
                if (!candidate.equals(className) && index.facts(candidate).isPresent()) {
                    return Optional.of(candidate);
                }
            }
            return Optional.empty();
        });
    }

    /**
     * 把目标类名换到索引的命名空间里再查。
     *
     * <p>换名只改拼写不改事实：换一次之后，类查找、继承链、成员文本比对全在同一套名字里工作。
     * 不换就得每处翻一次，而漏翻的那一处会输出「索引里没有这个类」——一句与事实相反的结论。
     */
    private String intoIndexNamespace(String className) {
        if (index.facts(className).isPresent()) {
            return className;
        }
        return otherNamespaceSpelling(className).orElse(className);
    }

    /**
     * 一趟继承链遍历的全部事实：探过哪些类型（含层级）、命中的成员与声明者、同名但描述符不同的候选、断点。
     *
     * @param levels          类型 → 距离目标类的层数（目标类自己是 0）
     * @param declarers       命中的成员文本 → 声明它的类型
     * @param sameName        同名但描述符不同的成员文本
     * @param broken          没索引到的类型 → 它在第几层
     * @param brokenReasons   没索引到的类型 → 为什么断在这里
     */
    private record ChainWalk(
            Map<String, Integer> levels,
            Map<String, String> declarers,
            Set<String> sameName,
            Map<String, Integer> broken,
            Map<String, String> brokenReasons) {

        Set<String> explored() {
            return levels.keySet();
        }

        int deepest() {
            return levels.values().stream().mapToInt(Integer::intValue).max().orElse(0);
        }
    }

    /**
     * 沿**含接口、传递**的继承链遍历：类 → 全部直接接口 → 父类的全部接口 …… → {@code java.lang.Object}。
     *
     * <p>三个必须写死的判据：
     * <ol>
     *   <li><b>整条链，不是一层</b>：只走直接父类会把接口 default 方法与祖父类成员判成「确实不存在」，
     *       而那句措辞只有在整条链都探过时才成立。</li>
     *   <li><b>链上的类型先换名再判</b>：链上某个类型写成另一套命名空间时，它在索引里是有的，
     *       只是键不叫那个名字；不换名就会把它算成断点，于是「假缺口」从类级搬到继承级。</li>
     *   <li><b>断点带层级与原因</b>：一条「继承不支持」要能回答断在第几层、断在谁身上、为什么断，
     *       否则读日志的人只能重跑一遍才知道该去查索引、查映射表，还是查那个模组自己。</li>
     * </ol>
     *
     * <p>每个类型只访问一次（去重同时充当环检测）：重复出现不减少任何信息，缺成员时的结论
     * 正是基于这份「已探过的类型集合」给出的。
     *
     * @param hit      成员文本是否就是我们要找的落点
     * @param sameName 成员文本是否只是「同名候选」（用于区分「描述符不匹配」与「根本没有」）
     */
    private ChainWalk walkChain(
            String className,
            java.util.function.Predicate<String> hit,
            java.util.function.Predicate<String> sameName) {
        Map<String, Integer> levels = new TreeMap<>();
        Map<String, String> declarers = new TreeMap<>();
        Set<String> sameNameHits = new TreeSet<>();
        Map<String, Integer> broken = new TreeMap<>();
        Map<String, String> brokenReasons = new TreeMap<>();
        java.util.Deque<String> pending = new java.util.ArrayDeque<>();
        String root = intoIndexNamespace(className);
        levels.put(root, 0);
        pending.add(root);
        while (!pending.isEmpty()) {
            String current = pending.pollFirst();
            int level = levels.get(current);
            Optional<HostClassIndex.ClassFacts> facts = factsOf(current);
            if (facts.isEmpty()) {
                broken.put(current, level);
                brokenReasons.put(current, breakReason(current));
                continue;
            }
            // 方法与字段都要过一遍：选择器的命名空间只决定「哪些成员算数」，
            // 而「同一格里有字段也有方法」正是歧义判据要看见的东西。只看方法会让
            // FIELD 命名空间永远查不到，也会让「方法与字段同名」静默选出方法。
            for (String member : allMembers(facts.get())) {
                if (hit.test(member)) {
                    declarers.putIfAbsent(member, current);
                } else if (sameName.test(member)) {
                    sameNameHits.add(member);
                }
            }
            for (String superType : superTypesOf(current)) {
                String next = intoIndexNamespace(superType);
                levels.putIfAbsent(next, level + 1);
                pending.addLast(next);
            }
        }
        return new ChainWalk(levels, declarers, sameNameHits, broken, brokenReasons);
    }

    /**
     * 一个类型的事实：宿主索引优先，索引里没有的平台类（JDK）从运行我们自己的那个 JVM 读。
     *
     * <p>为什么平台类也要有事实：继承链从每个 MC 类都会走到它们，链断在平台类上会把
     * 「这个成员确实不存在」误报成「继承推断不支持」——一句指向错误方向的结论。
     * 平台类不属于宿主 jar 的清单，所以不进索引；但它的形状是运行期事实，可以现取。
     */
    private Optional<HostClassIndex.ClassFacts> factsOf(String type) {
        Optional<HostClassIndex.ClassFacts> indexed = index.facts(type);
        if (indexed.isPresent()) {
            return indexed;
        }
        Optional<HostClassIndex.ClassFacts> fromArtifact =
                artifactIndex.flatMap(artifacts -> artifacts.facts(type));
        if (fromArtifact.isPresent()) {
            return fromArtifact;
        }
        return PlatformFacts.type(type).map(PlatformFacts.Type::facts);
    }

    /** 一个类型的全部直接父类型（父类 + 接口）：宿主索引优先，平台类同样现取。 */
    private Set<String> superTypesOf(String type) {
        Optional<Set<String>> indexed = index.superTypes(type);
        if (indexed.isPresent()) {
            return indexed.get();
        }
        Optional<Set<String>> fromArtifact = artifactIndex.flatMap(artifacts -> artifacts.superTypes(type));
        if (fromArtifact.isPresent()) {
            return fromArtifact.get();
        }
        return PlatformFacts.type(type).map(PlatformFacts.Type::superTypes).orElse(Set.of());
    }

    /**
     * 同一段成员文本在索引命名空间里的等价写法：原文 + 描述符按两套映射各翻一次的版本。
     *
     * <p>为什么必要：真实制品里「类名已经换成官方名、描述符里的类型还是 intermediary」极常见，
     * 反过来也有。只按原文比对，这种目标会被判成「描述符不一致」——明明是同一个签名。
     *
     * <p>返回集合里第一个在宿主字节码里命中的写法才算数：这里是**候选**，不是猜测。
     */
    private Set<String> memberTextVariants(String memberText) {
        Set<String> variants = new java.util.LinkedHashSet<>();
        variants.add(memberText);
        int paren = memberText.indexOf('(');
        if (paren <= 0) {
            return variants;
        }
        String head = memberText.substring(0, paren);
        String descriptor = memberText.substring(paren);
        projection.ifPresent(names -> {
            for (String target : List.of(names.mojmapNamespace(), names.intermediaryNamespace())) {
                String projected = names.remapDescriptorTo(target, descriptor);
                if (projected != null && !projected.isBlank()) {
                    variants.add(head + projected);
                }
            }
        });
        // 投影表可能根本没有（{@code fromHostJar} 那条路只有索引 jar）：那时唯一能换名的依据是索引自己的
        // 别名与规范化键。少了这一步，「类名已经翻过、描述符没翻」的目标会在构造器那一格被判成 mismatch。
        projectedDescriptor(descriptor).ifPresent(projected -> variants.add(head + projected));
        return variants;
    }

    /** 链上一个类型为什么没能探进去——三种原因必须分得开，否则「断在第几层」没有可操作性。 */
    private String breakReason(String type) {
        if (otherNamespaceSpelling(type).isPresent()) {
            return "映射表里有对照、索引里也有，但这个名字换不过去（索引的命名空间与映射表不一致）";
        }
        if (isPlatformType(type)) {
            return "平台类（JDK）：这个类型按需从运行我们自己的 JVM 读，但这次没读到它的 class 资源";
        }
        if (projection.isPresent() && isMinecraftName(type)) {
            return "映射表给不出这个 Minecraft 名的对照，不是本版本宿主的类";
        }
        return "映射表里没有这个类型：宿主之外的类（模组自己的类，或本层没纳入索引的库）";
    }

    private static boolean isPlatformType(String type) {
        return type.startsWith("java.") || type.startsWith("javax.") || type.startsWith("jdk.")
                || type.startsWith("sun.") || type.startsWith("com.sun.");
    }

    /** 一个类型声明的全部成员文本：方法 {@code name(desc)} 与字段 {@code name:desc}。 */
    private static Set<String> allMembers(HostClassIndex.ClassFacts facts) {
        Set<String> members = new TreeSet<>(facts.methods());
        members.addAll(facts.fields());
        return members;
    }

    /** 成员文本是否与「只有名字」的目标同名（方法按 {@code name(} 前缀，字段按 {@code name:} 前缀）。 */
    private static boolean isNamed(String member, String name, Namespace namespace) {
        if (namespace != Namespace.FIELD && member.startsWith(name + "(")) {
            return true;
        }
        return namespace != Namespace.METHOD && member.startsWith(name + ":");
    }

    /**
     * 字段选择器（{@code name:desc}）走与 {@code name(desc)} 同一条判据：**整条链（含接口、传递）**
     * 找名字与描述符逐字符相同的字段，命中就把它真实的 {@code name:desc} 与声明者带出去，
     * 一处都没有才谈得上不存在。
     *
     * <p>这一支此前**没有查过 {@code facts.fields()}** 就下否定结论，于是索引里真实存在的字段被判成
     * 「模组声明不存在」——这类误杀比假缺口贵：玩家看到的是自己的模组坏了，而模组是对的。
     * 与分析「目标真的不存在吗？我们的判据对吗？」那三问同族：字段这条路根本没有判据。
     */
    private Resolution resolveField(String className, String memberText) {
        if (factsOf(className).isEmpty()) {
            return unresolved(refuseClassUnresolved(className, memberText));
        }
        String name = memberNameOf(memberText);
        String descriptor = memberDescriptorOf(memberText);
        if (!descriptor.isEmpty()) {
            try {
                Type.getType(descriptor);
            } catch (IllegalArgumentException malformed) {
                // 字段描述符不成立是形态问题，不是「字段不存在」——落同一条 MALFORMED 码，别把它混进缺口。
                return unresolved(refuseMemberShape(
                        className, memberText, "字段描述符不合法（" + malformed.getMessage() + "）"));
            }
        }
        Set<String> wanted = fieldTextVariants(memberText);
        ChainWalk walk = walkChain(className, wanted::contains, member -> member.startsWith(name + ":"));
        noteHits(hitView(className, memberText, walk, wanted));
        for (String variant : wanted) {
            if (walk.declarers().containsKey(variant)) {
                return new Resolution.Resolved(className, variant, walk.declarers().get(variant));
            }
        }
        if (!walk.broken().isEmpty()) {
            return unresolved(refuseHierarchyIncomplete(className, memberText, walk));
        }
        if (!walk.sameName().isEmpty()) {
            return unresolved(refuseSignatureMismatch(className, memberText, walk.sameName()));
        }
        return concludeMemberAbsent(className, memberText, walk.explored(), factsAt(className));
    }

    /**
     * 字段文本（{@code name:desc}）在本索引命名空间里的等价写法：原文 + 描述符按两套映射各翻一次。
     *
     * <p>与 {@link #memberTextVariants(String)} 同一个理由：真实制品里「类名已经是官方名、描述符里的类型
     * 还是另一套」极常见，只按原文比对会把同一个字段判成「描述符不一致」。
     */
    private Set<String> fieldTextVariants(String memberText) {
        Set<String> variants = new java.util.LinkedHashSet<>();
        variants.add(memberText);
        int colon = memberText.indexOf(':');
        if (colon <= 0) {
            return variants;
        }
        String head = memberText.substring(0, colon + 1);
        String descriptor = memberText.substring(colon + 1);
        projection.ifPresent(names -> {
            for (String target : List.of(names.mojmapNamespace(), names.intermediaryNamespace())) {
                String projected = names.remapDescriptorTo(target, descriptor);
                if (projected != null && !projected.isBlank()) {
                    variants.add(head + projected);
                }
            }
        });
        // 与 memberTextVariants 同一条理由：没有投影表时，换名的依据只能是索引自己的别名与规范化键。
        projectedDescriptor(descriptor).ifPresent(projected -> variants.add(head + projected));
        return variants;
    }

    /**
     * 成员零命中之后的唯一出路，判据只有一份（{@link #memberView}）：
     *
     * <ol>
     *   <li><b>视图命中</b>：我们的链走查漏了（成员名写在另一套命名空间里），用视图给出的落点；</li>
     *   <li><b>视图答「覆盖不到」，或索引自证这个类的成员表没被读到</b>：{@code COVERAGE_UNPROVEN}，
     *       归我方债——我们证明不了它不存在；</li>
     *   <li><b>视图答「确实不存在」且成员表可核对</b>：{@code MEMBER_UNRESOLVED}，这是有证据的否定。</li>
     * </ol>
     *
     * <p>为什么两种结局不能合成一个码：前提不同。「继承链上我们推不出」讲的是走链时撞到了没索引的类型；
     * 「这个名字没被索引覆盖」讲的是我们根本没看到这个名字。合成一个码，报表会把视野不足读成形态不支持——
     * 归因不变（都是我方债）但分类失真，读的人查不到真正的缺口在哪。
     */
    private Resolution concludeMemberAbsent(
            String className, String memberText, Set<String> explored, Set<String> declared) {
        String name = memberNameOf(memberText);
        String descriptor = memberDescriptorOf(memberText);
        if (!descriptor.isEmpty()) {
            if (unjudgedForLackOfProjection(className, memberText)) {
                // 投影缺席时不做成员级判定：这条目标记进制品级缺口，由 unresolvedProjectionRefusal() 一次说完。
                // 逐个升成 N 条会把「我们少了一整列视野」报成 N 个模组目标落空。
                unjudgedMembers.add(className + "#" + memberText);
                return unresolved(refuseCoverageUnproven(
                        className,
                        memberText,
                        explored,
                        "本次没有可用的成员投影：索引里的成员名与我们手里的名字不是同一套拼写，"
                                + "这条无从判定（不是它不存在），由制品级那条缺口统一报数"));
            }
            if (projection.isPresent()) {
                // 裸名目标没有描述符，视图按「名字+描述符」定位，这一档答不了；它由下面的成员表自证兜着。
                HostClassView.MemberLookup lookup = memberView.resolveMember(className, name, descriptor);
                if (lookup instanceof HostClassView.MemberLookup.Hit hit) {
                    return new Resolution.Resolved(className, memberTextOf(hit.ref()), hit.declaredBy());
                }
                if (lookup instanceof HostClassView.MemberLookup.Uncovered uncovered) {
                    return unresolved(refuseCoverageUnproven(className, memberText, explored, uncovered.reason()));
                }
            }
        }
        Optional<String> unread = memberTableUnread(className, memberText);
        if (unread.isPresent()) {
            return unresolved(refuseCoverageUnproven(className, memberText, explored, unread.get()));
        }
        return unresolved(refuseMemberUnresolved(className, memberText, explored, declared));
    }

    /**
     * 这次未命中是不是「投影缺席导致的无从判定」。
     *
     * <p>判据只能是「索引里的成员名与我们手里的名字属于不同拼写风格」：同一种风格时字面比对就是完整的判据
     * （两边都是运行名，或都是同一套映射名），不需要投影；不同风格又没有换名表时，我们既换不过去，
     * 也不能声称它不存在——那正是要报给我方的那一类。
     *
     * <p>为什么不干脆按「没有投影」一刀切：没有投影但两边同一套拼写是合法形态（宿主 jar 就是运行名、
     * 或索引本来就建在请求所用的那套名字上），一刀切会把每一次判定的否定结论都写成「我们没看清」。
     */
    private boolean unjudgedForLackOfProjection(String className, String memberText) {
        if (projection.isPresent()) {
            return false;
        }
        boolean requestedIsMappedSpelling = mappedSpelling(memberNameOf(memberText));
        return factsOf(className)
                .map(facts -> declaresMappedSpelling(facts) != requestedIsMappedSpelling)
                .orElse(false);
    }

    /** 名字是不是映射表的拼写：intermediary 的 {@code method_}/{@code field_}/{@code class_} 前缀。 */
    private static boolean mappedSpelling(String memberName) {
        return memberName.startsWith("method_")
                || memberName.startsWith("field_")
                || memberName.startsWith("class_");
    }

    private static boolean declaresMappedSpelling(HostClassIndex.ClassFacts facts) {
        for (String member : allMembers(facts)) {
            if (mappedSpelling(memberNameOf(member))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 成员表自证：索引里这个类的成员表<b>没被读到</b>时，「这个成员不存在」这句话没有依据。
     *
     * <p>两条判据都用我们自己的数据可判，且只在成员查不到时才问：
     *
     * <ol>
     *   <li>具体类在索引里一个方法都没有——class 文件里每个具体类至少有 {@code <init>}，
     *       零方法只可能是这份索引没读到它的成员表（接口不算：接口的字段表天然为空，
     *       把两者并成一个判据会把接口读成残废类）；</li>
     *   <li>字段目标 + 整份索引没有任何类声明字段——{@code source.classes.with.fields} 为零的那种形态，
     *       字段表整批没采到，此时任何「这个字段不存在」的结论都不成立。</li>
     * </ol>
     *
     * @return 空表示成员表可核对、可以下否定结论；有值是一句「为什么无法区分」的原话，写进拒绝理由
     */
    private Optional<String> memberTableUnread(String className, String memberText) {
        // 类自己不在索引里另有判决路径（CLASS_UNRESOLVED），不由这里承担——所以「没取到类事实」
        // 就是这一层没有话说，走 flatMap 而不是「守卫 + 返回空」，让这条事实只在一个位置露面。
        return factsOf(className).flatMap(declared -> unreadMemberTable(declared, className, memberText));
    }

    /** {@link #memberTableUnread} 的后半段：拿到类事实之后才判得了的两条。 */
    private Optional<String> unreadMemberTable(
            HostClassIndex.ClassFacts declared, String className, String memberText) {
        if (!declared.isInterface() && declared.methods().isEmpty()) {
            return Optional.of("索引里 " + className + " 的方法表是空的——具体类的 class 文件至少有 <init>，"
                    + "零方法说明这份索引没读到它的成员表");
        }
        if (isFieldMember(memberText) && !index.declaresFieldsAnywhere()) {
            return Optional.of("索引里没有任何类声明过字段（" + index.classCount() + " 个类全零字段），"
                    + "字段表整批没采到");
        }
        return Optional.empty();
    }

    /**
     * 我们答不了这个成员在不在：detail 三样缺一不可——索引覆盖了多少类、被查的名字、
     * 以及<b>为什么无法区分「不存在」与「没索引」</b>。少最后一句，这条码与「目标缺失」在日志里无法区分。
     */
    private LoadRefusal refuseCoverageUnproven(
            String className, String memberText, Set<String> explored, String why) {
        return Refusals.capabilityGap(
                COMPONENT,
                INVARIANT,
                CLAUSE,
                CapabilityGapCodes.Code.MIXIN_TARGET_COVERAGE_UNPROVEN.code(),
                className + "#" + memberText,
                "类视图覆盖 " + index.classCount() + " 个类，被查的名字是 " + className + "#" + memberText
                        + "（继承链探过 " + explored.size() + " 个类型: " + describe(explored) + "）；"
                        + "无法区分「这个成员确实不存在」与「我们没索引到它」——" + why
                        + "；这是我们的债（视野不足），不是模组缺陷",
                // 这一档的定义就是「我们说不清」，而 why 已经点名了缺口在哪（空方法表 / 零字段表），
                // 所以是 INCOMPLETE 而不是我们没表态。
                viewOf(ViewEvidence.Completeness.INCOMPLETE));
    }

    /** 成员文本 → 名字：方法在 {@code (} 处断开，字段在 {@code :} 处断开。 */
    private static String memberNameOf(String memberText) {
        int paren = memberText.indexOf('(');
        if (paren > 0) {
            return memberText.substring(0, paren);
        }
        int colon = memberText.indexOf(':');
        return colon > 0 ? memberText.substring(0, colon) : memberText.trim();
    }

    /** 成员文本 → 描述符（不含 {@code :} 分隔符）：方法拼法与字段拼法都拆得出。 */
    private static String memberDescriptorOf(String memberText) {
        int paren = memberText.indexOf('(');
        if (paren > 0) {
            return memberText.substring(paren);
        }
        int colon = memberText.indexOf(':');
        return colon > 0 ? memberText.substring(colon + 1) : "";
    }

    /** 选择器指向字段吗：{@code name:desc} 是字段，{@code name(desc)} 是方法。 */
    private static boolean isFieldMember(String memberText) {
        int paren = memberText.indexOf('(');
        int colon = memberText.indexOf(':');
        return colon > 0 && (paren < 0 || colon < paren);
    }

    /** 视图给出的成员坐标 → 索引里的成员文本（方法 {@code name(desc)}、字段 {@code name:desc}）。 */
    private static String memberTextOf(HostClassView.MemberRef ref) {
        return ref.descriptor().startsWith("(") ? ref.name() + ref.descriptor() : ref.name() + ":" + ref.descriptor();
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
                        + "该类已声明的方法: " + describe(declared)
                        + memberCoverageNote(className),
                viewForFactsInHand(className));
    }

    /**
     * 继承链上有类型不在索引里——**「我没探到」不是「它不存在」**。
     *
     * <p>这条边界比修 bug 本身重要：把未探到的层级写成「确实不存在」，会让拒绝理由失去被信任的资格。
     */
    private LoadRefusal refuseHierarchyIncomplete(String className, String member, ChainWalk walk) {
        StringBuilder breakText = new StringBuilder();
        for (Map.Entry<String, Integer> broken : walk.broken().entrySet()) {
            if (breakText.length() > 0) {
                breakText.append("；");
            }
            breakText.append("第 ").append(broken.getValue()).append(" 层 ").append(broken.getKey())
                    .append(" —— ").append(walk.brokenReasons().get(broken.getKey()));
        }
        return Refusals.capabilityGap(
                COMPONENT,
                INVARIANT,
                CLAUSE,
                CapabilityGapCodes.Code.MIXIN_TARGET_INHERITED_UNSUPPORTED.code(),
                className + "#" + member,
                "宿主类 " + className + " 未声明 " + member + "；继承链探了 " + walk.explored().size()
                        + " 个类型、最深处第 " + walk.deepest() + " 层，断在 " + breakText
                        + "；断点之前的类型都已探过（" + describe(walk.explored()) + "）"
                        + (walk.sameName().isEmpty()
                                ? ""
                                : "；断点之前看到同名但描述符不同的成员: " + describe(walk.sameName()))
                        + "；要判定这个成员是否存在，得先把断点上的类型纳入索引",
                // 断在哪一层、为什么断，breakText 里逐条写着——这一档的视野就是 INCOMPLETE，且是点名的那种。
                viewOf(ViewEvidence.Completeness.INCOMPLETE));
    }

    /**
     * 描述符对不上：先把目标投到宿主命名空间，再谈归谁。
     *
     * <p><b>判据写死在这里</b>：{@code MIXIN_TARGET_SIGNATURE_MISMATCH} 只在「两边同一命名空间下逐字符不同」
     * 时成立。真实的 1.20.1 制品里同一个类型有两套名字（{@code Item$Properties} 与
     * {@code class_1792$class_1793}），比较一旦发生在换算之前，两套名字就会被当成两个类型，
     * 于是「同一个签名的两种写法」被判成模组写错——那是把我们的换算缺口记在模组头上。
     *
     * <p>三档：
     * <ol>
     *   <li>投过去之后与宿主成员表逐字符相同 ⇒ 本该是命中。走到这里说明解析与拒绝两处判据不一致，
     *       按我方债记录（{@code MIXIN_TARGET_SIGNATURE_NOT_PROVEN}），<b>不许</b>记模组缺陷；</li>
     *   <li>描述符里有类型投不过去（映射表没有、索引没有、也不是本批制品自有的类）⇒
     *       {@code MIXIN_TARGET_DESCRIPTOR_UNTRANSLATED}，归我方——换算没做完，那个「不一致」不成立；</li>
     *   <li>投得过去、投出来就是不一样 ⇒ 模组写了宿主里不存在的签名，{@code MIXIN_TARGET_SIGNATURE_MISMATCH}。
     *       这一档的视野凭据是<b>那个类自己的事实表</b>（{@link #viewForFactsInHand(String)}）：成员名与描述符
     *       就在我们手上，与「库清单取没取到」无关——「类在不在场」才需要库清单。</li>
     * </ol>
     *
     * <p>不做第一步的后果在报表上分不出来：同一个码既表示「我们没看懂」又表示「模组写错」，
     * 而后者会让玩家把我们的视野问题记在模组头上。
     */
    private LoadRefusal refuseSignatureMismatch(String className, String member, Set<String> candidates) {
        Optional<String> projectedHit = projectedSignatureHit(member, candidates);
        if (projectedHit.isPresent()) {
            return Refusals.capabilityGap(
                    COMPONENT,
                    INVARIANT,
                    CLAUSE,
                    CapabilityGapCodes.Code.MIXIN_TARGET_SIGNATURE_NOT_PROVEN.code(),
                    className + "#" + member,
                    "宿主类 " + className + " 声明了 " + describe(candidates) + "；目标 " + member
                            + " 的描述符投到索引命名空间之后是 " + projectedHit.get()
                            + "，与其中一条逐字符相同——这条本该是命中。走到拒绝分支说明解析与拒绝两处判据不一致，"
                            + "按我方债记录，不许记模组缺陷",
                    viewOf(ViewEvidence.Completeness.INCOMPLETE));
        }
        Optional<String> untranslated = untranslatedDescriptorType(member);
        if (untranslated.isPresent()) {
            return Refusals.capabilityGap(
                    COMPONENT,
                    INVARIANT,
                    CLAUSE,
                    CapabilityGapCodes.Code.MIXIN_TARGET_DESCRIPTOR_UNTRANSLATED.code(),
                    className + "#" + member,
                    "宿主类 " + className + " 声明了 " + describe(candidates) + "，与目标 " + member
                            + " 不一致；但目标描述符里的类型 " + untranslated.get()
                            + " 既不在映射表里也不在宿主索引（" + index.classCount()
                            + " 个类）里——换算没完成之前，这个不一致只能算我们没看清",
                    // 换算这一步没做完，视野就是没做完：点得出是哪个类型换不过去。
                    viewOf(ViewEvidence.Completeness.INCOMPLETE));
        }
        return Refusals.capabilityGap(
                COMPONENT,
                INVARIANT,
                CLAUSE,
                CapabilityGapCodes.Code.MIXIN_TARGET_SIGNATURE_MISMATCH.code(),
                className + "#" + member,
                "宿主类 " + className + " 声明了 " + describe(candidates) + "，与目标 " + member
                        + " 描述符不一致：名+描述符必须逐字符匹配，同名不代表同一注入目标"
                        + memberCoverageNote(className),
                // 凭据是**这个类自己的事实表**：成员名与描述符都在手上。库清单那一轴管的是「类在不在场」，
                // 不是「这个类里有没有这个成员」——拿它来降级，会把有证据的否定改写成「我们没证」。
                viewForFactsInHand(className));
    }

    /**
     * 描述符里第一个「我们根本投不过去」的类型；全都能投则空。
     *
     * <p>判据只有一条：{@link #hostSpellingOf(String)} 投不投得出索引命名空间里的写法。
     * 四种算投得过去：索引认得这个名字（含别名表、投影别名）、平台类（JDK，两套命名空间同名）、
     * 本批制品自有的类（不被重映射，同名是恒等而不是猜测）、以及映射表给出的另一套写法在索引里存在。
     * 剩下的那种才是「我们没见过这个名字」——拿它去比对宿主成员表得到的结论不成立。
     */
    private Optional<String> untranslatedDescriptorType(String member) {
        String descriptor = memberDescriptorOf(member);
        if (descriptor.isEmpty()) {
            return Optional.empty();
        }
        for (String internalName : objectTypesOf(descriptor)) {
            if (hostSpellingOf(internalName).isEmpty()) {
                return Optional.of(internalName.replace('/', '.')
                        + "（描述符原文 " + descriptor + "）");
            }
        }
        return Optional.empty();
    }

    /**
     * 一个类型在**索引命名空间**里的写法（点分）；空表示投不过去。
     *
     * <p>「投过去」优先取索引自己的答案 {@link HostClassIndex#canonicalName(String)}：别名表与投影别名
     * 都在那一处收口，别在这里另写一份换名判据——两份判据一定会对同一份数据给出两个结论。
     * 其次是平台类与制品自有类（不被重映射，同名是恒等）；最后才问投影表。
     */
    private Optional<String> hostSpellingOf(String internalName) {
        String dotted = internalName.replace('/', '.');
        Optional<HostClassIndex.ClassFacts> indexed = index.facts(dotted);
        if (indexed.isPresent()) {
            return Optional.of(index.canonicalName(dotted));
        }
        if (factOfOutsideHost(dotted).isPresent()) {
            return Optional.of(dotted);
        }
        return otherNamespaceSpelling(dotted).map(index::canonicalName);
    }

    /** 宿主索引之外的事实来源：本批制品自有的类与平台类（两者都不被重映射）。 */
    private Optional<HostClassIndex.ClassFacts> factOfOutsideHost(String dotted) {
        Optional<HostClassIndex.ClassFacts> fromArtifact =
                artifactIndex.flatMap(artifacts -> artifacts.facts(dotted));
        if (fromArtifact.isPresent()) {
            return fromArtifact;
        }
        return isPlatformType(dotted) ? PlatformFacts.type(dotted).map(PlatformFacts.Type::facts) : Optional.empty();
    }

    /**
     * 描述符里每个对象类型逐个投到索引命名空间；任何一处投不过去就返回空。
     *
     * <p>「投不动」与「投出来不一样」是两件事：前者不许拿来判任何人的对错，后者才是模组写了宿主里
     * 没有的签名。两者在数据里必须分得开，否则同一个码既表示我们没看懂、又表示模组写错。
     */
    private Optional<String> projectedDescriptor(String descriptor) {
        StringBuilder text = new StringBuilder();
        boolean complete = true;
        int index = 0;
        while (index < descriptor.length()) {
            int start = descriptor.indexOf('L', index);
            if (start < 0) {
                // 没有更多对象类型了：剩下的原语/数组标记/返回类型原样照抄。
                text.append(descriptor, index, descriptor.length());
                break;
            }
            int end = descriptor.indexOf(';', start);
            if (end < 0) {
                // 截断的描述符（有 L 没有 ;）：投不动，但这不是「另一个类型」——形态判断在调用点之前的 MALFORMED 那一档。
                text.append(descriptor, index, descriptor.length());
                complete = false;
                break;
            }
            String name = descriptor.substring(start + 1, end);
            Optional<String> spelling = hostSpellingOf(name);
            complete &= spelling.isPresent();
            text.append(descriptor, index, start);
            text.append('L').append(spelling.orElse(name).replace('.', '/')).append(';');
            index = end + 1;
        }
        return complete ? Optional.of(text.toString()) : Optional.empty();
    }

    /**
     * 目标的描述符投到索引命名空间之后，与宿主同名候选逐字符相同的那个写法；投不动或投不出命中都是空。
     *
     * <p>这一步就是「比较之前先换算」本身：命中即正常，不再是 mismatch。
     */
    private Optional<String> projectedSignatureHit(String member, Set<String> candidates) {
        int paren = member.indexOf('(');
        int colon = member.indexOf(':');
        int split = paren > 0 ? paren : colon > 0 ? colon + 1 : -1;
        if (split < 0) {
            return Optional.empty();
        }
        return projectedDescriptor(member.substring(split))
                .map(descriptor -> member.substring(0, split) + descriptor)
                .filter(candidates::contains);
    }

    /** 描述符里出现的对象类型内部名，按出现顺序、去重。数组维度不影响类型身份。 */
    private static List<String> objectTypesOf(String descriptor) {
        List<String> types = new java.util.ArrayList<>();
        int index = 0;
        while (index < descriptor.length()) {
            int start = descriptor.indexOf('L', index);
            if (start < 0) {
                break;
            }
            int end = descriptor.indexOf(';', start);
            if (end < 0) {
                break;
            }
            String name = descriptor.substring(start + 1, end);
            if (!name.isEmpty() && !types.contains(name)) {
                types.add(name);
            }
            index = end + 1;
        }
        return types;
    }

    private Resolution resolveConstructor(String className, String descriptor) {
        return resolveInitializer(className, CONSTRUCTOR, descriptor);
    }

    /**
     * 构造器与静态初始化器：**与裸名同一套三态**，按目标类里真实的成员表解析。
     *
     * <p>为什么必须承载而不是记债：13 件真实语料里 453 条 {@code method} 选择器有 **53 条（11.7%）**
     * 打的是 {@code <init>}/{@code <clinit>}（{@code <init>} 无描述符 41、带描述符 5、{@code <clinit>} 7），
     * 而这些制品在原版 Fabric/Forge 上都能跑——上游把 {@code <init>} 当普通方法解析。把它们报成
     * 「这一版只覆盖方法级」等于把 53 个合法落点判成能力缺口。
     *
     * <p>三态：带描述符且逐字符命中就是它；不带描述符时唯一才定；多个候选**列全不取第一个**
     * （注错重载比注入失败更糟）；一个都没有才落到「确实不存在」，由 {@link #concludeMemberAbsent}
     * 再分「成员表没读到」「投影缺席」「真没有」——这三件事不许合成一句话。
     */
    private Resolution resolveInitializer(String className, String memberName, String descriptor) {
        String requested = memberName + (descriptor == null ? "" : descriptor);
        Optional<HostClassIndex.ClassFacts> facts = factsOf(className);
        if (facts.isEmpty()) {
            return unresolved(refuseClassUnresolved(className, requested));
        }
        Set<String> declared = facts.get().methods();
        Set<String> sameName = new TreeSet<>();
        for (String member : declared) {
            if (member.startsWith(memberName + "(")) {
                sameName.add(member);
            }
        }
        if (descriptor != null) {
            // 与裸名、字段、方法同一条判据：候选写法里只要有一个在成员表里，就是命中。
            // 此前这里只比原文——构造器是唯一没走换算的一条路，于是「同一个构造器的两套名字」
            // 一律被判成描述符不一致（真实语料实测 20 条，全部归错到模组）。
            for (String variant : memberTextVariants(requested)) {
                if (sameName.contains(variant)) {
                    return new Resolution.Resolved(className, variant, className);
                }
            }
            if (!sameName.isEmpty()) {
                return unresolved(refuseSignatureMismatch(className, requested, sameName));
            }
        } else if (sameName.size() == 1) {
            return new Resolution.Resolved(className, sameName.iterator().next(), className);
        } else if (sameName.size() > 1) {
            Map<String, String> declarers = new TreeMap<>();
            sameName.forEach(member -> declarers.put(member, className));
            return chooseFirst(className, memberName, declarers);
        }
        return concludeMemberAbsent(className, requested, Set.of(className), declared);
    }

    /**
     * 静态初始化器：与构造器同一套解析（{@code <clinit>} 不带参数，没有重载这一档）。
     *
     * <p>类里有没有 {@code <clinit>} 是能被证伪的事实，所以按成员表答：有就是它，没有才说没有。
     * 能不能注入（静态上下文里没有 this）是 L4 的判断，不是解析层替它做的判断。
     */
    private Resolution resolveStaticInitializer(String className) {
        return resolveInitializer(className, STATIC_INITIALIZER, "()V");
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
                        + "这是我们那张表没覆盖到，不是宿主里没有这个成员",
                // 码是 MEMBER_UNRESOLVED（它有降级对家），而我们手里缺的正是那张 SRG 对照表：
                // 凭这份视野说不出「这个成员不存在」，如实记 INCOMPLETE。
                viewOf(ViewEvidence.Completeness.INCOMPLETE));
    }

    /**
     * SRG 名对应多个官方成员：上游语义是「同名全部命中」，所以逐条解析后答 {@link Resolution.Multiple}。
     *
     * <p>以前这一档直接按歧义拒绝。那不只是口径不一致：Forge 制品的 refmap 里一个 SRG 名对应多个重载是
     * 常见形态，我们把整条注入拒了，玩家少几处注入而日志里只剩一行「我们不知道选哪个」——那是**误杀**，
     * 不是边界。
     *
     * <p>只要有一条候选解析不出来，就退回歧义拒绝：那时我们说不出「全部命中」是哪几条，
     * 把一部分命中说成全部比拒绝更糟（调用方会以为已经全了）。
     */
    private Resolution resolveSrgCandidates(
            String className, String memberText, List<String> candidates, Namespace namespace) {
        Map<String, Resolution.Member> matches = new LinkedHashMap<>();
        for (String candidate : candidates) {
            // 候选已是宿主命名空间的名字，递归不会回到 SRG 分支（looksSrg 为假），也就没有环。
            Resolution one = resolveIn(className, candidate, namespace);
            if (!(one instanceof Resolution.Resolved resolved)) {
                return unresolved(refuseSrgAmbiguous(className, memberText, candidates));
            }
            Hit hit = hitOf(resolved.member(), resolved.declaredBy());
            matches.putIfAbsent(hit.name() + hit.descriptor(), new Resolution.Member(
                    hit.name(), hit.descriptor(), hit.access()));
        }
        return new Resolution.Multiple(className, memberText, new ArrayList<>(matches.values()));
    }

    /**
     * SRG 名多候选、但**逐条解析不全**时的拒绝：我们说不出全部命中是哪几条，不拿一部分冒充全部。
     */
    private LoadRefusal refuseSrgAmbiguous(String className, String member, List<String> candidates) {
        return Refusals.capabilityGap(
                COMPONENT,
                INVARIANT,
                CLAUSE,
                MEMBER_AMBIGUOUS,
                className + "#" + member,
                "SRG 名 \"" + member + "\" 在 " + className + " 里对应 " + candidates.size() + " 个成员: "
                        + String.join("、", candidates)
                        + "；逐个解析时有一条落不下去，说不出「全部命中」是哪几条，因此不按多命中展开",
                // 候选是从这个类自己的事实表里数出来的：表在手，所以这一档不是视野不足。
                viewForFactsInHand(className));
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
                CapabilityGapCodes.Code.MIXIN_TARGET_TYPE_REFERENCE_UNSUPPORTED.code(),
                className + "#" + member,
                "这一条是类型引用（" + member + "），不是成员选择器：refmap 会为目标类自身的类型记录条目，"
                        + "它没有成员名也没有描述符。属我们这一版不处理的形态，不是选择器写错",
                viewForNamespace());
    }

    private LoadRefusal refuseRegexUnsupported(String className, String member, String pattern) {
        return Refusals.capabilityGap(
                COMPONENT,
                INVARIANT,
                CLAUSE,
                REGEX_UNSUPPORTED,
                className + "#" + member,
                "正则选择器 /" + pattern + "/ 需要宿主方法表之外的匹配语义，我们不做正则匹配推断；"
                        + "这是「我们不解释这种形态」，不是「宿主里没有这个成员」",
                viewForNamespace());
    }

    /**
     * 投影（mojmap ↔ intermediary）对这条成员的结论：解析不到时给出它自己的码与理由。
     *
     * <p>形状本身不成立（{@link HostMemberProjection.Reason#MEMBER_MALFORMED}）的那一档不取，
     * 那种情况由调用方按形态码拒绝。
     */
    private Optional<HostMemberProjection.Resolution.Unresolved> projectedRefusal(
            String className, String memberText) {
        return projection.flatMap(translator -> {
            for (String memberNamespace :
                    List.of(translator.intermediaryNamespace(), translator.mojmapNamespace())) {
                HostMemberProjection.Resolution candidate = translator.resolve(
                        index, translator.mojmapNamespace(), memberNamespace, className, memberText);
                if (candidate instanceof HostMemberProjection.Resolution.Unresolved unresolved
                        && unresolved.reason() != HostMemberProjection.Reason.MEMBER_MALFORMED) {
                    return Optional.of(unresolved);
                }
            }
            return Optional.empty();
        });
    }

    /**
     * 把投影的拒绝理由原样抬成一条拒绝记录：码按投影的 <b>原因</b> 选，理由用投影给出的证据。
     *
     * <p>理由是投影自己算出来的（差哪一层、哪张表、多少个类），不是这里重写的一句概括——
     * 重写会丢掉「我们为什么看不见」，而那正是这条记录唯一有价值的部分。
     */
    private LoadRefusal refuseProjectedMember(
            String className, String memberText, HostMemberProjection.Resolution.Unresolved unresolved) {
        CapabilityGapCodes.Code code = switch (unresolved.reason()) {
            case CLASS_MAPPED_BUT_NOT_INDEXED, CLASS_NOT_MAPPED_AND_NOT_INDEXED ->
                    CapabilityGapCodes.Code.MIXIN_TARGET_CLASS_UNRESOLVED;
            case MEMBER_NAME_AMBIGUOUS -> CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_AMBIGUOUS;
            case MEMBER_NOT_IN_CLASS, MEMBER_NOT_MAPPED -> CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_UNRESOLVED;
            case MEMBER_MALFORMED -> CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_MALFORMED;
        };
        return Refusals.capabilityGap(
                COMPONENT,
                INVARIANT,
                CLAUSE,
                code.code(),
                className + "#" + memberText,
                unresolved.detail(),
                // 证据跟着判决走：这一条说的是「这个类不在索引里」就报索引内容，说的是「这个成员不在类上」
                // 就报那个类的事实表。两档的降级对家不同（CLASS→COVERAGE_UNPROVEN、MEMBER→MEMBER_NOT_PROVEN），
                // 用同一份证据顶，会把其中一档的归因判在自己没看的那个维度上。
                switch (unresolved.reason()) {
                    case CLASS_MAPPED_BUT_NOT_INDEXED, CLASS_NOT_MAPPED_AND_NOT_INDEXED ->
                            viewForIndexContents();
                    case MEMBER_NAME_AMBIGUOUS, MEMBER_NOT_IN_CLASS, MEMBER_NOT_MAPPED, MEMBER_MALFORMED ->
                            viewForFactsInHand(className);
                });
    }

    /**
     * 形态真的不成立时的拒绝：**只有「语法不成立」才走这里**。
     *
     * <p>两类合法形态在到达这里之前已经分走了，别再往这条兜底里塞回来：
     *
     * <ul>
     *   <li><b>没有描述符</b>（{@code thenApply}）：合法形态，由宿主方法表解析，解析不到才算宿主的事；</li>
     *   <li><b>通配量词</b>（{@code *} / {@code name*} / {@code name+}）：也是合法形态，走 {@link #resolveWildcard}
     *       落能力缺口，继续加载。</li>
     * </ul>
     *
     * <p>把它们折回这里，就是「解析器说合法、消费方说畸形」那次漂移——同一个写法两处两种命运，
     * 而模组侧收到的修复动作完全相反。形态的唯一判据是
     * {@code dev.unimute.preflight.selector.SelectorShapes}。
     */
    private LoadRefusal refuseMemberShape(String className, String member, String reason) {
        return Refusals.capabilityGap(
                COMPONENT,
                INVARIANT,
                CLAUSE,
                CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_MALFORMED.code(),
                className + "#" + member,
                "注入成员 \"" + member + "\" 不是合法的 name+descriptor（" + reason + "），"
                        + "无法在不猜测的前提下解析宿主类 " + className,
                // 形态不成立是文本层面的事实，与视野的完整度无关：带整命名空间视野是如实陈述，
                // 而且这条码没有降级对家，不会因此被改判。
                viewForNamespace());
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
