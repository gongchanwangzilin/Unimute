import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.unimute.convert.FabricConverter;
import dev.unimute.convert.NeoForgeConverter;
import dev.unimute.convert.SourceJar;
import dev.unimute.convert.forge.ForgeConverter;
import dev.unimute.host.LoadTrace;
import dev.unimute.ir.UmIr;
import dev.unimute.host.RuntimeKernel;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * 45 件真实制品的四层基线测量：逐件跑一次和生产入口完全相同的内核路径
 * （{@link RuntimeKernel#run}，与 {@code host/RealArtifactTraceTest} 用的是同一个驱动），
 * 把「走到哪个阶段、给出什么码、理由是什么」写成一行一条 JSON 样本。
 *
 * <p>用法：{@code java -cp <classpath> ArtifactBaselineMain <hostJar目录> <语料根目录>...}
 * 语料根目录下的 jar 按「目录名/文件名」递归收集，排序后可复现。
 *
 * <p>宿主 jar 与 {@code RealArtifactTraceTest#hostJar} 相同：只含一个合成的
 * {@code net/minecraft/client/MinecraftClient} 测试桩类。这不是笔误——生产入口此刻用的就是它，
 * 测量必须复现生产路径，而不是给制品换一个更好的宿主。
 */
public final class ArtifactBaselineMain {

    private static final String MINECRAFT_CLIENT = "net/minecraft/client/MinecraftClient";
    private static final int TICKS = 2;

    private ArtifactBaselineMain() {}

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.err.println("用法: ArtifactBaselineMain <hostJar输出目录> <语料根目录>...");
            System.exit(2);
        }
        Path host = hostJar(Path.of(args[0]));
        List<Path> jars = new ArrayList<>();
        for (int index = 1; index < args.length; index++) {
            jars.addAll(collect(Path.of(args[index])));
        }
        jars.sort((left, right) -> left.toString().compareTo(right.toString()));

        ObjectMapper mapper = new ObjectMapper();
        for (Path jar : jars) {
            System.out.println(mapper.writeValueAsString(measure(jar, host)));
        }
    }

    private static ObjectNode measure(Path jar, Path host) throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        ObjectNode node = mapper.createObjectNode();
        node.put("artifact", jar.getFileName().toString());
        node.put("group", groupOf(jar));
        node.put("path", jar.toAbsolutePath().toString().replace('\\', '/'));
        node.put("bytes", Files.size(jar));
        node.put("sha256", sha256(jar));

        RuntimeKernel.Outcome outcome;
        try {
            outcome = RuntimeKernel.run(List.of(jar), host, TICKS);
        } catch (RuntimeException error) {
            node.put("outcome", "CRASH");
            node.put("crash", error.getClass().getName() + ": " + error.getMessage());
            return node;
        }

        LoadTrace trace;
        if (outcome instanceof RuntimeKernel.Outcome.Traced traced) {
            node.put("outcome", "TRACED");
            trace = traced.trace();
            ArrayNode modIds = node.putArray("modIds");
            traced.modIds().forEach(modIds::add);
        } else if (outcome instanceof RuntimeKernel.Outcome.Refused refused) {
            node.put("outcome", "REFUSED");
            trace = refused.trace();
        } else {
            node.put("outcome", "UNKNOWN_OUTCOME");
            return node;
        }

        ArrayNode phases = node.putArray("phases");
        trace.phases().forEach(phases::add);
        node.put("phaseCount", trace.phases().size());
        node.put("eventCount", trace.events().size());
        node.put("registryCount", trace.registry().size());
        node.put("tickCount", trace.ticks().size());

        ArrayNode refusals = node.putArray("refusals");
        for (LoadTrace.RefusalEntry refusal : trace.refusals()) {
            ObjectNode entry = mapper.createObjectNode();
            entry.put("code", refusal.code());
            entry.put("kind", refusal.kind());
            entry.put("clause", refusal.clause());
            entry.put("subject", refusal.subject());
            entry.put("detail", refusal.detail());
            refusals.add(entry);
        }
        node.put("refusalCount", refusals.size());

        ArrayNode unmapped = node.putArray("unmapped");
        for (UmIr.UnmappedDeclaration declaration : unmappedOf(jar)) {
            ObjectNode entry = mapper.createObjectNode();
            entry.put("declaration", declaration.declaration());
            entry.put("pointer", declaration.pointer());
            entry.put("reason", declaration.reason());
            unmapped.add(entry);
        }
        return node;
    }

    /**
     * {@code UNMAPPED_DECLARATIONS} 的拒绝记录只带首条声明，完整清单在转换器返回的审计 UMIR 里。
     * 这里按与 {@link dev.unimute.host.LoaderPipeline} 相同的「按内容分派」规则重取一次，
     * 只为了拿到被拒绝制品的全部未映射声明——判决仍以内核那条 trace 为准。
     */
    private static List<UmIr.UnmappedDeclaration> unmappedOf(Path jar) throws IOException {
        SourceJar source;
        try {
            source = SourceJar.open(jar);
        } catch (SourceJar.ArtifactRefusal refused) {
            // 读取层就拒掉的制品没有审计 UMIR：它的理由已经在 trace 的拒绝记录里，这里不重复也不掩盖。
            return List.of();
        }
        Object outcome;
        if (source.has("fabric.mod.json")) {
            outcome = new FabricConverter().convert(source);
        } else if (source.has("META-INF/neoforge.mods.toml")) {
            outcome = new NeoForgeConverter().convert(source);
        } else if (source.has("META-INF/mods.toml")) {
            outcome = new ForgeConverter().convert(source);
        } else {
            return List.of();
        }
        if (outcome instanceof FabricConverter.Outcome.Refused refused) {
            return refused.auditIr().map(UmIr.Mod::unmappedDeclarations).orElse(List.of());
        }
        if (outcome instanceof NeoForgeConverter.Outcome.Refused refused) {
            return refused.auditIr().map(UmIr.Mod::unmappedDeclarations).orElse(List.of());
        }
        if (outcome instanceof ForgeConverter.Outcome.Refused refused) {
            return refused.auditIr().map(UmIr.Mod::unmappedDeclarations).orElse(List.of());
        }
        return List.of();
    }

    /** 分组 = 制品所在目录名（语料按加载器或验收分组组织，目录本身就是分组标签）。 */
    private static String groupOf(Path jar) {
        Path parent = jar.getParent();
        return parent == null || parent.getFileName() == null ? "unknown" : parent.getFileName().toString();
    }

    private static List<Path> collect(Path root) throws IOException {
        List<Path> jars = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(root)) {
            walk.filter(path -> path.toString().endsWith(".jar") && Files.isRegularFile(path)).forEach(jars::add);
        }
        return jars;
    }

    private static Path hostJar(Path directory) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(MINECRAFT_CLIENT + ".class", ModJarBuilder.classBytes(MINECRAFT_CLIENT));
        return ModJarBuilder.write(directory.resolve("host"), "host.jar", entries);
    }

    private static String sha256(Path file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        return HexFormat.of().formatHex(digest.digest(Files.readAllBytes(file)));
    }
}
