package dev.unimute.check;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.HostCodes;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * SC009：已登记诊断码只许有一份字面量定义，而且必须就在 {@code HostCodes} 里。
 *
 * <p>规则要证明的是三件事，缺任何一件这条规则都不能上闸：
 * <ol>
 *   <li><b>同值副本判红</b>——{@code static final String X = "<已登记码>"} 出现在码表之外，必须命中；</li>
 *   <li><b>码表自己不算</b>——{@code HostCodes} 这个编译单元里写下登记值是这条规则唯一的豁免，不能把码表本身判死；</li>
 *   <li><b>不同值不误报</b>——普通字符串常量（用法说明、阶段名）与登记表毫无关系，必须零命中。</li>
 * </ol>
 *
 * <p>外加一条范围边界：同一个值若不是 {@code static final String} 常量声明（实例字段、局部变量），不在本规则范围内。
 * 这条边界不是形式主义——真实事故里 {@code UI_LOAD_REPORT_UNAVAILABLE} 是拿两个类各自的常量做的两份定义，
 * 判据一旦放宽到「任何字符串字面量」，正常代码里的日志文案会被大面积误伤，规则自己就被噪声废掉了。
 *
 * <p>用例引用的码来自登记表本身（{@link HostCodes#UI_MODS_FIELD_UNKNOWN}）而不是硬编码一串字符：
 * 登记表一旦改名，{@link #aCopyOfARegisteredCodeOutsideHostCodesIsReported} 的前提断言先响，
 * 而不是悄悄换一个值继续绿。
 */
class HostCodeDuplicateConstantTest {

    private static final String REGISTERED = HostCodes.UI_MODS_FIELD_UNKNOWN;

    @Test
    void aCopyOfARegisteredCodeOutsideHostCodesIsReported(@TempDir Path directory) throws IOException {
        assertTrue(HostCodes.isRegistered(REGISTERED), "用例前提：被复制的码必须在登记表里");

        Path source = write(directory, "Copy.java", """
                package fx;

                final class Copy {
                    static final String FIELD_UNKNOWN = "%s";
                }
                """.formatted(REGISTERED));

        List<Finding> findings = StaticCheckRunner.check(List.of(source));

        assertEquals(1, findings.size(), () -> "同值副本必须且只命中一条: " + findings);
        assertEquals(RuleId.SC009, findings.get(0).rule(), "命中规则必须是 SC009");
        assertTrue(
                findings.get(0).message().contains("FIELD_UNKNOWN") && findings.get(0).message().contains(REGISTERED),
                () -> "消息必须点名常量与它的值: " + findings.get(0).message());
    }

    @Test
    void anInterfaceConstantIsAConstantEvenWithoutModifiers(@TempDir Path directory) throws IOException {
        // 接口字段隐含 public static final：一个字不写也是常量。LaunchChoice.UNAVAILABLE 就是这么漏过第一版判据的。
        Path source = write(directory, "Seam.java", """
                package fx;

                interface Seam {
                    String UNAVAILABLE = "%s";

                    int ask(String title, int count);
                }
                """.formatted(REGISTERED));

        List<Finding> findings = StaticCheckRunner.check(List.of(source));

        assertEquals(1, findings.size(), () -> "接口里的同值常量必须命中一条: " + findings);
        assertEquals(RuleId.SC009, findings.get(0).rule(), "命中规则必须是 SC009");
    }

    @Test
    void theRegistryItselfMayDeclareItsOwnCodes(@TempDir Path directory) throws IOException {
        Path source = write(directory, "HostCodes.java", """
                package dev.unimute.failure;

                public final class HostCodes {
                    public static final String FIELD_UNKNOWN = "%s";
                }
                """.formatted(REGISTERED));

        assertEquals(List.of(), StaticCheckRunner.check(List.of(source)), "码表自己写下登记值是唯一豁免，不得判红");
    }

    @Test
    void constantsOfOtherValuesAreNotReported(@TempDir Path directory) throws IOException {
        Path source = write(directory, "Usage.java", """
                package fx;

                final class Usage {
                    static final String USAGE = "用法: unimute <jar>";
                    static final String STAGE = "boot:host-loader";
                    static final String EMPTY = "";
                }
                """);

        assertEquals(List.of(), StaticCheckRunner.check(List.of(source)), "与登记表无关的常量不得误报");
    }

    @Test
    void theSameValueOutsideAStaticFinalConstantIsOutOfScope(@TempDir Path directory) throws IOException {
        Path source = write(directory, "Runtime.java", """
                package fx;

                final class Runtime {
                    private final String instanceCode = "%s";

                    String describe() {
                        String local = "%s";
                        return local + instanceCode;
                    }
                }
                """.formatted(REGISTERED, REGISTERED));

        assertEquals(List.of(), StaticCheckRunner.check(List.of(source)), "实例字段与局部变量不是常量声明，不在本规则范围内");
    }

    private static Path write(Path directory, String name, String source) throws IOException {
        Path file = directory.resolve(name);
        Files.writeString(file, source, StandardCharsets.UTF_8);
        return file;
    }
}
