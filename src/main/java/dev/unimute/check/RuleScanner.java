package dev.unimute.check;

import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.BlockTree;
import com.sun.source.tree.BreakTree;
import com.sun.source.tree.CatchTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ContinueTree;
import com.sun.source.tree.EmptyStatementTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.IfTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.ModifiersTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.StatementTree;
import com.sun.source.tree.ThrowTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.TreeScanner;
import com.sun.source.util.Trees;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 规则实现。全部基于 javac 的语法树，而不是正则：正则无法区分“catch 里抛异常”与
 * “catch 里把异常变量名当字符串提到”。
 *
 * <p>合法的失败出路只有一种形态：抛出，或调用以 {@code refuse}/{@code reportDefect}/
 * {@code emitRefusal}/{@code requirePresent}/{@code failWith} 命名的拒绝汇。这条约定让
 * “有没有报告失败”成为语法可判定的事实。
 */
final class RuleScanner extends TreePathScanner<Void, Void> {

    private static final Set<String> SINK_NAMES =
            Set.of("refuse", "emitRefusal", "reportDefect", "requirePresent", "failWith");
    private static final List<String> EMPTY_FACTORIES =
            List.of("Optional.empty", "Collections.emptyList", "Collections.emptySet", "Collections.emptyMap", "List.of",
                    "Map.of", "Set.of");

    private final CompilationUnitTree unit;
    private final Trees trees;
    private final String file;
    private final List<Finding> findings;

    private RuleScanner(CompilationUnitTree unit, Trees trees, String file, List<Finding> findings) {
        this.unit = unit;
        this.trees = trees;
        this.file = file;
        this.findings = findings;
    }

    static List<Finding> scan(CompilationUnitTree unit, Trees trees, String file) {
        List<Finding> findings = new ArrayList<>();
        new RuleScanner(unit, trees, file, findings).scan(unit, null);
        return findings;
    }

    @Override
    public Void visitCatch(CatchTree node, Void unused) {
        List<? extends StatementTree> statements = node.getBlock().getStatements();
        boolean anyRealStatement = statements.stream().anyMatch(statement -> !(statement instanceof EmptyStatementTree));
        if (!anyRealStatement) {
            report(RuleId.SC001, node, "catch 块为空：" + describeCaught(node) + " 被完全吞掉");
        } else if (!reportsFailure(node.getBlock())) {
            report(
                    RuleId.SC002,
                    node,
                    "catch 块既不抛出也不生成拒绝记录：" + describeCaught(node) + " 被静默处理");
            if (returnsDefault(node.getBlock())) {
                report(RuleId.SC004, node, "catch 块以默认值兜底返回：" + describeCaught(node) + " 被降级为默认结果");
            }
        }
        return super.visitCatch(node, unused);
    }

    @Override
    public Void visitIf(IfTree node, Void unused) {
        Tree.Kind relation = nullComparisonKind(node.getCondition());
        if (relation != null && !abstained()) {
            StatementTree guarded = relation == Tree.Kind.EQUAL_TO ? node.getThenStatement() : node.getElseStatement();
            if (guarded != null && isSilentExit(guarded) && !reportsFailure(guarded)) {
                report(
                        RuleId.SC003,
                        node,
                        "null 守卫分支直接退出/返回默认值，未生成拒绝记录也未显式弃权：" + node.getCondition());
            }
        }
        return super.visitIf(node, unused);
    }

    /** 在 catch / null 守卫的子树里找“提出路”：throw 或调用拒绝汇。 */
    static boolean reportsFailure(Tree subtree) {
        boolean[] found = {false};
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitThrow(ThrowTree node, Void unused) {
                found[0] = true;
                return null;
            }

            @Override
            public Void visitMethodInvocation(MethodInvocationTree node, Void unused) {
                if (isSinkName(invocationName(node))) {
                    found[0] = true;
                    return null;
                }
                return super.visitMethodInvocation(node, unused);
            }
        }.scan(subtree, null);
        return found[0];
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
}
