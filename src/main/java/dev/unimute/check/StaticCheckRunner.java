package dev.unimute.check;

import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.Trees;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

/**
 * 静态检查执行器：用 javac 自己的解析器把源文件变成语法树，再交给 {@link RuleScanner}。
 *
 * <p>两条反隐藏设计：
 * <ul>
 *   <li>没有任何排除名单——{@link #checkAll(List)} 只接受根目录，内部递归收集全部 .java。</li>
 *   <li>源文件解析失败即抛出，绝不“跳过这个文件继续检查”，否则缺陷会藏在解析失败里。</li>
 * </ul>
 */
public final class StaticCheckRunner {

    private StaticCheckRunner() {}

    public static List<Finding> checkAll(List<Path> roots) throws IOException {
        return check(collectJavaFiles(roots));
    }

    public static List<Finding> check(List<Path> javaFiles) throws IOException {
        if (javaFiles.isEmpty()) {
            throw new IllegalArgumentException("没有可检查的 Java 源文件，检查器拒绝在空输入上“通过”");
        }
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            throw new IllegalStateException("需要 JDK（找不到系统 Java 编译器），不能用 JRE 运行静态检查");
        }
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        try (StandardJavaFileManager fileManager =
                compiler.getStandardFileManager(diagnostics, Locale.ROOT, StandardCharsets.UTF_8)) {
            Iterable<? extends JavaFileObject> sources = fileManager.getJavaFileObjectsFromPaths(javaFiles);
            JavacTask task =
                    (JavacTask) compiler.getTask(null, fileManager, diagnostics, List.of("-proc:none"), null, sources);
            List<CompilationUnitTree> units = new ArrayList<>();
            task.parse().forEach(units::add);
            failOnParseErrors(diagnostics, javaFiles);
            Trees trees = Trees.instance(task);
            RuleScanner.SealedIndex sealedIndex = RuleScanner.SealedIndex.of(units);
            List<Finding> findings = new ArrayList<>();
            for (CompilationUnitTree unit : units) {
                findings.addAll(RuleScanner.scan(unit, trees, displayName(unit), sealedIndex));
            }
            findings.sort(Comparator.comparing(Finding::file)
                    .thenComparingLong(Finding::line)
                    .thenComparingLong(Finding::column)
                    .thenComparing(finding -> finding.rule().name()));
            return List.copyOf(findings);
        }
    }

    public static List<Path> collectJavaFiles(List<Path> roots) throws IOException {
        List<Path> files = new ArrayList<>();
        for (Path root : roots) {
            if (Files.isRegularFile(root)) {
                files.add(root);
                continue;
            }
            try (Stream<Path> walk = Files.walk(root)) {
                walk.filter(path -> path.toString().endsWith(".java"))
                        .filter(Files::isRegularFile)
                        .sorted()
                        .forEach(files::add);
            }
        }
        return List.copyOf(files);
    }

    private static void failOnParseErrors(DiagnosticCollector<JavaFileObject> diagnostics, List<Path> javaFiles) {
        List<Diagnostic<? extends JavaFileObject>> errors = diagnostics.getDiagnostics().stream()
                .filter(diagnostic -> diagnostic.getKind() == Diagnostic.Kind.ERROR)
                .toList();
        if (errors.isEmpty()) {
            return;
        }
        StringBuilder message = new StringBuilder("静态检查无法解析源文件，拒绝在不可解析的输入上给出结论:");
        for (Diagnostic<? extends JavaFileObject> error : errors) {
            message.append(System.lineSeparator())
                    .append("  ")
                    .append(error.getSource() == null ? "<unknown>" : error.getSource().getName())
                    .append(':')
                    .append(error.getLineNumber())
                    .append(' ')
                    .append(error.getMessage(Locale.ROOT));
        }
        throw new IllegalStateException(message.toString());
    }

    private static String displayName(CompilationUnitTree unit) {
        String name = unit.getSourceFile().getName();
        Path path = Path.of(name);
        Path workingDirectory = Path.of("").toAbsolutePath();
        if (path.isAbsolute() && path.normalize().startsWith(workingDirectory)) {
            return workingDirectory.relativize(path.normalize()).toString().replace('\\', '/');
        }
        return name.replace('\\', '/');
    }
}
