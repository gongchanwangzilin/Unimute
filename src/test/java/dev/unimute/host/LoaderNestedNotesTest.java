package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 嵌套载荷缺口必须出现在 CLI 判决路径上：{@code convert/NestedModules} 产出到 {@code nestedNotes()}，
 * 而此前只有游戏内那条路（{@code HostLauncher}）消费它——走 {@code LoaderMain} 时三层嵌套的制品判 PASS、
 * 内层 jar 静默消失、stdout 一行都没有。
 *
 * <p>这条用例钉的是「那几行真的成形」：前缀与「放弃清单」同形、带码、带制品名、按制品名排序。
 */
class LoaderNestedNotesTest {

    @Test
    void nestedNotesBecomeAbandonedLinesWithTheirCode() {
        List<String> lines = LoaderMain.nestedNoteLines(Map.of(
                "outer.jar", List.of("NESTED_JAR_UNSUPPORTED outer.jar!/deep.jar reason=这一层里还有…")));

        assertEquals(1, lines.size(), "一条缺口一行，不许合并成一行");
        assertTrue(lines.get(0).startsWith("abandoned nested outer.jar "),
                "与「放弃清单」同形：abandoned 前缀 + 制品名: " + lines.get(0));
        assertTrue(lines.get(0).contains("NESTED_JAR_UNSUPPORTED"),
                "必须带码，报表才能按码聚合: " + lines.get(0));
    }

    @Test
    void emptyNotesProduceNoLines() {
        assertTrue(LoaderMain.nestedNoteLines(Map.of()).isEmpty(), "没有缺口就不许印空行");
    }

    @Test
    void linesAreSortedByArtifactSoOutputDoesNotDependOnMapOrder() {
        List<String> lines = LoaderMain.nestedNoteLines(Map.of(
                "z.jar", List.of("NESTED_JAR_UNSUPPORTED z.jar!/a.jar reason=x"),
                "a.jar", List.of("NESTED_JAR_UNSUPPORTED a.jar!/b.jar reason=x")));

        assertEquals("a.jar", lines.get(0).split(" ")[2], "制品名升序，与入参顺序无关: " + lines);
    }
}
