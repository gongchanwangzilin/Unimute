package dev.unimute.host;

import dev.unimute.preflight.host.HostNameMappings;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;

/**
 * 模组字节的命名投影：<b>官方名（mojmap / SRG 成员名）→ intermediary</b>，逐类懒执行。
 *
 * <h2>为什么必须有这一步</h2>
 *
 * <p>宿主类是按 intermediary 名装载的（{@code net/minecraft/class_310}），而 Forge / NeoForge 制品是拿着
 * mojmap 编译出来的。真实证据（{@code cloth-config-11.1.136-forge.jar}，{@code javap -p} 原样）：
 *
 * <pre>
 * private static net.minecraft.client.gui.screens.Screen
 *     lambda$registerModsPage$0(net.minecraft.client.Minecraft, net.minecraft.client.gui.screens.Screen);
 * </pre>
 *
 * <p>这样的字节直接 {@code defineClass} 的后果不是「慢一点」，而是入口点里每一处引用都解析不到
 * （{@code NoClassDefFoundError: net/minecraft/client/Minecraft}），而报错文本指向模组——责任在我们。
 * Fabric 制品按 intermediary 编译，本来就是对的，所以这一类字节<b>不需要</b>投影，也不会被这里改动。
 *
 * <h2>边界（写死）</h2>
 *
 * <ol>
 *   <li><b>只改名字</b>：类名、成员名、描述符、签名里的名字。指令、栈形、注解、常量都不动——
 *       引用改名不改长短，{@code StackMapTable} 与行号表原样保留（{@code ClassWriter(0)} 不重算）；</li>
 *   <li><b>模组自己的类原样</b>：投影表里只有原版类，模组的类查不到对照就保持原名；</li>
 *   <li><b>幂等</b>：投影后的名字是 intermediary，而表的源列是官方名，再投一次全部落空、结果不变——
 *       {@code findClass} 因兜底重入也安全；</li>
 *   <li><b>不在运行期造别名的类型</b>：绝不给 {@code net/minecraft/client/Minecraft} 另造一份类，
 *       那等于同一个原版类型在进程里有两份身份（{@code instanceof} 与注册表比较会分叉）；</li>
 *   <li><b>映射表缺失就是拒绝</b>：字节引用了官方名而这次启动没给表时，带码拒（
 *       {@link #MOD_MAPPINGS_ABSENT}），不带着官方名硬加载——那会变成成片的 {@code NoClassDefFoundError}，
 *       症状指向模组，而责任在我们。</li>
 * </ol>
 *
 * <h2>映射表的来源（不在这里现推）</h2>
 *
 * <p>表由 L3 产出（{@code mojmap → intermediary} 的 tiny v2，类 + 成员）、L6 通过启动命令行传入本类读取的位置。
 * 这里的读法只有一条：<b>源命名空间必须是第一个</b>（{@code tiny 2 0 <源> intermediary}），目标命名空间必须是
 * {@code intermediary}。列序不对就带码拒——猜方向会把名字映射成另一套，而那种错不会在启动时表现出来。
 *
 * <p>多份表可用系统路径分隔符在一次给出，并且**按角色分工**：投影表（目标 {@code intermediary}，
 * 例如 {@code mojmap → intermediary} 与 {@code srg → intermediary}）参与模组类名/成员名投影，
 * 顺序即查找顺序；拼写表（目标 {@code srg}，例如 {@code mojmap → srg}）**不参与投影**，
 * 只在 {@code desc-srg} 那一格把描述符翻成 srg 拼写。角色由表头判定，认不出来就带码拒。
 */
final class ModByteProjection {

    /**
     * 模组字节需要命名投影、而本次启动没有可用的映射表。加载器缺口：我们没给，不是模组写错。
     *
     * <p>这一族只留这一个码：GAP 行的码段、启动摘要里 {@code DEBT} 的回写都写它，理由正文不再另写一个
     * 同义的码名。{@link #MOD_CLASS_NOT_PROJECTED} 讲的是另一个事实——表给了、只是表里没有那一类，
     * 两者不许合并。
     */
    static final String MOD_MAPPINGS_ABSENT = dev.unimute.failure.CapabilityGapCodes.Code.MOD_MAPPINGS_ABSENT.code();

    /**
     * 制品字节里带着 SRG 名、而成员名表里没有这一行：**我们的成员表缺口**，不是模组写错。
     *
     * <p>它必须出现在台账里而不是只打一行日志——静默保留 SRG 名的后果是运行期
     * {@code NoSuchFieldError}/{@code NoSuchMethodError}，而报错指向模组。
     */
    static final String SRG_PROJECTION_UNAVAILABLE =
            dev.unimute.failure.CapabilityGapCodes.Code.SRG_PROJECTION_UNAVAILABLE.code();

    private static final List<String> MISSING_TABLE_GAPS =
            java.util.Collections.synchronizedList(new java.util.ArrayList<>());

    /** 已记过的「SRG 成员没投过去」缺口：同一个成员跨多个类只占一行，按 owner#name 去重。 */
    private static final java.util.Set<String> SRG_MISSING_GAPS = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** 记一条「SRG 成员没投过去」的缺口；同一成员只记一次（日志会刷屏，台账不该跟着刷）。 */
    static void recordSrgGap(String memberKey, String line) {
        if (SRG_MISSING_GAPS.add(memberKey)) {
            recordHostGap(line);
        }
    }

    /**
     * 缺表时被放过的那几件，逐条攒起来给启动摘要。
     *
     * <p>为什么是「攒下来 + 继续」而不是「抛」：按用户口径，能力缺口默认**带着它继续加载**并逐条打印，
     * {@code --strict} 才中止。此前这里是 `throw`——一件正常模组因为我们没给表就整件被判死，
     * 性质是**误杀**，而报表上看起来像「拒绝了它」的一件小事。真实的代价是那件模组在玩家机器上根本不出现。
     *
     * <p>代价必须写在明面上：这些类按官方名硬加载，运行期走到那处引用会 {@code NoClassDefFoundError}。
     * 所以这一行不是安慰，是告知——`--strict` 下它变成拒绝。
     */
    static void recordHostGap(String line) {
        MISSING_TABLE_GAPS.add(line);
    }

    /** 取走并清空（摘要只用一次；第二次读到空表要能区分「没有」与「已经打印过」）。 */
    static List<String> drainHostGaps() {
        synchronized (MISSING_TABLE_GAPS) {
            List<String> copy = List.copyOf(MISSING_TABLE_GAPS);
            MISSING_TABLE_GAPS.clear();
            return copy;
        }
    }

    /**
     * 投影之后字节里**还剩官方名**：表里没有那一类，名字只能原样留着。
     *
     * <p>这是我们的债（表是我们产出的），不是模组写错；默认继续加载，但必须留痕——
     * 没有这一行，它会在运行期表现成 {@code NoClassDefFoundError: net/minecraft/…}，
     * 报错指向模组，而手机上（玩家眼里）就是「这个模组坏了」。
     */
    static final String MOD_CLASS_NOT_PROJECTED =
            dev.unimute.failure.CapabilityGapCodes.Code.MOD_CLASS_NOT_PROJECTED.code();

    /** 映射表位置：系统属性优先，其次环境变量（L6 两条都通）。两个都没给就当作「本次启动不带表」。 */
    static final String SETTING_PROPERTY = "unimute.modMappings";

    static final String SETTING_ENVIRONMENT = "UNIMUTE_MOD_MAPPINGS";

    /**
     * 索引自带的类别名表（L3 产物 {@code META-INF/unimute-type-alias.tsv} 与名字表）：**默认来源**。
     *
     * <p>为什么默认来源必须是它：{@code -Dunimute.modMappings} 是给调试与对照用的，玩家与启动器都不会传；
     * 把「没有那个属性」当成「没有映射表」，等于宣布「官方名制品永远进不了运行期」——那正是 1.21 与
     * 未混淆版本的制成品会成片撞上的那堵墙。
     *
     * <p>覆盖语义：{@code -D} 给的表**先查**，查不到才落到这张别名表；两边都没有的名字仍然是
     * {@link #MOD_MAPPINGS_ABSENT}，但理由里要写清「索引里也没有这个名字」，而不是「玩家没配」。
     */
    private static volatile Map<String, String> indexAliases = Map.of();

    /**
     * 持久化加载缓存（{@code dev.unimute.cache.LoadCache}）：跳过「同一制品、同一套表下再投影一遍」。
     *
     * <p>键是三要素：制品内容 sha256 + 转换器版本（本类及其内部类的字节指纹）+ 映射版本
     * （别名表、启动给的映射表、映射清单三者的指纹）。三者任一变了就是另一个键，互不覆盖。
     * 缓存未命中、记录损坏、过期、制品变了，一律走正常路径——缓存只复用确定性产物，不参与任何判决。
     */
    private static volatile dev.unimute.cache.LoadCache projectionCache;

    /** 映射版本的指纹（{@link #installStartupMappings} 里算一次）；空串表示算不出来，缓存停用。 */
    private static volatile String mappingFingerprint = "";

    /** 转换器版本的指纹（本类及其内部类的字节哈希，懒算一次）；空串表示算不出来，缓存停用。 */
    private static volatile String converterDigest = "";

    /** 装配层把宿主索引里的别名表装进来：官方名 → 规范键（intermediary）。 */
    static void useIndexAliases(Map<String, String> aliases) {
        indexAliases = Map.copyOf(aliases);
        // 换了一批别名就得重新求值：{@link Loaded} 是懒加载的一次性缓存。
        loaded = null;
    }

    /**
     * 从宿主索引 jar 里读别名表并装成默认来源（一次读取，两条表合并）。
     *
     * <p>合并顺序：旧表的 {@code type.alias} 在前、名字表 {@code name.index} 在后覆盖同名项——
     * 名字表在建索引时生成、完整性由构造保证，而旧别名表有洞（7413 个有条目的类里 5992 个没有行）。
     * 两条都缺就是空表：那时投影仍不可用，拒绝消息会写「索引里也是 0 行」。
     */
    /**
     * 启动路径装表：**两个调用点（{@code LoaderMain} / {@code HostLauncher}）只调这一个方法**。
     *
     * <p>为什么必须合成一处：产品路径过去只装别名表（{@link #useIndexAliasesFromJar}），`tables` 恒为空，
     * 于是 {@code OfficialNames.map} 全程 identity——真机形态是「投影被调到、写盘正常、输出与输入逐字节相同」。
     * 装配分两处写，就会出现一处装了、一处没装，而症状是两个类名。
     *
     * @param hostJar    宿主索引 jar（别名表来源）
     * @param projection 已经解析好的 {@code official → intermediary} 投影表；为 {@code null} 表示这次没有
     */
    static void installStartupMappings(Path hostJar, Path mappingsTiny) throws IOException {
        useIndexAliasesFromJar(hostJar);
        installLoadCache(mappingsTiny);
        if (mappingsTiny == null) {
            installedTables = List.of();
            installedSpelling = null;
            installedSource = "host-index";
            loaded = null;
            return;
        }
        // 成套取，不只取启动行给的那一张：Forge 制品是「官方类名 + SRG 成员名」的混合写法，
        // 只装 mojmap→intermediary 那一半时类名与描述符换过去了、成员名留在 SRG，
        // 运行期就是 NoSuchFieldError: … 'net.minecraft.class_5321 f_279569_'（一半投影比不投更难查）。
        dev.unimute.preflight.host.ModProjectionTables.Assembled assembled =
                dev.unimute.preflight.host.ModProjectionTables.assemble(mappingsTiny);
        installedTables = assembled.projectionTables();
        installedSpelling = assembled.spelling().orElse(null);
        installedSource = "tiny";
        for (String note : assembled.notes()) {
            System.out.println("mod-mappings.warn " + note);
        }
        loaded = null;
    }

    /**
     * 只给用例复位静态装配：静态状态在同一个 JVM 里会串味，两向用例必须各自从干净状态起跑。
     *
     * <p><b>产品路径不调</b>——产品只有 {@link #installStartupMappings} 一个装配入口。
     */
    static void resetForTest() {
        installedTables = List.of();
        installedSpelling = null;
        installedSource = "none";
        indexAliases = Map.of();
        loaded = null;
        projectionCache = null;
        mappingFingerprint = "";
        converterDigest = "";
    }

    /**
     * 只给用例装一张投影表（不读索引 jar）。
     *
     * <p><b>产品路径不调</b>：产品走 {@link #installStartupMappings}，那里别名表与投影表必须同一次装上。
     */
    static void installTableForTest(HostNameMappings projection) {
        installedTables = projection == null ? List.of() : List.of(projection);
        installedSpelling = null;
        installedSource = projection == null ? "host-index" : "tiny";
        loaded = null;
    }

    /**
     * 只给用例装一整套表（投影表 + 拼写表）：产品装配走 {@link #installStartupMappings}，
     * 这里让用例能复现「装载哪些表」这一步，而不必伪造一个启动命令行。
     */
    static void installTablesForTest(List<HostNameMappings> projections, HostNameMappings spelling) {
        installedTables = List.copyOf(projections);
        installedSpelling = spelling;
        installedSource = projections.isEmpty() ? "host-index" : "tiny";
        loaded = null;
    }

    /** 装进来的投影表（{@code -Dunimute.modMappings} 缺省时用它）。 */
    private static volatile List<HostNameMappings> installedTables = List.of();

    /** 这批表从哪儿来：{@code tiny} / {@code host-index} / {@code none}。 */
    private static volatile String installedSource = "none";

    /** 随装配一起装进来的拼写表（{@code mojmap → srg}）：{@code desc-srg} 那一格靠它把描述符翻成 SRG 写法。 */
    private static volatile HostNameMappings installedSpelling;

    /**
     * 启动摘要那一行（格式固定）：{@code mod-mappings tables=<N> classes=<C> methods=<M> fields=<F> source=…}。
     *
     * <p>{@code tables=0} 也印，且那时 {@code source=none}——「没有表」与「有表」在日志里必须是两个形态，
     * 否则「表没装上」只能靠 dump 与逐字节相同才看得出来。
     */
    static String summaryLine() {
        Optional<ModByteProjection> ready = loaded().projection();
        if (ready.isEmpty()) {
            return "mod-mappings tables=0 classes=0 methods=0 fields=0 source=none";
        }
        ModByteProjection projection = ready.get();
        int classes = 0;
        int methods = 0;
        int fields = 0;
        for (HostNameMappings table : projection.tables) {
            classes += table.classCount();
            methods += table.methodCount();
            fields += table.fieldCount();
        }
        String summary = "mod-mappings tables=" + projection.tables.size() + " classes=" + classes
                + " methods=" + methods + " fields=" + fields + " source=" + loaded().source();
        dev.unimute.cache.LoadCache cache = projectionCache;
        return cache == null ? summary : summary + " " + cache.statsLine();
    }

    static void useIndexAliasesFromJar(Path indexJar) throws IOException {
        dev.unimute.preflight.host.HostTypeAliases aliases =
                dev.unimute.preflight.host.HostTypeAliases.ofJar(indexJar);
        Map<String, String> merged = new java.util.LinkedHashMap<>(aliases.mojmap());
        merged.putAll(aliases.nameIndex());
        useIndexAliases(merged);
    }

    /**
     * 装持久化缓存并算映射版本指纹，然后清一次过期记录（{@code CACHE_SWEEP cleaned=… kept=…} 那一行）。
     *
     * <p>指纹算不出来时缓存停用并带码记一行——停用是显式事实，不是静默降级：没有可靠的映射版本，
     * 命中就是拿「另一套表算出来的字节」当本次产物。
     */
    static void installLoadCache(Path mappingsTiny) {
        try {
            mappingFingerprint = mappingFingerprint(mappingsTiny);
        } catch (IOException unreadable) {
            mappingFingerprint = "";
            dev.unimute.cache.LoadCache.reportDefect(dev.unimute.cache.CacheCodes.CACHE_DISABLED,
                    "mappings=" + mappingsTiny + " detail=" + unreadable
                            + " consequence=映射版本算不出来，投影缓存停用（加载本身不受影响）");
        }
        dev.unimute.cache.LoadCache cache = dev.unimute.cache.LoadCache.open();
        projectionCache = cache;
        if (cache.overriddenRoot()) {
            // 覆盖根是调用方（测试 / 调试）自己的目录：谁配的谁清。测试一律指到临时目录，
            // 这里自动清理只会去删别人刚写下的东西，且让「测试不动用户家目录」这条说不清。
            dev.unimute.cache.LoadCache.reportDefect(dev.unimute.cache.CacheCodes.CACHE_SWEEP_DEFERRED,
                    "root=" + cache.root() + " property=" + dev.unimute.cache.LoadCache.ROOT_PROPERTY
                            + " consequence=覆盖根不自动清理（显式调用 sweep 才清）");
            return;
        }
        cache.sweep();
    }

    /**
     * 映射版本：别名表（索引 jar 里的类别名）+ 启动给的映射表文件 + 映射清单，三者的 sha256。
     *
     * <p>为什么三样都要：投影结果同时取决于类别名表、成员名映射表与拼写表。只按其中一样做键，
     * 换掉另一样就会命中「上一套表算出来的字节」——那种错不会在启动时报出来，只会让一部分成员翻错。
     * 清单（{@code META-INF/unimute-maps.properties}）逐行钉住每张表文件的 sha256，把它一起哈希，
     * 就等于覆盖了清单里登记的所有表。
     */
    private static String mappingFingerprint(Path mappingsTiny) throws IOException {
        java.security.MessageDigest digest;
        try {
            digest = java.security.MessageDigest.getInstance("SHA-256");
        } catch (java.security.NoSuchAlgorithmException absent) {
            throw new IllegalStateException("运行环境没有 SHA-256：无法给加载缓存做内容寻址", absent);
        }
        StringBuilder aliases = new StringBuilder("aliases/1\n");
        new java.util.TreeMap<>(indexAliases)
                .forEach((from, to) -> aliases.append(from).append('=').append(to).append('\n'));
        digest.update(aliases.toString().getBytes(StandardCharsets.UTF_8));
        digest.update("mappings-file\n".getBytes(StandardCharsets.UTF_8));
        if (mappingsTiny == null) {
            digest.update("absent\n".getBytes(StandardCharsets.UTF_8));
        } else {
            updateFromFile(digest, mappingsTiny);
            digest.update("\n".getBytes(StandardCharsets.UTF_8));
        }
        digest.update("maps-manifest\n".getBytes(StandardCharsets.UTF_8));
        byte[] manifest = resourceBytes(dev.unimute.preflight.host.MappingTables.MANIFEST_RESOURCE);
        digest.update(manifest == null ? "absent\n".getBytes(StandardCharsets.UTF_8) : manifest);
        return java.util.HexFormat.of().formatHex(digest.digest());
    }

    private static void updateFromFile(java.security.MessageDigest digest, Path file) throws IOException {
        byte[] buffer = new byte[8192];
        try (java.io.InputStream input = Files.newInputStream(file)) {
            int read = input.read(buffer);
            while (read >= 0) {
                digest.update(buffer, 0, read);
                read = input.read(buffer);
            }
        }
    }

    private static byte[] resourceBytes(String resource) throws IOException {
        ClassLoader loader = ModByteProjection.class.getClassLoader();
        try (java.io.InputStream input = loader == null ? null : loader.getResourceAsStream(resource)) {
            return input == null ? null : input.readAllBytes();
        }
    }

    /**
     * 转换器版本：本类代码的字节指纹。代码变了，同一份制品字节的投影结果就可能变，
     * 所以「转换器版本」必须是代码自己的内容，而不是一个人手工维护的号（那种号迟早忘记改）。
     *
     * <p>从目录运行（构建目录）时只哈希 {@code dev/unimute/host} 下以 {@code ModByteProjection} 开头的 class 文件，
     * 连匿名内部类一起覆盖；从 jar 运行时哈希整个 jar（宁可少命中，不许把旧产物当新产物）。
     * 取不到代码来源就返回空串：缓存停用并带码记一行。
     */
    private static String converterVersion() {
        String known = converterDigest;
        if (!known.isEmpty()) {
            return known;
        }
        String computed = computeConverterDigest();
        converterDigest = computed;
        return computed;
    }

    /**
     * 参与投影语义的包（相对类根）。**按包扫描，不写类清单**：清单会落草，漏一个类就会
     * 「改了代码还命中旧产物」，而那种错在启动时不报错，只让一部分成员翻错。
     *
     * <p>方向写死：宁可多失效（多扫到几个不相关的类导致 miss），绝不允许改了类还命中旧值。
     */
    private static final List<String> SEMANTIC_PACKAGES = List.of("dev/unimute/host", "dev/unimute/preflight/host");

    private static String computeConverterDigest() {
        try {
            java.security.CodeSource codeSource =
                    ModByteProjection.class.getProtectionDomain().getCodeSource();
            if (codeSource == null || codeSource.getLocation() == null) {
                dev.unimute.cache.LoadCache.reportDefect(dev.unimute.cache.CacheCodes.CACHE_DISABLED,
                        "detail=类的代码来源取不到，转换器版本算不出来，投影缓存停用");
                return "";
            }
            Path codePath = Path.of(codeSource.getLocation().toURI());
            if (Files.isDirectory(codePath)) {
                String fingerprint = semanticFingerprint(codePath);
                if (fingerprint.isEmpty()) {
                    dev.unimute.cache.LoadCache.reportDefect(dev.unimute.cache.CacheCodes.CACHE_DISABLED,
                            "classRoot=" + codePath + " detail=语义包一个 class 也没扫到，转换器版本算不出来，投影缓存停用");
                }
                return fingerprint;
            }
            if (codePath.getFileName() != null && codePath.getFileName().toString().endsWith(".jar")) {
                // 从 jar 运行时整只 jar 一起哈希：任何代码变化都会换键（宁可少命中，不许旧产物）。
                java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
                digest.update(Files.readAllBytes(codePath));
                return java.util.HexFormat.of().formatHex(digest.digest());
            }
            dev.unimute.cache.LoadCache.reportDefect(dev.unimute.cache.CacheCodes.CACHE_DISABLED,
                    "codeSource=" + codePath + " detail=既不是目录也不是 jar，转换器版本算不出来，投影缓存停用");
            return "";
        } catch (IOException | java.net.URISyntaxException | java.security.NoSuchAlgorithmException unavailable) {
            dev.unimute.cache.LoadCache.reportDefect(dev.unimute.cache.CacheCodes.CACHE_DISABLED,
                    "detail=转换器版本算不出来（" + unavailable + "），投影缓存停用");
            return "";
        }
    }

    /**
     * 目录模式下「投影语义」的字节指纹：扫描 {@link #SEMANTIC_PACKAGES} 下实际的 {@code .class}，
     * 按相对路径排序后逐个喂进 sha256。
     *
     * <p>缺任何一个语义包都返回空串（缓存停用）：一个包整个消失说明这次运行看到的类根不是产品形态，
     * 拿它算出来的版本没有意义。
     *
     * @param classRoot 含 {@code dev/unimute/...} 的类根（构建目录）
     */
    static String semanticFingerprint(Path classRoot) {
        try {
            List<Path> classes = new ArrayList<>();
            for (String packageName : SEMANTIC_PACKAGES) {
                Path packageDirectory = classRoot.resolve(packageName);
                if (!Files.isDirectory(packageDirectory)) {
                    return "";
                }
                try (java.util.stream.Stream<Path> walk = Files.walk(packageDirectory)) {
                    walk.filter(candidate -> candidate.getFileName().toString().endsWith(".class"))
                            .forEach(classes::add);
                }
            }
            if (classes.isEmpty()) {
                return "";
            }
            classes.sort(java.util.Comparator.comparing(candidate -> classRoot.relativize(candidate).toString()));
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            for (Path classFile : classes) {
                digest.update(classRoot.relativize(classFile).toString().replace('\\', '/')
                        .getBytes(StandardCharsets.UTF_8));
                digest.update("\n".getBytes(StandardCharsets.UTF_8));
                digest.update(Files.readAllBytes(classFile));
            }
            return java.util.HexFormat.of().formatHex(digest.digest());
        } catch (IOException unreadable) {
            dev.unimute.cache.LoadCache.reportDefect(dev.unimute.cache.CacheCodes.CACHE_DISABLED,
                    "classRoot=" + classRoot + " detail=" + unreadable + " consequence=语义指纹算不出来，投影缓存停用");
            return "";
        } catch (java.security.NoSuchAlgorithmException absent) {
            dev.unimute.cache.LoadCache.reportDefect(dev.unimute.cache.CacheCodes.CACHE_DISABLED,
                    "detail=运行环境没有 SHA-256，投影缓存停用：" + absent);
            return "";
        }
    }

    /**
     * 用例专用：丢掉已加载的表实例（内存里的投影结果随之清空），**持久化缓存不动**。
     * 冷热一致性用例靠它把「第二次」变成真正的第二次启动。
     */
    static void reloadProjectionForTest() {
        loaded = null;
    }

    /** 用例专用：当前装的缓存根（只读，产品路径不调）。 */
    static java.util.Optional<Path> cacheRootForTest() {
        dev.unimute.cache.LoadCache cache = projectionCache;
        return cache == null ? java.util.Optional.empty() : java.util.Optional.of(cache.root());
    }

    /** 索引别名表认识这个源名，并且它确实要变成另一个名字（同名 = 未混淆，属于投影完成）。 */
    private static boolean aliasMaps(String internalName) {
        String mapped = indexAliases.get(internalName);
        return mapped != null && !mapped.equals(internalName);
    }

    /** 索引别名表给这个源名的规范键；没有就原样返回。 */
    private static String aliasOf(String internalName) {
        String mapped = indexAliases.get(internalName);
        return mapped == null || mapped.equals(internalName) ? internalName : mapped;
    }

    private static final String COMPONENT = "class-loading";

    private static final String CLAUSE = "CLS-004";

    private static final String INTERMEDIARY = "intermediary";

    /**
     * 模组字节里出现的命名空间：Forge 官方映射（mojmap）。模组类名投影的**源侧**就是它。
     *
     * <p>为什么方向要写死在常量里：表里有三列以上时，「第一列」是混淆名、mojmap 在中间。
     * 按列序取（`fromTinyV2` 的老口径）拿到的是混淆名做键，查官方名一个都查不中——
     * 症状是「表装上了、投影却一个类都没改」，而日志里看不出方向错了。
     */
    private static final String MOJMAP = "mojmap";

    /** 拼写表的目标命名空间：只用来把描述符翻成 srg 拼写，不参与模组类名投影。 */
    private static final String SRG = "srg";

    /**
     * 第四跳（{@code srg → obf}）表的目标命名空间。
     *
     * <p>它救的是「上游没给 intermediary 名、但客户端类里以混淆名存在」的那一万四千个方法：
     * 模组字节用官方名，第一跳翻成 srg 名，而 intermediary 表里**没有**这个成员——
     * 只有回到客户端类里那个混淆名（{@code a} / {@code b}）才解析得到。
     */
    private static final String OBF = "obf";

    private static final String OFFICIAL_PREFIX = "net/minecraft/";

    private static final String INTERMEDIARY_PREFIX = "net/minecraft/class_";

    private static final String TINY_HEADER = "tiny";

    private static final String TINY_VERSION = "2";

    /** 已加载的表（懒：第一个需要投影的类进来时才读文件）。 */
    private static volatile Loaded loaded;

    private final List<HostNameMappings> tables;

    /** SRG 方法名 → intermediary：SRG 名全工程唯一，继承来的成员挂不到声明者名下时用它。 */
    private final Map<String, String> srgMethods;

    private final Map<String, String> srgFields;

    /** 产出 SRG 成员行的那张表（可能为 {@code null}：没有 srg 表时第二格自然不命中）。 */
    private final HostNameMappings srgTable;

    /**
     * 拼写表（{@code 源 → srg}）：只用于把描述符翻成 srg 拼写。
     *
     * <p>它与 {@link #srgTable} 是两件事：{@code srgTable} 是投影表（{@code srg → intermediary}），
     * 只覆盖「表里有类级行」的那些类；拼写表覆盖「官方名 → srg 名」这类翻译，
     * 用在 srg 表缺类级行、而成员描述符仍需要 srg 拼写的时候。
     */
    private final HostNameMappings spellingTable;

    private final Map<String, byte[]> projected = new ConcurrentHashMap<>();

    /**
     * 第四跳的表（{@code srg → obf}），可以是 {@code null}：L3 没产出这张表时它就不在，
     * 那条跳自然不命中，而缺口行上会写 {@code member-obf=absent}——「没有这张表」与
     * 「有表但没这个成员」在报表上必须是两句话。
     */
    private final HostNameMappings memberObf;

    private ModByteProjection(List<HostNameMappings> tables, Map<String, String> srgMethods,
            Map<String, String> srgFields, HostNameMappings srgTable, HostNameMappings spellingTable,
            HostNameMappings memberObf) {
        this.tables = List.copyOf(tables);
        this.srgMethods = Map.copyOf(srgMethods);
        this.srgFields = Map.copyOf(srgFields);
        this.srgTable = srgTable;
        this.spellingTable = spellingTable;
        this.memberObf = memberObf;
    }

    /**
     * 把一个模组类投影到 intermediary 命名。
     *
     * @param classBytes 制品里的原始字节
     * @param binaryName 点分二进制名，只用于证据与缓存键
     * @param modId 归属模组 id，只用于证据
     * @return 可以直接 {@code defineClass} 的字节；不需要投影的类原样返回（同一个数组）
     */
    static byte[] project(byte[] classBytes, String binaryName, String modId) {
        return project(classBytes, binaryName, modId, null);
    }

    /**
     * 带制品路径的投影：给了 {@code artifact} 才会碰持久化缓存，不给就只走内存缓存。
     *
     * <p>「没有投影表」这一支原样保留在这里，不走缓存：那时 {@code project} 原样返回，
     * 缓存里存「原样字节」没有任何收益。
     */
    static byte[] project(byte[] classBytes, String binaryName, String modId, Path artifact) {
        Loaded current = loaded();
        Optional<ModByteProjection> ready = current.projection();
        if (ready.isEmpty()) {
            Optional<String> official = firstOfficialName(classBytes);
            if (official.isPresent()) {
                // 缺表是**我们的**产出缺失：按用户口径记缺口、继续加载、逐条打印，{@code --strict} 才中止。
                // 此前这里抛异常，一件正常模组因为我们没给表就整件消失——那是误杀，而报表上只像「拒绝了一件」。
                recordHostGap("host-gap code=" + MOD_MAPPINGS_ABSENT + " mod=" + modId
                        + " class=" + binaryName + " official=" + official.get()
                        + " detail=" + current.detail()
                        + " consequence=按官方名硬加载，运行期走到那处引用会 NoClassDefFoundError");
            }
            return classBytes;
        }
        return ready.get().projectCached(classBytes, binaryName, modId, artifact);
    }

    /** 原版包前缀：翻译层用它区分「我们的视野没覆盖」与「这不是原版类」。 */
    static String officialPrefix() {
        return OFFICIAL_PREFIX;
    }

    /** 已加载的表是否可用（台账与自检用；不触发文件读取）。 */
    static Optional<String> describeLoaded() {
        return loaded().projection().map(ModByteProjection::describe);
    }

    private String describe() {
        int classes = 0;
        int members = 0;
        for (HostNameMappings table : tables) {
            classes += table.classCount();
            members += table.methodCount() + table.fieldCount();
        }
        return "tables=" + tables.size() + " classes=" + classes + " members=" + members
                + " index-aliases=" + indexAliases.size()
                + " spelling=" + (spellingTable == null ? "none" : "mojmap->srg")
                + " maps-source=" + dev.unimute.preflight.host.MappingTables.source()
                + " member-obf=" + (memberObf == null
                        ? "absent"
                        : "classes=" + memberObf.classCount() + " methods=" + memberObf.methodCount()
                                + " fields=" + memberObf.fieldCount());
    }

    /** 这批表从哪儿来（摘要与 describe 同一口径）。 */
    private String sourceLabel() {
        return tables.isEmpty() ? "host-index" : installedSource;
    }

    private byte[] projectCached(byte[] classBytes, String binaryName, String modId, Path artifact) {
        byte[] inMemory = projected.get(binaryName);
        if (inMemory != null) {
            return inMemory;
        }
        byte[] computed = fromPersistentCacheOrProject(classBytes, binaryName, modId, artifact);
        projected.put(binaryName, computed);
        return computed;
    }

    /**
     * 持久化缓存这一跳：键是三要素（见 {@link #projectionCache}），条目名再带上「类名 + 该类字节的 sha256」——
     * 制品的 sha 相同不代表每个类都相同（同名嵌套容器、重打包都可能让同一制品里出现两份同名类），
     * 条目身份必须再落到类字节上。
     *
     * <p>命中时**照常**跑一遍投影后的诊断（残留名判据与 dump 开关）：诊断按类计，跳过它们等于
     * 用缓存把「本次放弃了什么」抹掉——那比慢一点糟得多。
     */
    private byte[] fromPersistentCacheOrProject(
            byte[] classBytes, String binaryName, String modId, Path artifact) {
        dev.unimute.cache.LoadCache cache = projectionCache;
        Optional<String> artifactSha =
                cache == null || artifact == null ? Optional.empty() : cache.artifactSha256(artifact);
        if (cache == null || artifactSha.isEmpty()) {
            return projectBytes(classBytes, binaryName, modId);
        }
        String converter = converterVersion();
        String mappings = mappingFingerprint;
        if (converter.isEmpty() || mappings.isEmpty()) {
            return projectBytes(classBytes, binaryName, modId);
        }
        dev.unimute.cache.CacheKey key = new dev.unimute.cache.CacheKey(artifactSha.get(), converter, mappings);
        String entry = binaryName + "|" + dev.unimute.cache.CacheKey.sha256Hex(classBytes);
        dev.unimute.cache.LoadCache.Lookup hit = cache.fetch(key, artifactSha.get(), entry);
        if (hit.hit()) {
            recordProjectionDiagnostics(hit.payload(), binaryName, modId);
            dumpProjected(binaryName, modId, hit.payload());
            return hit.payload();
        }
        byte[] computed = projectBytes(classBytes, binaryName, modId);
        cache.store(key, artifactSha.get(), entry, computed);
        return computed;
    }

    private byte[] projectBytes(byte[] classBytes, String binaryName, String modId) {
        ClassReader reader = new ClassReader(classBytes);
        ClassWriter writer = new ClassWriter(0);
        reader.accept(
                new ClassRemapper(writer, new OfficialNames(
                        tables, srgMethods, srgFields, srgTable, spellingTable, memberObf, modId)),
                0);
        byte[] projectedBytes = writer.toByteArray();
        // P5：投影之后、任何校验之前先套成员命名空间改名（只改名字，不动 owner 与描述符）。没有改名时是同一个数组。
        projectedBytes = MemberNamespace.rewrite(binaryName, projectedBytes,
                line -> recordHostGap("host-gap " + line + " mod=" + modId + " class=" + binaryName));
        recordProjectionDiagnostics(projectedBytes, binaryName, modId);
        dumpProjected(binaryName, modId, projectedBytes);
        return projectedBytes;
    }

    /**
     * 投影之后的诊断判据（残留名 + 缺表）。命中持久化缓存时也照常跑这一遍，
     * 「本次放弃了什么」不因命中而少一条。
     *
     * <p>判据是查表，不是包名前缀：表里没有类级行的名字（例如 {@code net/minecraft/server/MinecraftServer}）
     * 本来就该保留原名，把它算成「未投影」会凭空造出几百条假债；而 {@code com/mojang/blaze3d/**} 这类
     * 「被 intermediary 搬进 net/minecraft/」的名字按前缀筛又会漏。两头都靠查表才分得清。
     */
    private void recordProjectionDiagnostics(byte[] projectedBytes, String binaryName, String modId) {
        if (tables.isEmpty() && aliasMapsOursIsEmpty()) {
            // 「没有表」是明确事实，不该表现为「所有名字都是源名」：那会让这道闸永远静默。
            recordHostGap("host-gap code=" + MOD_MAPPINGS_ABSENT + " mod=" + modId + " class=" + binaryName
                    + " detail=启动路径没有装进任何 mojmap→intermediary 投影表（tables=0），"
                    + "本类原样输出，运行期引用 mojmap 名会解析不到");
        }
        // 残留名门：表里明明有映射的名字不许留在输出里（拒，带类名/成员位置/字节位置），
        // 表里没这一行的记能力缺口继续加载。判据由 {@link #residueNaming()} 提供，与投影器同一张表、同一顺序。
        ModByteResidueGate.requireNoResidue(binaryName, modId, projectedBytes, residueNaming(),
                gap -> recordUnprojected(MOD_CLASS_NOT_PROJECTED, modId, binaryName, gap.name(), gap.detail()));
        Optional<String> leftover = firstUnprojected(projectedBytes, tables);
        if (leftover.isPresent()) {
            String key = modId + "|" + leftover.get();
            if (reportedLeftovers.add(key)) {
                recordUnprojected(MOD_CLASS_NOT_PROJECTED, modId, binaryName, leftover.get(),
                        "模组 " + modId + " 的类 " + binaryName + " 里 " + leftover.get()
                                + " 仍在源命名空间（表里有它的类级行，却没被换掉）；本条按「制品+类」聚合，只报一次");
            }
        }
    }

    /**
     * 诊断开关：{@code -Dunimute.dumpProjection=<目录>} 时把**投影后**的字节落盘，供 {@code javap -s} 复核。
     *
     * <p>为什么需要它：{@code MOD_CLASS_NOT_PROJECTED} 那条残留判据只看「还有没有源侧类型名」，答得出
     * 「有没有漏」，答不出「漏在哪个位置、改成什么样」。真实争议正是这一种——同一个字段引用的描述符
     * 究竟是 {@code Lnet/minecraft/resources/ResourceKey;} 还是 {@code Lnet/minecraft/class_5321;}，
     * 只有把投影后的字节拿出来读才算数。开关关着时一个字节都不写、一次属性读都不做。
     *
     * <p>落盘失败<b>不吞</b>：记一条 {@code PROJECTION_DUMP_FAILED} 的宿主缺口行，让「dump 了」与
     * 「dump 失败」在日志里是两个形态，而不是都表现为「目录里没有文件」。
     */
    private static void dumpProjected(String binaryName, String modId, byte[] projectedBytes) {
        java.util.Optional<String> directory = java.util.Optional.ofNullable(System.getProperty(DUMP_PROPERTY))
                .filter(configured -> !configured.isBlank());
        directory.ifPresent(configured -> writeDump(configured, binaryName, modId, projectedBytes));
    }

    /**
     * 真正落盘那一步。写不下去就抛——这是个诊断开关，打开它的人要的是「拿到字节」，
     * 悄悄失败会让他拿着一份空目录以为是「没经过投影」，那是把诊断工具变成假证据。
     */
    private static void writeDump(String directory, String binaryName, String modId, byte[] projectedBytes) {
        Path target = Path.of(directory).resolve(modId).resolve(binaryName.replace('.', '/') + ".class");
        try {
            Files.createDirectories(target.getParent());
            Files.write(target, projectedBytes);
        } catch (IOException failed) {
            throw new java.io.UncheckedIOException(
                    DUMP_FAILED + " 投影 dump 写不下去（mod=" + modId + " class=" + binaryName
                            + " target=" + target + "）：" + failed, failed);
        }
    }

    /** 已经报过的「制品 + 官方名」：同一件事只占用一行，不按类刷屏。 */
    /** 诊断开关的属性名：给了目录就把投影后的字节逐个落盘（缺省关闭）。 */
    static final String DUMP_PROPERTY = "unimute.dumpProjection";

    /** dump 写不下去时的缺口码：与「没有 dump」区分开，读日志的人不用猜。 */
    static final String DUMP_FAILED = "PROJECTION_DUMP_FAILED";

    private final java.util.Set<String> reportedLeftovers = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** 本次运行尚未进报告的未投影缺口。按「制品 + 官方名」去重，一条声明只占一行。 */
    private static volatile List<HostRunner.Gap> unprojectedGaps = List.of();

    private static final java.util.Set<String> unprojectedKeys = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * 记一条「这个类没能投影」。
     *
     * <p>为什么它是缺口而不是拒绝：表是我们产出的，缺表是我们的债；按既定口径默认继续加载、
     * 留一行带码的证据，{@code --strict} 才中止。拒绝会把一件正常模组判死，而且日志会把原因
     * 指向模组——那是归因反了方向。
     */
    private static void recordUnprojected(
            String code, String modId, String binaryName, String official, String detail) {
        if (!unprojectedKeys.add(modId + "|" + official)) {
            return;
        }
        synchronized (ModByteProjection.class) {
            List<HostRunner.Gap> lines = new java.util.ArrayList<>(unprojectedGaps);
            lines.add(new HostRunner.Gap(code, modId, binaryName + ": " + detail));
            unprojectedGaps = List.copyOf(lines);
        }
    }

    /** 本次运行开始：清掉上一次运行的账。 */
    static void resetGaps() {
        synchronized (ModByteProjection.class) {
            unprojectedGaps = List.of();
            unprojectedKeys.clear();
            SRG_MISSING_GAPS.clear();
        }
    }

    /** 取走本次运行记下的未投影缺口（取走即清空，报告只印一次）。 */
    static List<HostRunner.Gap> takeGaps() {
        synchronized (ModByteProjection.class) {
            List<HostRunner.Gap> lines = unprojectedGaps;
            unprojectedGaps = List.of();
            unprojectedKeys.clear();
            return lines;
        }
    }

    // ---- 加载 ----

    private static Loaded loaded() {
        Loaded ready = loaded;
        return ready == null ? (loaded = load()) : ready;
    }

    /** 一次加载的结果：表可用、或不可用且带上理由（两个状态在类型上分开，不用 null 兼表两意）。 */
    private record Loaded(Optional<ModByteProjection> projection, String detail, String source) {}

    /**
     * 一份表在本次启动里的**角色**。两个角色的用法完全不同，混起来就是静默投到错的命名空间。
     *
     * <p>为什么必须分成两种而不是「只要能查就行」：投影表回答「模组类名该改成什么」，目标必须是
     * {@code intermediary}；拼写表只回答「同一个描述符在 srg 里怎么写」，目标是 {@code srg}。
     * 把一张 {@code mojmap -> srg} 的表当投影表用，模组的 {@code net.minecraft.client.Minecraft}
     * 会被改成 srg 拼写，而运行期宿主里的类名是 intermediary——于是每一处引用都解析不到，
     * 报错文本还指向模组。
     */
    enum Role {
        /** 投影表：源 -> intermediary，参与模组类名与成员名投影。 */
        PROJECTION("投影"),
        /** 拼写表：源 -> srg，只用于把描述符翻成 srg 拼写，不参与投影。 */
        SPELLING("拼写"),
        /** 第四跳表：srg -> obf，只在前面几跳全都没中时才用（命中记 matched-by=member-obf）。 */
        MEMBER_OBF("成员混淆");

        private final String chinese;

        Role(String chinese) {
            this.chinese = chinese;
        }
    }

    /** 一张表文件的读法结论：路径、角色、解析好的表。表头认不出角色时不会有这个对象（那时直接拒）。 */
    record TableFile(Path path, Role role, HostNameMappings table) {}

    private static Loaded load() {
        String setting = setting();
        if (setting.isBlank()) {
            // 没有 -D/环境变量不算「没有表」：默认来源是宿主索引自带的别名表。
            if (indexAliases.isEmpty() && installedTables.isEmpty()) {
                return new Loaded(Optional.empty(), "系统属性 -D" + SETTING_PROPERTY + " 与环境变量 "
                        + SETTING_ENVIRONMENT + " 都没有给，宿主索引里的别名表也是 0 行", "none");
            }
            Members srg = Members.of(installedTables);
            ModByteProjection indexed = new ModByteProjection(
                    installedTables, srg.methods(), srg.fields(), srg.table(), installedSpelling, null);
            System.out.println("mod-mappings source=" + indexed.sourceLabel() + " " + indexed.describe());
            // 映射表指纹自证：核过几张 / 本次共几张 / 清单在不在。只打「核过几张」不算自证。
            System.out.println(dev.unimute.preflight.host.MappingTables.verificationLine());
            // 摘要行的 source 只回答「哪条路赢了」：装配（assembled）还是属性覆盖（property）。
            // 装配进来的是 tiny 还是索引别名，由上一行的 describe 说清，两个问题不挤在一格。
            return new Loaded(Optional.of(indexed), "", "assembled");
        }
        List<HostNameMappings> tables = new ArrayList<>();
        List<HostNameMappings> spelling = new ArrayList<>();
        List<HostNameMappings> memberObf = new ArrayList<>();
        List<String> sources = new ArrayList<>();
        for (String piece : setting.split(java.util.regex.Pattern.quote(java.io.File.pathSeparator))) {
            if (piece.isBlank()) {
                continue;
            }
            Path path = Path.of(piece);
            requireReadable(path);
            TableFile file = requireHeader(path);
            sources.add(piece + "(" + file.role().chinese + ")");
            if (file.role() == Role.PROJECTION) {
                tables.add(projectionTable(file));
            } else if (file.role() == Role.SPELLING) {
                spelling.add(file.table());
            } else {
                memberObf.add(file.table());
            }
        }
        if (tables.isEmpty()) {
            throw new ModClassLoader.HostFailureException(HostFailure.refuseLoaderGap(
                    COMPONENT,
                    MOD_MAPPINGS_ABSENT,
                    CLAUSE,
                    "host",
                    (spelling.isEmpty()
                            ? "mod 映射表位置是 " + setting + "，但按 "
                                    + java.io.File.pathSeparator + " 切开后没有任何一项（两个分隔符之间是空的）"
                            : "mod 映射表位置是 " + setting + "，但里面一张投影表都没有（目标是 "
                                    + INTERMEDIARY + " 的那种）；只有拼写表时无法把模组类名投到 "
                                    + INTERMEDIARY + "，硬加载会让每一处引用都解析不到")
                            + "；缺表是我们这一侧的产出缺失，不是模组的错：补一张 " + INTERMEDIARY
                            + " 投影表到 -D" + SETTING_PROPERTY + " 或环境变量 " + SETTING_ENVIRONMENT
                            + " 后重试"));
        }
        Members srg = Members.of(tables);
        if (memberObf.size() > 1) {
            // 两张第四跳表 = 这一次启动用的到底是哪一份说不清，而它决定成员解析到哪个混淆名。
            // 猜一份的后果是「一部分成员翻对了、一部分翻到同签名的另一条」，运行期不报错、只走错分支。
            throw new ModClassLoader.HostFailureException(HostFailure.refuseLoaderGap(
                    COMPONENT,
                    MOD_MAPPINGS_ABSENT,
                    CLAUSE,
                    "host",
                    "第四跳表（" + SRG + " -> " + OBF + "）给了 " + memberObf.size()
                            + " 张，无法确定用哪一张；请只留一张（按内容寻址的那张）；"
                            + "这两张都是我们这一侧产出的，不是模组的错"));
        }
        ModByteProjection projection = new ModByteProjection(tables, srg.methods(), srg.fields(), srg.table(),
                spelling.isEmpty() ? null : spelling.get(0),
                memberObf.isEmpty() ? null : memberObf.get(0));
        System.out.println("mod-mappings loaded source=property files=" + sources.size() + " "
                + projection.describe() + " sources=" + String.join(",", sources));
        System.out.println(dev.unimute.preflight.host.MappingTables.verificationLine());
        return new Loaded(Optional.of(projection), "", "property");
    }

    /**
     * 解析一份表，**命名空间跟着角色走**：投影表解析到 {@code intermediary}，拼写表解析到 {@code srg}。
     *
     * <p>为什么必须按角色取：{@code HostNameMappings.fromTinyV2(namespace, …)} 建的是「第 1 列 →
     * namespace 所在列」的映射。对 {@code mojmap → srg} 那张表传 {@code intermediary}，表里根本没有那一列，
     * 于是抛「没有命名空间 intermediary」——**角色判对了、解析没跟着走**，第三张表一进来就是整批 miss。
     * 传 {@code srg} 得到的才是官方名 → srg 名，正是 {@code desc-srg} 那一格要的东西。
     *
     * <p>表坏了就带码拒，不带着半张表继续加载：半张表会让一部分类翻过去、一部分不翻，症状散在运行期。
     */
    /**
     * 表头第二段（{@code tiny 2 0}）之后的命名空间列表，顺便当校验点。
     *
     * <p>三种坏形态一律带码拒并把实际表头原样贴进诊断：列数不足两个、有空白列名、有重复列名。
     * 这三种都不是「我们不认识这个版本」，而是「这份表说不清自己描述哪两个命名空间」——
     * 静默挑一个会把后面每一步都建立在猜上。
     */
    private static List<String> namespaceList(Path path, String header) {
        String[] cells = header.split("\t", -1);
        boolean tinyV2 = cells.length >= 5 && TINY_HEADER.equals(cells[0]) && TINY_VERSION.equals(cells[1]);
        if (!tinyV2) {
            return List.of();
        }
        List<String> namespaces = new ArrayList<>();
        for (int index = 3; index < cells.length; index++) {
            namespaces.add(cells[index]);
        }
        String problem = namespaces.size() < 2 ? "命名空间少于两个"
                : namespaces.stream().anyMatch(String::isBlank) ? "有空白列名"
                        : new java.util.HashSet<>(namespaces).size() < namespaces.size() ? "有重复列名" : "";
        if (!problem.isEmpty()) {
            throw new ModClassLoader.HostFailureException(HostFailure.refuseLoaderGap(
                    COMPONENT,
                    MOD_MAPPINGS_ABSENT,
                    CLAUSE,
                    "host",
                    "mod 映射表的表头用不了（" + problem + "）：" + path + " 的表头是 "
                            + header.replace('\t', '|') + "，命名空间列表=" + namespaces
                            + "（tiny 2 的头形如 tiny 2 0 源 桥接… 目标：源是第一个、目标是最后一个）"));
        }
        return List.copyOf(namespaces);
    }

    private static HostNameMappings parseTable(Path path, Role role) {
        String namespace = switch (role) {
            case PROJECTION -> INTERMEDIARY;
            case SPELLING -> SRG;
            case MEMBER_OBF -> OBF;
        };
        try {
            return HostNameMappings.fromTinyV2(namespace, path);
        } catch (IOException | RuntimeException unusable) {
            // 拒绝措辞要能让读的人分清「哪一张坏了、按哪种角色解析的」与「这次启动根本没给表」——
            // 两者都是 MOD_MAPPINGS_ABSENT，只靠码分不开。
            throw new ModClassLoader.HostFailureException(HostFailure.refuseLoaderGap(
                    COMPONENT,
                    MOD_MAPPINGS_ABSENT,
                    CLAUSE,
                    "host",
                    "mod 映射表解析失败（角色=" + role.chinese + "，目标命名空间=" + namespace + "）："
                            + path + " → " + unusable));
        }
    }

    /**
     * 投影表按**命名空间对**取（{@code mojmap → intermediary}），不按列序取。
     *
     * <p>为什么必须按对取：真实映射表有三列以上（{@code official / mojmap / intermediary}），
     * {@code fromTinyV2} 取的是「第一列 → 目标列」，于是键是混淆名 {@code acp}；模组字节里的
     * {@code net/minecraft/resources/ResourceKey} 一个都查不中，整份表装上了却一个类都没改。
     * 这条不是理论风险——第十七轮真机就是这样：{@code tables=1 classes=7423}，dump 与输入逐字节相同。
     *
     * <p>只换投影这一路用的表，不动 {@link #requireHeader} 交出的那份：角色判读与「第一列 → 目标列」
     * 的口径由 {@code MappingRoleHeaderTest} 钉着，而投影要的是另一对列。两者是两件事，各用各的。
     *
     * <p>认不出这一对时<b>大声说</b>再退回老口径：退回本身是合法结局（表可能只有两列），
     * 但「按哪一列做键」决定投影对不对，所以它必须是日志里的一等事实，不许静默。
     */
    private static HostNameMappings projectionTable(TableFile file) {
        java.util.Optional<HostNameMappings> pair;
        try {
            pair = HostNameMappings.fromTinyV2AllPairs(file.path()).pair(MOJMAP, INTERMEDIARY);
        } catch (IOException | RuntimeException unreadable) {
            throw new ModClassLoader.HostFailureException(HostFailure.refuseLoaderGap(
                    COMPONENT,
                    MOD_MAPPINGS_ABSENT,
                    CLAUSE,
                    "host",
                    "mod 映射表读不出来（投影视图，期望 " + MOJMAP + " -> " + INTERMEDIARY + "）："
                            + file.path() + " → " + unreadable));
        }
        if (pair.isPresent()) {
            return pair.get();
        }
        System.out.println("mod-mappings.warn direction=source-columns-missing path=" + file.path()
                + " wanted=" + MOJMAP + "->" + INTERMEDIARY
                + " fallback=first-column-to-last-column 这张表里没有同时含 " + MOJMAP + " 与 "
                + INTERMEDIARY + " 的列对；按老口径（第一列做键）继续，"
                + "若投影后模组类名一个都没变，原因就在这里");
        return file.table();
    }

    private static String setting() {
        String property = System.getProperty(SETTING_PROPERTY);
        if (property != null && !property.isBlank()) {
            return property;
        }
        String environment = System.getenv(SETTING_ENVIRONMENT);
        return environment == null ? "" : environment;
    }

    private static void requireReadable(Path path) {
        if (!Files.isReadable(path)) {
            throw new ModClassLoader.HostFailureException(HostFailure.refuseLoaderGap(
                    COMPONENT,
                    MOD_MAPPINGS_ABSENT,
                    CLAUSE,
                    "host",
                    "mod 映射表读不到：" + path + "（不存在或不可读；这个路径由启动命令行给出，我们不去猜别处）"));
        }
    }

    /**
     * 检查表头并回答「这张表描述哪两个命名空间」。
     *
     * <p><b>角色按列数取，不按格位钉死</b>：命名空间列表从 {@code 0} 那一段起到行尾，<b>源 = 第一个、
     * 目标 = 最后一个</b>；中间列（三列表里的 {@code mojmap}）是桥接列，不参与角色判定。
     * 按格位读的代价是实测过的：{@code tiny 2 0 official mojmap intermediary} 的第 4/5 格是
     * {@code official}/{@code mojmap}，于是「源 official → 目标 mojmap」被判成认不出的角色、带码拒，
     * 症状出现在装配期（{@code INTERNAL_DEFECT}，零模组也一样崩），离这里很远。
     *
     * <p><b>这与 {@code MappingNamespaces#officialColumnOf} 是两个判据，不许合并</b>：那边答「这份表能不能
     * 用来把 official 名重写成目标名」（整份重写的入口，只收第一列字面 official 的三列表）；这里答「这份表
     * 描述哪两个命名空间」（投影、拼写、第四跳三种角色共用）。合并就会退回上面那个 bug。
     *
     * <p>为什么只认列序而不自己反转方向：反转要重写整张表（成员描述符是官方写法，反向查会拿错描述符去匹配），
     * 那是第二个产出方，不是消费方该做的事。角色认不出来就带码拒，并在消息里原样贴出表头。
     */
    static TableFile requireHeader(Path path) {
        List<String> lines;
        try {
            lines = Files.readAllLines(path, StandardCharsets.UTF_8);
        } catch (IOException unreadable) {
            throw new ModClassLoader.HostFailureException(HostFailure.refuseLoaderGap(
                    COMPONENT,
                    MOD_MAPPINGS_ABSENT,
                    CLAUSE,
                    "host",
                    "mod 映射表读不出来：" + path + " → " + unreadable));
        }
        String header = lines.isEmpty() ? "" : lines.get(0);
        List<String> namespaces = namespaceList(path, header);
        String source = namespaces.isEmpty() ? "" : namespaces.get(0);
        String target = namespaces.size() < 2 ? "" : namespaces.get(namespaces.size() - 1);
        // 方向读错了会把名字映射成另一套，而那种错启动时不表现——所以只认这三种角色，别的一律拒。
        Optional<Role> role = !source.isEmpty() && !source.equals(target)
                ? (INTERMEDIARY.equals(target) ? Optional.of(Role.PROJECTION)
                        : SRG.equals(target) ? Optional.of(Role.SPELLING)
                                : SRG.equals(source) && OBF.equals(target) ? Optional.of(Role.MEMBER_OBF)
                                        : Optional.empty())
                : Optional.empty();
        if (role.isEmpty()) {
            // 拒绝的措辞要回答三件读的人一定会问的事：这一张、被当成哪种角色、期望的表头是什么。
            throw new ModClassLoader.HostFailureException(HostFailure.refuseLoaderGap(
                    COMPONENT,
                    MOD_MAPPINGS_ABSENT,
                    CLAUSE,
                    "host",
                    "mod 映射表的角色认不出来：" + path + " 的表头是 " + header.replace('\t', '|')
                            + "，解析成 源=" + (source.isEmpty() ? "?" : source)
                            + " 目标=" + (target.isEmpty() ? "?" : target)
                            + "，命名空间列表=" + namespaces
                            + "。我们认三种角色——投影表（目标必须是 " + INTERMEDIARY + "，形如 "
                            + TINY_HEADER + "\t" + TINY_VERSION + "\t0\tmojmap\t" + INTERMEDIARY
                            + " 或 …\t" + SRG + "\t" + INTERMEDIARY + "），拼写表（目标必须是 " + SRG
                            + "，形如 …\tmojmap\t" + SRG + "，只用于 desc-srg 那一格），"
                            + "第四跳表（源必须是 " + SRG + "、目标必须是 " + OBF + "，形如 …\t" + SRG
                            + "\t" + OBF + "，只在前面几跳都没中时用）"));
        }
        return new TableFile(path, role.get(), parseTable(path, role.get()));
    }

    /**
     * AT（access transformer）要用的两张索引：官方类名 → intermediary，SRG 成员名 → intermediary。
     *
     * <p><b>与投影共用同一份表</b>：AT 解析不能自己再读一遍映射表——两份表在两个时刻读，就会在
     * 「这一次用了哪张」上分叉，而这类分叉的症状是「一部分 AT 生效、一部分不生效」。
     *
     * <p>成员只按**名字**索引：SRG 名（{@code m_12345_}/{@code f_12345_}）全工程唯一，
     * 而 AT 文件里的描述符是官方拼写、字节里是 intermediary 拼写，按描述符比要多一跳归一化；
     * 名字唯一时这一跳不带来任何分辨力。
     */
    record SrgBridge(List<HostNameMappings> tables, Map<String, String> methodBySrgName,
            Map<String, String> fieldBySrgName) {

        /**
         * 官方类名（内部名形态）→ intermediary；表里没有就空。
         *
         * <p><b>「有行」不等于「名字变了」</b>：从未被混淆的类（{@code MinecraftServer}、{@code Main}、
         * {@code ClientBrandRetriever} …）在表里有一行，而这一行两侧同名。用「映射结果与原名不同」当存在
         * 判据，会把这批类判成「表里没有」——{@code forge-47.4.28.cfg:220} 的 {@code f_129726_} 就是这么
         * 一直落在 {@code at-skips=1(类)} 里的。存在性只由 {@link HostNameMappings#covers} 回答，
         * 名字取 {@link HostNameMappings#classNameOrSame}（同名行原样返回）。
         */
        java.util.Optional<String> intermediaryClassOf(String officialInternalName) {
            for (HostNameMappings table : tables) {
                if (table.covers(officialInternalName)) {
                    return java.util.Optional.of(table.classNameOrSame(officialInternalName));
                }
            }
            return java.util.Optional.empty();
        }

        /** SRG 方法名 → intermediary 方法名；翻不出来给空串（调用方据此留缺口）。 */
        String methodName(String srgName) {
            return methodBySrgName.getOrDefault(srgName, "");
        }

        /** SRG 字段名 → intermediary 字段名；同上。 */
        String fieldName(String srgName) {
            return fieldBySrgName.getOrDefault(srgName, "");
        }
    }

    /**
     * 一组投影表里的 SRG 成员索引：{@code SRG 名 → intermediary 名}。
     *
     * <p><b>方向按「哪一列是 SRG」判，不假设 name 列一定是 SRG</b>：真实装配里既可能拿到
     * {@code srg → intermediary}（name 是 SRG），也可能拿到 {@code mojmap → srg}（mapped 是 SRG）。
     * 前者是成员名表，后者是拼写表——把后者当成员名表用，等于把成员名投到 SRG，比不投更糟。
     */
    record Members(Map<String, String> methods, Map<String, String> fields, HostNameMappings table) {

        static Members of(List<HostNameMappings> tables) {
            Map<String, String> methods = new HashMap<>();
            Map<String, String> fields = new HashMap<>();
            HostNameMappings srgTable = null;
            for (HostNameMappings table : tables) {
                for (HostNameMappings.MemberEntry entry : table.memberEntries()) {
                    boolean sourceIsSrg = isSrgName(entry.name());
                    boolean targetIsSrg = isSrgName(entry.mappedName());
                    if (!sourceIsSrg || targetIsSrg) {
                        continue;
                    }
                    if (srgTable == null) {
                        srgTable = table;
                    }
                    // 同一张表用 pair() 装出来时 methods 与 fields 指向同一份 map，同一行会出现两次；
                    // 描述符形状是这两类成员的唯一区别（方法带括号），按它落桶才不会互相污染。
                    if (entry.descriptor().startsWith("(")) {
                        methods.putIfAbsent(entry.name() + "|" + entry.descriptor(), entry.mappedName());
                    } else {
                        fields.putIfAbsent(entry.name(), entry.mappedName());
                    }
                }
            }
            return new Members(Map.copyOf(methods), Map.copyOf(fields), srgTable);
        }
    }

    /** 已加载的表可用来解析 AT 时给出索引；本次启动没有表时给空（AT 会据此记缺口，不静默跳过）。 */
    static java.util.Optional<SrgBridge> srgBridge() {
        return loaded().projection().map(projection -> {
            Map<String, String> methods = new java.util.LinkedHashMap<>();
            for (Map.Entry<String, String> entry : projection.srgMethods.entrySet()) {
                methods.putIfAbsent(entry.getKey().substring(0, entry.getKey().indexOf('|')), entry.getValue());
            }
            return new SrgBridge(projection.tables, methods, projection.srgFields);
        });
    }

    // ---- 名字判据 ----

    /** SRG 成员名（{@code m_12345_} / {@code f_12345_}）：全工程唯一，可以按名字查。 */
    private static boolean isSrgName(String name) {
        int length = name.length();
        boolean shaped = length > 4
                && (name.charAt(0) == 'm' || name.charAt(0) == 'f')
                && name.charAt(1) == '_'
                && name.charAt(length - 1) == '_'
                && name.substring(2, length - 1).chars().allMatch(Character::isDigit);
        return shaped;
    }

    /**
     * 这一段字节里第一个**作为类型**出现的官方名原版类（{@code net/minecraft/} 后面不是 {@code class_N}）。
     *
     * <p>只在「没有映射表」时用：判出这份字节是不是拿 mojmap 编译的，决定「原样放行」还是「带码拒」。
     *
     * <p><b>为什么走 {@link ClassRemapper} 而不是在字节里找字符串</b>：Mixin 的 {@code targets = "…"}、
     * 配置里的类名这类**字符串常量**长得和类型名一模一样，但它们不参与类型解析，拿它们当判据会把
     * 按 intermediary 编译的 Fabric 制品也判成「需要投影」。{@link Remapper#map} 只在真正的类型位置被调用
     * （父类、接口、字段/方法描述符、签名、指令里的 owner 与描述符、{@code LDC} 的类常量、句柄），
     * 注解里的字符串不动，所以这条判据只认类型。
     */
    /** 投影产物里仍留在源命名空间的类型（表里有它的类级行）：真缺陷，与「表里本来没有」分开。 */
    private static Optional<String> firstUnprojected(byte[] classBytes, List<HostNameMappings> tables) {
        NameRecorder recorder = NameRecorder.sourceOf(tables);
        ClassReader reader = new ClassReader(classBytes);
        reader.accept(new ClassRemapper(new ClassWriter(0), recorder), ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return recorder.first();
    }

    /** SRG 类名的前缀：这类名字只有 {@code srg → intermediary} 那张表认识，缺表时只能原样留下。 */
    private static final String SRG_CLASS_PREFIX = "net/minecraft/src/";

    /**
     * 模组字节残留门的判据：与 {@link OfficialNames#map} **同一条查找顺序**——先投影表（表序即优先级），
     * 再索引别名表。
     *
     * <p>为什么必须同一份：两处各写一份的后果不对称也不沉默。门说「该换」而投影说「不用换」时，
     * 每一件正常模组都被拒（误杀）；反过来则是残留从门底下漏过去（假绿）。所以这里不复述判据，
     * 只是把投影器正在用的那几张表与那个别名表原样交出去。
     *
     * <p>三态而不布尔：{@code Mapped} 是表里有那一行（必须换），{@code Uncovered} 是「这一类名字我们的表
     * 结构上不覆盖，证据随答复带上」（记缺口、继续），{@code Neither} 与投影无关。把后两种折成「没有映射」
     * 就会把正常名字记成债；折成「有映射」就会误杀。
     */
    private ModByteResidueGate.Naming residueNaming() {
        return new ModByteResidueGate.Naming() {

            @Override
            public ModByteResidueGate.Standing standingOf(String internalName) {
                for (HostNameMappings table : tables) {
                    HostNameMappings.ClassResolution resolution = table.resolveClass(internalName);
                    if (resolution instanceof HostNameMappings.ClassResolution.Mapped mapped) {
                        return new ModByteResidueGate.Standing.Mapped(mapped.target());
                    }
                    // Identity（表里登记为同名：上游从未混淆）与 Absent（这张表没这一行）都继续问下一张，
                    // 与投影器的「第一张给出不同名的表说了算」一致。
                }
                String aliased = aliasOf(internalName);
                if (!aliased.equals(internalName)) {
                    return new ModByteResidueGate.Standing.Mapped(aliased);
                }
                if (internalName.startsWith(SRG_CLASS_PREFIX)) {
                    int classRows = 0;
                    for (HostNameMappings table : tables) {
                        classRows += table.classCount();
                    }
                    return new ModByteResidueGate.Standing.Uncovered(
                            "它长得像 SRG 类名（" + SRG_CLASS_PREFIX + "**），而本次 " + tables.size()
                                    + " 张投影表都没有它的行（合计 " + classRows + " 行），索引别名表 "
                                    + indexAliases.size() + " 行也没有：srg → intermediary 那张表这次没装上");
                }
                return new ModByteResidueGate.Standing.Neither();
            }

            @Override
            public String describe() {
                return ModByteProjection.this.describe();
            }
        };
    }

    private static Optional<String> firstOfficialName(byte[] classBytes) {
        NameRecorder recorder = NameRecorder.officialPrefix();
        ClassReader reader = new ClassReader(classBytes);
        reader.accept(new ClassRemapper(new ClassWriter(0), recorder), ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return recorder.first();
    }

    /**
     * 只记录、不改名：判据用它看这份字节引用了哪些类型。
     *
     * <p>判据由调用方给，而且**必须是查表，不是按包名前缀筛**：
     * intermediary 把 {@code com/mojang/blaze3d/**} 搬进了 {@code net/minecraft/}（{@code class_4587}），
     * 按前缀筛既会漏掉它（症状与「缺类」一模一样，渲染组必撞），
     * 又会把「表里本来没有、就该保留原名」的（{@code net/minecraft/server/MinecraftServer}）
     * 误报成未投影——那会凭空多出两三百条假债。
     */
    private static final class NameRecorder extends Remapper {

        private final java.util.function.Predicate<String> interesting;

        private final java.util.concurrent.atomic.AtomicReference<String> seen =
                new java.util.concurrent.atomic.AtomicReference<>();

        private NameRecorder(java.util.function.Predicate<String> interesting) {
            this.interesting = interesting;
        }

        /** 前缀判据：只给「这次完全没有表、只想给一句人话」的那条路用。 */
        static NameRecorder officialPrefix() {
            return new NameRecorder(name -> name.startsWith(OFFICIAL_PREFIX)
                    && !name.startsWith(INTERMEDIARY_PREFIX));
        }

        /** 查表判据：名字是某张表的**源侧**（本应被换掉）。 */
        static NameRecorder sourceOf(List<HostNameMappings> tables) {
            return new NameRecorder(name -> isSourceName(tables, name));
        }

        @Override
        public String map(String internalName) {
            if (interesting.test(internalName)) {
                seen.compareAndSet(null, internalName);
            }
            return internalName;
        }

        Optional<String> first() {
            return Optional.ofNullable(seen.get());
        }
    }

    /**
     * 这个名字是不是某张表的源侧名字（表里有它的类级行）。
     *
     * <p>与 {@link SrgBridge#intermediaryClassOf} 同一条判据：**「有行」只由
     * {@link HostNameMappings#covers} 回答**。两边同名的那一行（从未混淆的类）是投影完成的形态，
     * 不是「漏投影」——按「名字没变」判，这些类会被记成 {@code MOD_CLASS_NOT_PROJECTED}，
     * 而玩家看到的那句话会把我们自己的视野缺口算到模组头上。
     */
    private static boolean aliasMapsOursIsEmpty() {
        return indexAliases.isEmpty();
    }

    private static boolean isSourceName(List<HostNameMappings> tables, String internalName) {
        if (aliasMaps(internalName)) {
            return true;
        }
        for (HostNameMappings table : tables) {
            if (table.covers(internalName)) {
                return true;
            }
        }
        return false;
    }

    /** 官方名 → intermediary 的重命名规则：类按表、成员先按（owner, 名, 描述符）、再按 SRG 名。 */
    private static final class OfficialNames extends Remapper {

        private final List<HostNameMappings> tables;

        private final Map<String, String> srgMethods;

        private final Map<String, String> srgFields;

        /** 已经报过「查表没中」的 SRG 成员名：一行一个，不刷屏。 */
        private final java.util.Set<String> srgMissesReported = java.util.concurrent.ConcurrentHashMap.newKeySet();

        /** 已经报过「查表命中」的 SRG 成员名：一行一个，写明按哪一侧描述符命中。 */
        private final java.util.Set<String> srgHitsReported = java.util.concurrent.ConcurrentHashMap.newKeySet();

        private final HostNameMappings srgTable;

        /** 拼写表（{@code 源 → srg}）：srg 投影表缺这条类级行时，用它补 srg 拼写。 */
        private final HostNameMappings spellingTable;

        /** 第四跳表（{@code srg → obf}）：只在前面几跳全都没中时才查，见 mapMethodName 的顺序说明。 */
        private final HostNameMappings memberObf;

        /** 这次投影属于哪个制品：缺口行要能指回制品，否则「谁的成员没投过去」只能靠日志顺序猜。 */
        private final String modId;

        /**
         * 把描述符里的类名换成 srg 拼写的映射器：先按 mojmap→intermediary 表翻一格，再用 srg 表的逆映射翻到 srg。
         * L3 把成员行描述符写回源（srg）命名空间之后，查值必须能到这个命名空间，否则新表上必然 0 命中。
         */
        private final Remapper srgDescriptorMapper = new Remapper() {
            @Override
            public String map(String internalName) {
                return srgTypeOf(internalName);
            }
        };

        /**
         * 字符串常量里的成员名也走同一条投影。
         *
         * <p>模组用 {@code ObfuscationReflectionHelper.findField(clazz, "f_79109_")} 这类写法拿成员：名字是
         * <b>字符串常量</b>，字节投影只看类型位置、改不到它。不覆写 {@code mapValue} 时类 javadoc 那句
         * 「字符串常量里的成员名也走同一条投影」在代码里就是不成立的。
         *
         * <p><b>只动形状对且查得到的</b>：{@code f_}/{@code m_} 前缀且表里有这一条才改写，其余字符串字面量
         * 原样返回——把普通字符串常量当成员名改写，比不改更糟。
         */
        @Override
        public Object mapValue(Object value) {
            if (value instanceof String text && SrgMemberNames.looksLikeSrgMember(text)) {
                String mapped = text.charAt(0) == 'm' ? srgMethods.get(text) : srgFields.get(text);
                if (mapped != null && !mapped.isEmpty()) {
                    return mapped;
                }
            }
            return super.mapValue(value);
        }

        private OfficialNames(List<HostNameMappings> tables, Map<String, String> srgMethods,
                Map<String, String> srgFields, HostNameMappings srgTable, HostNameMappings spellingTable,
                HostNameMappings memberObf, String modId) {
            this.tables = tables;
            this.srgMethods = srgMethods;
            this.srgFields = srgFields;
            this.srgTable = srgTable;
            this.spellingTable = spellingTable;
            this.memberObf = memberObf;
            this.modId = modId;
        }

        /**
         * 一个内部名 → srg 拼写；翻不出来就原样返回（查不中会被 miss 那行如实记下）。
         *
         * <p>三格，按确定性排序：
         * <ol>
         *   <li><b>拼写表（官方名 → srg）先试</b>。ASM 交给 {@code mapMethodName} 的描述符是*源*命名空间
         *       ——模组字节里的官方名（真机 miss 行：{@code desc=()Lnet/minecraft/resources/ResourceLocation;}），
         *       而派生 srg 表的成员行按 tiny v2 约定把描述符写在命名空间 0（srg）那一侧
         *       （同一成员在表里是 {@code ()Lnet/minecraft/src/C_2960_;}）。差的就是这一步；</li>
         *   <li>没有拼写表时走两跳：官方名 → intermediary（投影表正向）→ srg（srg 表逆向）；</li>
         *   <li>入参本来就是 intermediary（第二遍重映射或已投过的字节）：srg 表直接逆映射。</li>
         * </ol>
         */
        private String srgTypeOf(String internalName) {
            if (spellingTable != null) {
                String spelled = spellingTable.classNameOrSame(internalName);
                if (!spelled.equals(internalName)) {
                    return spelled;
                }
            }
            if (srgTable == null) {
                return internalName;
            }
            for (HostNameMappings table : tables) {
                String intermediary = table.classNameOrSame(internalName);
                if (!intermediary.equals(internalName)) {
                    String srg = srgTable.sourceClassNameOrSame(intermediary);
                    if (!srg.equals(intermediary)) {
                        return srg;
                    }
                }
            }
            String direct = srgTable.sourceClassNameOrSame(internalName);
            return direct.equals(internalName) ? internalName : direct;
        }

        @Override
        public String map(String internalName) {
            for (HostNameMappings table : tables) {
                String mapped = table.classNameOrSame(internalName);
                if (!mapped.equals(internalName)) {
                    return mapped;
                }
            }
            // 覆盖语义：-D 给的表先查，查不到才落到索引别名表。
            return aliasOf(internalName);
        }

        @Override
        public String mapMethodName(String owner, String name, String descriptor) {
            if (name.startsWith("<") || name.startsWith("lambda$")) {
                // 构造器与合成 lambda 体本来就不被映射：它们不存在于任何映射表里。
                return name;
            }
            for (HostNameMappings table : tables) {
                Optional<String> mapped = table.mappedMember(owner, name, descriptor, HostNameMappings.MemberKind.METHOD);
                if (mapped.isPresent()) {
                    return mapped.get();
                }
            }
            // SRG 表的描述符是 **intermediary 形态**（真机一行：{@code 	m	(…)Lnet/minecraft/class_3542$class_7292;	m_216439_	method_28140}），
            // 而模组字节码里的描述符是它自己编译时的形态（mojmap）。只按原描述符查，键的命名空间对不上，
            // 于是「表里有、运行期没有」——类名翻过去了、成员名留在 SRG。所以两种形态都试。
            String direct = srgMethods.get(name + "|" + descriptor);
            if (direct != null) {
                reportSrgMemberHit(name, owner, descriptor, "as-is");
                return direct;
            }
            // 第二格：描述符换成 **srg 拼写**。L3 把成员行描述符写回源（srg）命名空间之后，这一格才是正解；
            // 只归一化到 intermediary 那一格时新表上必然 0 命中（真机：hit 从 26 掉到 2）。
            String asSrg = srgDescriptorMapper.mapMethodDesc(descriptor);
            if (!asSrg.equals(descriptor)) {
                String bySrg = srgMethods.get(name + "|" + asSrg);
                if (bySrg != null) {
                    reportSrgMemberHit(name, owner, descriptor, "desc-srg");
                    return bySrg;
                }
            }
            // 第三格：旧表（成员行描述符是 intermediary 拼写）的兜底。新表上它必然 0 命中，留着不收费。
            String asIntermediary = mapMethodDesc(descriptor);
            if (!asIntermediary.equals(descriptor)) {
                String byRemapped = srgMethods.get(name + "|" + asIntermediary);
                if (byRemapped != null) {
                    reportSrgMemberHit(name, owner, descriptor, "desc-intermediary");
                    return byRemapped;
                }
            }
            // 第四跳（srg -> obf）：前面三跳问的都是「这个成员在 intermediary 里叫什么」，而有一批成员上游
            // 从来没给 intermediary 名——它在客户端类里就叫 a/b。这一跳只在上面全都没中之后走：顺序写死三跳在前，
            // 因为把「有 intermediary 名」的成员翻成混淆名会打到同签名的另一条成员上：不报错、只走错分支。
            if (memberObf != null) {
                Optional<String> byObf = memberObf.mappedMember(
                        srgTypeOf(owner), name, asSrg, HostNameMappings.MemberKind.METHOD);
                if (byObf.isPresent()) {
                    reportSrgMemberHit(name, owner, descriptor, "member-obf");
                    return byObf.get();
                }
            }
            reportSrgMemberMiss(name, owner, descriptor, asSrg, asIntermediary);
            return name;
        }

        /**
         * SRG 成员翻过去了也要印一行，写明**按哪一侧的描述符命中**：派生表只给了 intermediary 侧描述符，
         * 所以命中通常是「我们归一化了入参」而不是「入参本来就对」。这一格不能静默——
         * 否则「表坏了但我们恰好对上」与「表好了」在日志上分不开。一行一个名字，不刷屏。
         */
        private void reportSrgMemberHit(String name, String owner, String descriptor, String matchedBy) {
            if (!srgHitsReported.add(name)) {
                return;
            }
            System.out.println("srg-member hit name=" + name
                    + " owner=" + owner
                    + " desc=" + descriptor
                    + " matched-by=" + matchedBy);
        }

        /**
         * SRG 形态的名字（{@code m_\d+_}）没翻过去时印一行：**把我们查表用的键原样打出来**，
         * 才有办法分辨「表里没有这条」与「我们查的键命名空间不对」——这两种在运行期长得一模一样
         * （都是 NoSuchMethodError）。每个名字只印一次，不刷屏。
         */
        private void reportSrgMemberMiss(
                String name, String owner, String descriptor, String asSrg, String asIntermediary) {
            if (!name.startsWith("m_") || !name.endsWith("_")) {
                return;
            }
            if (!srgMissesReported.add(name)) {
                return;
            }
            long sameName = srgMethods.keySet().stream().filter(key -> key.startsWith(name + "|")).count();
            System.out.println("srg-member miss name=" + name
                    + " owner=" + owner
                    + " desc=" + descriptor
                    + " desc-srg=" + asSrg
                    + " desc-intermediary=" + asIntermediary
                    + " stage=" + missStage(owner, asSrg, sameName)
                    + " blame=" + missBlame(owner, asSrg, sameName)
                    + " hops=4 member-obf=" + (memberObf == null ? "absent" : "miss")
                    + " tables=" + tables.size()
                    + " table-rows-with-this-name=" + sameName);
            // 同一件事也要进台账：日志会被刷掉，缺口行会进启动摘要的「本次放弃了什么」。
            // 只在**归我方**（表里有这个名字的行、或描述符没拼成 srg）时记债；
            // 上游从未给它起名（coverage-cap）记一行说明即可，不许把它算成我们的债（那是性质翻转）。
            if (!"coverage-cap".equals(missBlame(owner, asSrg, sameName))) {
                ModByteProjection.recordSrgGap(owner + "#" + name + descriptor,
                        "host-gap code=" + SRG_PROJECTION_UNAVAILABLE + " mod=" + modId
                        + " member=" + owner + "#" + name + descriptor
                        + " detail=SRG 方法名没翻过去（stage=" + missStage(owner, asSrg, sameName)
                        + "，同名行 " + sameName + " 条，本次装了 " + tables.size() + " 张投影表）："
                        + "运行期链接会 NoSuchMethodError —— 这是我们这一侧的成员表/描述符缺口");
            }
        }

        /**
         * 断在哪一步，三档（L3 的四桶表 + 2026-11-30 的更正定的口径）：
         * <ul>
         *   <li>{@code desc-not-spelled-srg} —— 描述符第一跳没动（srg 拼写里仍是原类名）：**我们的归一化债**；</li>
         *   <li>{@code member-not-named-upstream} —— 这个名字在表里一行都没有：**上游从未给它起名**（覆盖天花板）。
         *       它**不影响运行**——模组字节用的是官方名/SRG 名，第一跳就翻掉了；记进「债」会让报表长期挂一个
         *       永远还不上的数；</li>
         *   <li>{@code member-lost-by-us} —— 表里**有**这个名字的行，却没有一条描述符对得上：那是我们的 join 丢了
         *       该成员，**真 bug**。实测当前为 0（L3 按 {@code (类, 混淆名, 描述符)} 对账：唯一对唯一 68666、
         *       表里没这个键 27946、同键多条 0），留这一档是为了将来真出问题时能被抓住，而不是与上一档混成一片。</li>
         * </ul>
         *
         * <p>分开的理由：把「上游的天花板」记成「我们的失误」是性质翻转，反过来把我们的 bug 记成上游缺口更糟。
         * 两档的处置完全不同，而它们在运行期表现得一模一样（都是 {@code NoSuchMethodError}）。
         */
        private static String missStage(String owner, String asSrg, long sameName) {
            String spelled = owner.replace('.', '/');
            if (asSrg.contains(spelled)) {
                return "desc-not-spelled-srg";
            }
            return sameName == 0 ? "member-not-named-upstream" : "member-lost-by-us";
        }

        /**
         * 归因：归一化与 join 丢成员是我们的；上游从未起名的算覆盖天花板（{@code coverage-cap}），
         * **不进「我方债」**——那一档的目标不是归零，而是「知道它在哪」。
         */
        private static String missBlame(String owner, String asSrg, long sameName) {
            String spelled = owner.replace('.', '/');
            if (asSrg.contains(spelled)) {
                return "ours";
            }
            return sameName == 0 ? "coverage-cap" : "ours";
        }

        @Override
        public String mapFieldName(String owner, String name, String descriptor) {
            for (HostNameMappings table : tables) {
                Optional<String> mapped = table.mappedMember(owner, name, descriptor, HostNameMappings.MemberKind.FIELD);
                if (mapped.isPresent()) {
                    return mapped.get();
                }
            }
            String mapped = srgFields.get(name);
            if (mapped != null) {
                reportSrgFieldHit(name, owner, descriptor);
                return mapped;
            }
            // 字段此前是**完全静默**的那一半：查不到就把 SRG 名原样留下，链接期才以 NoSuchFieldError 现形，
            // 报错还指着模组。留下原名的唯一合法前提是「它本来就不是 SRG 名」，所以这里只对这种形态出声。
            reportSrgFieldMiss(name, owner, descriptor);
            return name;
        }

        /** 命中也印一行，并写明是「按名命中」：SRG 名字段在字节码里没有描述符可对，别让人以为是精确匹配。 */
        private void reportSrgFieldHit(String name, String owner, String descriptor) {
            if (!srgHitsReported.add("field|" + name)) {
                return;
            }
            System.out.println("srg-member hit kind=field name=" + name + " owner=" + owner
                    + " desc=" + descriptor + " matched-by=name");
        }

        /**
         * SRG 形状的字段名没翻过去：**这一条不许静默**。
         *
         * <p>它和方法的 miss 行同一口径：把查表用的键、表里有几行同名、装了几张表原样打出来，
         * 再记一条宿主缺口进启动摘要——静默保留 SRG 名的直接后果是运行期 {@code NoSuchFieldError}，
         * 而那个报错指向模组，比拒绝更难查。
         */
        private void reportSrgFieldMiss(String name, String owner, String descriptor) {
            if (!isSrgName(name) || name.startsWith("m_")) {
                return;
            }
            if (!srgMissesReported.add("field|" + name)) {
                return;
            }
            long sameName = srgFields.containsKey(name) ? 1 : 0;
            System.out.println("srg-member miss kind=field name=" + name + " owner=" + owner
                    + " desc=" + descriptor + " stage=" + (sameName == 0 ? "member-not-named-upstream" : "ours")
                    + " blame=" + (sameName == 0 ? "coverage-cap" : "ours")
                    + " tables=" + tables.size() + " table-rows-with-this-name=" + sameName);
            ModByteProjection.recordSrgGap(owner + "#" + name + ":" + descriptor,
                    "host-gap code=" + SRG_PROJECTION_UNAVAILABLE + " mod=" + modId
                    + " member=" + owner + "#" + name + ":" + descriptor
                    + " detail=SRG 字段名在成员表里没有对应行，投影后仍是 " + name
                    + "（运行期链接会 NoSuchFieldError；本次装了 " + tables.size() + " 张投影表）"
                    + " —— 这是我们这一侧的成员表缺口，不是模组写错");
        }

        @Override
        public String mapRecordComponentName(String owner, String name, String descriptor) {
            return mapFieldName(owner, name, descriptor);
        }

        @Override
        public String mapInvokeDynamicMethodName(String name, String descriptor) {
            // 这里的名字是函数式接口的方法名（{@code apply} / {@code run} / {@code makeConcatWithConstants}），
            // 属于接口本身，不归原版映射表管。
            return name;
        }

        @Override
        public String mapModuleName(String name) {
            return name;
        }
    }
}
