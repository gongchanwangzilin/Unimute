package dev.unimute.host;

import dev.unimute.failure.CrashDiagnostic;
import dev.unimute.failure.HostCodes;
import dev.unimute.failure.FailureKind;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.LoadReport;
import dev.unimute.host.builtin.BootstrapHook;
import dev.unimute.host.packs.PackStackState;
import dev.unimute.inject.InjectionEngine;
import dev.unimute.ir.UmIr;
import dev.unimute.preflight.host.JarInjectionTargetRegistry;
import dev.unimute.report.GapNotice;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 启动接缝：把**我们自己的类加载器**架在游戏主类前面，整条游戏生命周期都在它的 TCCL 里跑。
 *
 * <p>为什么需要它：{@code aa52b71a} 那次启动把参数原样交给原版的 {@code net.minecraft.client.main.Main}，
 * 于是注入管线一次都没执行（{@code injection applied} 0 条、零个 {@code UI_BUTTON_*} 码），
 * 游戏起来了但起它的不是我们。接缝就是把这条路堵死：主类只在本加载器里解析、只由它定义，
 * 参数原样透传，TCCL 从进入前设到进程结束。
 *
 * <p>三条边界写死在这里：
 *
 * <ol>
 *   <li><b>加载器不许提前关</b>：整个游戏生命周期都在它里面，任何 try-with-resources 都会让运行期
 *       的类解析在半路炸掉。本方法自己不开也不关它。</li>
 *   <li><b>参数原样透传</b>：不筛、不改、不补。启动器的参数里有 {@code --gameDir} 这类由玩家决定的位置，
 *       我们改一个字节就等于替玩家搬家。</li>
 *   <li><b>一码一事实</b>：{@value #HOST_LOADER_UNRESOLVED}（宿主加载器建不起来）/
 *       {@value #SHIM_INSTALL_UNRESOLVED}（垫片装不进已建好的加载器）/
 *       {@value #MOD_LOADER_UNRESOLVED}（模组类加载器建不起来）/
 *       {@value #GAME_BINDING_UNRESOLVED}（游戏内加载期绑定建不起来）/
 *       {@value #GAME_MAIN_ABSENT}（宿主加载器里解析不到主类）/
 *       {@value #GAME_MAIN_NOT_INVOCABLE}（主类找到了但 {@code main} 不可调用）/
 *       {@value #GAME_MAIN_THREW}（主类 {@code main} 抛出，带首帧）/
 *       {@value #INTERNAL_DEFECT}（我们自己的装配或记账被破坏）。</li>
 * </ol>
 *
 * <p>入口点的触发点也在这一层定：② 的钩子（{@code BootstrapHook}）装上了，就由
 * {@code Bootstrap.bootStrap()} 的 RETURN 触发；没装上则在调 {@code Main} 之前由我们反射引导一次，
 * 然后走同一个触发器（① 兜底）。引导状态是我们自己记的布尔，不从原版私有字段猜——猜错一次就是引导两遍。
 * 兜底失败各有一个码：{@value #BOOTSTRAP_FALLBACK_UNRESOLVED} / {@value #BOOTSTRAP_FALLBACK_THREW}。
 *
 * <p><b>接缝的顺序是固定的，且由本类自己走完</b>：
 *
 * <pre>
 *   建加载器 → 登记本次加载的入口点（台账 entrypoints deferred pending=N）→ 调 Main
 *   → 游戏自己走到 Bootstrap.bootStrap() 的 RETURN → 点火（台账 entrypoints ran=N）→ 核对 pending==ran
 *   → 落报告 {@code <gameDir>/unimute-report.json}（写不出只记账，不改变这次的判决）
 * </pre>
 *
 * <p>核对不是日志：两个数不相等就以 {@value #ENTRYPOINT_PENDING_MISMATCH} 拒绝，绝不带着「一半入口点没跑」
 * 继续往下——那在玩家眼里是「模组装了却不生效」，而日志里两条数字挨着印出来，没人会去看。
 */
public final class HostLauncher {

    /** 宿主类加载器建不起来：类表、注入变换或加载器构造本身失败。 */
    public static final String HOST_LOADER_UNRESOLVED = "HOST_LOADER_UNRESOLVED";
    /**
     * 兼容垫片装不进宿主加载器：加载器本身建起来了，{@code ForgeCompat}/{@code FabricCompat} 的安装失败。
     *
     * <p>与 {@link #HOST_LOADER_UNRESOLVED} 分开的理由是处置不同：那一条要查类表与注入变换，
     * 这一条要查垫片面自己的强链接（垫片静态初始化里引到宿主没有的类型就炸在这里）。一个码说两件事，
     * 读的人只能同时查两处，而其中一处永远是空跑。
     */
    public static final String SHIM_INSTALL_UNRESOLVED = "SHIM_INSTALL_UNRESOLVED";

    /** 模组类加载器建不起来：{@code HostRunner.openModLoaders} 在制品字节或声明上失败。 */
    public static final String MOD_LOADER_UNRESOLVED = "MOD_LOADER_UNRESOLVED";

    /** 游戏内加载期绑定建不起来：声明扫描或绑定点装配失败（注册表还没到这一步）。 */
    public static final String GAME_BINDING_UNRESOLVED = "GAME_BINDING_UNRESOLVED";

    /**
     * 主类存在、方法签名也对，但 {@code main} 不可调用（访问修饰符或实参类型不符）。
     *
     * <p>与 {@link #GAME_MAIN_ABSENT} 分开：那一条是「找不到主类」，这一条是「找到了却不是我们以为的那个方法」。
     * 合成一条会让读的人去查类名，而问题在签名。
     */
    public static final String GAME_MAIN_NOT_INVOCABLE = "GAME_MAIN_NOT_INVOCABLE";

    /**
     * 我们自己的装配或记账被破坏（报告来源没登记、拒绝判决却没有任何拒绝记录）。
     *
     * <p>不用 {@link #HOST_LOADER_UNRESOLVED}：那会把「我们的前提被破坏」写进「加载器建不起来」那一栏，
     * 而玩家看到的就此变成一句他去查不了的话。
     *
     * <p>值只从 {@link CrashDiagnostic#CODE} 取，本处不再写第二份字面量：
     * 同一个码在两个文件里各定义一次，改名时会在报表里静默分叉成「未登记码」，
     * 而 {@code CodeTableUniquenessTest} 专门抓这一形态（本处曾各写一份字面量，被判红后归并到这里）。
     */
    public static final String INTERNAL_DEFECT = CrashDiagnostic.CODE;
    /**
     * 本次启动没有提供映射表：无法把 intermediary 名解析成官方名，游戏类改不出来。
     *
     * <p>为什么单独立一个码：裸 {@code NullPointerException} 在「三项同看」的判据里与「我们崩了」分不开
     * （退出码一样、都没有判决行），而这条其实是「我们知道缺什么」。归 {@code LOADER_DEFECT}：
     * 映射表由启动方提供，模组没参与这一步。
     */
    public static final String MAPPINGS_ABSENT = "MAPPINGS_ABSENT";
    /**
     * 能力数据不落盘：我们既没有写出点也没有读入点，任何一次存档重载都会把挂在物品/方块实体上的能力清零。
     *
     * <p>归 {@code LOADER_DEFECT} 一侧的债（模组没做错任何事），产出点在
     * {@code capabilityPersistenceGap(Set.of())}：容器真的注入过才产，否则本次启动没有能力可丢。
     * 归属分 {@code scope=host|artifact} 两级，默认宿主级——逐件归属等监听者→模组归属落地。
     * 同一条事实在启动摘要里另有一行 {@code capability-storage}——两处是同一件事的两个出口，
     * 不是两份判据（摘要给人看，台账给统计用）。
     */
    public static final String CAPABILITY_PERSISTENCE_GAP =
            dev.unimute.failure.CapabilityGapCodes.Code.CAPABILITY_DATA_NOT_PERSISTED.code();

    /**
     * 「往原版类里补静态成员」这条路我们还没接：机制在（{@link StaticMemberPatch}），接线不在。
     *
     * <p>证据形态：{@code StaticMemberPatch.install(...)} 在产品里零调用点、全仓零实现，于是
     * {@code Installed.byClass} 永远是空表——上游补在原版类上的那些成员（{@code class_4696#getRenderLayers}
     * 这类）一个都不会长出来，需要它们的模组在链接期撞 {@code NoSuchMethodError}，而报错指向模组自己。
     *
     * <p>这不是死代码而是能力缺口：它必须出现在启动摘要「本次加载我们放弃了什么」里，否则
     * 「我们没做到」与「模组写错了」在日志上完全同形。接线（扫描声明 → 生成字节 → 装表）另立一件。
     *
     * <p>码已在 {@code CapabilityGapCodes} 登记（缺口家族、我方债、默认 {@code scope=host}）：这里只引用，
     * 不再持字面量——同一枚码两处各持一份，改一次名就会静默分成两个值，报表会把其中一个算成「未登记码」。
     */
    public static final String STATIC_MEMBER_PATCH_UNAVAILABLE =
            dev.unimute.failure.CapabilityGapCodes.Code.STATIC_MEMBER_PATCH_UNAVAILABLE.code();
    /**
     * 登记了 N 个入口点、只执行了 M 个（N≠M）：接缝自己掉了执行，证据写清两个数与差在哪几条。
     *
     * <p>归 {@code LOADER_DEFECT}：登记项与加载器都是我们给的，模组没参与这一步。
     */
    public static final String ENTRYPOINT_PENDING_MISMATCH = "ENTRYPOINT_PENDING_MISMATCH";
    /** 宿主加载器里解析不到游戏主类（或其 {@code main([Ljava/lang/String;)V}）。 */
    public static final String GAME_MAIN_ABSENT = "GAME_MAIN_ABSENT";
    /** 游戏主类 {@code main} 抛了异常，证据带首帧。 */
    public static final String GAME_MAIN_THREW = "GAME_MAIN_THREW";
    /** ② 的钩子没装上，兜底也找不到原版引导类或它的 {@code bootStrap()V}：入口点没有可用的触发点。 */
    public static final String BOOTSTRAP_FALLBACK_UNRESOLVED = "BOOTSTRAP_FALLBACK_UNRESOLVED";
    /** 兜底引导时原版 {@code bootStrap()} 自己抛了，证据带首帧。 */
    public static final String BOOTSTRAP_FALLBACK_THREW = "BOOTSTRAP_FALLBACK_THREW";

    /** 游戏主类的官方（混淆/mojmap）内部名：接缝唯一的入口。 */
    static final String GAME_MAIN = "net/minecraft/client/main/Main";

    private HostLauncher() {}

    /** 接缝拒绝：码 + 证据。调用方折成退出码与拒绝记录，不在这里 {@code System.exit}。 */
    public static final class LaunchRefused extends Exception {

        private static final long serialVersionUID = 1L;

        private final String code;
        private final FailureKind kind;

        LaunchRefused(String code, String evidence, Throwable cause) {
            this(code, evidence, cause, FailureKind.LOADER_DEFECT);
        }

        LaunchRefused(String code, String evidence, Throwable cause, FailureKind kind) {
            super(code + ": " + evidence, cause);
            this.code = code;
            this.kind = Objects.requireNonNull(kind, "kind");
        }

        public String code() {
            return code;
        }

        /**
         * 三分法标签。接缝上的失败默认归加载器缺陷：薄启动之外的一切都是我们自己的装配（加载器、类表、注入、
         * 登记台账），证据不足时归 {@code LOADER_DEFECT} 而不是推给模组（规则 3：不确定就默认拒绝）。
         */
        public FailureKind kind() {
            return kind;
        }
    }

    /**
     * 用我们的加载器拉起客户端。
     *
     * @param gameArgs 启动参数，原样透传给主类 {@code main}
     * @param hostJar  客户端 jar（给了 {@code mappings} 时是官方混淆名）
     * @param mappings official→intermediary 的 Tiny v2 映射；不为 {@code null} 时宿主类会被改写成 intermediary
     * @param libraries 第三方库 jar：游戏类的父链、帧计算与 {@code ClassLoader} 的父范围都要它
     * @param modJars  待加载的模组 jar；零个是合法调用（只加载宿主类与内置注入源）
     * @throws LaunchRefused 接缝上的失败之一（码见本类常量），带证据：加载器/主类/兜底/入口点台账不齐
     * @throws IOException   输入不可读（坏 jar、坏映射），由调用方按 {@code LIBRARY_JAR_UNUSABLE} 处理
     */
    public static void launch(
            List<String> gameArgs,
            Path hostJar,
            Path mappings,
            List<Path> libraries,
            List<Path> modJars)
            throws LaunchRefused, IOException {
        launch(gameArgs, hostJar, mappings, libraries, modJars, false, System.out::println);
    }

    /**
     * 接缝本体，并带上玩家的严格模式（{@code --strict}）。
     *
     * <p><b>为什么这个布尔必须由接缝的调用方（引导层）给，而不是宿主自己判。</b>严格与否是玩家的选择：
     * 「这份配置要求至少几处匹配」（{@code defaultRequire}）是模组的声明，跟玩家要不要冒险是两件事。
     * 宿主从别的数去推，就等于替玩家做了决定——而结局是整件被拒，日志里只会写「缺口」，写不出「谁开的严格模式」。
     *
     * @param strict 玩家的 {@code --strict}；{@code false} 是默认（缺口逐条打印、继续加载）
     */
    public static void launch(
            List<String> gameArgs,
            Path hostJar,
            Path mappings,
            List<Path> libraries,
            List<Path> modJars,
            boolean strict)
            throws LaunchRefused, IOException {
        launch(gameArgs, hostJar, mappings, libraries, modJars, strict, System.out::println);
    }

    /**
     * 接缝本体，报告落点由调用方给：生产是 {@code System.out}，夹具收进列表。
     *
     * <p>为什么把落点做成参数而不是写死 {@code System.out}：{@code launch} 在夹具里没法跑到起游戏那一步
     * （那需要一份真实的客户端 jar），但「摘要里有没有那几行」必须能在不起游戏的情况下验。这与
     * {@link #seamedRun} 的包内可见同一个理由：验的是事实，不是推断。
     */
    static void launch(
            List<String> gameArgs,
            Path hostJar,
            Path mappings,
            List<Path> libraries,
            List<Path> modJars,
            Consumer<String> out)
            throws LaunchRefused, IOException {
        launch(gameArgs, hostJar, mappings, libraries, modJars, false, out);
    }

    /**
     * 装配到「装载阶段结束、报告已落 {@code phase=LOADED}」为止，**不调游戏主类**。
     *
     * <p><b>为什么这个入口必须存在，而且必须与 {@link #launch} 共用同一段代码</b>：装载面的验收要读的正是
     * 那份 {@code LoadReport}，而报告本来就产生在起游戏之前。此前这段装配只有 {@code launch} 一个出口，
     * 于是「验收走的路」只能要么真起一次 MC、要么另写一条装配（镜像入口——那正是本项目反复吃亏的形态）。
     * 现在 {@code launch} = {@code assemble} + {@link #seamedRun} + {@code invokeMain}，验收与游戏读的是同一段装配。
     *
     * <p>返回值里的 {@link Assembly#report()} 与运行期落盘的那一份**同类型同语义**（同一个 {@code LoadReport}
     * 来源求值出来的对象），不是为验收造的瘦身版。
     *
     * @throws LaunchRefused 接缝上的失败之一（码见本类常量）；缺外部依赖时同样带码，不静默
     */
    public static Assembly assemble(
            List<String> gameArgs,
            Path hostJar,
            Path mappings,
            List<Path> libraries,
            List<Path> modJars,
            boolean strict,
            Consumer<String> out)
            throws LaunchRefused, IOException {
        // 报告来源在**装配之前**登记：任何一条拒绝路径都要能报告。放在注入与绑定之后是错的——
        // 第二次真启动就死在「报告来源没有登记」，那条拒绝把一次走到注入的启动判成了加载器缺陷。
        LoadReportHandle.startNewSession();
        // 监听器失败的行跟着本次启动的输出走：派发机默认打标准输出，那是「宁可吵」，不是「接得上」。
        EventDispatch.failureSink(out);
        ReportSource reportSource = new ReportSource(modJars);
        LoadReportHandle.publish(reportSource);
        // 看门狗先起：它要的是「从这一步之后每一步都留心跳」。游戏目录只从透传参数里取，
        // 拿不到就不起（看门狗没有目录就无处落盘，编一个默认目录等于往别人的盘上写东西）。
        LoadReportWriter.gameDirOf(gameArgs).ifPresent(WatchdogHooks::start);
        // 先判映射表在不在，再去读它：缺失时给出带码的拒绝，而不是让下一条语句抛裸 NPE。
        if (mappings == null) {
            throw new LaunchRefused(MAPPINGS_ABSENT,
                    "本次启动没有提供映射表（mappings=null）：无法把 intermediary 名解析成官方名，"
                            + "游戏类无法改写，于是在这里拒绝而不是带着未改写的字节继续",
                    null);
        }
        IntermediaryNames names = IntermediaryNames.load(mappings, hostJar);
        Map<String, byte[]> hostClasses = RemappedGameClasses.prepare(HostClassLoader.readClasses(hostJar), names, libraries)
                .allBytes();
        // 这一行现在读的是**我们自己的解析器**对同一张映射表的看法，不是重写的依据：字节由 tiny-remapper
        // 整份重写（GameClassRemap），歧义在我们这边保留原名、在上游那边由它自己裁决。留这行是因为
        // 它是唯一能把「映射表本身对这类成员有多个答案」与上游的安静结果对上号的证据；
        // 双份名字一旦在运行期变成 AbstractMethodError，这里就是第一现场。
        List<String> ambiguities = names.ambiguities();
        out.accept("intermediary ambiguities=" + ambiguities.size());
        for (String ambiguity : ambiguities) {
            out.accept("intermediary ambiguous " + ambiguity);
        }
        // 注入的类表 = 宿主字节 + 库字节：帧计算要解析父链，而 netty、brigadier、datafixerupper
        // 这些父类只在库里。少了它们，注入会以 FRAME_HIERARCHY_UNRESOLVED 收场——那是我们的类表不全。
        Map<String, byte[]> classTable = new LinkedHashMap<>(hostClasses);
        for (Path library : libraries) {
            for (Map.Entry<String, byte[]> entry : HostClassLoader.readClasses(library).entrySet()) {
                classTable.putIfAbsent(entry.getKey(), entry.getValue());
            }
        }
        // 索引与注入用同一份视野：客户端 jar + 版本 json 声明的全部库。库不进索引时，继承链会在
        // netty / brigadier 这类父类型上断掉，注入目标被判成「继承推断不支持」——我们自己类表不全，
        // 报出来却像模组的问题。这一行同时打出 coverage / libs / source / provenance，供归因时读。
        List<String> indexLines = new ArrayList<>();
        JarInjectionTargetRegistry index = LoaderMain.intermediaryIndex(
                hostJar, mappings, libraries, line -> {
                    indexLines.add(line);
                    out.accept(line);
                });
        // 看门狗：模组扫描（转换 + 预检装配）这一段。classCount 用制品数——这一段的工作量本来就按制品算，
        // 而按类算的预算在这里拿不到（还没读字节）。
        WatchdogHooks.stage("STAGE_MODS_SCAN", "jars=" + modJars.size(), modJars.size());
        LoaderPipeline pipeline = new LoaderPipeline();
        LoaderPipeline.Verdict verdict = pipeline.load(modJars, index);
        // 装配返回值的**每一档都要有归宿**，写成一个穷尽的 switch：sealed 接口多出一档时这里编译不过，
        // 而不是静默落到一条「未登记的判决形态」把整次启动打死。真实事故：iris 打出 PartiallyRefused，
        // 那一档此前没有消费者，于是一律落成「宿主加载器建不起来」——任何走到「部分拒绝」的制品都会撞同一扇门。
        List<LoadRefusal> partialRefusals = new ArrayList<>();
        LoaderPipeline.Verdict.Planned planned = switch (verdict) {
            case LoaderPipeline.Verdict.Refused refused -> {
                // 拒绝也要落一份报表：被拒的制品不出现在 artifacts[] 里，就等于把拒绝藏起来——
                // REFUSED 严格等于「没进运行期」，正是 L6 的 Mods 屏最该显示的一行。
                reportSource.refused(
                        refused.refusals(),
                        refused.converted(),
                        HOST_LOADER_UNRESOLVED,
                        "预检拒绝但没有给出拒绝记录：一件制品都没有被交给加载器");
                writeReport(gameArgs, reportSource.get(), Set.of(), out, LoadReportWriter.Phase.LOADED);
                reportAbandoned(reportSource.get(), out);
                throw new LaunchRefused(
                        refused.refusals().isEmpty() ? INTERNAL_DEFECT : refused.refusals().get(0).code(),
                        refused.refusals().isEmpty() ? "预检拒绝但没有给出拒绝记录" : refused.refusals().get(0).detail(),
                        null);
            }
            case LoaderPipeline.Verdict.PartiallyRefused partial -> {
                // 既定口径：缺口与局部拒绝**默认继续加载**，被拒的那几件各自一行 REFUSED 进报表，
                // 其余照常进运行期。组级判决不进通过率——通过率永远按制品算。
                partialRefusals.addAll(partial.refusals());
                out.accept("assembly partial accepted=" + partial.mods().size()
                        + " refused=" + partial.refusals().size()
                        + "（被拒的那几件各自一行，其余照常进运行期）");
                yield new LoaderPipeline.Verdict.Planned(
                        partial.modIds(), partial.plan(), partial.mods(),
                        partial.reconciliations(), partial.classSet());
            }
            case LoaderPipeline.Verdict.Planned accepted -> accepted;
        };
        Map<String, Path> jarsByFileName = new LinkedHashMap<>();
        for (Path modJar : modJars) {
            jarsByFileName.put(modJar.getFileName().toString(), modJar);
        }
        // 资源栈的输入就位：被接受的每个制品一份（mod id + 制品名 + jar）。列表顺序即包优先级顺序（靠后者胜），
        // 与入口点/注册用的是同一个装载序，玩家看到的顺序才不会在「谁盖住谁」与「谁先初始化」之间错位。
        List<PackStackState.Accepted> packInputs = new ArrayList<>();
        for (UmIr.Mod mod : planned.mods()) {
            String fileName = mod.artifact().fileName();
            Path jar = jarsByFileName.get(fileName);
            if (jar != null) {
                packInputs.add(new PackStackState.Accepted(mod.mod().id(), fileName, jar));
            }
        }
        PackStackState.install(packInputs);
        out.accept("pack-stack input accepted=" + packInputs.size()
                + " of=" + planned.mods().size()
                + (packInputs.size() == planned.mods().size()
                        ? ""
                        : "（缺 jar 路径的那几件不进资源栈，原因在装配段已逐条记）"));
        // Access Transformer：必须在任何原版类被定义之前就位（模组假设自己的 AT **和 Forge 那批 widening**
        // 都已生效）。Forge 那份是我们随加载器发布的数据资产，parse 从 classpath 读，不碰玩家磁盘上的上游 jar。
        // 装配的自证（files=/classes=/rules=/sources=）由 HostClassLoader 打开时无条件打印——
        // 曾经这一行只挂在 LoaderMain 这条入口上，而产品走 HostLauncher.launch，于是日志里连「AT 读了 0 个文件」
        // 都看不见，与「AT 根本没被装配」长得一模一样。
        dev.unimute.inject.at.AccessTransformerEngine.install(mappings,
                List.copyOf(jarsByFileName.values()), index.hostView().internalNames());
        // access 位白名单（Ingredient 的 FINAL、EnchantmentCategory 的 ABSTRACT）：与 AT 同一个时机。
        ClassTransforms.install();
        // 往原版类里补成员（Forge 补丁面）：与 AT 同一个时机——任何原版类被定义之前。装晚了就是静默少补，
        // 模组撞 NoSuchMethodError 而报错指向它自己。
        dev.unimute.host.patch.HostPatches.install();
        // 身份来源自证：我们答的版本读的是哪一份契约。`absent` 也要打——那时模组问版本会在它自己那一步抛，
        // 而日志里先有一行说明「我们连自己的身份声明都没找到」，比事后从栈里猜便宜得多。
        out.accept(identitySelfEvidence());
        // mod 类重映射的默认来源：宿主索引自带的别名表（mojmap → intermediary）；
        // -Dunimute.modMappings 降级为覆盖项——玩家与启动器都不会传那个属性。
        ModByteProjection.installStartupMappings(hostJar, mappings);
        // 类型层级端口接本次启动真正在用的那份索引：{@code @Coerce} 的宽返回靠它判三态，
        // 没有它就永远落 UNKNOWN（我方债），有它才能在确知可赋值时补 CHECKCAST。
        // 玩家的 --strict 原样往下传：宿主不解释它，引擎按这一个布尔定结局（缺口继续记 vs 带同一个码拒绝）。
        InjectionWiring.Applied injection = InjectionWiring.apply(
                planned.mods(), jarsByFileName, classTable, HostTypeAssignability.of(index), strict);
        HostClassLoader.reportNamespaceOwnership(out);
        reportInjection(injection, classTable.size(), hostClasses.size(), libraries.size(), out);
        // 缺席与内置站点各占一节，排在模组行之后：两者都不占制品的判决账。
        // 为什么不放进 {@link #reportInjection}：那四段的条数是冻结用例钉着的（2 + ledgerLines + gaps），
        // 多一段就会让「摘要说了什么」的既有断言假红——归到哪一栏是产品口径，不该顺手改摘要的形状。
        for (String line : injection.absentLines()) {
            out.accept(line);
        }
        for (String line : injection.builtinSites()) {
            out.accept(line);
        }

        // 看门狗：打开客户端 jar 这一段——它是整个引导链里最可能卡住的一段（几万条类级行 + AT 解析）。
        WatchdogHooks.stage("STAGE_CLIENT_JAR",
                "hostJar=" + hostJar.getFileName() + " libraries=" + libraries.size(), classTable.size());
        HostClassLoader loader;
        try {
            loader = HostClassLoader.openRemapped(hostJar, injection.transformedClasses(), names, libraries);
        } catch (IOException | RuntimeException | LinkageError unusable) {
            throw new LaunchRefused(HOST_LOADER_UNRESOLVED, "宿主加载器建不起来: " + unusable, unusable);
        }
        // 整个游戏生命周期都在这个 TCCL 里：不关、不恢复。恢复成父加载器会让运行期后加载的类
        // 走回原版字节，等于接缝只在前几秒存在。
        Thread.currentThread().setContextClassLoader(loader);
        HostLoaderHandle.set(loader);
        try {
            ForgeCompat.install();
            FabricCompat.install();
        } catch (RuntimeException | LinkageError unusable) {
            throw new LaunchRefused(SHIM_INSTALL_UNRESOLVED, "兼容垫片装不进宿主加载器: " + unusable, unusable);
        }

        Class<?> mainClass;
        Method main;
        String intermediaryName = names.mapClass(GAME_MAIN);
        try {
            mainClass = Class.forName(intermediaryName.replace('/', '.'), false, loader);
        } catch (WrittenBytecodeVerification.WrittenBytecodeInvalid invalid) {
            throw new LaunchRefused(invalid.code(), invalid.detail(), invalid);
        } catch (ClassNotFoundException | LinkageError absent) {
            throw new LaunchRefused(GAME_MAIN_ABSENT,
                    GAME_MAIN + " → " + intermediaryName + " 在宿主加载器里不存在: " + absent, absent);
        }
        try {
            main = mainClass.getMethod("main", String[].class);
        } catch (NoSuchMethodException absent) {
            throw new LaunchRefused(GAME_MAIN_ABSENT,
                    mainClass.getName() + " 没有 public static void main(String[]): " + absent, absent);
        }
        // 入口点必须在原版引导之后才跑，而 Main 自己会调 Bootstrap.bootStrap()——所以触发点只有两个：
        // ② 的 RETURN 注入（装上了就什么都不做，等它来触发），或这里在调 Main 之前自己引导一次（① 兜底）。
        // 登记与点火之间的顺序由 seamedRun 一处写死，launch 不自己排第二遍。
        Map<String, ModClassLoader> modLoaders;
        try {
            modLoaders = HostRunner.openModLoaders(planned.mods(), jarsByFileName, loader, planned.classSet());
        } catch (IOException | RuntimeException | LinkageError unusable) {
            throw new LaunchRefused(MOD_LOADER_UNRESOLVED, "模组类加载器建不起来: " + unusable, unusable);
        }
        EntrypointArgumentProvider arguments = ForgeEntrypointArguments.combined(
                NeoForgeEntrypointArguments.declared(), ForgeEntrypointArguments.on(loader));
        EntrypointInvoker invoker = new EntrypointInvoker(arguments);
        // 扫描一次，两处共用：摘要行与加载期绑定读的是同一份 declarations（`sites` 是同一个 Scan 对象），
        // 不另算一份，否则「行上的数」与「绑定用的数」会各说各话。
        Map<String, HostRunner.ModDeclarations> declarations;
        HostRunner.GameBinding binding;
        try {
            declarations = HostRunner.declarationsOf(planned.mods(), jarsByFileName);
            binding = HostRunner.bindInGame(planned.mods(), declarations, modLoaders, jarsByFileName,
                    LoadReportWriter.gameDirOf(gameArgs).orElse(null), arguments, planned.classSet());
        } catch (IOException | RuntimeException | LinkageError unusable) {
            throw new LaunchRefused(GAME_BINDING_UNRESOLVED, "游戏内加载期绑定建不起来: " + unusable, unusable);
        }
        // 事实到这里就齐了（注入台账 + 适配面缺口），**必须在第一次要报告之前**交给已登记好的来源：
        // 标题屏要读的数字与落盘写的是同一个对象，两边各算一遍就是「界面说 0 项、文件里 3 条」的土壤。
        // 适配面的缺口（认不出的注册/订阅/钩子形态）与注入面的缺口进同一份报告：
        // 「缺口是债」这条要求只认一个地方能查到全部债，分两个来源就没人能数清。
        List<HostRunner.Gap> adapterGaps = binding.gaps();
        // 空集合 = 归属暂时算不出来（宿主级）；接入监听者→模组归属后只改这个实参。
        List<HostRunner.Gap> capabilityGaps = capabilityPersistenceGap(Set.of());
        // 绑定阶段的逐条失败（同模组重复注册 / 重复订阅 / 重复客户端钩子）：这些制品**已经在运行期**——
        // 上面的模组类加载器建好了、入口点也登记了，所以它们**不许**进 partialRefusals 那条「没进运行期」的通道：
        // 写盘前的不变式 requireRefusedNotDelivered 见到「REFUSED 且已交付」会直接抛，于是任何有重复注册的模组
        // 都会把整场启动打成 EXIT=3「加载器崩了」，而真因只是模组自己写重了一条。
        // 正确的那一栏是「已交付 + 部分生效」：报告里它们仍是进运行期的一行（结论 PARTIALLY_EFFECTIVE），
        // 每条失败进缺口台账——启动摘要的 abandoned 一节、unimute-report.json、Mods 屏读的是同一份明细，
        // 所以「玩家会看到什么」在这里只印一行指路，不另写一份文案。
        List<LoadRefusal> bindingFailures = binding.failures();
        if (!bindingFailures.isEmpty()) {
            out.accept("game-binding failures=" + bindingFailures.size() + " codes="
                    + bindingFailures.stream()
                            .map(LoadRefusal::code)
                            .distinct()
                            .sorted()
                            .collect(java.util.stream.Collectors.joining(","))
                    + "（制品已放行、启动不中止：游戏照常进；重复的那几项只生效先声明的一份，其余功能不受影响"
                    + "（结论 PARTIALLY_EFFECTIVE，逐条在报告的 artifacts 段与 abandoned 段）");
        }
        reportSource.partialRefusals(partialRefusals);
        reportSource.deliveredFailures(bindingFailures);
        reportSource.facts(
                planned.mods(), injection.ledger(), PendingEntrypoints::outcomesSnapshot,
                combine(injection.gaps(), adapterGaps, capabilityGaps,
                        nestedGaps(pipeline.nestedNotes(), planned.mods())));
        // 落地挂在这里而不是 launch 末尾：入口点刚跑完、引导已过，正是延迟项能落进原版注册表的那一格。
        java.util.concurrent.atomic.AtomicReference<RegistryBridge.Summary> registry =
                new java.util.concurrent.atomic.AtomicReference<>(binding.survey());
        // **报表在入口点跑完之后才第一次求值**：入口点那一维的结局是那时候才有的。
        // 先前这里提前求值并缓存（LoadReportHandle 只求值一次），于是真启动的 unimute-report.json 里
        // kind 只有 ARTIFACT、没有 ENTRYPOINT——模型里有、单测里有，唯独运行路径上没有。
        Set<String> armedModIds = Set.copyOf(planned.modIds());
        RegistryBridge.armAfterEntrypoints(() -> {
            // 落地缺口、读回快照缺口、落地后对账差异：只有走到这一格才存在，而报告此刻还没被取走。
            // 收下来并进**同一份**报告（`ReportSource#moreGaps`），与 CLI 路 `HostRunner.execute`
            // 把 `landing.gaps()` 并进 `Report#gaps()` 是同一个集合概念——两条路各说一套数的老病，
            // 就死在「缺口只打印、不进报告」这一格上。
            List<HostRunner.Gap> landingGaps = new ArrayList<>();
            RegistryBridge.Summary landed = HostRunner.landNow(binding, loader, landingGaps, out);
            reportSource.moreGaps(landingGaps);
            registry.set(landed);
            // 落地之后再投 FMLCommonSetupEvent：上游的次序是 RegisterEvent（落地）→ COMMON_SETUP，
            // 而模组的 setup 回调里常常就在用刚落地的东西，反过来会让它们读到空表。
            // 回调自己抛异常不吞：上游同样让模组的初始化异常冒到启动失败，吞掉才是把「模组坏了」写成「一切正常」。
            System.out.println(RegistryBridge.postCommonSetup(armedModIds));
            // 自证行在**定义完成之后**再印一次：构造期那一行只能证明表装上了，计数器必然还是 0。
            System.out.println(InterfaceInjection.line("loaded"));
            // 落盘这一步跑在注入钩子里：这里抛受检异常等于把玩家的初始化打断，所以报告取不到时
            // 只带码留一行、游戏继续（报告缺席是债，不是停机的理由）。
            optionalReport(out).ifPresent(armedReport -> {
                // 落地之后再落一份 phase=loaded：落地之前的快照必然 registered=0，
                // 没有这一份，「落地到底发生没发生」在文件里与日志里都没有证据。
                writeReport(gameArgs, armedReport, armedModIds, out, LoadReportWriter.Phase.LOADED, landed);
                reportAbandoned(armedReport, out);
            });
        });
        // 注册表在这一刻之后才「已激活」：模组构造期读 ForgeRegistries.ITEMS 拿到的是句柄（我们不给 null），
        // 但真正能落地的注册表是这一刻装好的。状态位与阶段心跳一起给，缺一个就说不出「卡在激活前还是激活后」。
        WatchdogHooks.note("NOTE_REGISTRY_ACTIVE", "true");
        WatchdogHooks.stage("STAGE_REGISTRY_ACTIVE", "registry bridge installed", 0);
        RegistryBridge.Summary survey = announceRegistrySurvey(binding, out);
        GameCrashReport.Context crashContext = new GameCrashReport.Context(
                String.join(",", planned.modIds()),
                indexLines.isEmpty() ? "host-index UNKNOWN（索引自述行没取到）" : String.join(" | ", indexLines),
                survey.line(),
                reportPathOf(gameArgs));
        // 加载阶段到此结束（注入、扫描、入口点都已登记），主循环还没开始：**就在这里落第一份报告**。
        // 放在 seamedRun 之后等于把报告挂在「玩家正常退出」上——关窗口、强杀、崩在中途都会让它永远不存在，
        // 而报告正是「缺口是债、必须看得见」那条要求的载体。此刻落地数可能还是 0，那是实情，不是缺省值。
        java.util.concurrent.atomic.AtomicBoolean exited = new java.util.concurrent.atomic.AtomicBoolean();
        writeReport(
                gameArgs, resolvedReport(), Set.copyOf(planned.modIds()), out, LoadReportWriter.Phase.LOADED, survey);
        installShutdownWrite(gameArgs, Set.copyOf(planned.modIds()), out, exited);
        return new Assembly(
                planned.mods(),
                modLoaders,
                invoker,
                injection.bootstrapHook(),
                loader,
                main,
                crashContext,
                resolvedReport(),
                Set.copyOf(planned.modIds()),
                registry,
                exited);
    }

    /**
     * 装配完成后交给 {@link #launch} 尾部的那组事实：**只装一次**，不重算。
     *
     * @param mods          这一轮被接受的模组（与报告里的 artifacts 同源）
     * @param modLoaders    模组类加载器（按制品名）
     * @param invoker       入口点调用器（实参来源已装配好）
     * @param bootstrapHook ② 的落地状态：装上了、由它的 RETURN 触发；没装上则 launch 自己兜底引导
     * @param loader        宿主类加载器（整条游戏生命周期的 TCCL）
     * @param main          游戏主类的那一个 {@code main(String[])} 方法
     * @param crashContext  崩溃页要的上下文（模组清单 / 索引自述 / 注册扫描 / 报告路径）
     * @param report        {@code phase=LOADED} 那份 {@code LoadReport}（与落盘同一个对象）
     * @param deliveredModIds 已经交给运行期的模组 id：`REFUSED` 与「已交付」的不变式按它判
     * @param registry      注册落地摘要（入口点跑完之后 {@code get()} 才是补齐的那份）
     * @param exited        「第二份已经写过」的标记，供进程结束钩子判
     */
    public record Assembly(
            List<UmIr.Mod> mods,
            Map<String, ModClassLoader> modLoaders,
            EntrypointInvoker invoker,
            InjectionWiring.HookStatus bootstrapHook,
            HostClassLoader loader,
            Method main,
            GameCrashReport.Context crashContext,
            LoadReport report,
            Set<String> deliveredModIds,
            java.util.concurrent.atomic.AtomicReference<RegistryBridge.Summary> registry,
            java.util.concurrent.atomic.AtomicBoolean exited) {

        public Assembly {
            mods = List.copyOf(mods);
            modLoaders = Map.copyOf(modLoaders);
            deliveredModIds = Set.copyOf(deliveredModIds);
        }
    }

    /**
     * 起游戏的完整路径：{@link #assemble} 之后登记入口点、兜底引导、调 {@code Main}，再补一份
     * {@code phase=EXITED} 报告。装配不在这里重写一遍——两条路共用同一段，验收读的数才不会与游戏读的分叉。
     */
    static void launch(
            List<String> gameArgs,
            Path hostJar,
            Path mappings,
            List<Path> libraries,
            List<Path> modJars,
            boolean strict,
            Consumer<String> out)
            throws LaunchRefused, IOException {
        Assembly assembled = assemble(gameArgs, hostJar, mappings, libraries, modJars, strict, out);
        try {
            seamedRun(
                    assembled.mods(),
                    assembled.modLoaders(),
                    assembled.invoker(),
                    assembled.bootstrapHook(),
                    () -> ensureBootstrappedBeforeMain(assembled.loader(), assembled.bootstrapHook(), out),
                    () -> invokeMain(assembled.main(), gameArgs, assembled.crashContext(), out),
                    out);
        } catch (WrittenBytecodeVerification.WrittenBytecodeInvalid invalid) {
            // 兜底引导那一段会懒加载游戏类：撞上我们写坏的字节一样按写回失败拒绝。
            throw new LaunchRefused(invalid.code(), invalid.detail(), invalid);
        }
        // 接缝跑完（pending==ran 已核对）再刷新一次：这一份把入口点执行计数补上。
        // 第一份（phase=loaded）已经在 Main 之前落过了，所以玩家中途被杀也有报告可读。
        writeReport(
                gameArgs, resolvedReport(), assembled.deliveredModIds(), out, LoadReportWriter.Phase.EXITED,
                assembled.registry().get());
        assembled.exited().set(true);
    }

    /**
     * 记下「第二份已经写过」，并注册进程结束钩子。
     *
     * <p>钩子只做一件事：**把内存里已经有的那个对象再写一次**（{@code phase=shutdown}）。
     * 它不许求值、不许加载类、不许碰网络——钩子里抛出去等于什么都没有，而这份文件正是
     * 「玩家强杀进程」时唯一的证据。
     */
    private static void installShutdownWrite(
            List<String> gameArgs, Set<String> delivered, Consumer<String> out,
            java.util.concurrent.atomic.AtomicBoolean exited) {
        Runtime.getRuntime().addShutdownHook(
                new Thread(() -> writeOnShutdown(gameArgs, delivered, out, exited), "unimute-report-shutdown"));
    }

    /**
     * 钩子体：第二份还没写就把内存里那份再落一次（{@code phase=shutdown}）。
     *
     * <p>单独成一个方法是为了能在不起真进程的情况下验它——「钩子里到底做了什么」只有能直接调到，
     * 才有判据可写。
     */
    static void writeOnShutdown(
            List<String> gameArgs, Set<String> delivered, Consumer<String> out,
            java.util.concurrent.atomic.AtomicBoolean exited) {
        if (exited.get()) {
            return;
        }
        LoadReportHandle.current().ifPresent(report ->
                writeReport(gameArgs, report, delivered, out, LoadReportWriter.Phase.SHUTDOWN));
    }

    /**
     * 加载阶段的注册扫描自述：扫一遍制品字节，把七项摘要行打出来并记住（崩溃页与界面读同一行）。
     *
     * <p>此刻还没有任何一条注册真的落地——{@code registered=0} 是实情：落地要等引导跑过、
     * 延迟项在入口点里登记之后（{@code landing=pending}）。**空着不打那一行才是失败**：那一行是
     * 「我们看见了什么」的唯一证据。
     *
     * <p>印的就是绑定那一次算出来的对象，不重新折一遍；记住的也是它，于是崩溃页、落盘、界面读到的
     * 与这一行是同一个 {@link RegistryBridge.Summary}。
     */
    private static RegistryBridge.Summary announceRegistrySurvey(HostRunner.GameBinding binding, Consumer<String> out) {
        RegistryBridge.Summary survey = binding.survey();
        RegistryBridge.remember(survey);
        out.accept(survey.line());
        for (RegistryBridge.Landed landed : survey.landed()) {
            out.accept(landed.line());
        }
        return survey;
    }

    /** 宿主级缺口的归属标识：把它记成某个模组的名字，就是拿模组的名字替我们背债。 */
    private static final String HOST_SCOPE = "host";

    /**
     * 「能力数据不落盘」这条债进缺口台账。
     *
     * <p><b>归属分两级</b>：受影响的是**我们的容器**，不是某个模组写错了，所以默认按
     * {@code scope=host} 记（{@code mod=host}）。逐件归属要等「监听者→模组归属」
     * （{@code ModLoader#postEventWithWrapInModOrder} 那条语义）落地——在那之前按看起来相关的模组点数就是编造，
     * 而编造的归属代价最高：玩家会去找模组作者，作者会说不是他的问题，两边都输。
     *
     * @param affectedModIds 受影响制品的模组标识。**空集合表示「归属暂时算不出来」，不是「没有受影响者」**；
     *        那一天的改动只在这个实参的来源上（把归属数据接进来），判据与产出点都不动。
     *        非空时一个模组一条，{@code scope=artifact}。
     */
    private static List<HostRunner.Gap> capabilityPersistenceGap(Set<String> affectedModIds) {
        if (!InterfaceInjection.capabilityContainerInjected()) {
            return List.of();
        }
        String consequence = "能力数据不落盘：世界保存并重载后，挂在物品/方块实体上的能力全部消失"
                + "（我们没有 serializeCaps/deserializeCaps 的调用点，也没有写出点）。"
                + "这不是上游存档格式兼容问题，是我们没实现；"
                + "附带一句：载入已有 Forge 存档同样读不回。";
        if (affectedModIds.isEmpty()) {
            return List.of(new HostRunner.Gap(
                    CAPABILITY_PERSISTENCE_GAP, HOST_SCOPE, "scope=" + HOST_SCOPE + " " + consequence));
        }
        List<String> mods = new ArrayList<>(affectedModIds);
        mods.sort(java.util.Comparator.naturalOrder());
        List<HostRunner.Gap> gaps = new ArrayList<>();
        for (String modId : mods) {
            gaps.add(new HostRunner.Gap(
                    CAPABILITY_PERSISTENCE_GAP, modId, "scope=artifact " + consequence));
        }
        return List.copyOf(gaps);
    }

    /** 两份缺口合成一份，按模组与码排序：报告里同一件事只出现一次。 */
    private static List<HostRunner.Gap> combine(
            List<HostRunner.Gap> injected, List<HostRunner.Gap> adapter, List<HostRunner.Gap> capability,
            List<HostRunner.Gap> conversion) {
        List<HostRunner.Gap> all = new ArrayList<>(injected);
        all.addAll(adapter);
        all.addAll(capability);
        all.addAll(conversion);
        all.sort(java.util.Comparator.comparing(HostRunner.Gap::modId)
                .thenComparing(HostRunner.Gap::code)
                .thenComparing(HostRunner.Gap::declaration));
        return List.copyOf(all);
    }

    /**
     * 转换侧留下的嵌套观测 → 报表缺口。
     *
     * <p>此前这一整段丢在 {@code NestedModules.Result.Collected#notes()} 里：只有测试读过它，于是
     * 「这一个内嵌 jar 我们没装」在启动摘要、{@code unimute-report.json}、Mods 屏三处出口里一个字都没有——
     * 玩家的模组少了一块功能，而三处都说「没有任何放弃」。归属由 {@code NestedModules} 写在行内（按 jar 文件名），
     * 这里只把它挂到产出它的那件制品上，**不解析正文**：码是行首那一段（L2 的格式约定），其余整段当证据。
     */
    static List<HostRunner.Gap> nestedGaps(Map<String, List<String>> notesByArtifact, List<UmIr.Mod> mods) {
        Map<String, String> modIdOfArtifact = new LinkedHashMap<>();
        for (UmIr.Mod mod : mods) {
            modIdOfArtifact.putIfAbsent(mod.artifact().fileName(), mod.mod().id());
        }
        List<HostRunner.Gap> gaps = new ArrayList<>();
        for (Map.Entry<String, List<String>> entry : notesByArtifact.entrySet()) {
            String modId = modIdOfArtifact.getOrDefault(entry.getKey(), LoadReportWriter.undeclaredId(entry.getKey()));
            for (String note : entry.getValue()) {
                // 这里**不抛**：报表这一步抛出去就是又一处「描述加载失败 → 加载不发生」。
                // 没有分隔符（L2 的格式破了）时整行当码、整行当证据——行在报表里会出现两遍，
                // 一眼看得出格式不对，而这比崩掉或静默丢掉都便宜。
                int split = note.indexOf(' ');
                String code = split <= 0 ? note : note.substring(0, split);
                String body = split <= 0 ? note : note.substring(split + 1);
                gaps.add(new HostRunner.Gap(code, modId, body));
            }
        }
        return List.copyOf(gaps);
    }

    /**
     * 装配期事实的持有器：**来源先登记、事实随后填进来**。
     *
     * <p>为什么需要它：「界面与落盘不能各算一份」这条判据要求报告只有一个来源，但登记发生在装配之后时，
     * 装配期的任何一条拒绝都会让「报告来源没有登记」把这次启动判成 {@code INTERNAL_DEFECT}——
     * <b>拒绝路径本身成了新的崩溃点</b>。持有器把「已登记」与「已填满」拆开：登记永远成功，
     * 填不满时报告照实说「本次没有装配出任何制品」，那就是此刻的事实。
     */
    static final class ReportSource implements Supplier<LoadReport> {

        private final List<Path> modJars;
        private volatile LoadReport fixed;
        private volatile boolean filled;
        private volatile List<UmIr.Mod> mods = List.of();
        private volatile List<InjectionEngine.LedgerEntry> ledger = List.of();
        /**
         * 入口点结局用**取值函数**而不是快照：报表可能在入口点跑之前与之后各求值一次
         * （{@code phase=loaded} 与 {@code phase=exited}），拿快照会让「跑过了」的那份报表
         * 仍然写着「没派发 [ENTRYPOINT_NOT_REACHED]」——同一份日志里两处相反，读者无法判断谁对。
         */
        private volatile Supplier<List<PendingEntrypoints.EntrypointOutcome>> entrypoints = List::of;
        private volatile List<HostRunner.Gap> gaps = List.of();
        private volatile List<LoadRefusal> partialRefusals = List.of();
        /**
         * 绑定阶段失败：制品**已经进了运行期**，所以它们不改「进没进运行期」这一轴，
         * 只把「这一项没生效」挂到对应制品行上（{@link LoadReportWriter#bindingFailures}）。
         *
         * <p>与 {@link #partialRefusals} 分成两个字段的理由写死在这里：混成一个列表，就等于允许一条
         * 「已交付」的失败被写成 {@code REFUSED}——那是本仓库明令禁止的并轨，而它的显形方式是启动直接崩。
         */
        private volatile List<LoadRefusal> deliveredFailures = List.of();

        ReportSource(List<Path> modJars) {
            this.modJars = List.copyOf(modJars);
        }

        /**
         * 装配被拒：这份报告固定成拒绝形态，之后不再被事实覆盖。
         *
         * <p>拒绝记录为空时不许走「每件都拒」那条：那是「没有一件被交给加载器」，与「每一件都被拒」
         * 是两件不同的事。空集合改成一条整体状态，码由调用方给（就是它接下来要抛的那个码）。
         */
        void refused(List<LoadRefusal> refusals, List<UmIr.Mod> converted, String emptyCode, String emptyDetail) {
            this.fixed = refusals.isEmpty()
                    ? LoadReportWriter.nothingAssembled(emptyCode, emptyDetail)
                    : LoadReportWriter.refused(refusals, converted, modJars);
        }

        /** 组模式里有几件被拒、其余放行：被拒的那几件在报表里各自一行，不许因为整组装上了就消失。 */
        void partialRefusals(List<LoadRefusal> refusals) {
            this.partialRefusals = List.copyOf(refusals);
        }

        /**
         * 已交付制品的绑定阶段失败：合并进「进运行期」的那份报表，不另起一份、也不改判决轴。
         *
         * <p>与 {@link #partialRefusals} 的分界只有一条判据：这张纸到底进没进运行期。
         * 这里进来的都是进过的（类加载器已建、入口点已登记），所以它们只能是
         * {@code PARTIALLY_EFFECTIVE} + 缺口台账。
         */
        void deliveredFailures(List<LoadRefusal> refusals) {
            this.deliveredFailures = List.copyOf(refusals);
        }

        /**
         * 装配之后才产生的缺口（目前只有运行期落地与读回对账那一批）：并进同一份报告，不另起一份。
         *
         * <p>为什么不重调 {@link #facts}：那要求调用方把「装配期缺口」那几路 {@code combine} 再算一遍，
         * 于是同一份缺口集合有两个拼装点，迟早分叉。这里只追加，拼装点仍然只有一个。
         */
        void moreGaps(List<HostRunner.Gap> extra) {
            if (extra.isEmpty()) {
                return;
            }
            List<HostRunner.Gap> merged = new ArrayList<>(gaps);
            merged.addAll(extra);
            this.gaps = List.copyOf(merged);
        }

        /** 装配完成：把事实交进来。 */
        void facts(
                List<UmIr.Mod> mods,
                List<InjectionEngine.LedgerEntry> ledger,
                Supplier<List<PendingEntrypoints.EntrypointOutcome>> entrypoints,
                List<HostRunner.Gap> gaps) {
            this.mods = List.copyOf(mods);
            this.ledger = List.copyOf(ledger);
            this.entrypoints = java.util.Objects.requireNonNull(entrypoints, "entrypoints");
            this.gaps = List.copyOf(gaps);
            this.filled = true;
        }

        @Override
        public LoadReport get() {
            LoadReport settled = fixed;
            if (settled != null) {
                return settled;
            }
            if (!filled) {
                // 还没走到装配完成：零制品是事实，不是缺省值——报告里一件制品都没有，正是因为一件都没装配出来。
                // 但它不许写成「每一件都被拒」：那些制品一次都没被交给加载器。
                return LoadReportWriter.nothingAssembled(
                        dev.unimute.failure.HostCodes.LOAD_REPORT_NOTHING_ASSEMBLED,
                        "报告在装配完成前被取走：一件制品都没有被装配出来，真实原因见同一轮日志里的退出码与错误码");
            }
            try {
                LoadReport delivered = LoadReportWriter.delivered(mods, ledger, entrypoints.get(), gaps);
                if (!deliveredFailures.isEmpty()) {
                    // 绑定阶段失败挂在已经进运行期的那一行上：结论仍是「进了运行期」，只是这一项没生效。
                    // 挂不上的失败照打一行——编一行制品或塞进别人的行都会让报表说出不存在的事实。
                    LoadReportWriter.BindFailures bindFailure =
                            LoadReportWriter.bindingFailures(delivered, deliveredFailures, mods, modJars);
                    for (LoadRefusal unattached : bindFailure.unattached()) {
                        System.out.println("game-binding-unattached " + unattached);
                    }
                    delivered = bindFailure.report();
                }
                if (partialRefusals.isEmpty()) {
                    return delivered;
                }
                // 组模式：放行的那几件与拒绝的那几行必须出现在**同一份报表**里，否则「部分拒绝」
                // 在文件里只剩半边事实——被拒的制品缺席等于把拒绝藏起来。
                //
                // 但**同一件制品只许一行**：真机 A 组实测过把整批拒绝那一路的结果直接拼上来的后果——
                // 那一路按「每一件都被拒」给所有 jar 各开一行，于是 solmaid 出现两次，
                // LoadReport 的不变式抛 IllegalArgumentException，整份报表退回「每件一行 INTERNAL_DEFECT」。
                // 已放行的制品把逐条拒绝并进同一行、记 GAP；没进运行期的才各占一行 REFUSED。
                return LoadReportWriter.withPartialRefusals(delivered, partialRefusals);
            } catch (RuntimeException broken) {
                // 最后一道：连逐件兜底都失效时，报表仍要出来（每件一行自证），加载不许因此停下。
                return LoadReportWriter.reportDefect(broken, mods);
            }
        }
    }

    /** 报告可用时取出来；取不到带码留一行就返回空——这一步在注入钩子里，不许抛。 */
    private static java.util.Optional<LoadReport> optionalReport(Consumer<String> out) {
        try {
            return java.util.Optional.of(resolvedReport());
        } catch (LaunchRefused unavailable) {
            refuseReportSkipped(unavailable, out);
            return java.util.Optional.empty();
        }
    }

    /** 「这次没有报表」的唯一出口：码与人话一起打，不抛。 */
    private static void refuseReportSkipped(LaunchRefused unavailable, Consumer<String> out) {
        out.accept("report-write skipped code=" + unavailable.code() + " reason=" + unavailable.getMessage());
    }

    /** 落盘要的那份对象：来源没登记就带码拒绝，绝不在这里另算一份。 */
    private static LoadReport resolvedReport() throws LaunchRefused {
        return LoadReportHandle.current()
                .orElseThrow(() -> new LaunchRefused(
                        INTERNAL_DEFECT, "报告来源没有登记，界面与落盘不能各算一份", null));
    }

    /**
     * 把崩溃导到游戏内崩溃页；接不上就落一条带码的拒绝记录。
     *
     * <p>「哪一种失败形态会走到这里」：主类 {@code main} 抛出、且原版 {@code Minecraft} 实例已经存在
     * （窗口已在玩家屏幕上）——也就是玩家看得见游戏、随后崩掉的那一类。窗口期（实例还没建）不走这条。
     */
    private static void showGameCrashPage(
            ClassLoader loader, Throwable cause, GameCrashReport.Context crashContext, Consumer<String> out) {
        try {
            GameCrashReport.present(loader, cause, GAME_MAIN_THREW, crashContext);
        } catch (GameCrashReport.Unavailable broken) {
            HostFailure refusal = HostFailure.refuseLoaderGap(
                    "game-crash-page",
                    HostCodes.CRASH_PAGE_UNAVAILABLE,
                    "CLS-002",
                    GAME_MAIN_THREW,
                    "游戏窗口已存在，但没能把异常导到原版崩溃页：" + broken.getMessage());
            out.accept(refusal.code() + ": " + refusal.detail() + "；首帧 " + firstFrame(cause));
        }
    }

    /** 崩溃页上的报告路径：只从透传的启动参数取（与写报告同一取法），取不到写 UNKNOWN，不猜一个默认目录。 */
    private static String reportPathOf(List<String> gameArgs) {
        return LoadReportWriter.gameDirOf(gameArgs)
                .map(directory -> directory.resolve("unimute-report.json").toString())
                .orElse("UNKNOWN（启动参数里没有可用的 gameDir）");
    }

    /**
     * 落一份加载报告到 {@code <gameDir>/unimute-report.json}，拿不到游戏目录则只记一行台账。
     *
     * <p>gameDir 只从透传的启动参数里取（{@link LoadReportWriter#gameDirOf}，与
     * {@code UnimuteEntry} 同一取法）：参数是玩家/启动器给的唯一事实，我们不改、不猜，
     * 拿不到就不写——编一个默认目录等于把报告塞到别的地方去。
     *
     * <p>包内可见是给夹具用的：这条路上「拿不到 gameDir」只打一行台账，起一次真实启动才能碰到它，
     * 而「没写报表要在日志里留痕」必须能在不起游戏的情况下验。
     *
     * <p>不带 phase 的这个重载按「主循环已结束」（{@link LoadReportWriter.Phase#EXITED}）写，与
     * {@link LoadReportWriter#write} 的同名重载同一口径。
     */
    static void writeReport(
            List<String> gameArgs, LoadReport report, Set<String> delivered, Consumer<String> out) {
        writeReport(gameArgs, report, delivered, out, LoadReportWriter.Phase.EXITED, null);
    }

    static void writeReport(
            List<String> gameArgs,
            LoadReport report,
            Set<String> delivered,
            Consumer<String> out,
            LoadReportWriter.Phase phase) {
        writeReport(gameArgs, report, delivered, out, phase, null);
    }

    static void writeReport(
            List<String> gameArgs,
            LoadReport report,
            Set<String> delivered,
            Consumer<String> out,
            LoadReportWriter.Phase phase,
            RegistryBridge.Summary survey) {
        Optional<Path> gameDir = LoadReportWriter.gameDirOf(gameArgs);
        if (gameDir.isEmpty()) {
            refuseReportWithoutGameDir(out);
            return;
        }
        LoadReportWriter.write(report, delivered, gameDir.get(), out, phase, survey);
    }

    /**
     * 启动参数里没有 {@code --gameDir}：本次不写盘。
     *
     * <p>码 {@value HostFailure#REPORT_GAME_DIR_ABSENT} 与理由一起进台账——**没有报告**这件事本身
     * 必须留痕，否则验收脚本会以为「这次加载没有放弃任何东西」。
     */
    private static void refuseReportWithoutGameDir(Consumer<String> out) {
        out.accept("report-write skipped code=" + HostFailure.REPORT_GAME_DIR_ABSENT
                + " reason=启动参数里没有 " + LoadReportWriter.GAME_DIR_FLAG
                + "（原样透传，不替玩家猜目录），本次不写 " + LoadReportWriter.FILE_NAME);
    }

    /**
     * 注入摘要：与 {@code LoaderMain.runHost} 逐字一致的三段（类表行、计数行、逐条台账），外加缺口行。
     *
     * <p>为什么接缝必须自己打这几行：{@code aa52b71a} 那次启动只看到
     * {@code UNIMUTE_ENTRY delegating to … passThroughArguments=24}、一条 {@code injection applied} 都没有，
     * 而真相是注入管线一次都没执行。摘要落在这里，接缝有没有真的跑过注入就成了日志里可读的事实，
     * 不再靠「代码里看起来调过」推断。
     *
     * <p>格式按 {@code LoaderMain} 抄写而不是另写一套：两条启动路径（{@code --run} 与接缝）的报告
     * 要能被同一个解析器读，多一个字就等于多一套口径。
     *
     * @param classTableSize 注入用的类表条数（宿主字节 + 库字节）
     * @param hostClassSize  宿主字节条数
     * @param libraryCount   库 jar 个数
     * @param out            报告落点（生产是 {@code System.out}，夹具收进列表）
     */
    static void reportInjection(
            InjectionWiring.Applied injection, int classTableSize, int hostClassSize, int libraryCount,
            Consumer<String> out) {
        out.accept("injection-class-table " + classTableSize + " (host=" + hostClassSize
                + " libraries=" + libraryCount + ")");
        out.accept(injection.summary());
        for (String line : injection.ledgerLines()) {
            out.accept(line);
        }
        for (HostRunner.Gap gap : injection.gaps()) {
            out.accept(gap.line());
        }
    }

    /**
     * 身份作答的自证行：**我们答哪些 id**、版本表从哪来。
     *
     * <p>为什么要印 id 清单而不只印来源：加载器身份查询（{@code Platform.isForge()}/{@code Loader.isModLoaded()}
     * 那一族）由我们作答，而「我们认得哪几个身份」是一个可被模组问出来的面——只印 {@code source=} 时，
     * 读日志的人知道表从哪来，却不知道我们答不答 {@code neoforge}。契约里多一个 id、少一个 id，
     * 在这里必须看得见。这一行也是 {@code dev.unimute.host.shims.LoaderIdentity#identities()} 的唯一读者。
     */
    static String identitySelfEvidence() {
        return "loader-identity source=" + dev.unimute.host.shims.LoaderIdentity.where()
                + " identities=" + String.join(",", dev.unimute.host.shims.LoaderIdentity.identities());
    }

    /**
     * 启动摘要里「本次加载我们放弃了什么」这一节。
     *
     * <p>数据只有一份：{@link LoadReport#abandonedLines()}——与 {@code unimute-report.json}、Mods 屏
     * 读的是同一个 {@link LoadReport} 对象。在这里另算一遍放弃清单，迟早出现「摘要说 13 条、文件里 11 条」，
     * 而两份不一致的报表比没有报表更贵：读的人不知道该信哪一份。
     *
     * <p>干净件只占**一行**「全部生效」：{@code abandonedLines()} 已经是这个口径（逐条只列没生效的），
     * 所以这里只加一节头与前缀，不二次聚合、不再数一遍。
     *
     * <p>为什么它必须在摘要里而不只在文件里：{@code LoadReport.abandonedLines()} 此前全仓只有测试在调，
     * 于是「本次加载我们放弃了什么」这一屏在真实启动里从没出现过——台账算出 1887 条缺口也没人看得见。
     */
    static void reportAbandoned(LoadReport report, Consumer<String> out) {
        // 缺表时被放过的那几件：按用户口径记缺口、继续加载、逐条打印；--strict 才中止。
        for (String gap : ModByteProjection.drainHostGaps()) {
            out.accept(gap);
        }
        for (LoadReport.Artifact artifact : report.artifacts()) {
            long gaps = artifact.details().stream()
                    .filter(detail -> detail.kind() == LoadReport.Kind.GAP)
                    .count();
            out.accept("artifact mod=" + artifact.name() + " gaps=" + gaps
                    + " verdict=" + artifact.verdict());
        }
        List<String> lines = report.abandonedLines();
        out.accept("abandoned-section artifacts=" + report.artifacts().size() + " lines=" + lines.size());
        for (String line : lines) {
            out.accept("abandoned " + line);
        }
        // 监听器失败也要进这一屏：故障隔离之后它们是「这一轮谁没生效」的主要来源，
        // 只写在逐行日志里，读摘要的人会以为本次一件都没坏。
        out.accept(EventDispatch.failureSummaryLine());
        // 宿主门面那一栏：AT 成员定位不到、界面/启动画面建不起来、事件永不派发这些带码事实。
        // 它们不属于任何一件制品（是我们自己的装配面），所以不并进上面按制品分行的那一段。
        // 文本只有一个来源：{@link HostBridge.FacadeGap#line()}——即时那一行与这里印的是同一份。
        // 0 条也照打 `none`：静默与「没有缺口」在日志里长得一模一样，而这两件事的下一步完全不同。
        List<HostBridge.FacadeGap> facadeGaps = HostBridge.gaps();
        out.accept("abandoned-host gaps=" + facadeGaps.size());
        if (facadeGaps.isEmpty()) {
            out.accept("abandoned-host none（宿主门面本次没有缺口：AT、界面、事件派发面上没有「加载器未做到」的事）");
        } else {
            for (HostBridge.FacadeGap gap : facadeGaps) {
                out.accept("abandoned-host " + gap.line());
            }
        }
        // 玩家那一版：一件一行、人话、自带「还能不能玩」。上面那批是台账（机器可读），
        // 这一批是屏幕与摘要里给人读的同一件事——两批同源（同一份 LoadReport），不各算一遍。
        for (GapNotice.Row row : GapNotice.notices(report)) {
            out.accept("gap-line " + row.line());
        }
        // 「我们改了什么」：摘 access 位是唯一一类**主动改写原版语义**的变换，读日志的人必须能看见。
        // 与缺口分节：缺口是「我们没做到」，这里是「我们做了且不打算藏着」。
        // 0 条也照打 none：静默与「本次没改原版」在日志里长得一模一样。
        List<String> applied = ClassTransforms.appliedLines();
        out.accept("class-transform-section applied=" + applied.size());
        if (applied.isEmpty()) {
            out.accept("class-transform-section none（本次没有摘过任何原版 access 位）");
        } else {
            for (String line : applied) {
                out.accept("class-transform " + line);
            }
        }
        for (String line : ClassTransforms.skippedLines()) {
            out.accept("class-transform " + line);
        }
    }

    /** 接缝里的一步：可能是兜底引导，也可能是调 {@code Main}；两种都能以接缝拒绝收场。 */
    @FunctionalInterface
    interface Step {
        void run() throws LaunchRefused;
    }

    /**
     * 接缝的顺序本体——「解析参数之后、起游戏之前」的一切都在这里，按固定次序：
     *
     * <pre>
     *   登记（台账 entrypoints deferred pending=N）→ ② 未装上时兜底点火并立刻核对
     *   → 调 Main（② 在 Bootstrap.bootStrap() 的 RETURN 上点火，台账 entrypoints ran=N）→ 核对 pending==ran
     * </pre>
     *
     * <p>包内可见是为了让夹具能不起游戏就验这个顺序：假 Main 是一段记录「轮到我时 ran 是几」的动作，
     * 兜底那一步换成直接点火。顺序一旦被改写（例如先调 Main 再登记），探针与台账立刻对不上。
     *
     * @param hook            ② 的落地状态；{@code applied=true} 时点火发生在 Main 内部，这里不提前引导
     * @param bootstrapIfAbsent ① 兜底：② 没装上时在 Main 之前补一次引导（本身就是点火，会打 ran=N）
     * @param main            调用游戏主类的那一步
     * @return 本次加载的登记簿：{@code reset()} 只清静态的「当前实例」，实例上的执行记录仍可读，
     *         报表按模组分行用它，不另数一遍
     */
    static PendingEntrypoints seamedRun(
            List<UmIr.Mod> mods,
            Map<String, ModClassLoader> modLoaders,
            EntrypointInvoker invoker,
            InjectionWiring.HookStatus hook,
            Step bootstrapIfAbsent,
            Step main,
            Consumer<String> ledger)
            throws LaunchRefused {
        PendingEntrypoints pending = HostRunner.deferEntrypoints(mods, modLoaders, invoker, ledger);
        try {
            if (!hook.applied()) {
                // Main 之前就点火：兜底引导本身就是那个触发点。点完立刻核对，别等 Main 跑完才发现没跑。
                bootstrapIfAbsent.run();
                requireEntrypointsRan(pending);
            }
            main.run();
            // ② 的主路：Bootstrap.bootStrap() 的 RETURN 在 Main 内部触发。Main 返回时两个数必须相等。
            requireEntrypointsRan(pending);
        } finally {
            // 登记簿只属于这一次加载：无论上面是跑完、拒绝还是 Main 抛出，都不留给下一次加载。
            PendingEntrypoints.reset();
        }
        return pending;
    }

    /**
     * 核对台账：登记了几个入口点，就必须执行几个。
     *
     * <p>为什么是拒绝而不是日志：两行数字不相等时，玩家看到的是「模组装了却不生效」，而那两行挨着印在日志里、
     * 谁也不看。证据必须写清 pending 与 ran 各是多少、差的是哪几条（登记项自己的类#方法），以及执行期失败
     * 的首条码——让复查者不用回放就知道掉在哪。
     */
    private static void requireEntrypointsRan(PendingEntrypoints pending) throws LaunchRefused {
        int deferred = pending.pendingCount();
        int ran = pending.ranCount();
        if (deferred == ran) {
            return;
        }
        List<LoadRefusal> failures = pending.failures();
        String evidence = "entrypoints pending=" + deferred + " ran=" + ran + " delta=" + (deferred - ran)
                + " 未执行=" + String.join(",", pending.unexecuted())
                + " 执行期失败=" + (failures.isEmpty()
                        ? "无"
                        : failures.size() + " 条，首条 " + failures.get(0).code()
                                + " subject=" + failures.get(0).subject()
                                + " detail=" + failures.get(0).detail());
        throw new LaunchRefused(ENTRYPOINT_PENDING_MISMATCH, evidence, null);
    }

    /**
     * 调游戏主类：抛出按 {@value #GAME_MAIN_THREW} 拒绝，带首帧；不可调用则是接缝自身的问题。
     *
     * <p>抛出的那一刻先问一句「窗口在不在」：在，就把异常导到原版崩溃页（玩家认得那一页，正文里有我们的一节）；
     * 不在，就走引导链那一层的老路。**判据是实例存不存在，不是有没有异常**——把窗口期的失败塞进一个
     * 还不存在的窗口，只会多一条伪造的路径。退出码与 stdout 判决行都不变。
     */
    private static void invokeMain(
            Method main, List<String> gameArgs, GameCrashReport.Context crashContext, Consumer<String> out)
            throws LaunchRefused {
        try {
            main.invoke(null, (Object) gameArgs.toArray(new String[0]));
        } catch (InvocationTargetException thrown) {
            Throwable cause = thrown.getCause() == null ? thrown : thrown.getCause();
            WrittenBytecodeVerification.WrittenBytecodeInvalid invalid = writtenBytecodeFailure(cause);
            if (invalid != null) {
                // 游戏跑到某个类才撞上我们写坏的字节：这是写回校验的拒绝，不折成 GAME_MAIN_THREW——
                // 后者会让人去查主类，而坏字节在别的类里。
                throw new LaunchRefused(invalid.code(), invalid.detail(), invalid);
            }
            // 窗口在，就把这次崩溃导到玩家认得的那一页；窗口不在就不走——那是引导链那一层的事。
            showGameCrashPage(main.getDeclaringClass().getClassLoader(), cause, crashContext, out);
            throw new LaunchRefused(GAME_MAIN_THREW, firstFrame(cause), cause);
        } catch (IllegalAccessException | IllegalArgumentException unusable) {
            throw new LaunchRefused(GAME_MAIN_NOT_INVOCABLE, "主类 main 不可调用: " + unusable, unusable);
        }
    }

    /**
     * 是写回校验抛的吗（可能被 JVM 再包一层 {@code ExceptionInInitializerError} 之类）。
     *
     * @return 写回失败本身，或 {@code null} 表示这次失败与写回校验无关
     */
    private static WrittenBytecodeVerification.WrittenBytecodeInvalid writtenBytecodeFailure(Throwable failure) {
        Throwable current = failure;
        for (int depth = 0; current != null && depth < WRITTEN_FAILURE_CHAIN_DEPTH; depth++) {
            if (current instanceof WrittenBytecodeVerification.WrittenBytecodeInvalid invalid) {
                return invalid;
            }
            current = current.getCause();
        }
        return null;
    }

    /** 沿 {@code cause} 链找写回校验失败的最大层数：够穿 JVM 的几层包装，又不会在环上打转。 */
    private static final int WRITTEN_FAILURE_CHAIN_DEPTH = 8;

    /** 首帧证据：异常类名 + 最内层我们或游戏的帧，够人一眼看出崩在哪。 */
    private static String firstFrame(Throwable failure) {
        StackTraceElement[] frames = failure.getStackTrace();
        String frame = frames.length == 0 ? "无帧" : frames[0].toString();
        return failure.getClass().getName() + ": " + failure.getMessage() + " @ " + frame;
    }

    /**
     * ① 兜底：在调 {@code Main} 之前由我们反射调用原版引导，再触发待执行入口点。
     *
     * <p>只有 ② 没装上时才走到这里。引导类或方法解析不到不是「跳过」，而是拒绝：入口点没有触发点，
     * 继续往下就等于静默不跑入口点，而玩家只会看到模组没生效。
     */
    private static void ensureBootstrappedBeforeMain(
            HostClassLoader loader, InjectionWiring.HookStatus hook, Consumer<String> out) throws LaunchRefused {
        Class<?> bootstrap;
        try {
            bootstrap = Class.forName(BootstrapHook.TARGET_CLASS, false, loader);
        } catch (ClassNotFoundException | LinkageError absent) {
            throw new LaunchRefused(BOOTSTRAP_FALLBACK_UNRESOLVED,
                    BootstrapHook.TARGET_CLASS + " 在宿主加载器里不存在，入口点没有可用的触发点: " + absent, absent);
        }
        Method bootStrap;
        try {
            bootStrap = bootstrap.getMethod(BootstrapHook.BOOT_STRAP);
        } catch (NoSuchMethodException absent) {
            throw new LaunchRefused(BOOTSTRAP_FALLBACK_UNRESOLVED,
                    BootstrapHook.TARGET_CLASS + " 没有 public " + BootstrapHook.BOOT_STRAP
                            + BootstrapHook.BOOT_STRAP_DESCRIPTOR + ": " + absent, absent);
        }
        try {
            PendingEntrypoints.bootstrapBeforeMain(() -> invokeBootStrap(bootStrap), hook, out);
        } catch (IllegalStateException failed) {
            // 受检异常穿不过 Runnable，invokeBootStrap 已按码包成 IllegalStateException；这里折成接缝拒绝记录。
            throw new LaunchRefused(BOOTSTRAP_FALLBACK_THREW, failed.getMessage(), failed.getCause());
        }
    }

    /** 反射调用原版引导；异常按码包成 IllegalStateException（码在消息首行，接缝据此拒绝）。 */
    private static void invokeBootStrap(Method bootStrap) {
        try {
            bootStrap.invoke(null);
        } catch (InvocationTargetException thrown) {
            Throwable cause = thrown.getCause() == null ? thrown : thrown.getCause();
            throw new IllegalStateException(BOOTSTRAP_FALLBACK_THREW + ": 原版引导抛出 " + firstFrame(cause), cause);
        } catch (IllegalAccessException unusable) {
            throw new IllegalStateException(BOOTSTRAP_FALLBACK_THREW + ": 引导方法不可调用: " + unusable, unusable);
        }
    }

}
