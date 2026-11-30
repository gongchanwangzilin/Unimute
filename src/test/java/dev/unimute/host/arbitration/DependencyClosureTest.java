package dev.unimute.host.arbitration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 反向闭包：套娃层级、环路、深度上限、节点上限。
 *
 * <p>每一条都配了正向与负向两个输入——只有一条的判据通常是从没触发过的那个方向。
 */
class DependencyClosureTest {

    static ArbitrationArtifact artifact(String name, String modId, String... requires) {
        return new ArbitrationArtifact(
                name,
                sha(name),
                false,
                java.util.Optional.empty(),
                List.of(new ArbitrationArtifact.Member(modId, "1.0.0", List.of(requires), List.of())));
    }

    static String sha(String seed) {
        StringBuilder hex = new StringBuilder();
        for (char c : seed.toCharArray()) {
            hex.append(String.format("%02x", (int) c));
        }
        while (hex.length() < 64) {
            hex.append("0");
        }
        return hex.substring(0, 64);
    }

    @Test
    void threeLevelNestIsLabelledL1L2L3() {
        List<ArbitrationArtifact> artifacts = List.of(
                artifact("sodium.jar", "sodium"),
                artifact("embeddium.jar", "embeddium", "sodium"),
                artifact("xplat.jar", "architectury", "embeddium"),
                artifact("addon.jar", "createaddition", "architectury"));

        DependencyClosure.Closure closure = DependencyClosure.dependents(List.of("sodium"), artifacts);

        assertEquals(List.of("embeddium"), closure.levels().get(1));
        assertEquals(List.of("architectury"), closure.levels().get(2));
        assertEquals(List.of("createaddition"), closure.levels().get(3));
        assertEquals(3, closure.affected());
        assertFalse(closure.truncated(), "四层链在默认上限内，不该被截断");
        assertEquals(List.of("L1: embeddium", "L2: architectury", "L3: createaddition"),
                DependencyClosure.levelLines(closure));
    }

    @Test
    void cycleStopsAndSaysSo() {
        List<ArbitrationArtifact> artifacts = List.of(
                artifact("a.jar", "alpha", "beta"),
                artifact("b.jar", "beta", "alpha"));

        DependencyClosure.Closure closure = DependencyClosure.dependents(List.of("alpha"), artifacts);

        assertEquals(List.of("beta"), closure.levels().get(1));
        assertTrue(closure.notes().stream().anyMatch(note -> note.startsWith("环路")),
                "环必须留一行，静默跳过会让界面显示成「依赖链到此为止」：" + closure.notes());
        assertEquals(1, closure.affected());
    }

    @Test
    void depthCapTruncatesAndSaysSo() {
        List<ArbitrationArtifact> artifacts = List.of(
                artifact("a.jar", "m1"),
                artifact("b.jar", "m2", "m1"),
                artifact("c.jar", "m3", "m2"),
                artifact("d.jar", "m4", "m3"));

        DependencyClosure.Closure closure = DependencyClosure.dependents(List.of("m1"), artifacts, 2, 512);

        assertTrue(closure.truncated(), "超上限必须标 truncated");
        assertTrue(closure.notes().stream().anyMatch(note -> note.contains("深度上限")),
                "截断原因要说清楚：" + closure.notes());
        assertTrue(closure.levels().containsKey(2), "上限内的层必须还在");
        assertFalse(closure.levels().containsKey(3), "超过上限的层不该出现");
    }

    @Test
    void nodeCapTruncatesAndSaysSo() {
        List<ArbitrationArtifact> artifacts = List.of(
                artifact("a.jar", "core"),
                artifact("b.jar", "dep1", "core"),
                artifact("c.jar", "dep2", "core"),
                artifact("d.jar", "dep3", "core"));

        DependencyClosure.Closure closure = DependencyClosure.dependents(List.of("core"), artifacts, 6, 2);

        assertTrue(closure.truncated());
        assertTrue(closure.notes().stream().anyMatch(note -> note.contains("节点上限")),
                "节点上限的截断也必须留痕：" + closure.notes());
    }

    @Test
    void disconnectedModsDoNotAppear() {
        List<ArbitrationArtifact> artifacts = List.of(
                artifact("a.jar", "sodium"),
                artifact("b.jar", "jei"));

        DependencyClosure.Closure closure = DependencyClosure.dependents(List.of("sodium"), artifacts);

        assertEquals(0, closure.affected(), "无关的模组不该进闭包");
        assertEquals(Map.of(), closure.levels());
    }
}
