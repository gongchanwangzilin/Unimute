package dev.unimute.host;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 注册点的类文件扫描：模组 jar 里「打算注册什么」的静态预计。
 *
 * <p>为什么这里另起一张规则表、不再养一套「吃 Java 源码的解析器」：模组给我们的是**类文件**，
 * 运行期没有任何源码可读，那类解析器没有未来的输入源，留着只会在报表上造出「注册识别已覆盖」的错觉。
 * 静态预期的唯一规则表就是本类的 {@link #RULES}。
 *
 * <p>为什么扫描结果不是 {@code RegistryCall}：类文件里注册的标识符多数是**运行期算出来的**
 * （{@code DeferredRegister(namespace).register(path, supplier)} 的 path 常是常量，但 namespace 来自构造，
 * 而 {@code class_2378.register(registry, id, value)} 的 id 往往是局部变量）。静态扫描写成「identifier 已知」
 * 就是编造。所以这里只报**站点**（哪一类入口、在哪个类哪一行字节偏移），落地由垫片在运行期自己记录：
 * 扫描是仪表，注册表里查得到才叫落地。
 *
 * <p>规则表只有一张（{@link #RULES}）：形态原文 → 语义。形态取自真实制品字节实测，不是猜的
 * （见 {@code reports/UNIM-33.md} 的「注册形态」一节）。
 *
 * <p>三项行是这条扫描的判据形态：{@code matched=0 且 unmatched=0} 才是「这个模组没注册」；
 * {@code unmatched>0} 是**我们的判据不够**，必须报出来——「查不到不等于不存在」在运行期的落地。
 */
final class RegistrySiteScanner {

    /**
     * 注册入口的种类：决定运行期由谁负责把它落进真注册表，以及「我们有没有执行路径」。
     *
     * <p>{@code executable} 一栏是这张规则表的第二种语义，必须与规则同处一地：一个形态一旦被认出来，
     * 要么执行、要么带码记缺口。把「认出来了但没人执行」留成隐式状态，它就会在报告里以 matched 的身份
     * 消失——那正是「已定义但无人消费」最贵的一种。
     */
    enum Kind {
        /** Forge {@code DeferredRegister.register(String, Supplier)}：模组侧挂延迟项，等 {@code register(IEventBus)} 才落。 */
        FORGE_DEFERRED(true, ""),
        /** Forge {@code DeferredRegister.create(IForgeRegistry, String)}：创建延迟注册器。 */
        FORGE_DEFERRED_CREATE(true, ""),
        /** Forge {@code DeferredRegister.register(IEventBus)}：把延迟项真正挂到总线上（落地时刻）。 */
        FORGE_DEFERRED_TO_BUS(false, "延迟项要等事件总线派发 RegisterEvent 才落地，我们的事件总线还没接进启动路径"),
        /** 原版 {@code Registry.register(Registry, Identifier, T)}：Fabric 制品走的就是这条，不需要垫片。 */
        VANILLA_REGISTER(true, ""),
        /** Forge {@code RegisterEvent.register(ResourceKey, Consumer)}：在事件的消费者里登记注册项。 */
        FORGE_REGISTER_EVENT_CONSUMER(false, "RegisterEvent 的派发路径还没接进启动路径，这条登记不会被触发"),
        /** Forge {@code RegisterEvent.register(ResourceKey, ResourceLocation, Supplier)}：带显式标识符的重载。 */
        FORGE_REGISTER_EVENT_SUPPLIER(false, "RegisterEvent 的三参重载同样依赖事件派发，我们没有派发点"),
        /** Forge {@code RegisterEvent$RegisterHelper.register(ResourceLocation, Object)}：事件回调里才拿得到的句柄。 */
        FORGE_REGISTER_HELPER(false, "RegisterHelper 是事件回调里才拿得到的句柄，我们没有派发点"),
        /**
         * Forge {@code IForgeRegistry.register(String, Object)}：对注册表句柄立即注册。
         *
         * <p>可执行：句柄是 {@code dev.unimute.host.shims.ForgeRegistryHandle}（{@code ForgeRegistries} 的静态字段
         * 就是它的实例），它的 {@code register} 走 {@code RegistryBridge.deferred}——与 {@link #FORGE_DEFERRED}
         * 同一条落地路径，落地结果逐条进报告。此前这里记成「不可执行」是因为句柄还不存在，那条理由已经过期。
         */
        FORGE_REGISTRY_REGISTER(true, "");

        private final boolean executable;
        private final String gapReason;

        Kind(boolean executable, String gapReason) {
            this.executable = executable;
            this.gapReason = gapReason;
        }

        /** 这条入口我们今天有没有执行路径；没有就按能力缺口记录，不许算进 matched 后静默跳过。 */
        boolean executable() {
            return executable;
        }

        /** 不可执行的理由（人话），进缺口记录；可执行的种类给出空串。 */
        Optional<String> gapReason() {
            return executable ? Optional.empty() : Optional.of(gapReason);
        }
    }

    /**
     * 一个注册站点。
     *
     * @param sourceRef {@code 类内部名}，不含行号——类文件里的行号对模组作者才有意义，我们按类聚合
     */
    record Site(Kind kind, String shape, String sourceRef) {}

    /**
     * 一次扫描的结论。
     *
     * @param scannedClasses 扫过的类数
     * @param matched        命中规则表的注册站点
     * @param unmatched      看起来像注册、但规则表没覆盖的调用形态（我们的判据不够）
     */
    record Scan(int scannedClasses, List<Site> matched, List<String> unmatched, boolean scanned) {

        Scan {
            matched = List.copyOf(matched);
            unmatched = List.copyOf(unmatched);
            if (!scanned && (scannedClasses != 0 || !matched.isEmpty() || !unmatched.isEmpty())) {
                throw new IllegalArgumentException(
                        "没扫过的结果不许带计数或命中: scannedClasses=" + scannedClasses
                                + " matched=" + matched.size() + " unmatched=" + unmatched.size());
            }
        }

        /**
         * 摘要行：三项并列，缺任何一项都会把「没注册」与「我们没认出来」混成一个数。
         *
         * <p>没扫过时 {@code scanned=UNKNOWN}：那三个 0 的来处是「没有类字节可扫」，不是「扫过、里面没有」。
         */
        String summary() {
            String count = scanned ? Integer.toString(scannedClasses) : UNKNOWN;
            return "registry scanned=" + count + " matched=" + matched.size()
                    + " unmatched=" + unmatched.size();
        }

        /** 没有字节可扫时的空扫描：源码级声明路径（没有制品字节）用它，不做假装扫过。 */
        /**
         * 没扫过的一份。
         *
         * <p>为什么不是 {@code empty()}：这个 0 与「扫过、没有注册站点」在数据上一模一样，而后者是模组的
         * 事实、前者是我们的视野限制。真实形态：{@code fabric-api-0.92.12+1.20.1.jar} 顶层**一个 .class
         * 都没有**（全部内容在嵌套 jar 里），把它读成「这个模组没有注册」就是假零。
         */
        static Scan notScanned() {
            return new Scan(0, List.of(), List.of(), false);
        }

        /** 这一份扫过没有。 */
        boolean scannedSites() {
            return scanned;
        }

        /** 命中的种类计数，供逐条报「本次注册了什么」用（按种类固定顺序）。 */
        Map<Kind, Integer> byKind() {
            Map<Kind, Integer> counts = new LinkedHashMap<>();
            for (Kind kind : Kind.values()) {
                counts.put(kind, 0);
            }
            for (Site site : matched) {
                counts.merge(site.kind(), 1, Integer::sum);
            }
            return counts;
        }
    }

    /**
     * 规则表：**形态原文 → 语义**，唯一一份。
     *
     * <p>每条都来自真实制品字节实测（26 件语料里出现过的形态），不是从文档抄的形状。
     */
    private static final Map<String, Kind> RULES = rules();

    /** 没扫过时 {@code scanned=} 的取值：同一个词只许有一处定义，摘要与台账印的是同一个字符串。 */
    private static final String UNKNOWN = RegistryBridge.UNKNOWN;

    private static Map<String, Kind> rules() {
        Map<String, Kind> table = new TreeMap<>();
        table.put("net/minecraftforge/registries/DeferredRegister.register"
                + "(Ljava/lang/String;Ljava/util/function/Supplier;)Lnet/minecraftforge/registries/RegistryObject;",
                Kind.FORGE_DEFERRED);
        table.put("net/minecraftforge/registries/DeferredRegister.create"
                + "(Lnet/minecraftforge/registries/IForgeRegistry;Ljava/lang/String;)"
                + "Lnet/minecraftforge/registries/DeferredRegister;",
                Kind.FORGE_DEFERRED_CREATE);
        table.put("net/minecraftforge/registries/DeferredRegister.register"
                + "(Lnet/minecraftforge/eventbus/api/IEventBus;)V",
                Kind.FORGE_DEFERRED_TO_BUS);
        table.put("net/minecraftforge/registries/RegisterEvent.register"
                + "(Lnet/minecraft/resources/ResourceKey;Ljava/util/function/Consumer;)V",
                Kind.FORGE_REGISTER_EVENT_CONSUMER);
        table.put("net/minecraftforge/registries/RegisterEvent.register"
                + "(Lnet/minecraft/resources/ResourceKey;Lnet/minecraft/resources/ResourceLocation;"
                + "Ljava/util/function/Supplier;)V",
                Kind.FORGE_REGISTER_EVENT_SUPPLIER);
        table.put("net/minecraftforge/registries/RegisterEvent$RegisterHelper.register"
                + "(Lnet/minecraft/resources/ResourceLocation;Ljava/lang/Object;)V",
                Kind.FORGE_REGISTER_HELPER);
        table.put("net/minecraftforge/registries/IForgeRegistry.register"
                + "(Ljava/lang/String;Ljava/lang/Object;)V",
                Kind.FORGE_REGISTRY_REGISTER);
        table.put("net/minecraft/class_2378.method_10230"
                + "(Lnet/minecraft/class_2378;Lnet/minecraft/class_2960;Ljava/lang/Object;)Ljava/lang/Object;",
                Kind.VANILLA_REGISTER);
        table.put("net/minecraft/registry/Registry.register"
                + "(Lnet/minecraft/registry/Registry;Lnet/minecraft/resources/ResourceLocation;Ljava/lang/Object;)"
                + "Ljava/lang/Object;",
                Kind.VANILLA_REGISTER);
        return Map.copyOf(table);
    }

    /** 看起来像注册的调用：用来算 {@code unmatched}，与规则表分开（规则表命中即 matched）。 */
    private static boolean looksLikeRegistration(String owner, String name, String descriptor) {
        boolean registryOwner = owner.contains("registries/") || owner.contains("class_2378")
                || owner.contains("registry/Registry") || owner.endsWith("/DeferredRegister");
        boolean identifierArgument = descriptor.contains("Lnet/minecraft/class_2960;")
                || descriptor.contains("Lnet/minecraft/resources/ResourceLocation;");
        return registryOwner && name.toLowerCase(java.util.Locale.ROOT).contains("register")
                || (identifierArgument && name.toLowerCase(java.util.Locale.ROOT).contains("register")
                        && (owner.contains("registry") || owner.contains("class_23")));
    }

    private RegistrySiteScanner() {}

    /**
     * 扫一组类的字节。
     *
     * @param classBytes 内部名 → 类字节；顺序无关（结果按类名排序），因此与线程调度无关
     */
    static Scan scan(Map<String, byte[]> classBytes) {
        // 空输入不许得出「没有注册」：顶层没有类字节是**合法**制品形态（fabric-api 就是全部在嵌套 jar 里），
        // 所以既不抛（那会把正常制品变成加载器崩溃），也不印 0（那是假零）——给一份「没扫过」。
        if (classBytes.isEmpty()) {
            return Scan.notScanned();
        }
        int scanned = 0;
        List<Site> matched = new ArrayList<>();
        List<String> unmatched = new ArrayList<>();
        for (String internal : new TreeMap<>(classBytes).keySet()) {
            byte[] bytes = classBytes.get(internal);
            if (bytes == null || bytes.length == 0) {
                throw new IllegalStateException("类字节为空，无法扫描注册点: " + internal);
            }
            scanned++;
            new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
                @Override
                public MethodVisitor visitMethod(
                        int access, String name, String descriptor, String signature, String[] exceptions) {
                    return new MethodVisitor(Opcodes.ASM9) {
                        @Override
                        public void visitMethodInsn(
                                int opcode, String owner, String callName, String callDescriptor, boolean isInterface) {
                            String shape = owner + "." + callName + callDescriptor;
                            Kind rule = RULES.get(shape);
                            if (rule != null) {
                                matched.add(new Site(rule, shape, internal));
                                return;
                            }
                            if (looksLikeRegistration(owner, callName, callDescriptor)) {
                                unmatched.add(shape + " @" + internal);
                            }
                        }
                    };
                }
            }, ClassReader.SKIP_FRAMES | ClassReader.SKIP_DEBUG);
        }
        return new Scan(scanned, matched, unmatched, true);
    }
}
