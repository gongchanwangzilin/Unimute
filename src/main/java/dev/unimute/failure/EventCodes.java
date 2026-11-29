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

    /** 全部事件码，供摘要与审计遍历；顺序固定。 */
    private static final List<String> ALL = List.of(METADATA_STUB_IGNORED, HYBRID_FORMAT_CHOSEN);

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
