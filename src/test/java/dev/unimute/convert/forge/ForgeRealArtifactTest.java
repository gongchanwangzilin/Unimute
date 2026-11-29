package dev.unimute.convert.forge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import dev.unimute.failure.LoadRefusal;
import dev.unimute.host.LoaderPipeline;
import dev.unimute.ir.UmIr;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 真实 Forge 1.20.1 制品端到端：语料里每一件带 {@code META-INF/mods.toml} 的制品都必须进入转换层。
 *
 * <h2>为什么走生产入口</h2>
 *
 * <p>单测只能证明「我的解析器同意我的样本」。这里给的是真实的 Modrinth 下载件与一个显式构造的宿主 jar，
 * 走 {@link LoaderPipeline#loadAgainstHostJar}（转换 → 预检 → 静态计划），因此结论是制品在装配层上到底落在
 * 「通过」还是「带具体码的拒绝」，而不是某个私有方法返回了什么。
 *
 * <h2>语料</h2>
 *
 * <p>语料在仓库外（{@code ~/.capy/work/r13/corpus/} 的 1.20.1 语料 + {@code ~/.capy/work/round4/mods/} 的
 * 1.21.1 语料），不提交进仓库；目录不在时用 {@code assumeTrue} 带着路径跳过，不静默通过。判定「是不是 Forge 制品」
 * 只看条目内容：有 {@code META-INF/mods.toml}、且没有 {@code fabric.mod.json} 与
 * {@code META-INF/neoforge.mods.toml}（后两种由各自的转换器负责，混合元数据不在本测试的判定范围内）。
 *
 * <h2>钉住什么</h2>
 *
 * <ul>
 *   <li>没有任何一件再落到 {@code SOURCE_LOADER_UNSUPPORTED}——那正是转换层要消灭的结论；</li>
 *   <li>每一件的结论都是「计划」或「带具体失败码的拒绝」，且拒绝记录里能读出它停在哪一步；</li>
 *   <li>被未映射声明拒绝的制品，审计用的部分 IR 里未映射条数与拒绝理由里的条数一致。</li>
 * </ul>
 *
 * <p>每一件的未映射条数与所处阶段都会打印成表：这张表是本次交付的验收输出，不是装饰。
 */
class ForgeRealArtifactTest {

    private static final List<Path> CORPUS_ROOTS = List.of(
            Path.of(System.getProperty("user.home"), ".capy", "work", "r13", "corpus"),
            Path.of(System.getProperty("user.home"), ".capy", "work", "round4", "mods"));

    private static final String FORGE_METADATA = "META-INF/mods.toml";
    private static final String FABRIC_METADATA = "fabric.mod.json";
    private static final String NEOFORGE_METADATA = "META-INF/neoforge.mods.toml";

    private final ForgeConverter converter = new ForgeConverter();

    @Test
    void everyRealForgeArtifactEntersTheConversionLayer(@TempDir Path directory) throws IOException {
        Map<String, Path> artifacts = realForgeArtifacts();
        assumeTrue(!artifacts.isEmpty(), "真实 Forge 语料不在本机，跳过（路径: " + CORPUS_ROOTS + "）");
        Path host = hostJar(directory.resolve("host"));

        Map<String, String> rows = new LinkedHashMap<>();
        for (Map.Entry<String, Path> artifact : artifacts.entrySet()) {
            String name = artifact.getKey();
            Path jar = artifact.getValue();
            ForgeConverter.Outcome outcome = converter.convert(jar);
            LoaderPipeline.Verdict verdict = LoaderPipeline.loadAgainstHostJar(List.of(jar), host);
            rows.put(name, describe(name, outcome, verdict));
            assertChecks(name, outcome, verdict);
        }
        System.out.println("| 制品 | 源加载器 | 未映射条数 | 结论 | 失败码 | 停在阶段 |");
        System.out.println("| --- | --- | --- | --- | --- | --- |");
        rows.values().forEach(System.out::println);

        assertTrue(rows.size() >= 15, "语料应包含两位数以上的真实 Forge 制品，实际 " + rows.size());
    }

    private void assertChecks(String name, ForgeConverter.Outcome outcome, LoaderPipeline.Verdict verdict) {
        assertFalse(
                verdict instanceof LoaderPipeline.Verdict.Refused refused
                        && refused.refusals().stream()
                                .anyMatch(refusal -> "SOURCE_LOADER_UNSUPPORTED".equals(refusal.code())),
                name + " 不得再因为「没有 Forge 转换器」被拒");
        if (outcome instanceof ForgeConverter.Outcome.Refused refused) {
            LoadRefusal refusal = refused.refusal();
            assertFalse(refusal.code().isBlank(), name + " 的拒绝必须带具体失败码");
            if ("UNMAPPED_DECLARATIONS".equals(refusal.code())) {
                UmIr.Mod audit = assertInstanceOf(
                        UmIr.Mod.class,
                        refused.auditIr().orElseThrow(),
                        name + "：以未映射声明拒绝时必须给出审计用的部分 IR");
                assertFalse(audit.unmappedDeclarations().isEmpty(), name + " 的未映射清单不得为空");
                assertTrue(
                        refusal.detail().contains("存在 " + audit.unmappedDeclarations().size() + " 条"),
                        name + "：拒绝理由里的条数必须与 IR 一致——" + refusal.detail());
            }
            return;
        }
        assertTrue(
                verdict instanceof LoaderPipeline.Verdict.Planned || verdict instanceof LoaderPipeline.Verdict.Refused,
                name + " 的装配结论必须落在计划或拒绝两类之一: " + verdict);
    }

    private String describe(String name, ForgeConverter.Outcome outcome, LoaderPipeline.Verdict verdict) {
        if (outcome instanceof ForgeConverter.Outcome.Refused refused) {
            int unmapped = refused.auditIr()
                    .map(ir -> ir.unmappedDeclarations().size())
                    .orElse(0);
            return row(name, "FORGE", unmapped, "REFUSED", refused.refusal().code(), "CONVERT");
        }
        if (verdict instanceof LoaderPipeline.Verdict.Planned) {
            return row(name, "FORGE", 0, "PLANNED", "-", "PLANNED");
        }
        LoaderPipeline.Verdict.Refused refused = assertInstanceOf(LoaderPipeline.Verdict.Refused.class, verdict);
        LoadRefusal first = refused.refusals().get(0);
        return row(name, "FORGE", 0, "REFUSED", first.code(), "PREFLIGHT");
    }

    private static String row(String name, String loader, int unmapped, String verdict, String code, String stage) {
        return "| " + name + " | " + loader + " | " + unmapped + " | " + verdict + " | " + code + " | " + stage + " |";
    }

    /** 语料里的纯 Forge 制品：文件名 → 路径，按文件名排序（确定性）。 */
    private Map<String, Path> realForgeArtifacts() throws IOException {
        Map<String, Path> artifacts = new TreeMap<>();
        for (Path root : CORPUS_ROOTS) {
            if (!Files.isDirectory(root)) {
                continue;
            }
            List<Path> jars = new ArrayList<>();
            try (var walk = Files.walk(root)) {
                walk.filter(path -> path.toString().endsWith(".jar")).forEach(jars::add);
            }
            jars.sort(Path::compareTo);
            for (Path jar : jars) {
                if (isPureForgeArtifact(jar)) {
                    artifacts.put(jar.getFileName().toString(), jar);
                }
            }
        }
        return artifacts;
    }

    private static boolean isPureForgeArtifact(Path jar) throws IOException {
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            return zip.getEntry(FORGE_METADATA) != null
                    && zip.getEntry(FABRIC_METADATA) == null
                    && zip.getEntry(NEOFORGE_METADATA) == null;
        }
    }

    /** 宿主 jar 显式构造：一条带 {@code tick()V} 的 {@code MinecraftClient} 桩，与既有真实制品测试同一口径。 */
    private static Path hostJar(Path directory) throws IOException {
        return ModJarBuilder.write(
                directory,
                "host.jar",
                Map.of(
                        "net/minecraft/client/MinecraftClient.class",
                        ModJarBuilder.classBytes("net.minecraft.client.MinecraftClient")));
    }

    /**
     * 反向自证的实体语料：{@code ~/.capy/work/round20/corpus/forge} 的 1.21.1 Forge 制品。
     *
     * <p>这组语料的产品是「多加载器同源模组」，Mixin 配置基本只写在 MANIFEST 的 {@code MixinConfigs} 里，
     * 正是容易静默丢注入的那类形态。
     */
    private static final Path ROUND20_CORPUS = Path.of(
            System.getProperty("user.home"), ".capy", "work", "round20", "corpus", "forge");

    /**
     * MANIFEST 声明与 {@code mods.toml} 声明必须等价：同一件制品，只把 MANIFEST 里的每条
     * {@code MixinConfigs} 追加成 {@code [[mixins]]}（其余字节不动），两份的结论必须一致。
     *
     * <p>这是审查员对照实验的自动化版本。对照实验里原件报「通过」而变体报 20 条未映射，
     * 唯一差别就是这条声明——若两条来源不等价，要么原件在静默丢弃注入（变体暴露了它），
     * 要么变体在编造声明；两种都不允许出现在交付里。
     */
    @Test
    void manifestMixinConfigsAndModsTomlDeclarationsAgreeOnRealArtifacts(@TempDir Path directory)
            throws IOException {
        assumeTrue(Files.isDirectory(ROUND20_CORPUS), "1.21.1 Forge 语料不在本机，跳过（路径: " + ROUND20_CORPUS + "）");
        Map<String, Path> artifacts = new TreeMap<>();
        List<Path> jars = new ArrayList<>();
        try (var walk = Files.walk(ROUND20_CORPUS)) {
            walk.filter(path -> path.toString().endsWith(".jar")).forEach(jars::add);
        }
        jars.sort(Path::compareTo);
        for (Path jar : jars) {
            List<String> manifestConfigs = manifestMixinConfigs(jar);
            if (!manifestConfigs.isEmpty()) {
                artifacts.put(jar.getFileName().toString(), jar);
            }
        }
        assumeTrue(!artifacts.isEmpty(), "语料里没有 MANIFEST 声明 Mixin 配置的制品，跳过（路径: " + ROUND20_CORPUS + "）");

        List<String> compared = new ArrayList<>();
        for (Map.Entry<String, Path> artifact : artifacts.entrySet()) {
            String name = artifact.getKey();
            Path original = artifact.getValue();
            // 变体只追加 mods.toml 里还没声明过的配置，否则重复的 [[mixins]] 是 TOML 表内重复键，
            // 两边结论的差异就会来自「重复声明」而不是「两条来源是否等价」。
            List<String> alreadyDeclared = modsTomlMixinConfigs(original);
            List<String> configs = manifestMixinConfigs(original).stream()
                    .filter(config -> !alreadyDeclared.contains(config))
                    .toList();
            if (configs.isEmpty()) {
                compared.add(name + " → mods.toml 已声明全部 MANIFEST 配置，无需造变体");
                continue;
            }
            Path variant = appendMixinTables(
                    original, directory.resolve("variant-" + name), configs);

            ForgeConverter.Outcome originalOutcome = converter.convert(original);
            ForgeConverter.Outcome variantOutcome = converter.convert(variant);

            assertEquals(
                    conclusion(variantOutcome),
                    conclusion(originalOutcome),
                    name + "：MANIFEST 声明与 mods.toml 声明必须得到同一类结论"
                            + "（两边分别 " + conclusion(originalOutcome) + " / " + conclusion(variantOutcome) + "）");
            if (originalOutcome instanceof ForgeConverter.Outcome.Converted converted) {
                UmIr.Mod variantIr = assertInstanceOf(
                                ForgeConverter.Outcome.Converted.class, variantOutcome)
                        .ir();
                assertEquals(
                        converted.ir().mixins().stream().map(UmIr.MixinConfig::configId).toList(),
                        variantIr.mixins().stream().map(UmIr.MixinConfig::configId).toList(),
                        name + "：两条来源读到的 Mixin 配置集合必须相同");
                compared.add(name + " → " + converted.ir().mixins().size() + " 份配置");
            } else {
                ForgeConverter.Outcome.Refused refused = (ForgeConverter.Outcome.Refused) originalOutcome;
                assertEquals(
                        unmappedNames(refused),
                        unmappedNames((ForgeConverter.Outcome.Refused) variantOutcome),
                        name + "：两边必须报同一组缺口");
                compared.add(name + " → " + refused.refusal().code());
            }
        }
        assertTrue(!compared.isEmpty(), "至少要对照过一件真实制品");
        System.out.println("MANIFEST/Mixins 等价对照：" + compared);
    }

    /**
     * S2 元数据交付的验收面：这 6 件真实 Forge 制品的<b>元数据拒绝</b>必须消失。
     *
     * <p>它们的改前结论（round20 基线表）全部停在元数据层：依赖块的 {@code side}/{@code type}/{@code ordering}、
     * {@code [modproperties.<modid>]}、{@code [[mods]]} 的展示性键、以及一个不属于 {@code [[mods]]} 的依赖块表头
     * （{@code xaerobetterpvp}）。
     *
     * <p>这里断言的是「不再因为元数据字段被拒」而不是「一定转换成功」：MANIFEST 的 {@code MixinConfigs} 现在
     * 真的被读了（以前是静默丢弃），于是它们的 Mixin 配置与注入注解第一次进入判定，缺口从元数据层挪到了
     * Mixin 层（例如 {@code mixinConfig.plugin}、{@code MixinClassReader} 尚未支持的注解形态）。
     * 把这种挪动写成「仍然拒绝所以没修好」是错的，写成「已转换」更是错的——所以逐件打印结论，
     * 只对元数据字段的消失下断言。
     */
    @Test
    void s2MetadataTargetArtifactsNoLongerRefusedForMetadata(@TempDir Path directory) throws IOException {
        assumeTrue(Files.isDirectory(ROUND20_CORPUS), "1.21.1 Forge 语料不在本机，跳过（路径: " + ROUND20_CORPUS + "）");
        List<String> targets = List.of(
                "ForgeConfigAPIPort-v21.1.6-1.21.1-Forge.jar",
                "ImmediatelyFast-Forge-1.6.15+1.21.1.jar",
                "jei-1.21.1-forge-19.76.1.483.jar",
                "xaerominimap-forge-1.21.1-26.6.0.jar",
                "entity_model_features-3.3.12-1.21-forge.jar",
                "entity_texture_features-7.2.7-1.21-forge.jar");
        List<String> rows = new ArrayList<>();
        List<String> stillMetadata = new ArrayList<>();
        for (String name : targets) {
            Path jar = ROUND20_CORPUS.resolve(name);
            assumeTrue(Files.isRegularFile(jar), "语料缺 " + name + "（路径: " + ROUND20_CORPUS + "）");
            ForgeConverter.Outcome outcome = converter.convert(jar);
            if (outcome instanceof ForgeConverter.Outcome.Converted converted) {
                rows.add("| " + name + " | CONVERTED | " + converted.ir().mixins().size() + " 份 Mixin 配置 | "
                        + converted.ignoredDeclarations().size() + " 条留痕 | " + converted.ir().side() + " |");
                continue;
            }
            ForgeConverter.Outcome.Refused refusal = (ForgeConverter.Outcome.Refused) outcome;
            List<String> metadataFields = refusal.auditIr()
                    .map(ir -> ir.unmappedDeclarations().stream()
                            .map(UmIr.UnmappedDeclaration::declaration)
                            .filter(ForgeRealArtifactTest::isMetadataFieldOfTheS2Scope)
                            .toList())
                    .orElse(List.of());
            rows.add("| " + name + " | REFUSED | " + refusal.refusal().code() + " | 元数据字段 "
                    + metadataFields.size() + " 条 | " + refusal.refusal().detail() + " |");
            stillMetadata.addAll(metadataFields.stream().map(field -> name + " → " + field).toList());
        }
        System.out.println("| 制品 | 结论 | 配置数 | 元数据字段缺口 | 理由 |");
        System.out.println("| --- | --- | --- | --- | --- |");
        rows.forEach(System.out::println);
        assertTrue(
                stillMetadata.isEmpty(),
                () -> "以下制品仍因 S2 范围内的元数据字段被拒: " + stillMetadata);
    }

    /** S2 负责消掉的元数据字段：依赖块的 side/type/ordering、modproperties、展示性键、外部归属的依赖块。 */
    private static boolean isMetadataFieldOfTheS2Scope(String declaration) {
        return declaration.endsWith("]].side")
                || declaration.endsWith("]].type")
                || declaration.endsWith("]].ordering")
                || declaration.startsWith("[modproperties.")
                || declaration.equals("showAsResourcePack")
                || declaration.startsWith("[[mods]].")
                || declaration.matches("\\[\\[dependencies\\.[a-z0-9_-]+]]");
    }

    private static List<String> unmappedNames(ForgeConverter.Outcome.Refused refused) {
        return refused.auditIr()
                .map(ir -> ir.unmappedDeclarations().stream()
                        .map(UmIr.UnmappedDeclaration::declaration)
                        .toList())
                .orElse(List.of());
    }

    private static String conclusion(ForgeConverter.Outcome outcome) {
        return outcome instanceof ForgeConverter.Outcome.Converted
                ? "CONVERTED"
                : "REFUSED:" + ((ForgeConverter.Outcome.Refused) outcome).refusal().code();
    }

    /**
     * 读 MANIFEST 主节里的 {@code MixinConfigs}（RFC 822：续行以单个空格开头）。
     *
     * <p>测试侧独立实现一遍，是要它当「另一份实现」用：若转换器读错了，这里的取值就与它不同，
     * 变体制品因此不会被编造出的声明污染。
     */
    private static List<String> manifestMixinConfigs(Path jar) throws IOException {
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            var entry = zip.getEntry("META-INF/MANIFEST.MF");
            if (entry == null) {
                return List.of();
            }
            String text = new String(
                    zip.getInputStream(entry).readAllBytes(), java.nio.charset.StandardCharsets.ISO_8859_1);
            List<String> attributes = new ArrayList<>();
            for (String line : text.split("\r\n|\n|\r", -1)) {
                if (line.isEmpty()) {
                    if (!attributes.isEmpty()) {
                        break;
                    }
                    continue;
                }
                if (line.startsWith(" ") && !attributes.isEmpty()) {
                    int last = attributes.size() - 1;
                    attributes.set(last, attributes.get(last) + line.substring(1));
                    continue;
                }
                if (!line.startsWith(" ")) {
                    attributes.add(line);
                }
            }
            for (String attribute : attributes) {
                int colon = attribute.indexOf(':');
                if (colon > 0 && "MixinConfigs".equalsIgnoreCase(attribute.substring(0, colon).strip())) {
                    List<String> configs = new ArrayList<>();
                    for (String raw : attribute.substring(colon + 1).split(",", -1)) {
                        String config = raw.strip();
                        if (config.startsWith("\"") && config.endsWith("\"") && config.length() >= 2) {
                            config = config.substring(1, config.length() - 1).strip();
                        }
                        if (!config.isEmpty()) {
                            configs.add(config);
                        }
                    }
                    return configs;
                }
            }
            return List.of();
        }
    }

    /** mods.toml 里 {@code [[mixins]] config=...} 已经声明过的配置路径（测试侧独立实现，用于造变体）。 */
    private static List<String> modsTomlMixinConfigs(Path jar) throws IOException {
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            var entry = zip.getEntry(FORGE_METADATA);
            if (entry == null) {
                return List.of();
            }
            String toml = new String(zip.getInputStream(entry).readAllBytes(),
                    java.nio.charset.StandardCharsets.UTF_8);
            List<String> configs = new ArrayList<>();
            for (String line : toml.split("\r\n|\n|\r", -1)) {
                java.util.regex.Matcher matcher =
                        java.util.regex.Pattern.compile("^[ \t]*config[ \t]*=[ \t]*[\"']([^\"']+)[\"']")
                                .matcher(line);
                if (matcher.find()) {
                    configs.add(matcher.group(1));
                }
            }
            return configs;
        }
    }

    /** 复制一件制品，只把给定的配置路径追加成 {@code [[mixins]]}，其余条目逐字节保留。 */
    private static Path appendMixinTables(Path source, Path target, List<String> configs) throws IOException {
        StringBuilder appended = new StringBuilder();
        for (String config : configs) {
            appended.append("\n[[mixins]]\nconfig=\"").append(config).append("\"\n");
        }
        Files.createDirectories(target.getParent());
        try (ZipFile zip = new ZipFile(source.toFile());
                java.util.zip.ZipOutputStream out = new java.util.zip.ZipOutputStream(Files.newOutputStream(target))) {
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                var entry = entries.nextElement();
                byte[] bytes = zip.getInputStream(entry).readAllBytes();
                if (FORGE_METADATA.equals(entry.getName())) {
                    bytes = (new String(bytes, java.nio.charset.StandardCharsets.UTF_8) + appended)
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8);
                }
                var copy = new java.util.zip.ZipEntry(entry.getName());
                copy.setTime(java.time.Instant.parse("2026-01-01T00:00:00Z").toEpochMilli());
                out.putNextEntry(copy);
                out.write(bytes);
                out.closeEntry();
            }
        }
        return target;
    }
}
