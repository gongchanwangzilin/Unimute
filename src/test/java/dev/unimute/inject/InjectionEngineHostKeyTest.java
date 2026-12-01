package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/**
 * 类名规范键只有一处：{@link InjectionEngine#hostKey(String)}。
 *
 * <p>存在的理由：宿主字节表、模组字节表与计划分组此前各写一份 {@code replace('.', '/')}。
 * 同一个类在两边拿到不同键时，症状不是「少一条结论」，而是「预检说这个类在，注入说这个类不在」——
 * 两个角度看同一份数据却给出相反的结论，排查时最费时间的那种。
 *
 * <p>嵌套类（{@code $}）是这条规则最容易崩的形态：{@code net.minecraft.class_327$class_5232}
 * 与字节表里的 {@code net/minecraft/class_327$class_5232.class} 必须收敛到同一个键。
 */
class InjectionEngineHostKeyTest {

    @Test
    void nestedClassNameKeepsTheDollarAndGainsSlashes() {
        assertEquals(
                "net/minecraft/class_327$class_5232",
                InjectionEngine.hostKey("net.minecraft.class_327$class_5232"),
                "包名的点要换成斜杠，嵌套类的 $ 必须原样保留——换成斜杠的两头是包名，不是嵌套分隔符");
    }

    @Test
    void planSideNameAndByteMapNameCollapseToTheSameKey() {
        String fromPlan = InjectionEngine.hostKey("net.minecraft.class_327$class_5232");
        String fromByteMap = InjectionEngine.hostKey("net/minecraft/class_327$class_5232.class");

        assertEquals(fromPlan, fromByteMap,
                "计划里的点分名与字节表里的内部名（带 .class）必须给同一个键，否则同一份数据两头对不上");
    }

    @Test
    void theEngineBuildsClassKeysInExactlyOnePlace() throws IOException {
        String source = Files.readString(
                Path.of("src/main/java/dev/unimute/inject/InjectionEngine.java"), StandardCharsets.UTF_8);

        long builds = source.lines()
                .filter(line -> line.contains(".replace('.', '/')"))
                .count();
        assertEquals(
                1,
                builds,
                "类名建键只许出现在 hostKey 里；多出一处就意味着两条路各有一套归一，"
                        + "而它们迟早会对同一个类给出不同的键");
        assertTrue(source.contains("static String hostKey(String className)"),
                "归一函数本身要在，且是唯一入口");
    }
}
