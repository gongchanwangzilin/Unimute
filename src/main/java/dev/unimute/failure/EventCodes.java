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
            REPORT_STALE);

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
