package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.ir.UmIr;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * {@code transitive-*}（AW v2）解析：前缀决定「给谁」，修饰符决定「放宽什么」。
 *
 * <p>两条判据各一张网：
 *
 * <ol>
 *   <li>{@code transitive-accessible field ...} 必须解析成 {@code ACCESSIBLE} + {@code transitive=true}，
 *       且不再落到 {@code unsupportedLines}（语料里 828 条就是在这里被丢掉的）；</li>
 *   <li><b>防近似泄漏</b>：三条裸修饰符（{@code accessible}/{@code extendable}/{@code mutable}）解析出来的
 *       修饰符、种类、目标、以及 {@code transitive} 必须是「与今天逐字段相同」的那一组——全局放宽的近似
 *       不许改变普通声明的语义。</li>
 * </ol>
 */
class AccessWidenerTransitiveParseTest {

    private static final String HEADER = "accesswidener\tv2\tintermediary\n";

    @Test
    void transitivePrefixIsParsedIntoTheBaseModifierPlusTheFlag() {
        String text = HEADER
                + "transitive-accessible field probe/Target secret Ljava/lang/String;\n"
                + "transitive-extendable method probe/Target run ()V\n"
                + "transitive-mutable field probe/Target state I\n";

        AccessWidenerFile.Outcome.Parsed parsed = parsed(text);

        assertEquals(List.of(), parsed.unsupportedLines(),
                "transitive-* 必须被解析，不许再落进未识别通道：" + parsed.unsupportedLines());
        assertEquals(3, parsed.declarations().size(), "三条声明都要在：" + parsed.declarations());
        assertEquals(UmIr.AccessModifier.ACCESSIBLE, parsed.declarations().get(0).modifier());
        assertTrue(parsed.declarations().get(0).transitive(), "前缀必须带出 transitive=true");
        assertEquals("probe/Target#secretLjava/lang/String;", parsed.declarations().get(0).target());
        assertEquals(UmIr.AccessModifier.EXTENDABLE, parsed.declarations().get(1).modifier());
        assertEquals(UmIr.AccessModifier.MUTABLE, parsed.declarations().get(2).modifier());
    }

    @Test
    void bareModifiersKeepTodaySemanticsFieldByField() {
        String text = HEADER
                + "accessible class probe/Target\n"
                + "extendable method probe/Target run ()V\n"
                + "mutable field probe/Target state I\n";

        AccessWidenerFile.Outcome.Parsed parsed = parsed(text);

        assertEquals(3, parsed.declarations().size(), "三条声明都要在：" + parsed.declarations());
        assertEquals(new UmIr.AccessWidenerDeclaration(
                        UmIr.AccessModifier.ACCESSIBLE, UmIr.AccessTargetKind.CLASS, "probe/Target", false),
                parsed.declarations().get(0), "accessible class 的四个字段必须与今天相同");
        assertEquals(new UmIr.AccessWidenerDeclaration(
                        UmIr.AccessModifier.EXTENDABLE, UmIr.AccessTargetKind.METHOD, "probe/Target#run()V", false),
                parsed.declarations().get(1), "extendable method 的四个字段必须与今天相同");
        assertEquals(new UmIr.AccessWidenerDeclaration(
                        UmIr.AccessModifier.MUTABLE, UmIr.AccessTargetKind.FIELD, "probe/Target#stateI", false),
                parsed.declarations().get(2), "mutable field 的四个字段必须与今天相同");
        assertFalse(parsed.declarations().get(0).transitive(), "裸修饰符不许被误标成 transitive");
    }

    @Test
    void anUnknownModifierStillGoesToTheUnsupportedChannel() {
        String text = HEADER + "totally-unknown field probe/Target x I\n";

        AccessWidenerFile.Outcome.Parsed parsed = parsed(text);

        assertEquals(1, parsed.unsupportedLines().size(),
                "未识别的修饰符必须原样交给调用方记缺口，不许猜：" + parsed.unsupportedLines());
        assertTrue(parsed.declarations().isEmpty(), "未识别的那条不许进声明：" + parsed.declarations());
    }

    private static AccessWidenerFile.Outcome.Parsed parsed(String text) {
        return assertInstanceOf(
                AccessWidenerFile.Outcome.Parsed.class,
                AccessWidenerFile.parse("probe.accesswidener", text));
    }
}
