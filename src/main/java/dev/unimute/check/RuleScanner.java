package dev.unimute.check;

import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.BlockTree;
import com.sun.source.tree.BreakTree;
import com.sun.source.tree.CaseLabelTree;
import com.sun.source.tree.CaseTree;
import com.sun.source.tree.CatchTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ContinueTree;
import com.sun.source.tree.EmptyStatementTree;
import com.sun.source.tree.EnhancedForLoopTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.ForLoopTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.IfTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.ModifiersTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.StatementTree;
import com.sun.source.tree.SwitchExpressionTree;
import com.sun.source.tree.SwitchTree;
import com.sun.source.tree.ThrowTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.tree.YieldTree;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.TreeScanner;
import com.sun.source.util.Trees;
import dev.unimute.failure.HostCodes;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import javax.lang.model.element.Modifier;

/**
 * 规则实现。全部基于 javac 的语法树，而不是正则：正则无法区分“catch 里抛异常”与
 * “catch 里把异常变量名当字符串提到”。
 *
 * <p>合法的失败出路只有一种形态：抛出，或调用以 {@code refuse}/{@code reportDefect}/
 * {@code emitRefusal}/{@code requirePresent}/{@code failWith} 命名的拒绝汇。这条约定让
 * “有没有报告失败”成为语法可判定的事实。
 */
final class RuleScanner extends TreePathScanner<Void, Void> {

    /** 码常量的形态：全大写下划线标识符（{@code DRAW_FAILED}、{@code UI_NOTICE_SHOWN} 这类）。 */
    private static final java.util.regex.Pattern CODE_CONSTANT =
            java.util.regex.Pattern.compile("^[A-Z][A-Z0-9_]{3,}$");

    /**
     * {@link HostCodes} 登记表的全部码值。SC009 拿它比对字面量：与登记值逐字相同、而声明又不在登记表本身的常量，
     * 就是「登记与产出分处两地」——报表按码聚合时，两份定义里总有一份对不上号。
     *
     * <p>取的是登记表自己的公开查询入口，规则侧不再维护第二份码表（两份码表本身就是这条规则要拦的形态）。
     */
    private static final Set<String> REGISTERED_HOST_CODES = HostCodes.all();

    private static final Set<String> SINK_NAMES =
            Set.of("refuse", "emitRefusal", "reportDefect", "requirePresent", "failWith");
    /** 拒绝记录的唯一构造入口：对它的调用不依赖调用点命名，总是构成合法出路。 */
    private static final List<String> REFUSALS_RECEIVERS = List.of("Refusals", "dev.unimute.failure.Refusals");
    private static final List<String> EMPTY_FACTORIES =
            List.of("Optional.empty", "Collections.emptyList", "Collections.emptySet", "Collections.emptyMap", "List.of",
                    "Map.of", "Set.of");
    /** {@code Objects.isNull(x)} 为真即目标缺失；{@code Objects.nonNull(x)} 为真即目标存在。 */
    private static final List<String> OBJECTS_MISSING_WHEN_TRUE =
            List.of("Objects.isNull", "java.util.Objects.isNull");
    private static final List<String> OBJECTS_MISSING_WHEN_FALSE =
            List.of("Objects.nonNull", "java.util.Objects.nonNull");
    private static final List<String> OPTIONAL_FACTORIES =
            List.of("Optional.of", "Optional.ofNullable", "java.util.Optional.of", "java.util.Optional.ofNullable");
    /** 语法可判定的常量产出：字面量、字段访问、无参裸名方法调用。带参数调用与运算结果都不在其列。 */
    private static final Set<Tree.Kind> LITERAL_KINDS = Set.of(
            Tree.Kind.STRING_LITERAL,
            Tree.Kind.INT_LITERAL,
            Tree.Kind.LONG_LITERAL,
            Tree.Kind.FLOAT_LITERAL,
            Tree.Kind.DOUBLE_LITERAL,
            Tree.Kind.CHAR_LITERAL,
            Tree.Kind.BOOLEAN_LITERAL,
            Tree.Kind.NULL_LITERAL);

    /**
     * 上游包名前缀：这些目录下的类是**兼容垫片**，它们按上游语义返回 null / 兜底值不是我们的缺陷。
     *
     * <p>为什么是范围豁免而不是逐个方法加 {@code @ExplicitAbstain}：「上游返回 null 就是语义」是目录级的
     * 事实，逐方法加弃权会让弃权数膨胀（阈值 ≤8 立刻失去意义），真缺陷会被淹在一堆豁免里。
     *
     * <p>豁免的条件是**可单独审计**的：该类型的 javadoc 里必须有一行 {@code upstream:} 写明对标版本与方法。
     * 没有这一行就不是「我们知道上游怎么写的」，而是「我们没看就返回了 null」，照旧报。
     */
    private static final java.util.List<String> SHIM_ROOTS = java.util.List.of(
            "org/spongepowered/", "net/fabricmc/", "net/minecraftforge/", "org/apache/logging/", "cpw/mods/");

    /** 豁免的规则：垫片的 null 守卫 / 吞异常 / 兜底返回。SC001、SC005–SC009 一律不豁免。 */
    private static final java.util.Set<RuleId> SHIM_EXEMPT_RULES =
            java.util.Set.of(RuleId.SC002, RuleId.SC003, RuleId.SC004);

    private final CompilationUnitTree unit;
    private final Trees trees;
    private final String file;
    private final List<Finding> findings;
    private final SealedIndex sealedIndex;
    /** 本编译单元内声明为 Optional 的变量名 —— javac 只 parse 不 analyze，Optional 归属靠这个语法事实判定。 */
    private final Set<String> optionalVariables;
    /** 本编译单元内「拒绝汇名 + 声明全是空体」的方法名：调用它们等于什么都没做，不构成提出路。 */
    private final Set<String> emptySinkDeclarations;
    /** 本编译单元是否就是 {@link HostCodes} 本身——码表自己当然要写下每一个已登记的字面量。 */
    private final boolean hostCodeRegistry;
    /**
     * 本编译单元里<b>接口</b>内声明的 String 常量字段名：接口字段隐含 {@code public static final}，
     * 一个字都不写也是常量——`LaunchChoice.UNAVAILABLE = "UI_LAUNCH_CHOICE_UNAVAILABLE"` 就是这么漏过去的。
     */
    private final Set<String> interfaceStringConstants;

    private RuleScanner(
            CompilationUnitTree unit, Trees trees, String file, List<Finding> findings, SealedIndex sealedIndex) {
        this.unit = unit;
        this.trees = trees;
        this.file = file;
        this.findings = findings;
        this.sealedIndex = sealedIndex;
        this.optionalVariables = optionalVariables(unit);
        this.emptySinkDeclarations = collectEmptySinkDeclarations(unit);
        this.hostCodeRegistry = isHostCodeRegistry(unit);
        this.interfaceStringConstants = interfaceStringConstantNames(unit);
    }

    static List<Finding> scan(CompilationUnitTree unit, Trees trees, String file) {
        return scan(unit, trees, file, SealedIndex.empty());
    }

    static List<Finding> scan(CompilationUnitTree unit, Trees trees, String file, SealedIndex sealedIndex) {
        List<Finding> findings = new ArrayList<>();
        new RuleScanner(unit, trees, file, findings, sealedIndex).scan(unit, null);
        return findings;
    }

    @Override
    public Void visitCatch(CatchTree node, Void unused) {
        List<? extends StatementTree> statements = node.getBlock().getStatements();
        boolean anyRealStatement = statements.stream().anyMatch(statement -> !(statement instanceof EmptyStatementTree));
        if (!anyRealStatement) {
            report(RuleId.SC001, node, "catch 块为空：" + describeCaught(node) + " 被完全吞掉");
        } else if (!reportsFailure(node.getBlock()) && !shimExempt(RuleId.SC002)) {
            report(
                    RuleId.SC002,
                    node,
                    "catch 块既不抛出也不生成拒绝记录：" + describeCaught(node) + " 被静默处理");
            if (returnsDefault(node.getBlock()) && !shimExempt(RuleId.SC004)) {
                report(RuleId.SC004, node, "catch 块以默认值兜底返回：" + describeCaught(node) + " 被降级为默认结果");
            }
        }
        return super.visitCatch(node, unused);
    }

    /**
     * SC008：同一个失败汇只许有一个名字。
     *
     * <p>这条规则来自三次真实事故，形态完全一致：一个类里既存在 {@code reportDefect}（认可的汇），
     * 又出现另一个「记一条码 + 印一行」的私有方法（{@code reportFailure} 之类）。重写文件的人凭记忆写第二个名字，
     * <b>编译挡不住</b>（名不同、语义同），于是一整条失败出路被静默带走：
     *
     * <ol>
     *   <li>{@code ModsButton#fieldValue} 的汇被整体重写带回 {@code println}；</li>
     *   <li>{@code SplashStatus} 新写的两处 catch 各自另起 {@code reportFailure}；</li>
     *   <li>{@code WindowBrand#applyGlfwTitle} 调了不存在的 {@code reportFailure}，编译直接不过。</li>
     * </ol>
     *
     * <p>判据是语法可判定的：方法体里<b>同时</b>出现「码常量（全大写下划线标识符）」与「印一行的调用」，
     * 而方法名又不在 {@link #SINK_NAMES} 里。这一形态除了失败汇没有别的用途。
     */
    @Override
    public Void visitMethod(MethodTree node, Void unused) {
        if (!abstained() && node.getBody() != null && !isSinkName(node.getName().toString())
                && takesNoOutputTarget(node) && isThinSink(node.getBody())) {
            report(
                    RuleId.SC008,
                    node,
                    "第二个「记码 + 印一行」的失败汇：" + node.getName() + "——只许 reportDefect 这一个名字，"
                            + "别名就是第二个入口，重写时必然分叉");
        }
        return super.visitMethod(node, unused);
    }

    /**
     * SC009：已登记诊断码只许有一份字面量定义，而且必须就在 {@link HostCodes} 里。
     *
     * <p>这条规则的由来是一次真实断裂：{@code UI_LOAD_REPORT_UNAVAILABLE} 在两个宿主类里各写了一遍字面量，
     * 报表按码聚合时那张表里没有它——两份定义谁都认不下号，一条真实降级就这么从统计里消失。
     * 它之前那一版约定是「产出点各自持一份同名常量」（{@code ModsButton.BUILD_FAILED} 这类），
     * 于是「登记一个码就要有产出点、长出产出点就要登记」全靠人眼复核；这条规则把那一半降成机器判据。
     *
     * <p>判据是语法 + 登记表比对的合取，三个条件同时成立才报：
     * <ol>
     *   <li>声明是 {@code static final String X = "字面量"}（实例字段、局部变量、非字面量初始化式都不在范围内）；</li>
     *   <li>字面量的值逐字等于登记表里的某个码（{@link HostCodes#all()}，不另立码表）；</li>
     *   <li>声明不在 {@link HostCodes} 这个编译单元本身里——码表当然要写下每一个登记值。</li>
     * </ol>
     *
     * <p>正确的写法是引用 {@code HostCodes.<同名常量>}：值只有一个来源，重命名时编译期就会一起报错。
     */
    @Override
    public Void visitVariable(VariableTree node, Void unused) {
        if (!hostCodeRegistry) {
            constantValue(node)
                    .filter(REGISTERED_HOST_CODES::contains)
                    .ifPresent(code -> report(
                            RuleId.SC009,
                            node,
                            "已登记诊断码的第二份字面量定义：" + node.getName() + " = \"" + code
                                    + "\"——登记与产出分处两地，报表按码聚合时对不上号；改为引用 HostCodes 里的同名常量"));
        }
        return super.visitVariable(node, unused);
    }

    /**
     * SC009 认的常量形态：显式的 {@code static final String}，或接口里那个隐含 static final 的字段。
     */
    private Optional<String> constantValue(VariableTree node) {
        Optional<String> explicit = stringConstantValue(node);
        if (explicit.isPresent()) {
            return explicit;
        }
        if (!interfaceStringConstants.contains(node.getName().toString())) {
            return Optional.empty();
        }
        return literalString(node);
    }

    /** 本编译单元里接口内的 String 常量字段名（接口字段的修饰符是隐含的，语法树上读不到）。 */
    private static Set<String> interfaceStringConstantNames(CompilationUnitTree unit) {
        Set<String> names = new LinkedHashSet<>();
        for (Tree type : unit.getTypeDecls()) {
            collectInterfaceConstants(type, names);
        }
        return names;
    }

    private static void collectInterfaceConstants(Tree type, Set<String> names) {
        if (!(type instanceof ClassTree clazz) || clazz.getKind() != Tree.Kind.INTERFACE) {
            return;
        }
        for (Tree member : clazz.getMembers()) {
            if (member instanceof VariableTree variable) {
                String declared = variable.getType() == null ? "" : variable.getType().toString();
                if (("String".equals(declared) || "java.lang.String".equals(declared))
                        && literalString(variable).isPresent()) {
                    names.add(variable.getName().toString());
                }
            } else if (member instanceof ClassTree nested) {
                collectInterfaceConstants(nested, names);
            }
        }
    }

    /** 初始化式是不是字符串字面量；是就返回它的值。 */
    private static Optional<String> literalString(VariableTree node) {
        if (node.getInitializer() instanceof LiteralTree literal
                && literal.getKind() == Tree.Kind.STRING_LITERAL
                && literal.getValue() instanceof String value) {
            return Optional.of(value);
        }
        return Optional.empty();
    }

    /**
     * {@code static final String X = "字面量"} 里的那个字面量；其余形态一律视为「不在本规则范围内」，
     * 返回空而不是某个哨兵值——哨兵值会让「不是常量」与「常量值是空串」在调用点上长得一样。
     */
    private static Optional<String> stringConstantValue(VariableTree node) {
        Set<Modifier> flags = node.getModifiers().getFlags();
        if (!flags.contains(Modifier.STATIC) || !flags.contains(Modifier.FINAL)) {
            return Optional.empty();
        }
        String type = node.getType() == null ? "" : node.getType().toString();
        if (!"String".equals(type) && !"java.lang.String".equals(type)) {
            return Optional.empty();
        }
        return literalString(node);
    }

    /** 本编译单元是不是 {@code package dev.unimute.failure;} 下的顶层类型 {@code HostCodes}。 */
    private static boolean isHostCodeRegistry(CompilationUnitTree unit) {
        String packageName = unit.getPackageName() == null ? "" : unit.getPackageName().toString();
        return "dev.unimute.failure".equals(packageName)
                && unit.getTypeDecls().stream()
                        .anyMatch(declaration -> declaration instanceof ClassTree clazz
                                && "HostCodes".contentEquals(clazz.getSimpleName()));
    }

    /**
     * 「薄失败汇」的语法形态：<b>方法体的每一条语句都只是在记码或印一行</b>，没有分支、没有循环、没有业务动作。
     *
     * <p>判据必须这么窄。第一版只要「出现码常量 + 出现印一行」就报，结果 CLI 的 {@code main}/{@code usage}、
     * 计划的 {@code printPlan} 全被扫进来——一条把正常输出判成缺陷的规则，噪声会把它自己废掉。
     * 真正的形态是「这个方法除了报失败什么都不做」：那样它才是汇的第二个名字。
     */
    private boolean isThinSink(BlockTree body) {
        boolean[] prints = new boolean[1];
        boolean[] codes = new boolean[1];
        for (StatementTree statement : body.getStatements()) {
            if (statement instanceof ReturnTree) {
                continue;
            }
            if (!expressionOf(statement).map(RuleScanner::isPrintOrRecordCall).orElse(false)) {
                return false;
            }
            prints[0] = true;
        }
        if (!prints[0]) {
            return false;
        }
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitIdentifier(IdentifierTree identifier, Void unused) {
                if (CODE_CONSTANT.matcher(identifier.getName().toString()).matches()) {
                    codes[0] = true;
                }
                return super.visitIdentifier(identifier, unused);
            }
        }.scan(body, null);
        return codes[0];
    }

    /**
     * 汇是「自己找出口」的：它不接收别人递进来的输出目标。
     *
     * <p>这一条把 CLI 与汇总打印摘出去——{@code printPlan(PrintStream, LaunchPlan)}、{@code usage(PrintStream, String)}
     * 这类方法体同样「只印不干别的」，但它们印到调用方给的流上，是打印器而不是失败汇。
     * 一次实测：判据不加这一条，四个打印器被报成「第二个失败汇」，而它们一个都不是。
     */
    private static boolean takesNoOutputTarget(MethodTree node) {
        if (node.getParameters().isEmpty()) {
            return false;
        }
        for (VariableTree parameter : node.getParameters()) {
            String type = parameter.getType().toString();
            if (type.endsWith("PrintStream") || type.endsWith("PrintWriter") || type.endsWith("Writer")
                    || type.endsWith("OutputStream") || type.endsWith("Consumer")
                    || type.endsWith("StringBuilder")) {
                return false;
            }
        }
        return true;
    }

    /** 一条语句里的那个表达式：表达式语句取自身，带初始化的变量声明取初始化式，其余没有表达式。 */
    private static Optional<ExpressionTree> expressionOf(StatementTree statement) {
        if (statement instanceof com.sun.source.tree.ExpressionStatementTree statement0) {
            return Optional.of(statement0.getExpression());
        }
        if (statement instanceof VariableTree variable) {
            return Optional.ofNullable(variable.getInitializer());
        }
        return Optional.empty();
    }

    /** 一次「印一行」或「记一条码」的调用。 */
    private static boolean isPrintOrRecordCall(ExpressionTree expression) {
        if (!(expression instanceof MethodInvocationTree invocation)) {
            return false;
        }
        String called = invocation.getMethodSelect().toString();
        return called.endsWith("println") || called.endsWith("printf") || called.endsWith("print")
                || called.endsWith("recordGap") || called.endsWith("emitRefusal");
    }

    @Override
    public Void visitIf(IfTree node, Void unused) {
        if (!abstained()) {
            Tree.Kind relation = nullComparisonKind(node.getCondition());
            if (relation != null) {
                reportGuardedDefault(
                        RuleId.SC003,
                        node,
                        relation == Tree.Kind.EQUAL_TO ? node.getThenStatement() : node.getElseStatement());
            }
            List<Guard> guards = new ArrayList<>();
            collectGuards(node.getCondition(), false, guards);
            for (Guard guard : guards) {
                reportGuardedDefault(
                        guard.rule(), node, guard.missingNow() ? node.getThenStatement() : node.getElseStatement());
            }
        }
        return super.visitIf(node, unused);
    }

    /** 守卫分支（单语句块取其唯一语句）直接退出 / 返回默认值，且子树内既无 throw 也无拒绝汇。 */
    private void reportGuardedDefault(RuleId rule, IfTree node, StatementTree branch) {
        if (shimExempt(rule)) {
            return;
        }
        if (branch != null && isSilentExit(branch) && !reportsFailure(branch)) {
            report(rule, node, guardMessage(rule) + node.getCondition());
        }
    }

    private static String guardMessage(RuleId rule) {
        return switch (rule) {
            case SC003 -> "null 守卫分支直接退出/返回默认值，未生成拒绝记录也未显式弃权：";
            case SC005 -> "Objects.isNull/Objects.nonNull 守卫分支直接退出/返回默认值，未生成拒绝记录也未显式弃权：";
            case SC006 -> "Optional.isEmpty/Optional.isPresent 守卫分支直接退出/返回默认值，未生成拒绝记录也未显式弃权：";
            default -> throw new IllegalArgumentException("规则 " + rule + " 不是守卫规则，没有对应的守卫消息");
        };
    }

    /** sealed 结果类型的 switch 语句：失败分支必须被消费（匹配并处理，或显式传播）。 */
    @Override
    public Void visitSwitch(SwitchTree node, Void unused) {
        if (!abstained()) {
            inspectSealedSwitch(node.getExpression(), node.getCases(), node);
        }
        return super.visitSwitch(node, unused);
    }

    /** sealed 结果类型的 switch 表达式：同上。 */
    @Override
    public Void visitSwitchExpression(SwitchExpressionTree node, Void unused) {
        if (!abstained()) {
            inspectSealedSwitch(node.getExpression(), node.getCases(), node);
        }
        return super.visitSwitchExpression(node, unused);
    }

    /**
     * SC007 的四种判定形态（范围限制见 docs/static-check-rules.md）：
     * <ol>
     *   <li>有 default，但 default 体里没有 throw —— 未匹配到的分支被静默丢弃；</li>
     *   <li>没有 default，且 case 未覆盖索引里的全部叶子子类型 —— 分支被丢弃；</li>
     *   <li>某个 case 体为空或只有 break —— 匹配了却不处理；</li>
     *   <li>混合形态下，某个 case 体只产出一个常量 —— 匹配到的结果被一个兜底常量顶替。</li>
     * </ol>
     */
    private void inspectSealedSwitch(ExpressionTree selector, List<? extends CaseTree> cases, Tree switchTree) {
        ExpressionTree selected = selector;
        while (selected instanceof ParenthesizedTree parenthesized) {
            selected = parenthesized.getExpression();
        }
        if (selected instanceof IdentifierTree identifier) {
            sealedIndex
                    .resolve(declaredTypeOf(identifier.getName().toString()), unit)
                    .ifPresent(sealed -> judgeSealedSwitch(sealed, cases, switchTree));
        }
    }

    private void judgeSealedSwitch(SealedIndex.SealedType sealed, List<? extends CaseTree> cases, Tree switchTree) {
        List<? extends CaseTree> defaultCases =
                cases.stream().filter(RuleScanner::isDefaultCase).toList();
        if (defaultCases.isEmpty()) {
            List<String> missing = missingPermitted(sealed, cases);
            if (!missing.isEmpty()) {
                report(
                        RuleId.SC007,
                        switchTree,
                        "sealed 结果类型 " + sealed.relativeName()
                                + " 的 switch 没有 default 且未覆盖全部叶子子类型，缺失分支: "
                                + String.join(", ", missing));
            }
        } else {
            for (CaseTree defaultCase : defaultCases) {
                if (!throwsOutright(defaultCase)) {
                    report(
                            RuleId.SC007,
                            defaultCase,
                            "sealed 结果类型 " + sealed.relativeName() + " 的 default 分支没有抛出：未匹配的失败分支被静默丢弃");
                }
            }
        }
        boolean mixedBranches = cases.stream()
                .filter(caseTree -> !isDefaultCase(caseTree))
                .anyMatch(caseTree -> usesBinding(caseBody(caseTree), bindingNames(caseTree)));
        for (int index = 0; index < cases.size(); index++) {
            CaseTree caseTree = cases.get(index);
            if (isDefaultCase(caseTree)) {
                continue;
            }
            List<? extends Tree> body = caseBody(caseTree);
            if (isDroppedBody(body, mayFallThrough(caseTree, index, cases.size()))) {
                report(
                        RuleId.SC007,
                        caseTree,
                        "sealed 结果类型 " + sealed.relativeName() + " 的 case 分支未处理匹配到的结果（空体或仅 break）");
            } else if (mixedBranches
                    && isConstantPlaceholder(body, bindingNames(caseTree))
                    && coversSealedResult(sealed, caseTree)) {
                report(
                        RuleId.SC007,
                        caseTree,
                        "sealed 结果类型 " + sealed.relativeName()
                                + " 的 case 分支只产出一个常量：匹配到的结果被兜底常量顶替，失败分支被静默丢弃");
            }
        }
    }

    /** 该 case 的标签覆盖到至少一个叶子子类型；标签不是 sealed 子类型/父类型时不在常量兜底形态内。 */
    private boolean coversSealedResult(SealedIndex.SealedType sealed, CaseTree caseTree) {
        return caseTree.getLabels().stream()
                .filter(label -> label.getKind() != Tree.Kind.DEFAULT_CASE_LABEL)
                .anyMatch(label -> !sealedIndex
                        .coveredPermitted(sealed, labelTypeName(label), unit)
                        .isEmpty());
    }

    /** 语句式 case 的空体可以靠落穿交给下一个 case 处理；规则式 case 与末尾 case 没有落穿对象。 */
    private static boolean mayFallThrough(CaseTree caseTree, int index, int caseCount) {
        return caseTree.getCaseKind() == CaseTree.CaseKind.STATEMENT && index < caseCount - 1;
    }

    private List<String> missingPermitted(SealedIndex.SealedType sealed, List<? extends CaseTree> cases) {
        Set<String> covered = new TreeSet<>();
        for (CaseTree caseTree : cases) {
            for (CaseLabelTree label : caseTree.getLabels()) {
                if (label.getKind() != Tree.Kind.DEFAULT_CASE_LABEL) {
                    covered.addAll(sealedIndex.coveredPermitted(sealed, labelTypeName(label), unit));
                }
            }
        }
        return sealedIndex.leaves(sealed).stream().filter(leaf -> !covered.contains(leaf)).toList();
    }

    private static boolean isDefaultCase(CaseTree caseTree) {
        return caseTree.getLabels().stream().anyMatch(label -> label.getKind() == Tree.Kind.DEFAULT_CASE_LABEL);
    }

    /** case 体的顶层语句序列：规则式取 {@code body}（块则取其语句），语句式取 {@code statements}。 */
    private static List<? extends Tree> caseBody(CaseTree caseTree) {
        if (caseTree.getCaseKind() == CaseTree.CaseKind.RULE) {
            Tree body = caseTree.getBody();
            if (body instanceof BlockTree block) {
                return block.getStatements();
            }
            return body == null ? List.of() : List.of(body);
        }
        List<? extends StatementTree> statements = caseTree.getStatements();
        return statements == null ? List.of() : statements;
    }

    /** default 是否显式传播失败：只看顶层语句里有没有 throw，不做异常类型与嵌套条件的语义判定。 */
    private static boolean throwsOutright(CaseTree defaultCase) {
        return caseBody(defaultCase).stream().anyMatch(statement -> statement instanceof ThrowTree);
    }

    /**
     * case 体是否「匹配了却不处理」：只有 break / 空语句即违规；空体在规则式下总是违规，
     * 在语句式下只有末尾 case（无可落穿的下一分支）才算违规。
     */
    private static boolean isDroppedBody(List<? extends Tree> body, boolean mayFallThrough) {
        if (body.isEmpty()) {
            return !mayFallThrough;
        }
        return body.stream()
                .allMatch(statement -> statement instanceof BreakTree || statement instanceof EmptyStatementTree);
    }

    /**
     * case 体是否「用一个常量顶替匹配到的结果」：体只由一个语法可判定的常量产出构成 —— 字面量、
     * 字段访问、无参裸名方法调用，或 {@code return}/{@code yield} 其中一种。只在混合形态下才判定，
     * 由调用方保证；整表都产常量的 switch 属于该类型的正常取值，不是兜底顶替。
     */
    private static boolean isConstantPlaceholder(List<? extends Tree> body, Set<String> bindings) {
        return body.size() == 1 && isConstantProduction(body.get(0), bindings);
    }

    private static boolean isConstantProduction(Tree statement, Set<String> bindings) {
        if (statement instanceof ReturnTree returnTree) {
            return returnTree.getExpression() != null && isConstantValue(returnTree.getExpression(), bindings);
        }
        if (statement instanceof YieldTree yieldTree) {
            return isConstantValue(yieldTree.getValue(), bindings);
        }
        return statement instanceof ExpressionTree expression && isConstantValue(expression, bindings);
    }

    /**
     * 语法可判定的常量取值：字面量、成员选择形式的字段访问（{@code X.Y}，接收者是本 case 绑定变量的除外 ——
     * 那是在用绑定变量）、无参且以裸名调用的方法（{@code foo()}）。带参数的方法调用、三元、字符串拼接等
     * 无法静态定值，明确不判定（见 docs/static-check-rules.md）。
     */
    private static boolean isConstantValue(ExpressionTree expression, Set<String> bindings) {
        ExpressionTree candidate = withoutParentheses(expression);
        if (LITERAL_KINDS.contains(candidate.getKind())) {
            return true;
        }
        if (candidate instanceof MemberSelectTree fieldAccess) {
            return !(withoutParentheses(fieldAccess.getExpression()) instanceof IdentifierTree receiver
                    && bindings.contains(receiver.getName().toString()));
        }
        return candidate instanceof MethodInvocationTree invocation
                && invocation.getArguments().isEmpty()
                && invocation.getMethodSelect() instanceof IdentifierTree;
    }

    private static ExpressionTree withoutParentheses(ExpressionTree expression) {
        ExpressionTree candidate = expression;
        while (candidate instanceof ParenthesizedTree parenthesized) {
            candidate = parenthesized.getExpression();
        }
        return candidate;
    }

    /** case 标签绑定的变量名：{@code case Ok ok ->} 得到 {@code ok}，{@code case Ok ok when ...} 同样得到 {@code ok}。 */
    private static Set<String> bindingNames(CaseTree caseTree) {
        Set<String> names = new HashSet<>();
        for (CaseLabelTree label : caseTree.getLabels()) {
            String text = label.toString();
            int space = text.indexOf(' ');
            if (space < 0) {
                continue;
            }
            String name = text.substring(space + 1).strip();
            for (char boundary : new char[] {' ', ',', '(', ')'}) {
                int index = name.indexOf(boundary);
                if (index >= 0) {
                    name = name.substring(0, index);
                }
            }
            name = name.strip();
            if (!name.isEmpty() && Character.isJavaIdentifierStart(name.charAt(0))) {
                names.add(name);
            }
        }
        return names;
    }

    /** case 体是否使用了自己的绑定变量：调用它的方法、读它的字段都表现为该名字的标识符出现。 */
    private static boolean usesBinding(List<? extends Tree> body, Set<String> bindings) {
        if (bindings.isEmpty()) {
            return false;
        }
        boolean[] used = {false};
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitIdentifier(IdentifierTree node, Void unused) {
                if (bindings.contains(node.getName().toString())) {
                    used[0] = true;
                }
                return null;
            }
        }.scan(body, null);
        return used[0];
    }

    /** case 标签里的类型名文本：{@code Ok ok} → {@code Ok}，{@code Result.Refused r} → {@code Result.Refused}。 */
    private static Optional<String> labelTypeName(CaseLabelTree label) {
        String text = label.toString();
        int cut = text.length();
        for (char boundary : new char[] {' ', '\t', '(', ','}) {
            int index = text.indexOf(boundary);
            if (index >= 0 && index < cut) {
                cut = index;
            }
        }
        String type = text.substring(0, cut).strip();
        return type.isEmpty() || "null".equals(type) ? Optional.empty() : Optional.of(type);
    }

    /** switch 选择子标识符的声明类型文本；按最内层作用域查找，找不到即判定范围外。 */
    private Optional<String> declaredTypeOf(String name) {
        List<Tree> ancestry = new ArrayList<>();
        for (TreePath path = getCurrentPath(); path != null; path = path.getParentPath()) {
            ancestry.add(path.getLeaf());
        }
        return ancestry.stream()
                .map(leaf -> declaredIn(leaf, name))
                .flatMap(Optional::stream)
                .findFirst();
    }

    private static Optional<String> declaredIn(Tree leaf, String name) {
        if (leaf instanceof MethodTree method) {
            return declaredType(method.getParameters(), name);
        }
        if (leaf instanceof BlockTree block) {
            return declaredType(block.getStatements(), name);
        }
        if (leaf instanceof ClassTree clazz) {
            return declaredType(clazz.getMembers(), name);
        }
        if (leaf instanceof EnhancedForLoopTree loop) {
            return matchingName(loop.getVariable(), name);
        }
        if (leaf instanceof ForLoopTree forLoop) {
            return declaredType(forLoop.getInitializer(), name);
        }
        if (leaf instanceof CatchTree caught) {
            return matchingName(caught.getParameter(), name);
        }
        if (leaf instanceof LambdaExpressionTree lambda) {
            return declaredType(lambda.getParameters(), name);
        }
        return Optional.empty();
    }

    private static Optional<String> declaredType(List<? extends Tree> declarations, String name) {
        return declarations.stream()
                .filter(declaration -> declaration instanceof VariableTree variable
                        && name.equals(variable.getName().toString()))
                .map(declaration -> (VariableTree) declaration)
                .findFirst()
                .flatMap(RuleScanner::typeTextOf);
    }

    private static Optional<String> matchingName(VariableTree variable, String name) {
        return name.equals(variable.getName().toString()) ? typeTextOf(variable) : Optional.empty();
    }

    private static Optional<String> typeTextOf(VariableTree variable) {
        return Optional.ofNullable(variable.getType()).map(Tree::toString);
    }

    /** 一条守卫谓词：{@code missingNow} 为真时守卫分支是 then，否则是 else。 */
    private record Guard(RuleId rule, boolean missingNow) {}

    /** 收集条件里的守卫谓词；{@code negated} 记录上层 {@code !} 的翻转，复合条件下该翻转传到两侧（近似，宁多报不漏报）。 */
    private void collectGuards(Tree condition, boolean negated, List<Guard> guards) {
        if (condition instanceof ParenthesizedTree parenthesized) {
            collectGuards(parenthesized.getExpression(), negated, guards);
        } else if (condition instanceof UnaryTree unary && unary.getKind() == Tree.Kind.LOGICAL_COMPLEMENT) {
            collectGuards(unary.getExpression(), !negated, guards);
        } else if (condition instanceof BinaryTree binary) {
            collectGuards(binary.getLeftOperand(), negated, guards);
            collectGuards(binary.getRightOperand(), negated, guards);
        } else if (condition instanceof MethodInvocationTree invocation) {
            classifyGuard(invocation, negated, guards);
        }
    }

    private void classifyGuard(MethodInvocationTree invocation, boolean negated, List<Guard> guards) {
        String select = invocation.getMethodSelect().toString();
        if (OBJECTS_MISSING_WHEN_TRUE.contains(select)) {
            guards.add(new Guard(RuleId.SC005, true != negated));
        } else if (OBJECTS_MISSING_WHEN_FALSE.contains(select)) {
            guards.add(new Guard(RuleId.SC005, false != negated));
        } else if (invocation.getMethodSelect() instanceof MemberSelectTree memberSelect
                && isOptionalReceiver(memberSelect.getExpression())) {
            String name = memberSelect.getIdentifier().toString();
            if ("isEmpty".equals(name)) {
                guards.add(new Guard(RuleId.SC006, true != negated));
            } else if ("isPresent".equals(name)) {
                guards.add(new Guard(RuleId.SC006, false != negated));
            }
        }
    }

    /** Optional 归属只按语法事实判定：本单元声明为 Optional 的变量，或 Optional.of/ofNullable 的直接调用。 */
    private boolean isOptionalReceiver(ExpressionTree receiver) {
        if (receiver instanceof IdentifierTree identifier) {
            return optionalVariables.contains(identifier.getName().toString());
        }
        if (receiver instanceof MethodInvocationTree invocation) {
            return OPTIONAL_FACTORIES.contains(invocation.getMethodSelect().toString());
        }
        return false;
    }

    private static Set<String> optionalVariables(CompilationUnitTree unit) {
        Set<String> names = new HashSet<>();
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitVariable(VariableTree node, Void unused) {
                Tree declaredType = node.getType();
                String type = declaredType == null ? "" : declaredType.toString();
                if (type.startsWith("Optional") || type.startsWith("java.util.Optional")) {
                    names.add(node.getName().toString());
                }
                return super.visitVariable(node, unused);
            }
        }.scan(unit, null);
        return Set.copyOf(names);
    }

    /** 在 catch / null 守卫的子树里找“提出路”：throw 或调用拒绝汇。 */
    boolean reportsFailure(Tree subtree) {
        boolean[] found = {false};
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitThrow(ThrowTree node, Void unused) {
                found[0] = true;
                return null;
            }

            @Override
            public Void visitMethodInvocation(MethodInvocationTree node, Void unused) {
                if (reportsThroughCall(node)) {
                    found[0] = true;
                    return null;
                }
                return super.visitMethodInvocation(node, unused);
            }
        }.scan(subtree, null);
        return found[0];
    }

    /**
     * 一次调用是否构成提出路。两条判定：
     * <ul>
     *   <li>调用 {@code Refusals} 的汇聚方法是唯一审计过的出口，与调用点命名无关，总是成立；</li>
     *   <li>名为拒绝汇的方法调用按名字放行，但同一个编译单元里该名字的声明若是空体，调用它等于什么都没做，
     *       不放行 —— 「一个空方法即可放行」正是这条规则要堵的漏。</li>
     * </ul>
     * 跨编译单元的拒绝汇名调用仍按名字放行，这是已写入 docs 的能力边界（语法层看不到别的文件的实现）。
     */
    private boolean reportsThroughCall(MethodInvocationTree invocation) {
        if (invocation.getMethodSelect() instanceof MemberSelectTree memberSelect
                && REFUSALS_RECEIVERS.contains(memberSelect.getExpression().toString())) {
            return true;
        }
        String name = invocationName(invocation);
        return isSinkName(name) && !emptySinkDeclarations.contains(name);
    }

    /** 本单元内「拒绝汇名 + 声明全是空体」的方法名；重载里只要有一个非空体，该名字就仍可放行。 */
    private static Set<String> collectEmptySinkDeclarations(CompilationUnitTree unit) {
        Map<String, Boolean> hasBody = new HashMap<>();
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitMethod(MethodTree node, Void unused) {
                String name = node.getName().toString();
                if (isSinkName(name)) {
                    boolean nonEmpty = node.getBody() != null && !node.getBody().getStatements().isEmpty();
                    hasBody.merge(name, nonEmpty, Boolean::logicalOr);
                }
                return super.visitMethod(node, unused);
            }
        }.scan(unit, null);
        Set<String> empty = new HashSet<>();
        hasBody.forEach((name, nonEmpty) -> {
            if (!nonEmpty) {
                empty.add(name);
            }
        });
        return Set.copyOf(empty);
    }

    static boolean isSinkName(String name) {
        if (SINK_NAMES.contains(name)) {
            return true;
        }
        return name.startsWith("refuse") && name.length() > "refuse".length()
                && Character.isUpperCase(name.charAt("refuse".length()));
    }

    static String invocationName(MethodInvocationTree node) {
        ExpressionTree select = node.getMethodSelect();
        if (select instanceof IdentifierTree identifier) {
            return identifier.getName().toString();
        }
        if (select instanceof MemberSelectTree memberSelect) {
            return memberSelect.getIdentifier().toString();
        }
        return "";
    }

    /**
     * 当前编译单元是否属于「上游包名前缀垫片 + javadoc 有 {@code upstream:} 行」，且该规则属于可豁免的三条。
     *
     * <p>产品代码（{@code dev/unimute/**}）永远返回 false：我们自己的代码不享受这条。
     */
    private boolean shimExempt(RuleId rule) {
        if (!SHIM_EXEMPT_RULES.contains(rule)) {
            return false;
        }
        String normalized = file.replace('\\', '/');
        boolean inShim = false;
        for (String root : SHIM_ROOTS) {
            if (normalized.contains(root)) {
                inShim = true;
                break;
            }
        }
        if (!inShim || normalized.contains("dev/unimute/")) {
            return false;
        }
        return hasUpstreamLine();
    }

    /** 文件里有没有一行 {@code upstream:}——那是这条豁免唯一的凭据，没有它就不是垫片语义，是没看就返回。 */
    private boolean hasUpstreamLine() {
        java.nio.file.Path path = java.nio.file.Path.of(file);
        if (!java.nio.file.Files.isRegularFile(path)) {
            return false;
        }
        try {
            String source = java.nio.file.Files.readString(path, java.nio.charset.StandardCharsets.UTF_8);
            return java.util.regex.Pattern.compile("(?m)^\\s*\\*?\\s*upstream:(\\s|\\S)").matcher(source).find();
        } catch (java.io.IOException unreadable) {
            // 读不出来就当没有凭据：豁免要有证据，读不到文件不是豁免理由。
            throw new java.io.UncheckedIOException("读不出待检查的源文件，无法核实 upstream: 行: " + file, unreadable);
        }
    }

    private boolean abstained() {
        TreePath path = getCurrentPath();
        while (path != null) {
            Tree leaf = path.getLeaf();
            ModifiersTree modifiers = null;
            if (leaf instanceof MethodTree method) {
                modifiers = method.getModifiers();
            } else if (leaf instanceof ClassTree clazz) {
                modifiers = clazz.getModifiers();
            }
            if (modifiers != null) {
                for (AnnotationTree annotation : modifiers.getAnnotations()) {
                    if (annotation.getAnnotationType().toString().endsWith("ExplicitAbstain")) {
                        return true;
                    }
                }
            }
            if (leaf instanceof CompilationUnitTree) {
                return false;
            }
            path = path.getParentPath();
        }
        return false;
    }

    private static Tree.Kind nullComparisonKind(Tree condition) {
        if (condition instanceof BinaryTree binary) {
            if (isNullComparison(binary)) {
                return binary.getKind();
            }
            Tree.Kind left = nullComparisonKind(binary.getLeftOperand());
            if (left != null) {
                return left;
            }
            return nullComparisonKind(binary.getRightOperand());
        }
        if (condition instanceof ParenthesizedTree parenthesized) {
            return nullComparisonKind(parenthesized.getExpression());
        }
        return null;
    }

    private static boolean isNullComparison(BinaryTree binary) {
        if (binary.getKind() != Tree.Kind.EQUAL_TO && binary.getKind() != Tree.Kind.NOT_EQUAL_TO) {
            return false;
        }
        return binary.getRightOperand().getKind() == Tree.Kind.NULL_LITERAL
                || binary.getLeftOperand().getKind() == Tree.Kind.NULL_LITERAL;
    }

    private static boolean isSilentExit(StatementTree branch) {
        StatementTree statement = branch;
        if (branch instanceof BlockTree block && block.getStatements().size() == 1) {
            statement = block.getStatements().get(0);
        }
        if (statement instanceof ReturnTree returnTree) {
            return returnsDefaultValue(returnTree);
        }
        return statement instanceof ContinueTree || statement instanceof BreakTree;
    }

    private static boolean returnsDefaultValue(ReturnTree returnTree) {
        ExpressionTree expression = returnTree.getExpression();
        if (expression == null) {
            return true;
        }
        if (expression instanceof LiteralTree literal) {
            Object value = literal.getValue();
            if (value == null || Boolean.FALSE.equals(value)) {
                return true;
            }
            if (value instanceof Number number) {
                return number.doubleValue() == 0d;
            }
            return "".equals(value);
        }
        if (expression instanceof MethodInvocationTree invocation) {
            return EMPTY_FACTORIES.contains(invocation.getMethodSelect().toString());
        }
        return false;
    }

    private static boolean returnsDefault(Tree subtree) {
        boolean[] found = {false};
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitReturn(ReturnTree node, Void unused) {
                if (returnsDefaultValue(node)) {
                    found[0] = true;
                }
                return null;
            }
        }.scan(subtree, null);
        return found[0];
    }

    private static String describeCaught(CatchTree node) {
        return node.getParameter().getType() + " " + node.getParameter().getName();
    }

    private void report(RuleId rule, Tree tree, String message) {
        SourcePositions positions = trees.getSourcePositions();
        long position = positions.getStartPosition(unit, tree);
        long line = unit.getLineMap().getLineNumber(position);
        long column = unit.getLineMap().getColumnNumber(position);
        findings.add(new Finding(rule, file, line, column, message));
    }

    /**
     * 跨编译单元的 sealed 类型索引：sealed 类型全名 → permitted 子类型全名集合。
     *
     * <p>索引由 {@link StaticCheckRunner} 在解析完全部单元后一次性构建（单个单元看不出「这个接口是不是 sealed、
     * 有哪些 permitted 子类型」）。构建结果按全名排序、permitted 集合去重排序，与文件遍历顺序无关。
     *
     * <p>permitted 子类型有任何一个解析不到时，该 sealed 类型整体不进索引：覆盖度不可判定，就不做判定
     * （不确定时默认拒绝，而不是猜一个覆盖集）。
     *
     * <p>覆盖判定沿 permitted 边传递展开：一个 case 标签覆盖的类型是「标签类型自身 ∪ 它的全部传递子类型」，
     * 因此 {@code case Step other ->} 这种父类型兜底算覆盖 {@code Step} 的全部子类型。
     */
    static final class SealedIndex {

        record SealedType(String fqn, String packageName, String relativeName, List<String> permitted) {

            String simpleName() {
                int dot = fqn.lastIndexOf('.');
                return dot < 0 ? fqn : fqn.substring(dot + 1);
            }
        }

        private record Declaration(String fqn, String packageName, String relativeName, ClassTree clazz) {}

        private final List<SealedType> types;
        /** 索引里全部声明的全名（含非 sealed 的 permitted 子类型），用于把 case 标签解析成全名。 */
        private final List<String> declaredTypes;
        /** sealed 类型全名 → 可判定的 permitted 子类型全名；只收解析完整的 sealed 类型，展开时不会走出索引。 */
        private final Map<String, List<String>> permittedByFqn;

        private SealedIndex(List<SealedType> types, List<String> declaredTypes, Map<String, List<String>> permittedByFqn) {
            this.types = types;
            this.declaredTypes = declaredTypes;
            this.permittedByFqn = permittedByFqn;
        }

        static SealedIndex empty() {
            return new SealedIndex(List.of(), List.of(), Map.of());
        }

        static SealedIndex of(List<CompilationUnitTree> units) {
            List<Declaration> declarations = new ArrayList<>();
            for (CompilationUnitTree unit : units) {
                String packageName = packageName(unit);
                for (Tree type : unit.getTypeDecls()) {
                    if (type instanceof ClassTree clazz) {
                        collect(clazz, packageName, "", declarations);
                    }
                }
            }
            Set<String> declared = new TreeSet<>();
            for (Declaration declaration : declarations) {
                declared.add(declaration.fqn());
            }
            Map<String, SealedType> byFqn = new TreeMap<>();
            for (Declaration declaration : declarations) {
                if (declaration.clazz().getModifiers().getFlags().contains(Modifier.SEALED)) {
                    permittedNames(declaration, declared).ifPresent(permitted -> byFqn.put(
                            declaration.fqn(),
                            new SealedType(
                                    declaration.fqn(),
                                    declaration.packageName(),
                                    declaration.relativeName(),
                                    permitted)));
                }
            }
            Map<String, List<String>> permittedByFqn = new TreeMap<>();
            for (SealedType type : byFqn.values()) {
                permittedByFqn.put(type.fqn(), type.permitted());
            }
            return new SealedIndex(
                    List.copyOf(byFqn.values()), List.copyOf(declared), Map.copyOf(permittedByFqn));
        }

        /** 声明文本对应的 sealed 类型；解析不到或有歧义（多个同名候选）时为空，即不判定。 */
        Optional<SealedType> resolve(Optional<String> declaredTypeText, CompilationUnitTree unit) {
            String packageName = packageName(unit);
            List<String> imports = imports(unit);
            return declaredTypeText
                    .map(SealedIndex::normalizeType)
                    .filter(declared -> !declared.isEmpty())
                    .flatMap(declared -> single(types.stream()
                            .filter(type -> visibleAs(type, declared, packageName, imports))
                            .toList()));
        }

        /**
         * 覆盖判定的计量单位：本 sealed 层级里的**叶子**子类型（自身没有 permitted 子类型）。完整性要求每个叶子
         * 都被某个标签覆盖；中间节点不单独计入「已覆盖」，因为覆盖中间节点就等于覆盖它展开的全部叶子。
         *
         * <p>嵌套 sealed 因此不会再把中间节点报成「缺失分支」：{@code Tree permits Leaf, Group} 且
         * {@code Group extends Tree permits Pair, Single} 时，逐叶子列出 {@code Leaf / Pair / Single} 即穷尽。
         */
        List<String> leaves(SealedType sealed) {
            Set<String> reached = new TreeSet<>(sealed.permitted());
            Deque<String> pending = new ArrayDeque<>(sealed.permitted());
            while (!pending.isEmpty()) {
                for (String child : permittedByFqn.getOrDefault(pending.removeFirst(), List.of())) {
                    if (reached.add(child)) {
                        pending.addLast(child);
                    }
                }
            }
            return reached.stream()
                    .filter(fqn -> permittedByFqn.getOrDefault(fqn, List.of()).isEmpty())
                    .toList();
        }

        /**
         * case 标签覆盖到的叶子子类型全名集合：标签类型自身 ∪ 它沿 permitted 边传递展开的全部子类型，
         * 再与叶子集合求交。
         *
         * <p>标签既可能是某个叶子子类型，也可能是它们之上的父类型（{@code case Step other}）。
         * 候选只保留「能覆盖到本 sealed 层级某个叶子子类型」的声明，外部类型
         * （{@code java.lang.String}、索引外的第三方类型）因此天然得到空集：它覆盖不到任何叶子子类型。
         * 解析不到或有歧义（多个同名候选都能覆盖）时同样按空集处理。
         */
        Set<String> coveredPermitted(SealedType sealed, Optional<String> labelTypeText, CompilationUnitTree unit) {
            String packageName = packageName(unit);
            List<String> imports = imports(unit);
            Set<String> leaves = Set.copyOf(leaves(sealed));
            Optional<String> labelType = labelTypeText
                    .map(SealedIndex::normalizeType)
                    .filter(declared -> !declared.isEmpty())
                    .flatMap(declared -> single(declaredTypes.stream()
                            .filter(fqn -> namesMatch(fqn, declared, packageName, imports))
                            .filter(fqn -> descendants(fqn).stream().anyMatch(leaves::contains))
                            .toList()));
            Set<String> covered = new TreeSet<>();
            labelType.ifPresent(fqn -> descendants(fqn).stream()
                    .filter(leaves::contains)
                    .forEach(covered::add));
            return Set.copyOf(covered);
        }

        /** 类型全名 + 沿 permitted 边传递展开的全部子类型全名；索引用尽的边即止，不会走出索引。 */
        private Set<String> descendants(String fqn) {
            Set<String> reached = new TreeSet<>();
            Deque<String> pending = new ArrayDeque<>();
            pending.add(fqn);
            while (!pending.isEmpty()) {
                String current = pending.removeFirst();
                if (reached.add(current)) {
                    pending.addAll(permittedByFqn.getOrDefault(current, List.of()));
                }
            }
            return reached;
        }

        /** 唯一候选才算判定得出来；零个或多个都返回空。 */
        private static <T> Optional<T> single(List<T> candidates) {
            return candidates.size() == 1 ? Optional.of(candidates.get(0)) : Optional.empty();
        }

        private static Optional<List<String>> permittedNames(Declaration sealed, Set<String> declared) {
            List<? extends Tree> explicit = sealed.clazz().getPermitsClause();
            if (explicit.isEmpty()) {
                List<String> nested = new ArrayList<>();
                for (Tree member : sealed.clazz().getMembers()) {
                    if (member instanceof ClassTree type) {
                        nested.add(sealed.fqn() + "." + type.getSimpleName());
                    }
                }
                List<String> sorted = List.copyOf(new TreeSet<>(nested));
                return sorted.isEmpty() ? Optional.empty() : Optional.of(sorted);
            }
            List<Optional<String>> resolved = explicit.stream()
                    .map(permit -> resolvePermit(permit.toString(), sealed, declared))
                    .toList();
            List<String> complete = resolved.stream().flatMap(Optional::stream).toList();
            if (complete.size() != resolved.size()) {
                return Optional.empty();
            }
            return Optional.of(List.copyOf(new TreeSet<>(complete)));
        }

        private static Optional<String> resolvePermit(String name, Declaration sealed, Set<String> declared) {
            String text = name.replace(" ", "");
            List<String> candidates = new ArrayList<>();
            candidates.add(text);
            for (String prefix : new String[] {sealed.packageName(), sealed.fqn(), enclosing(sealed.fqn())}) {
                if (!prefix.isEmpty()) {
                    candidates.add(prefix + "." + text);
                }
            }
            Optional<String> direct = candidates.stream().filter(declared::contains).findFirst();
            if (direct.isPresent()) {
                return direct;
            }
            String simple = text.substring(text.lastIndexOf('.') + 1);
            return single(declared.stream()
                    .filter(fqn -> fqn.equals(simple) || fqn.endsWith("." + simple))
                    .toList());
        }

        private static void collect(
                ClassTree clazz, String packageName, String enclosingRelative, List<Declaration> out) {
            String simple = clazz.getSimpleName().toString();
            String relative = simple.isEmpty() ? enclosingRelative : join(enclosingRelative, simple);
            if (!simple.isEmpty()) {
                out.add(new Declaration(join(packageName, relative), packageName, relative, clazz));
            }
            for (Tree member : clazz.getMembers()) {
                if (member instanceof ClassTree nested) {
                    collect(nested, packageName, relative, out);
                }
            }
        }

        private static boolean visibleAs(SealedType type, String declared, String packageName, List<String> imports) {
            if (declared.equals(type.fqn())) {
                return true;
            }
            if (packageName.equals(type.packageName())
                    && (declared.equals(type.relativeName()) || declared.equals(type.simpleName()))) {
                return true;
            }
            for (String candidate : importedCandidates(declared, imports)) {
                if (candidate.equals(type.fqn())) {
                    return true;
                }
            }
            return false;
        }

        private static boolean namesMatch(String fqn, String declared, String packageName, List<String> imports) {
            if (declared.equals(fqn)) {
                return true;
            }
            if (!packageName.isEmpty() && (packageName + "." + declared).equals(fqn)) {
                return true;
            }
            // 裸名与**限定嵌套名**都靠这一条：permits 给的是全限定名 Outer.Inner.Item，
            // 而 case 标签在声明方眼里只能写成 Inner.Item（Outer 那一段在作用域里是隐式的）。
            // 曾经这里要求 !declared.contains(".")，于是带外层类型名的标签永远解析不到——
            // 表现为「模组/我们自己的代码明明覆盖了全部分支，闸门却说少了」。
            // 反方向仍有闸：permits 列了而 case 没写的类型，任何写法都匹配不上，照样报 SC007。
            if (fqn.endsWith("." + declared)) {
                return true;
            }
            for (String candidate : importedCandidates(declared, imports)) {
                if (candidate.equals(fqn)) {
                    return true;
                }
            }
            return false;
        }

        /** 按 import 把声明文本展开成可能的全名：显式导入、外层类型导入、按需导入。 */
        private static List<String> importedCandidates(String declared, List<String> imports) {
            List<String> candidates = new ArrayList<>();
            for (String imported : imports) {
                if (imported.endsWith(".*")) {
                    candidates.add(imported.substring(0, imported.length() - 2) + "." + declared);
                    continue;
                }
                candidates.add(imported);
                candidates.add(imported + "." + declared);
                int dot = imported.lastIndexOf('.');
                if (dot < 0) {
                    continue;
                }
                String simple = imported.substring(dot + 1);
                if (declared.startsWith(simple + ".")) {
                    candidates.add(imported + declared.substring(simple.length()));
                }
            }
            return candidates;
        }

        private static String normalizeType(String text) {
            String type = text.replaceAll("\\s+", "");
            int generic = type.indexOf('<');
            if (generic >= 0) {
                type = type.substring(0, generic);
            }
            type = type.replace("[]", "").replace("...", "");
            return type;
        }

        private static String packageName(CompilationUnitTree unit) {
            return unit.getPackageName() == null ? "" : unit.getPackageName().toString();
        }

        private static List<String> imports(CompilationUnitTree unit) {
            List<String> imports = new ArrayList<>();
            unit.getImports().forEach(imported -> imports.add(imported.getQualifiedIdentifier().toString()));
            return imports;
        }

        private static String enclosing(String fqn) {
            int dot = fqn.lastIndexOf('.');
            return dot < 0 ? "" : fqn.substring(0, dot);
        }

        private static String join(String prefix, String name) {
            return prefix.isEmpty() ? name : prefix + "." + name;
        }
    }
}
