package dev.unimute.host;

import dev.unimute.failure.HostCodes;
import dev.unimute.failure.Attribution;
import dev.unimute.failure.FailureClassifier;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.Refusals;
import java.util.List;
import java.util.Objects;

/**
 * 宿主执行期的失败：稳定的码 + 条款 + 归因证据 + 定位。
 *
 * <p>运行期失败必须落进三分法（CLS-022），所以这里不定义「运行期错误」这类第四种标签：
 * 每个 {@link HostFailure} 都携带 {@link Attribution}，{@link #asRefusal()} 折算成与预检拒绝同一种
 * {@link LoadRefusal}。两种证据形态各有一个构造入口，写清楚就不用在调用点猜：
 *
 * <ul>
 *   <li>{@link #modDefect}：证据定位到单个模组的制品内部（它的字节码缺方法、它的入口点抛异常）；</li>
 *   <li>{@link #loaderGap}：缺陷在我们的执行面（宿主没有这个类/这个类型的实参来源），
 *       不带任何模组语义也能复述，因此归 {@code LOADER_DEFECT}。</li>
 * </ul>
 *
 * <p>码的命名统一带 {@code DOMAIN_WHAT_STATE} 三段式；同一个码只表示同一种事实，不按调用点分裂。
 */
public record HostFailure(String code, String subject, String clause, String detail, Attribution attribution) {

    /** 模组自己的类被引用但既不在制品里、也不在父加载器可见范围内：证据不足以判定责任方。 */
    public static final String MOD_CLASS_UNRESOLVED = dev.unimute.failure.CapabilityGapCodes.Code.MOD_CLASS_UNRESOLVED.code();
    /** 模组字节码在装载/链接阶段被 JVM 拒绝（校验失败、缺父类成员等）：缺陷在制品内部。 */
    public static final String MOD_CLASS_LINK_FAILED = "MOD_CLASS_LINK_FAILED";
    /** 模组类的静态初始化器抛了异常。 */
    public static final String MOD_CLASS_INIT_FAILED = "MOD_CLASS_INIT_FAILED";
    /**
     * 类集合里有这个名字，却顺着登记它的那个容器读不出字节（读取口缺失或容器拒绝该条目）。
     *
     * <p>归 {@code LOADER_DEFECT}：条目与读取口都是我们自己装配出来的两份视图，它们对不上是我们的事，
     * 与模组写什么无关。此前这条走的是裸 {@code IllegalStateException}，一路冒到进程边界被记成
     * {@code GAME_MAIN_THREW}——一个模组的类读不出来把整场启动杀了。
     */
    public static final String MOD_CLASS_BYTES_UNREADABLE = "MOD_CLASS_BYTES_UNREADABLE";
    /**
     * 入口点执行器里逃出了一条没有被分类的异常：既不是我们已知的失败形态（{@link HostFailure}），
     * 也不是模组自己抛的（那会被包成 {@code ENTRYPOINT_INVOCATION_FAILED}）。
     *
     * <p>归 {@code LOADER_DEFECT}，并且**只停这个模组**：模组级的失败不许升级成整场启动失败。
     */
    public static final String ENTRYPOINT_UNEXPECTED_FAILURE = "ENTRYPOINT_UNEXPECTED_FAILURE";
    /**
     * 模组要调用的成员在我们提供的垫片类型上不存在（{@code NoSuchMethodError} / {@code NoSuchFieldError} /
     * {@code AbstractMethodError}，且被点名的 owner 是 {@code net.minecraftforge.*} / {@code net.fabricmc.*} /
     * {@code org.spongepowered.*} 这些我们作答的类型）。
     *
     * <p>为什么不能落 {@code MOD_CLASS_LINK_FAILED}：那一条把责任写成「制品内部不自洽」，而这些类型是我们写的，
     * 少一个成员是<b>我们的债</b>。真实事故：{@code cloth-config} 入口点调
     * {@code ModLoadingContext#registerExtensionPoint(Class, Supplier)}，我们没有这个成员，
     * 报成模组缺陷会让玩家以为模组坏了。
     */
    public static final String MOD_SHIM_MEMBER_ABSENT = "MOD_SHIM_MEMBER_ABSENT";
    /**
     * 垫片成员<b>已声明但实现不了</b>：我们按上游签名声明了它（所以链接得过），但它的语义要求我们还没有的机制
     * （动态建表、事件总线派发、标签加载、网络握手），调用时按本码抛 {@code UnsupportedOperationException}。
     *
     * <p>为什么必须与 {@link #MOD_SHIM_MEMBER_ABSENT} 分开：那一条是「我们漏了」，这一条是「我们明知故犯」。
     * 合成一个码，报表上就分不出「补齐能清零」与「要落地新机制才能清零」两种债，而它们的工期差一个数量级。
     *
     * <p><b>它是缺口码，不进拒绝码表、不参与通过率分母</b>，但必须出现在启动摘要「本次加载我们放弃了什么」那一节：
     * 玩家有权知道哪一部分功能我们没做。
     */
    public static final String SHIM_MEMBER_UNIMPLEMENTED = "SHIM_MEMBER_UNIMPLEMENTED";
    /**
     * 注入处理器调用的成员不是 public：处理器被合进原版类，调用点就住在那个类里，
     * 跨包访问非 public 成员得到 {@code IllegalAccessError}——那是加载器自己的缺陷，不是模组的。
     */
    public static final String HOOK_MEMBER_NOT_PUBLIC = "HOOK_MEMBER_NOT_PUBLIC";
    /**
     * 我们自己写出来的字节（重映射产物 / 注入产物）在 {@code defineClass} 之前没过数据流校验：
     * 缺陷在加载器写回这一侧，与模组无关。
     *
     * <p><b>这个常量只在这里定义一次，不许在别处再写一份字面量。</b>L5 的写回路径（
     * {@link WrittenBytecodeVerification}）引用它；L4 的 {@code inject/**} 侧要报同一个码时
     * **引用同一个常量**，不许各写各的字符串——两处字面量在报表里会被算成两个码，一条真实拒绝就此消失在
     * 「其它」桶里。
     */
    public static final String WRITTEN_BYTECODE_INVALID = dev.unimute.failure.Refusals.WRITTEN_BYTECODE_INVALID;
    /** 入口点方法在声明类及其父类里都不存在（name+descriptor 精确匹配）。 */
    public static final String ENTRYPOINT_METHOD_ABSENT = "ENTRYPOINT_METHOD_ABSENT";
    /** 实例入口点没有可用的无参构造器，无法实例化。 */
    public static final String ENTRYPOINT_CONSTRUCTOR_ABSENT = dev.unimute.failure.Refusals.ENTRYPOINT_CONSTRUCTOR_ABSENT;
    /** 入口点的类或方法存在但不可访问（private、隐藏类等）。 */
    public static final String ENTRYPOINT_INACCESSIBLE = dev.unimute.failure.Refusals.ENTRYPOINT_INACCESSIBLE;
    /** 入口点自身抛了异常。 */
    public static final String ENTRYPOINT_INVOCATION_FAILED = "ENTRYPOINT_INVOCATION_FAILED";
    /** 入口点描述符不是合法方法描述符，或把 {@code <clinit>} 当入口点。 */
    public static final String ENTRYPOINT_DESCRIPTOR_MALFORMED = "ENTRYPOINT_DESCRIPTOR_MALFORMED";
    /**
     * 本次加载的报告（{@code <gameDir>/unimute-report.json}）写不出来：目录建不起来、磁盘不可写、路径被占用。
     *
     * <p>归 {@code LOADER_DEFECT}：写盘路径与序列化都是我们自己的装配，模组没参与这一步。
     * 它<b>不阻断启动</b>——报告发生在游戏跑完之后，拿一次成功启动换一份文件是拿大换小——但绝不静默：
     * 码、路径与原因一起进台账，日志上能看到「这次没有报表」。
     */
    public static final String REPORT_WRITE_FAILED = "REPORT_WRITE_FAILED";
    /**
     * 启动参数里没有 {@code --gameDir}（或旗标后面没有值）：不知道报告该落在哪儿，本次不写盘。
     *
     * <p>归 {@code LOADER_DEFECT}：报告落点由我们自己的启动链决定，模组没参与这一步。
     * 我们只按透传参数原样取用，不替玩家猜一个默认目录——猜出来的落点等于编造。
     */
    public static final String REPORT_GAME_DIR_ABSENT = "REPORT_GAME_DIR_ABSENT";
    /**
     * 制品随整批加载一起被拒（CLS-006：转换要么完整要么拒绝），但拒绝记录没有单独点名它。
     *
     * <p>归 {@code LOADER_DEFECT}：这是我们「不部分加载」的口径造成的结局，不是模组的缺陷。
     * 它存在只为让报表里那一行不缺席——进了报告却缺席等于把拒绝藏起来。
     */
    public static final String ARTIFACT_REFUSED_WITH_LOAD = "ARTIFACT_REFUSED_WITH_LOAD";
    /**
     * 入口点执行的前提条件没满足：运行路径还没完成引导（例如原版注册表未 bootstrap）。
     *
     * <p>为什么归加载器缺陷而不归模组缺陷：**前提条件是我们自己的运行时状态**。原版
     * {@code net.minecraft.client.main.Main} 在字节码 1170 处调 {@code Bootstrap.bootStrap()}（`acs.a()`），
     * 而我们的入口点执行发生在那之前——任何碰原版注册表的入口点都必然撞上 {@code Not bootstrapped}。
     * 把它记成 {@code MOD_CLASS_INIT_FAILED} 等于告诉玩家「这个模组坏了」，而它可能完全正常。
     */
    public static final String REGISTRY_NOT_BOOTSTRAPPED = "REGISTRY_NOT_BOOTSTRAPPED";

    /** 游戏起来之后崩了，但我们没能把异常导到原版崩溃页：页面接不上，玩家仍看不见。 */


    /** 参数类型在宿主可提供清单内，但执行器没有安装该类型的实参来源。 */
    public static final String ENTRYPOINT_ARGUMENT_SOURCE_MISSING = "ENTRYPOINT_ARGUMENT_SOURCE_MISSING";

    /** 模组声明的平台规范标识：模组的入口点/类必须遵守制品内自洽的名字与签名。 */
    static final String ENTRYPOINT_SPEC = "umir-entrypoint-v1";

    public HostFailure {
        requireText(code, "code");
        requireText(subject, "subject");
        requireText(clause, "clause");
        requireText(detail, "detail");
        Objects.requireNonNull(attribution, "attribution");
    }

    /** 缺陷位于单个模组制品内部：定位条目与原因一起写进证据。 */
    public static HostFailure refuseModDefect(
            String modId, String code, String clause, String detail, List<String> locationsInArtifact) {
        return new HostFailure(
                code,
                modId,
                clause,
                detail,
                new Attribution.SingleModArtifact(modId, ENTRYPOINT_SPEC, List.copyOf(locationsInArtifact)));
    }

    /** 缺陷在宿主执行面：不变量与具体模组无关，可脱离任何模组复述。 */
    public static HostFailure refuseLoaderGap(String component, String code, String clause, String subject, String detail) {
        return new HostFailure(
                code, subject, clause, detail, new Attribution.LoaderInternal(component, detail, true));
    }

    /**
     * 模组间冲突：只允许在**最小碰撞见证已成立**时调用——冲突集至少两个互不相同的模组，
     * 且每个模组单独存在时判定为通过。调用方必须真的逐个复跑过单元素子集；
     * {@link #conflictPossible} 之外的情形（拿不出见证）应改用 {@link #modDefect}，
     * 让定责回到有证据的一侧（CLS-004）。
     *
     * <p><b>「两个互不相同的成员」这条判据是为「两件制品撞车」写的</b>：同一个制品自己把同一个 id 声明两遍时，
     * 冲突集去重后只剩一个成员，见证永远不成立，{@code FailureClassifier} 会把它降级成
     * {@code ATTRIBUTION_UNPROVEN}（加载器缺陷）——把模组写重记成我们的错。那种情形走
     * {@link #refuseWithinArtifact}，判据是「这些声明是不是同一个制品」，不是「成员数量够不够」。
     */
    public static HostFailure refuseConflict(
            String code, String clause, String detail, List<String> minimalConflictSet) {
        java.util.Map<String, Boolean> singletonVerdicts = new java.util.TreeMap<>();
        for (String participant : minimalConflictSet) {
            singletonVerdicts.put(participant, true);
        }
        return new HostFailure(
                code,
                String.join("+", minimalConflictSet),
                clause,
                detail,
                new Attribution.ConflictWitness(List.copyOf(minimalConflictSet), singletonVerdicts));
    }

    /**
     * 同一制品内部自己撞车（同一个模组标识或同一个注册项声明两遍）：归 {@code MOD_DEFECT}。
     *
     * <p>为什么不复用 {@link #refuseConflict}：见那条的 javadoc——冲突的举证门槛在「一个制品内部撞车」上
     * 永远不成立，走那条路等于把模组的错记成加载器的错。这里直接走 {@code SingleModArtifact} 归因，
     * 证据是「两处声明的位置都在这一件制品里」，这条事实由调用侧核对后传进来。
     */
    public static HostFailure refuseWithinArtifact(
            String modId, String code, String clause, String detail, List<String> locationsInArtifact) {
        return refuseModDefect(modId, code, clause, detail, locationsInArtifact);
    }

    /** 折算成与预检拒绝同一种记录，因此运行期失败也能进四桶统计（CLS-022）。 */
    public LoadRefusal asRefusal() {
        return Refusals.refuse(new FailureClassifier.Draft(code, subject, clause, detail, attribution));
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("HostFailure 字段不得为空: " + field);
        }
    }
}
