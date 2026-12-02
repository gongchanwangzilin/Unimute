package dev.unimute.preflight.version;

import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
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
        for (String name : new String[] {"artifact", "target", "namespace", "tables"}) {
            boolean absent = !options.containsKey(name) && !options.containsKey("help");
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
                "  --out      台账 JSON 的落点（可选）");
    }
}
