package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.CapabilityGapCodes;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.preflight.InjectionTargetRegistry.Resolution;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 通配量词（{@code *} / {@code +}）在**消费点**的处置：合法形态、我们不解释 → 缺口，不是畸形。
 *
 * <p>这一组用例钉的是「解析器说合法、消费方说畸形」那次漂移。表在
 * {@code dev.unimute.preflight.selector.SelectorShapes}，这里验的是注册表这条消费路径真的按它走：
 *
 * <ul>
 *   <li>{@code *} / {@code +} / {@code m*} / {@code m+} → {@code MIXIN_TARGET_WILDCARD_UNSUPPORTED}（缺口，继续加载）；</li>
 *   <li>{@code m(} 这种括号不闭合 → 仍是 {@code MIXIN_TARGET_MEMBER_MALFORMED}（模组写错了，硬拒）；</li>
 *   <li>裸名 {@code tick} → 照旧对着宿主方法表解析，不在这层按形态判死。</li>
 * </ul>
 */
class WildcardSelectorGapTest {

    /** 宿主样本：两个同名不同描述符的方法，让通配真的有多个落点。 */
    public static final class SampleHost {
        public void m() {}

        public void m(int value) {}

        public void tick() {}
    }

    @Test
    void quantifierSelectorsAreACapabilityGapNotMalformed(@TempDir Path temp) throws IOException {
        JarInjectionTargetRegistry registry = registry(temp);

        for (String selector : List.of("*", "+", "m*", "m+")) {
            Resolution resolution = registry.resolve(SampleHost.class.getName(), selector);
            Resolution.Unresolved unresolved = assertInstanceOf(
                    Resolution.Unresolved.class, resolution, "通配是合法形态，必须落到缺口: " + selector);
            LoadRefusal refusal = unresolved.refusal();
            assertEquals(
                    CapabilityGapCodes.Code.MIXIN_TARGET_WILDCARD_UNSUPPORTED.code(),
                    refusal.code(),
                    "通配量词归能力缺口，不许记成 MEMBER_MALFORMED: " + selector);
            assertTrue(
                    refusal.detail().contains("通配选择器"),
                    "detail 必须点明这是通配形态，读的人才知道该改谁: " + refusal.detail());
        }
    }

    @Test
    void plusQuantifierReportsItsOwnMeaning(@TempDir Path temp) throws IOException {
        JarInjectionTargetRegistry registry = registry(temp);

        LoadRefusal plus = ((Resolution.Unresolved) registry.resolve(SampleHost.class.getName(), "m+")).refusal();

        assertTrue(
                plus.detail().contains("至少一个匹配"),
                "「至少一个」与「全部」对零匹配的结论相反，detail 必须写出是哪一档: " + plus.detail());
    }

    @Test
    void genuinelyBrokenSyntaxStillRefusesWithTheMalformedCode(@TempDir Path temp) throws IOException {
        JarInjectionTargetRegistry registry = registry(temp);

        Resolution.Unresolved unresolved = assertInstanceOf(
                Resolution.Unresolved.class, registry.resolve(SampleHost.class.getName(), "m("));

        assertEquals(
                CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_MALFORMED.code(),
                unresolved.refusal().code(),
                "括号不闭合是模组写错了，这条不许跟着通配一起放宽");
    }

    @Test
    void bareNameStillResolvesAgainstTheHostMethodTable(@TempDir Path temp) throws IOException {
        JarInjectionTargetRegistry registry = registry(temp);

        Resolution.Resolved resolved = assertInstanceOf(
                Resolution.Resolved.class,
                registry.resolve(SampleHost.class.getName(), "tick"),
                "裸名要对着宿主方法表解析，不是在这一层按形态判死");
        assertEquals("tick()V", resolved.member());
    }

    private static JarInjectionTargetRegistry registry(Path directory) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        String internal = SampleHost.class.getName().replace('.', '/');
        entries.put(internal + ".class", ModJarBuilder.classBytes(SampleHost.class.getName()));
        return JarInjectionTargetRegistry.fromHostJar(ModJarBuilder.write(directory, "host.jar", entries));
    }
}
