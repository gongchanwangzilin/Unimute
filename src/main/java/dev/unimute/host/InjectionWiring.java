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
     * 变换后的宿主字节 + 台账 + 三态计数 + 缺口 + ② 的落地状态。
     *
     * <p>{@code applied} 拆成 {@code appliedBuiltin} / {@code appliedMod} 两栏：前者是宿主自有注入源
     * （每次启动都跑、与任何模组声明无关），后者才是模组 mixin 真正落地的那部分。合成一栏时，
     * 「16 件制品 × 34 条内置源」会显示成 544 条的进步，而模组侧可能只有 9 条。
     *
     * <p>台账存两份、各有用处：{@code ledgerLines} 是打给人看的成品行（含 {@code source=BUILTIN} 标记），
     * {@code ledger} 是同一个台账的结构化本体，供 {@link LoadReportWriter} 按模组分行装配报表——
     * 从成品行反解字段会在措辞一改时静默失配，所以不解析字符串。
     */
    public record Applied(
            Map<String, byte[]> transformedClasses,
            List<String> ledgerLines,
            List<InjectionEngine.LedgerEntry> ledger,
            int applied,
            int appliedBuiltin,
            int appliedMod,
            int located,
            int refused,
            List<HostRunner.Gap> gaps,
            HookStatus bootstrapHook) {

        public Applied {
            Map<String, byte[]> copy = new LinkedHashMap<>();
            for (Map.Entry<String, byte[]> entry : transformedClasses.entrySet()) {
                copy.put(entry.getKey(), entry.getValue().clone());
            }
            transformedClasses = Map.copyOf(copy);
            ledgerLines = List.copyOf(ledgerLines);
            ledger = List.copyOf(ledger);
            gaps = List.copyOf(gaps);
            if (bootstrapHook == null) {
                throw new IllegalArgumentException(
                        "Applied.bootstrapHook 不得为 null：钩子装没装上必须是显式事实，不能用缺席表达");
            }
            if (appliedBuiltin < 0 || appliedMod < 0 || appliedBuiltin + appliedMod != applied) {
                throw new IllegalStateException("applied 必须正好等于两栏之和：applied=" + applied
                        + " appliedBuiltin=" + appliedBuiltin + " appliedMod=" + appliedMod
                        + "（这条不变式是「两栏不许互相顶替」的唯一执行点：宿主自有的注入源每次启动都跑，"
                        + "把它算进模组那一栏，报表上就会出现一条模组根本不该有的进步曲线）");
            }
        }

        /**
         * 两栏来源行：{@code source=BUILTIN} 是宿主自有注入源（每次启动都跑，与模组无关），
         * {@code source=MOD} 是模组 mixin 真正落地的那部分。
         *
         * <p>为什么要拆：宿主自有的 34 条注入源乘上 16 件制品就是 544 条 {@code applied}，
         * 而落在模组 mixin 上的可能只有 9 条。合成一栏时那个 544 量的只是「几件制品走到了注入层」，
         * 不是注入质量——每一轮它都会涨，于是每轮都显示一条假的进步曲线。
         */
        public String appliedSourceLine() {
            return appliedSourceLine(appliedBuiltin, appliedMod);
        }

        /** 两栏来源行的唯一格式：行首必须是 {@code injection }，与台账行同一个解析器。 */
        static String appliedSourceLine(int builtin, int mod) {
            return "injection applied-source source=BUILTIN n=" + builtin + " source=MOD n=" + mod
                    + " total=" + (builtin + mod);
        }

        @Override
        public Map<String, byte[]> transformedClasses() {
            Map<String, byte[]> copy = new LinkedHashMap<>();
            for (Map.Entry<String, byte[]> entry : transformedClasses.entrySet()) {
                copy.put(entry.getKey(), entry.getValue().clone());
            }
            return Map.copyOf(copy);
        }

        /** 三态分开的一行计数，直接进加载报告。 */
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
            "dev.unimute.host.builtin.WindowTitleHook",
            "dev.unimute.host.builtin.LoadingOverlayHook",
            "dev.unimute.host.builtin.LoadingPhaseHook",
            "dev.unimute.host.builtin.InGameHudHook",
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
            new HandlerCall("dev.unimute.host.builtin.HudDispatch", "render", Object.class, float.class),
            new HandlerCall("dev.unimute.host.builtin.CropGrowDispatch", "before",
                    Object.class, Object.class, Object.class, boolean.class),
            new HandlerCall("dev.unimute.host.builtin.CropGrowDispatch", "after",
                    Object.class, Object.class),
            new HandlerCall("dev.unimute.host.builtin.PlayerInteractDispatch", "rightClickBlock",
                    Object.class, Object.class, Object.class),
            new HandlerCall("dev.unimute.host.builtin.PlayerInteractDispatch", "leftClickBlock",
                    Object.class, Object.class, Object.class, Object.class),
            new HandlerCall("dev.unimute.host.builtin.packs.PackMount", "mergeInto", java.util.Map.class),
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
        return apply(mods, jarsByFileName, hostClasses, TypeAssignability.NONE);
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
        Objects.requireNonNull(mods, "mods");
        Objects.requireNonNull(types, "types");
        Objects.requireNonNull(jarsByFileName, "jarsByFileName");
        Objects.requireNonNull(hostClasses, "hostClasses");
        // 先自证「处理器要调的成员都是 public」，再动手注入：不合格时带码拒绝启动，
        // 而不是让游戏死在 Initializing game（那一步没人能从中看出是我们的可见性问题）。
        verifyHandlerCalls();
        List<InjectionEngine.MixinSource> mixins = new ArrayList<>();
        // 宿主自有的注入源排在最前：门面（标题界面的 Mods 按钮）与入口点触发点，都不依赖任何模组声明。
        for (String builtin : BUILTIN_HOOK_CLASSES) {
            mixins.add(new InjectionEngine.MixinSource(builtin, builtinHookBytes(builtin)));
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
                    mixins.add(new InjectionEngine.MixinSource(mixin.className(), bytes));
                    modByMixin.put(mixin.className(), mod.mod().id());
                }
            }
        }
        // 同一段装配：并表、翻译、引擎调用、台账行全在 applyForBatch 里，这里只把制品读取阶段的缺口并回去。
        Applied batch = applyForBatch(mixins, hostClasses, artifacts, refMaps, modByMixin, types);
        List<HostRunner.Gap> allGaps = new ArrayList<>(batch.gaps());
        allGaps.addAll(gaps);
        return new Applied(batch.transformedClasses(), batch.ledgerLines(), batch.ledger(), batch.applied(),
                batch.appliedBuiltin(), batch.appliedMod(), batch.located(), batch.refused(), allGaps,
                batch.bootstrapHook());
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
     * @param mixins      本批要跑的注入源（由调用方按自己手里有的制品读出来）
     * @param hostClasses 宿主类字节（内部名 → 字节）
     * @param artifacts   本批制品的自有类；**并表规则在这里，不在调用方**
     * @throws IOException 宿主自有注入源的字节读不出来（那是构建缺文件，不是模组的问题）
     */
    public static Applied applyForBatch(List<InjectionEngine.MixinSource> mixins, Map<String, byte[]> hostClasses,
            List<ArtifactClasses> artifacts) throws IOException {
        return applyForBatch(mixins, hostClasses, artifacts, Map.of());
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
        return applyForBatch(mixins, hostClasses, artifacts, refMaps, Map.of(), TypeAssignability.NONE);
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
        Objects.requireNonNull(mixins, "mixins");
        Objects.requireNonNull(hostClasses, "hostClasses");
        Objects.requireNonNull(artifacts, "artifacts");
        Objects.requireNonNull(refMaps, "refMaps");
        Objects.requireNonNull(modByMixin, "modByMixin");
        Objects.requireNonNull(types, "types");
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
            all.add(new InjectionEngine.MixinSource(builtin, builtinHookBytes(builtin)));
        }
        all.addAll(mixins);
        return run(all, hostClasses, modClasses, classTableNotes, artifacts.size(), new ArrayList<>(), refMaps,
                modByMixin, types);
    }

    /**
     * 装配内核：两张类表 + 一次引擎调用 + 台账行。{@link #apply} 与 {@link #applyForBatch} 都只经由它，
     * 「同一段代码」这句话由这里兑现，而不是两份长得像的实现。
     */
    private static Applied run(List<InjectionEngine.MixinSource> mixins, Map<String, byte[]> hostClasses,
            Map<String, byte[]> modClasses, List<String> classTableNotes, int artifactsRead,
            List<HostRunner.Gap> gaps, Map<String, dev.unimute.convert.RefMap> refMaps,
            Map<String, String> modByMixin, TypeAssignability types) {
        // 注入目标名一律过同一套翻译：我们自己的内置钩子写的是 intermediary 名，而 Forge 族的宿主索引是
        // mojmap 名（UNIM-70：5 个钩子在 mojmap 路径上 TARGET_CLASS_ABSENT 25 条）。翻译只在「宿主类表里
        // 有没有这个名字」上判，不改变任何包对模组的可见性。
        // 宿主表 + 制品表一起进 Targets：引擎按 owner=HOST|MOD 记账，缺哪一半都是我们的视野缺口。
        InjectionEngine.Outcome outcome = InjectionEngine.apply(mixins,
                new InjectionEngine.Targets(hostClasses, modClasses, null)
                        .withTranslation(HostNamespaceTranslation.forHost(hostClasses, refMaps))
                        .withTypeAssignability(types));
        List<String> lines = new ArrayList<>();
        // 自证行：两张表各多少类、读了几件制品。0 也照打——「表没装配上」与「装配了但没类」必须区分得开。
        // 行首必须是 `injection `：台账是**一种语法**的若干行（`injection <kind> <描述>`），报表按这个前缀切分，
        // 少一个空格那行就被读成「不认识的类别」而不是「一张表的自证」。
        // 但 kind 不能叫 class-table：HostLauncher.reportInjection 在同一份报告里已经用那个名字打「整张表的规模」
        // （`injection-class-table 7436 (host=7436 libraries=0)`），同一个 kind 两个数，按 kind 聚合的读者会拿到
        // 互相矛盾的 7436 与 host=7436/mod=224 并存。所以这张表的自证叫 source-tables。
        lines.add("injection source-tables host=" + hostClasses.size() + " mod=" + modClasses.size()
                + " artifacts=" + artifactsRead + " duplicates=" + classTableNotes.size());
        lines.addAll(classTableNotes);
        // 成员翻译的自证行：请求多少次、翻出多少条。没有这一行时，「接线没生效」与「接了但一条也没命中」
        // 在日志里长得一样——两者要做的下一件事完全不同。
        lines.add(HostNamespaceTranslation.memberProjectionLine());
        for (InjectionEngine.LedgerEntry entry : outcome.ledger()) {
            String described = entry.describe();
            // 归属由引擎按目标类算（owner=HOST|MOD），来源只有我们知道：宿主的自建注入标 BUILTIN。
            // 两栏各有名字：只给 BUILTIN 打标时，「没有这个标记」既可能是模组 mixin、也可能是标记没生效，
            // 报表按行聚合就分不出这两种。加了 source=MOD 之后，每一行都能自证归属。
            lines.add("injection " + described + (builtinSource(entry) ? " source=BUILTIN" : " source=MOD"));
            if (LedgerCodes.ARG_TRANSFORM_UNIMPLEMENTED.equals(entry.code())) {
                // 「定位到了却没落」是债，不是通过：这条注入点真的存在，只是我们没有对应的字节码改写。
                // 引擎只报台账（它不认识制品），「算不算债、债归谁」由装配层判——这一行就是那个判断点。
                gaps.add(argumentTransformGap(entry, modByMixin));
            }
        }
        int appliedBuiltin = countApplied(outcome.ledger(), true);
        int appliedMod = countApplied(outcome.ledger(), false);
        lines.add(Applied.appliedSourceLine(appliedBuiltin, appliedMod));
        // 台账里一行都没有的注入源，比「被拒」更隐蔽：它连计划都没生成，日志里干干净净。
        // 正因为干净，必须显式点名——「某个钩子没生效」与「某个钩子不存在」在日志里必须长得不一样。
        for (String builtin : BUILTIN_HOOK_CLASSES) {
            if (outcome.ledger().stream().noneMatch(entry -> builtin.equals(entry.mixinClass()))) {
                lines.add("injection UNPLANNED mixin=" + builtin
                        + " code=" + NO_PLAN + "（这个注入源一条计划都没生成）");
                gaps.add(new HostRunner.Gap(NO_PLAN, "host", builtin));
            }
        }
        return new Applied(
                new TreeMap<>(outcome.transformedClasses()),
                lines,
                outcome.ledger(),
                outcome.of(InjectionEngine.Status.APPLIED).size(),
                appliedBuiltin,
                appliedMod,
                outcome.of(InjectionEngine.Status.LOCATED).size(),
                outcome.of(InjectionEngine.Status.REFUSED).size(),
                gaps,
                hookStatusOf(outcome.ledger()));
    }

    /**
     * {@code applied} 按来源分栏计数：{@code builtin=true} 数宿主自有注入源，{@code false} 数模组 mixin。
     *
     * <p>判据只有 {@link #BUILTIN_HOOK_CLASSES} 一份，与台账行上那个 {@code source=BUILTIN} 标记同源——
     * 两处判据各写一份，迟早在某一行上分叉（行上标 BUILTIN、计数进 MOD），而报表只看得到计数。
     */
    private static int countApplied(List<InjectionEngine.LedgerEntry> ledger, boolean builtin) {
        int count = 0;
        for (InjectionEngine.LedgerEntry entry : ledger) {
            if (entry.status() != InjectionEngine.Status.APPLIED) {
                continue;
            }
            if (builtinSource(entry) == builtin) {
                count++;
            }
        }
        return count;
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
