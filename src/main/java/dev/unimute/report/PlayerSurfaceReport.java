package dev.unimute.report;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.unimute.failure.LoadReport;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 玩家可见面的命令行入口：读一份「一次启动」的 JSON，写出五项产物，并把每份的摘要打到 stdout。
 *
 * <h2>为什么要有这个入口</h2>
 *
 * <p>玩家看得见的那一页不能只在游戏里才存在：验收要能对着一份<b>真实运行产物</b>说话，
 * 而本机不许起游戏。所以每一项都有「同一份数据 → 同一段文本」的确定性渲染，
 * 由一个不碰窗口、不碰 GL 的入口跑出来；游戏内、启动摘要、报告文件读的是同一批对象。
 *
 * <h2>输入形状（版本 1）</h2>
 *
 * <p>输入是<b>一次启动已经算好的事实</b>，不是原始 jar：这里不解析制品、不判依赖、不算冲突——
 * 那些各有产出方。缺字段的后果按「算不出来」处理，不按「没有」处理。
 *
 * <pre>
 * {
 *   "buildStamp": "Unimute dev (1.20.1) · 55a81f89",
 *   "generatedAt": "2026-12-02T06:20:00Z",
 *   "page": { "outcome": "REFUSED", "artifact": "…", "code": "…", "subject": "…",
 *             "evidence": "…", "witnesses": ["…"], "reportPath": "…", "crashPath": "…",
 *             "versions": ["minecraft=1.20.1"], "otherFacts": ["…"] }
 * }
 * </pre>
 *
 * <p>用法：{@code java dev.unimute.report.PlayerSurfaceReport <input.json> <输出目录>}。
 * 退出码：0 全部写出；2 输入缺字段（缺哪一项会打印出来）；1 写出失败（带路径与原因）。
 */
public final class PlayerSurfaceReport {

    /** 输入格式版本：形状变了要改它，读的脚本据此分辨。 */
    public static final int INPUT_VERSION = 1;

    /** 一份产物 + 它的摘要行（stdout 与报告里用的是同一句）。 */
    public record Product(String name, Path file, List<String> summary) {
        public Product {
            summary = List.copyOf(summary);
        }
    }

    private PlayerSurfaceReport() {}

    /**
     * 跑一次：读输入、写产物。
     *
     * @return 写出的产物，顺序固定
     * @throws IllegalArgumentException 输入缺必需字段（消息里点名缺哪一个）
     * @throws IOException              产物写不进去
     */
    public static List<Product> run(Path input, Path outputDirectory) throws IOException {
        String json = Files.readString(input, StandardCharsets.UTF_8);
        JsonNode root = new ObjectMapper().readTree(json);
        return render(root, outputDirectory);
    }

    /** 从已解析的输入渲染并落盘；与 {@link #run(Path, Path)} 分成两半是为了用例可以喂一份内存里的形状。 */
    public static List<Product> render(JsonNode root, Path outputDirectory) throws IOException {
        String buildStamp = text(root, "buildStamp");
        String generatedAt = text(root, "generatedAt");
        int version = root.path("inputVersion").asInt(-1);
        if (version != INPUT_VERSION) {
            throw new IllegalArgumentException("输入缺字段: inputVersion（格式版本用来分辨形状，不许缺省）；"
                    + "读到的是 " + version + "，本程序读 " + INPUT_VERSION);
        }
        Files.createDirectories(outputDirectory);
        List<Product> products = new ArrayList<>();
        JsonNode page = root.path("page");
        if (page.isObject()) {
            CrashPage crashPage = new CrashPage(new CrashPage.Facts(
                    buildStamp,
                    generatedAt,
                    CrashPage.Outcome.valueOf(text(page, "outcome")),
                    text(page, "artifact"),
                    text(page, "code"),
                    text(page, "subject"),
                    text(page, "evidence"),
                    list(page, "witnesses"),
                    text(page, "reportPath"),
                    text(page, "crashPath"),
                    list(page, "versions"),
                    list(page, "otherFacts")));
            Path file = crashPage.write(outputDirectory);
            products.add(new Product("crash-page", file, List.of(crashPage.machineLine())));
        }
        JsonNode loadReport = root.path("loadReport");
        if (loadReport.isObject()) {
            LoadReport report = LoadReport.fromJson(loadReport.toString());
            List<GapNotice.Row> rows = GapNotice.rows(report);
            List<String> lines = new ArrayList<>();
            for (GapNotice.Row row : rows) {
                lines.add(row.line());
            }
            Path file = outputDirectory.resolve(GAP_FILE);
            Files.writeString(file, String.join("\n", lines) + "\n", StandardCharsets.UTF_8);
            List<String> summary = new ArrayList<>();
            for (GapNotice.Row notice : GapNotice.notices(report)) {
                summary.add(notice.line());
            }
            if (summary.isEmpty()) {
                summary.add("本次 " + rows.size() + " 件制品，没有一件带缺口");
            }
            products.add(new Product("gaps", file, summary));
        }
        if (loadReport.isObject() && root.path("modList").isObject()) {
            LoadReport report = LoadReport.fromJson(loadReport.toString());
            List<ModListPage.Disabled> disabled = new ArrayList<>();
            for (JsonNode entry : root.path("modList").path("disabled")) {
                disabled.add(new ModListPage.Disabled(
                        text(entry, "artifact"), text(entry, "by"), text(entry, "reason")));
            }
            List<ModListPage.Row> rows = ModListPage.rows(report, disabled);
            Path file = outputDirectory.resolve(MOD_LIST_FILE);
            Files.writeString(file, ModListPage.text(rows), StandardCharsets.UTF_8);
            List<String> summary = new ArrayList<>();
            summary.add("共 " + rows.size() + " 件，禁用 " + disabled.size() + " 件");
            for (ModListPage.Row row : rows) {
                if (row.code() != null) {
                    summary.add(row.artifact() + " → " + row.code());
                }
            }
            products.add(new Product("mod-list", file, summary));
        }
        JsonNode resources = root.path("resources");
        if (resources.isObject()) {
            List<ResourceOverlay.Source> sources = new ArrayList<>();
            for (JsonNode entry : resources.path("sources")) {
                List<String> entries = new ArrayList<>();
                for (JsonNode item : entry.path("entries")) {
                    entries.add(item.asText());
                }
                sources.add(new ResourceOverlay.Source(
                        text(entry, "name"),
                        ResourceOverlay.Layer.valueOf(text(entry, "layer")),
                        entry.path("packFormat").asInt(-1),
                        entries));
            }
            ResourceOverlay.Report overlay =
                    ResourceOverlay.report(sources, resources.path("expectedPackFormat").asInt(-1));
            Path file = outputDirectory.resolve(OVERLAY_FILE);
            Files.writeString(file, ResourceOverlay.text(overlay), StandardCharsets.UTF_8);
            List<String> summary = new ArrayList<>();
            summary.add("同名文件 " + overlay.collisions().size() + " 处，其中玩家资源包参与的 "
                    + overlay.playerChoices().size() + " 处");
            summary.addAll(overlay.warnings());
            products.add(new Product("resources", file, summary));
        }
        JsonNode dependencies = root.path("dependencies");
        if (dependencies.isArray()) {
            List<DependencyHints.Request> requests = new ArrayList<>();
            for (JsonNode entry : dependencies) {
                requests.add(new DependencyHints.Request(
                        text(entry, "fromMod"),
                        text(entry, "missingMod"),
                        DependencyHints.Kind.valueOf(text(entry, "kind")),
                        entry.path("requiredRange").asText(""),
                        entry.path("providedVersion").asText("")));
            }
            List<DependencyHints.Hint> hints = DependencyHints.hints(requests);
            Path file = outputDirectory.resolve(DEPENDENCY_FILE);
            Files.writeString(file, DependencyHints.text(hints), StandardCharsets.UTF_8);
            List<String> summary = new ArrayList<>();
            for (DependencyHints.Hint hint : hints) {
                summary.add(hint.missingMod() + " → " + hint.code());
            }
            products.add(new Product("dependencies", file, summary));
        }
        return List.copyOf(products);
    }

    /** 缺口那一行的产物文件名：与加载报告并列，玩家与验收脚本都按它找。 */
    public static final String GAP_FILE = "unimute-gaps.txt";

    /** 模组列表的产物文件名。 */
    public static final String MOD_LIST_FILE = "unimute-mod-list.txt";

    /** 资源与数据包叠放报告的产物文件名。 */
    public static final String OVERLAY_FILE = "unimute-overlay.txt";

    /** 依赖提示的产物文件名。 */
    public static final String DEPENDENCY_FILE = "unimute-deps.txt";

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (!value.isTextual() || value.asText().isBlank()) {
            throw new IllegalArgumentException("输入缺字段或为空: " + field + "（省掉的那一段正是读者要的）");
        }
        return value.asText();
    }

    private static List<String> list(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (value.isMissingNode() || value.isNull()) {
            return List.of();
        }
        if (!value.isArray()) {
            throw new IllegalArgumentException("输入字段必须是数组: " + field);
        }
        List<String> items = new ArrayList<>();
        for (JsonNode item : value) {
            items.add(item.asText());
        }
        return List.copyOf(items);
    }

    /**
     * 命令行：{@code <input.json> <输出目录>}。
     *
     * <p>两条拒绝都先印一行判决再退出，且 catch 以抛出收尾：这一层的读者是运维与 CI，
     * 只看到一个退出码而没有码名，等于让他们去猜「是谁拒绝了谁」。
     */
    public static void main(String[] args) throws IOException {
        if (args.length != 2) {
            System.out.println("SURFACE_REFUSED code=SURFACE_USAGE clause=- subject=arguments"
                    + " detail=需要两个参数_<input.json>_<输出目录>");
            System.exit(2);
            return;
        }
        List<Product> products;
        try {
            products = run(Path.of(args[0]), Path.of(args[1]));
        } catch (IllegalArgumentException bad) {
            System.out.println("SURFACE_REFUSED code=SURFACE_INPUT clause=- subject=" + args[0]
                    + " detail=" + bad.getMessage().replace(' ', '_'));
            System.exit(2);
            throw bad;
        }
        for (Product product : products) {
            System.out.println("UNIMUTE_SURFACE product=" + product.name() + " file=" + product.file());
            for (String line : product.summary()) {
                System.out.println("  " + line);
            }
        }
    }
}
