package dev.unimute.check;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * SC007 的判据必须认「限定嵌套标签」（{@code Inner.Item}）这种写法。
 *
 * <p>背景：{@code permits} 给的是全限定名（{@code dev.unimute.repro.Outer.Inner.Item}），
 * 而 {@code case} 标签在声明方眼里只能写成 {@code Inner.Item}——最外层类型名在作用域里是隐式的、
 * 写不出来。判据一度要求「声明里不含点」才做后缀匹配，于是这类完全覆盖的代码被判成「丢了失败分支」。
 *
 * <p>两个方向都钉住：**该放的必须放**（覆盖完整 → 0 条），**该拒的必须拒**（少一个分支 → 仍然报，
 * 且点名被丢掉的类型）——只有一条的判据通常是从没触发过的那个方向。
 */
class SealedQualifiedLabelTest {

    @Test
    void qualifiedNestedLabelsCoveringEveryBranchAreClean(@TempDir Path directory) throws IOException {
        Path source = write(directory, "Outer.java", """
                package dev.unimute.repro;

                public sealed interface Outer {

                    sealed interface Inner permits Item, Gap {
                        record Item(int value) implements Inner {}
                        record Gap() implements Inner {}
                    }

                    final class Use {
                        private Use() {}

                        static String first(Inner one) {
                            return switch (one) {
                                case Inner.Item item -> "item";
                                case Inner.Gap gap -> "gap";
                            };
                        }

                        static String second(Inner two) {
                            return switch (two) {
                                case Inner.Item item -> "i";
                                case Inner.Gap gap -> "g";
                            };
                        }
                    }
                }
                """);

        List<Finding> findings = StaticCheckRunner.check(List.of(source));

        assertEquals(0, count(findings, RuleId.SC007), () -> "覆盖完整却被判缺分支: " + findings);
    }

    @Test
    void droppingOneQualifiedBranchStillTripsAndNamesTheDroppedType(@TempDir Path directory) throws IOException {
        Path source = write(directory, "Partial.java", """
                package dev.unimute.repro;

                public sealed interface Partial {

                    sealed interface Inner permits Item, Gap {
                        record Item(int value) implements Inner {}
                        record Gap() implements Inner {}
                    }

                    final class Use {
                        private Use() {}

                        static String judge(Inner one) {
                            return switch (one) {
                                case Inner.Item item -> "item";
                            };
                        }
                    }
                }
                """);

        List<Finding> findings = StaticCheckRunner.check(List.of(source));

        assertTrue(count(findings, RuleId.SC007) >= 1, () -> "少了 Inner.Gap 这一支必须报 SC007: " + findings);
        assertTrue(
                findings.stream().anyMatch(finding -> finding.message().contains("Gap")),
                () -> "发现必须点名被丢掉的类型: " + findings);
    }

    private static Path write(Path directory, String fileName, String content) throws IOException {
        Path source = directory.resolve(fileName);
        Files.writeString(source, content, StandardCharsets.UTF_8);
        return source;
    }

    private static long count(List<Finding> findings, RuleId rule) {
        return findings.stream().filter(finding -> finding.rule() == rule).count();
    }
}
