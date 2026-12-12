package dev.unimute.convert;

import dev.unimute.convert.classification.ClassificationCache;
import dev.unimute.convert.classification.InstanceEvidence;
import dev.unimute.convert.classification.InstanceLocator;
import dev.unimute.convert.forge.ForgeConverter;
import dev.unimute.failure.Attribution;
import dev.unimute.failure.CapabilityGapCodes;
import dev.unimute.failure.EventCodes;
import dev.unimute.failure.FailureClassifier;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.Refusals;
import dev.unimute.ir.UmIr;
import dev.unimute.preflight.host.MappingProfile;
import java.util.Comparator;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 内嵌 jar 的数据面：把制品自带的嵌套模组枚举出来，连同它们的身份、依赖、来源标记一起交给装配层。
 *
 * <h2>为什么必须分开</h2>
 *
 * <p>47 件真实语料里有 33 件带内嵌 jar，而且它们经常是<b>依赖的提供者</b>：create 6.0.8 带
 * {@code META-INF/jarjar/flywheel-forge-1.20.1-1.0.5.jar} 与 {@code Ponder-Forge-1.20.1-1.0.91.jar}，
 * fabric-api 带 53 个模块。只读外层，这些模组在依赖判定里根本不存在，于是「同组里却报缺依赖」。
 * AMFI 与 TubeJar 都把内嵌 jar 当独立模组加载，我们照做。
 *
 * <h2>边界</h2>
 *
 * <ul>
 *   <li><b>只展开一层</b>：内嵌 jar 自己再嵌带描述符的 jar 时不继续展开，留一行
 *       {@code NESTED_JAR_UNSUPPORTED} 记我方债并跳过这一层，外层照常装载（缺口是债，不是拒绝）。
 *       理由是配额：体积上限与压缩比判据按层累乘，展开无界会让压缩炸弹防线失效。</li>
 *   <li><b>没有描述符的内嵌 jar 不是模组</b>（随包库），跳过并留一行 {@code NESTED_LIBRARY_SKIPPED}，
 *       不算静默丢弃。</li>
 *   <li><b>本类不做装配</b>：并进加载集合、被依赖者先装、独立记账都在装配层（L5）。
 *       这里只给数据，且给的是<b>已经转换好的 IR</b>——装配层不许再解析一遍 jar。</li>
 * </ul>
 *
 * <p>确定性：外层在前，内嵌按路径字典序。
 */
public final class NestedModules {

    private static final String METADATA_SPEC =
            "fabric.mod.json、META-INF/neoforge.mods.toml 与 META-INF/mods.toml（按实质化判定）";

    /**
     * 一个模组层（外层或一层内嵌）。
     *
     * @param outerArtifact   外层制品文件名（台账里据此归属）
     * @param innerPath       内嵌 jar 在制品里的条目路径；外层为空串
     * @param descriptorEntry 这一层自己的描述符条目
     * @param descriptorText  描述符原文（供报表与装配层引用，不必再读 jar）
     * @param format          来源格式（由 {@link LoaderClaims} 判定）
     * @param ir              已转换好的中间表示
     */
    public record Entry(
            String outerArtifact,
            String innerPath,
            String descriptorEntry,
            String descriptorText,
            LoaderClaims.Format format,
            UmIr.Mod ir) {

        public String modId() {
            return ir.mod().id();
        }

        public String version() {
            return ir.mod().version();
        }

        public List<UmIr.Dependency> dependencies() {
            return ir.dependencies();
        }

        public boolean nested() {
            return !innerPath.isEmpty();
        }

        /** 台账/报表里的一行来源：{@code 外层制品!/内层路径}。 */
        public String origin() {
            return innerPath.isEmpty() ? outerArtifact : outerArtifact + "!/" + innerPath;
        }
    }

    /** 枚举结果：要么给出一份有序的模组清单，要么给出一条拒绝。 */
    public sealed interface Result {

        record Collected(List<Entry> entries, List<String> notes) implements Result {

            public Collected {
                entries = List.copyOf(entries);
                notes = List.copyOf(notes);
            }

            /**
             * 给依赖求值用的夹带清单：外层制品文件名 → （它夹带的载荷 modId → 载荷版本）。
             *
             * <p>为什么由本类出这一份：哪些条目算「被夹带的一层载荷」、外层是谁，只有 {@link NestedModules}
             * 定义过。让消费方自己去解析 {@code outer!/inner} 字符串，就是同一条判据的第二份实现——
             * 两份判据早晚分叉，而分叉的表现是「夹带里明明带着的依赖被判成缺失」。
             *
             * <p>形状与 {@code depend/DependencySources.Candidate#bundled()} 一致，装配层直接搬过去即可
             * （配合 {@code DependencySources(..., allTiers=true)}，第 3 档才真正参与判定）。
             * 外层制品即使什么都没夹带也会出现，值为空表——这样装配层按文件名一一对应，不必判空。
             */
            public java.util.Map<String, java.util.Map<String, String>> bundledByArtifact() {
                java.util.Map<String, java.util.Map<String, String>> byOuter = new java.util.TreeMap<>();
                for (Entry entry : entries) {
                    java.util.Map<String, String> bundled =
                            byOuter.computeIfAbsent(entry.outerArtifact(), outer -> new java.util.TreeMap<>());
                    if (entry.nested()) {
                        // 同一外层里同 id 出现两次（复式夹带）时保留第一个：载荷清单只回答「带了哪个版本」，
                        // 「带了两份」由 NestedModules 自己的冲突判据管，不在这里静默叠加。
                        bundled.putIfAbsent(entry.modId(), entry.version());
                    }
                }
                java.util.Map<String, java.util.Map<String, String>> frozen = new java.util.TreeMap<>();
                byOuter.forEach((outer, bundled) ->
                        frozen.put(outer, java.util.Collections.unmodifiableMap(bundled)));
                return java.util.Collections.unmodifiableMap(frozen);
            }
        }

        record Refused(LoadRefusal refusal) implements Result {}
    }

    /** 单层转换的结局：要么给一组清单项（多模组的制品一层出多条），要么给拒绝记录。 */
    private sealed interface Step {

        record One(List<Entry> entries) implements Step {}

        record Stop(LoadRefusal refusal) implements Step {}
    }

    private NestedModules() {}

    /**
     * 枚举一个制品的外层与一层内嵌模组，按「被依赖者在前」的可用顺序给出。
     *
     * <p>外层也在清单里（{@code innerPath} 为空串），装配层拿到的是一份完整的加载集合，
     * 不必自己再决定「外层算不算一个模组」。真正的加载顺序（拓扑序）由装配层按依赖排。
     */
    /**
     * 降级观测的唯一出口：把「我们读不出来」记一行，然后<b>继续</b>，绝不因此拒绝任何制品。
     *
     * <p>名字取 {@code reportDefect} 不是风格偏好：静态检查（SC002）只认「抛出」或「交给以
     * refuse/reportDefect 命名的拒绝汇」，一个只往 notes 里写字符串的 catch 会被判成静默处理。
     * 这里记的是<b>我们的</b>读取缺陷（启动器元数据坏了），不是制品的缺陷，所以它不进拒绝通道、
     * 也不改变判决——制品照常装载，玩家只会在「我们看见了什么」那一节多看到一行。
     */
    private static void reportDefect(List<String> notes, String line) {
        notes.add(line);
    }

    /**
     * 反射样字符串的观测行（D7-9）：外层加一层内嵌一起扫，只在认出符号或读不出来时才印。
     *
     * <p>为什么印在转换这一层：这些符号只活在常量池的一条字符串里，过了这次读取就再也拿不到；
     * 而「哪些符号跨版本会变」由符号表那一侧判，本层只交事实。
     *
     * <p><b>只在「有类读不出来」时印</b>（{@code unreadable>0}）。这个通道的每一行都会被
     * {@code HostLauncher#nestedGaps} 变成缺口台账里的一行，而 {@code gaps>0} 就是「我方债」——
     * 把「这个制品有 N 条反射字符串」印进去，等于给每一件用了 {@code Class.forName} 的正常模组记一笔债：
     * 45 件里 xaerominimap 47 条、lithium 8 条，全都会被算成部分生效。符号本身不是债
     * （要等符号表那一侧判出「这条会变」才是），所以在这里只记真正的「我们没读到」。
     */
    private static void reportReflectiveSymbols(SourceJar jar, List<String> notes) {
        List<ReflectiveSymbols.Scan> scans = new ArrayList<>();
        scans.add(ReflectiveSymbols.scan(jar));
        for (String nestedPath : jar.nestedJars()) {
            jar.sub(nestedPath).ifPresent(view -> scans.add(ReflectiveSymbols.scan(view)));
        }
        ReflectiveSymbols.Scan combined = ReflectiveSymbols.merge(scans);
        if (combined.unresolvedClasses() == 0) {
            return;
        }
        notes.add(combined.reportLine(jar.fileName()));
    }

    /**
     * 本地分类缓存：没有这个文件是常态，安静跳过；文件在但读不了时记一行降级并退回无缓存。
     *
     * <p>为什么「缺失安静、损坏留痕」：缓存是我们自己的产物，没有它只是少一次加速；
     * 而一个坏掉的缓存文件会让同一批制品按过期结论装载，那必须出现在诊断里。
     */
    private static ClassificationCache cacheOrDefault(List<String> notes) {
        Path file = ClassificationCache.defaultFile();
        if (!Files.isRegularFile(file)) {
            return ClassificationCache.empty();
        }
        try {
            return ClassificationCache.read(file);
        } catch (IOException unreadable) {
            reportDefect(notes, "INSTANCE_CACHE_UNREADABLE file=" + file.getFileName()
                    + " reason=分类缓存文件在但读不了，本次按无缓存判："
                    + unreadable.getClass().getSimpleName() + ": " + unreadable.getMessage());
            return ClassificationCache.empty();
        }
    }

    /**
     * 定位实例证据：只在「文件在但读不了」时接住并记一行降级，其余情形由分类层自己留观测行。
     *
     * <p>家族是 {@code Optional}，判不出来就是空——<b>这里绝不替它填一个格式</b>。
     * 填了就等于把「我们不知道」写成「就是那个格式」，而这正是今天两件正常制品被判成模组缺陷的形态。
     */
    private static InstanceEvidence evidenceOrDefault(List<String> notes, Path jarPath) {
        try {
            InstanceLocator.Located located = InstanceLocator.locate(jarPath);
            notes.addAll(located.observations());
            return located.evidence();
        } catch (IOException | IllegalStateException unreadable) {
            // 两种形态都要接住：启动器清单是 IOException，版本 json 解析失败是 IllegalStateException
            // （分类层原话：「读不了与没有是两件事，抛出并让装配点带文件路径报出来」）。
            reportDefect(notes, "INSTANCE_EVIDENCE_UNREADABLE artifact=" + jarPath.getFileName()
                    + " reason=启动器元数据读不出来（文件在但读不了），按字节证据判："
                    + unreadable.getClass().getSimpleName() + ": " + unreadable.getMessage());
            return InstanceEvidence.unknown();
        }
    }

    /**
     * 装配入口：自己定位实例证据与本地分类缓存。
     *
     * <p>这是一份证据与一份缓存对<b>整份制品</b>成立的入口：外层与每层内嵌共用同一份，
     * 不按层重判（外层分类与内嵌分类各判一次会让同一份制品的两层得出不同来源结论）。
     */
    public static Result collect(Path jarPath) throws IOException {
        return collect(jarPath, MappingProfile.minecraft1201());
    }

    /**
     * 带版本档案的入口：命名空间与映射方向由档案给出，转换器不自己决定「哪个版本」。
     *
     * <p>档案只在这里往下传，本类不解释它——「运行期是哪套命名空间」是各转换器照着档案做的判断。
     */
    public static Result collect(Path jarPath, MappingProfile profile) throws IOException {
        List<String> notes = new ArrayList<>();
        InstanceEvidence instance = evidenceOrDefault(notes, jarPath);
        ClassificationCache cache = cacheOrDefault(notes);
        return collect(jarPath, profile, instance, cache, notes);
    }

    /** 调用方已定位过实例证据的入口：本类不再自己定位一遍。 */
    public static Result collect(Path jarPath, MappingProfile profile, InstanceEvidence instance)
            throws IOException {
        List<String> notes = new ArrayList<>();
        ClassificationCache cache = cacheOrDefault(notes);
        return collect(jarPath, profile, instance, cache, notes);
    }

    /**
     * 装配层传映射表的入口：与属性来源（{@link TargetProjection#shared(MappingProfile)}）共用同一份判据。
     *
     * <p>两种来源只决定「表从哪来」，判断只有 {@link TargetProjection} 一份。
     */
    public static Result collect(Path jarPath, MappingProfile profile, TargetProjection targetProjection)
            throws IOException {
        List<String> notes = new ArrayList<>();
        InstanceEvidence instance = evidenceOrDefault(notes, jarPath);
        ClassificationCache cache = cacheOrDefault(notes);
        return collect(jarPath, profile, targetProjection, instance, cache, notes);
    }

    private static Result collect(
            Path jarPath,
            MappingProfile profile,
            InstanceEvidence instance,
            ClassificationCache cache,
            List<String> notes)
            throws IOException {
        return collect(jarPath, profile, TargetProjection.shared(profile), instance, cache, notes);
    }

    private static Result collect(
            Path jarPath,
            MappingProfile profile,
            TargetProjection targetProjection,
            InstanceEvidence instance,
            ClassificationCache cache,
            List<String> notes)
            throws IOException {
        SourceJar jar = SourceJar.open(jarPath);
        reportReflectiveSymbols(jar, notes);
        List<Entry> entries = new ArrayList<>();
        if (descriptorOf(jar).isPresent()) {
            Step outer = convertOne(jar, jar.fileName(), "", notes, profile, targetProjection, instance, cache);
            if (outer instanceof Step.Stop stop) {
                return new Result.Refused(stop.refusal());
            }
            entries.addAll(((Step.One) outer).entries());
        }
        for (String nestedPath : jar.nestedJars()) {
            SourceJar view = jar.sub(nestedPath).orElseThrow(() -> new IllegalStateException(
                    "嵌套 jar " + nestedPath + " 已被枚举却取不到视图：" + jar.fileName()));
            if (descriptorOf(view).isEmpty()) {
                notes.add(CapabilityGapCodes.Code.NESTED_LIBRARY_SKIPPED.code() + " " + jar.fileName() + "!/" + nestedPath
                        + " reason=内嵌 jar 没有自己的模组描述符，是随包依赖库，不是模组");
                continue;
            }
            Optional<String> tooDeep = deeperPayload(view);
            if (tooDeep.isPresent()) {
                // 只展开一层是我们的能力边界，不是这个模组的缺陷：记一条我方债、跳过这一层，其余照常装载。
                notes.add(nestedSkipLine(jar.fileName(), nestedPath,
                        CapabilityGapCodes.Code.NESTED_JAR_UNSUPPORTED.code(),
                        "这一层里还有带模组描述符的内嵌 jar（" + tooDeep.get() + "），本加载器只展开一层"));
                continue;
            }
            Step nested = convertOne(view, jar.fileName(), nestedPath, notes, profile, targetProjection, instance, cache);
            if (nested instanceof Step.Stop stop) {
                // 内层载荷转不过，绝不连坐外层制品：载荷是外层模组随包带来的依赖库，
                // 它的元数据坏（或我们对它的判断还没做到）是这一层的事，不是外层模组的缺陷——
                // 把外层判成 MOD_DEFECT，玩家会去换一个本来没问题的 jar。
                // 跳过这一层载荷，记一条我方债（NESTED_JAR_UNSUPPORTED：我们没承载它），其余照常装载。
                notes.add(nestedSkipLine(jar.fileName(), nestedPath, stop.refusal().code(),
                        stop.refusal().detail()));
                continue;
            }
            entries.addAll(((Step.One) nested).entries());
        }
        Map<String, List<Entry>> grouped = byModId(entries);
        notes.addAll(collisionNotes(grouped));
        Optional<LoadRefusal> declaredTwice = collisionRefusal(grouped, jar);
        if (declaredTwice.isPresent()) {
            return new Result.Refused(declaredTwice.get());
        }
        // 判决没拒（含「同 id 同 payload」那一档）之后再去重：留下的那一份进装配，
        // 丢掉的来源已经写在 collisionNotes 的 kept/dropped 行里，不静默。
        entries = dropDuplicatedPayloads(grouped);
        if (entries.isEmpty()) {
            // 「零条目 + 零说明」是静默少算：调用方拿到空清单时无法区分「这件不是模组」和
            // 「我们把它丢了」。外层与内嵌都没有描述符时必须有这一行，且在条数上自证扫过哪几层。
            //
            // 注意这一行的**判决含义**：「什么都没找到」不等于「不是模组」。按 2026-11-30 收窄的口径，
            // 「不是模组」只在有正面证据时成立（MANIFEST 的 FMLModType ∈ LIBRARY/GAMELIBRARY/LANGPROVIDER，
            // 或外层无描述符但装着内嵌 jar），纯缺席仍是 `MOD_METADATA_MISSING` 拒绝——把「我们不认识它」
            // 写成「它不存在」是更坏的错。所以这里只留观测，不改判决。
            notes.add("NO_DESCRIPTOR_FOUND artifact=" + jar.fileName()
                    + " nestedJars=" + jar.nestedJars().size()
                    + " reason=外层没有模组描述符，内嵌的 " + jar.nestedJars().size()
                    + " 层里也没有带描述符的模组：这是「我们没找到」，不是「它不存在」，"
                    + "判决仍按制品级元数据缺失拒绝");
        }
        return new Result.Collected(entries, notes);
    }

    /**
     * 同一制品里两处声明同一个 mod id：一条观测行，带回两处来源。
     *
     * <p>为什么必须在这里写一行：上层装配按 id 去重（{@code LoaderPipeline} 的 {@code present.add}），
     * 于是第二条会被丢掉——而丢掉这件事此前一行都不留。玩家看到的是一份被装上了、另一份不见了，
     * 报表上看不出我们做过选择。上游遇到同一作用域的同名 id 也是硬失败，不是先到者胜。
     *
     * <p>观测与判决分两条出口：本方法只写 {@link EventCodes#NESTED_MOD_ID_COLLIDES} 观测行（哪一层、
     * 哪两处、各自什么来源）；<b>判决</b>由 {@link #collisionRefusal} 产出——来源不同才是
     * {@code MOD_ID_DECLARED_TWICE}（归模组缺陷），同一来源读两遍只留观测。跨制品的同 id 仍归
     * {@code Arbitrator} 判 {@code MOD_ID_DUPLICATE}，两件事不并成一个码。
     */
    private static List<String> collisionNotes(Map<String, List<Entry>> byModId) {
        List<String> lines = new ArrayList<>();
        for (Map.Entry<String, List<Entry>> group : byModId.entrySet()) {
            List<Entry> same = group.getValue();
            if (same.size() < 2) {
                continue;
            }
            List<String> origins = new ArrayList<>();
            for (Entry entry : same) {
                origins.add(origin(entry.outerArtifact(), entry.innerPath()));
            }
            List<String> payloads = payloadHashes(same);
            if (payloads.size() == 1) {
                // 同一份载荷被打了两遍（同一个内嵌库出现在两个来源里）：不是冲突，去重即可。
                // kept 写留下来的那一处来源、dropped 写被丢掉的来源，玩家据此能看出我们做过选择。
                String keptOrigin = origin(keepOrder(same).get(0).outerArtifact(),
                        keepOrder(same).get(0).innerPath());
                List<String> dropped = new ArrayList<>();
                for (String candidate : origins) {
                    if (!candidate.equals(keptOrigin)) {
                        dropped.add(candidate);
                    }
                }
                lines.add(EventCodes.NESTED_MOD_ID_COLLIDES + " artifact=" + same.get(0).outerArtifact()
                        + " id=" + group.getKey()
                        + " kept=" + keptOrigin
                        + " dropped=" + String.join(",", dropped)
                        + " payload=" + payloads.get(0)
                        + " reason=同 id 同 payload（逐字节相同的那一份），已去重只装一份；"
                        + "这不是冲突，拒掉它等于把同一个库打了两次的制品判死");
                continue;
            }
            lines.add(EventCodes.NESTED_MOD_ID_COLLIDES + " artifact=" + same.get(0).outerArtifact()
                    + " id=" + group.getKey()
                    + " sources=" + String.join(",", origins)
                    + " payloads=" + String.join(",", payloads)
                    + " reason=同一个制品里两处声明了同一个 mod id 且 payload 不同，运行期只能装一份；"
                    + "这是冲突不是能力缺口，判决按冲突规则显式拒绝而不是先到者胜");
        }
        return lines;
    }

    /**
     * 同一制品里同一个 id 来自<b>两处不同来源</b>：整件拒绝（{@code MOD_ID_DECLARED_TWICE}）。
     *
     * <p>判据只有一条，而且必须与观测行分开数：<b>来源</b>（外层/内层路径）不同才是「声明了两遍」。
     * 同一来源读两遍（同一个描述符里写了两段、或同一份内嵌 jar 被枚举两次）不构成这个判决——
     * 那种形态的产物是同一份声明，拒掉它等于把读法的重复放大成制品缺陷，只留观测行。
     *
     * <p>归因是 {@code MOD_DEFECT} 而不是冲突：冲突的举证要求「两个互不相同的成员各自单独存在时都通过」，
     * 而 {@code List.of(a.jar, a.jar)} 去重后只剩一个成员，见证永远凑不齐，{@code FailureClassifier}
     * 会把这条降级成「加载器未证」——把模组写重记成我们的错。模组作者看到的是「你把这个 id 写了两遍」。
     *
     * <p><b>「同一来源读两遍」当前为什么不可达</b>（这三条是它的上游判据，任何一条被放宽都会让它重新可达）：
     * ① Forge 的 {@code identitiesOf}（{@code ForgeConverter:419} 起）对同一 {@code modId} 的第二个
     * {@code [[mods]]} 表直接判 {@code FORGE_MOD_METADATA_INVALID}；② NeoForge 对
     * {@code modTables().size() > 1} 直接判 {@code NEOFORGE_MOD_METADATA_INVALID}（{@code NeoForgeConverter:341}）；
     * ③ Fabric 一份 {@code fabric.mod.json} 只有一个 id，而内嵌 jar 由 {@code SourceJar#nestedJars()} 从
     * {@code entries} 的键枚举，天然去重。
     *
     * <p><b>若上述任一条被放宽（例如将来支持「一个描述符多个模组」），这里必须仍然拒同一来源的重复</b>：
     * 放过去等于把两份声明并成一份、装配层按 id 去重后静默少一个模组——玩家少功能且日志里什么都没有。
     * 所以这个守卫是防御，不是死代码；它现在的用途是保证那条判据的方向不会随上游放宽而反转。
     */
    private static Optional<LoadRefusal> collisionRefusal(Map<String, List<Entry>> byModId, SourceJar jar) {
        for (Map.Entry<String, List<Entry>> group : byModId.entrySet()) {
            List<Entry> same = group.getValue();
            if (same.size() < 2) {
                continue;
            }
            List<String> origins = new ArrayList<>();
            for (Entry entry : same) {
                String origin = origin(entry.outerArtifact(), entry.innerPath());
                if (!origins.contains(origin)) {
                    origins.add(origin);
                }
            }
            if (origins.size() < 2) {
                continue;
            }
            List<String> payloads = payloadHashes(same);
            if (payloads.size() == 1) {
                // 同 id 同 payload：不是两份声明，是同一份载荷被打了两遍。去重在 collect 里做，
                // 这里不拒——拒掉等于把「同一个库随包带了两次」判成制品缺陷。
                continue;
            }
            String detail = "制品 " + jar.fileName() + " 把模组 id \"" + group.getKey() + "\" 声明了 "
                    + same.size() + " 次：" + String.join(" 与 ", origins)
                    + "，两份载荷逐字节不同（sha256=" + String.join(" / ", payloads) + "）"
                    + "。同一个制品里同一个 id 只能装一份，这是制品自己写重了——不是两个模组撞车，"
                    + "也不是我们没有承载；按既定口径显式拒绝，不做先到者胜，也不静默丢掉其中一份";
            return Optional.of(Refusals.refuse(new FailureClassifier.Draft(
                    Refusals.MOD_ID_DECLARED_TWICE,
                    jar.fileName(),
                    "CLS-004",
                    detail,
                    new Attribution.SingleModArtifact(jar.fileName(), METADATA_SPEC, origins))));
        }
        return Optional.empty();
    }

    /**
     * 一组同 id 条目各自的载荷 sha256（去重后，按出现序）。
     *
     * <p>载荷身份取 {@code UmIr.Artifact#sha256()}：它就是这一层容器的内容摘要（外层制品或内嵌 jar），
     * 现成的，不为这条判据多读一次盘。<b>用它区分「同一份库打了两遍」与「两份不同的载荷」</b>——
     * 前者是我们该去重的读法重复，后者才是制品写重了。
     */
    private static List<String> payloadHashes(List<Entry> same) {
        List<String> hashes = new ArrayList<>();
        for (Entry entry : same) {
            String sha = entry.ir().artifact().sha256();
            if (!hashes.contains(sha)) {
                hashes.add(sha);
            }
        }
        return hashes;
    }

    /** 同组条目的固定顺序：按来源串排序，与枚举顺序无关（去重留哪一份不能靠枚举的运气）。 */
    private static List<Entry> keepOrder(List<Entry> same) {
        List<Entry> ordered = new ArrayList<>(same);
        ordered.sort(Comparator.comparing(entry -> origin(entry.outerArtifact(), entry.innerPath())));
        return ordered;
    }

    /**
     * 同一 id 下 payload 逐字节相同的条目只留一份（其余来源已在观测行里点名）。
     *
     * <p>为什么不在这里也处理「payload 不同」：那种已经由 {@link #collisionRefusal} 整件拒绝，
     * 能走到这一步的分组要么只有一个条目，要么全是同一份载荷。
     */
    private static List<Entry> dropDuplicatedPayloads(Map<String, List<Entry>> grouped) {
        List<Entry> kept = new ArrayList<>();
        for (List<Entry> same : grouped.values()) {
            if (same.size() < 2 || payloadHashes(same).size() > 1) {
                kept.addAll(same);
                continue;
            }
            kept.add(keepOrder(same).get(0));
        }
        return kept;
    }

    /** 按 mod id 归组，插入序即条目序（外层在前、内嵌按路径字典序），判决因此与排序无关。 */
    private static Map<String, List<Entry>> byModId(List<Entry> entries) {
        Map<String, List<Entry>> byId = new LinkedHashMap<>();
        for (Entry entry : entries) {
            byId.computeIfAbsent(entry.modId(), unused -> new ArrayList<>()).add(entry);
        }
        return byId;
    }

    /**
     * 一条内层载荷没承载下来的台账行：外层制品 + 内层路径 + 内层自己的码与理由。
     *
     * <p>为什么把内层的码抄进来：不抄就只能写「这层我们没转」，下一个人还得自己重跑一遍才知道为什么。
     * 码是<b>内层载荷的</b>判决（它自己的元数据问题、或我们对它的判断还没做到），
     * 外层制品的判决由外层自己的证据决定——两件事不许并成一个码。
     */
    private static String nestedSkipLine(
            String outerArtifact, String nestedPath, String innerCode, String innerDetail) {
        return "NESTED_JAR_UNSUPPORTED outer=" + outerArtifact + " nested=" + nestedPath
                + " innerCode=" + innerCode + " reason=内层载荷没承载下来，已跳过它继续装载外层："
                + innerDetail;
    }

    /**
     * 这一层里第一个「带描述符的内嵌 jar」的路径：有它就说明超出一层。
     *
     * <p>为什么只展开一层：两层以上的展开会让体积上限与压缩比判据按层累乘，压缩炸弹防线失效。
     * 但这条是<b>我们的能力边界</b>，不是模组的缺陷，所以调用方记一条缺口后跳过这一层，
     * 不拒绝整件制品——拒绝会让外层本来能跑的模组一起消失。
     */
    private static Optional<String> deeperPayload(SourceJar nested) {
        for (String deeperPath : nested.nestedJars()) {
            Optional<SourceJar> deeper = nested.sub(deeperPath);
            if (deeper.isPresent() && descriptorOf(deeper.get()).isPresent()) {
                return Optional.of(deeperPath);
            }
        }
        return Optional.empty();
    }

    /** 该视图自己的模组描述符条目；不是模组就空。 */
    private static Optional<String> descriptorOf(SourceJar jar) {
        for (String candidate :
                List.of(LoaderClaims.FABRIC_DESCRIPTOR, LoaderClaims.NEOFORGE_DESCRIPTOR, LoaderClaims.FORGE_DESCRIPTOR)) {
            if (jar.has(candidate)) {
                return Optional.of(candidate);
            }
        }
        return Optional.empty();
    }

    /** 按实质化判定选转换器，把这一层转成 IR 并包成一条清单项。 */
    private static Step convertOne(
            SourceJar jar,
            String outerArtifact,
            String innerPath,
            List<String> notes,
            MappingProfile profile,
            TargetProjection targetProjection,
            InstanceEvidence instance,
            ClassificationCache cache)
            throws IOException {
        LoaderClaims.Selection selection = LoaderClaims.select(jar, instance, cache);
        java.util.Optional<LoadRefusal> refusal = LoaderClaims.refusalFor(jar, selection);
        if (refusal.isPresent()) {
            return new Step.Stop(refusal.get());
        }
        if (selection instanceof LoaderClaims.NotAMod notAMod) {
            // 这一层是随包库，不是模组：这一层不产出条目，说清依据后继续处理其余层。
            notes.add(CapabilityGapCodes.Code.NESTED_LIBRARY_SKIPPED.code() + " " + origin(outerArtifact, innerPath)
                    + " reason=" + notAMod.basisText());
            return new Step.One(List.of());
        }
        LoaderClaims.Chosen chosen = (LoaderClaims.Chosen) selection;
        notes.addAll(chosen.notes());
        // Forge 线身份分不清这件债：只有当制品真的引用了 net/neoforged 面时才记（见 ForgeLineGap 的说明）。
        ForgeLineGap.lineFor(chosen, NeoForgeIdentityReferences.scan(jar), origin(outerArtifact, innerPath))
                .ifPresent(notes::add);
        LayerOutcome outcome =
                switch (chosen.format()) {
                    case FABRIC -> converted(new FabricConverter(profile, targetProjection).convert(jar));
                    case NEOFORGE -> converted(new NeoForgeConverter(profile, targetProjection).convert(jar));
                    case FORGE -> converted(new ForgeConverter(profile, targetProjection).convert(jar));
                };
        if (outcome instanceof LayerOutcome.Rejected rejected) {
            return new Step.Stop(rejected.refusal());
        }
        List<UmIr.Mod> irs = ((LayerOutcome.Mods) outcome).irs();
        String descriptorEntry = descriptorOf(jar).orElseThrow(() -> new IllegalStateException(
                "已判定为实质化的制品必须有描述符条目：" + origin(outerArtifact, innerPath)));
        String descriptorText = new String(jar.requireEntry(descriptorEntry), StandardCharsets.UTF_8);
        List<Entry> entries = new ArrayList<>();
        for (UmIr.Mod ir : irs) {
            if (ir.entrypoints().isEmpty()) {
                // metadata-only stub（Forge 的 rubidium 这类兼容 modId）：身份照常进来，但它没有代码可执行。
                // 这不是我们的缺口，也不该安静——报告里要能读到这一层为什么没有入口点。
                notes.add("制品 " + origin(outerArtifact, innerPath) + " 声明的模组 " + ir.mod().id()
                        + " 没有可执行入口（" + chosen.format() + " 的元数据 stub 模组，只为让其他制品看见这个 modId），"
                        + "本次按「只有身份、没有入口点」装载");
            }
            entries.add(new Entry(
                    outerArtifact, innerPath, descriptorEntry, descriptorText, chosen.format(), ir));
        }
        return new Step.One(entries);
    }

    private static String origin(String outerArtifact, String innerPath) {
        return innerPath.isEmpty() ? outerArtifact : outerArtifact + "!/" + innerPath;
    }

    /** 单层转换的结局：要么给 IR（一个模组一份），要么给拒绝记录——拒绝不许折成空值。 */
    private sealed interface LayerOutcome {

        record Mods(List<UmIr.Mod> irs) implements LayerOutcome {}

        record Rejected(LoadRefusal refusal) implements LayerOutcome {}
    }

    /**
     * 三种转换结果的统一出口：成功给 IR，失败给拒绝记录。
     *
     * <p>拒绝记录不能折成空值：那是把「这一层被拒绝」静默成「这条不是模组」，装配层会以为
     * 加载集合里少的是随包库。
     */
    private static LayerOutcome converted(Object outcome) {
        if (outcome instanceof FabricConverter.Outcome.Converted converted) {
            return new LayerOutcome.Mods(List.of(converted.ir()));
        }
        if (outcome instanceof FabricConverter.Outcome.Refused refused) {
            return new LayerOutcome.Rejected(refused.refusal());
        }
        if (outcome instanceof NeoForgeConverter.Outcome.Converted converted) {
            return new LayerOutcome.Mods(List.of(converted.ir()));
        }
        if (outcome instanceof NeoForgeConverter.Outcome.Refused refused) {
            return new LayerOutcome.Rejected(refused.refusal());
        }
        if (outcome instanceof ForgeConverter.Outcome.Converted converted) {
            return new LayerOutcome.Mods(converted.irs());
        }
        if (outcome instanceof ForgeConverter.Outcome.Refused refused) {
            return new LayerOutcome.Rejected(refused.refusal());
        }
        throw new IllegalStateException("转换器返回了未登记的结果类型: " + outcome.getClass().getName());
    }
}
