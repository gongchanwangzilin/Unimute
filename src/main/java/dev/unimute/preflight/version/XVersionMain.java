package dev.unimute.preflight.version;

import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 判定入口：一件制品 + 一个目标版本 → 三条结论（CALLS / MODIFIES / TARGETS），带码、带证据、进台账。
 *
 * <pre>
 *   xver --artifact &lt;jar&gt; --target &lt;versionKey&gt; --namespace &lt;ns&gt; --tables &lt;dir&gt; [--out &lt;json&gt;]
 * </pre>
 *
 * <p>三条口径写死在参数上：
 *
 * <ol>
 *   <li>{@code --target} 是**不透明的版本键**，本入口不解析它。`26.1`、`1.21.1`、`1.20.1` 走的是同一段代码，
 *       唯一的差别是取到哪张表——这就是「版本是数据，不是分支」；</li>
 *   <li>{@code --namespace} 是制品字节码的那套写法（{@code intermediary} / {@code mojmap}）。
 *       它由调用方给，不由本入口猜：格式判定归转换层（{@code LoaderClaims}），这里再判一次就是两个入口；</li>
 *   <li>退出码与仓库既有约定一致：{@code 0} 判定完成（结论本身可以是任何一条）、{@code 1} 带码中止、
 *       {@code 2} 参数错。**中止不等于判定失败**：表缺了就中止，不产出任何「不存在」的结论。</li>
 * </ol>
 */
public final class XVersionMain {

    private static final int EXIT_JUDGED = 0;
    private static final int EXIT_ABORTED = 1;
    private static final int EXIT_USAGE = 2;

    private XVersionMain() {}

    public static void main(String[] args) {
        System.exit(run(args));
    }

    /** 供用例与脚本直接调用：不退出 JVM，返回本应使用的退出码。 */
    public static int run(String[] args) {
        Map<String, String> options;
        try {
            options = parse(args);
        } catch (IllegalArgumentException error) {
            return failWith(error.getMessage());
        }
        if (options.containsKey("help")) {
            System.out.println(usage());
            return EXIT_JUDGED;
        }
        if (options.containsKey("renames")) {
            return printRenames(options);
        }
        if (options.containsKey("detect")) {
            return printDetection(options);
        }
        if (options.containsKey("conflict")) {
            return printConflict(options);
        }
        Path artifact;
        String target;
        String namespace;
        Path tables;
        try {
            artifact = Path.of(required(options, "artifact"));
            target = required(options, "target");
            namespace = required(options, "namespace");
            tables = Path.of(required(options, "tables"));
        } catch (IllegalArgumentException error) {
            return failWith(error.getMessage());
        }
        VersionTables.Loaded loaded;
        try {
            VersionTables tableSet = VersionTables.load(tables);
            if (!tableSet.hasTable(target, namespace) && tableSet.hasVersion(target)) {
                return failWith(XVersionCodes.NOT_COMPARABLE_NAMESPACE,
                        "目标 " + target + " 只有 " + tableSet.versions() + " 这些版本的 intermediary 表，"
                                + "而这件制品的字节码是 " + namespace
                                + "：两套名字之间没有投影，照答会把每一条引用都算成不存在");
            }
            loaded = tableSet.table(target, namespace);
        } catch (TableRejected rejected) {
            return failWith(rejected.code(), rejected.detail());
        } catch (IOException error) {
            return failWith(XVersionCodes.TABLE_REJECTED, "读符号表目录失败：" + tables + "（" + error + "）");
        }
        ArtifactScan.Result scan;
        try {
            scan = ArtifactScan.scan(artifact);
        } catch (IOException error) {
            return failWith(XVersionCodes.ARTIFACT_UNREADABLE, artifact + " 读不动（" + error + "）");
        }
        XVersionReport report = new XVersionReport(
                scan.artifact(),
                scan.sha256(),
                target,
                namespace,
                loaded.table().identity(),
                loaded.table().coverage(),
                loaded.source(),
                new CompatibilityJudge(loaded.table()).judge(scan),
                scan.nestedJars());
        report.lines().forEach(System.out::println);
        System.out.println(report.summaryLine());
        String out = options.get("out");
        if (out != null) {
            try {
                report.write(Path.of(out));
            } catch (IOException error) {
                return failWith(XVersionCodes.TABLE_REJECTED, "台账写不出去：" + out + "（" + error + "）");
            }
        }
        return EXIT_JUDGED;
    }

    /**
     * 唯一的中止出路：印一行带码的判决并返回中止码。
     *
     * <p>命名带 {@code failWith} 是刻意的：本仓库的静态检查把「catch 里既不抛也不进拒绝汇」判成吞异常，
     * 而这条路径的产物就是那行判决。名字与形态一致，才不用到处加弃权。
     */
    private static int failWith(String code, String detail) {
        System.out.println("xver-abort " + code + " " + XVersionCodes.label(code) + " detail=" + detail);
        return EXIT_ABORTED;
    }

    /**
     * 参数错：不是判决，是用法。与 {@link #failWith(String, String)} 同一个失败汇（SC008 只许一个名字），
     * 区别只在「有没有码」——参数错没有制品可言，给码反而会让它混进按码聚合的报表。
     */
    private static int failWith(String detail) {
        System.out.println("xver-usage " + detail);
        System.out.println(usage());
        return EXIT_USAGE;
    }

    private static Map<String, String> parse(String[] args) {
        Map<String, String> options = new LinkedHashMap<>();
        for (int index = 0; index < args.length; index++) {
            String argument = args[index];
            if ("--help".equals(argument) || "-h".equals(argument)) {
                options.put("help", "true");
                continue;
            }
            if (!argument.startsWith("--")) {
                throw new IllegalArgumentException("不认识的参数「" + argument + "」");
            }
            String name = argument.substring(2);
            if (index + 1 >= args.length) {
                throw new IllegalArgumentException("参数「" + argument + "」缺少取值");
            }
            options.put(name, args[++index]);
        }
        boolean listing = options.containsKey("help") || options.containsKey("renames") || options.containsKey("detect")
                || options.containsKey("conflict");
        String[] requiredNames;
        if (options.containsKey("detect")) {
            requiredNames = new String[] {"tables"};
        } else if (options.containsKey("conflict")) {
            requiredNames = new String[] {"tables"};
        } else if (options.containsKey("renames")) {
            requiredNames = new String[] {"namespace", "tables"};
        } else {
            requiredNames = new String[] {"artifact", "target", "namespace", "tables"};
        }
        for (String name : requiredNames) {
            boolean absent = !options.containsKey(name) && !listing;
            if (absent) {
                throw new IllegalArgumentException("缺少必填参数 --" + name);
            }
        }
        return options;
    }

    private static String required(Map<String, String> options, String name) {
        String value = options.get(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("参数 --" + name + " 为空");
        }
        return value;
    }

    private static String usage() {
        return String.join("\n",
                "用法: xver --artifact <jar> --target <versionKey> --namespace <ns> --tables <dir> [--out <json>]",
                "  --target   不透明的版本键（1.20.1 / 1.21.1 / 26.1 …）；由 manifest 的 lineage 定顺序，本入口不解析它",
                "  --namespace 制品字节码的命名空间（intermediary / mojmap）；格式判定归转换层，这里不猜",
                "  --tables   版本符号表目录（含 manifest.json）",
                "  --out      台账 JSON 的落点（可选）",
                "  --renames  <fromVersion>=<toVersion>：只列两张表之间的类名候选关系（改名 / 挪包 / 不判）",
                "             这一档不判制品，--artifact 与 --target 可以不填",
                "  --detect   <jar>：从制品自己的声明判断该打哪几张表，附证据行（--tables 必需）",
                "  --conflict <jar>：这件制品的类级引用有没有任何一个候选版本能同时满足；",
                "              判不出就答 UNPROVEN，并把见证（类 × 版本）逐条列出");
    }

    /**
     * 版本自动检测：{@code --detect <jar> --tables <dir>}。
     *
     * <p>它只回答「该打哪几张表」，不改任何判定结论；判不了就说判不了，不默认成任何一个版本。
     */
    private static int printDetection(Map<String, String> options) {
        Path artifact;
        Path tables;
        try {
            artifact = Path.of(required(options, "detect"));
            tables = Path.of(required(options, "tables"));
        } catch (IllegalArgumentException error) {
            return failWith(error.getMessage());
        }
        VersionDetect.Detection detection;
        try {
            detection = VersionDetect.detect(artifact, VersionTables.load(tables));
        } catch (TableRejected rejected) {
            return failWith(rejected.code(), rejected.detail());
        } catch (IOException error) {
            return failWith(XVersionCodes.ARTIFACT_UNREADABLE, artifact + " 读不动（" + error + "）");
        }
        for (String line : detection.evidence()) {
            System.out.println("detect-evidence " + line);
        }
        System.out.println("detect-summary " + VersionDetect.summary(detection));
        return EXIT_JUDGED;
    }

    /**
     * 冲突扫描：{@code --conflict <jar> --namespace <ns> --tables <dir>}。
     *
     * <p>它回答的不是「这件制品能不能加载」，而是「它的引用要的是不是一个不存在的版本」：
     * 若每个候选版本都装不下它的全部类级引用，而缺席的类**按版本分裂**，那就是冲突，
     * 见证是「类 A 只在 V1、类 B 只在 V2」这种可重算的最小对。
     *
     * <p>声明候选来自 {@link VersionDetect}：声明说能用、符号说只能用别的版本时，两个证据互相矛盾，
     * 这一档也记成冲突（{@link ConflictScan#KIND_DECLARED_MISMATCH}）——它比「判不了」有用得多。
     */
    private static int printConflict(Map<String, String> options) {
        Path artifact;
        Path tables;
        String namespace;
        try {
            artifact = Path.of(required(options, "conflict"));
            tables = Path.of(required(options, "tables"));
            namespace = required(options, "namespace");
        } catch (IllegalArgumentException error) {
            return failWith(error.getMessage());
        }
        VersionTables tableSet;
        VersionDetect.Detection detection;
        ConflictScan.Result result;
        try {
            tableSet = VersionTables.load(tables);
            detection = VersionDetect.detect(artifact, tableSet);
            result = ConflictScan.scan(artifact, tableSet, detection.candidates(), namespace);
        } catch (TableRejected rejected) {
            return failWith(rejected.code(), rejected.detail());
        } catch (IOException error) {
            return failWith(XVersionCodes.ARTIFACT_UNREADABLE, artifact + " 读不动（" + error + "）");
        }
        System.out.println("conflict-summary " + ConflictScan.summary(result));
        System.out.println("conflict-reason " + ConflictScan.reason(result));
        ConflictScan.witnessLines(result).forEach(System.out::println);
        return EXIT_JUDGED;
    }

    /**
     * 两张表之间的类名候选关系：{@code --renames 1.21.1=26.3-snapshot-2}。
     *
     * <p>为什么单独一档：改名是**版本之间的事实**，与「哪件制品」无关。把它挂在制品判定里，
     * 每件制品都要重算一遍同一份关系；而且一旦有了制品上下文，读者会以为这个结论依赖那件制品。
     */
    private static int printRenames(Map<String, String> options) {
        String pair = options.get("renames");
        int split = pair.indexOf('=');
        if (split <= 0 || split == pair.length() - 1) {
            return failWith("--renames 要写成 <fromVersion>=<toVersion>，现在是「" + pair + "」");
        }
        String from = pair.substring(0, split);
        String to = pair.substring(split + 1);
        String namespace = options.get("namespace");
        Path tables = Path.of(options.get("tables"));
        SymbolTable fromTable;
        SymbolTable toTable;
        try {
            VersionTables tableSet = VersionTables.load(tables);
            fromTable = tableSet.table(from, namespace).table();
            toTable = tableSet.table(to, namespace).table();
        } catch (TableRejected rejected) {
            return failWith(rejected.code(), rejected.detail());
        } catch (IOException error) {
            return failWith(XVersionCodes.TABLE_REJECTED, "读符号表目录失败：" + tables + "（" + error + "）");
        }
        List<Renames.Candidate> candidates = Renames.between(fromTable, toTable);
        for (Map.Entry<Renames.Evidence, Integer> entry : Renames.tally(candidates).entrySet()) {
            System.out.println("renames-group evidence=" + entry.getKey() + " count=" + entry.getValue());
        }
        for (Renames.Candidate candidate : candidates) {
            System.out.println("renames-candidate " + Renames.line(candidate));
        }
        System.out.println("renames-total from=" + from + " to=" + to + " namespace=" + namespace
                + " candidates=" + candidates.size());
        return EXIT_JUDGED;
    }
}
