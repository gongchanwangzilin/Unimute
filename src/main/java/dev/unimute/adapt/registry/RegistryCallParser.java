package dev.unimute.adapt.registry;

import com.sun.source.tree.AnnotatedTypeTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ParameterizedTypeTree;
import com.sun.source.tree.ParenthesizedTree;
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
import java.util.regex.Pattern;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

/**
 * Fabric 注册类 API 的规范化入口：把源码里的 {@code Registry.register(...)} 调用解析成
 * {@link RegistryCall}，白名单之外的形态一律产出 {@link UnmappedRegistryCall}。
 *
 * <p>实现基于 javac 的语法树（与 {@code dev.unimute.check} 同一套解析路径），不是正则匹配：
 * 只有这样才分得清 {@code new Identifier("mod", "path")} 与注释、字符串里的同形文本，也才能把
 * 静态初始化块、字段初始化器与方法体内的调用一视同仁——它们是同一棵语法树上的节点。
 *
 * <p>支持的三参形态：
 * <ul>
 *   <li>注册表键：{@code Registries.ITEM} / {@code Registries.BLOCK} / {@code Registries.ENTITY_TYPE}
 *       （允许 {@code net.minecraft.registry.Registries.X} 全限定写法）；
 *   <li>标识符：{@code new Identifier("ns", "path")}、{@code new Identifier("ns:path")}、
 *       {@code Identifier.of("ns", "path")}、{@code Identifier.of("ns:path")}，实参必须是字符串字面量；
 *   <li>注册值：白名单类的内联构造 {@code new Item(...)} / {@code new BlockItem(...)} /
 *       {@code new Block(...)} / {@code new EntityType<>(...)}；构造实参（{@code FabricItemSettings}、
 *       {@code FabricBlockSettings}、{@code FabricEntityTypeSettings} 等）不做进一步白名单判定。
 * </ul>
 *
 * <p>无法解析的形态不抛异常、不静默跳过：每次扫描返回 {@link RegistryScanResult}，未映射项带
 * 规则编号、字段名、原始形态、理由与行号。源码本身解析失败时返回一条
 * {@link RegistryRule#SOURCE_UNPARSABLE} 未映射，而不是把失败藏进空结果。
 */
public final class RegistryCallParser {

    private static final Pattern IDENTIFIER = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");
    private static final int MAX_SHAPE_LENGTH = 160;
    private static final String SUPPORTED_REGISTRIES = "Registries.ITEM / Registries.BLOCK / Registries.ENTITY_TYPE";

    private final String sourceRef;
    private final String source;

    private RegistryCallParser(String sourceRef, String source) {
        this.sourceRef = sourceRef;
        this.source = source;
    }

    /**
     * 扫描一份源码里的 Fabric 注册调用。结果按语法树顺序（即源码顺序）排列，因此与线程调度无关。
     *
     * @param sourceRef 来源引用基名，例如 {@code ModItems.java}；返回的行号追加为 {@code :12}
     * @param source 完整的 Java 编译单元源码
     */
    public static RegistryScanResult scan(String sourceRef, String source) {
        Objects.requireNonNull(sourceRef, "sourceRef");
        Objects.requireNonNull(source, "source");
        if (sourceRef.isBlank()) {
            throw new IllegalArgumentException("sourceRef 不能为空白");
        }
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            throw new IllegalStateException("需要 JDK（找不到系统 Java 编译器），不能用 JRE 运行注册调用解析");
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
                RegistryCallParser parser = new RegistryCallParser(sourceRef, source);
                return parser.refuseUnparsable(parseError);
            }
            Trees trees = Trees.instance(task);
            SourcePositions positions = trees.getSourcePositions();
            List<RegistryCall> calls = new ArrayList<>();
            List<UnmappedRegistryCall> unmapped = new ArrayList<>();
            for (CompilationUnitTree unit : units) {
                new CallScanner(unit, positions, sourceRef, source, calls, unmapped).scan(unit, null);
            }
            return new RegistryScanResult(calls, unmapped);
        } catch (IOException e) {
            RegistryCallParser parser = new RegistryCallParser(sourceRef, source);
            return parser.refuseUnparsable("内存源码读取失败: " + e.getMessage());
        }
    }

    /** 解析失败也是一种未映射结论：带 RC005 规则、字段、诊断位置，不让失败退化成空结果。 */
    private RegistryScanResult refuseUnparsable(String diagnostic) {
        return new RegistryScanResult(
                List.of(),
                List.of(new UnmappedRegistryCall(
                        RegistryRule.SOURCE_UNPARSABLE,
                        RegistryRule.SOURCE_UNPARSABLE.field(),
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

    /** 一次编译单元的遍历；每个候选 {@code Registry.register} 调用都产出已映射或未映射结论。 */
    private static final class CallScanner extends TreePathScanner<Void, Void> {

        private final CompilationUnitTree unit;
        private final SourcePositions positions;
        private final String sourceRef;
        private final String source;
        private final boolean staticRegistryImport;
        private final List<RegistryCall> calls;
        private final List<UnmappedRegistryCall> unmapped;

        CallScanner(
                CompilationUnitTree unit,
                SourcePositions positions,
                String sourceRef,
                String source,
                List<RegistryCall> calls,
                List<UnmappedRegistryCall> unmapped) {
            this.unit = unit;
            this.positions = positions;
            this.sourceRef = sourceRef;
            this.source = source;
            this.staticRegistryImport = importsRegistryRegister(unit);
            this.calls = calls;
            this.unmapped = unmapped;
        }

        @Override
        public Void visitMethodInvocation(MethodInvocationTree node, Void unused) {
            if (isRegistryRegister(node)) {
                inspect(node);
            }
            return super.visitMethodInvocation(node, unused);
        }

        private void inspect(MethodInvocationTree node) {
            String callRef = referenceAt(node);
            List<? extends ExpressionTree> arguments = node.getArguments();
            if (arguments.size() != 3) {
                unmapped.add(new UnmappedRegistryCall(
                        RegistryRule.CALL_SHAPE,
                        RegistryRule.CALL_SHAPE.field(),
                        shape(node),
                        "Registry.register 需要 3 个实参（注册表键、标识符、注册值），实际为 " + arguments.size() + " 个",
                        callRef));
                return;
            }
            ExpressionTree registryArgument = arguments.get(0);
            String registryConstant = registryConstant(registryArgument);
            if (registryConstant.isEmpty()) {
                unmapped.add(new UnmappedRegistryCall(
                        RegistryRule.REGISTRY_KEY,
                        RegistryRule.REGISTRY_KEY.field(),
                        shape(registryArgument),
                        "registry 实参不是 Registries.<CONSTANT> 形态，能力白名单只认 " + SUPPORTED_REGISTRIES,
                        callRef));
                return;
            }
            if (!RegistryKind.whitelist().containsKey(registryConstant)) {
                unmapped.add(new UnmappedRegistryCall(
                        RegistryRule.REGISTRY_KEY,
                        RegistryRule.REGISTRY_KEY.field(),
                        shape(registryArgument),
                        "注册表键 " + registryConstant + " 不在能力白名单内（只支持 " + SUPPORTED_REGISTRIES + "）",
                        callRef));
                return;
            }
            RegistryKind kind = RegistryKind.whitelist().get(registryConstant);
            ExpressionTree identifierArgument = arguments.get(1);
            IdentifierValue identifier = identifierValue(identifierArgument);
            if (!identifier.accepted()) {
                unmapped.add(new UnmappedRegistryCall(
                        RegistryRule.IDENTIFIER,
                        RegistryRule.IDENTIFIER.field(),
                        shape(identifierArgument),
                        identifier.rejection(),
                        callRef));
                return;
            }
            ExpressionTree valueArgument = arguments.get(2);
            ValueClass valueClass = valueClass(valueArgument, kind);
            if (!valueClass.accepted()) {
                unmapped.add(new UnmappedRegistryCall(
                        RegistryRule.VALUE, RegistryRule.VALUE.field(), shape(valueArgument), valueClass.rejection(), callRef));
                return;
            }
            calls.add(new RegistryCall(kind.key(), identifier.normalized(), valueClass.simpleName(), callRef));
        }

        private boolean isRegistryRegister(MethodInvocationTree node) {
            if (node.getMethodSelect() instanceof MemberSelectTree select) {
                if (!select.getIdentifier().contentEquals("register")) {
                    return false;
                }
                String receiver = dottedName(select.getExpression());
                return receiver.equals("Registry") || receiver.endsWith(".Registry");
            }
            if (node.getMethodSelect() instanceof IdentifierTree identifier
                    && identifier.getName().contentEquals("register")) {
                return staticRegistryImport;
            }
            return false;
        }

        private IdentifierValue identifierValue(ExpressionTree expression) {
            List<? extends ExpressionTree> arguments;
            if (expression instanceof NewClassTree construction) {
                if (!simpleName(construction.getIdentifier()).equals("Identifier")) {
                    return IdentifierValue.rejected("标识符不是 new Identifier(...) / Identifier.of(...) 形态");
                }
                arguments = construction.getArguments();
            } else if (expression instanceof MethodInvocationTree invocation
                    && invocation.getMethodSelect() instanceof MemberSelectTree select
                    && select.getIdentifier().contentEquals("of")
                    && isIdentifierReceiver(select.getExpression())) {
                arguments = invocation.getArguments();
            } else {
                return IdentifierValue.rejected("标识符不是 new Identifier(...) / Identifier.of(...) 形态");
            }
            if (arguments.size() == 1) {
                String raw = literalText(arguments.get(0));
                if (raw.isEmpty()) {
                    return IdentifierValue.rejected("Identifier 的实参不是字符串字面量，无法静态求值");
                }
                int colon = raw.indexOf(':');
                if (colon <= 0 || colon == raw.length() - 1) {
                    return IdentifierValue.rejected("Identifier 单参形态必须是 \"namespace:path\" 字面量，实际为 \"" + raw + "\"");
                }
                return normalizeIdentifier(raw.substring(0, colon), raw.substring(colon + 1));
            }
            if (arguments.size() == 2) {
                String namespace = literalText(arguments.get(0));
                String path = literalText(arguments.get(1));
                if (namespace.isEmpty() || path.isEmpty()) {
                    return IdentifierValue.rejected("Identifier 的 namespace/path 实参不是字符串字面量，无法静态求值");
                }
                return normalizeIdentifier(namespace, path);
            }
            return IdentifierValue.rejected("Identifier 需要 1 或 2 个字符串字面量实参，实际为 " + arguments.size() + " 个");
        }

        private IdentifierValue normalizeIdentifier(String namespace, String path) {
            String normalized = namespace + ":" + path;
            if (!IDENTIFIER.matcher(normalized).matches()) {
                return IdentifierValue.rejected(
                        "Identifier 必须是小写 namespace:path（namespace 允许 [a-z0-9_.-]，path 允许 [a-z0-9_./-]），实际为 \""
                                + normalized + "\"");
            }
            return IdentifierValue.acceptedValue(normalized);
        }

        private ValueClass valueClass(ExpressionTree expression, RegistryKind kind) {
            if (!(expression instanceof NewClassTree construction)) {
                return ValueClass.rejected("注册值不是内联 new 构造（形如 new Item(...)）");
            }
            if (construction.getClassBody() != null) {
                return ValueClass.rejected("注册值是匿名类构造（new ...(...) { ... }），不在能力白名单内");
            }
            String className = simpleName(construction.getIdentifier());
            if (className.isEmpty()) {
                return ValueClass.rejected("无法从注册值构造中读出类名");
            }
            if (!kind.supportsValueClass(className)) {
                return ValueClass.rejected("类 " + className + " 不在 " + kind.key() + " 的注册值白名单 "
                        + kind.valueClasses() + " 内");
            }
            return ValueClass.acceptedValue(className);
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

        private static boolean isIdentifierReceiver(ExpressionTree expression) {
            String receiver = dottedName(expression);
            return receiver.equals("Identifier") || receiver.endsWith(".Identifier");
        }

        private static boolean importsRegistryRegister(CompilationUnitTree unit) {
            for (ImportTree importTree : unit.getImports()) {
                if (!importTree.isStatic()) {
                    continue;
                }
                String imported = dottedName(importTree.getQualifiedIdentifier());
                if (imported.equals("net.minecraft.registry.Registry.register")
                        || imported.equals("net.minecraft.registry.Registry.*")) {
                    return true;
                }
            }
            return false;
        }
    }

    /** {@code Registries.ITEM} / {@code net.minecraft.registry.Registries.ITEM} → 白名单键，其它形态为空串。 */
    private static String registryConstant(ExpressionTree expression) {
        String dotted = dottedName(expression);
        int lastDot = dotted.lastIndexOf('.');
        if (lastDot < 0) {
            return "";
        }
        String receiver = dotted.substring(0, lastDot);
        if (!receiver.equals("Registries") && !receiver.endsWith(".Registries")) {
            return "";
        }
        return "Registries." + dotted.substring(lastDot + 1);
    }

    /** 点分名称（{@code a.b.C}）；语法上不是标识符 / 成员选择 / 参数化类型时返回空串。 */
    private static String dottedName(Tree tree) {
        if (tree instanceof IdentifierTree identifier) {
            return identifier.getName().toString();
        }
        if (tree instanceof MemberSelectTree select) {
            String owner = dottedName(select.getExpression());
            return owner.isEmpty() ? select.getIdentifier().toString() : owner + "." + select.getIdentifier();
        }
        if (tree instanceof ParameterizedTypeTree parameterized) {
            return dottedName(parameterized.getType());
        }
        if (tree instanceof AnnotatedTypeTree annotated) {
            return dottedName(annotated.getUnderlyingType());
        }
        if (tree instanceof ParenthesizedTree parenthesized) {
            return dottedName(parenthesized.getExpression());
        }
        return "";
    }

    /** 类型 / 构造的简单类名，忽略包名与泛型实参。 */
    private static String simpleName(Tree tree) {
        if (tree instanceof IdentifierTree identifier) {
            return identifier.getName().toString();
        }
        if (tree instanceof MemberSelectTree select) {
            return select.getIdentifier().toString();
        }
        if (tree instanceof ParameterizedTypeTree parameterized) {
            return simpleName(parameterized.getType());
        }
        if (tree instanceof AnnotatedTypeTree annotated) {
            return simpleName(annotated.getUnderlyingType());
        }
        return "";
    }

    /** 字符串字面量取值；非字面量返回空串（调用方按「无法静态求值」处理）。 */
    private static String literalText(ExpressionTree expression) {
        if (expression instanceof LiteralTree literal && literal.getValue() instanceof String text) {
            return text;
        }
        if (expression instanceof ParenthesizedTree parenthesized) {
            return literalText(parenthesized.getExpression());
        }
        return "";
    }

    private record IdentifierValue(String normalized, String rejection) {
        static IdentifierValue acceptedValue(String normalized) {
            return new IdentifierValue(normalized, "");
        }

        static IdentifierValue rejected(String reason) {
            return new IdentifierValue("", reason);
        }

        boolean accepted() {
            return rejection.isEmpty();
        }
    }

    private record ValueClass(String simpleName, String rejection) {
        static ValueClass acceptedValue(String simpleName) {
            return new ValueClass(simpleName, "");
        }

        static ValueClass rejected(String reason) {
            return new ValueClass("", reason);
        }

        boolean accepted() {
            return rejection.isEmpty();
        }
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
