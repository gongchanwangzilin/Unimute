package dev.unimute.inject.upstream;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 矩阵每一行的政策判定：归哪一栏、`--strict` 下该不该拒、修完拿哪条上游判据算对齐。
 *
 * <p>为什么要单列一张表而不是嵌在用例里：这三格都是**裁定**（政策），不是形态本身的性质。
 * 主导者 2026-11-29 的裁定把它写死了——上游宽松的地方我们跟着宽松，我们的严格只允许出现在 `--strict` 下。
 * 政策与形态分开存，改裁定只改这一张表，形态清单不动。
 *
 * <p>四栏的定义（互斥，按「该谁改」切，不按「数字好不好看」切）：
 *
 * <ul>
 *   <li>{@link Bucket#FALSE_KILL} <b>误杀</b>：上游放行、我们拒——正常模组被判死。**最高优先修**。</li>
 *   <li>{@link Bucket#HOLE} <b>漏洞</b>：上游拒绝、我们放——坏模组会进来，然后在运行期以 {@code NoSuchFieldError}
 *       一类形式炸，看起来像加载器的错。</li>
 *   <li>{@link Bucket#GAP} <b>能力缺口</b>：那件能力我们完全没有（词表里没这一种、变换里没这条分支），
 *       不是判据松紧问题。</li>
 *   <li>{@link Bucket#ALIGNED} <b>对齐</b>：结局与上游一致（含「两方都拒」）。</li>
 * </ul>
 *
 * <p>误杀与能力缺口都表现为「上游放、我们拒」，区分靠一件可查的事实：**这个形态的原语在仓里有没有**。
 * 有的（{@code ordinal} 分支、逐位形参比对、端点收敛）而判据更严 → 误杀；根本没有的（STORE 端点、
 * NEW 重定向）→ 能力缺口。
 *
 * <p>裁决由 {@link ConformanceRunner} 逐行核对：{@link Entry#bucket()} 与实跑结局矛盾的行会标 {@code 矛盾}，
 * 并由 {@link ConformanceMatrixTest} 判失败。政策写错与形态写错一样不能用。
 */
final class ConformancePolicy {

    /** 四栏。 */
    enum Bucket {

        ALIGNED("对齐"),
        FALSE_KILL("误杀"),
        HOLE("漏洞"),
        GAP("能力缺口");

        private final String label;

        Bucket(String label) {
            this.label = label;
        }

        String label() {
            return label;
        }
    }

    /** `--strict` 下该不该拒。 */
    enum Strict {

        /** 默认放行（记一行「我们放弃了什么」），`--strict` 才拒。误杀与能力缺口都是这一档。 */
        REFUSE_IN_STRICT("--strict 该拒"),

        /** 默认就该拒：上游在这种形态上本来也不放行，等 `--strict` 等于放坏模组进来。 */
        REFUSE_BY_DEFAULT("默认就该拒"),

        /** 没有拒绝动作：这一行本来就与上游一致。 */
        NOT_APPLICABLE("不适用");

        private final String label;

        Strict(String label) {
            this.label = label;
        }

        String label() {
            return label;
        }
    }

    /**
     * 一行政策。
     *
     * @param bucket       归哪一栏
     * @param strict       `--strict` 下该不该拒
     * @param alignedWhen  修完之后拿哪条上游判据算对齐（形如「判据 + 上游 文件:行」）
     * @param probeVerified 该行的分栏由「换值对照实验」判定而不是由这一次运行判定（priority 敏感性）
     * @param selfDefinedOrder 这一行的**次序**是本项目自定的：上游没规定次序，我们的次序不是「对齐上游」的产物。
     *     这类行在矩阵里印成「对齐（次序自定）」，防止下一个人把我们的选择当成上游判据去改别的地方
     */
    record Entry(Bucket bucket, Strict strict, String alignedWhen, boolean probeVerified,
            boolean selfDefinedOrder) {

        static Entry aligned(String alignedWhen) {
            return new Entry(Bucket.ALIGNED, Strict.NOT_APPLICABLE, alignedWhen, false, false);
        }

        /** 落地条数与上游一致，但**先后次序是我们自定的**（上游这一版没有可对齐的次序）。 */
        static Entry alignedWithOwnOrder(String alignedWhen) {
            return new Entry(Bucket.ALIGNED, Strict.NOT_APPLICABLE, alignedWhen, false, true);
        }

        static Entry falseKill(String alignedWhen) {
            return new Entry(Bucket.FALSE_KILL, Strict.REFUSE_IN_STRICT, alignedWhen, false, false);
        }

        static Entry hole(String alignedWhen) {
            return new Entry(Bucket.HOLE, Strict.REFUSE_BY_DEFAULT, alignedWhen, false, false);
        }

        /**
         * 漏洞，但上游也**放行**：差的是我们落下去的那一份（少写、写错处理器、同格选错赢家），
         * 不是阈值。这种行回答「默认就该拒」是错的——上游根本不拒，要修的是选择。
         */
        static Entry holeOfChoice(String alignedWhen) {
            return new Entry(Bucket.HOLE, Strict.NOT_APPLICABLE, alignedWhen, false, false);
        }

        static Entry gap(String alignedWhen) {
            return new Entry(Bucket.GAP, Strict.REFUSE_IN_STRICT, alignedWhen, false, false);
        }

        static Entry gapProbe(String alignedWhen) {
            return new Entry(Bucket.GAP, Strict.REFUSE_IN_STRICT, alignedWhen, true, false);
        }
    }

    private ConformancePolicy() {}

    private static final Map<String, Entry> BY_ID = table();

    static Entry of(String id) {
        Entry entry = BY_ID.get(id);
        if (entry == null) {
            throw new IllegalArgumentException("矩阵行 " + id + " 没有政策条目：每一行都必须回答「归哪一栏 / --strict 该不该拒 / 修完拿什么算对齐」");
        }
        return entry;
    }

    static Set<String> ids() {
        return BY_ID.keySet();
    }

    private static Map<String, Entry> table() {
        Map<String, Entry> map = new LinkedHashMap<>();
        // ---- A @Inject × @At 词表
        map.put("A01", Entry.aligned("MethodHead.find 只认首条指令"));
        map.put("A02", Entry.aligned("BeforeReturn 命中全部 return"));
        map.put("A03", Entry.aligned("BeforeFinalReturn 只命中最后一处 return"));
        map.put("A04", Entry.aligned("BeforeInvoke 的 ordinal 缺省 -1 = 全部匹配"));
        map.put("A05", Entry.aligned("BeforeFieldAccess 按字段访问指令匹配"));
        map.put("A06", Entry.aligned("BeforeFieldAccess 的 opcode 收窄"));
        map.put("A07", Entry.aligned("BeforeNew 按 NEW 指令匹配"));
        map.put("A08", Entry.gap("`points/AfterStoreLocal.java:71` 的 STORE 匹配键进 InjectTransform"));
        map.put("A09", Entry.gap("`points/BeforeLoadLocal.java:78` 的 LOAD 匹配键进 InjectTransform"));
        map.put("A10", Entry.gap("`points/JumpInsnPoint.java:70` 的跳转匹配 + opcode 收窄"));
        map.put("A11", Entry.gap("`points/BeforeConstant.java:226` 的常量匹配"));
        map.put("A12", Entry.gap("`points/AfterInvoke.java:70` 的「调用后写回」匹配"));

        // ---- B ordinal
        map.put("B01", Entry.aligned("BeforeInvoke 的 ordinal 从 0 起算"));
        map.put("B02", Entry.aligned("`injection/At.java:185`：ordinal=-1 等于「不设 ordinal」，返回全部匹配"));
        map.put("B03", Entry.aligned("`points/AfterInvoke.java:54-58` + `points/BeforeConstant.java:232-244`：ordinal 只是匹配集合里的序号，越界 = 这一轮没有目标，按 require/expect 收场（缺省 0 安静跳过），不拒绝、不挪到相邻指令"));

        // ---- C require / expect / required=false
        map.put("C01", Entry.aligned("`struct/InjectionInfo.java:401-402`：require=0 时零匹配不失败；我们落 SKIPPED 台账行、摘要写清放弃了哪一条"));
        map.put("C07", Entry.aligned("`struct/InjectionInfo.java:401`：require 进计划，命中数 ≥ 要求即落地，不整条拒绝"));
        map.put("C02", Entry.aligned("require=1 零匹配 → Critical injection failure"));
        map.put("C08", Entry.aligned("`transformer/MixinConfig.java:87` defaultRequire=0 + `struct/InjectionInfo.java:404`：不写 require 时零匹配不失败"));
        map.put("C03", Entry.hole("`struct/InjectionInfo.java:529`：不足 require 时一处都不写"));
        map.put("C04", Entry.aligned("`struct/InjectionInfo.java:397,524`：expect 只进断言计数，默认不据此拒绝"));
        map.put("C05", Entry.gap("`transformer/MixinConfig.java:417`：required=false 的配置层接进 optionalMixins"));
        map.put("C06", Entry.aligned("Pseudo 目标缺席按可选跳过"));
        map.put("C09", Entry.falseKill("`struct/InjectionInfo.java:387-390` + `:466`：require 只有 > -1 才覆盖配置值，"
                + "-1 保留 defaultRequire=0；只在 injected < required 时硬失败"));
        map.put("C10", Entry.aligned("`struct/InjectionInfo.java:461-464`：expect 只在 DEBUG_INJECTORS 打开时才核对，"
                + "默认不失败——我们连判据都没有，方向一致"));
        map.put("C11", Entry.falseKill("`struct/InjectionInfo.java:393-395`：allow 是「最多接受几处」的上限，"
                + "命中 1 处照样落地；我们的白名单里没有 allow → ELEMENT_UNSUPPORTED"));

        // ---- D @Slice 端点
        map.put("D01", Entry.aligned("MethodSlice 两端闭区间"));
        map.put("D02", Entry.aligned("两端落在同一条指令时区间含该条"));
        map.put("D03", Entry.aligned("冒号说明符 LAST/FIRST"));
        map.put("D04", Entry.aligned("区间反向 → InvalidSliceException"));
        map.put("D05", Entry.gap("`inject/code/MethodSlice.java` 允许 STORE 当端点；`SliceReader` 的 ENDPOINT_KINDS 收下 STORE 并按 AfterStoreLocal 求值"));
        map.put("D06", Entry.aligned("`inject/code/MethodSlice.java:421`：端点找不到 → failValue → 注入点失效"));
        map.put("D07", Entry.aligned("`inject/code/MethodSlice.java:405`：端点说明符缺省 FIRST，取第一条并记下选了哪条"));
        map.put("D08", Entry.aligned("`inject/code/MethodSlice.java:408`：ONE 说明符要求恰好一条匹配"));

        // ---- E 处理器签名
        map.put("E01", Entry.hole("`callback/CallbackInjector.java:277-283`：末位必须是 CallbackInfo，()V 不合法"));
        map.put("E02", Entry.aligned("描述符不符 → Invalid descriptor"));
        map.put("E03", Entry.aligned("返回值必须 void"));
        map.put("E04", Entry.aligned("实例处理器打静态目标 → 上游同样硬失败"));
        map.put("E05", Entry.aligned("`callback/CallbackInjector.java:285`：形参个数必须相等，前缀子集同样不成立"));
        map.put("E06", Entry.aligned("`injection/code/Injector.java:714` canCoerce + `callback/CallbackInjector.java:298-311` 的 @Coerce 通道"));
        map.put("E07", Entry.aligned("simple callback descriptor：只收 CallbackInfo"));

        // ---- F @Redirect
        map.put("F01", Entry.holeOfChoice("实例调用的接收者成为首位形参；当前 `RedirectTransform` 的写入器按绝对指令序号找站点、而站点记的是匹配序号（`4779d3f1`），于是账记 APPLIED、字节码原样——两处度量必须统一成一件事"));
        map.put("F02", Entry.aligned("静态调用就地替换"));
        map.put("F03", Entry.aligned("字段读改写"));
        map.put("F04", Entry.holeOfChoice("字段写改写；同 F01 的度量错配：站点按匹配序号登记、写入器按绝对指令序号找，落点非 #0 时静默不写"));
        map.put("F05", Entry.gap("`injection/invoke/RedirectInjector.java:295,337` 的 NEW 分支（工厂式改写）"));
        map.put("F06", Entry.aligned("描述符不等价 → 拒绝"));
                // F08/F09 的产出一词不差地等于上游那一份，但**到达方式不是优先级**：同格两条 @Redirect 的赢家由
        // 处理器名字母序决定（探针实测：交换优先级、交换声明序，赢家恒为名字更靠前的那条）。名字恰好与
        // 优先级同向时结论一致，所以这两行记「对齐」，而把「依据不是优先级」这件事押在 F10 上。
        map.put("F08", Entry.aligned("`invoke/RedirectInjector.java:270`：字节码只留 priority 更高的那条"
                + "（本行为 redirectHigh）——产出与上游同一份，但我们是靠处理器名字母序碰上的，见 F10"));
        map.put("F09", Entry.aligned("`invoke/RedirectInjector.java:270-277`：同优先级只允许一条落地并 warn"
                + "（本行为先到的 redirectFinal）——产出同上游，@Final 本身我们仍不读"));
        map.put("F10", Entry.holeOfChoice("`invoke/RedirectInjector.java:270`：上游保 priority=1500 的 redirectZebra，"
                + "我们保 priority=500 的 redirectAlpha——赢家由处理器名字母序定，优先级一条判据都没有"));
map.put("F07", Entry.holeOfChoice("两条都要落地：`@Inject` 已落、`@Redirect` 那条被 F01 同源的度量错配吞掉（账记 APPLIED）；"
                + "修好后**先后次序仍是我们自定的**——0.8.5 无分相（`MixinTargetContext.java:1346,1353` 按 injectors 列表顺序），"
                + "跨类型先后不由上游规定，只保证同一输入上永远一样"));

        // ---- G 实参族
        map.put("G01", Entry.aligned("index 指定实参位"));
        map.put("G02", Entry.aligned("index=-1 歧义即拒"));
        map.put("G03", Entry.aligned("@ModifyArg 只接受调用点"));
        map.put("G04", Entry.gap("`injection/invoke/ModifyArgsInjector.java:79-118`：Args 形态整条落地（ArgTransform 补 MODIFY_ARGS 分支）"));
        map.put("G05", Entry.gap("`injection/modify/ModifyVariableInjector.java:194-216`：HEAD 也接受，按槽位改写"));
        map.put("G06", Entry.aligned("ordinal 判别器在 LVT 上取第 N 个同类型变量"));
        map.put("G07", Entry.aligned("没有 LVT → ordinal 无法判别"));
        map.put("G08", Entry.aligned("STORE 注入点按槽位改写"));
        map.put("G09", Entry.aligned("argsOnly 把判别范围收窄到形参"));

        // ---- H Overwrite / Shadow / priority
        map.put("H01", Entry.aligned("整方法替换"));
        map.put("H02", Entry.aligned("Overwrite 目标不存在 → 硬失败"));
        map.put("H03", Entry.aligned("`transformer/MixinPreProcessorStandard.java:629`：@Shadow 声明必须在宿主里找得到，与处理器有没有引用它无关"));
        map.put("H04", Entry.aligned("被引用的 @Shadow 成员不存在 → 拒绝"));
        map.put("H05", Entry.gapProbe("`injection/Mixin.java:86-96`：priority 参与 Mixin 应用次序"));
        map.put("H06", Entry.gapProbe("`injection/Mixin.java:86-96`：priority 参与 Mixin 应用次序"));
                map.put("H09", Entry.hole("`injection/code/Injector.java:301-306` + `injection/InjectionPoint.java:341-343`"
                + "（checkPriority: targetPriority < mixinPriority）：往别人合并过的方法里注入要求优先级**严格大于**，"
                + "否则抛；我们零 priority 判据，谁来注入都放行"));
map.put("H07", Entry.aligned("0.8.5 `transformer/MixinApplicatorStandard.java:384`（MAIN 轮 applyMethods 完成合并）先于 "
                + "`:396-400`（INJECT 轮才 applyInjections），与 passRank 的两段排序同向"));
        map.put("H08", Entry.aligned("`transformer/MixinPreProcessorStandard.java:442`：@Shadow 方法声明必须在宿主里找得到，"
                + "与处理器有没有引用它无关"));

        // ---- I LocalCapture
        map.put("I01", Entry.aligned("`injection/Inject.java:209` + `struct/CallbackInjectionInfo.java:54`：locals 进计划并按捕获表比对"));
        map.put("I02", Entry.aligned("捕获表与 LVT 对不上 → Critical injection failure"));

        return Map.copyOf(map);
    }
}
