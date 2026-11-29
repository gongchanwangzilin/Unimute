package dev.unimute.depend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.depend.NeoForgeModsToml.Assignment;
import dev.unimute.depend.NeoForgeModsToml.Statement;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * TOML 内联数组的读取：{@code provides = ["indium"]}、{@code accessTransformers = [...]} 这类声明。
 *
 * <h2>为什么这组用例必须存在</h2>
 *
 * <p>以前这类合法声明会被读成 {@code MalformedValue}（「取值无法读取」），于是被上层记成
 * {@code *_MOD_METADATA_INVALID}——把我们的读取能力缺口算成制品的畸形元数据。真实制品 sodium-neoforge、
 * geckolib-forge 就是这么被误判的。数组的结构判定必须与「格式错误」分开：
 * 读到合法数组要产出保留原始文本的非字符串字面量，读到结构违规要指出具体哪一处不成立。
 */
class NeoForgeArrayLiteralTest {

    private static List<Assignment> assignmentsOf(String toml) {
        List<Assignment> assignments = new ArrayList<>();
        for (Statement statement : NeoForgeModsToml.scan(toml)) {
            if (statement instanceof Statement.Field field) {
                assignments.add(field.assignment());
            }
        }
        return assignments;
    }

    /** 取样本里唯一一条非 modId 的赋值（样本常带一行 {@code modId}，它不该影响断言）。 */
    private static Assignment singleAssignmentOf(String toml) {
        List<Assignment> assignments = new ArrayList<>();
        for (Assignment assignment : assignmentsOf(toml)) {
            boolean modId = assignment instanceof Assignment.Values values && "modId".equals(values.key());
            if (!modId) {
                assignments.add(assignment);
            }
        }
        assertEquals(1, assignments.size(), () -> "样本应只含一条目标赋值: " + assignments);
        return assignments.get(0);
    }

    @Test
    void singleLineArrayIsReadAsAnArrayLiteral() {
        Assignment assignment = singleAssignmentOf("""
                [[mods]]
                modId = "sodium"
                provides = ["indium"]
                """);

        Assignment.NonText nonText = assertInstanceOf(Assignment.NonText.class, assignment);
        assertEquals(Assignment.ScalarType.ARRAY, nonText.type(), "数组是合法 TOML，不是读不出来");
        assertEquals("[\"indium\"]", nonText.literal(), "原始字面量必须逐字保留，供上层判断承载或留痕");
    }

    @Test
    void multilineArrayWithTrailingCommaAndCommentsIsRead() {
        Assignment assignment = singleAssignmentOf("""
                [[mods]]
                accessTransformers = [
                    "META-INF/accesstransformer.cfg", # 主表
                    "META-INF/extra.cfg",
                ]
                """);

        Assignment.NonText nonText = assertInstanceOf(Assignment.NonText.class, assignment);
        assertEquals(Assignment.ScalarType.ARRAY, nonText.type());
        assertTrue(nonText.literal().startsWith("["), nonText.literal());
        assertTrue(nonText.literal().endsWith("]"), nonText.literal());
        assertTrue(nonText.literal().contains("META-INF/extra.cfg"), nonText.literal());
    }

    @Test
    void emptyArrayIsRead() {
        Assignment assignment = singleAssignmentOf("""
                [[mods]]
                provides = []
                """);

        assertEquals(Assignment.ScalarType.ARRAY, assertInstanceOf(Assignment.NonText.class, assignment).type());
    }

    @Test
    void nestedArrayAndInlineTableElementsAreRead() {
        Assignment assignment = singleAssignmentOf("""
                [[mods]]
                provides = [[ "a" ], { id = "b" }]
                """);

        assertEquals(Assignment.ScalarType.ARRAY, assertInstanceOf(Assignment.NonText.class, assignment).type());
    }

    @Test
    void missingClosingBracketIsAMalformedValue() {
        Assignment assignment = singleAssignmentOf("""
                [[mods]]
                provides = ["indium"
                """);

        Assignment.MalformedValue malformed = assertInstanceOf(Assignment.MalformedValue.class, assignment);
        assertTrue(malformed.problem().contains("缺少收尾 ']'"), malformed.problem());
    }

    @Test
    void missingCommaBetweenElementsIsAMalformedValue() {
        Assignment assignment = singleAssignmentOf("""
                [[mods]]
                provides = ["a" "b"]
                """);

        Assignment.MalformedValue malformed = assertInstanceOf(Assignment.MalformedValue.class, assignment);
        assertTrue(malformed.problem().contains("缺逗号"), malformed.problem());
    }

    @Test
    void emptyElementIsAMalformedValue() {
        Assignment assignment = singleAssignmentOf("""
                [[mods]]
                provides = ["a",, "b"]
                """);

        Assignment.MalformedValue malformed = assertInstanceOf(Assignment.MalformedValue.class, assignment);
        assertTrue(malformed.problem().contains("空元素"), malformed.problem());
    }

    @Test
    void contentAfterTheArrayIsAMalformedValue() {
        Assignment assignment = singleAssignmentOf("""
                [[mods]]
                provides = ["a"] trailing
                """);

        Assignment.MalformedValue malformed = assertInstanceOf(Assignment.MalformedValue.class, assignment);
        assertTrue(malformed.problem().contains("之后还有内容"), malformed.problem());
    }

    /** 数组跨行时，字段必须消费到收尾那行——否则后续行会被当成新的键值对。 */
    @Test
    void multilineArrayConsumesEveryPhysicalLine() {
        List<Statement> statements = NeoForgeModsToml.scan("""
                [[mods]]
                provides = [
                  "a",
                  "b"
                ]
                modId = "sodium"
                """);

        Statement.Field array = (Statement.Field) statements.get(1);
        Statement.Field after = (Statement.Field) statements.get(2);
        assertEquals(2, array.firstLine());
        assertEquals(5, array.lastLine(), "数组到第 5 行才收尾");
        assertEquals(6, after.firstLine(), "收尾之后的 modId 仍是独立赋值");
        assertEquals("modId", ((Assignment.Values) after.assignment()).key());
    }
}
