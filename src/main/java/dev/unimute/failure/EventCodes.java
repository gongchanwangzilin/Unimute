package dev.unimute.failure;

import java.util.List;

/**
 * 记账事件码：我们**看到了、并且做了判断**，但它不是一次拒绝。
 *
 * <p>为什么要有这个类型，而不是把它们也塞进 {@link CapabilityGapCodes} 或 {@code Refusals}：
 * 拒绝码会进 {@link RefusalTally} 的四个桶，而通过率的分母就是这些桶。把「我们忽略了作者故意放的
 * 加载器桩」记成一次拒绝，等于**用自己的记账把自己的通过率判死**。这两类东西必须在类型上分开，
 * 而不是靠人记得别混。
 *
 * <p>与拒绝码的三条区别，写在这里是为了让下一个新增事件码的人不必猜：
 *
 * <ol>
 *   <li>它不是失败：制品继续加载，判决不受影响；</li>
 *   <li>它必须出现在启动摘要的「本次加载我们放弃了什么 / 我们看见了什么」那一节；</li>
 *   <li>它不许有 {@code clause}（条款是给拒绝用的判据），也不许被 {@link RefusalTally#bucketOf} 认出来。</li>
 * </ol>
 */
public final class EventCodes {

    /**
     * 制品里有一份**未被代码实质化**的加载器描述符，判为作者放的误导桩，忽略并留痕。
     *
     * <p>真实样本：{@code journeymap-forge-1.20.1-6.0.8.jar} 里带一份
     * {@code fabric.mod.json}（{@code id="journeymap-wrongloader"}、{@code version="not a fabric mod"}、
     * 入口点指向 {@code journeymap.common.FabricError}），而 jar 内引用 {@code net/fabricmc} 的次数是 0——
     * 作者就是想让装错加载器的 Fabric 玩家看到报错。
     *
     * <p>判据：**描述符只有被代码实质化才算一次加载器声明**。否则按桩忽略、继续加载——
     * 否则一个纯正 Forge 模组会被我们自己判成 hybrid 然后误拒。
     */
    public static final String METADATA_STUB_IGNORED = "METADATA_STUB_IGNORED";

    /**
     * 一份制品同时被两种加载器的描述符**实质化**（且 id 相同），我们选一种格式加载。
     *
     * <p>这是正常结局，不是拒绝：两个加载器各自只读自己那份描述符，我们从一份 jar 同时跑两套入口
     * 会双注册，正好撞「重名一律拒绝」。所以选一种、把另一侧打进「放弃了什么」。
     */
    public static final String HYBRID_FORMAT_CHOSEN = "HYBRID_FORMAT_CHOSEN";

    /**
     * 我们判出了制品的来源格式（用哪家的描述符装载它），依据写在同一行里。
     *
     * <p>为什么算事件而不是拒绝：这是**分类成功**的记账。它给「这件制品按哪种格式装载」留下可复核的
     * 一行（{@code by=evidence} 还是 {@code by=tie}），而判决本身照旧由后面的阶段决定。
     * 少了它，报表只剩结果、没有判据，出了错只能重跑一遍才知道当时凭什么这么判。
     */
    public static final String CLASSIFY_CHOICE = "CLASSIFY_CHOICE";

    /**
     * 两种格式的证据**打平**，我们按固定次序兜底选了一种。
     *
     * <p>平票不是失败，但它必须留痕：兜底选错的话，后面的拒绝理由会指错方向，而日志里看不出
     * 「这一步本来就没判出来」。所以它单独成码，与 {@link #CLASSIFY_CHOICE} 分开——一条是判出来了，
     * 一条是没判出来但按规则落地。
     */
    public static final String CLASSIFY_TIE = "CLASSIFY_TIE";

    /**
     * 一件制品按哪种格式装载**判不出来**（两种描述符都没有，或都没有被代码实质化）。
     *
     * <p>归我方视野不足、不是模组缺陷：判不出来时按既定口径带缺口继续加载（判决
     * {@code PARTIALLY_EFFECTIVE}），不是整件拒绝。这个码是那件事唯一的痕迹。
     */
    public static final String CLASSIFY_UNKNOWN = "CLASSIFY_UNKNOWN";

    /**
     * 启动器给出的证据与制品自己的声明**互相矛盾**（例如启动器说这是 Fabric 制品，而 jar 里只有
     * Forge 描述符被实质化）。
     *
     * <p>矛盾不是谁错，而是「我们按哪一个装」必须选一个并说明。所以它记事件、进启动摘要的
     * 「我们看见了什么」那一节，由读取的人看到分歧在哪两条证据之间。
     */
    public static final String LAUNCHER_CONTRADICTS_ARTIFACT = "LAUNCHER_CONTRADICTS_ARTIFACT";

    /**
     * 本次报告确实写了，但里面没有这一件制品。
     *
     * <p>三态之一，与 {@link #REPORT_PENDING}、{@link #REPORT_STALE} 是**三件事**，不许合成一个：
     * 这一条说明「报告是我们的，但这一件没进报告」——那是我们少写了，不是文件旧了。
     */
    public static final String REPORT_ENTRY_MISSING = "REPORT_ENTRY_MISSING";

    /**
     * 本次启动还没产出报告（启动早期，盘上压根没有）。
     *
     * <p>正常状态，不是缺陷：等一会就好。把它与 {@link #REPORT_STALE} 合成一个码，启动早期的正常
     * 状态就会被读成「读到了旧账」，而读者会以为这一轮的结论没写下来。
     */
    public static final String REPORT_PENDING = "REPORT_PENDING";

    /**
     * 盘上那份报告是**别的进程**写的（上一次启动留下的），已忽略。
     *
     * <p>判「本轮」的依据是报告里的 {@code run} 身份（pid + JVM 启动时刻），不是文件修改时间：
     * 后者答的是「文件新不新」，而这里问的是「谁写的」。实测四次启动三次读上一轮的逐件状态，
     * 就因为中间有一步把旧文件碰新了。
     *
     * <p>为什么算事件而不是拒绝：没加载任何东西失败，制品照常处理；它只说明**界面这一格**的结论
     * 暂时取不到，且原因可复算。
     */
    public static final String REPORT_STALE = "REPORT_STALE";

    /**
     * 这件制品**不是模组**，而是库（或只装着内嵌 jar 的外壳），按取证结论跳过装载。
     *
     * <p>只在**正面证据**成立时产出：{@code FMLModType ∈ {LIBRARY, GAMELIBRARY, LANGPROVIDER}}，
     * 或外层没有任何描述符但确实装着内嵌 jar。纯「什么都没找到」不在此列——那仍然按
     * {@code MOD_METADATA_MISSING} + {@code MOD_DEFECT} 拒。**没有正面证据的「不是模组」是猜**，
     * 用它兜「我们看不懂」会把误杀记成正常跳过。
     */
    public static final String LIBRARY_ARTIFACT_SKIPPED = "LIBRARY_ARTIFACT_SKIPPED";

    /**
     * 这件制品里**有 N 条反射字符串**——「用字符串反射找类/成员」的计数。
     *
     * <p>这是**观测，不是债**。反射字符串是我们用来判「模组会不会在运行期去找一个我们看不见的名字」的
     * 输入面之一；数出多少条只说明这件的面积，不说明我们做错了什么。
     *
     * <p>为什么必须单独成码、而且必须算事件：第一版把条数写进了 {@code notes}，而
     * {@code HostLauncher#nestedGaps} 是**每行都变缺口**的，于是一件正常模组只要写上这个数就
     * {@code gaps>0}，按既定口径立刻从 PASS 掉成「部分生效（我方债）」——xaerominimap 47 条、
     * lithium 8 条差点全被这么算掉。**只有「有类读不出来」才是债**，那条走
     * {@link dev.unimute.failure.CapabilityGapCodes}，不在这里。
     */
    public static final String REFLECTIVE_SYMBOLS = "REFLECTIVE_SYMBOLS";

    /**
     * 用制品文件名里的版本号标签补出了目标版本（描述符没写或写得不足时）。
     *
     * <p>算事件而不是拒绝：这是我们**怎么判出来的**的记账。标签与证据冲突时另见
     * {@link #VERSION_TAG_CONTRADICTS_EVIDENCE}——那条说的是「标签与描述符互相矛盾」，这条说的是
     * 「只有标签可用」。
     */
    public static final String CLASSIFY_VERSION_TAG = "CLASSIFY_VERSION_TAG";

    /**
     * 文件名里的版本标签与描述符里的证据**互相矛盾**：标签不采纳，按描述符判，并把两边原文写进同一行。
     *
     * <p>不许静默采纳任意一边——采纳标签会把写错文件名的 1.21 制品放进 1.20.1，采纳证据会把
     * 「作者只改了文件名」的正常制品判成不兼容。两种结局都要能被人复核。
     */
    public static final String VERSION_TAG_CONTRADICTS_EVIDENCE = "VERSION_TAG_CONTRADICTS_EVIDENCE";

    /**
     * 实例目录里**没有任何整合包清单**：`modrinth.index.json` 与 `manifest.json` 都不在。
     *
     * <p>这是常见结局而不是异常：启动器装完包之后通常只留一个版本 id，清单本身不保留。
     * 所以它必须进摘要而不是进拒绝——把「玩家机器上没有这个文件」记成一次拒绝，等于给玩家
     * 造一个不存在的错，并且会把通过率的分母判死。它的唯一用途是让下一条判据能区分
     * 「我们没找」与「找了但不在」。
     *
     * <p>前提：只在**实例根已经确定**之后才打这一行。根都没确定就记 ABSENT，等于把
     * 「我们不知道去哪找」写成「那里没有」。
     */
    public static final String MANIFEST_ABSENT = "MANIFEST_ABSENT";

    /**
     * 同一个实例根下同时存在 mrpack（`modrinth.index.json`）与 CF（`manifest.json`）。
     *
     * <p>两种清单都在，说明这个目录被装过两次或换过包管理器。以 mrpack 为准：它带逐件 sha1，
     * CF 清单只有 projectID/fileID、没有任何内容哈希。这条不是冲突判定，是「我们选了哪一份」
     * 的记账——清单之间没有需要我们裁决的矛盾（跨粒度只筛不造）。
     */
    public static final String MANIFEST_BOTH_PRESENT = "MANIFEST_BOTH_PRESENT";

    /**
     * 文件叫 `manifest.json`，但**不是整合包清单**。
     *
     * <p>真实形态：本机全盘十几个 Edge 组件的 `manifest.json`（`manifestType="component"`），
     * 以及任何别的软件的同名文件。判据是先读 `manifestType`（CF）或 `formatVersion`+`game`（mrpack），
     * 判不出来整份作废——**不许先读别的键再挑着用**。
     */
    public static final String MANIFEST_FOREIGN = "MANIFEST_FOREIGN";

    /**
     * mrpack 的 `formatVersion` 不是 1。
     *
     * <p>与 {@link #MANIFEST_FOREIGN} 分开记：一个是「这不是我们的文件」，一个是「这可能是
     * 未来的我们的文件，我们不猜」。合起来会让「我们有格式演进计划」这件事在报表里消失。
     */
    public static final String MANIFEST_FORMAT_UNSUPPORTED = "MANIFEST_FORMAT_UNSUPPORTED";

    /**
     * 清单里没有 MC 版本（CF 的 `minecraft.version`、mrpack 的 `dependencies.minecraft`）。
     *
     * <p>加载器家族的结论仍然可用，所以这不是「本行无证据」，只是少了版本这一栏。
     */
    public static final String MANIFEST_MINECRAFT_ABSENT = "MANIFEST_MINECRAFT_ABSENT";

    /**
     * mrpack 没有 `dependencies` 对象（CF 没有 `minecraft.modLoaders`）。
     *
     * <p>这一行必须先于 {@link #MANIFEST_NO_LOADER} 出现：前者是「表都没有」，后者是
     * 「表在但里面没有加载器」。合成一条，之后分不出是包的形态老还是我们没读到。
     */
    public static final String MANIFEST_NO_DEPENDENCIES = "MANIFEST_NO_DEPENDENCIES";

    /**
     * 清单在、表也读到了，但**没有任何可用的加载器声明**（前缀全不认识，或 `modLoaders` 为空）。
     *
     * <p>结局是「本行不提供实例级证据」，不是拒绝：模组照常走单件级判据（描述符自述 + 字节证据）。
     * 实例级只筛不造——它没有资格给制品补一个制品自己没写的声明，也没有资格因为自己缺失
     * 就把制品判死。
     */
    public static final String MANIFEST_NO_LOADER = "MANIFEST_NO_LOADER";

    /**
     * 同一份清单里出现多个加载器家族（`modLoaders` 里 forge 与 fabric 并存，或 `dependencies`
     * 里 `fabric-loader` 与 `forge` 并存）。
     *
     * <p>本行不提供证据，也不做裁决：真值由制品自己的描述符给出。这和「模组冲突」不是一回事——
     * 那是两个来源抢同一个 id，这是同一个包说自己有两种跑法。
     */
    public static final String MANIFEST_LOADER_CONFLICT = "MANIFEST_LOADER_CONFLICT";

    /**
     * 加载器 id 的前缀不在白名单里（现在认 `forge` / `neoforge` / `fabric` / `quilt`）。
     *
     * <p>真实形态：`liteloader-1.12.2`。**不猜**：认不出就是认不出，留给
     * {@link #MANIFEST_NO_LOADER} 收尾。猜错一次，等于给整包制品换一套装载格式。
     */
    public static final String MANIFEST_LOADER_UNRECOGNIZED = "MANIFEST_LOADER_UNRECOGNIZED";

    /**
     * 加载器 id 认得出，但家族被**归一**了（`quilt-0.2x` → fabric 家族）。
     *
     * <p>归一必须有痕迹：Quilt 跑 Fabric 制品是事实，但玩家可能在别处看到「这个包是 Quilt 包」，
     * 报表要能解释为什么我们记的是 Fabric。
     */
    public static final String MANIFEST_LOADER_NORMALIZED = "MANIFEST_LOADER_NORMALIZED";

    /**
     * `dependencies` 里有我们不认识的键。
     *
     * <p>mrpack 规范明确写了「将来可能新增 id，实现方必须能处理未知键」。所以这是**合法输入**：
     * 忽略该键、留一行、不崩、不猜它是不是加载器。它与「加载器冲突」分开，因为多一个未知键
     * 不代表多一个声称。
     */
    public static final String MANIFEST_DEPENDENCY_UNKNOWN = "MANIFEST_DEPENDENCY_UNKNOWN";

    /**
     * 清单没有 `files[]`（CF 的 `files`、mrpack 的 `files`）。
     *
     * <p>实例级结论仍然可用，只是拿不到逐件身份。少了这一行，之后「为什么没有 sha1 可用」
     * 只能靠翻日志重推。
     */
    public static final String MANIFEST_FILE_LIST_ABSENT = "MANIFEST_FILE_LIST_ABSENT";

    /**
     * 清单里的一项**缺身份键**：CF 缺 `projectID`/`fileID`，mrpack 缺 `path`/`hashes`。
     *
     * <p>跳过该项、不跳过整份：缺一项身份不等于这份清单在指挥我们做危险的事。整份作废只留给
     * {@link #MANIFEST_PATH_UNSAFE}。
     */
    public static final String MANIFEST_FILE_UNIDENTIFIED = "MANIFEST_FILE_UNIDENTIFIED";

    /**
     * 某项缺某个算法的哈希（`hashes.sha1` 或 `hashes.sha512` 之一缺）。
     *
     * <p>**不许拿另一个算法凑**：sha1 是 Modrinth 反查的入参，用 sha512 顶替会让反查永远
     * 查不到，而结论会被记成「社区没有这个模组」——把我们的入参错误算到社区头上。
     */
    public static final String MANIFEST_HASH_ABSENT = "MANIFEST_HASH_ABSENT";

    /**
     * 清单里的 `files[].path` 越界（`..`、盘符、绝对路径）。
     *
     * <p>结局是**整份作废**，不是丢掉那一项。理由：`path` 在指挥我们往哪写，一项越界就说明这份
     * 清单来源不明——我们没有能力区分「作者写错」与「被篡改」，挑着用等于给敌意输入发一张
     * 部分合格的证。代价很小：实例级只提供提示，废掉之后回落单件级证据，通过率不受影响。
     * 这也与 Schema 一致：JSON Schema 校验整份文档，本来没有「只否掉一项」这个能力。
     */
    public static final String MANIFEST_PATH_UNSAFE = "MANIFEST_PATH_UNSAFE";

    /**
     * 同一个制品里（外层与内嵌 jar）两处声明了同一个模组标识，我们把它们压成一行。
     *
     * <p>为什么是事件不是拒绝：这一行的用途是让「这件制品自己写重了、重在哪两处」在报表里可查。
     * 判决不在这里——同一制品内的重名按 {@link Refusals#MOD_ID_DECLARED_TWICE} 归模组缺陷（不是冲突：
     * 冲突的举证要求「两个互不相同的成员」在「一个制品内部撞车」上永远凑不齐，硬走那条路会被
     * {@code FailureClassifier} 降级成加载器缺陷）。
     */
    public static final String NESTED_MOD_ID_COLLIDES = "NESTED_MOD_ID_COLLIDES";

    /**
     * 一份**没被选型采用**的描述符里声明了能力（目前是 {@code accessWidener}），我们看见了、但没应用。
     *
     * <p><b>为什么必须留痕</b>：选型只决定「谁是主描述符」（依赖、入口点、AW 语义以谁为准），
     * 不决定另一份里的声明就看不见。真实制品 {@code BadOptimizations-3.0.1-1.20.1.jar} 同时带
     * {@code fabric.mod.json}（{@code accessWidener = badoptimizations.accesswidener}，文件在 jar 里也在）
     * 与 Forge 描述符；选型选了 forge，那份 AW 从来没进转换，此前日志里只剩一句 {@code notLoaded=[fabric]}——
     * 读的人看不出「这件制品声明了一处我们没应用的放宽」。
     *
     * <p><b>为什么不应用</b>：应用哪一份属于选型语义（玩家装的是哪条加载器的制品），我们不替玩家做主。
     * 所以这是**事件码**（进启动摘要「我们看见了什么」那一节），**不是**缺口码：
     * 制品照常加载、判决不变，也不进 {@link RefusalTally} 的四个桶——把它当缺口统计，
     * 等于用一行观测去扣自己的通过率。
     */
    public static final String UNSELECTED_DESCRIPTOR_DECLARATION = "UNSELECTED_DESCRIPTOR_DECLARATION";

    /**
     * 放行前的 trace 自检没过：**装配期崩溃标记**，不是拒绝。
     *
     * <p>它讲的是「我们自己装配出来的 trace 不成立」（inputs 为空、记账记重、阶段序列断了）——全由我们生成，
     * 与任何模组的声明无关。所以遇到它我们抛 {@code INTERNAL_DEFECT}（退出码 3），**不产出拒绝判决**：
     * 用拒绝码送进制品判决，等于用我们的 bug 把正常模组判死（appleskin 事故的裁定）。
     *
     * <p>它进本表而**不进拒绝码表**，因此不进 {@code RefusalTally} 的任何桶、不进按码聚合的拒绝分母；
     * {@code RefusalTally} 在入口处对事件码直接抛，这条界线是结构上的，不靠人记得。
     */
    public static final String TRACE_INVALID = "TRACE_INVALID";

    /** 全部事件码，供摘要与审计遍历；顺序固定。 */
    private static final List<String> ALL = List.of(
            METADATA_STUB_IGNORED,
            HYBRID_FORMAT_CHOSEN,
            CLASSIFY_CHOICE,
            CLASSIFY_TIE,
            CLASSIFY_UNKNOWN,
            LAUNCHER_CONTRADICTS_ARTIFACT,
            REPORT_ENTRY_MISSING,
            REPORT_PENDING,
            REPORT_STALE,
            LIBRARY_ARTIFACT_SKIPPED,
            REFLECTIVE_SYMBOLS,
            CLASSIFY_VERSION_TAG,
            VERSION_TAG_CONTRADICTS_EVIDENCE,
            MANIFEST_ABSENT,
            MANIFEST_BOTH_PRESENT,
            MANIFEST_FOREIGN,
            MANIFEST_FORMAT_UNSUPPORTED,
            MANIFEST_MINECRAFT_ABSENT,
            MANIFEST_NO_DEPENDENCIES,
            MANIFEST_NO_LOADER,
            MANIFEST_LOADER_CONFLICT,
            MANIFEST_LOADER_UNRECOGNIZED,
            MANIFEST_LOADER_NORMALIZED,
            MANIFEST_DEPENDENCY_UNKNOWN,
            MANIFEST_FILE_LIST_ABSENT,
            MANIFEST_FILE_UNIDENTIFIED,
            MANIFEST_HASH_ABSENT,
            MANIFEST_PATH_UNSAFE,
            NESTED_MOD_ID_COLLIDES,
            UNSELECTED_DESCRIPTOR_DECLARATION,
            TRACE_INVALID);

    private EventCodes() {}

    /** 全部事件码（不可变，顺序与声明一致）。 */
    public static List<String> all() {
        return ALL;
    }

    /**
     * 这个码是不是**事件码**（而非拒绝码）。
     *
     * <p>拒绝路径与统计都该问它：事件码出现在 {@link RefusalTally} 里就是记账错了，
     * 不是制品错了。
     */
    public static boolean isEventCode(String code) {
        return ALL.contains(code);
    }
}
