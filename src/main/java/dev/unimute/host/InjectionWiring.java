package dev.unimute.host;

import dev.unimute.failure.LedgerCodes;
import dev.unimute.inject.InjectionEngine;
import dev.unimute.inject.TypeAssignability;
import dev.unimute.ir.UmIr;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 注入接线：转换产物（UMIR 里的 Mixin 声明）→ 注入层生产入口 {@link InjectionEngine} → 逐条台账。
 *
 * <p>宿主侧只调用，不改写任何字节码逻辑——变换的正确性属于注入层。本类负责把它接进加载流程：
 * 每个模组声明的 Mixin 类字节从这里喂进去，宿主类字节递进去，三种状态
 * （{@code APPLIED} / {@code LOCATED} / {@code REFUSED}）分开计数、逐条进加载报告。
 *
 * <p>三种状态绝不合并展示：{@code LOCATED} 是「定位到了但还没改写」，算成 {@code APPLIED} 会让报告撒谎；
 * {@code REFUSED} 更不是「跳过」。
 *
 * <p>能力边界：Mixin 类字节按 UMIR 的 {@code classEntry} 从制品里读；读不到时记一条
 * {@code MIXIN_CLASS_BYTES_ABSENT} 缺口，不猜。
 */
public final class InjectionWiring {

    /**
     * ② 的落地状态：{@code BootstrapHook} 对原版引导方法 RETURN 的那条注入到底装上没有。
     *
     * <p>两种事实分开：{@code applied=true} 时触发点由钩子承担，兜底一行都不许打；
     * {@code applied=false} 时 {@code reason} 就是「为什么没装上」的码，兜底行原样引用它。
     * 值全部取自注入台账那一行，不猜。
     */
    public record HookStatus(boolean applied, String reason) {

        /** 台账里连一条 BootstrapHook 的计划都没有：注入源没进管线，不是「目标不存在」。 */
        static final String NOT_LEDGERED = "BOOTSTRAP_HOOK_NOT_LEDGERED";

        public HookStatus {
            reason = reason == null ? "" : reason;
        }
    }

    /**
     * 变换后的宿主字节 + 台账 + 三态计数 + 缺席计数 + 缺口 + ② 的落地状态。
     *
     * <p>台账存两份、各有用处：{@code ledgerLines} 是打给人看的成品行，{@code ledger} 是同一个台账的
     * 结构化本体，供 {@link LoadReportWriter} 按模组分行装配报表——从成品行反解字段会在措辞一改时静默失配，
     * 所以不解析字符串。
     *
     * <p><b>内置注入源不在任何一件模组的账上。</b>{@code ledger} 与三态计数只装模组自己字节码里的注解；
     * 宿主自有的站点（{@code BUILTIN_HOOK_CLASSES}）走 {@code builtinSites} 单列一节，一次运行一份，
     * 不进制品的 injection 行、不进 {@code carried}、不进 {@code gaps}。混在一起时，一件零 mixin 配置的制品
     * （cloth-config 那类 248 条条目、0 个 mixin 配置）会报出 40 条 {@code APPLIED}，而那条数字与它自己的
     * 字节码没有任何关系——读者会把我们垫片面的成绩算成模组的，反过来也分不清「模组少了哪条注入」与
     * 「我们自己的钩子没装上」。
     *
     * <p><b>两栏都还在，只是分处。</b>内置源那三个数（applied/located/absent）印在 {@code builtin-sites}
     * 头一行，模组那个数印在 {@link #summary()}。摆在同一行里时，每一个读它的人、每一处计数都必须记得
     * 按来源过滤才不会把两个数加在一起——今天两次假绿都是「消费方忘了过滤」的直接后果，所以正确性放在
     * 默认路径上：走不到一起，就没人需要记得。
     *
     * <p><b>缺席是第三项，不是第四个状态也不是拒绝。</b>对账从两项改成三项：
     * {@code declared == carried + refused + absent}（{@code carried} = {@code applied + located}）。
     * {@code absent} 指模组自己说可以没有的东西（{@code require=0} 零匹配 / {@code required=false} 目标类不在），
     * 三个桶互斥、各记一次，不出现在 {@code carried}/{@code refused}/{@code gaps} 里，**不进我方债、
     * 不进通过率的拒绝计数**：它不是我们没做到，是模组没要。行形是 {@code absent <described>}。
     *
     * <p><b>缺席行的原因码为什么印 {@code reason=} 而不是 {@code code=}。</b>一部分缺席带台账原因码
     * （{@code SKIPPED_OPTIONAL_TARGET}、{@code TARGET_PROVIDED_BY_PLATFORM}、{@code GENERATED_MEMBER_SKIPPED}
     * 这类），把它们放进 {@code code=} 就把说明行说成了拒绝行——{@code code=} 在全部日志里一直是**拒绝码**的
     * 位置，读的人必然把「模组没要」读成「模组写错」。同一个值、两个位置：{@code code=} 只给拒绝码，
     * {@code reason=} 给台账原因。内置站点的缺席行（{@code builtin-site … state=absent … reason=NO_PLAN}）同一条规矩。
     *
     * <p><b>零匹配那一档的台账条目现在没有原因码</b>（{@code InjectionEngine} 建它时 {@code code=""}），
     * 所以那一行印出来只有 {@code absent … owner=}，说不出为什么缺席。这一格不在这里补：补它要挑一枚
     * 台账码，而{@code LedgerCodes#INJECTION_ZERO_MATCH_TOLERATED} 那个码**曾经登记过、已经删了**——
     * 删的理由是零匹配本身不构成缺口（{@code require=0} 下它正是模组要的宽容，不是我们没做到）。
     * 所以这里没有码可挂，也不许替产出方编一枚：{@code inject/**} 要真需要区分「零匹配」与别的缺席，
     * 该由它自己产出带语义的码，装配层只负责原样印出来。
     *
     * <p><b>这三份行为什么分字段，而不是塞进一个 {@code ledgerLines}：</b>那个字段的行形被冻结用例钉着——
     * 每行都以 {@code injection } 开头，且「含 {@code REFUSED} 的行数」必须恰好等于 {@code refused()}。
     * 内置站点（{@code builtin-site }）与缺席（{@code absent }）混进去，两条都当场破。
     */
    public record Applied(
            Map<String, byte[]> transformedClasses,
            List<String> ledgerLines,
            List<String> absentLines,
            List<String> builtinSites,
            List<InjectionEngine.LedgerEntry> ledger,
            int applied,
            int located,
            int refused,
            int absent,
            List<HostRunner.Gap> gaps,
            HookStatus bootstrapHook,
            dev.unimute.inject.LandingArbitration.Analysis landing,
            java.util.Optional<Refusal> refusal) {

        public Applied {
            Map<String, byte[]> copy = new LinkedHashMap<>();
            for (Map.Entry<String, byte[]> entry : transformedClasses.entrySet()) {
                copy.put(entry.getKey(), entry.getValue().clone());
            }
            transformedClasses = Map.copyOf(copy);
            ledgerLines = List.copyOf(ledgerLines);
            absentLines = List.copyOf(absentLines);
            builtinSites = List.copyOf(builtinSites);
            ledger = List.copyOf(ledger);
            gaps = List.copyOf(gaps);
            if (bootstrapHook == null) {
                throw new IllegalArgumentException(
                        "Applied.bootstrapHook 不得为 null：钩子装没装上必须是显式事实，不能用缺席表达");
            }
            refusal = refusal == null ? java.util.Optional.empty() : refusal;
            if (landing == null) {
                throw new IllegalArgumentException(
                        "Applied.landing 不得为 null：落点裁定「这次问了没问、谁与谁双持」必须显式给出，"
                                + "用缺席表达会让装配层分不清「没冲突」与「没算」");
            }
            if (applied < 0 || located < 0 || refused < 0 || absent < 0) {
                throw new IllegalStateException("四桶计数不得为负：applied=" + applied + " located=" + located
                        + " refused=" + refused + " absent=" + absent
                        + "（counted 只数模组自己那一栏，内置源在 builtin-sites 那一节里自成一栏）");
            }
        }

        @Override
        public Map<String, byte[]> transformedClasses() {
            Map<String, byte[]> copy = new LinkedHashMap<>();
            for (Map.Entry<String, byte[]> entry : transformedClasses.entrySet()) {
                copy.put(entry.getKey(), entry.getValue().clone());
            }
            return Map.copyOf(copy);
        }

        /** 注入阶段的带码拒绝事实：码 + 人话。判决行与退出码由 {@code LoaderMain} 一处产出。 */
        public record Refusal(String code, String why) {
            public Refusal {
                if (code == null || code.isBlank() || why == null || why.isBlank()) {
                    throw new IllegalArgumentException("拒绝事实必须有码与理由");
                }
            }
        }

        /** 带上一条拒绝事实（装配层不再自己打判决行、也不再自造退出码）。 */
        public Applied withRefusal(String code, String why) {
            return new Applied(transformedClasses, ledgerLines, absentLines, builtinSites, ledger, applied, located,
                    refused, absent, gaps, bootstrapHook, landing, java.util.Optional.of(new Refusal(code, why)));
        }

        /**
         * 在已有的台账行前面补几行（注入落点选择的玩家面告知）。
         *
         * <p>只动 {@code ledgerLines}：计数、缺口、台账本身都不变——那几行是「你上次选过」的告知，
         * 不是判决，混进四桶计数会让「一件制品注入了几条」变成一个说不清的数。
         */
        public Applied withLeadingLines(List<String> leading) {
            if (leading.isEmpty()) {
                return this;
            }
            List<String> merged = new ArrayList<>(leading);
            merged.addAll(ledgerLines);
            return new Applied(transformedClasses, merged, absentLines, builtinSites, ledger, applied, located,
                    refused, absent, gaps, bootstrapHook, landing, refusal);
        }

        /**
         * 三态分开的一行计数，直接进加载报告。**只数模组自己的注解**：内置站点在那份单列节里，
         * 把它们的计数折进这一行就会让一件没有 mixin 配置的制品看起来也有注入生效。
         */
        public String summary() {
            return "injection applied=" + applied + " located=" + located + " refused=" + refused
                    + " classes=" + transformedClasses.size();
        }
    }

    /** 制品名解析不到可读源（顶层 jar 不在、或嵌套层读不出来）：我们的债，记缺口不拒启动。 */
    static final String ARTIFACT_UNRESOLVED =
            dev.unimute.failure.CapabilityGapCodes.Code.MOD_ARTIFACT_UNRESOLVED.code();

    /** 注入源一条计划都没生成：它既没 APPLIED 也没 REFUSED，最容易从日志里消失。 */
    static final String NO_PLAN = dev.unimute.failure.CapabilityGapCodes.Code.INJECTION_NO_PLAN.code();

    /** 宿主自有的注入源（{@code source=BUILTIN}）：每次启动都跑，不依赖任何模组声明。 */
    private static final List<String> BUILTIN_HOOK_CLASSES = List.of(
            "dev.unimute.host.builtin.TitleScreenHook",
            "dev.unimute.host.builtin.TitleScreenFooterHook",
            "dev.unimute.host.builtin.WindowTitleHook",
            "dev.unimute.host.builtin.LoadingOverlayHook",
            "dev.unimute.host.builtin.LoadingPhaseHook",
            "dev.unimute.host.builtin.InGameHudHook",
            "dev.unimute.host.builtin.ClientTickHook",
            "dev.unimute.host.builtin.CropGrowHook",
            "dev.unimute.host.builtin.StemGrowHook",
            "dev.unimute.host.builtin.NetherWartGrowHook",
            "dev.unimute.host.builtin.SugarCaneGrowHook",
            "dev.unimute.host.builtin.SweetBerryGrowHook",
            "dev.unimute.host.builtin.ChorusFlowerGrowHook",
            "dev.unimute.host.builtin.PlayerInteractHook",
            "dev.unimute.host.builtin.PackRepositoryHook",
            "dev.unimute.host.builtin.BootstrapHook");

    /** 入口点触发点的注入源：它的落地状态决定走 ② 钩子还是 ① 兜底。 */
    private static final String BOOTSTRAP_HOOK_CLASS = "dev.unimute.host.builtin.BootstrapHook";

    /**
     * 注入处理器会调到的成员——**这份名单是唯一清单**，{@link #verifyHandlerCalls} 逐条按 public 解析。
     *
     * <p>为什么要自证而不只是“记得写 public”：处理器被合进原版类（例如
     * {@code net.minecraft.class_310}），调用点就住在那个类里。跨包访问非 public 成员的后果是
     * {@code IllegalAccessError}，而它发生在 {@code Initializing game} 阶段——游戏直接死，且栈上只有我们自己的类名。
     * 真实事故：{@code SplashStatus.overlayReplaced} 当时是包可见。这条检查在注入之前跑，
     * 不合格就带码拒绝启动，而不是让游戏死在半途。
     */
    private static final List<HandlerCall> HANDLER_CALLS = List.of(
            new HandlerCall("dev.unimute.host.builtin.SplashStatus", "draw", Object.class),
            new HandlerCall("dev.unimute.host.builtin.SplashStatus", "overlayReplaced", Object.class),
            new HandlerCall("dev.unimute.host.builtin.WindowBrand", "enforce"),
            new HandlerCall("dev.unimute.host.builtin.ModsButton", "install"),
            new HandlerCall("dev.unimute.host.builtin.TitleFooter", "draw", Object.class),
            new HandlerCall("dev.unimute.host.builtin.HudDispatch", "render", Object.class, float.class),
            new HandlerCall("dev.unimute.host.builtin.CropGrowDispatch", "before",
                    Object.class, Object.class, Object.class, boolean.class),
            new HandlerCall("dev.unimute.host.builtin.CropGrowDispatch", "after",
                    Object.class, Object.class),
            new HandlerCall("dev.unimute.host.builtin.PlayerInteractDispatch", "rightClickBlock",
                    Object.class, Object.class, Object.class),
            new HandlerCall("dev.unimute.host.builtin.PlayerInteractDispatch", "leftClickBlock",
                    Object.class, Object.class, Object.class, Object.class),
            // 返回类型是合并后的新表：上游那张是 ImmutableMap，改它会 UnsupportedOperationException，
            // 而且不回写等于没做——所以 handler 的形制是「收一张表、返回一张表」。
            new HandlerCall("dev.unimute.host.builtin.packs.PackMount", "merged", java.util.Map.class),
            new HandlerCall("dev.unimute.host.builtin.packs.PackMount", "reorder", java.util.Collection.class, java.util.List.class),
            new HandlerCall("dev.unimute.host.PendingEntrypoints", "triggerFromBootstrap"));

    /** 一条“处理器 → 被调成员”。{@code parameters} 只用于精确解析，不参与判定。 */
    private record HandlerCall(String owner, String method, Class<?>... parameters) {}

    /**
     * 逐条核对：类必须 public、成员必须 public——**判据看的是处理器自己的那份字节，不是它在这条类路径上装不装得起来**。
     *
     * <p>为什么不用 {@link Class#forName} + {@link Class#getMethod}：那问的是「这个类在当前类路径上能不能被加载」。
     * 处理器会被合进原版类、在宿主加载器里执行，它的签名带 intermediary 名（{@code class_3259}/{@code class_3288}/
     * {@code class_2561}）——那些类只在宿主加载器里有。于是 {@code Class.forName} 在有宿主索引的运行期通过、
     * 在没有宿主类路径的测试里直接 {@code NoClassDefFoundError}，三条用例被这个「能不能加载」连带炸掉。
     * <b>「能不能加载」不是「是不是 public」</b>：把两者当成一件事，是这一族错误的模板。
     *
     * <p>所以这里读字节、用 ASM 看访问标记：类访问位要有 {@code ACC_PUBLIC}，方法表里要有同名同描述符且带
     * {@code ACC_PUBLIC} 的那一条。描述符由 {@code Class<?>} 值直接拼出来（这一份清单里的形参全是 JDK 类型与
     * {@code Object}），不解析签名里的任何类型。
     */
    private static void verifyHandlerCalls() {
        for (HandlerCall call : HANDLER_CALLS) {
            byte[] bytes = handlerBytes(call.owner());
            boolean[] flags = new boolean[2];
            String wanted = descriptorOf(call);
            new org.objectweb.asm.ClassReader(bytes).accept(
                    new org.objectweb.asm.ClassVisitor(org.objectweb.asm.Opcodes.ASM9) {
                        @Override
                        public void visit(int version, int access, String name, String signature,
                                String superName, String[] interfaces) {
                            flags[0] = (access & org.objectweb.asm.Opcodes.ACC_PUBLIC) != 0;
                        }

                        @Override
                        public org.objectweb.asm.MethodVisitor visitMethod(int access, String name,
                                String descriptor, String signature, String[] exceptions) {
                            // 只比形参：返回类型不在判据里（{@code getMethod} 也不看它），
                            // 比返回类型会把 {@code CropGrowDispatch#before}（返回 boolean）判成「不存在」。
                            if (name.equals(call.method()) && descriptor.startsWith(wanted)) {
                                flags[1] = (access & org.objectweb.asm.Opcodes.ACC_PUBLIC) != 0;
                            }
                            return null;
                        }
                    },
                    org.objectweb.asm.ClassReader.SKIP_CODE
                            | org.objectweb.asm.ClassReader.SKIP_DEBUG
                            | org.objectweb.asm.ClassReader.SKIP_FRAMES);
            if (!flags[0]) {
                throw refuseHandlerCall("被注入字节码调用的类不是 public: " + call.owner(), null);
            }
            if (!flags[1]) {
                throw refuseHandlerCall("注入处理器要调的成员不是 public（或不存在）: "
                        + call.owner() + "#" + call.method() + "；它被合进原版类后调用，非 public 即 IllegalAccessError",
                        null);
            }
        }
    }

    /** 处理器自己的字节：只读字节，**不定义类**——定义了就等于把「能不能链接」拉进判据。 */
    private static byte[] handlerBytes(String owner) {
        String resource = "/" + owner.replace('.', '/') + ".class";
        try (InputStream in = InjectionWiring.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw refuseHandlerCall("注入处理器要调的类不存在: " + owner, null);
            }
            return in.readAllBytes();
        } catch (IOException unreadable) {
            throw refuseHandlerCall("注入处理器的字节读不出来: " + owner, unreadable);
        }
    }

    /** 形参描述符：这一份清单里只有 {@code Object} 与 JDK 类型，按 JVM 描述符规则直接拼。 */
    private static String descriptorOf(HandlerCall call) {
        StringBuilder descriptor = new StringBuilder("(");
        for (Class<?> parameter : call.parameters()) {
            if (parameter == void.class) {
                descriptor.append('V');
            } else if (parameter.isPrimitive()) {
                descriptor.append(primitiveCode(parameter));
            } else {
                descriptor.append('L').append(parameter.getName().replace('.', '/')).append(';');
            }
        }
        return descriptor.append(")").toString();
    }

    private static char primitiveCode(Class<?> primitive) {
        if (primitive == int.class) {
            return 'I';
        }
        if (primitive == boolean.class) {
            return 'Z';
        }
        if (primitive == float.class) {
            return 'F';
        }
        if (primitive == long.class) {
            return 'J';
        }
        if (primitive == double.class) {
            return 'D';
        }
        if (primitive == byte.class) {
            return 'B';
        }
        if (primitive == char.class) {
            return 'C';
        }
        if (primitive == short.class) {
            return 'S';
        }
        throw new IllegalStateException("未登记的基本类型: " + primitive.getName()
                + "（判据加了分支却没有结算点）");
    }

    private static ModClassLoader.HostFailureException refuseHandlerCall(String detail, Throwable cause) {
        String text = cause == null ? detail : detail + "（" + cause + "）";
        return new ModClassLoader.HostFailureException(HostFailure.refuseLoaderGap(
                "injection", HostFailure.HOOK_MEMBER_NOT_PUBLIC, "CLS-004", "host", text));
    }

    private InjectionWiring() {}

    /**
     * 跑一遍注入。
     *
     * @param mods           已放行的 UMIR（Mixin 声明从这里来）
     * @param jarsByFileName 制品文件名 → 路径（读 Mixin 类字节）
     * @param hostClasses    宿主类字节：内部名 → 字节（{@link HostClassLoader#readClasses} 的结果）
     */
    public static Applied apply(List<UmIr.Mod> mods, Map<String, Path> jarsByFileName, Map<String, byte[]> hostClasses)
            throws IOException {
        return apply(mods, jarsByFileName, hostClasses, TypeAssignability.NONE, false);
    }

    /**
     * 同一段装配，带上类型层级查询端口。
     *
     * <p>为什么必须由装配层递进来：{@code @Coerce} 的宽返回要判「目标类型能不能赋给处理器声明的类型」，
     * 而层级数据只有宿主索引有。不接线时端口是 {@link TypeAssignability#NONE}——每个宽判断都落
     * {@code UNKNOWN}（我方债），不会静默放宽，但也永远做不出 {@code YES} 的那一次补 {@code CHECKCAST}。
     *
     * @param types 类型层级端口；没有索引时传 {@link TypeAssignability#NONE}，含义是「我们不知道」而不是「不可能」
     */
    public static Applied apply(List<UmIr.Mod> mods, Map<String, Path> jarsByFileName, Map<String, byte[]> hostClasses,
            TypeAssignability types) throws IOException {
        return apply(mods, jarsByFileName, hostClasses, types, false);
    }

    /**
     * 同一段装配，并显式给出严格模式：{@code strict} 就是玩家的 {@code --strict}，**原样往下传**。
     *
     * <p><b>为什么必须由调用方递进来，不能在装配层从别处推。}</b>「这份配置要求至少几处匹配」（{@code defaultRequire}）
     * 与「不许有任何能力缺口」（{@code --strict}）是两件事：前者是模组的声明，后者是玩家的选择。用一个数推另一个，
     * 就会出现「模组写了 require=1，于是我们替他开了严格模式」——玩家没点头，模组也没这个意思，而结局是整件被拒。
     *
     * <p>严格档的结局见 {@link InjectionEngine#applyPerSource(List, InjectionEngine.Targets, boolean)}：
     * 形态合法而没承载的声明带**同一个码**变成拒绝，不换码——两档说的是同一批事实，只有结局不同。
     *
     * @param strict 玩家的 {@code --strict}；{@code false} 是默认（缺口记一行、继续加载，玩家知情）
     */
    /**
     * 制品根目录：第一件制品的父目录（绝对路径）。
     *
     * <p>与 {@code LoaderMain#arbitrate} 的算法一致——注入级与制品级冲突写同一个 choices 文件，两处各算一遍就会分叉。
     */
    private static Path modsRoot(Map<String, Path> jarsByFileName) {
        return jarsByFileName.values().stream()
                .findFirst()
                .map(jar -> jar.toAbsolutePath().getParent())
                .orElseGet(() -> Path.of(".").toAbsolutePath());
    }

    public static Applied apply(List<UmIr.Mod> mods, Map<String, Path> jarsByFileName, Map<String, byte[]> hostClasses,
            TypeAssignability types, boolean strict) throws IOException {
        Objects.requireNonNull(mods, "mods");
        Objects.requireNonNull(types, "types");
        Objects.requireNonNull(jarsByFileName, "jarsByFileName");
        Objects.requireNonNull(hostClasses, "hostClasses");
        // 先自证「处理器要调的成员都是 public」，再动手注入：不合格时带码拒绝启动，
        // 而不是让游戏死在 Initializing game（那一步没人能从中看出是我们的可见性问题）。
        verifyHandlerCalls();
        List<InjectionEngine.MixinSource> mixins = new ArrayList<>();
        // 宿主自有的注入源排在最前：门面（标题界面的 Mods 按钮）与入口点触发点，都不依赖任何模组声明。
        // 它们不属于任何模组配置，所以下界由我们显式声明为 0（不要求）：缺了会抛，而不是由 0 兜底——
        // 「内置站点零匹配」按缺席记（builtin-site state=absent），那是既有的口径。
        for (String builtin : BUILTIN_HOOK_CLASSES) {
            mixins.add(new InjectionEngine.MixinSource(builtin, builtinHookBytes(builtin), 0));
        }
        List<HostRunner.Gap> gaps = new ArrayList<>();
        // 制品自有类按「一件制品一个包」交出去，并表规则在 {@link #applyForBatch} 里，不在这里再写一遍。
        List<ArtifactClasses> artifacts = new ArrayList<>();
        // 注解字符串的对照：每个混合类所在配置声明的 refmap。读的是制品**自己**的那份文件，
        // 不是我们另算的一张表——refmap 是制品构建期写下的，它说的才是「这个名字指哪一格」。
        Map<String, dev.unimute.convert.RefMap> refMaps = new LinkedHashMap<>();
        // mixin 类 → 模组 id：台账只说「哪条声明落在哪个类上」，模组身份只有这一层知道。
        // 缺口要归到具体模组就得在这里建一次对照——注入引擎不认识制品，回溯归属只能靠这张表。
        Map<String, String> modByMixin = new LinkedHashMap<>();
        for (UmIr.Mod mod : mods) {
            java.util.Optional<ArtifactSources.Source> artifact =
                    ArtifactSources.resolve(jarsByFileName, mod.artifact().fileName());
            if (artifact.isEmpty()) {
                // 查不到制品 = 我们的债：记缺口、跳过这件的注入，其余继续。
                // 不许招裸 IllegalStateException——那会把「我们没实现嵌套读取」记成「加载器自身缺陷」并拒掉整次启动。
                gaps.add(new HostRunner.Gap(
                        ARTIFACT_UNRESOLVED,
                        mod.mod().id(),
                        mod.artifact().fileName()));
                continue;
            }
            ArtifactClasses own = new ArtifactClasses(mod.artifact().fileName(), artifact.get().classes());
            if (artifacts.stream().noneMatch(known -> known.name().equals(own.name()))) {
                artifacts.add(own);
            }
            for (UmIr.MixinConfig config : mod.mixins()) {
                readRefMap(artifact.get(), config).ifPresent(refMap -> {
                    for (UmIr.MixinClass mixin : config.mixins()) {
                        refMaps.putIfAbsent(mixin.className().replace('.', '/'), refMap);
                    }
                });
                for (UmIr.MixinClass mixin : config.mixins()) {
                    byte[] bytes = artifact.get().bytesOf(mixin.classEntry()).orElse(null);
                    if (bytes == null) {
                        gaps.add(new HostRunner.Gap(
                                dev.unimute.failure.CapabilityGapCodes.Code.MIXIN_CLASS_BYTES_ABSENT.code(),
                                mod.mod().id(),
                                mixin.className() + " @ " + mixin.classEntry() + " config=" + config.configId()));
                        continue;
                    }
                    // 下界跟着**这一份配置**走：同一批装配里各配置的 defaultRequire 互不相干，
                    // 折成一个全局数就是拿一份的 require 去判另一份的注入点。
                    // 这个值来自转换器解析后的 IR：制品没声明时三个转换器按上游缺省填 0 并留证据行，
                    // 所以到这份装配里它是「已解析的结论」——0 表示**制品没有计数要求**，不是「我们不知道」。
                    mixins.add(new InjectionEngine.MixinSource(
                            mixin.className(), bytes, config.requiredCount()));
                    modByMixin.put(mixin.className(), mod.mod().id());
                }
            }
        }
        // 同一段装配：并表、翻译、引擎调用、台账行全在 applyForBatch 里，这里只把制品读取阶段的缺口并回去。
        //
        // 两步：先用落盘的选择跑一遍 → 裁定发现面不干净就交给门（问玩家 / 复用 / 带码拒绝）→
        // 用门交出来的存活集合**再跑一遍**。第一趟只拿去问玩家，它的字节与台账整体丢弃。
        Path choicesFile = LandingChoiceGate.choicesFileFor(modsRoot(jarsByFileName));
        Applied first = applyForBatch(mixins, hostClasses, artifacts, refMaps, modByMixin, types, strict,
                LandingChoiceGate.remembered(choicesFile));
        if (!first.landing().clean()) {
            // 两阶段：第一趟只拿去问玩家（字节与台账整体丢弃），问完用存活集合重解析一遍。
            LandingChoiceGate.Resolved resolved = LandingChoiceGate.resolve(
                    first.landing(), modByMixin, choicesFile, strict, LaunchChoice.installed());
            if (resolved.blocked()) {
                // 拒绝事实交回 runHost：判决行与退出码只在那里产出，这里不打行、不自造退出码。
                return first.withRefusal(resolved.refusalCode().orElse(LaunchChoice.UNAVAILABLE), resolved.refusalWhy())
                        .withLeadingLines(resolved.lines());
            }
            first = applyForBatch(mixins, hostClasses, artifacts, refMaps, modByMixin, types, strict,
                    resolved.choices()).withLeadingLines(resolved.lines());
        }
        Applied batch = first;
        List<HostRunner.Gap> allGaps = new ArrayList<>(batch.gaps());
        allGaps.addAll(gaps);
        return new Applied(batch.transformedClasses(), batch.ledgerLines(), batch.absentLines(), batch.builtinSites(),
                batch.ledger(), batch.applied(), batch.located(), batch.refused(), batch.absent(), allGaps,
                batch.bootstrapHook(), batch.landing(), batch.refusal());
    }

    /**
     * 制品为一份 mixin 配置声明的 refmap：先按配置名推约定文件名（{@code create.mixins.json} 旁边就是
     * {@code create.refmap.json}，配置里一个字都不提），再读那份 JSON。
     *
     * <p>读不出来时只留一行、不换码：refmap 的形态问题由转换层按它自己的条款判（那里有制品的上下文），
     * 这里多立一枚码等于同一件事两个出口。
     */
    private static java.util.Optional<dev.unimute.convert.RefMap> readRefMap(
            ArtifactSources.Source artifact, UmIr.MixinConfig config) {
        // 「这条约定文件名不在制品里」是正常缺席，用 Optional 链表达；读到了才解析，解析失败走 refuse*。
        return dev.unimute.convert.RefMap.conventionalCandidates(config.configEntry()).stream()
                .map(artifact::bytesOf)
                .flatMap(java.util.Optional::stream)
                .findFirst()
                .flatMap(bytes -> parseRefMap(bytes, config));
    }

    /** 解析一份 refmap：读不出来时走 {@link #refuseRefMap} 留痕，不静默当成「没有对照」。 */
    private static java.util.Optional<dev.unimute.convert.RefMap> parseRefMap(
            byte[] bytes, UmIr.MixinConfig config) {
        try {
            return java.util.Optional.of(dev.unimute.convert.RefMap.parse(bytes));
        } catch (IOException unreadable) {
            return refuseRefMap(config, unreadable);
        }
    }

    /**
     * refmap 读不出来时的唯一出口：留一行带配置名与原因的记录，并让这一份不参与翻译。
     *
     * <p>为什么这条不能静默：refmap 是成员名的唯一对照。它读不出来时那份制品的成员级翻译会整片落空，
     * 而落空在报表上与「模组没写这条对照」长得一模一样。先让「我们没读到」被看见一次，再谈是谁的问题。
     */
    private static java.util.Optional<dev.unimute.convert.RefMap> refuseRefMap(
            UmIr.MixinConfig config, IOException unreadable) {
        System.out.println("refmap-unreadable config=" + config.configEntry()
                + " reason=" + unreadable.getMessage() + "（这一份的成员级对照本次不参与翻译）");
        return java.util.Optional.empty();
    }

    /**
     * 一批制品的自有类。**这是 harness 与产品唯一共用的装配入口的入参形态**：
     * 调用方只交出「制品名 + 它的全部类字节」，怎么并进目标类表由 {@link InjectionWiring} 一处决定。
     *
     * @param name    制品文件名（或任何能指回它的标识）
     * @param classes 内部名 → 字节
     */
    public record ArtifactClasses(String name, Map<String, byte[]> classes) {
        public ArtifactClasses {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(classes, "classes");
        }
    }

    /**
     * 批处理入口：**产品与评测 harness 走同一段装配**。
     *
     * <p>为什么要有它：语料 harness 曾经自己拼 {@code new Targets(hosts, modClasses)}，于是「测的那条路
     * 不是运行走的那条」——它验的是 harness 自己那套合并规则，产品里那套（含重复类的记账与自证行）
     * 一次都没被验过。现在两条路都从这里进，别处不许再拼 {@code Targets}。
     *
     * <p><b>每个 {@code MixinSource} 必须带上它自己那份配置的下界</b>（三参构造：
     * {@code new MixinSource(name, bytes, config.requiredCount())}）。装配内核走的是逐份入口，
     * 两参构造造出来的 source 会被引擎当场拒绝并点名是哪一份——「下界没给」与「下界为 0」是两个事实，
     * 用 0 给缺失兜底就是把一份真实的计数要求静默吞掉。
     *
     * @param mixins      本批要跑的注入源（由调用方按自己手里有的制品读出来，每份带自己的下界）
     * @param hostClasses 宿主类字节（内部名 → 字节）
     * @param artifacts   本批制品的自有类；**并表规则在这里，不在调用方**
     * @throws IOException 宿主自有注入源的字节读不出来（那是构建缺文件，不是模组的问题）
     */
    public static Applied applyForBatch(List<InjectionEngine.MixinSource> mixins, Map<String, byte[]> hostClasses,
            List<ArtifactClasses> artifacts) throws IOException {
        return applyForBatch(mixins, hostClasses, artifacts, Map.of(), Map.of(), TypeAssignability.NONE, false);
    }

    /**
     * 同一段装配，多带一张「混合类 → 制品 refmap」的表。
     *
     * <p>为什么必须在装配这一层：注解里的字符串（{@code @Inject(method="getTooltipLines")}）由 refmap 在加载期
     * 翻译，而注入引擎读的是制品<b>原始</b>字节——不把 refmap 交给翻译层，成员名就永远差一跳，
     * 真实存在的目标会被记成不存在（语料实测 245 条里 199 条属于这一类）。
     *
     * @param refMaps 混合类（内部名或点分名）→ 该混合类所在配置声明的 refmap；没有就传空表
     */
    public static Applied applyForBatch(List<InjectionEngine.MixinSource> mixins, Map<String, byte[]> hostClasses,
            List<ArtifactClasses> artifacts, Map<String, dev.unimute.convert.RefMap> refMaps) throws IOException {
        return applyForBatch(mixins, hostClasses, artifacts, refMaps, Map.of(), TypeAssignability.NONE, false);
    }

    /**
     * 同一段装配，再带一张「混合类 → 模组 id」的对照与一条类型层级查询端口。
     *
     * <p>为什么这条对照要在装配这一层：台账行只带混合类名与目标类，模组身份只有调用方（{@link #apply}）
     * 知道。缺口写成 {@code mod=<id>} 才算「债归谁」，归不出来时也不许就近归给第一个模组——那会把我们的
     * 缺口记到某个模组头上，玩家会去找模组作者，作者会说不是他的问题。
     *
     * <p>为什么层级端口也在这里：{@code @Coerce} 的宽返回要判「目标类型能不能赋给处理器声明的类型」，
     * 而层级数据只有宿主索引有。不接线时端口是 {@link TypeAssignability#NONE}——每个宽判断都落
     * {@code UNKNOWN}（我方债），不会静默放宽，但也永远做不出 {@code YES} 的那一次补 {@code CHECKCAST}。
     *
     * @param modByMixin 混合类（与 {@link InjectionEngine.MixinSource#className()} 同形）→ 模组 id；
     *        没有对照时传空表，缺口行会显式写 {@code owner=unresolved}
     * @param types 类型层级端口；没有索引时传 {@link TypeAssignability#NONE}，含义是「我们不知道」而不是「不可能」
     */
    public static Applied applyForBatch(List<InjectionEngine.MixinSource> mixins, Map<String, byte[]> hostClasses,
            List<ArtifactClasses> artifacts, Map<String, dev.unimute.convert.RefMap> refMaps,
            Map<String, String> modByMixin, TypeAssignability types) throws IOException {
        return applyForBatch(mixins, hostClasses, artifacts, refMaps, modByMixin, types, false);
    }

    /**
     * 同一段装配，再带玩家的严格模式；{@code strict} 原样交给注入引擎，**不在这里另行解释**。
     *
     * <p>这一层只做一件事：把 {@link #apply} 递下来的那个布尔接到引擎上。装配层若自己判「要不要严格」，
     * 就会出现两个判据（玩家的选择 + 装配层的推断），而日志里只剩一个结局，谁也说不清是哪一条生效的。
     */
    public static Applied applyForBatch(List<InjectionEngine.MixinSource> mixins, Map<String, byte[]> hostClasses,
            List<ArtifactClasses> artifacts, Map<String, dev.unimute.convert.RefMap> refMaps,
            Map<String, String> modByMixin, TypeAssignability types, boolean strict) throws IOException {
        return applyForBatch(mixins, hostClasses, artifacts, refMaps, modByMixin, types, strict, Map.of());
    }

    /**
     * 同上一版，另带玩家已落盘的注入落点选择（冲突指纹 → 存活侧计划键）。
     *
     * <p>空表 = 没有任何已存选择：真冲突就带码停下，由 {@code apply} 那一层去问玩家。
     */
    public static Applied applyForBatch(List<InjectionEngine.MixinSource> mixins, Map<String, byte[]> hostClasses,
            List<ArtifactClasses> artifacts, Map<String, dev.unimute.convert.RefMap> refMaps,
            Map<String, String> modByMixin, TypeAssignability types, boolean strict,
            Map<String, String> landingChoices) throws IOException {
        Objects.requireNonNull(mixins, "mixins");
        Objects.requireNonNull(hostClasses, "hostClasses");
        Objects.requireNonNull(artifacts, "artifacts");
        Objects.requireNonNull(refMaps, "refMaps");
        Objects.requireNonNull(modByMixin, "modByMixin");
        Objects.requireNonNull(types, "types");
        Objects.requireNonNull(landingChoices, "landingChoices");
        Map<String, byte[]> modClasses = new TreeMap<>();
        List<String> classTableNotes = new ArrayList<>();
        for (ArtifactClasses artifact : artifacts) {
            for (Map.Entry<String, byte[]> own : artifact.classes().entrySet()) {
                byte[] previous = modClasses.putIfAbsent(own.getKey(), own.getValue());
                if (previous != null && !java.util.Arrays.equals(previous, own.getValue())) {
                    classTableNotes.add("injection class-table duplicate class=" + own.getKey()
                            + " from=" + artifact.name()
                            + "（同名两份字节不同；类归属的裁决在装载那一步，这里保留先读到的那份参与注入）");
                }
            }
        }
        List<InjectionEngine.MixinSource> all = new ArrayList<>();
        for (String builtin : BUILTIN_HOOK_CLASSES) {
            all.add(new InjectionEngine.MixinSource(builtin, builtinHookBytes(builtin), 0));
        }
        all.addAll(mixins);
        return run(all, hostClasses, modClasses, classTableNotes, artifacts.size(), new ArrayList<>(), refMaps,
                modByMixin, types, strict, landingChoices);
    }

    /**
     * 装配内核：两张类表 + 一次引擎调用 + 台账行。{@link #apply} 与 {@link #applyForBatch} 都只经由它，
     * 「同一段代码」这句话由这里兑现，而不是两份长得像的实现。
     */
    private static Applied run(List<InjectionEngine.MixinSource> mixins, Map<String, byte[]> hostClasses,
            Map<String, byte[]> modClasses, List<String> classTableNotes, int artifactsRead,
            List<HostRunner.Gap> gaps, Map<String, dev.unimute.convert.RefMap> refMaps,
            Map<String, String> modByMixin, TypeAssignability types, boolean strict,
            Map<String, String> landingChoices) {
        // 注入目标名一律过同一套翻译：我们自己的内置钩子写的是 intermediary 名，而 Forge 族的宿主索引是
        // mojmap 名（UNIM-70：5 个钩子在 mojmap 路径上 TARGET_CLASS_ABSENT 25 条）。翻译只在「宿主类表里
        // 有没有这个名字」上判，不改变任何包对模组的可见性。
        // 宿主表 + 制品表一起进 Targets：引擎按 owner=HOST|MOD 记账，缺哪一半都是我们的视野缺口。
        // 逐份入口：每个 MixinSource 带的是**它自己那份配置**的 defaultRequire。此前这里走两参重载，
        // 引擎内部把下界写死成 DEFAULT_REQUIRE=0，于是「@Inject(require = N) 要求的注入处数没找到」
        // 在产品路上永远不会失败——模组少了功能，日志里什么都没有。下界是逐个配置取下来的，
        // 不是一次装配一个数：折成一个数就是拿一份配置的 require 去判另一份的注入点。
        // 严格模式是**玩家的选择**，由调用方一路递到这里，不在这里从任何别的数推。此前引擎把
        // `defaultRequire >= 1` 当成「不许有缺口」，于是模组写一句 require=1 就等于替玩家开了严格模式——
        // 玩家没点头、模组也没这个意思，结局却是整件被拒。现在两个判据分开：下界管计数，strict 管结局。
        InjectionEngine.Outcome outcome = InjectionEngine.applyPerSourceWithChoices(mixins,
                new InjectionEngine.Targets(hostClasses, modClasses, null)
                        .withTranslation(HostNamespaceTranslation.forHost(hostClasses, refMaps))
                        .withTypeAssignability(types),
                strict, landingChoices);
        List<String> lines = new ArrayList<>();
        // 自证行：两张表各多少类、读了几件制品。0 也照打——「表没装配上」与「装配了但没类」必须区分得开。
        // 行首必须是 `injection `：台账是**一种语法**的若干行（`injection <kind> <描述>`），报表按这个前缀切分，
        // 少一个空格那行就被读成「不认识的类别」而不是「一张表的自证」。
        // 但 kind 不能叫 class-table：HostLauncher.reportInjection 在同一份报告里已经用那个名字打「整张表的规模」
        // （`injection-class-table 7436 (host=7436 libraries=0)`），同一个 kind 两个数，按 kind 聚合的读者会拿到
        // 互相矛盾的 7436 与 host=7436/mod=224 并存。所以这张表的自证叫 source-tables。
        lines.add("injection source-tables host=" + hostClasses.size() + " mod=" + modClasses.size()
                + " artifacts=" + artifactsRead + " duplicates=" + classTableNotes.size()
                + " strict=" + strict);
        lines.addAll(classTableNotes);
        // 成员翻译的自证行：请求多少次、翻出多少条。没有这一行时，「接线没生效」与「接了但一条也没命中」
        // 在日志里长得一样——两者要做的下一件事完全不同。
        lines.add(HostNamespaceTranslation.memberProjectionLine());
        // 分栏点：引擎一次跑完两种来源，这里按「这条台账属于谁」切开，**不重跑引擎**——
        // 重跑会把同一处宿主类改两次，而分栏只是报表归属，不是第二遍变换。
        List<InjectionEngine.LedgerEntry> builtinSources = new ArrayList<>();
        List<InjectionEngine.LedgerEntry> modLedger = new ArrayList<>();
        for (InjectionEngine.LedgerEntry entry : outcome.ledger()) {
            (builtinSource(entry) ? builtinSources : modLedger).add(entry);
        }
        // 三份行各走各的字段：`ledgerLines` 只装判决（applied/located/refused），缺席走 `absent `，
        // 内置站点走 `builtin-site `。混成一栏时前缀与「含 REFUSED 的行数 == refused()」两条冻结判据都破。
        for (InjectionEngine.LedgerEntry entry : modLedger) {
            if (LedgerCodes.ARG_TRANSFORM_UNIMPLEMENTED.equals(entry.code())) {
                // 「定位到了却没落」是债，不是通过：这条注入点真的存在，只是我们没有对应的字节码改写。
                // 引擎只报台账（它不认识制品），「算不算债、债归谁」由装配层判——这一行就是那个判断点。
                gaps.add(argumentTransformGap(entry, modByMixin));
            }
            if (LedgerCodes.INJECT_LANDING_PLAYER_CHOSEN.equals(entry.code())) {
                // 玩家面的一行：功能少了却不知道自己选过，等于没告知。它不进三态台账（那行在上面按判决印），
                // 只说明「这次按你上次的选择保留了哪一边」。
                lines.add(landingChoiceLine(entry));
            }
            if (entry.status() != InjectionEngine.Status.SKIPPED) {
                lines.add("injection " + entry.describe() + " source=MOD");
            }
        }
        List<String> absentLines = new ArrayList<>();
        for (InjectionEngine.LedgerEntry entry : modLedger) {
            if (entry.status() == InjectionEngine.Status.SKIPPED) {
                // `describe()` 本来就以状态名开头，前缀已经说了「缺席」，那个 `SKIPPED ` 再留一次就是同一句话说两遍。
                String described = entry.describe();
                absentLines.add("absent " + reasonKeyed(entry, described.startsWith(SKIPPED_NAME)
                        ? described.substring(SKIPPED_NAME.length())
                        : described));
            }
        }
        // 计数只数模组那一份：`Applied.summary()` 是走 `declared == carried + refused + absent` 那条对账的
        // 一侧，垫片站点挪走后必须一起挪出去，否则「一件零 mixin 配置的制品 applied=0」这条事实
        // 会在这里被自己的计数推翻。
        // P5：宿主类的注入产物也要过成员命名空间（被改的成员可能就声明在这些类里）。
        Map<String, byte[]> declared = new TreeMap<>();
        for (Map.Entry<String, byte[]> each : outcome.transformedClasses().entrySet()) {
            String binaryName = each.getKey().replace('/', '.');
            declared.put(each.getKey(), MemberNamespace.rewrite(binaryName, each.getValue(),
                    line -> lines.add("member-namespace " + line + " class=" + each.getKey())));
        }
        InjectionEngine.Outcome modOutcome = new InjectionEngine.Outcome(declared, modLedger);
        return new Applied(
                new TreeMap<>(declared),
                lines,
                absentLines,
                builtinSection(builtinSources),
                modLedger,
                modOutcome.of(InjectionEngine.Status.APPLIED).size(),
                modOutcome.of(InjectionEngine.Status.LOCATED).size(),
                modOutcome.of(InjectionEngine.Status.REFUSED).size(),
                modOutcome.of(InjectionEngine.Status.SKIPPED).size(),
                gaps,
                // ② 的落地状态读的是**全量**台账：`BootstrapHook` 本来就是内置源，切开之后它只在
                // `builtinSources` 那一半里——拿 `modLedger` 去问会永远回 NOT_LEDGERED，把「装上了」判成「没进管线」。
                hookStatusOf(outcome.ledger()),
                outcome.landing(),
                java.util.Optional.empty());
    }

    /** {@code describe()} 开头那个状态词：缺席行要把它摘掉，前缀已经是「缺席」。 */
    private static final String SKIPPED_NAME = InjectionEngine.Status.SKIPPED.name() + " ";

    /**
     * 把 {@code describe()} 里的台账原因码从 {@code code=} 换成 {@code reason=}，值不动。
     *
     * <p>为什么不能直接改 {@code describe()}：那一行是引擎的通用行形，拒绝条目也走它，而拒绝码**必须**留在
     * {@code code=}（报表与脚本按那个键取拒绝码）。缺席是说明行，同一个值换个键名，两个位置才不打架。
     */
    /**
     * 玩家面的一行：「本次按你上次的选择保留了哪一边」。
     *
     * <p>为什么必须单独印：玩家看到功能少了却不知道自己选过，那等于没告知。它**不进三态台账**——
     * 台账那行讲判决（`SKIPPED` + 码），这一行讲「你上次的选择生效了」。
     *
     * <p>事实只有一份：`kept=… fingerprint=…` 来自台账行的 `site`（引擎写进去的），这里只补「丢了哪一侧、
     * 落在哪个宿主成员上」，不另算一遍。
     */
    static String landingChoiceLine(InjectionEngine.LedgerEntry entry) {
        return "landing-choice " + entry.site() + " dropped=" + entry.mixinClass()
                + " on " + entry.targetClass() + "#" + entry.targetMember();
    }

    private static String reasonKeyed(InjectionEngine.LedgerEntry entry, String described) {
        if (entry.code().isEmpty()) {
            return described;
        }
        String refusedKey = " code=" + entry.code();
        int at = described.indexOf(refusedKey);
        if (at < 0) {
            return described;
        }
        return described.substring(0, at) + " reason=" + entry.code()
                + described.substring(at + refusedKey.length());
    }

    /**
     * 「注入点定位到了、字节码没落」的一条债：{@code scope=artifact}，一对一条台账行。
     *
     * <p>不产这条缺口的后果很具体：带 {@code @ModifyArgs} 一类声明的制品，台账上明明有一行
     * 「定位到了却没落」，却仍被算成 clean 通过——缺口是债，不是通过。
     */
    private static HostRunner.Gap argumentTransformGap(InjectionEngine.LedgerEntry entry,
            Map<String, String> modByMixin) {
        String owner = modByMixin.get(entry.mixinClass());
        StringBuilder declaration = new StringBuilder("scope=artifact ")
                .append(entry.mixinClass())
                .append(" -> ")
                .append(entry.targetClass());
        if (!entry.targetMember().isEmpty()) {
            declaration.append('#').append(entry.targetMember());
        }
        if (!entry.at().isEmpty()) {
            declaration.append(" at=").append(entry.at());
        }
        declaration.append(" —— 注入点已定位，但没有对应的字节码改写（")
                .append(LedgerCodes.ARG_TRANSFORM_UNIMPLEMENTED)
                .append("）：这是我们的债，不是通过");
        if (owner == null || owner.isBlank()) {
            // 评测 harness 走 applyForBatch 时不带对照：显式写「归不出来」，不就近归给任何模组。
            declaration.append("；owner=unresolved（本段装配没拿到 mixin→模组 对照）");
            return new HostRunner.Gap(LedgerCodes.ARG_TRANSFORM_UNIMPLEMENTED, entry.mixinClass(),
                    declaration.toString());
        }
        return new HostRunner.Gap(LedgerCodes.ARG_TRANSFORM_UNIMPLEMENTED, owner, declaration.toString());
    }

    /** 这条台账行是不是宿主自有注入源写的。 */
    private static boolean builtinSource(InjectionEngine.LedgerEntry entry) {
        return BUILTIN_HOOK_CLASSES.contains(entry.mixinClass());
    }

    /**
     * 内置注入源的单列节：一次运行一份，形如
     *
     * <pre>
     * builtin-sites applied=12 located=0 absent=28 sites=40 sources=14 no-plan=0 targets=12 target-classes=net.minecraft.class_412,… source=BUILTIN scope=builtin
     * builtin-site target=net.minecraft.class_412#method_25402 state=applied mixin=dev.unimute.host.builtin.TitleScreenHook
     * </pre>
     *
     * <p>为什么要有这一节，而不是把它们从模组行里删掉了事：内置站点是真的装了、真的改了宿主字节，
     * 少报它们就是静默少算。挪出去的只是**归属**，不是事实——{@code sites} / {@code sources} /
     * {@code targets} 与目标类清单写在同一行，读者不用去别处凑。
     *
     * <p><b>这一行不用制品判决的词汇（{@code APPLIED}/{@code REFUSED}），是因为它会印在每一次运行上。</b>
     * 干净件的 stdout 不许出现 {@code REFUSED}（冻结用例钉着的口径：看到这个词就是「这轮拒绝了什么」），
     * 而内置钩子在测试与多数宿主里本来就缺席——照抄状态名会让每一次干净运行都带着 {@code REFUSED}，
     * 按词裁剪的脚本会把我们的门面缺席读成制品被拒。所以这里只答三档：{@code applied} / {@code located} /
     * {@code absent}，缺席的原因靠 {@code code=} 说（那一栏才是给开发者的证据）。
     *
     * <p>一条计划都没生成的注入源也在这里点名（{@code state=absent} + {@link #NO_PLAN}）：
     * 这种形态比「被拒」更隐蔽，它连一行台账都没有，日志里干干净净。它**不进 {@code gaps}**——
     * 内置钩子是我们的门面，不是模组的声明，把它记成制品的缺口就是把我们自己的债算到模组头上；
     * {@code --strict} 照常打印这一节，但这一节不参与拒绝。
     *
     * <p><b>不进 {@code gaps} 不等于债消失，所以节头上留一个 {@code no-plan=N}。</b>{@code gaps} 的作用域是
     * 「这件制品身上我们没做到的声明」，它决定制品判不判 {@code PARTIALLY_EFFECTIVE}；内置钩子缺席与玩家
     * 装了什么模组无关，40 条一起进 {@code gaps} 会把每一件制品都判成部分生效，分母当场报废。但
     * 「{@code gaps} 清零」很容易被读成「我们没债了」，而真相是债换了地方——所以这个聚合数留在节头上，
     * 且只有这一个名字（同一个数两个名字，早晚有一处不同步）。
     */
    private static List<String> builtinSection(List<InjectionEngine.LedgerEntry> entries) {
        java.util.Set<String> targets = new java.util.TreeSet<>();
        for (InjectionEngine.LedgerEntry entry : entries) {
            if (!entry.targetClass().isEmpty()) {
                targets.add(entry.targetClass());
            }
        }
        List<String> unplanned = new ArrayList<>();
        for (String builtin : BUILTIN_HOOK_CLASSES) {
            if (entries.stream().noneMatch(entry -> builtin.equals(entry.mixinClass()))) {
                unplanned.add(builtin);
            }
        }
        int applied = 0;
        int located = 0;
        int absent = 0;
        for (InjectionEngine.LedgerEntry entry : entries) {
            switch (stateOf(entry)) {
                case "applied" -> applied++;
                case "located" -> located++;
                default -> absent++;
            }
        }
        List<String> lines = new ArrayList<>();
        lines.add("builtin-sites applied=" + applied
                + " located=" + located
                + " absent=" + absent
                + " sites=" + entries.size()
                + " sources=" + BUILTIN_HOOK_CLASSES.size()
                + " no-plan=" + unplanned.size()
                + " targets=" + targets.size()
                + " target-classes=" + (targets.isEmpty() ? "-" : String.join(",", targets))
                + " source=BUILTIN scope=builtin");
        for (InjectionEngine.LedgerEntry entry : entries) {
            lines.add("builtin-site target=" + targetOf(entry)
                    + " state=" + stateOf(entry)
                    + " mixin=" + entry.mixinClass()
                    + (entry.annotation().isEmpty() ? "" : " annotation=" + entry.annotation())
                    + (entry.code().isEmpty() ? "" : " reason=" + entry.code()));
        }
        for (String builtin : unplanned) {
            lines.add("builtin-site target=- state=absent mixin=" + builtin + " reason=" + NO_PLAN);
        }
        return List.copyOf(lines);
    }

    /** 内置站点落地到哪一步：装上了、定位到了没改、还是缺席（缺席的原因在 {@code code=}）。 */
    private static String stateOf(InjectionEngine.LedgerEntry entry) {
        return switch (entry.status()) {
            case APPLIED -> "applied";
            case LOCATED -> "located";
            default -> "absent";
        };
    }

    /** 台账行指向的「类#成员」；配置级条目没有目标类，写 {@code -} 而不是留空——空字会读成「我们没取到」。 */
    private static String targetOf(InjectionEngine.LedgerEntry entry) {
        if (entry.targetClass().isEmpty()) {
            return "-";
        }
        return entry.targetMember().isEmpty()
                ? entry.targetClass()
                : entry.targetClass() + "#" + entry.targetMember();
    }

    /**
     * ② 的落地状态，直接取自台账：{@code APPLIED} 才算装上；没装上时把那一行的码原样留下，
     * 台账里一行都没有则记 {@link HookStatus#NOT_LEDGERED}——那是「注入源没进管线」，与「目标不存在」不是同一件事。
     */
    private static HookStatus hookStatusOf(List<InjectionEngine.LedgerEntry> ledger) {
        String reason = HookStatus.NOT_LEDGERED;
        boolean seen = false;
        for (InjectionEngine.LedgerEntry entry : ledger) {
            if (!BOOTSTRAP_HOOK_CLASS.equals(entry.mixinClass())) {
                continue;
            }
            if (entry.status() == InjectionEngine.Status.APPLIED) {
                return new HookStatus(true, entry.code());
            }
            if (!seen) {
                seen = true;
                reason = entry.code().isEmpty() ? "BOOTSTRAP_HOOK_" + entry.status().name() : entry.code();
            }
        }
        return new HookStatus(false, reason);
    }

    /** 读宿主自有注入源的字节：它必须在我们自己的类路径上，缺了是构建问题而不是模组问题。 */
    private static byte[] builtinHookBytes(String className) throws IOException {
        String resource = className.replace('.', '/') + ".class";
        try (java.io.InputStream in = InjectionWiring.class.getClassLoader().getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException(
                        "宿主自有注入源不在类路径上: " + resource + "（构建缺文件，不是模组的问题）");
            }
            return in.readAllBytes();
        }
    }
}
