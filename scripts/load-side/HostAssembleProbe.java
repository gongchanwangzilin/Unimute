// 装载面读数：走产品的装配入口（HostLauncher.assemble），读它返回的那一份 LoadReport。
//
// 为什么不是一个「只走到 plan 为止」的脚本：计划的 PASS 说「算得出来」，装载的 PASS 说「交进宿主且缺口为 0」，
// 两件事。这里**不重写装配**——assemble 就是 launch 起游戏之前走的那同一段（launch = assemble + 入口点 + Main）。
//
// 用法（单文件源码模式，JDK 11+）：
//   java --class-path "<loader dist classpath>" scripts/load-side/HostAssembleProbe.java \
//        --host <client.jar> --mappings <tiny> --libraries <dir-or-jar> --artifact <mod.jar> \
//        [--game-dir <dir>] [--strict] [--out <file>]
//
// 输出（一行一条，稳定可解析）：
//   LOAD artifact=<file> gaps=<n> total=<n> loaded=<n> assembled=<true|false>
//   LOAD_REFUSED artifact=<file> code=<code> detail=<一行>
//   LOAD_NOT_RUN artifact=<file> reason=<一行>
//
// 退出码：0 = 判出来了（gaps 可能是 0 也可能 >0，由调用方按 gaps 分类）
//         1 = 加载器带码拒绝     3 = 没跑起来（输入不可读 / 装配抛了非拒绝异常）
//         2 = 用法错

import dev.unimute.host.HostLauncher;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class HostAssembleProbe {

    public static void main(String[] args) {
        String host = null;
        String mappings = null;
        String libraries = null;
        String artifact = null;
        String gameDir = null;
        String outFile = null;
        boolean strict = false;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--host" -> host = next(args, ++i, "--host");
                case "--mappings" -> mappings = next(args, ++i, "--mappings");
                case "--libraries" -> libraries = next(args, ++i, "--libraries");
                case "--artifact" -> artifact = next(args, ++i, "--artifact");
                case "--game-dir" -> gameDir = next(args, ++i, "--game-dir");
                case "--out" -> outFile = next(args, ++i, "--out");
                case "--strict" -> strict = true;
                default -> {
                    System.err.println("LOAD_PROBE_USAGE unknown-argument=" + args[i]);
                    System.exit(2);
                }
            }
        }
        if (host == null || mappings == null || libraries == null || artifact == null) {
            System.err.println("LOAD_PROBE_USAGE need --host --mappings --libraries --artifact");
            System.exit(2);
        }
        String name = Path.of(artifact).getFileName().toString();
        List<String> lines = new ArrayList<>();
        List<String> gameArgs = new ArrayList<>();
        if (gameDir != null) {
            gameArgs.add("--gameDir");
            gameArgs.add(gameDir);
        }
        try {
            HostLauncher.Assembly assembled = HostLauncher.assemble(
                    List.copyOf(gameArgs),
                    Path.of(host),
                    Path.of(mappings),
                    libraryRoots(libraries),
                    List.of(Path.of(artifact)),
                    strict,
                    lines::add);
            var report = assembled.report();
            var summary = report.summary();
            boolean assembledOk = report.assembled();
            // 两个数不是一回事，名字必须分开：`gap-artifacts` 是「有缺口的件数」（= PARTIALLY_EFFECTIVE 件数，
            // 产品 Summary 的 gaps 就是它），`gap-lines` 是逐条明细的条数。判 PASS(load) 用前者：
            // 它等于 0 才表示每一件都是 FULLY_EFFECTIVE。
            long gapLines = report.artifacts().stream()
                    .flatMap(each -> each.details().stream())
                    .filter(detail -> detail.kind() == dev.unimute.failure.LoadReport.Kind.GAP)
                    .count();
            System.out.println("LOAD artifact=" + name
                    + " gap-artifacts=" + summary.gaps()
                    + " gap-lines=" + gapLines
                    + " total=" + summary.total()
                    + " loaded=" + summary.loaded()
                    + " assembled=" + assembledOk);
            report.nothingAssembled().ifPresent(nothing ->
                    System.out.println("LOAD_NOTHING_ASSEMBLED artifact=" + name
                            + " code=" + nothing.code() + " detail=" + oneLine(nothing.detail())));
            if (outFile != null) {
                Files.createDirectories(Path.of(outFile).toAbsolutePath().getParent());
                Files.write(Path.of(outFile), lines);
                System.out.println("LOAD_LOG artifact=" + name + " lines=" + lines.size() + " path=" + outFile);
            }
        } catch (HostLauncher.LaunchRefused refused) {
            System.out.println("LOAD_REFUSED artifact=" + name
                    + " code=" + refused.code() + " detail=" + oneLine(refused.getMessage()));
            System.exit(1);
        } catch (IOException | RuntimeException | LinkageError notRun) {
            System.out.println("LOAD_NOT_RUN artifact=" + name
                    + " reason=" + notRun.getClass().getSimpleName() + ": " + oneLine(notRun.getMessage()));
            System.exit(3);
        }
        System.exit(0);
    }

    /** `--libraries` 既接受库目录（逐层取 .jar）也接受单个 jar。 */
    private static List<Path> libraryRoots(String spec) throws IOException {
        Path root = Path.of(spec);
        if (Files.isDirectory(root)) {
            try (var walk = Files.walk(root)) {
                return walk.filter(path -> path.toString().endsWith(".jar")).sorted().toList();
            }
        }
        return List.of(root);
    }

    private static String next(String[] args, int index, String flag) {
        if (index >= args.length) {
            System.err.println("LOAD_PROBE_USAGE missing-value-for=" + flag);
            System.exit(2);
        }
        return args[index];
    }

    @SuppressWarnings("unused")
    private static String joined(String[] args) {
        return String.join(" ", Arrays.asList(args));
    }

    private static String oneLine(String text) {
        if (text == null) {
            return "<null>";
        }
        String flat = text.replace('\n', ' ').replace('\r', ' ');
        return flat.length() <= 300 ? flat : flat.substring(0, 300) + "…";
    }
}
