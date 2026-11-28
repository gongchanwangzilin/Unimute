package dev.unimute.convert.forge;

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
}
