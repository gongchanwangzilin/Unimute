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
import java.io.InputStream;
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
 * 顺序固定、不带时间戳与绝对路径（确定性）。加字段 = 改文档同一笔；改字段名 = 破坏契约。
 *
 * <p>警告口吻沿用仓库口径：玩家可见文案里没有第一人称（{@code PlayerFacingCopyVoiceTest} 守着），
 * 这里的输出是给机器与 IDE 读的，不含面向玩家的句子。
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

    /** 机器可读的版本面：五项版本 + 各自 sha256，取自 {@code contracts/compat.json}。 */
    public static final String VERSION_FLAG = "--version";

    /** {@link #CONVERT_ONLY_FLAG} 的产物根目录。 */
    public static final String OUT_DIR_FLAG = "--out-dir";

    /** CLI 契约版本（{@code docs/loader-cli-contract.md} 的 §1 与本类同步改）。 */
    public static final String CONTRACT_VERSION = "1";

    /** {@code contracts/compat.json} 的位置覆盖（测试与开发机用；发行包里读 jar 内资源）。 */
    public static final String COMPAT_MANIFEST_RESOURCE = "contracts/compat.json";

    /** compat.json 的路径覆盖属性：测试指向临时文件，发行包不需要设置。 */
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

    /**
     * {@code --version}：五项版本 + 各自 sha256，读到就原样输出。
     *
     * <p><b>读不到不许退化</b>：只输出加载器版本会让 IDE 以为「契约版本也一样」，而实际是「不知道」。
     * 读不到就走带码拒绝（{@code COMPAT_MANIFEST_ABSENT}），退出码 {@code 1}。
     *
     * @param out 判决行出口
     * @param err 参数/环境错出口
     * @return 0 = 已输出；1 = 清单缺失（带码拒绝）
     */
    public static int version(PrintStream out, PrintStream err) {
        Optional<String> text = readCompatManifest();
        if (text.isEmpty()) {
            LoadRefusal refusal = Refusals.refuse(new FailureClassifier.Draft(
                    Refusals.COMPAT_MANIFEST_ABSENT,
                    "host/cli",
                    "CLS-028",
                    "没有读到 " + COMPAT_MANIFEST_RESOURCE
                            + "（找过 -D" + COMPAT_MANIFEST_PROPERTY + "、jar 内资源与工作目录）："
                            + "版本面答不出五项，按缺件拒绝，不退化成只答加载器版本",
                    new Attribution.LoaderInternal(
                            "host/cli/CliSurface",
                            "版本面必须一次答全五项并带各自 sha256",
                            true)));
            out.println("REFUSED");
            out.println("refusal " + refusal);
            err.println("missing " + COMPAT_MANIFEST_RESOURCE);
            return 1;
        }
        JsonNode root;
        try {
            root = MAPPER.readTree(text.get());
        } catch (IOException malformed) {
            out.println("REFUSED");
            out.println("refusal " + Refusals.refuse(new FailureClassifier.Draft(
                    Refusals.COMPAT_MANIFEST_ABSENT,
                    "host/cli",
                    "CLS-028",
                    COMPAT_MANIFEST_RESOURCE + " 读得出来但不是 JSON（" + malformed.getMessage() + "）",
                    new Attribution.LoaderInternal(
                            "host/cli/CliSurface", "版本面必须一次答全五项并带各自 sha256", true))));
            return 1;
        }
        out.println("version contract=" + CONTRACT_VERSION + " ids=" + String.join(",", COMPAT_FIELDS));
        for (String id : COMPAT_FIELDS) {
            JsonNode node = entryForId(root, id);
            if (node == null) {
                // 文件里没有这一项：行照旧打出来，值写 absent——省略整行会让调用方把「不知道」读成「不存在」。
                out.println("version id=" + id + " version=absent sha256=absent");
                continue;
            }
            String version = node.path("version").asText("");
            String sha = node.path("sha256").asText("");
            out.println("version id=" + id + " version=" + version + " sha256=" + (sha.isEmpty() ? "absent" : sha));
        }
        return 0;
    }

    /**
     * {@code --gaps <jar>}：对单个制品回答「它缺什么」，每条一行 {@code gap code clause subject detail}。
     *
     * <p>两种结局都带码：转换通过的填缺口明细（能力缺口），被拒的直接印拒绝记录（那是「它为什么装不上」）。
     * 两种都用同一组字段名，IDE 侧不需要为「通过」与「拒绝」写两个解析器。
     */
    public static int gaps(Path artifact, PrintStream out, PrintStream err) {
        if (!Files.isRegularFile(artifact)) {
            err.println("usage: " + GAPS_FLAG + " <jar>（路径不存在或不是普通文件）: " + artifact);
            return 2;
        }
        LoaderPipeline pipeline = new LoaderPipeline();
        LoaderPipeline.Stage stage;
        try {
            stage = pipeline.convert(List.of(artifact.toAbsolutePath()));
        } catch (IOException unreadable) {
            err.println("unreadable " + artifact + ": " + unreadable.getMessage());
            return 2;
        }
        if (stage instanceof LoaderPipeline.Stage.Refused refused) {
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
        LoaderPipeline.Stage.Converted converted = (LoaderPipeline.Stage.Converted) stage;
        int gaps = 0;
        for (LoaderPipeline.ConversionGap gap : pipeline.conversionGaps()) {
            out.println("gap code=" + gap.code()
                    + " clause=" + clauseOf(gap.code())
                    + " subject=" + gap.modId()
                    + " detail=" + gap.declaration() + " :: " + gap.reason());
            gaps++;
        }
        for (UmIr.Mod mod : converted.mods()) {
            for (UmIr.UnmappedDeclaration unmapped : mod.unmappedDeclarations()) {
                out.println("gap code=" + Refusals.UNMAPPED_DECLARATIONS
                        + " clause=" + clauseOf(Refusals.UNMAPPED_DECLARATIONS)
                        + " subject=" + mod.mod().id()
                        + " detail=" + unmapped.declaration() + " :: " + unmapped.reason());
                gaps++;
            }
        }
        out.println("PASS gaps=" + gaps + " mods=" + converted.mods().size());
        return 0;
    }

    /** {@code --plan-only} / {@code --dry-run}：把「会发生什么」打成机器可读计划，不写文件、不启动。 */
    public static int plan(List<Path> modJars, PrintStream out, PrintStream err) {
        return runConversion(modJars, out, err, Optional.empty());
    }

    /**
     * {@code --convert-only}：转换并把 UMIR 与计划写进 {@code outDir}，不启动。
     *
     * <p>产物：{@code <outDir>/plan.txt}（与 {@code --plan-only} 同一份内容）、
     * {@code <outDir>/umir/<modId>.json}（每个放行制品一份，Jackson 直出 {@link UmIr.Mod} 的全部字段）。
     */
    public static int convertOnly(List<Path> modJars, Path outDir, PrintStream out, PrintStream err) {
        if (modJars.isEmpty()) {
            err.println("usage: " + CONVERT_ONLY_FLAG + " 需要至少一个 <modJar>");
            return 2;
        }
        return runConversion(modJars, out, err, Optional.of(outDir));
    }

    private static int runConversion(
            List<Path> modJars, PrintStream out, PrintStream err, Optional<Path> outDir) {
        if (modJars.isEmpty()) {
            err.println("usage: 该开关需要至少一个 <modJar>");
            return 2;
        }
        LoaderPipeline pipeline = new LoaderPipeline();
        LoaderPipeline.Stage stage;
        try {
            stage = pipeline.convert(modJars);
        } catch (IOException unreadable) {
            err.println("unreadable mods: " + unreadable.getMessage());
            return 2;
        }
        if (stage instanceof LoaderPipeline.Stage.Refused refused) {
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
        LoaderPipeline.Stage.Converted converted = (LoaderPipeline.Stage.Converted) stage;
        List<String> lines = planLines(pipeline, converted, pipeline.conversionGaps().size());
        lines.forEach(out::println);
        if (outDir.isEmpty()) {
            return 0;
        }
        Path root = outDir.get().toAbsolutePath();
        try {
            Files.createDirectories(root.resolve("umir"));
            Files.write(root.resolve("plan.txt"), (String.join("\n", lines) + "\n").getBytes(StandardCharsets.UTF_8));
            out.println("wrote " + root.resolve("plan.txt"));
            for (UmIr.Mod mod : converted.mods()) {
                ObjectNode node = MAPPER.valueToTree(mod);
                Path file = root.resolve("umir").resolve(mod.mod().id() + ".json");
                Files.writeString(file, MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(node) + "\n",
                        StandardCharsets.UTF_8);
                out.println("wrote " + file);
            }
        } catch (IOException unwritable) {
            err.println("cannot write " + root + ": " + unwritable.getMessage());
            return 2;
        }
        return 0;
    }

    /** 计划正文：字段名是契约（见 docs/loader-cli-contract.md §4），顺序固定。 */
    static List<String> planLines(
            LoaderPipeline pipeline, LoaderPipeline.Stage.Converted converted, int gapCount) {
        List<String> lines = new ArrayList<>();
        lines.add("plan contract=" + CONTRACT_VERSION);
        lines.add("plan target.minecraft=" + dev.unimute.convert.TargetVersion.TARGET_MINECRAFT);
        lines.add("plan target.namespace=" + pipeline.profile().runtimeNamespace());
        lines.add("plan mod.count=" + converted.mods().size());
        int index = 0;
        for (UmIr.Mod mod : converted.mods()) {
            lines.add("plan mod." + index + ".id=" + mod.mod().id());
            lines.add("plan mod." + index + ".version=" + mod.mod().version());
            lines.add("plan mod." + index + ".loader=" + mod.sourceLoader());
            lines.add("plan mod." + index + ".side=" + mod.side());
            lines.add("plan mod." + index + ".artifact=" + mod.artifact().fileName());
            lines.add("plan mod." + index + ".entrypoints=" + mod.entrypoints().size());
            lines.add("plan mod." + index + ".mixins=" + mod.mixins().size());
            lines.add("plan mod." + index + ".dependencies=" + mod.dependencies().size());
            lines.add("plan mod." + index + ".unmapped=" + mod.unmappedDeclarations().size());
            for (UmIr.Entrypoint entrypoint : mod.entrypoints()) {
                lines.add("plan mod." + index + ".entrypoint=" + entrypoint.slot() + ":" + entrypoint.className()
                        + "#" + entrypoint.methodName());
            }
            for (UmIr.MixinConfig config : mod.mixins()) {
                lines.add("plan mod." + index + ".mixin=" + config.configId() + "@" + config.configEntry());
            }
            index++;
        }
        lines.add("plan gap.count=" + gapCount);
        lines.add("plan outcome=PLANNED");
        return lines;
    }

    /**
     * 按 {@code id} 从 {@code contracts/compat.json} 里取一项。
     *
     * <p>两种形态都认：顶层对象以 id 为键（{@code {"loader": {...}}}），或顶层数组 / 对象里带 {@code id} 字段
     * （{@code [{"id":"loader", ...}]}）。只认一种形态会把「文件换了布局」说成「没有这一项」。
     */
    static JsonNode entryForId(JsonNode root, String id) {
        if (root == null) {
            return null;
        }
        JsonNode direct = root.get(id);
        if (direct != null && direct.isObject()) {
            return direct;
        }
        for (String container : List.of("values", "entries", "items")) {
            JsonNode array = root.get(container);
            if (array != null && array.isArray()) {
                for (JsonNode candidate : array) {
                    if (id.equals(candidate.path("id").asText(""))) {
                        return candidate;
                    }
                }
            }
        }
        if (root.isArray()) {
            for (JsonNode candidate : root) {
                if (id.equals(candidate.path("id").asText(""))) {
                    return candidate;
                }
            }
        }
        return null;
    }

    /** 码 → 条款：同一张标签表，拒绝码与缺口码都查它；查不到就写 {@code -}（不编一个条款号）。 */
    static String clauseOf(String code) {
        return CodeLabels.of(code).map(CodeLabels.Label::clause).orElse("-");
    }

    /**
     * 找 {@code contracts/compat.json}：优先 {@code -Dunimute.compatManifest}，其次 jar 内资源，最后工作目录。
     *
     * <p>三处都找过才算「读不到」——只找一处就报缺失，是把「读法不对」说成「文件没有」。
     */
    static Optional<String> readCompatManifest() {
        String property = System.getProperty(COMPAT_MANIFEST_PROPERTY);
        if (property != null && !property.isBlank()) {
            Path explicit = Path.of(property);
            if (!Files.isRegularFile(explicit)) {
                return Optional.empty();
            }
            try {
                return Optional.of(Files.readString(explicit, StandardCharsets.UTF_8));
            } catch (IOException unreadable) {
                return Optional.empty();
            }
        }
        try (InputStream bundled = CliSurface.class.getClassLoader().getResourceAsStream(COMPAT_MANIFEST_RESOURCE)) {
            if (bundled != null) {
                return Optional.of(new String(bundled.readAllBytes(), StandardCharsets.UTF_8));
            }
        } catch (IOException unreadable) {
            return Optional.empty();
        }
        Path working = Path.of(COMPAT_MANIFEST_RESOURCE);
        if (Files.isRegularFile(working)) {
            try {
                return Optional.of(Files.readString(working, StandardCharsets.UTF_8));
            } catch (IOException unreadable) {
                return Optional.empty();
            }
        }
        return Optional.empty();
    }

    /** 本类认得的四个开关（不含 {@code --out-dir} 这类取值开关），文档 §1 的表格必须与它逐个对上。 */
    public static List<String> modes() {
        return List.of(CONVERT_ONLY_FLAG, PLAN_ONLY_FLAG, DRY_RUN_FLAG, GAPS_FLAG, VERSION_FLAG);
    }

    /**
     * 入口分流：四个开关有任意一个出现就由本类接管整次调用，返回空表示「没有这类开关，走正常启动路径」。
     *
     * <p>参数面很小，所以这里的解析规则写死：开关本身、{@code --out-dir <dir>}、{@code --gaps <jar>}、
     * 若干个 {@code .jar} 位置参数。其余开关（{@code --run}/{@code --mappings} 等）与这四个同时出现 →
     * 退出码 {@code 2}，因为「只转换」与「真启动」是互斥的两件事，混着给只能说明调用方不清楚要哪个。
     *
     * @return 已处理时的退出码；未出现这四个开关时返回空
     */
    public static Optional<Integer> dispatch(String[] args, PrintStream out, PrintStream err) {
        boolean requested = false;
        for (String argument : args) {
            if (VERSION_FLAG.equals(argument) || PLAN_ONLY_FLAG.equals(argument) || DRY_RUN_FLAG.equals(argument)
                    || CONVERT_ONLY_FLAG.equals(argument) || GAPS_FLAG.equals(argument)) {
                requested = true;
                break;
            }
        }
        if (!requested) {
            return Optional.empty();
        }
        boolean versionWanted = false;
        boolean planWanted = false;
        boolean convertWanted = false;
        Path gapsArtifact = null;
        Path outDir = null;
        List<Path> jars = new ArrayList<>();
        for (int index = 0; index < args.length; index++) {
            String argument = args[index];
            switch (argument) {
                case VERSION_FLAG -> versionWanted = true;
                case PLAN_ONLY_FLAG, DRY_RUN_FLAG -> planWanted = true;
                case CONVERT_ONLY_FLAG -> convertWanted = true;
                case GAPS_FLAG -> {
                    if (index + 1 >= args.length) {
                        err.println("usage: " + GAPS_FLAG + " <jar>");
                        return Optional.of(2);
                    }
                    gapsArtifact = Path.of(args[++index]);
                }
                case OUT_DIR_FLAG -> {
                    if (index + 1 >= args.length) {
                        err.println("usage: " + OUT_DIR_FLAG + " <dir>");
                        return Optional.of(2);
                    }
                    outDir = Path.of(args[++index]);
                }
                default -> {
                    if (argument.startsWith("--")) {
                        err.println("unknown option: " + argument + " (只认得 " + String.join(" ", modes())
                                + " 与 " + OUT_DIR_FLAG + ")");
                        return Optional.of(2);
                    }
                    jars.add(Path.of(argument));
                }
            }
        }
        if (!versionWanted && !planWanted && !convertWanted && gapsArtifact == null) {
            return Optional.empty();
        }
        if (versionWanted) {            if (jars.size() != 0 || gapsArtifact != null) {
                err.println(VERSION_FLAG + " 不接受制品参数");
                return Optional.of(2);
            }
            return Optional.of(version(out, err));
        }
        if (gapsArtifact != null) {
            return Optional.of(gaps(gapsArtifact, out, err));
        }
        if (convertWanted) {
            return Optional.of(convertOnly(jars, outDir == null ? Path.of("unimute-out") : outDir, out, err));
        }
        return Optional.of(plan(jars, out, err));
    }
}
