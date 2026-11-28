package dev.unimute.adapt.client;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import javax.lang.model.element.Modifier;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

/**
 * Fabric 客户端入口点的规范化入口：把源码里 {@code implements ClientModInitializer} 的顶层类解析成
 * {@link ClientEntrypoint}，不能作为入口点的形态一律产出 {@link UnmappedClientDeclaration}。
 *
 * <p>实现基于 javac 的语法树（与 {@code dev.unimute.adapt.registry} 同一套解析路径），不是正则匹配：
 * 只有这样才分得清注释、字符串里的同名文本与真正的类型实现。
 *
 * <p>入口点的规范化前提：
 * <ul>
 *   <li>类型必须是顶层普通类：嵌套类、接口、枚举、记录都无法按 {@code CLIENT_INIT} 插槽装载；
 *   <li>类型不能是 {@code abstract}：加载器要实例化入口类；
 *   <li>必须声明无参、返回 {@code void}、非 {@code static} 的 {@code onInitializeClient()}，
 *       否则 {@link ClientEntrypoint} 里固定的方法名与描述符就是假话。
 * </ul>
 *
 * <p>无法解析的形态不抛异常、不静默跳过：每次扫描返回 {@link ClientScanResult}，未映射项带
 * 规则编号、字段名、原始形态、理由与行号。源码本身解析失败时返回一条
 * {@link ClientRule#SOURCE_UNPARSABLE} 未映射，而不是把失败藏进空结果。
 */
public final class ClientEntrypointParser {

    private static final int MAX_SHAPE_LENGTH = 160;

    private final String sourceRef;
    private final String source;

    private ClientEntrypointParser(String sourceRef, String source) {
        this.sourceRef = sourceRef;
        this.source = source;
    }

    /**
     * 扫描一份源码里的 Fabric 客户端入口点。结果按语法树顺序（即源码顺序）排列，因此与线程调度无关。
     *
     * @param sourceRef 来源引用基名，例如 {@code ExampleClient.java}；返回的行号追加为 {@code :3}
     * @param source 完整的 Java 编译单元源码
     */
    public static ClientScanResult<ClientEntrypoint> scan(String sourceRef, String source) {
        Objects.requireNonNull(sourceRef, "sourceRef");
        Objects.requireNonNull(source, "source");
        if (sourceRef.isBlank()) {
            throw new IllegalArgumentException("sourceRef 不能为空白");
        }
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            throw new IllegalStateException("需要 JDK（找不到系统 Java 编译器），不能用 JRE 运行客户端入口点解析");
        }
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        try (StandardJavaFileManager fileManager =
                compiler.getStandardFileManager(diagnostics, Locale.ROOT, StandardCharsets.UTF_8)) {
            JavacTask task = (JavacTask) compiler.getTask(
                    null,
                    fileManager,
                    diagnostics,
                    List.of("-proc:none"),
                    null,
                    List.of(new StringSource(sourceRef, source)));
            List<CompilationUnitTree> units = new ArrayList<>();
            task.parse().forEach(units::add);
            String parseError = firstError(diagnostics);
            if (!parseError.isEmpty()) {
                ClientEntrypointParser parser = new ClientEntrypointParser(sourceRef, source);
                return parser.refuseUnparsable(parseError);
            }
            Trees trees = Trees.instance(task);
            SourcePositions positions = trees.getSourcePositions();
            List<ClientEntrypoint> entrypoints = new ArrayList<>();
            List<UnmappedClientDeclaration> unmapped = new ArrayList<>();
            for (CompilationUnitTree unit : units) {
                new EntrypointScanner(unit, positions, sourceRef, source, entrypoints, unmapped).scan(unit, null);
            }
            return new ClientScanResult<>(entrypoints, unmapped);
        } catch (IOException e) {
            ClientEntrypointParser parser = new ClientEntrypointParser(sourceRef, source);
            return parser.refuseUnparsable("内存源码读取失败: " + e.getMessage());
        }
    }

    /** 解析失败也是一种未映射结论：带 CR007 规则、字段、诊断位置，不让失败退化成空结果。 */
    private ClientScanResult<ClientEntrypoint> refuseUnparsable(String diagnostic) {
        return new ClientScanResult<>(
                List.of(),
                List.of(new UnmappedClientDeclaration(
                        ClientRule.SOURCE_UNPARSABLE,
                        ClientRule.SOURCE_UNPARSABLE.field(),
                        "<source>",
                        "源码无法解析为 Java 编译单元: " + diagnostic,
                        sourceRef)));
    }

    private static String firstError(DiagnosticCollector<JavaFileObject> diagnostics) {
        return diagnostics.getDiagnostics().stream()
                .filter(diagnostic -> diagnostic.getKind() == Diagnostic.Kind.ERROR)
                .findFirst()
                .map(diagnostic -> "line " + diagnostic.getLineNumber() + ": " + diagnostic.getMessage(Locale.ROOT))
                .orElse("");
    }

    /** 一次编译单元的遍历；每个实现 {@code ClientModInitializer} 的类型都产出已映射或未映射结论。 */
    private static final class EntrypointScanner extends TreePathScanner<Void, Void> {

        private final CompilationUnitTree unit;
        private final SourcePositions positions;
        private final String sourceRef;
        private final String source;
        private final List<ClientEntrypoint> entrypoints;
        private final List<UnmappedClientDeclaration> unmapped;
        private int classDepth;

        EntrypointScanner(
                CompilationUnitTree unit,
                SourcePositions positions,
                String sourceRef,
                String source,
                List<ClientEntrypoint> entrypoints,
                List<UnmappedClientDeclaration> unmapped) {
            this.unit = unit;
            this.positions = positions;
            this.sourceRef = sourceRef;
            this.source = source;
            this.entrypoints = entrypoints;
            this.unmapped = unmapped;
        }

        @Override
        public Void visitClass(ClassTree node, Void unused) {
            boolean nested = classDepth > 0;
            classDepth++;
            if (implementsClientInitializer(node)) {
                inspect(node, nested);
            }
            super.visitClass(node, unused);
            classDepth--;
            return null;
        }

        private void inspect(ClassTree node, boolean nested) {
            String classRef = referenceAt(node);
            if (nested) {
                unmapped.add(new UnmappedClientDeclaration(
                        ClientRule.ENTRYPOINT,
                        ClientRule.ENTRYPOINT.field(),
                        shape(node),
                        "客户端入口点必须是顶层类，嵌套类无法按 CLIENT_INIT 插槽装载",
                        classRef));
                return;
            }
            if (node.getKind() != Tree.Kind.CLASS) {
                unmapped.add(new UnmappedClientDeclaration(
                        ClientRule.ENTRYPOINT,
                        ClientRule.ENTRYPOINT.field(),
                        shape(node),
                        "客户端入口点必须是普通类，实际为 " + node.getKind(),
                        classRef));
                return;
            }
            if (node.getModifiers().getFlags().contains(Modifier.ABSTRACT)) {
                unmapped.add(new UnmappedClientDeclaration(
                        ClientRule.ENTRYPOINT,
                        ClientRule.ENTRYPOINT.field(),
                        shape(node),
                        "客户端入口点不能是 abstract：加载器需要实例化入口类",
                        classRef));
                return;
            }
            if (!declaresOnInitializeClient(node)) {
                unmapped.add(new UnmappedClientDeclaration(
                        ClientRule.ENTRYPOINT,
                        ClientRule.ENTRYPOINT.field(),
                        shape(node),
                        "客户端入口类必须声明非 static、无参、返回 void 的 onInitializeClient()",
                        classRef));
                return;
            }
            entrypoints.add(new ClientEntrypoint(
                    qualifiedClassName(node),
                    ClientEntrypoint.METHOD_NAME,
                    ClientEntrypoint.DESCRIPTOR,
                    ClientEntrypoint.SOURCE_INTERFACE,
                    classRef));
        }

        private boolean declaresOnInitializeClient(ClassTree node) {
            for (Tree member : node.getMembers()) {
                if (!(member instanceof MethodTree method)) {
                    continue;
                }
                if (!method.getName().contentEquals(ClientEntrypoint.METHOD_NAME)) {
                    continue;
                }
                if (!method.getParameters().isEmpty()) {
                    continue;
                }
                if (method.getModifiers().getFlags().contains(Modifier.STATIC)) {
                    continue;
                }
                Tree returnType = method.getReturnType();
                String returnTypeName = returnType == null ? "" : dottedName(returnType);
                if (returnTypeName.equals("void")) {
                    return true;
                }
            }
            return false;
        }

        private String qualifiedClassName(ClassTree node) {
            String simple = node.getSimpleName().toString();
            String packageName = Optional.ofNullable(unit.getPackageName())
                    .map(Object::toString)
                    .orElse("");
            return packageName.isEmpty() ? simple : packageName + "." + simple;
        }

        private String referenceAt(Tree tree) {
            long line = unit.getLineMap().getLineNumber(positions.getStartPosition(unit, tree));
            return sourceRef + ":" + line;
        }

        private String shape(Tree tree) {
            long start = positions.getStartPosition(unit, tree);
            long end = positions.getEndPosition(unit, tree);
            String raw = tree.toString();
            if (start >= 0 && end > start && end <= source.length()) {
                raw = source.substring((int) start, (int) end);
            }
            String compact = raw.replaceAll("\\s+", " ").trim();
            return compact.length() > MAX_SHAPE_LENGTH ? compact.substring(0, MAX_SHAPE_LENGTH) + "…" : compact;
        }
    }

    private static boolean implementsClientInitializer(ClassTree node) {
        return node.getImplementsClause().stream()
                .anyMatch(type -> simpleName(type).equals("ClientModInitializer"));
    }

    /** 类型 / 构造的简单类名，忽略包名与泛型实参。 */
    private static String simpleName(Tree tree) {
        String dotted = dottedName(tree);
        return dotted.substring(dotted.lastIndexOf('.') + 1);
    }

    /** 点分名称（{@code a.b.C}）；语法上不是标识符 / 成员选择 / 参数化类型时返回空串。 */
    private static String dottedName(Tree tree) {
        if (tree instanceof com.sun.source.tree.IdentifierTree identifier) {
            return identifier.getName().toString();
        }
        if (tree instanceof com.sun.source.tree.MemberSelectTree select) {
            String owner = dottedName(select.getExpression());
            return owner.isEmpty() ? select.getIdentifier().toString() : owner + "." + select.getIdentifier();
        }
        if (tree instanceof com.sun.source.tree.ParameterizedTypeTree parameterized) {
            return dottedName(parameterized.getType());
        }
        if (tree instanceof com.sun.source.tree.AnnotatedTypeTree annotated) {
            return dottedName(annotated.getUnderlyingType());
        }
        if (tree instanceof com.sun.source.tree.PrimitiveTypeTree primitive) {
            return primitive.getPrimitiveTypeKind().name().toLowerCase(Locale.ROOT);
        }
        return "";
    }

    private static final class StringSource extends SimpleJavaFileObject {

        private final String content;

        StringSource(String name, String content) {
            super(URI.create("string:///" + name.replace('\\', '/')), Kind.SOURCE);
            this.content = content;
        }

        @Override
        public CharSequence getCharContent(boolean ignoreEncodingErrors) {
            return content;
        }
    }
}
