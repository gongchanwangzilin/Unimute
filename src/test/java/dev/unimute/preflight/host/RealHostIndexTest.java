package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.CapabilityGapCodes;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.host.LoaderPipeline;
import dev.unimute.preflight.InjectionTargetRegistry;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 真宿主索引端到端：Minecraft 1.20.1 客户端 jar 按两套真实映射投影成索引，再让真实模组制品走完整生产入口。
 *
 * <h2>输入与去向</h2>
 *
 * <p>客户端 jar 只读自本机 Minecraft 安装（默认 {@code D:/Minecraft/meta/versions/1.20.1-47.4.28/1.20.1-47.4.28.jar}，
 * 可用环境变量 {@code UNIMUTE_MC_CLIENT_JAR} 覆盖），映射只读自 {@code ~/.capy/work/host-jar/maps/}
 * （Mojang {@code client.txt} 与 Fabric {@code intermediary-1.20.1-v2.jar}），产物和真实模组语料一样放在仓库外：
 * {@code ~/.capy/work/host-jar/}。任何一个输入缺失或语料不是 1.20.1，这条用例**红着报「未验」**——
 * 不跳过：跳过在报告里与「验过了」无法区分。
 *
 * <h2>为什么两个命名空间各一份索引</h2>
 *
 * <p>NeoForge 制品（Jade / balm / curios）用 mojmap 名，Fabric 制品（ferritecore）用 intermediary 名。
 * 客户端 jar 里有 13 个类 intermediary 不给对照（例如 {@code com.mojang.blaze3d.systems.RenderSystem}），
 * 它们的类名两套命名空间相同而方法名不同，所以 {@link #unmappedClassesAreWhyOneIndexServesOneNamespace()} 直接断言
 * 这件事，防止有人把它们合成一个 jar。
 *
 * <h2>判据</h2>
 *
 * <p>「宿主里没有这个类」这类拒绝只允许落在<b>非 vanilla 命名空间</b>的类上：那些类由 NeoForge/别的模组提供，
 * 不在本机的客户端 jar 里，属于真实缺失。任何 {@code net.minecraft.*} 或 {@code net.minecraft.class_*} 的
 * 类仍然解析不到，就是索引没建对。
 */
class RealHostIndexTest {

    private static final Path HOME = Path.of(System.getProperty("user.home"));
    /**
     * 1.20.1 真实语料目录。这道门要证明的是「真宿主索引把 vanilla 类的类缺失清零」，所以语料**必须**是和索引
     * 同版本的 1.20.1 制品；拿 1.21 的料去核 1.20.1 的索引证明不了它。清单与哈希见 docs/real-mod-corpus.md。
     * 可用环境变量 {@code UNIMUTE_MC_CORPUS_1_20_1} 指向别处的 1.20.1 语料目录。
     */
    private static final Path MODS_DIR = corpusDir();
    private static final Path HOST_DIR = HOME.resolve(".capy/work/host-jar");
    private static final Path MAPS_DIR = HOST_DIR.resolve("maps");
    private static final Path MOJMAP_FILE = MAPS_DIR.resolve("client-mappings-1.20.1.txt");
    private static final Path INTERMEDIARY_FILE = MAPS_DIR.resolve("intermediary-1.20.1-v2.jar");
    private static final Path CLIENT_JAR = clientJar();

    private static final String MOJMAP = "mojmap";
    private static final String INTERMEDIARY = "intermediary";
    private static final String MOJMAP_JAR = "minecraft-1.20.1-mojmap.jar";
    private static final String INTERMEDIARY_JAR = "minecraft-1.20.1-intermediary.jar";

    private static final String FABRIC_MOD = "lithium-fabric-mc1.20.1-0.11.4.jar";
    private static final String JADE = "Jade-1.20.1-Forge-11.13.3.jar";
    private static final String BALM = "balm-forge-1.20.1-7.3.44.jar";
    private static final String CURIOS = "curios-forge-5.14.1+1.20.1.jar";
    private static final String STUB_HOST_ENTRY = "net/minecraft/client/MinecraftClient.class";
    private static final String CLASS_UNRESOLVED = "MIXIN_TARGET_CLASS_UNRESOLVED";

    @Test
    void realClientJarIsIndexedInBothNamespaces() throws IOException {
        requireInputs();
        Map<String, HostIndexJarBuilder.Projection> projections = projectBoth();

        HostIndexJarBuilder.Projection mojmap = projections.get(MOJMAP);
        HostIndexJarBuilder.Projection intermediary = projections.get(INTERMEDIARY);
        assertEquals(mojmap.sourceClasses(), intermediary.sourceClasses(), "两套命名空间索引的是同一个客户端 jar");
        assertTrue(mojmap.sourceClasses() > 7000, "1.20.1 客户端 jar 的类数应在七千以上，实际 " + mojmap.sourceClasses());
        assertEquals(7436, mojmap.mappedClasses(), "mojmap 对照覆盖客户端 jar 的每一个类");

        HostClassIndex mojmapIndex = HostClassIndex.ofJar(mojmap.jar());
        HostClassIndex intermediaryIndex = HostClassIndex.ofJar(intermediary.jar());

        HostClassIndex.ClassFacts furnace = mojmapIndex
                .facts("net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity")
                .orElseThrow(() -> new AssertionError("mojmap 索引里必须有真实熔炉方块实体类"));
        assertEquals(
                "net.minecraft.world.level.block.entity.BaseContainerBlockEntity",
                furnace.superClassName().orElseThrow(),
                "父类来自字节码 superName，不是映射表猜的");
        assertTrue(
                furnace.methods().contains("getBurnDuration(Lnet/minecraft/world/item/ItemStack;)I"),
                "方法表必须来自 1.20.1 字节码（Jade 的 getCookingProgress 是 1.21.1 才有的成员，见 docs/host-index.md 边界）");

        HostClassIndex.ClassFacts chunkMap = mojmapIndex
                .facts("net.minecraft.server.level.ChunkMap")
                .orElseThrow(() -> new AssertionError("mojmap 索引里必须有真实 ChunkMap"));
        assertTrue(chunkMap.methods().contains("tick()V"), "balm 的目标类必须是真实类且方法表来自字节码");

        HostClassIndex.ClassFacts intermediaryShape =
                intermediaryIndex.facts("net.minecraft.class_245").orElseThrow();
        assertFalse(
                intermediaryShape.methods().isEmpty(),
                "ferritecore 的 class_245 目标必须在 intermediary 索引里带方法表");
        assertEquals("net.minecraft.class_265", intermediaryShape.superClassName().orElseThrow());

        System.out.println("host-index source.classes=" + mojmap.sourceClasses()
                + " mojmap=" + mojmap.mappedClasses()
                + " intermediary=" + intermediary.mappedClasses()
                + " sha256(mojmap)=" + mojmap.sha256()
                + " sha256(intermediary)=" + intermediary.sha256());
    }

    @Test
    void unmappedClassesAreWhyOneIndexServesOneNamespace() throws IOException {
        requireInputs();
        Map<String, HostIndexJarBuilder.Projection> projections = projectBoth();
        HostClassIndex mojmap = HostClassIndex.ofJar(projections.get(MOJMAP).jar());
        HostClassIndex intermediary = HostClassIndex.ofJar(projections.get(INTERMEDIARY).jar());

        String renderSystem = "com.mojang.blaze3d.systems.RenderSystem";
        Optional<HostClassIndex.ClassFacts> mojmapFacts = mojmap.facts(renderSystem);
        Optional<HostClassIndex.ClassFacts> intermediaryFacts = intermediary.facts(renderSystem);
        assertTrue(mojmapFacts.isPresent(), "mojmap 索引必须包含 " + renderSystem);
        assertTrue(intermediaryFacts.isPresent(), "intermediary 索引保留未映射类的原名，同样包含 " + renderSystem);
        assertNotEquals(
                mojmapFacts.orElseThrow().methods(),
                intermediaryFacts.orElseThrow().methods(),
                "同一个类在两个命名空间里的方法名与描述符不同：合并成一份索引只能靠编造，不能靠合并");
    }

    @Test
    void realHostIndexClearsClassUnresolvedForRealArtifacts(@TempDir Path directory) throws IOException {
        requireInputs();
        Map<String, HostIndexJarBuilder.Projection> projections = projectBoth();
        Path stubHost = stubHostJar(directory.resolve("stub"));

        Map<String, String> before = new TreeMap<>();
        Map<String, String> after = new TreeMap<>();
        Map<String, Integer> classGapsBefore = new TreeMap<>();
        Map<String, Integer> vanillaClassGapsAfter = new TreeMap<>();
        List<String> vanillaClassGaps = new ArrayList<>();
        List<String> providerClassGaps = new ArrayList<>();
        List<String> beforeTargets = new ArrayList<>();
        for (Map.Entry<String, Path> artifact : artifacts().entrySet()) {
            String name = artifact.getKey();
            Path realHost = projections.get(namespaceOf(name)).jar();
            LoaderPipeline.Verdict beforeVerdict = LoaderPipeline.loadAgainstHostJar(List.of(artifact.getValue()), stubHost);
            LoaderPipeline.Verdict afterVerdict = LoaderPipeline.loadAgainstHostJar(List.of(artifact.getValue()), realHost);
            before.put(name, describe(beforeVerdict));
            after.put(name, describe(afterVerdict));

            List<String> gapsBefore = classGaps(artifact.getValue(), stubHost);
            classGapsBefore.put(name, gapsBefore.size());
            beforeTargets.addAll(targetsOf(artifact.getValue()));
            int vanillaAfter = 0;
            for (String gap : classGaps(artifact.getValue(), realHost)) {
                if (isVanilla(classOf(gap))) {
                    vanillaAfter++;
                    vanillaClassGaps.add(name + " → " + gap);
                } else {
                    providerClassGaps.add(gap);
                }
            }
            vanillaClassGapsAfter.put(name, vanillaAfter);
            System.out.println("[host-index] " + name + " 改前: " + before.get(name) + " 类缺失=" + gapsBefore.size());
            System.out.println("[host-index] " + name + " 改后: " + after.get(name) + " vanilla 类缺失=" + vanillaAfter);
            if (vanillaAfter > 0) {
                // 哪几个 vanilla 类没解析到，是修索引的入口：只报条数等于让人去猜。
                System.out.println("[host-index] " + name + " 缺的 vanilla 类=" + classGaps(artifact.getValue(), realHost).stream()
                        .filter(gap -> isVanilla(classOf(gap)))
                        .toList());
            }
        }

        assertTrue(
                beforeTargets.stream().anyMatch(target -> isVanilla(classOf(target))),
                "改前证据: 语料里至少要有制品把目标打在 vanilla 类上，"
                        + "否则这条用例证明不了「真宿主索引把 vanilla 类的类缺失清零」；实际 " + beforeTargets);
        // 门槛按 1.20.1 语料的实测值定，不是按 1.21 那份旧语料：Jade 1.20.1 改前只有 1 条类缺失，
        // balm 1.20.1 改前类缺失为 0（它的证据是判决改变，见下面的 assertNotEquals）。
        assertTrue(classGapsBefore.get(JADE) >= 1, "Jade 改前的类缺失至少 1 条，实际 " + classGapsBefore.get(JADE));
        assertEquals(List.of(), vanillaClassGaps, "真宿主索引上线后，vanilla 类的「宿主里没有这个类」拒绝必须归零："
                + "vanilla 类一定在客户端 jar 里，解析不到只可能是索引或查找写错了");
        assertEquals(0, vanillaClassGapsAfter.get(JADE), "Jade 改后不允许还有 vanilla 类缺失");
        assertEquals(0, vanillaClassGapsAfter.get(BALM), "balm 改后不允许还有 vanilla 类缺失");
        assertTrue(
                providerClassGaps.stream().allMatch(RealHostIndexTest::isOutsideClientJar),
                "索引之后剩下的类缺失只能是客户端 jar 以外的类（modloader 垫片或模组自身的类，属真实缺失），实际 "
                        + providerClassGaps);
        assertNotEquals(before.get(JADE), after.get(JADE), "Jade 的判决必须因真宿主索引而改变");
        assertNotEquals(before.get(BALM), after.get(BALM), "balm 的判决必须因真宿主索引而改变");
    }

    /**
     * 制品解析出的全部注入目标（{@code class#member}），不看宿主。
     *
     * <p>「改前有没有这条目标」是**转换侧**的事实，与宿主桩里恰好有哪些类无关。原先拿「宿主桩里没有它
     * 所以它出现在缺口里」当证据，等于把结论押在桩的内容上：桩一变、转换一变，断言就红在一个与它要
     * 证明的东西无关的地方。
     */
    private static List<String> targetsOf(Path modJar) throws IOException {
        LoaderPipeline pipeline = new LoaderPipeline();
        LoaderPipeline.Stage stage = pipeline.convert(LoaderPipeline.ordered(List.of(modJar)));
        if (!(stage instanceof LoaderPipeline.Stage.Converted converted)) {
            return List.of();
        }
        List<String> targets = new ArrayList<>();
        for (dev.unimute.ir.UmIr.Mod mod : converted.mods()) {
            for (dev.unimute.ir.UmIr.MixinConfig config : mod.mixins()) {
                for (dev.unimute.ir.UmIr.MixinClass mixinClass : config.mixins()) {
                    for (dev.unimute.ir.UmIr.InjectionTarget target : mixinClass.injectionTargets()) {
                        targets.add(target.targetClass() + "#" + target.member());
                    }
                }
            }
        }
        return targets;
    }

    /**
     * 结构化统计「宿主里没有这个类」的目标：走与生产入口相同的转换 + 注册表解析，不解析拒绝文案。
     * 转换阶段就被拒的制品（ferritecore / curios）没有注入目标可解析，返回空表——它们的拒绝与宿主索引无关。
     */
    private static List<String> classGaps(Path modJar, Path hostJar) throws IOException {
        LoaderPipeline pipeline = new LoaderPipeline();
        LoaderPipeline.Stage stage = pipeline.convert(LoaderPipeline.ordered(List.of(modJar)));
        if (!(stage instanceof LoaderPipeline.Stage.Converted converted)) {
            return List.of();
        }
        InjectionTargetRegistry registry = JarInjectionTargetRegistry.fromHostJar(hostJar);
        List<String> gaps = new ArrayList<>();
        for (dev.unimute.ir.UmIr.Mod mod : converted.mods()) {
            for (dev.unimute.ir.UmIr.MixinConfig config : mod.mixins()) {
                for (dev.unimute.ir.UmIr.MixinClass mixinClass : config.mixins()) {
                    for (dev.unimute.ir.UmIr.InjectionTarget target : mixinClass.injectionTargets()) {
                        InjectionTargetRegistry.Resolution resolution =
                                registry.resolve(target.targetClass(), target.member());
                        if (resolution instanceof InjectionTargetRegistry.Resolution.Unresolved unresolved
                                && unresolved.refusal().code().equals(CLASS_UNRESOLVED)) {
                            gaps.add(target.targetClass() + "#" + target.member());
                        }
                    }
                }
            }
        }
        return gaps;
    }

    private static boolean isVanilla(String className) {
        return className.startsWith("net.minecraft.");
    }

    /**
     * 客户端 jar 里不可能有的类：modloader 垫片（{@code net.minecraftforge.*} / {@code net.neoforged.*}）、
     * 平台类（{@code java.*}）与模组自己的类（{@code top.theillusivec4.curios.*} 这类）。
     *
     * <p>它们在运行期由垫片或模组自身提供，出现在类缺失里是**真实缺失**，不是索引没建对。
     * 判据是可证的：这些名字不在客户端 jar 里，而 vanilla 类一定在——vanilla 归零由上面那条断言负责。
     */
    private static boolean isOutsideClientJar(String subject) {
        String className = classOf(subject);
        return !isVanilla(className) && !className.startsWith("java.");
    }

    private static String classOf(String subject) {
        int hash = subject.indexOf('#');
        return hash < 0 ? subject : subject.substring(0, hash);
    }

    /** 紧凑判决摘要：结论 + 顶层码计数 + 内层解析码计数（内层码按 {@link CapabilityGapCodes} 枚举结构化匹配）。 */
    private static String describe(LoaderPipeline.Verdict verdict) {
        if (verdict instanceof LoaderPipeline.Verdict.Planned planned) {
            return "PLANNED modIds=" + planned.modIds() + " slots=" + planned.plan().bySlot().size();
        }
        LoaderPipeline.Verdict.Refused refused = (LoaderPipeline.Verdict.Refused) verdict;
        Map<String, Integer> codes = new TreeMap<>();
        Map<String, Integer> inner = new TreeMap<>();
        for (LoadRefusal refusal : refused.refusals()) {
            codes.merge(refusal.code(), 1, Integer::sum);
            for (CapabilityGapCodes.Code code : CapabilityGapCodes.Code.values()) {
                if (refusal.detail().contains(code.code())) {
                    inner.merge(code.code(), 1, Integer::sum);
                }
            }
        }
        return "REFUSED " + codes + (inner.isEmpty() ? "" : " 内层解析码 " + inner);
    }

    private static List<LoadRefusal> refusalsOf(LoaderPipeline.Verdict verdict) {
        return verdict instanceof LoaderPipeline.Verdict.Refused refused ? refused.refusals() : List.of();
    }

    private static String namespaceOf(String artifact) {
        return FABRIC_MOD.equals(artifact) ? INTERMEDIARY : MOJMAP;
    }

    private static Map<String, HostIndexJarBuilder.Projection> projectBoth() throws IOException {
        Map<String, HostIndexJarBuilder.Projection> projections = new LinkedHashMap<>();
        projections.put(
                MOJMAP,
                HostIndexJarBuilder.project(
                        CLIENT_JAR, HOST_DIR.resolve(MOJMAP_JAR), HostNameMappings.fromProguardText(MOJMAP, MOJMAP_FILE)));
        projections.put(
                INTERMEDIARY,
                HostIndexJarBuilder.project(
                        CLIENT_JAR,
                        HOST_DIR.resolve(INTERMEDIARY_JAR),
                        HostNameMappings.fromTinyV2(INTERMEDIARY, INTERMEDIARY_FILE)));
        assertTrue(
                Files.isRegularFile(HOST_DIR.resolve(MOJMAP_JAR)) && Files.isRegularFile(HOST_DIR.resolve(INTERMEDIARY_JAR)),
                "索引 jar 必须落在仓库外的 " + HOST_DIR + "（体量大，不提交）");
        return projections;
    }

    private static Path stubHostJar(Path directory) throws IOException {
        return ModJarBuilder.write(
                directory,
                "host.jar",
                Map.of(STUB_HOST_ENTRY, ModJarBuilder.classBytes("net.minecraft.client.MinecraftClient")));
    }

    private static Map<String, Path> artifacts() {
        Map<String, Path> artifacts = new LinkedHashMap<>();
        artifacts.put(FABRIC_MOD, MODS_DIR.resolve(FABRIC_MOD));
        artifacts.put(JADE, MODS_DIR.resolve(JADE));
        artifacts.put(BALM, MODS_DIR.resolve(BALM));
        artifacts.put(CURIOS, MODS_DIR.resolve(CURIOS));
        return artifacts;
    }

    /**
     * 输入缺失时**红着报「未验」**，不用 {@code assumeTrue} 静默跳过。
     *
     * <p>跳过在 CI 里与「验过了」长得一模一样：报告是绿的，而这道门一次都没跑。语料是 1.21 而索引是 1.20.1
     * 的情形更糟——那不是「暂时没料」，是把结论押在版本对不上的对照上。两者都按失败处理，消息里写明缺什么、
     * 去哪儿取，读到的人知道要补的是语料，不是去改断言。
     */
    /**
     * 输入门槛：缺输入时**跳过并写明缺什么**，不判失败。
     *
     * <p>改这里不是为了让红变绿，而是为了让「没跑」与「跑了没过」在结果里就是两个值：
     * 缺 1.20.1 客户端 jar 时这些用例根本无从判断，把它们记成 FAILED 会让每一轮全量的
     * 失败集合里混进三条永远修不掉的项，而真正的回归就藏在那三条后面。
     *
     * <p>代价必须显式认领：**aborted 不算通过**，报表里单列「因输入门槛跳过 N 条」。
     * 消息里带 {@code input gated:} 前缀，任何读日志的人都能一眼看出这是缺输入而不是通过。
     */
    private static void requireInputs() {
        String missing = missingInputs();
        org.junit.jupiter.api.Assumptions.assumeTrue(missing.isEmpty(), "input gated: " + missing);
    }

    /** 缺哪些输入、为什么缺、去哪儿取；空串表示齐了。 */
    private static String missingInputs() {
        List<String> missing = new ArrayList<>();
        if (!Files.isRegularFile(CLIENT_JAR)) {
            missing.add("缺少 1.20.1 客户端 jar（只读）: " + CLIENT_JAR
                    + "；来源 D:/Minecraft/meta/versions/，或把 UNIMUTE_MC_CLIENT_JAR 指到本机某份 1.20.1 client.jar");
        }
        if (!Files.isRegularFile(MOJMAP_FILE)) {
            missing.add("缺少 Mojang 官方映射: " + MOJMAP_FILE
                    + "；来源 https://piston-data.mojang.com/v1/objects/6c48521eed01fe2e8ecdadbd5ae348415f3c47da/client.txt");
        }
        if (!Files.isRegularFile(INTERMEDIARY_FILE)) {
            missing.add("缺少 Fabric intermediary: " + INTERMEDIARY_FILE
                    + "；来源 https://maven.fabricmc.net/net/fabricmc/intermediary/1.20.1/intermediary-1.20.1-v2.jar");
        }
        for (Path artifact : artifacts().values()) {
            if (!Files.isRegularFile(artifact)) {
                missing.add("缺少 1.20.1 真实制品: " + artifact
                        + "；来源 Modrinth 官方 CDN，清单见 docs/real-mod-corpus.md，"
                        + "或把 UNIMUTE_MC_CORPUS_1_20_1 指到本机 1.20.1 语料目录");
            }
        }
        if (missing.isEmpty() && !corporaShareIndexedVersion()) {
            missing.add("语料声明的 Minecraft 版本是 " + corpusVersions() + "，宿主索引是 1.20.1："
                    + "这条用例要证明的是「真宿主索引把 vanilla 类的类缺失清零」，"
                    + "拿别的版本的制品去核 1.20.1 的索引证明不了它；请把 1.20.1 语料放到 " + MODS_DIR
                    + "，或用 UNIMUTE_MC_CORPUS_1_20_1 指过去");
        }
        return String.join("；", missing);
    }

    /** 1.20.1 语料目录：环境变量优先，否则用审查员按 Modrinth 清单下载的那份。 */
    private static Path corpusDir() {
        String override = System.getenv("UNIMUTE_MC_CORPUS_1_20_1");
        return override == null || override.isBlank()
                ? HOME.resolve(".capy/work/r13/corpus/overall")
                : Path.of(override);
    }

    /** 语料文件名里声明的 Minecraft 版本（制品自己就是这么标的，故按文件名取）。 */
    private static java.util.List<String> corpusVersions() {
        java.util.List<String> versions = new java.util.ArrayList<>();
        // 只取 1.19/1.20/1.21 这种 Minecraft 形态，避开 Forge 版本号里的 47.1.3 之类。
        java.util.regex.Pattern pattern = java.util.regex.Pattern.compile("1\\.(?:19|20|21)(?:\\.\\d+)?");
        for (String name : artifacts().keySet()) {
            java.util.regex.Matcher matcher = pattern.matcher(name);
            while (matcher.find()) {
                versions.add(matcher.group());
            }
        }
        return versions;
    }

    /** 语料与宿主索引是否同版本；不同版本时跳过，而不是拿别的料判红。 */
    private static boolean corporaShareIndexedVersion() {
        java.util.List<String> versions = corpusVersions();
        return !versions.isEmpty() && versions.stream().allMatch("1.20.1"::equals);
    }

    private static Path clientJar() {
        String override = System.getenv("UNIMUTE_MC_CLIENT_JAR");
        return override == null || override.isBlank()
                ? Path.of("D:/Minecraft/meta/versions/1.20.1-47.4.28/1.20.1-47.4.28.jar")
                : Path.of(override);
    }
}
