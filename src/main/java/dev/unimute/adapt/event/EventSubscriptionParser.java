package dev.unimute.adapt.event;

import com.sun.source.tree.AnnotatedTypeTree;
import com.sun.source.tree.BlockTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.ModifiersTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ParameterizedTypeTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import javax.lang.model.element.Modifier;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

/**
 * Fabric 事件类 API 的规范化入口：把源码里的事件订阅调用解析成 {@link EventSubscription}，
 * 白名单之外的形态一律产出 {@link UnmappedEventSubscription}。
 *
 * <p>实现基于 javac 的语法树（与 {@code dev.unimute.adapt.registry}、{@code dev.unimute.check}
 * 同一套解析路径），不是正则匹配：这样才分得清字符串与注释里的同形文本，也才能把字段初始化器、
 * 静态初始化块与方法体内的订阅一视同仁——它们是同一棵语法树上的节点。
 *
 * <p>支持的订阅形态：
 * <ul>
 *   <li>接收者：{@code ServerLifecycleEvents.<CONSTANT>} / {@code PlayerEvents.<CONSTANT>}，
 *       允许全限定写法，也允许静态导入常量后直接写 {@code <CONSTANT>.register(...)}；
 *   <li>调用：单参 {@code .register(callback)}；
 *   <li>回调：1 个形参的 lambda（{@code server -> ...} / {@code (server) -> ...}），或不带构造实参、
 *       恰好实现事件回调方法一个方法的匿名类（{@code new ServerLifecycleEvents.ServerStarting() { ... }}）。
 * </ul>
 *
 * <p>无法解析的形态不抛异常、不静默跳过：每次扫描返回 {@link EventScanResult}，未映射项带规则编号、
 * 字段名、原始形态、理由与行号。源码本身解析失败时返回一条
 * {@link EventRule#SOURCE_UNPARSABLE} 未映射，而不是把失败藏进空结果。
 *
 * <p>lambda 的回调用两个静态事实描述：最近的具名外围类简单名，以及它所在的可执行体名——方法名，
 * 或字节码里的 {@code <clinit>} / {@code <init>}（静态 / 实例初始化块与字段初始化器）。这不是猜测
 * 运行时行为：javac 确实把这些位置编译进那两个名字，因此结论可复算。
 */
public final class EventSubscriptionParser {

    private static final int MAX_SHAPE_LENGTH = 160;
    private static final int CALLBACK_PARAMETER_COUNT = 1;
    private static final String STATIC_INITIALIZER = "<clinit>";
    private static final String INSTANCE_INITIALIZER = "<init>";
    private static final String SUPPORTED_EVENTS = String.join(" / ", EventKind.whitelist().keySet());

    private final String sourceRef;
    private final String source;

    private EventSubscriptionParser(String sourceRef, String source) {
        this.sourceRef = sourceRef;
        this.source = source;
    }

    /**
     * 扫描一份源码里的 Fabric 事件订阅。结果按语法树顺序（即源码顺序）排列，因此与线程调度无关。
     *
     * @param sourceRef 来源引用基名，例如 {@code ModLifecycle.java}；返回的行号追加为 {@code :12}
     * @param source 完整的 Java 编译单元源码
     */
    public static EventScanResult scan(String sourceRef, String source) {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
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
                EventSubscriptionParser parser = new EventSubscriptionParser(sourceRef, source);
                return parser.refuseUnparsable(parseError);
            }
            Trees trees = Trees.instance(task);
            SourcePositions positions = trees.getSourcePositions();
            List<EventSubscription> subscriptions = new ArrayList<>();
            List<UnmappedEventSubscription> unmapped = new ArrayList<>();
            for (CompilationUnitTree unit : units) {
                new CallScanner(unit, positions, sourceRef, source, subscriptions, unmapped).scan(unit, null);
            }
            return new EventScanResult(subscriptions, unmapped);
        } catch (IOException e) {
            EventSubscriptionParser parser = new EventSubscriptionParser(sourceRef, source);
            return parser.refuseUnparsable("内存源码读取失败: " + e.getMessage());
        }
    }

    /** 解析失败也是一种未映射结论：带 EV005 规则、字段、诊断位置，不让失败退化成空结果。 */
    private EventScanResult refuseUnparsable(String diagnostic) {
        return new EventScanResult(
                List.of(),
                List.of(new UnmappedEventSubscription(
                        EventRule.SOURCE_UNPARSABLE,
                        EventRule.SOURCE_UNPARSABLE.field(),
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

    /** 一次编译单元的遍历；每个候选 {@code <EVENT>.register(...)} 调用都产出已映射或未映射结论。 */
    private static final class CallScanner extends TreePathScanner<Void, Void> {

        private final CompilationUnitTree unit;
        private final SourcePositions positions;
        private final String sourceRef;
        private final String source;
        private final Map<String, String> staticEventConstants;
        private final List<EventSubscription> subscriptions;
        private final List<UnmappedEventSubscription> unmapped;

        CallScanner(
                CompilationUnitTree unit,
                SourcePositions positions,
                String sourceRef,
                String source,
                List<EventSubscription> subscriptions,
                List<UnmappedEventSubscription> unmapped) {
            this.unit = unit;
            this.positions = positions;
            this.sourceRef = sourceRef;
            this.source = source;
            this.staticEventConstants = staticEventConstants(unit);
            this.subscriptions = subscriptions;
            this.unmapped = unmapped;
        }

        @Override
        public Void visitMethodInvocation(MethodInvocationTree node, Void unused) {
            if (node.getMethodSelect() instanceof MemberSelectTree select
                    && select.getIdentifier().contentEquals("register")) {
                String constant = eventConstant(select.getExpression(), staticEventConstants);
                if (!constant.isEmpty()) {
                    inspect(node, select.getExpression(), constant);
                }
            }
            return super.visitMethodInvocation(node, unused);
        }

        private void inspect(MethodInvocationTree node, ExpressionTree selector, String constant) {
            String callRef = referenceAt(node);
            List<? extends ExpressionTree> arguments = node.getArguments();
            if (arguments.size() != 1) {
                unmapped.add(new UnmappedEventSubscription(
                        EventRule.CALL_SHAPE,
                        EventRule.CALL_SHAPE.field(),
                        shape(node),
                        "register 需要 1 个回调实参（lambda 或匿名类），实际为 " + arguments.size() + " 个",
                        callRef));
                return;
            }
            if (!EventKind.whitelist().containsKey(constant)) {
                unmapped.add(new UnmappedEventSubscription(
                        EventRule.EVENT_TYPE,
                        EventRule.EVENT_TYPE.field(),
                        shape(selector),
                        "事件常量 " + constant + " 不在能力白名单内（只支持 " + SUPPORTED_EVENTS + "）",
                        callRef));
                return;
            }
            EventKind kind = EventKind.whitelist().get(constant);
            ExpressionTree callback = arguments.get(0);
            if (callback instanceof LambdaExpressionTree lambda) {
                inspectLambda(lambda, kind, callRef);
                return;
            }
            if (callback instanceof NewClassTree anonymous && anonymous.getClassBody() != null) {
                inspectAnonymousClass(anonymous, kind, callRef);
                return;
            }
            unmapped.add(new UnmappedEventSubscription(
                    EventRule.CALLBACK,
                    EventRule.CALLBACK.field(),
                    shape(callback),
                    "回调必须是 1 个形参的 lambda 或不带构造实参的匿名类，实际形态无法静态描述",
                    callRef));
        }

        private void inspectLambda(LambdaExpressionTree lambda, EventKind kind, String callRef) {
            if (lambda.getParameters().size() != CALLBACK_PARAMETER_COUNT) {
                unmapped.add(new UnmappedEventSubscription(
                        EventRule.CALLBACK_METHOD,
                        EventRule.CALLBACK_METHOD.field(),
                        shape(lambda),
                        kind.fabricConstant() + " 的回调需要 " + CALLBACK_PARAMETER_COUNT + " 个形参，实际为 "
                                + lambda.getParameters().size() + " 个",
                        callRef));
                return;
            }
            String callbackClass = enclosingClassName();
            if (callbackClass.isEmpty()) {
                unmapped.add(new UnmappedEventSubscription(
                        EventRule.CALLBACK,
                        EventRule.CALLBACK.field(),
                        shape(lambda),
                        "无法确定 lambda 所在的具名外围类",
                        callRef));
                return;
            }
            subscriptions.add(new EventSubscription(kind.key(), callbackClass, enclosingExecutableName(), callRef));
        }

        private void inspectAnonymousClass(NewClassTree anonymous, EventKind kind, String callRef) {
            if (!anonymous.getArguments().isEmpty()) {
                unmapped.add(new UnmappedEventSubscription(
                        EventRule.CALLBACK,
                        EventRule.CALLBACK.field(),
                        shape(anonymous),
                        "匿名类监听器不得带构造实参，实际为 " + anonymous.getArguments().size() + " 个",
                        callRef));
                return;
            }
            String interfaceName = simpleName(anonymous.getIdentifier());
            if (interfaceName.isEmpty()) {
                unmapped.add(new UnmappedEventSubscription(
                        EventRule.CALLBACK,
                        EventRule.CALLBACK.field(),
                        shape(anonymous),
                        "无法从匿名类构造中读出回调接口名",
                        callRef));
                return;
            }
            List<String> methods = declaredMethodNames(anonymous.getClassBody());
            if (methods.size() != 1) {
                unmapped.add(new UnmappedEventSubscription(
                        EventRule.CALLBACK_METHOD,
                        EventRule.CALLBACK_METHOD.field(),
                        shape(anonymous),
                        "匿名类必须恰好实现 1 个回调方法（" + kind.callbackMethod() + "），实际声明了 "
                                + methods.size() + " 个",
                        callRef));
                return;
            }
            if (!methods.get(0).equals(kind.callbackMethod())) {
                unmapped.add(new UnmappedEventSubscription(
                        EventRule.CALLBACK_METHOD,
                        EventRule.CALLBACK_METHOD.field(),
                        shape(anonymous),
                        "匿名类实现的方法 " + methods.get(0) + " 与 " + kind.fabricConstant() + " 的回调方法 "
                                + kind.callbackMethod() + " 不符",
                        callRef));
                return;
            }
            subscriptions.add(new EventSubscription(kind.key(), interfaceName, methods.get(0), callRef));
        }

        /** 最近的具名外围类简单名；只剩匿名类时为空串（调用方按未映射处理）。 */
        private String enclosingClassName() {
            for (TreePath path = getCurrentPath(); path != null; path = path.getParentPath()) {
                if (path.getLeaf() instanceof ClassTree classTree) {
                    String name = classTree.getSimpleName().toString();
                    if (!name.isEmpty()) {
                        return name;
                    }
                }
            }
            return "";
        }

        /** lambda 所在的可执行体名：方法名，或 {@code <clinit>} / {@code <init>}（初始化块与字段初始化器）。 */
        private String enclosingExecutableName() {
            for (TreePath path = getCurrentPath(); path != null; path = path.getParentPath()) {
                Tree leaf = path.getLeaf();
                if (leaf instanceof MethodTree method) {
                    return method.getName().toString();
                }
                if (leaf instanceof BlockTree block && isClassMember(path)) {
                    return block.isStatic() ? STATIC_INITIALIZER : INSTANCE_INITIALIZER;
                }
                if (leaf instanceof VariableTree variable && isClassMember(path)) {
                    return isStatic(variable.getModifiers()) ? STATIC_INITIALIZER : INSTANCE_INITIALIZER;
                }
            }
            return STATIC_INITIALIZER;
        }

        private static boolean isClassMember(TreePath path) {
            return path.getParentPath() != null && path.getParentPath().getLeaf() instanceof ClassTree;
        }

        private static boolean isStatic(ModifiersTree modifiers) {
            return modifiers.getFlags().contains(Modifier.STATIC);
        }

        private static List<String> declaredMethodNames(ClassTree body) {
            List<String> names = new ArrayList<>();
            for (Tree member : body.getMembers()) {
                if (member instanceof MethodTree method) {
                    names.add(method.getName().toString());
                }
            }
            return names;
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

    /**
     * 接收者表达式 → 规范化事件常量（{@code ServerLifecycleEvents.SERVER_STARTING}）。
     * 不属于 {@code *Events} 类族的接收者返回空串：那不是事件订阅，扫描器不碰它。
     */
    private static String eventConstant(ExpressionTree expression, Map<String, String> staticEventConstants) {
        String dotted = dottedName(expression);
        int lastDot = dotted.lastIndexOf('.');
        if (lastDot < 0) {
            return staticEventConstants.getOrDefault(dotted, "");
        }
        String owner = dotted.substring(dotted.lastIndexOf('.', lastDot - 1) + 1, lastDot);
        if (!owner.endsWith("Events")) {
            return "";
        }
        return owner + "." + dotted.substring(lastDot + 1);
    }

    /** 静态导入的事件常量：标识符 → 规范化常量表达式（支持单常量导入与 {@code Class.*} 通配导入）。 */
    private static Map<String, String> staticEventConstants(CompilationUnitTree unit) {
        Map<String, String> constants = new TreeMap<>();
        for (ImportTree importTree : unit.getImports()) {
            if (!importTree.isStatic()) {
                continue;
            }
            String imported = dottedName(importTree.getQualifiedIdentifier());
            int lastDot = imported.lastIndexOf('.');
            if (lastDot < 0) {
                continue;
            }
            String member = imported.substring(lastDot + 1);
            String ownerPath = imported.substring(0, lastDot);
            String owner = ownerPath.substring(ownerPath.lastIndexOf('.') + 1);
            if (!owner.endsWith("Events")) {
                continue;
            }
            if (member.equals("*")) {
                for (String constant : EventKind.whitelist().keySet()) {
                    int constantDot = constant.lastIndexOf('.');
                    if (constant.substring(0, constantDot).equals(owner)) {
                        constants.put(constant.substring(constantDot + 1), constant);
                    }
                }
            } else {
                constants.put(member, owner + "." + member);
            }
        }
        return constants;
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
