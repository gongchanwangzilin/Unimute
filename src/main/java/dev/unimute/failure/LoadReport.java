package dev.unimute.failure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.time.Instant;

/**
 * 一次加载的**单一数据源**：加载了什么、哪一步没生效、为什么。
 *
 * <h2>为什么需要它</h2>
 *
 * <p>注入的明细在注入层、注册与订阅的明细在宿主台账、能力缺口在转换层——三处各算一份。
 * 于是「这个模组少了个功能」这件事，只有把三份报表对起来才看得见，而玩家不会去对。
 * 本类把它们收成一件制品一行，并统一从三个地方出口：启动摘要里的一节、游戏目录里的
 * {@code unimute-report.json}、Mods 屏（读同一份数据，不许自己再数一遍）。
 *
 * <h2>三条写死的判据</h2>
 *
 * <ol>
 *   <li><b>不聚合</b>：摘要逐条列，一条注入/一个注册项/一条缺口各占一行。合并成「3 条注入失败」
 *       读者就没法知道少了哪个功能。</li>
 *   <li><b>算不出来就写 UNKNOWN</b>：某个字段在某条路径上拿不到时，显式记 {@link StepStatus#UNKNOWN}
 *       并在 {@code detail} 里写为什么算不出来。**省略等于隐藏**，玩家会以为一切正常。</li>
 *   <li><b>没有观察到不等于生效</b>：一条记录都没有时结论是 {@link Verdict#UNKNOWN}，不是「完全生效」。
 *       这一点是真实的坑：计划模式不产出注入台账，若把「零条记录」判成生效，报表会替我们撒谎。</li>
 * </ol>
 *
 * <p>本类刻意不 import 注入层、宿主层、转换层的类型：数据形状归 L1 定义，谁的明细由谁装配成
 * {@link Detail}。这样三个出口读的是同一个对象，而依赖方向不倒挂。
 */
public record LoadReport(List<Artifact> artifacts, Optional<NothingAssembled> nothingAssembled) {

    /**
     * 一份只读的启动计数（给界面/启动器渲染用）：三个数的**唯一合成点**就是这里。
     *
     * @param loaded 进了运行期的件数 = {@code FULLY_EFFECTIVE} + {@code PARTIALLY_EFFECTIVE}
     * @param total  本次识别的全部件数（= {@code artifacts.size()}）
     * @param gaps   有缺口的件数 = {@code PARTIALLY_EFFECTIVE} 的件数
     */
    public record Summary(int loaded, int total, int gaps) {}

    /**
     * 三个数的只读取值。<b>{@code REFUSED} 不计入 {@code loaded}</b>——它没进运行期，
     * 把它算成「已加载」会让界面上的 {@code loaded/total} 与真实情况对不上，而那是玩家唯一能看见的一行。
     *
     * <p>为什么它必须在这里：`host/**` 只允许转发，不允许二次计算；三个数的合成点放在两处，
     * 迟早出现「界面数与报告数不一致」，而那时没人知道该信哪一个。
     */
    public Summary summary() {
        int full = 0;
        int partial = 0;
        for (Artifact artifact : artifacts) {
            Verdict verdict = artifact.verdict();
            if (verdict == Verdict.FULLY_EFFECTIVE) {
                full++;
            } else if (verdict == Verdict.PARTIALLY_EFFECTIVE) {
                partial++;
            }
        }
        return new Summary(full + partial, artifacts.size(), partial);
    }


    /**
     * 一次**没有装配出任何制品**的加载：不是「每一件都被拒」，而是「没有一件被交给加载器」。
     *
     * <p>为什么要单独一个状态、而不是拿空制品表表示：空制品表在报表里与「这次一件模组都没装」长得一模一样，
     * 而这两种结局的责任完全不同——前者要玩家看我们的错误码，后者是玩家自己没放模组。真实事故：
     * 一次死在 {@code HOST_LOADER_UNRESOLVED} 的启动，整批拒绝那一路给每一件都盖了
     * {@code Verdict.REFUSED}，于是「没跑起来」在报告里读成「每一件都被拒了」——项目明令禁止的那条。
     *
     * @param code   触发它的码（{@code HOST_LOADER_UNRESOLVED} 这类），不许为空
     * @param detail 人话原因：这一刻我们手上确定的事实
     */
    public record NothingAssembled(String code, String detail) {
        public NothingAssembled {
            if (code == null || code.isBlank()) {
                throw new IllegalArgumentException("没装配出制品也要写清触发它的码: code");
            }
            if (detail == null || detail.isBlank()) {
                throw new IllegalArgumentException("没装配出制品也要写清原因: detail");
            }
        }
    }

    public LoadReport {
        Objects.requireNonNull(nothingAssembled, "nothingAssembled");
        List<Artifact> sorted = new ArrayList<>(List.copyOf(Objects.requireNonNull(artifacts, "report.artifacts")));
        sorted.sort(Comparator.comparing(Artifact::name));
        Set<String> names = new LinkedHashSet<>();
        for (Artifact artifact : sorted) {
            if (!names.add(artifact.name())) {
                throw new IllegalArgumentException("同一件制品在一份报表里只能出现一次: " + artifact.name());
            }
        }
        artifacts = List.copyOf(sorted);
        if (nothingAssembled.isPresent() && !artifacts.isEmpty()) {
            // 「一件都没装配出来」与「有制品行」不可能同时成立：同时成立说明有调用点又把空集合摊成了每件一行。
            throw new IllegalArgumentException(
                    "报表自相矛盾：既说一件都没装配出来，又有 " + artifacts.size() + " 个制品行");
        }
    }

    /** 有制品行的报表（绝大多数出口）。 */
    public LoadReport(List<Artifact> artifacts) {
        this(artifacts, Optional.empty());
    }

    /** 本次有没有装配出任何制品：false 时 {@link #nothingAssembled()} 必须有原因，读的人不必猜。 */
    public boolean assembled() {
        return nothingAssembled.isEmpty();
    }

    /** 制品级结论：模组到底生效了多少。 */
    public enum Verdict {
        /** 声明的注入、注册、订阅全部生效，且没有缺口。 */
        FULLY_EFFECTIVE,
        /** 一部分生效、一部分没生效（带码拒绝或缺口）。**必须逐条列出差在哪**。 */
        PARTIALLY_EFFECTIVE,
        /** 一件都没生效：制品被拒绝加载，或声明的每一项都被拒绝。 */
        REFUSED,
        /** 没观察到任何记录，或记录不足以判定。不许当成生效。 */
        UNKNOWN
    }

    /**
     * 制品的来源加载器。**按来源格式作答**，不按运行时主导——Fabric 料答 Fabric，Forge 料答 Forge。
     */
    public enum Loader {
        FABRIC,
        FORGE,
        NEOFORGE,
        UNKNOWN
    }

    /** 明细的四种来源。 */
    public enum Kind {
        INJECTION,
        /**
         * 入口点这一维：模组声明的 {@code ModInitializer#onInitialize} 这类入口有没有真的被执行。
         *
         * <p>加它之前，一件「入口点跑成功、没有声明 mixin」的制品在报表里等于「算不清」——
         * 因为唯一的那一维（注入）是 {@link StepStatus#NOT_APPLICABLE}，聚合拿不到任何正例。
         * **把跑成功的一维漏出模型，就是在报表上抹掉自己的成绩，并把读者引向一个不存在的缺口。**
         */
        ENTRYPOINT,
        REGISTRATION,
        SUBSCRIPTION,
        GAP,
        /** 制品级的一条结论（如整体被拒绝的原因）。 */
        ARTIFACT
    }

    /**
     * 单条明细的状态。
     *
     * <p>{@code APPLIED}/{@code REGISTERED}/{@code DISPATCHED} 是正例；{@code LOCATED} 表示解析到了目标
     * 却没落在字节码上（这正是玩家会少功能的状态）；{@code REFUSED}/{@code NOT_REGISTERED}/
     * {@code NOT_DISPATCHED}/{@code GAP} 是负例；{@code SKIPPED} 是有意跳过（目标由平台提供等），
     * 也必须留痕；{@code UNKNOWN} 是算不出来，理由写进 {@code detail}。
     */
    public enum StepStatus {
        APPLIED,
        LOCATED,
        REFUSED,
        SKIPPED,
        REGISTERED,
        NOT_REGISTERED,
        DISPATCHED,
        NOT_DISPATCHED,
        GAP,
        /**
         * 本来做了、后来被后续步骤覆盖：既不是拒绝，也不是缺口。
         *
         * <p>存在的理由是一个真实形态：同一方法上 A 的 {@code @Overwrite} 会把 B 已插入的回调整块换掉，
         * 而两条账各记 {@code APPLIED}——不崩、静默少功能、台账全绿。这一档必须是**独立值**：
         * 并进 {@code APPLIED} 就是替那份被覆盖的注入撒谎，并进拒绝又不是真的拒绝了。
         */
        SUPERSEDED,
        /**
         * 这件制品压根没有这一维：没有声明任何 mixin 配置的制品，注入那一栏就是「不适用」。
         *
         * <p>存在的理由是实测踩出来的：cloth_config 没有声明 mixin，台账自然是空的，而空台账原来只会落
         * {@link #UNKNOWN}——于是报表说「算不清」，真相是「这一维不存在」。**「没有」是正面事实，
         * 「算不清」是我们的视野问题**，两者混一个值，读报表的人就该去查一个根本不存在的缺口。
         */
        NOT_APPLICABLE,
        UNKNOWN;

        public boolean positive() {
            return this == APPLIED || this == REGISTERED || this == DISPATCHED;
        }

        public boolean negative() {
            return this == REFUSED || this == NOT_REGISTERED || this == NOT_DISPATCHED || this == GAP;
        }

        /**
         * 这一处功能<b>没有落地</b>：{@code negative()} 之外还要算上「按上游宽容放行、但确实没生效」。
         *
         * <p>{@code SKIPPED} 单独成一支，因为它既不是拒绝（上游明说可以缺席）也不是生效：
         * 「零匹配但 `require=0` 不报错」的注入点，玩家少的是功能。把它漏在计数之外，就会出现
         * 「一条 APPLIED + 一条 SKIPPED」推出 `FULLY_EFFECTIVE`——启动摘要同时列着「我们放弃了这一处」，
         * 结论却说「全部生效」。那是把缺口算成 PASS，本仓库明确禁止的并轨。
         */
        public boolean notEffective() {
            return negative() || this == SKIPPED || this == SUPERSEDED;
        }
    }

    /**
     * 一条明细。
     *
     * @param kind    明细来源
     * @param subject 具体是哪个注入/哪个注册项/哪条缺口（人读得懂的写法）
     * @param status  状态；{@code UNKNOWN} 时必须由 {@code detail} 说明为什么算不出来
     * @param code    拒绝码或缺口码；正例与 {@code UNKNOWN} 时为 null
     * @param detail  人话理由；正例可以为 null，负例与 {@code UNKNOWN} 不许为 null
     */
    /**
     * 一件制品的身份三样：模组 id、版本、作者。
     *
     * <p><b>来源只有一个</b>：转换结果（UMIR 里已经有 id 与版本）。模组屏只读报告，不许自己再去 jar 里
     * 解析一遍——两处解析必然漂移，而且玩家看到的是屏幕，不是日志。
     *
     * <p>三种结局在数据里是三个值，不靠文字区分：
     * <ul>
     *   <li>解析成功：{@code modId} 来自制品声明；</li>
     *   <li><b>没有声明</b>：{@code authors} 为空列表（这是合法的「没写」），{@code modVersion} 为空串；</li>
     *   <li><b>声明了但读不懂</b>：写 {@code UNKNOWN}，并由 {@link #code()} 带出我们的码，不许静默当没有。</li>
     * </ul>
     */
    public record Identity(String modId, String modVersion, List<String> authors, String code) {

        /** 身份未知时模组屏显示的占位值：是一个明确的值，不是空白。 */
        public static final String UNKNOWN = "UNKNOWN";

        public Identity {
            Objects.requireNonNull(modId, "identity.modId");
            Objects.requireNonNull(modVersion, "identity.modVersion");
            authors = List.copyOf(Objects.requireNonNull(authors, "identity.authors"));
        }

        /** 还没接上身份的产出点用它：三样都标未知，并带上码，屏幕上不会看起来像「没有作者」。 */
        public static Identity unknown() {
            return new Identity(UNKNOWN, UNKNOWN, List.of(), CapabilityGapCodes.Code.MOD_IDENTITY_UNKNOWN.code());
        }

        /** 转换结果给的三样；作者可以为空（制品没写），id 与版本不许为空串——那说明调用方传错了。 */
        public static Identity of(String modId, String modVersion, List<String> authors) {
            requireText(modId, "identity.modId");
            Objects.requireNonNull(modVersion, "identity.modVersion");
            return new Identity(modId, modVersion, authors == null ? List.of() : authors, null);
        }

        /** 一行写法，供模组屏与验收脚本共用：{@code id=… version=… authors=a,b}。 */
        public String describe() {
            return "id=" + modId + " version=" + modVersion + " authors="
                    + (authors.isEmpty() ? "-" : String.join(",", authors));
        }
    }

    public record Detail(Kind kind, String subject, StepStatus status, String code, String detail) {

        public Detail {
            Objects.requireNonNull(kind, "detail.kind");
            requireText(subject, "detail.subject");
            Objects.requireNonNull(status, "detail.status");
            if (status.negative() || status == StepStatus.LOCATED || status == StepStatus.UNKNOWN) {
                requireText(detail, "detail.detail（" + status + " 必须写出理由，否则这一条无法解释给玩家）");
            }
            if (status.negative() && kind != Kind.GAP) {
                requireText(code, "detail.code（负例必须带码，否则报表按码聚合时它会落进「其它」）");
            }
        }
    }

    /**
     * 一件制品的一行。
     *
     * @param name    制品文件名（报表里唯一稳定的标识）
     * @param loader  来源格式；判不出来时是 {@link Loader#UNKNOWN}，不许猜
     * @param verdict 制品级结论
     * @param details 逐条明细，按 {@code kind → subject → status → code} 固定排序
     */
    public record Artifact(String name, Loader loader, Verdict verdict, List<Detail> details, Identity identity) {

        /**
         * 老形态（没有身份三样）：等价于「身份未知」。
         *
         * <p>为什么要它而不是把 identity 设成可空：模组屏要显示 id / 版本 / 作者，缺一个就得有明确值——
         * 「未知」是一个值，null 不是。产出点还没接上身份时走这条，屏幕上显示 UNKNOWN，而不是空白。
         */
        public Artifact(String name, Loader loader, Verdict verdict, List<Detail> details) {
            this(name, loader, verdict, details, Identity.unknown());
        }

        private static final Comparator<Detail> ORDER = Comparator.comparing((Detail item) -> item.kind().name())
                .thenComparing(Detail::subject)
                .thenComparing(item -> item.status().name())
                .thenComparing(item -> item.code() == null ? "" : item.code());

        public Artifact {
            requireText(name, "artifact.name");
            Objects.requireNonNull(loader, "artifact.loader");
            Objects.requireNonNull(verdict, "artifact.verdict");
            Objects.requireNonNull(identity, "artifact.identity");
            List<Detail> sorted = new ArrayList<>(List.copyOf(Objects.requireNonNull(details, "artifact.details")));
            sorted.sort(ORDER);
            details = List.copyOf(sorted);
            if (verdict == Verdict.UNKNOWN && details.stream().noneMatch(item -> item.status() == StepStatus.UNKNOWN)) {
                throw new IllegalArgumentException(
                        "artifact.verdict=UNKNOWN 必须在明细里写出为什么判定不了（" + name + "）：结论是算出来的，不是填的；"
                                + "该补的是一条 StepStatus.UNKNOWN 明细——产出侧见 host/LoadReportWriter 的装配点，"
                                + "那里才知道这一步为什么判不了");
            }
            if (verdict == Verdict.PARTIALLY_EFFECTIVE
                    && details.stream().noneMatch(item -> item.status().notEffective())
                    && details.stream().noneMatch(item -> item.status() == StepStatus.LOCATED)) {
                throw new IllegalArgumentException(
                        "artifact.verdict=PARTIALLY_EFFECTIVE 但没有一条没生效的明细（" + name + "）：部分生效必须能指出差在哪");
            }
        }

        /** 由明细推出结论：没有正例 → 拒绝；正负都有 → 部分；全正 → 完全生效；一条都没有 → 不知道。 */
        public static Verdict deriveVerdict(List<Detail> details) {
            if (details.isEmpty()) {
                return Verdict.UNKNOWN;
            }
            long positive = details.stream().filter(item -> item.status().positive()).count();
            long negative = details.stream()
                    .filter(item -> item.status().notEffective() || item.status() == StepStatus.LOCATED)
                    .count();
            long unknown = details.stream().filter(item -> item.status() == StepStatus.UNKNOWN).count();
            if (unknown > 0 && positive == 0 && negative == 0) {
                return Verdict.UNKNOWN;
            }
            if (positive == 0) {
                return Verdict.REFUSED;
            }
            if (negative > 0 || unknown > 0) {
                return Verdict.PARTIALLY_EFFECTIVE;
            }
            return Verdict.FULLY_EFFECTIVE;
        }

        /**
         * <b>已经进运行期</b>的制品的结论：这里不可能出现 {@link Verdict#REFUSED}。
         *
         * <p>与 {@link #deriveVerdict} 的分工是「这一件有没有交给加载器」这个事实：没交出去的才可能
         * 是 {@code REFUSED}；交给了加载器的，一条都没生效只能说明「带着缺口在里面跑」——
         * 按两条轴的口径那是 {@link Verdict#PARTIALLY_EFFECTIVE}（进了运行期、有缺口），不是
         * {@code UNKNOWN}。原先这里由调用方把 {@code REFUSED} 折成 {@code UNKNOWN}，代价是实测里
         * cloth_config 那种「入口点因缺垫片失败、游戏继续」被报表说成「算不清」——**它算得清，是我们记错轴了**。
         */
        public static Verdict deriveDelivered(List<Detail> details) {
            if (details.isEmpty()) {
                return Verdict.UNKNOWN;
            }
            long positive = details.stream().filter(item -> item.status().positive()).count();
            long negative = details.stream()
                    .filter(item -> item.status().notEffective() || item.status() == StepStatus.LOCATED)
                    .count();
            long unknown = details.stream().filter(item -> item.status() == StepStatus.UNKNOWN).count();
            if (unknown > 0 && positive == 0 && negative == 0) {
                return Verdict.UNKNOWN;
            }
            if (positive == 0 && negative == 0) {
                // 明细只有「不适用」与「有意跳过」：进来了，但没有任何一条能证明它生效。
                return Verdict.UNKNOWN;
            }
            return negative > 0 || unknown > 0 ? Verdict.PARTIALLY_EFFECTIVE : Verdict.FULLY_EFFECTIVE;
        }

        /** 用一条 UNKNOWN 明细交代「为什么这一件没有结论」。 */
        public static Artifact unknown(String name, Loader loader, String why) {
            return new Artifact(
                    name,
                    loader,
                    Verdict.UNKNOWN,
                    List.of(new Detail(Kind.ARTIFACT, name, StepStatus.UNKNOWN, null, why)));
        }
    }

    public static LoadReport empty() {
        return new LoadReport(List.of());
    }

    public boolean isEmpty() {
        return artifacts.isEmpty();
    }

    /**
     * 出口一：启动摘要里「本次加载我们放弃了什么」那一节。
     *
     * <p>逐行不聚合，且**只列没生效的**——把生效的也列出来会把真正要看的东西埋掉。
     * 一件制品哪怕全部生效，也仍然占一行结论行：玩家要知道它被算了进去，而不是被静默跳过。
     */
    public List<String> abandonedLines() {
        List<String> lines = new ArrayList<>();
        for (Artifact artifact : artifacts) {
            List<Detail> losses = artifact.details().stream()
                    .filter(item -> item.status().negative()
                            || item.status() == StepStatus.LOCATED
                            || item.status() == StepStatus.SKIPPED
                            || item.status() == StepStatus.SUPERSEDED
                            || item.status() == StepStatus.UNKNOWN)
                    .toList();
            if (losses.isEmpty()) {
                lines.add(artifact.name() + "（" + artifact.loader() + "）：全部生效，没有放弃任何东西");
                continue;
            }
            for (Detail loss : losses) {
                StringBuilder line = new StringBuilder();
                line.append(artifact.name())
                        .append("（")
                        .append(artifact.loader())
                        .append("）：")
                        .append(kindLabel(loss.kind()))
                        .append(' ')
                        .append(loss.subject())
                        .append(" → ")
                        .append(statusLabel(loss.status()));
                if (loss.code() != null) {
                    line.append(" [").append(loss.code()).append(']');
                }
                if (loss.detail() != null) {
                    line.append("：").append(loss.detail());
                }
                lines.add(line.toString());
            }
        }
        return List.copyOf(lines);
    }

    private static String kindLabel(Kind kind) {
        return switch (kind) {
            case INJECTION -> "注入";
            case ENTRYPOINT -> "入口点";
            case REGISTRATION -> "注册";
            case SUBSCRIPTION -> "订阅";
            case GAP -> "能力缺口";
            case ARTIFACT -> "制品";
        };
    }

    private static String statusLabel(StepStatus status) {
        return switch (status) {
            case APPLIED -> "已生效";
            case LOCATED -> "定位到但没落到字节码";
            case REFUSED -> "被拒绝";
            case SKIPPED -> "有意跳过";
            case REGISTERED -> "已进注册表";
            case NOT_REGISTERED -> "没进注册表";
            case DISPATCHED -> "已派发";
            case NOT_DISPATCHED -> "没派发";
            case GAP -> "缺口";
            case SUPERSEDED -> "被后续步骤覆盖（本来做了，没留下效果）";
            case NOT_APPLICABLE -> "不适用（这件制品没有这一维）";
            case UNKNOWN -> "算不出来";
        };
    }

    /** 各结论的件数，供摘要表头与 Mods 屏顶部使用；键按枚举顺序固定。 */
    public Map<Verdict, Integer> verdictCounts() {
        Map<Verdict, Integer> counts = new LinkedHashMap<>();
        for (Verdict verdict : Verdict.values()) {
            counts.put(verdict, 0);
        }
        for (Artifact artifact : artifacts) {
            counts.merge(artifact.verdict(), 1, Integer::sum);
        }
        return counts;
    }

    /** 逐码计数，供「缺口是债」那一栏：键按字典序固定。 */
    public Map<String, Integer> codeCounts() {
        Map<String, Integer> counts = new TreeMap<>();
        for (Artifact artifact : artifacts) {
            for (Detail detail : artifact.details()) {
                if (detail.code() != null) {
                    counts.merge(detail.code(), 1, Integer::sum);
                }
            }
        }
        return counts;
    }

    /**
     * 报告里「这一次运行」的标识：{@code run.pid} + {@code run.jvmStartedAtMillis}。
     *
     * <p><b>为什么不用文件的修改时间。</b>「盘上这份报告是不是本次写的」曾经按 {@code mtime >= 启动时刻} 判，
     * 实测四次启动里三次读到上一轮的逐件状态——只要有任何一步在本次启动之后碰过那个文件（复制夹具、
     * 打包脚本、同步盘），判据就翻成「本轮」。那是「文件存在就当本轮」的变体：**它答的是「文件新不新」，
     * 而问题问的是「谁写的」**。写方与读方同在一个启动进程里，所以进程身份（pid + JVM 启动时刻）
     * 是这个问题唯一确切的答案，且不需要两边约定任何东西。
     *
     * <p>pid 会被系统复用，所以两个字段一起比：同一个 pid 还要同一次 JVM 启动。
     */
    public static void putRunIdentity(ObjectNode root) {
        ObjectNode run = root.putObject("run");
        run.put("pid", ProcessHandle.current().pid());
        run.put("jvmStartedAtMillis", jvmStartedAtMillis());
    }

    /** 这份报告的 {@code run} 是不是当前这个进程写的；没有 {@code run} 字段一律不是。 */
    public static boolean writtenByThisRun(com.fasterxml.jackson.databind.JsonNode root) {
        var run = root.path("run");
        return run.path("pid").asLong(-1L) == ProcessHandle.current().pid()
                && run.path("jvmStartedAtMillis").asLong(-1L) == jvmStartedAtMillis();
    }

    private static long jvmStartedAtMillis() {
        return ProcessHandle.current().info().startInstant().map(Instant::toEpochMilli).orElse(-1L);
    }

    /** 出口二的数据形状：{@code unimute-report.json} 的内容。 */
    public ObjectNode toJson() {
        ObjectMapper mapper = new ObjectMapper();
        ObjectNode root = mapper.createObjectNode();
        root.put("reportVersion", 1);
        putRunIdentity(root);
        nothingAssembled.ifPresent(state -> {
            ObjectNode node = root.putObject("nothingAssembled");
            node.put("code", state.code());
            node.put("detail", state.detail());
        });
        ObjectNode counts = root.putObject("verdictCounts");
        verdictCounts().forEach((verdict, count) -> counts.put(verdict.name(), count));
        ObjectNode codes = root.putObject("codeCounts");
        codeCounts().forEach(codes::put);
        ArrayNode array = root.putArray("artifacts");
        for (Artifact artifact : artifacts) {
            ObjectNode node = array.addObject();
            node.put("name", artifact.name());
            node.put("loader", artifact.loader().name());
            node.put("verdict", artifact.verdict().name());
            node.put("modId", artifact.identity().modId());
            node.put("modVersion", artifact.identity().modVersion());
            ArrayNode authors = node.putArray("authors");
            artifact.identity().authors().forEach(authors::add);
            putOptional(node, "identityCode", artifact.identity().code());
            ArrayNode details = node.putArray("details");
            for (Detail detail : artifact.details()) {
                ObjectNode item = details.addObject();
                item.put("kind", detail.kind().name());
                item.put("subject", detail.subject());
                item.put("status", detail.status().name());
                putOptional(item, "code", detail.code());
                putOptional(item, "detail", detail.detail());
            }
        }
        return root;
    }

    private static void putOptional(ObjectNode node, String field, String value) {
        if (value == null) {
            node.putNull(field);
        } else {
            node.put(field, value);
        }
    }

    /** 把一份 JSON 解析回模型，供 Mods 屏与验收脚本共用同一套读法。 */
    public static LoadReport fromJson(String json) throws IOException {
        ObjectMapper mapper = new ObjectMapper();
        var root = mapper.readTree(json);
        List<Artifact> artifacts = new ArrayList<>();
        for (var node : root.path("artifacts")) {
            List<Detail> details = new ArrayList<>();
            for (var item : node.path("details")) {
                details.add(new Detail(
                        Kind.valueOf(item.path("kind").asText()),
                        item.path("subject").asText(),
                        StepStatus.valueOf(item.path("status").asText()),
                        item.path("code").isNull() ? null : item.path("code").asText(),
                        item.path("detail").isNull() ? null : item.path("detail").asText()));
            }
            List<String> authors = new ArrayList<>();
            for (var author : node.path("authors")) {
                authors.add(author.asText());
            }
            artifacts.add(new Artifact(
                    node.path("name").asText(),
                    Loader.valueOf(node.path("loader").asText()),
                    Verdict.valueOf(node.path("verdict").asText()),
                    details,
                    new Identity(
                            node.path("modId").asText(Identity.UNKNOWN),
                            node.path("modVersion").asText(Identity.UNKNOWN),
                            authors,
                            node.path("identityCode").isNull() || node.path("identityCode").isMissingNode()
                                    ? null
                                    : node.path("identityCode").asText())));
        }
        var state = root.path("nothingAssembled");
        java.util.Optional<NothingAssembled> nothing = state.isObject()
                ? java.util.Optional.of(new NothingAssembled(
                        state.path("code").asText(), state.path("detail").asText()))
                : java.util.Optional.empty();
        return new LoadReport(artifacts, nothing);
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " 不能为空：报表里省掉的字段等于隐藏");
        }
    }
}
