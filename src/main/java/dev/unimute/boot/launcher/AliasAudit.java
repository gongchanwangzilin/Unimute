package dev.unimute.boot.launcher;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.unimute.boot.BootCode;
import dev.unimute.boot.BootRefusal;
import dev.unimute.boot.LaunchTarget;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 别名 json 的完整性判据：不启动游戏，只回答「照启动器的拼法，这条别名拼不拼得出一条能跑的命令行」。
 *
 * <p>为什么要有它：PCL2 用户手上那份 json 是我们交付的，而它出问题的方式全都不是"结构不合法"，
 * 是"合并之后少了东西"——父版本 client jar 没进 classpath、我们自己的 jar 少了运行时依赖、
 * 占位符没人代。这些都要真正合并一次才看得见，而这个合并过程不该以"起一次窗口"为代价。
 *
 * <p>发出拒绝时用 {@link BootCode#LAUNCHER_ALIAS_INCOMPLETE}，把缺什么逐条列出来。
 */
public final class AliasAudit {

    /** 审计报告：完整的命令行拼装结果，或逐条缺口。 */
    public record Report(String mainClass, String inheritsFrom, List<String> gaps,
                         List<String> classpath, List<String> jvmArguments, List<String> gameArguments) {

        public boolean complete() {
            return gaps.isEmpty();
        }

        /** 原样打印，方便贴进交付记录。 */
        public String render() {
            StringBuilder text = new StringBuilder();
            text.append("mainClass  : ").append(mainClass).append('\n');
            text.append("inheritsFrom: ").append(inheritsFrom.isEmpty() ? "（无）" : inheritsFrom).append('\n');
            text.append("classpath  : ").append(classpath.size()).append(" 条\n");
            text.append("jvm        : ").append(jvmArguments.size()).append(" 条\n");
            text.append("game       : ").append(gameArguments.size()).append(" 条\n");
            if (gaps.isEmpty()) {
                text.append("gaps       : 无\n");
            } else {
                text.append("gaps       :\n");
                for (String gap : gaps) {
                    text.append("  - ").append(gap).append('\n');
                }
            }
            return text.toString();
        }
    }

    private AliasAudit() {}

    /**
     * 审计一条别名。
     *
     * @param alias          别名 json
     * @param parent         父版本 json（{@code inheritsFrom} 指向的那个）
     * @param parentJar      父版本自己的 client jar
     * @param librariesRoots 库根目录
     * @throws BootRefusal 缺父版本 json、或 {@code inheritsFrom} 指错方向
     */
    public static Report audit(JsonNode alias, JsonNode parent, Path parentJar, List<Path> librariesRoots) {
        String inheritsFrom = VersionMerge.inheritsFrom(alias);
        String parentId = parent.path("id").asText("");
        if (inheritsFrom.isEmpty()) {
            throw BootRefusal.refuse(BootCode.LAUNCHER_ALIAS_INCOMPLETE,
                    "别名 json 没有 inheritsFrom；不写继承链，启动器只会看到加载器这一层，原版的库和参数一条都不会来");
        }
        if (!parentId.isEmpty() && !parentId.equals(inheritsFrom)) {
            throw BootRefusal.refuse(BootCode.LAUNCHER_ALIAS_INCOMPLETE,
                    "别名写的是 inheritsFrom=" + inheritsFrom + "，但给来的父版本是 " + parentId);
        }

        VersionMerge.Resolution resolved = VersionMerge.resolve(
                parent, alias, parentJar, librariesRoots, VersionMerge.Os.of(LaunchTarget.current()));
        List<String> gaps = new ArrayList<>();
        if (!VersionMerge.entryIsOurs(resolved.mainClass())) {
            gaps.add("mainClass 不是加载器的入口: " + resolved.mainClass());
        }
        if (!VersionMerge.carriesBootstrapMain(resolved.jvmArguments())) {
            gaps.add("JVM 参数里没有 -D" + dev.unimute.boot.UnimuteEntry.BOOTSTRAP_MAIN_PROPERTY
                    + "=…；入口拿不到真正要起的主类");
        }
        for (String missing : resolved.missingLibraries()) {
            gaps.add("缺文件: " + missing);
        }
        for (String unresolved : resolved.unresolved()) {
            gaps.add("占位符没代进去: " + unresolved);
        }
        if (!alias.path("jar").isMissingNode()) {
            gaps.add("别名写了 jar=" + alias.path("jar").asText()
                    + "；父版本 jar 由继承链给出，再写一次会让同一个 jar 同时进 classpath 与模块路径");
        }
        if (alias.has("time") || alias.has("releaseTime")) {
            gaps.add("别名写了时间戳；转换输出必须与时间无关");
        }
        return new Report(resolved.mainClass(), inheritsFrom, gaps,
                resolved.classpath().stream().map(Path::toString).toList(),
                resolved.jvmArguments(), resolved.gameArguments());
    }

    /** 干跑：把要执行的命令行原样打印出来，不启动任何进程。 */
    public static void dryRun(Report report, String javaExecutable, PrintStream out) {
        out.println("java " + javaExecutable);
        report.jvmArguments().forEach(argument -> out.println("  " + argument));
        out.println(report.mainClass());
        report.gameArguments().forEach(argument -> out.println("  " + argument));
    }

    /**
     * 命令行入口。
     *
     * <pre>
     * AliasAudit &lt;alias.json&gt; &lt;parent.json&gt; &lt;parent.jar&gt; &lt;libraries 根目录&gt;… [--dry-run] [--quickplay-singleplayer &lt;存档&gt;]
     * </pre>
     */
    public static void main(String[] args) throws IOException {
        System.exit(run(args, System.out, System.err));
    }

    static int run(String[] args, PrintStream out, PrintStream err) throws IOException {
        boolean dryRun = false;
        String quickplay = null;
        List<String> positional = new ArrayList<>();
        for (int index = 0; index < args.length; index++) {
            if (args[index].equals("--dry-run")) {
                dryRun = true;
            } else if (args[index].equals("--quickplay-singleplayer") && index + 1 < args.length) {
                quickplay = args[++index];
            } else {
                positional.add(args[index]);
            }
        }
        if (positional.size() < 4) {
            err.println("用法: AliasAudit <alias.json> <parent.json> <parent.jar> <libraries 根目录>…"
                    + " [--dry-run] [--quickplay-singleplayer <存档>]");
            return 2;
        }
        ObjectMapper mapper = new ObjectMapper();
        JsonNode alias = mapper.readTree(Files.readAllBytes(Path.of(positional.get(0))));
        JsonNode parent = mapper.readTree(Files.readAllBytes(Path.of(positional.get(1))));
        List<Path> roots = positional.subList(3, positional.size()).stream().map(Path::of).toList();
        Report report = audit(alias, parent, Path.of(positional.get(2)), roots);
        Report printed = quickplay == null ? report : new Report(report.mainClass(), report.inheritsFrom(),
                report.gaps(), report.classpath(), report.jvmArguments(),
                VersionMerge.withQuickplaySingleplayer(report.gameArguments(), quickplay));
        out.print(printed.render());
        if (dryRun) {
            dryRun(printed, "java", out);
        }
        return report.complete() ? 0 : 1;
    }
}
