package dev.unimute.host.cli;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.unimute.failure.Attribution;
import dev.unimute.failure.CodeLabels;
import dev.unimute.failure.FailureClassifier;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.Refusals;
import dev.unimute.host.LoaderPipeline;
import dev.unimute.ir.UmIr;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * IDE / 启动器侧的四个 CLI 面：{@code --convert-only}、{@code --plan-only}/{@code --dry-run}、
 * {@code --gaps <jar>}、{@code --version}。
 *
 * <p>为什么单独成类而不是继续长在 {@code LoaderMain} 里：这四个开关回答的是「先别启动，先告诉我」，
 * 与启动路径（读宿主 jar、建索引、注入、执行）没有一步共用。混在同一个 parse 里，读者要先读完
 * 二十个开关才能确认「这四个不会偷偷启动游戏」。
 *
 * <p><b>输出是契约</b>：每一行都是 {@code key=value}，字段名写死在 {@code docs/loader-cli-contract.md}，
 * 顺序固定、不带时间戳与绝对路径（确定性）。
 *
 * <p><b>错误形态只有三种</b>：参数错 → 退出码 {@code 2} 并写 stderr；拒绝 → {@code REFUSED} + 带码记录；
 * 读不动 → {@link IOException} 原样抛出（由 {@code LoaderMain.execute} 折成环境故障档）。
 * 本类**不吞任何 IOException**：CLI 面「读不出来」与「拒绝」是两件事，混成一个数会让调用方
 * 把环境故障读成模组被拒。
 */
public final class CliSurface {

    /** 只转换、把 UMIR 与计划写进目录，不启动。 */
    public static final String CONVERT_ONLY_FLAG = "--convert-only";

    /** 只输出机器可读计划，不启动、不写文件。 */
    public static final String PLAN_ONLY_FLAG = "--plan-only";

    /** {@link #PLAN_ONLY_FLAG} 的同义词：IDE 侧惯用的写法。 */
    public static final String DRY_RUN_FLAG = "--dry-run";

    /** 对单个制品回答「它缺什么」，输出码 + 明细。 */
    public static final String GAPS_FLAG = "--gaps";

    /** 机器可读的版本面：五项版本身份 + 各自 sha256，取自 {@code contracts/compat.json}。 */
    public static final String VERSION_FLAG = "--version";

    /** {@link #CONVERT_ONLY_FLAG} 的产物根目录。 */
    public static final String OUT_DIR_FLAG = "--out-dir";

    /** CLI 契约版本（{@code docs/loader-cli-contract.md} 的 §1 与本类同步改）。 */
    public static final String CONTRACT_VERSION = "1";

    /** {@code contracts/compat.json} 的位置（相对工作目录；发行包里由启动脚本设属性指过去）。 */
    public static final String COMPAT_MANIFEST_RESOURCE = "contracts/compat.json";

    /** compat.json 的路径覆盖属性：测试指向临时文件；发行包里指向 dist 内的那份。 */
    public static final String COMPAT_MANIFEST_PROPERTY = "unimute.compatManifest";

    /**
     * {@code --version} 要答的五个 <b>id</b>：与 {@code contracts/compat.json} 的 {@code id} 一一对应
     * （UNIM-158 定义的 loader / umir / cli / exitCodes / tsvColumns）。**以文件里的 id 为准**，
     * 这里只是「按哪几个 id 去读」的清单；显示名不许另造一套。
     */
    public static final List<String> COMPAT_FIELDS =
            List.of("loader", "umir", "cli", "exitCodes", "tsvColumns");

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private CliSurface() {}

    /** 一次调用的形态：四个开关各一档，加上「都不是」（走正常启动路径）。 */
    sealed interface Mode permits None, VersionMode, PlanMode, ConvertMode, GapsMode {}

    record None() implements Mode {}

    record VersionMode() implements Mode {}

    record PlanMode(List<Path> jars) implements Mode {}

    record ConvertMode(List<Path> jars, Path outDir) implements Mode {}

    record GapsMode(Path artifact) implements Mode {}

    /** 一次转换的产出去向：只打印，或打印并落盘。两个分支都做事，没有「默认返回」。 */
    sealed interface Output permits Lines, WriteTo {}

    record Lines() implements Output {}

    record WriteTo(Path root) implements Output {}

    /**
     * 入口分流：四个开关有任意一个出现就由本类接管整次调用；返回空表示「没有这类开关，走正常启动路径」。
     *
     * @throws IOException 读制品或写产物失败（环境故障，不是拒绝）
     */
    public static Optional<Integer> dispatch(String[] args, PrintStream out, PrintStream err) throws IOException {
        Mode mode = modeOf(args, err);
        return switch (mode) {
            case None ignored -> Optional.empty();
            case VersionMode ignored -> Optional.of(version(out, err));
            case PlanMode planMode -> Optional.of(convertCommand(planMode.jars(), new Lines(), out, err));
            case ConvertMode convertMode ->
                    Optional.of(convertCommand(convertMode.jars(), new WriteTo(convertMode.outDir()), out, err));
            case GapsMode gapsMode -> Optional.of(gapsCommand(gapsMode.artifact(), out, err));
        };
    }

    /**
     * 解析四个开关。参数面很小，所以规则写死：开关本身、{@code --out-dir <dir>}、{@code --gaps <jar>}、
     * 若干 {@code .jar} 位置参数。与启动期开关同时出现 → 参数错（互斥的两件事）。
     */
    private static Mode modeOf(String[] args, PrintStream err) {
        List<String> flags = new ArrayList<>();
        for (String argument : args) {
            if (isModeFlag(argument)) {
                flags.add(argument);
            }
        }
        return flags.stream().findFirst().map(flag -> parseMode(flag, args, err)).orElseGet(None::new);
    }

    private static boolean isModeFlag(String argument) {
        return VERSION_FLAG.equals(argument)
                || PLAN_ONLY_FLAG.equals(argument)
                || DRY_RUN_FLAG.equals(argument)
                || CONVERT_ONLY_FLAG.equals(argument)
                || GAPS_FLAG.equals(argument);
    }

    /** 具体形态的解析：按「哪个开关先出现」定形态，其余参数按各自规则收集。 */
    private static Mode parseMode(String flag, String[] args, PrintStream err) {
        List<Path> jars = new ArrayList<>();
        Optional<Path> gapsArtifact = Optional.empty();
        Optional<Path> outDir = Optional.empty();
        boolean stray = false;
        boolean skipNext = false;
        for (String argument : args) {
            if (skipNext) {
                skipNext = false;
                continue;
            }
            if (GAPS_FLAG.equals(argument) || OUT_DIR_FLAG.equals(argument)) {
                skipNext = true;
            } else if (argument.startsWith("--")) {
                stray = stray || !isModeFlag(argument);
            } else {
                jars.add(Path.of(argument));
            }
        }
        gapsArtifact = valueOf(args, GAPS_FLAG).map(Path::of);
        outDir = valueOf(args, OUT_DIR_FLAG).map(Path::of);
        if (stray) {
            err.println("usage: " + String.join(" ", modes()) + " 不与启动期开关同时使用");
            return new VersionMode();
        }
        if (VERSION_FLAG.equals(flag)) {
            return new VersionMode();
        }
        if (GAPS_FLAG.equals(flag)) {
            return new GapsMode(gapsArtifact.orElse(Path.of("")));
        }
        if (CONVERT_ONLY_FLAG.equals(flag)) {
            return new ConvertMode(jars, outDir.orElse(Path.of("unimute-out")));
        }
        return new PlanMode(jars);
    }

    /** 取某个「带一个值」的开关的取值；没出现或后面没跟值都返回空（由调用方决定怎么报）。 */
    static Optional<String> valueOf(String[] args, String flag) {
        for (int index = 0; index < args.length - 1; index++) {
            if (flag.equals(args[index])) {
                return Optional.of(args[index + 1]);
            }
        }
        return Optional.empty();
    }

    /**
     * {@code --version}：五项版本 + 各自 sha256，读到就原样输出。
     *
     * <p><b>读不到不许退化</b>：只输出加载器版本会让 IDE 以为「契约版本也一样」，而实际是「不知道」。
     * 读不到就走带码拒绝（{@code COMPAT_MANIFEST_ABSENT}），退出码 {@code 1}。
     *
     * @throws IOException 清单存在但读不动（环境故障，与「没有这份清单」是两件事）
     */
    public static int version(PrintStream out, PrintStream err) throws IOException {
        Optional<Path> manifest = compatManifestPath();
        if (manifest.isEmpty()) {
            out.println("REFUSED");
            out.println("refusal " + Refusals.refuse(new FailureClassifier.Draft(
                    Refusals.COMPAT_MANIFEST_ABSENT,
                    "host/cli",
                    "CLS-028",
                    "没有读到 " + COMPAT_MANIFEST_RESOURCE
                            + "（找过 -D" + COMPAT_MANIFEST_PROPERTY + " 与工作目录）："
                            + "版本面答不出五项，按缺件拒绝，不退化成只答加载器版本",
                    new Attribution.LoaderInternal(
                            "host/cli/CliSurface",
                            "版本面必须一次答全五项并带各自 sha256",
                            true))));
            err.println("missing " + COMPAT_MANIFEST_RESOURCE);
            return 1;
        }
        Path path = manifest.get();
        JsonNode root = MAPPER.readTree(Files.readString(path, StandardCharsets.UTF_8));
        out.println("version contract=" + CONTRACT_VERSION + " ids=" + String.join(",", COMPAT_FIELDS));
        for (String id : COMPAT_FIELDS) {
            entryForId(root, id).ifPresentOrElse(
                    node -> out.println("version id=" + id
                            + " version=" + node.path("version").asText("")
                            + " sha256=" + shaOrAbsent(node)),
                    () -> out.println("version id=" + id + " version=absent sha256=absent"));
        }
        return 0;
    }

    private static String shaOrAbsent(JsonNode node) {
        String sha = node.path("sha256").asText("");
        return sha.isEmpty() ? "absent" : sha;
    }

    /**
     * 按 {@code id} 从 {@code contracts/compat.json} 里取一项。
     *
     * <p>两种形态都认：顶层对象以 id 为键（{@code {"loader": {...}}}），或带 {@code id} 字段的数组
     * （{@code [{"id":"loader", ...}]}，可放在 {@code values}/{@code entries}/{@code items} 容器下）。
     * 只认一种形态会把「文件换了布局」说成「没有这一项」。
     */
    static Optional<JsonNode> entryForId(JsonNode root, String id) {
        JsonNode direct = root.get(id);
        return direct != null && direct.isObject()
                ? Optional.of(direct)
                : candidates(root).filter(node -> id.equals(node.path("id").asText(""))).findFirst();
    }

    private static java.util.stream.Stream<JsonNode> candidates(JsonNode root) {
        List<JsonNode> found = new ArrayList<>();
        for (String container : List.of("values", "entries", "items")) {
            JsonNode array = root.get(container);
            if (array != null && array.isArray()) {
                array.forEach(found::add);
            }
        }
        root.forEach(found::add);
        return found.stream().filter(JsonNode::isObject);
    }

    /**
     * {@code --gaps <jar>}：对单个制品回答「它缺什么」，每条一行 {@code gap code clause subject detail}。
     *
     * @throws IOException 制品读不动（环境故障）
     */
    private static int gapsCommand(Path artifact, PrintStream out, PrintStream err) throws IOException {
        return Files.isRegularFile(artifact)
                ? gaps(artifact, out, err)
                : usageExit(err, GAPS_FLAG + " <jar>（路径不存在或不是普通文件）");
    }

    /** 参数错：退出码 2，只写 stderr——它不是拒绝，也不是崩溃。 */
    private static int usageExit(PrintStream err, String detail) {
        err.println("usage: " + detail);
        return 2;
    }

    public static int gaps(Path artifact, PrintStream out, PrintStream err) throws IOException {
        LoaderPipeline pipeline = new LoaderPipeline();
        LoaderPipeline.Stage stage = pipeline.convert(List.of(artifact.toAbsolutePath()));
        return switch (stage) {
            case LoaderPipeline.Stage.Refused refused -> refuseLines(refused, out);
            case LoaderPipeline.Stage.Converted converted -> gapLines(pipeline, converted, out);
            // CONVERT 阶段不会产出预检计划：真出现了说明装配层接错了，带码拒绝而不是当作通过。
            case LoaderPipeline.Stage.Planned planned -> unexpectedStage(out, "CONVERT 阶段返回了预检计划");
        };
    }

    private static int refuseLines(LoaderPipeline.Stage.Refused refused, PrintStream out) {
        out.println("REFUSED");
        for (LoadRefusal refusal : refused.refusals()) {
            out.println("gap code=" + refusal.code()
                    + " clause=" + clauseOf(refusal.code())
                    + " subject=" + refusal.subject()
                    + " detail=" + refusal.detail());
            out.println("refusal " + refusal);
        }
        return 1;
    }

    private static int gapLines(
            LoaderPipeline pipeline, LoaderPipeline.Stage.Converted converted, PrintStream out) {
        List<String> lines = new ArrayList<>();
        for (LoaderPipeline.ConversionGap gap : pipeline.conversionGaps()) {
            lines.add("gap code=" + gap.code()
                    + " clause=" + clauseOf(gap.code())
                    + " subject=" + gap.modId()
                    + " detail=" + gap.declaration() + " :: " + gap.reason());
        }
        for (UmIr.Mod mod : converted.mods()) {
            for (UmIr.UnmappedDeclaration unmapped : mod.unmappedDeclarations()) {
                lines.add("gap code=" + Refusals.UNMAPPED_DECLARATIONS
                        + " clause=" + clauseOf(Refusals.UNMAPPED_DECLARATIONS)
                        + " subject=" + mod.mod().id()
                        + " detail=" + unmapped.declaration() + " :: " + unmapped.reason());
            }
        }
        lines.forEach(out::println);
        out.println("PASS gaps=" + lines.size() + " mods=" + converted.mods().size());
        return 0;
    }

    /** 转换一次并按 {@link Output} 决定是否落盘；{@code --plan-only} 与 {@code --convert-only} 共用这一段。 */
    private static int convertCommand(List<Path> modJars, Output output, PrintStream out, PrintStream err)
            throws IOException {
        return modJars.isEmpty()
                ? usageExit(err, "该开关需要至少一个 <modJar>")
                : convert(modJars, output, out, err);
    }

    static int convert(List<Path> modJars, Output output, PrintStream out, PrintStream err) throws IOException {
        LoaderPipeline pipeline = new LoaderPipeline();
        LoaderPipeline.Stage stage = pipeline.convert(modJars);
        return switch (stage) {
            case LoaderPipeline.Stage.Refused refused -> refusePlanLines(refused, out);
            case LoaderPipeline.Stage.Converted converted -> plannedLines(pipeline, converted, output, out);
            case LoaderPipeline.Stage.Planned planned -> unexpectedStage(out, "CONVERT 阶段返回了预检计划");
        };
    }

    /** 阶段类型与本次调用不匹配：这是装配层的接线错，带码拒绝并写清是哪一段。 */
    private static int unexpectedStage(PrintStream out, String detail) {
        out.println("REFUSED");
        out.println("refusal " + Refusals.refuse(new FailureClassifier.Draft(
                Refusals.STAGE_OUTCOME_UNKNOWN,
                "host/cli",
                "CLS-004",
                detail,
                new Attribution.LoaderInternal(
                        "host/cli/CliSurface", "CLI 面只接受 CONVERT 阶段的两种结局", true))));
        return 1;
    }

    private static int refusePlanLines(LoaderPipeline.Stage.Refused refused, PrintStream out) {
        // 首行仍是 REFUSED：三项同看里第一条就是它，脚本先认这一行，再读下面的明细。
        out.println("REFUSED");
        out.println("plan outcome=REFUSED");
        for (LoadRefusal refusal : refused.refusals()) {
            out.println("plan refusal code=" + refusal.code()
                    + " clause=" + clauseOf(refusal.code())
                    + " subject=" + refusal.subject());
        }
        return 1;
    }

    private static int plannedLines(
            LoaderPipeline pipeline,
            LoaderPipeline.Stage.Converted converted,
            Output output,
            PrintStream out)
            throws IOException {
        List<String> lines = planLines(pipeline, converted, pipeline.conversionGaps().size());
        lines.forEach(out::println);
        return switch (output) {
            case Lines ignored -> 0;
            case WriteTo writeTo -> writeArtifacts(writeTo.root(), converted, lines, out);
        };
    }

    private static int writeArtifacts(
            Path root, LoaderPipeline.Stage.Converted converted, List<String> lines, PrintStream out)
            throws IOException {
        Files.createDirectories(root.resolve("umir"));
        Path plan = root.resolve("plan.txt");
        Files.write(plan, (String.join("\n", lines) + "\n").getBytes(StandardCharsets.UTF_8));
        out.println("wrote " + plan);
        for (UmIr.Mod mod : converted.mods()) {
            ObjectNode node = MAPPER.valueToTree(mod);
            Path file = root.resolve("umir").resolve(mod.mod().id() + ".json");
            Files.writeString(
                    file, MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(node) + "\n",
                    StandardCharsets.UTF_8);
            out.println("wrote " + file);
        }
        return 0;
    }

    /** 计划正文：字段名是契约（见 docs/loader-cli-contract.md §7.2），顺序固定。 */
    static List<String> planLines(
            LoaderPipeline pipeline, LoaderPipeline.Stage.Converted converted, int gapCount) {
        List<String> lines = new ArrayList<>();
        lines.add("plan contract=" + CONTRACT_VERSION);
        lines.add("plan target.minecraft=" + dev.unimute.convert.TargetVersion.TARGET_MINECRAFT);
        lines.add("plan target.namespace=" + pipeline.profile().runtimeNamespace());
        lines.add("plan mod.count=" + converted.mods().size());
        for (int index = 0; index < converted.mods().size(); index++) {
            UmIr.Mod mod = converted.mods().get(index);
            String prefix = "plan mod." + index;
            lines.add(prefix + ".id=" + mod.mod().id());
            lines.add(prefix + ".version=" + mod.mod().version());
            lines.add(prefix + ".loader=" + mod.sourceLoader());
            lines.add(prefix + ".side=" + mod.side());
            lines.add(prefix + ".artifact=" + mod.artifact().fileName());
            lines.add(prefix + ".entrypoints=" + mod.entrypoints().size());
            lines.add(prefix + ".mixins=" + mod.mixins().size());
            lines.add(prefix + ".dependencies=" + mod.dependencies().size());
            lines.add(prefix + ".unmapped=" + mod.unmappedDeclarations().size());
            for (UmIr.Entrypoint entrypoint : mod.entrypoints()) {
                lines.add(prefix + ".entrypoint=" + entrypoint.slot() + ":" + entrypoint.className()
                        + "#" + entrypoint.methodName());
            }
            for (UmIr.MixinConfig config : mod.mixins()) {
                lines.add(prefix + ".mixin=" + config.configId() + "@" + config.configEntry());
            }
        }
        lines.add("plan gap.count=" + gapCount);
        lines.add("plan outcome=PLANNED");
        return lines;
    }

    /** 码 → 条款：同一张标签表，拒绝码与缺口码都查它；查不到就写 {@code -}（不编一个条款号）。 */
    static String clauseOf(String code) {
        return CodeLabels.of(code).map(CodeLabels.Label::clause).orElse("-");
    }

    /**
     * 找 {@code contracts/compat.json}：优先 {@code -Dunimute.compatManifest}，其次工作目录。
     *
     * <p>只认这两处并在文档里写清：把「找不到」说成「读不出来」会让调用方查错方向。
     */
    static Optional<Path> compatManifestPath() {
        Optional<Path> workingDir = Optional.of(Path.of(COMPAT_MANIFEST_RESOURCE)).filter(CliSurface::isFile);
        // 显式给了路径就只认它：读不到 = 缺件拒绝，绝不换一个地方猜一份。
        return Optional.ofNullable(System.getProperty(COMPAT_MANIFEST_PROPERTY))
                .filter(value -> !value.isBlank())
                .map(value -> Optional.of(Path.of(value)).filter(CliSurface::isFile))
                .orElse(workingDir);
    }

    private static boolean isFile(Path path) {
        return Files.isRegularFile(path);
    }

    /** 本类认得的四个开关（不含 {@code --out-dir} 这类取值开关），文档 §1 的表格必须与它逐个对上。 */
    public static List<String> modes() {
        return List.of(CONVERT_ONLY_FLAG, PLAN_ONLY_FLAG, DRY_RUN_FLAG, GAPS_FLAG, VERSION_FLAG);
    }
}
