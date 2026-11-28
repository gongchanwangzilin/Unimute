package dev.unimute.adapt.client;

import com.sun.source.tree.AnnotatedTypeTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.MemberReferenceTree;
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
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

/**
 * Fabric 客户端侧注册的规范化入口：把源码里的
 * {@code ResourceManagerHelper.get(...).registerReloadListener(...)} 与
 * {@code ClientTickEvents.<PHASE>.register(...)} 解析成 {@link ClientRegistration}，
 * 白名单之外的形态一律产出 {@link UnmappedClientDeclaration}。
 *
 * <p>实现基于 javac 的语法树（与 {@code dev.unimute.adapt.registry} 同一套解析路径），不是正则匹配：
 * 只有这样才分得清调用链、注释与字符串里的同形文本。
 *
 * <p>支持的两种注册形态：
 * <ul>
 *   <li>资源重载：{@code ResourceManagerHelper.get(ResourceType.CLIENT_RESOURCES).registerReloadListener(listener)}；
 *       服务端资源类型 {@code SERVER_DATA} 不在客户端能力白名单内；
 *   <li>客户端 tick：{@code ClientTickEvents.START_CLIENT_TICK.register(listener)} /
 *       {@code ClientTickEvents.END_CLIENT_TICK.register(listener)}。
 * </ul>
 *
 * <p>监听器只接受可静态描述的形态：内联构造 {@code new X(...)}、标识符、lambda（记 {@code lambda/<参数个数>}）
 * 与方法引用（记 {@code Owner::method}）。方法调用返回值、匿名类等形态无法规范化，走
 * {@link ClientRule#LISTENER} 未映射。
 *
 * <p>无法解析的形态不抛异常、不静默跳过：每次扫描返回 {@link ClientScanResult}，未映射项带
 * 规则编号、字段名、原始形态、理由与行号。源码本身解析失败时返回一条
 * {@link ClientRule#SOURCE_UNPARSABLE} 未映射，而不是把失败藏进空结果。
 */
public final class ClientRegistrationParser {

    private static final int MAX_SHAPE_LENGTH = 160;

    private final String sourceRef;
    private final String source;

    private ClientRegistrationParser(String sourceRef, String source) {
        this.sourceRef = sourceRef;
        this.source = source;
    }

    /**
     * 扫描一份源码里的客户端侧注册。结果按语法树顺序（即源码顺序）排列，因此与线程调度无关。
     *
     * @param sourceRef 来源引用基名，例如 {@code ExampleClient.java}；返回的行号追加为 {@code :18}
     * @param source 完整的 Java 编译单元源码
     */
    public static ClientScanResult<ClientRegistration> scan(String sourceRef, String source) {
        Objects.requireNonNull(sourceRef, "sourceRef");
        Objects.requireNonNull(source, "source");
        if (sourceRef.isBlank()) {
            throw new IllegalArgumentException("sourceRef 不能为空白");
        }
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            throw new IllegalStateException("需要 JDK（找不到系统 Java 编译器），不能用 JRE 运行客户端注册解析");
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
                ClientRegistrationParser parser = new ClientRegistrationParser(sourceRef, source);
                return parser.refuseUnparsable(parseError);
            }
            Trees trees = Trees.instance(task);
            SourcePositions positions = trees.getSourcePositions();
            List<ClientRegistration> registrations = new ArrayList<>();
            List<UnmappedClientDeclaration> unmapped = new ArrayList<>();
            for (CompilationUnitTree unit : units) {
                new RegistrationScanner(unit, positions, sourceRef, source, registrations, unmapped).scan(unit, null);
            }
            return new ClientScanResult<>(registrations, unmapped);
        } catch (IOException e) {
            ClientRegistrationParser parser = new ClientRegistrationParser(sourceRef, source);
            return parser.refuseUnparsable("内存源码读取失败: " + e.getMessage());
        }
    }

    /** 解析失败也是一种未映射结论：带 CR007 规则、字段、诊断位置，不让失败退化成空结果。 */
    private ClientScanResult<ClientRegistration> refuseUnparsable(String diagnostic) {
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

    /** 一次编译单元的遍历；每个白名单注册点的调用都产出已映射或未映射结论。 */
    private static final class RegistrationScanner extends TreePathScanner<Void, Void> {

        private final CompilationUnitTree unit;
        private final SourcePositions positions;
        private final String sourceRef;
        private final String source;
        private final List<ClientRegistration> registrations;
        private final List<UnmappedClientDeclaration> unmapped;

        RegistrationScanner(
                CompilationUnitTree unit,
                SourcePositions positions,
                String sourceRef,
                String source,
                List<ClientRegistration> registrations,
                List<UnmappedClientDeclaration> unmapped) {
            this.unit = unit;
            this.positions = positions;
            this.sourceRef = sourceRef;
            this.source = source;
            this.registrations = registrations;
            this.unmapped = unmapped;
        }

        @Override
        public Void visitMethodInvocation(MethodInvocationTree node, Void unused) {
            if (isReloadListenerRegistration(node)) {
                inspectReloadListener(node);
            } else if (!tickPhase(node).isEmpty()) {
                inspectTick(node);
            }
            return super.visitMethodInvocation(node, unused);
        }

        private void inspectReloadListener(MethodInvocationTree node) {
            String callRef = referenceAt(node);
            MethodInvocationTree getCall =
                    (MethodInvocationTree) ((MemberSelectTree) node.getMethodSelect()).getExpression();
            List<? extends ExpressionTree> getArguments = getCall.getArguments();
            if (getArguments.size() != 1) {
                unmapped.add(new UnmappedClientDeclaration(
                        ClientRule.CALL_SHAPE,
                        ClientRule.CALL_SHAPE.field(),
                        shape(node),
                        "ResourceManagerHelper.get 需要 1 个实参（资源类型），实际为 " + getArguments.size() + " 个",
                        callRef));
                return;
            }
            ExpressionTree typeArgument = getArguments.get(0);
            String resourceType = resourceTypeConstant(typeArgument);
            if (resourceType.isEmpty()) {
                unmapped.add(new UnmappedClientDeclaration(
                        ClientRule.POINT,
                        ClientRule.POINT.field(),
                        shape(typeArgument),
                        "资源类型不是 ResourceType.<CONSTANT> 形态，能力白名单只认 "
                                + ClientHook.RESOURCE_RELOAD.points(),
                        callRef));
                return;
            }
            if (!ClientHook.RESOURCE_RELOAD.supportsPoint(resourceType)) {
                unmapped.add(new UnmappedClientDeclaration(
                        ClientRule.POINT,
                        ClientRule.POINT.field(),
                        shape(typeArgument),
                        "资源类型 ResourceType." + resourceType + " 不在客户端能力白名单内（只支持 "
                                + ClientHook.RESOURCE_RELOAD.points() + "）",
                        callRef));
                return;
            }
            List<? extends ExpressionTree> arguments = node.getArguments();
            if (arguments.size() != 1) {
                unmapped.add(new UnmappedClientDeclaration(
                        ClientRule.CALL_SHAPE,
                        ClientRule.CALL_SHAPE.field(),
                        shape(node),
                        "registerReloadListener 需要 1 个实参（监听器），实际为 " + arguments.size() + " 个",
                        callRef));
                return;
            }
            ListenerValue listener = listener(arguments.get(0));
            if (!listener.accepted()) {
                unmapped.add(new UnmappedClientDeclaration(
                        ClientRule.LISTENER,
                        ClientRule.LISTENER.field(),
                        shape(arguments.get(0)),
                        listener.rejection(),
                        callRef));
                return;
            }
            registrations.add(new ClientRegistration(
                    ClientHook.RESOURCE_RELOAD, resourceType, listener.description(), callRef));
        }

        private void inspectTick(MethodInvocationTree node) {
            String callRef = referenceAt(node);
            String phase = tickPhase(node);
            if (!ClientHook.TICK.supportsPoint(phase)) {
                unmapped.add(new UnmappedClientDeclaration(
                        ClientRule.POINT,
                        ClientRule.POINT.field(),
                        shape(node),
                        "tick 事件 ClientTickEvents." + phase + " 不在客户端能力白名单内（只支持 "
                                + ClientHook.TICK.points() + "）",
                        callRef));
                return;
            }
            List<? extends ExpressionTree> arguments = node.getArguments();
            if (arguments.size() != 1) {
                unmapped.add(new UnmappedClientDeclaration(
                        ClientRule.CALL_SHAPE,
                        ClientRule.CALL_SHAPE.field(),
                        shape(node),
                        "ClientTickEvents." + phase + ".register 需要 1 个实参（监听器），实际为 "
                                + arguments.size() + " 个",
                        callRef));
                return;
            }
            ListenerValue listener = listener(arguments.get(0));
            if (!listener.accepted()) {
                unmapped.add(new UnmappedClientDeclaration(
                        ClientRule.LISTENER,
                        ClientRule.LISTENER.field(),
                        shape(arguments.get(0)),
                        listener.rejection(),
                        callRef));
                return;
            }
            registrations.add(new ClientRegistration(ClientHook.TICK, phase, listener.description(), callRef));
        }

        private boolean isReloadListenerRegistration(MethodInvocationTree node) {
            if (!(node.getMethodSelect() instanceof MemberSelectTree select)) {
                return false;
            }
            if (!select.getIdentifier().contentEquals("registerReloadListener")) {
                return false;
            }
            if (!(select.getExpression() instanceof MethodInvocationTree getCall)) {
                return false;
            }
            if (!(getCall.getMethodSelect() instanceof MemberSelectTree getSelect)) {
                return false;
            }
            if (!getSelect.getIdentifier().contentEquals("get")) {
                return false;
            }
            String receiver = dottedName(getSelect.getExpression());
            return receiver.equals("ResourceManagerHelper") || receiver.endsWith(".ResourceManagerHelper");
        }

        /**
         * {@code ClientTickEvents.<PHASE>.register(...)} → 阶段常量；其它调用形态返回空串。
         * 阶段不在白名单内时仍返回常量，由调用方产出 {@link ClientRule#POINT} 未映射。
         */
        private String tickPhase(MethodInvocationTree node) {
            if (!(node.getMethodSelect() instanceof MemberSelectTree select)) {
                return "";
            }
            if (!select.getIdentifier().contentEquals("register")) {
                return "";
            }
            if (!(select.getExpression() instanceof MemberSelectTree phase)) {
                return "";
            }
            String owner = dottedName(phase.getExpression());
            if (!owner.equals("ClientTickEvents") && !owner.endsWith(".ClientTickEvents")) {
                return "";
            }
            return phase.getIdentifier().toString();
        }

        private ListenerValue listener(ExpressionTree expression) {
            if (expression instanceof NewClassTree construction) {
                if (construction.getClassBody() != null) {
                    return ListenerValue.rejected("监听器是匿名类构造（new ...(...) { ... }），无法静态描述");
                }
                String className = simpleName(construction.getIdentifier());
                if (className.isEmpty()) {
                    return ListenerValue.rejected("无法从监听器构造中读出类名");
                }
                return ListenerValue.accepted(className);
            }
            if (expression instanceof LambdaExpressionTree lambda) {
                return ListenerValue.accepted("lambda/" + lambda.getParameters().size());
            }
            if (expression instanceof MemberReferenceTree reference) {
                String owner = dottedName(reference.getQualifierExpression());
                String name = reference.getName().toString();
                if (owner.isEmpty() || name.isEmpty()) {
                    return ListenerValue.rejected("方法引用缺少可静态描述的限定名");
                }
                return ListenerValue.accepted(owner + "::" + name);
            }
            if (expression instanceof IdentifierTree identifier) {
                return ListenerValue.accepted(identifier.getName().toString());
            }
            if (expression instanceof ParenthesizedTree parenthesized) {
                return listener(parenthesized.getExpression());
            }
            return ListenerValue.rejected("监听器不是可静态描述的形态（new X(...) / 标识符 / lambda / 方法引用）");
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

    /** {@code ResourceType.CLIENT_RESOURCES} / 全限定写法 → 常量名，其它形态为空串。 */
    private static String resourceTypeConstant(ExpressionTree expression) {
        String dotted = dottedName(expression);
        int lastDot = dotted.lastIndexOf('.');
        if (lastDot < 0) {
            return "";
        }
        String receiver = dotted.substring(0, lastDot);
        if (!receiver.equals("ResourceType") && !receiver.endsWith(".ResourceType")) {
            return "";
        }
        return dotted.substring(lastDot + 1);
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

    private record ListenerValue(String description, String rejection) {
        static ListenerValue accepted(String description) {
            return new ListenerValue(description, "");
        }

        static ListenerValue rejected(String reason) {
            return new ListenerValue("", reason);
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
