package dev.unimute.host;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Access Transformer（{@code META-INF/accesstransformer.cfg}）：把模组声明的可见性放宽**真的应用到宿主侧原版类**。
 *
 * <h2>为什么这是机制级的债</h2>
 *
 * <p>Forge 生态里模组**假设** AT 已经生效：它声明 {@code public net.minecraft.client.gui.Font m_92863_}，
 * 然后直接 {@code getfield}。我们不应用 AT，运行期就是
 * {@code IllegalAccessError: tried to access private field net.minecraft.class_7706.field_40200}——
 * **报错指向模组，真相是我们少做了一步**。所以「解析不到」必须留痕（{@link #UNRESOLVED}）。
 *
 * <h2>命名是混的</h2>
 *
 * <p>真机原文（create 的 {@code accesstransformer.cfg}）：
 * <pre>
 * public net.minecraft.client.gui.Font m_92863_(Lnet/minecraft/resources/ResourceLocation;)… # getFontSet
 * public net.minecraft.client.gui.screens.TitleScreen f_96729_ # panorama
 * </pre>
 * 类名是**官方拼写**、成员名是 **SRG**。所以解析时翻两次：官方类名 → intermediary（投影表正向），
 * SRG 成员名 → intermediary（srg 表；SRG 名全工程唯一，这是名字级查找成立的依据）。
 * **翻译在装配期做完**，运行期 {@link #apply} 只做一次名字比对——热路径上不再查表。
 *
 * <h2>来源有两处，缺一处就会漏规则</h2>
 *
 * <p>① 制品自己的 {@code META-INF/accesstransformer.cfg}（含 JiJ 嵌套 jar 各自一份）。
 * ② **我们随加载器发布的 Forge widening 集**（{@code dev/unimute/host/at/}，见 {@link #BUNDLED_INDEX}）。
 *
 * <p>模组不仅假设自己的 AT 生效，还假设 Forge 那 468 条 widening 已经生效：真机上
 * {@code com.tterrag.registrate.AbstractRegistrate} 直接 {@code getfield} {@code CreativeModeTabs} 的私有字段，
 * 而那条在 **Forge 的 AT** 里，不在 create 自己的 39 条里。只读制品 AT 会继续报同一个错、症状一模一样。
 *
 * <p>为什么 ② 是我们的数据资产而不是运行期读上游 jar：那批 widening 定义的是我们对外声称实现的 API 面
 * （我们答 {@code forge 47.4.28}），必须跟着我们自己的版本走；而玩家机器上不一定有
 * {@code forge-*-universal.jar}（我们不是 Forge 环境）。所以生成时读一次、把来源与 jar sha 写进文件头，
 * 运行期只从 classpath 读自己那份。
 *
 * <h2>作用面</h2>
 *
 * <p>只作用于**宿主侧原版类**。模组自己的类不经过这里：AT 放宽的是原版的可见性。
 */
final class AccessTransformers {

    /** AT 目标解析不到：写明哪件制品、哪一行原文、断在哪一跳。 */
    static final String UNRESOLVED = dev.unimute.failure.CapabilityGapCodes.Code.ACCESS_TRANSFORMER_UNRESOLVED.code();

    /**
     * 随加载器发布的那份 widening 集没读到（资源不在 classpath 上、或它点名的文件不在）。
     *
     * <p>这一条必须响亮：症状是「AT 机制全对、规则也应用了，但只有模组自己那几十条」，
     * 在日志里与「我们没实现 AT」长得一样。真机实测过一次：入口 jar 只打 {@code build/classes}、
     * 没打 {@code build/resources}，于是 457 条 Forge widening 一条都没进来。
     */
    static final String SOURCE_MISSING =
            dev.unimute.failure.CapabilityGapCodes.Code.ACCESS_TRANSFORMER_SOURCE_MISSING.code();

    /** 配置文件在制品里的位置（JiJ 嵌套 jar 各自同名的一份也算）。 */
    private static final String CONFIG = "META-INF/accesstransformer.cfg";

    /** 随加载器发布的 AT 清单（{@code src/main/resources/} 下的资源）：一行一个文件名，{@code #} 开头是注释。 */
    private static final String BUNDLED_INDEX = "dev/unimute/host/at/index.txt";

    /** 那份清单里的文件名相对这个目录。 */
    private static final String BUNDLED_DIR = "dev/unimute/host/at/";

    private static final String NESTED_PREFIX = "META-INF/jarjar/";

    private static final String JAR_SUFFIX = ".jar";

    /**
     * 已翻译到 intermediary 的一条规则：成员名也是 intermediary（整类规则时 {@code member} 为空）。
     *
     * <p><b>包内可见</b>是为了让用例能直接喂规则表：这张表在装配期由 {@link #parse} 产出，而要钉住
     * 「收窄型规则命中同名重载」那一行，必须能让 {@link #apply} 拿到同样形状的规则（成员名已是 intermediary、
     * {@code descriptor} 为空——这正是我们现在的形态）。
     *
     * @param access 归一后的可见性：{@code public}/{@code protected}/{@code private}/{@code default}
     * @param finalMode {@code -} 去 final、{@code +} 加 final、空串表示不动 final
     */
    record Rule(String member, String descriptor, boolean method, String access, String finalMode, String raw) {}

    /** intermediary 类名 → 该类上的规则（文件顺序）。 */
    private final Map<String, List<Rule>> byClass;

    /** 被改写的 {@code InnerClasses} 条目数：自证用（改的是「引用方那张表」，不是目标类自己的 access）。 */
    private final java.util.concurrent.atomic.AtomicInteger innerEntries =
            new java.util.concurrent.atomic.AtomicInteger();

    /** 被加宽的嵌套类名（规则表里带 {@code $} 的那些）：{@link #needsTransform} 用它做字节预筛。 */
    private final List<String> innerTargets;

    /** 被跳过的类级规则数 / 成员级规则数：只用于自证，不参与判定。 */
    private final int skippedClass;

    private final int skippedMember;

    private final List<String> sources;

    /** 随加载器发布的那份资产读到了几个文件、几条规则；模组那侧同理。分开报才看得出「少了哪一类」。 */
    private final int bundledFiles;

    private final int bundledRules;

    private final int modFiles;

    private final int modRules;

    private AccessTransformers(Map<String, List<Rule>> byClass, List<String> sources, int bundledFiles,
            int bundledRules, int modFiles, int modRules, int skippedClass, int skippedMember) {
        this.byClass = byClass;
        this.sources = List.copyOf(sources);
        this.bundledFiles = bundledFiles;
        this.bundledRules = bundledRules;
        this.modFiles = modFiles;
        this.modRules = modRules;
        this.skippedClass = skippedClass;
        this.skippedMember = skippedMember;
        List<String> nested = new ArrayList<>();
        for (String name : byClass.keySet()) {
            if (name.indexOf('$') >= 0) {
                nested.add(name);
            }
        }
        nested.sort(java.util.Comparator.naturalOrder());
        this.innerTargets = List.copyOf(nested);
    }

    /**
     * 规则表已经在 intermediary 名上时的入口：{@link #apply} 拿到的是同一张表的同一形状。
     *
     * <p>存在的理由是那条证据线**必须能被钉住**：收窄形态（{@code private}/{@code protected}/{@code default}）
     * 按名字匹配到同名重载时，我们把它们一起改了可见性——这是一条只有加载期才看得见的事实，
     * 而 {@link #parse} 那条路要先有映射表才能产出规则（测试里没有那张表），于是这一行在用例里永远验不到。
     * 同一个 {@link #apply}、同一种 {@link Rule}，只是规则从别处来。
     */
    static AccessTransformers ofIntermediaryRules(Map<String, List<Rule>> byClass) {
        return new AccessTransformers(byClass, List.of("<in-memory>"), 0, 0, 0,
                byClass.values().stream().mapToInt(List::size).sum(), 0, 0);
    }

    /**
     * 收窄型规则命中同名重载的次数：一次运行里「我们把不该动的成员也改了可见性」的处数。
     *
     * <p>为什么要计数而不是只打日志：这一档不崩、不少类、{@code widened} 照样涨，唯一症状是某个重载
     * 突然对模组不可见（{@code IllegalAccessError} 指向模组）。装配行里没有这个数时，只能靠人翻日志。
     */
    private final java.util.concurrent.atomic.AtomicInteger narrowingImprecise =
            new java.util.concurrent.atomic.AtomicInteger();

    int narrowingImpreciseCount() {
        return narrowingImprecise.get();
    }

    /**
     * 被跳过的规则数（类定位不到 / 成员翻译不到），生成时随自证行一起印出来。
     *
     * <p>为什么必须有这两个数：AT「一条规则都没落地」的唯一症状是产出的 jar 里那几个类型仍然窄，
     * 而那种 jar 在 javac 眼里完全正常——上一轮就是这样隔了整整一轮才被发现。把跳过数印出来，
     * 「rules=456 widened=0 at-skips=456」当场就能看出是整批跳，而不是零散缺口。
     */
    int skippedClassRules() {
        return skippedClass;
    }

    /** 成员翻译不到的规则数（见 {@link #skippedClassRules()}）。 */
    int skippedMemberRules() {
        return skippedMember;
    }

    /**
     * 收集这些制品（含 JiJ 嵌套 jar）里的 AT 声明，加上我们随加载器发布的那份 widening 集，
     * 一起翻译到 intermediary。
     *
     * @param jars 制品路径
     * @return 声明表；一件都没有时是一张空表（{@link #summary()} 会把「0 条」与「读过几处」一起报出来）
     */
    static AccessTransformers parse(List<Path> jars) {
        return parse(jars, null);
    }

    /**
     * 与 {@link #parse(List)} 同一件事，但 widening 集可以从**文件**读（构建期的加宽视图就是这样用的）。
     *
     * <p>为什么需要这条：构建期 `atgen` 那个 source set 只编代码、不带 {@code src/main/resources}，
     * classpath 上就没有 AT 资产，于是整批规则一条都不命中——产出的 jar 与源 jar 逐字节相同，
     * 而它看起来完全正常（条目数、类数都对，只有 {@code widened=0}）。构建期显式给文件路径，
     * 「从哪儿读」就不依赖 classpath 的打包形状。
     *
     * @param bundledAt 显式 AT 文件；{@code null} 时从 classpath 资源读（运行期路径）
     */
    static AccessTransformers parse(List<Path> jars, Path bundledAt) {
        Map<String, List<Rule>> byClass = new LinkedHashMap<>();
        List<String> sources = new ArrayList<>();
        int[] modRules = {0};
        int[] skipped = {0, 0};
        for (Path jar : jars) {
            readConfig(jar, byClass, sources, modRules, skipped);
        }
        int modFiles = sources.size();
        int[] bundledRules = {0};
        if (bundledAt != null) {
            readBundledFile(bundledAt, byClass, sources, bundledRules, skipped);
        } else {
            readBundled(byClass, sources, bundledRules, modRules[0], skipped);
        }
        return new AccessTransformers(byClass, sources, sources.size() - modFiles, bundledRules[0], modFiles,
                modRules[0], skipped[0], skipped[1]);
    }

    /**
     * 读我们自己的那份 widening 集（classpath 资源，不碰玩家磁盘上的上游 jar）。
     *
     * <p>缺清单是**能力缺口**而不是正常形态：那批 widening 是 API 面的一部分，缺了它模组会在运行期
     * {@code IllegalAccessError}，而报错指向模组。所以这里记 {@link #SOURCE_MISSING} 而不是静默返回。
     *
     * <p>清单（{@code index.txt}）同时是**读取入口**与**校验清单**：它是唯一知道「这一版带哪几份 cfg」的地方，
     * 所以不枚举目录（jar 里的目录枚举在两只加载器之间不通），也不把文件名写死在代码里（写死就成第二份真值）。
     */
    private static void readBundled(Map<String, List<Rule>> byClass, List<String> sources, int[] bundledRules,
            int modRules, int[] skipped) {
        ClassLoader loader = AccessTransformers.class.getClassLoader();
        byte[] index;
        try (InputStream input = loader.getResourceAsStream(BUNDLED_INDEX)) {
            if (input == null) {
                HostBridge.recordGap(SOURCE_MISSING, "at-asset-" + BUNDLED_INDEX, "随加载器发布的 Forge AT 数据资产没读到（" + BUNDLED_INDEX
                        + "，加载器 " + loader + "）：本次 AT 只剩模组自己声明的 " + modRules
                        + " 条，Forge 面 widening（457 条）不会生效——那批模组会 IllegalAccessError，而报错指向模组",
                        HostBridge.ATTRIBUTION_OURS);
                return;
            }
            index = input.readAllBytes();
        } catch (IOException unreadable) {
            throw new IllegalStateException("AT 清单读不出来（classpath 资源）：" + BUNDLED_INDEX + " → " + unreadable,
                    unreadable);
        }
        for (String line : new String(index, StandardCharsets.UTF_8).lines().toList()) {
            String name = strip(line);
            if (name.isEmpty()) {
                continue;
            }
            String resource = BUNDLED_DIR + name;
            byte[] content;
            try (InputStream input = loader.getResourceAsStream(resource)) {
                if (input == null) {
                    HostBridge.recordGap(SOURCE_MISSING, resource, "AT 清单点名的文件不在 classpath 上：" + resource
                            + "（清单在，文件缺——入口 jar 只打了 classes、漏了 resources 就是这个形状）",
                            HostBridge.ATTRIBUTION_OURS);
                    continue;
                }
                content = input.readAllBytes();
            } catch (IOException unreadable) {
                throw new IllegalStateException("AT 文件读不出来（classpath 资源）：" + resource + " → " + unreadable,
                        unreadable);
            }
            parseLines(content, "classpath!" + resource, byClass, sources, bundledRules, skipped);
        }
    }

    /**
     * 从文件读 widening 集：构建期用这条（{@code atgen} 的 classpath 上没有 resources）。
     *
     * <p>读不到就抛，不记缺口——构建期没有「带着缺口继续」这回事：少读一份 AT，产出的加宽视图就是窄的，
     * 而窄的视图在 javac 眼里完全正常。
     */
    private static void readBundledFile(Path bundledAt, Map<String, List<Rule>> byClass, List<String> sources,
            int[] bundledRules, int[] skipped) {
        if (!Files.isRegularFile(bundledAt)) {
            throw new IllegalStateException("AT 资产不存在：" + bundledAt
                    + "（构建期的加宽视图必须显式指向那份 cfg，不做「找不到就当作没有」）");
        }
        byte[] content;
        try {
            content = Files.readAllBytes(bundledAt);
        } catch (IOException unreadable) {
            throw new IllegalStateException("AT 资产读不出来：" + bundledAt + " → " + unreadable, unreadable);
        }
        parseLines(content, bundledAt.toString(), byClass, sources, bundledRules, skipped);
    }

    private static void readConfig(Path jar, Map<String, List<Rule>> byClass, List<String> sources, int[] modRules,
            int[] skipped) {
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            if (zip.getEntry(CONFIG) != null) {
                parseLines(readAll(zip, CONFIG), jar.getFileName() + "!" + CONFIG, byClass, sources, modRules, skipped);
            }
            for (String name : zipNames(zip)) {
                if (name.startsWith(NESTED_PREFIX) && name.endsWith(JAR_SUFFIX)) {
                    readNested(jar, zip, name, byClass, sources, modRules, skipped);
                }
            }
        } catch (IOException unreadable) {
            throw new IllegalStateException("制品读不出来（AT 解析）：" + jar + " → " + unreadable, unreadable);
        }
    }

    /** JiJ 嵌套 jar 里自己的 AT：嵌套要按 ZipFile 打开，先落临时文件（ZipInputStream 不支持整包枚举）。 */
    private static void readNested(Path jar, ZipFile zip, String entry, Map<String, List<Rule>> byClass,
            List<String> sources, int[] modRules, int[] skipped) {
        Path temp;
        try {
            temp = Files.createTempFile("unimute-at-", ".jar");
            temp.toFile().deleteOnExit();
            Files.write(temp, readAll(zip, entry));
        } catch (IOException failed) {
            throw new IllegalStateException("嵌套制品落盘失败（AT）：" + jar + "!" + entry, failed);
        }
        try (ZipFile inner = new ZipFile(temp.toFile())) {
            if (inner.getEntry(CONFIG) != null) {
                parseLines(readAll(inner, CONFIG), jar.getFileName() + "!" + entry + "!" + CONFIG, byClass, sources,
                        modRules, skipped);
            }
        } catch (IOException unreadable) {
            throw new IllegalStateException("嵌套制品解析失败（AT）：" + jar + "!" + entry, unreadable);
        }
    }

    private static List<String> zipNames(ZipFile zip) {
        List<String> names = new ArrayList<>();
        var entries = zip.entries();
        while (entries.hasMoreElements()) {
            names.add(entries.nextElement().getName());
        }
        return names;
    }

    private static byte[] readAll(ZipFile zip, String name) throws IOException {
        ZipEntry entry = zip.getEntry(name);
        try (InputStream input = zip.getInputStream(entry)) {
            return input.readAllBytes();
        }
    }

    private static void parseLines(byte[] content, String source, Map<String, List<Rule>> byClass,
            List<String> sources, int[] rules, int[] skipped) {
        sources.add(source);
        Optional<ModByteProjection.SrgBridge> bridge = ModByteProjection.srgBridge();
        for (String line : new String(content, StandardCharsets.UTF_8).split("\n")) {
            String stripped = strip(line);
            if (stripped.isEmpty()) {
                continue;
            }
            String[] parts = stripped.split("\\s+");
            if (parts.length < 2) {
                HostBridge.recordGap(UNRESOLVED, source, "AT 行语法不认识（来自 " + source + "）：" + stripped,
                        HostBridge.ATTRIBUTION_OURS);
                continue;
            }
            String access = parts[0];
            String officialClass = parts[1].replace('.', '/');
            Optional<String> intermediaryClass = bridge.flatMap(index -> index.intermediaryClassOf(officialClass));
            if (intermediaryClass.isEmpty()) {
                skipped[0]++;
                HostBridge.recordGap(UNRESOLVED, officialClass, "AT 目标类定位不到：" + stripped + "（来自 " + source
                        + "，官方类名 " + officialClass + "；" + (bridge.isEmpty()
                                ? "本次启动没有映射表" : "投影表里没有这一行") + "）",
                        HostBridge.ATTRIBUTION_OURS);
                continue;
            }
            String target = intermediaryClass.get();
            Optional<Rule> ruled = ruleOf(parts.length >= 3 ? parts[2] : "", access, stripped, bridge.get(), skipped);
            ruled.ifPresent(rule -> {
                byClass.computeIfAbsent(target, unused -> new ArrayList<>()).add(rule);
                rules[0]++;
            });
        }
    }

    /** {@code #} 之后是注释（真机那份文件每行都带一句原文注释）。 */
    private static String strip(String line) {
        int hash = line.indexOf('#');
        String head = hash < 0 ? line : line.substring(0, hash);
        return head.trim();
    }

    /**
     * 成员名翻译成 intermediary；翻不出来记一条缺口并返回 null（这条规则不应用，但必须留痕）。
     *
     * <p><b>只按名字翻，不按描述符</b>：AT 文件里的描述符是官方拼写、字节里是 intermediary 拼写，
     * 而 SRG 名全工程唯一——名字已经定得下这个成员，描述符这一跳只会多一个归一化点。
     * 原文（含描述符）仍写进 {@link Rule#raw()}，出问题时要贴的就是它。
     *
     * <p><b>边界（别以为我们做了精确匹配）</b>：{@link Rule#descriptor()} 现在是空的，所以同一个类里
     * **同名重载会被一起放宽**。对 {@code public} 无害（两条都该公开），对 {@code default} 会把本不该收窄的
     * 那条也收窄。收窄形态在上游 AT 里极少（见 {@link #widen} 的写法），暂不为此加描述符精确化那一跳；
     * 真要精确化，就在 here 填上 {@code Rule#descriptor()} 并让 {@link #widenMember} 的比对生效。
     *
     * <p><b>这条边界不再只写在注释里。</b>收窄型规则命中同名重载时，{@link #apply} 当场打一行
     * {@code access-transformers narrowing-imprecise …}（见 {@link #reportNarrowingImprecise}）：
     * 哪条规则、改成了什么可见性、命中了哪几个重载。行在、数在，读日志的人不用再看源码才知道我们做了粗匹配。
     */
    private static java.util.Optional<Rule> ruleOf(String member, String access, String raw,
            ModByteProjection.SrgBridge bridge, int[] skipped) {
        java.util.Optional<Rule> modifier = withModifier(access, raw);
        if (modifier.isEmpty()) {
            return java.util.Optional.empty();
        }
        Rule head = modifier.get();
        if (member.isEmpty()) {
            return java.util.Optional.of(head);
        }
        int paren = member.indexOf('(');
        String name = paren < 0 ? member : member.substring(0, paren);
        if (name.equals("<init>")) {
            // 构造器在字节码里就叫 <init>，映射表不重命名它。真机 Forge 的 468 条里有 136 条是这个形态，
            // 若拿它去查 SRG 表会全部落空、产出 136 条假缺口——那比不应用更贵（台账从此不可读）。
            return java.util.Optional.of(new Rule(name, "", true, head.access(), head.finalMode(), raw));
        }
        boolean method = paren >= 0 || name.startsWith("m_");
        String translated = method ? bridge.methodName(name) : bridge.fieldName(name);
        if (translated.isEmpty()) {
            skipped[1]++;
            HostBridge.recordGap(UNRESOLVED, name, "AT 成员定位不到：" + raw + "（" + (method ? "方法" : "字段")
                    + " " + name + "）", HostBridge.ATTRIBUTION_OURS);
            return java.util.Optional.empty();
        }
        return java.util.Optional.of(new Rule(translated, "", method, head.access(), head.finalMode(), raw));
    }

    /**
     * 拆上游的修饰符写法：基准四种（{@code public}/{@code protected}/{@code private}/{@code default}），
     * 可带后缀 {@code -f}（去 final）或 {@code +f}（加 final）。
     *
     * <p>真机证据（我们随加载器发布的那份 468 条里有 17 条）：{@code public-f …f_92059_ # keyMappings}、
     * {@code private-f …f_112441_}、{@code public+f}。**后缀必须在归一之前剥掉**：把 {@code public-f}
     * 当未知修饰符处理会让那条规则落到「改成包私有」——放宽退化成收窄，症状是原本能访问的变成不能。
     * 认不出来就记缺口，不许拿一个兜底值糊过去。
     */
    private static java.util.Optional<Rule> withModifier(String token, String raw) {
        String level = token;
        String finalMode = "";
        if (level.endsWith("-f")) {
            level = level.substring(0, level.length() - 2);
            finalMode = "-";
        } else if (level.endsWith("+f")) {
            level = level.substring(0, level.length() - 2);
            finalMode = "+";
        }
        if (!level.equals("public") && !level.equals("protected") && !level.equals("private")
                && !level.equals("default")) {
            HostBridge.recordGap(UNRESOLVED, token, "AT 修饰符不认识：" + raw + "（修饰符 " + token + "）",
                    HostBridge.ATTRIBUTION_OURS);
            return java.util.Optional.empty();
        }
        return java.util.Optional.of(new Rule("", "", false, level, finalMode, raw));
    }

    /** 一句话说明读过多少处、多少条、多少类（0 也要带自证：`files=` 就是「真的读了」）。 */
    /**
     * 随加载器发布的 AT 数据资产的内容指纹（index.txt + 它点名的每一份 cfg，按清单顺序拼接后 sha256）。
     *
     * <p>用途只有一个：编译视图的 provenance 要能回答「这份加宽按哪一版规则生成的」。
     * 拿文件名当判据不行——同一份文件名在两次生成之间可能内容不同，而那正是「编译面与运行期读的不是同一批规则」
     * 的成因。
     */
    static String bundledFingerprint() {
        return bundledFingerprint(null);
    }

    /**
     * widening 集的内容指纹：显式文件就按文件算，{@code null} 则按 classpath 资源算。
     *
     * <p>为什么必须是同一个入口：provenance 里写的指纹与校验时算的指纹若各走一条路，
     * 就会出现「同一份 AT、两个指纹」，那种不一致比没有指纹更糟——它看起来像个证据。
     */
    static String bundledFingerprint(Path bundledAt) {
        if (bundledAt != null) {
            try {
                return sha256(Files.readAllBytes(bundledAt));
            } catch (IOException unreadable) {
                throw new IllegalStateException("AT 资产读不出来：" + bundledAt + " → " + unreadable, unreadable);
            }
        }
        return classpathFingerprint();
    }

    /** 字节的 SHA-256（十六进制小写）：指纹只从一个地方算，provenance 与校验共用它。 */
    private static String sha256(byte[] content) {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException absent) {
            throw new IllegalStateException("这个 JVM 没有 SHA-256：AT 指纹无法生成", absent);
        }
        StringBuilder text = new StringBuilder();
        for (byte value : digest.digest(content)) {
            text.append(Character.forDigit((value >> 4) & 0xF, 16)).append(Character.forDigit(value & 0xF, 16));
        }
        return text.toString();
    }

    private static String classpathFingerprint() {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException absent) {
            throw new IllegalStateException("这个 JVM 没有 SHA-256：AT 指纹无法生成", absent);
        }
        ClassLoader loader = AccessTransformers.class.getClassLoader();
        byte[] index = resource(loader, BUNDLED_INDEX);
        digest.update(index);
        for (String line : new String(index, StandardCharsets.UTF_8).lines().toList()) {
            String name = strip(line);
            if (!name.isEmpty()) {
                digest.update(resource(loader, BUNDLED_DIR + name));
            }
        }
        StringBuilder text = new StringBuilder();
        for (byte value : digest.digest()) {
            text.append(Character.forDigit((value >> 4) & 0xF, 16)).append(Character.forDigit(value & 0xF, 16));
        }
        return text.toString();
    }

    /** 一份 classpath 资源的内容；缺失就是能力缺口，不返回空数组冒充「读到了 0 字节」。 */
    private static byte[] resource(ClassLoader loader, String name) {
        try (InputStream input = loader.getResourceAsStream(name)) {
            if (input == null) {
                throw new IllegalStateException("AT 数据资产不在 classpath 上：" + name
                        + "（指纹与加宽编译视图都需要它；缺它就是入口 jar 漏打了 resources）");
            }
            return input.readAllBytes();
        } catch (IOException unreadable) {
            throw new IllegalStateException("AT 数据资产读不出来：" + name + " → " + unreadable, unreadable);
        }
    }

    String summary() {
        // bundled= 与 mod= 分开报：合成一个 rules= 时，下次少了那 457 条也只体现成「数字变小」，
        // 而今天这一发正是「机制全对、随加载器发布的那份没进来」——它在合并计数里最不容易被看见。
        return "access-transformers files=" + sources.size() + " bundled=" + bundledFiles + "(rules=" + bundledRules
                + ") mod=" + modFiles + "(rules=" + modRules + ")"
                + " classes=" + byClass.size()
                + " rules=" + byClass.values().stream().mapToInt(List::size).sum()
                + " sources=" + String.join(",", sources);
    }

    /** 已经在日志里报过「应用」了吗：一行足够，逐类打印会把启动日志刷满。 */
    private volatile boolean appliedReported;

    /**
     * 应用自证：首次真正改写字节时打一行。
     *
     * <p>装配行回答「表里有什么」，这一行回答「表真的命中并改了字节」——两者分开，是因为
     * 「装配了 456 条却没一条命中」在过去会表现成完全正常（日志里只有装配行，看不出应用没发生）。
     */
    void reportApplied(String intermediaryClass) {
        if (appliedReported) {
            return;
        }
        appliedReported = true;
        List<Rule> rules = byClass.getOrDefault(intermediaryClass, List.of());
        System.out.println("access-transformers applied class=" + intermediaryClass + " rules=" + rules.size()
                + "（首次真正改写字节；此后同类不再逐条打印，总数见装配行）");
    }

    /**
     * 被改写的 {@code InnerClasses} 条目数。
     *
     * <p>为什么要单独报这个数：{@code widened} 只说明「多少个类的 access 变了」，而 javac 判能不能引用
     * 一个嵌套类读的是**引用方那张 {@code InnerClasses} 表**。只改目标类自身时 {@code widened} 照样 264，
     * 编译面却一格没变——今天就是被那个数字骗过去的。0 条也要报 0，不留给读者猜。
     */
    int innerEntriesRewritten() {
        return innerEntries.get();
    }

    /** 索引到 intermediary 名上的规则条数：0 表示一条都没命中（映射表缺失或不匹配）。 */
    int ruleCount() {
        return byClass.values().stream().mapToInt(List::size).sum();
    }

    /** 类名（intermediary 内部名）→ 是否有规则；没有就跳过 ASM。 */
    boolean covers(String intermediaryClass) {
        return byClass.containsKey(intermediaryClass);
    }

    /**
     * 这个类的字节要不要过 {@link #apply}：自己有规则，**或者**它的 {@code InnerClasses} 表里点到了
     * 某个被加宽的嵌套类。
     *
     * <p>为什么后者必须算进来：javac 判「能不能引用这个嵌套类」读的是**引用方那张 {@code InnerClasses} 表**，
     * 不是目标类自己的 {@code access}。`class_1761$class_7705` 自己已经是 public 了，而外层 `class_1761`
     * 里那条还写着 {@code protected static final}，于是「源码里引用不到」照样成立——症状与「AT 没接线」
     * 一模一样，而外层类可能根本没有自己的规则（`class_1761` 就是），于是它从来不会被送进 {@code apply}。
     *
     * <p>判据不靠猜：被加宽的嵌套类名（含 {@code $} 的那几条）在类文件的常量池里就是原样的 UTF-8 串，
     * 直接按字节找。265 条规则里带 {@code $} 的只有个位数，每个类上几次 {@code indexOf}，代价可以忽略。
     */
    boolean needsTransform(String intermediaryClass, byte[] bytes) {
        if (covers(intermediaryClass)) {
            return true;
        }
        for (String covered : innerTargets) {
            if (indexOf(bytes, covered)) {
                return true;
            }
        }
        return false;
    }

    /** 字节里有没有这个 ASCII 串（内部名只会以 ASCII 形式出现在常量池里）。 */
    private static boolean indexOf(byte[] haystack, String needle) {
        if (needle.isEmpty() || needle.length() > haystack.length) {
            return false;
        }
        byte[] pattern = needle.getBytes(StandardCharsets.UTF_8);
        int last = haystack.length - pattern.length;
        for (int start = 0; start <= last; start++) {
            if (haystack[start] != pattern[0]) {
                continue;
            }
            int offset = 1;
            while (offset < pattern.length && haystack[start + offset] == pattern[offset]) {
                offset++;
            }
            if (offset == pattern.length) {
                return true;
            }
        }
        return false;
    }

    /**
     * 对一份宿主侧原版字节应用 AT。
     *
     * @param intermediaryClass 目标类的 intermediary 内部名（规则表按它索引）
     * @param bytes 原版字节
     * @return 放宽了可见性的字节；没有规则命中时原样返回**同一个数组**
     */
    byte[] apply(String intermediaryClass, byte[] bytes) {
        List<Rule> rules = byClass.getOrDefault(intermediaryClass, List.of());
        boolean[] changed = {false};
        // 每条成员级规则在这一份字节里命中了哪些同名成员（描述符按出现顺序）。只在
        // 「收窄型规则 + 命中不止一个」时用它出一行证据——放宽（public）命中多个是好事，不该吵。
        Map<Rule, List<String>> matches = new LinkedHashMap<>();
        ClassReader reader = new ClassReader(bytes);
        ClassWriter writer = new ClassWriter(0);
        reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
            @Override
            public void visit(int version, int access, String name, String signature, String superName,
                    String[] interfaces) {
                int widened = widenClass(access, rules);
                changed[0] |= widened != access;
                super.visit(version, widened, name, signature, superName, interfaces);
            }

            /**
             * 嵌套类的可见性有两处：类自己的 {@code access_flags}，以及外层与本类里的
             * {@code InnerClasses} 条目。javac 判「能不能引用这个嵌套类」读的是后者——只改前者时
             * {@code javap} 会显示 public，而源码里照样「不可见」，症状与「AT 没生效」一模一样。
             * 表按类名索引，因此这里按条目自己的名字另查一次（查不到规则的内层条目原样传递）。
             */
            @Override
            public void visitInnerClass(String name, String outerName, String innerName, int access) {
                int widened = widenClass(access, byClass.getOrDefault(name, List.of()));
                changed[0] |= widened != access;
                if (widened != access) {
                    innerEntries.incrementAndGet();
                }
                super.visitInnerClass(name, outerName, innerName, widened);
            }

            @Override
            public FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
                collectMatches(matches, rules, name, descriptor, false);
                int widened = widenMember(access, rules, name, descriptor, false);
                changed[0] |= widened != access;
                return super.visitField(widened, name, descriptor, signature, value);
            }

            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor, String signature,
                    String[] exceptions) {
                collectMatches(matches, rules, name, descriptor, true);
                int widened = widenMember(access, rules, name, descriptor, true);
                changed[0] |= widened != access;
                return super.visitMethod(widened, name, descriptor, signature, exceptions);
            }
        }, 0);
        reportNarrowingImprecise(intermediaryClass, matches);
        return changed[0] ? writer.toByteArray() : bytes;
    }

    /** 一条成员级规则是否覆盖这个成员：名字 + 成员种类；{@code descriptor} 为空时不做描述符筛选。 */
    private static boolean coversMember(Rule rule, String name, String descriptor, boolean method) {
        if (rule.member().isEmpty() || !rule.member().equals(name) || rule.method() != method) {
            return false;
        }
        return rule.descriptor().isEmpty() || rule.descriptor().equals(descriptor);
    }

    private static void collectMatches(Map<Rule, List<String>> matches, List<Rule> rules, String name,
            String descriptor, boolean method) {
        for (Rule rule : rules) {
            if (coversMember(rule, name, descriptor, method)) {
                // 记「名字+描述符」而不是只记描述符：行里 `members=()V,(I)V` 读不出是哪个成员，
                // 而这一行的用处正是让人看出「被一起改窄的是哪几条」。
                matches.computeIfAbsent(rule, unused -> new ArrayList<>()).add(name + descriptor);
            }
        }
    }

    /**
     * 收窄型规则命中同名重载时的证据行。
     *
     * <p><b>为什么这一行非有不可。</b>我们的 {@link Rule#descriptor()} 现在是空的，所以规则**只按名字**匹配：
     * 同一个类里两个同名重载会被一起改可见性。对 {@code public}（放宽）无所谓——两条本来就都该公开；
     * 对 {@code private}/{@code protected}/{@code default}（收窄）就是缺陷：那条不该动的成员被我们改窄了，
     * 模组在运行期撞 {@code IllegalAccessError}，而报错指向的是模组。此前这件事只写在 javadoc 里，
     * 日志、台账、启动摘要一个字都没有——「不确定时默认拒绝」的分支里，我们实际上选择了静默。
     *
     * <p><b>谁在什么时候读它。</b>与 {@code access-transformers applied …} 同一处、同一批读者：AT 应用期的
     * 自证行，进启动日志，由执行器 harness 与看日志的人读。不新开通道，也不进制品声明那一栏——
     * 它是我们自己的匹配粒度问题，不是模组的声明。
     *
     * <p>判据只认两件事：这条规则是不是收窄型、它在<b>这一份字节</b>里命中了几个同名成员。命中一个不报
     * （那是精确的）；命中多个才报，并把描述符逐个列出来——读的人据此就能判断哪个不该动。
     */
    private void reportNarrowingImprecise(String intermediaryClass, Map<Rule, List<String>> matches) {
        for (Map.Entry<Rule, List<String>> entry : matches.entrySet()) {
            Rule rule = entry.getKey();
            List<String> members = entry.getValue();
            if (members.size() < 2 || "public".equals(rule.access())) {
                continue;
            }
            narrowingImprecise.incrementAndGet();
            System.out.println("access-transformers narrowing-imprecise class=" + intermediaryClass
                    + " rule=" + rule.raw() + " access=" + rule.access()
                    + " matched=" + members.size() + " members=" + String.join(",", members)
                    + "（这条规则只按名字匹配（Rule.descriptor 为空），把这几个同名重载一起改成了 "
                    + rule.access() + "；我们没做描述符精确化，其中可能有不该动的成员。"
                    + "不是模组写错，也不是上游变了）");
        }
    }

    private static int widenClass(int access, List<Rule> rules) {
        int widened = access;
        for (Rule rule : rules) {
            if (rule.member().isEmpty()) {
                widened = widen(widened, rule.access(), rule.finalMode());
            }
        }
        return widened;
    }

    private static int widenMember(int access, List<Rule> rules, String name, String descriptor, boolean method) {
        int widened = access;
        for (Rule rule : rules) {
            // 与证据行共用同一份判据：两处各写一遍「算不算命中」，迟早出现「报了却没改」。
            if (!coversMember(rule, name, descriptor, method)) {
                continue;
            }
            widened = widen(widened, rule.access(), rule.finalMode());
        }
        return widened;
    }

    /**
     * 可见性按基准四种改写，{@code final} 只按后缀动（{@code -f} 去、{@code +f} 加、无后缀不动）。
     *
     * <p>上游就是这么分的两件事：{@code public} 只改可见性，要松开 {@code final} 必须写 {@code public-f}。
     * 我们此前把「{@code public} 一律顺带清 final」写死，既不是上游语义，也会让 {@code public+f} 这类
     * 明文要求「加 final」的规则反过来被清掉。
     */
    private static int widen(int access, String level, String finalMode) {
        int cleared = access & ~(Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED | Opcodes.ACC_PRIVATE);
        int visible = switch (level) {
            case "public" -> cleared | Opcodes.ACC_PUBLIC;
            case "protected" -> cleared | Opcodes.ACC_PROTECTED;
            case "private" -> cleared | Opcodes.ACC_PRIVATE;
            default -> cleared;
        };
        return switch (finalMode) {
            case "-" -> visible & ~Opcodes.ACC_FINAL;
            case "+" -> visible | Opcodes.ACC_FINAL;
            default -> visible;
        };
    }
}
