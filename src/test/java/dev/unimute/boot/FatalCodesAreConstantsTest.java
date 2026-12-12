package dev.unimute.boot;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.CapabilityGapCodes;
import dev.unimute.host.HostLauncher;
import java.lang.reflect.Field;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * 「加载器崩了」那一档的码表**全部引用常量**，且只收「加载器层面不可继续」这一类。
 *
 * <h2>修的是什么</h2>
 *
 * <p>{@code FATAL_CODES} 里曾经有四条是裸字符串（{@code "SHIM_INSTALL_UNRESOLVED"} 之类）。
 * 裸串在报表里会被算成「未登记码」，于是按码聚合时「加载器崩了」与「按条款拒绝」被并进同一个桶——
 * 而这两种剧情的处置完全相反（一个要查我们的加载器，一个要玩家改模组）。
 *
 * <h2>两条用例</h2>
 *
 * <ol>
 *   <li>正例：四条宿主侧的码与 {@link HostLauncher} 的常量逐条相等（改名时这里会红，
 *       而不是在报表里静默分叉成两个码）；</li>
 *   <li>反例：能力缺口码**不许**进这一档——把我们的债折成「加载器崩了」，
 *       玩家就会去找一个不存在的崩溃。</li>
 * </ol>
 */
class FatalCodesAreConstantsTest {

    @Test
    void everyFatalCodeIsTheSameStringAsItsConstant() throws ReflectiveOperationException {
        Set<String> fatal = fatalCodes();

        assertTrue(fatal.contains(HostLauncher.SHIM_INSTALL_UNRESOLVED), "垫片装不上是致命档: " + fatal);
        assertTrue(fatal.contains(HostLauncher.MOD_LOADER_UNRESOLVED), "模组类加载器建不起来是致命档: " + fatal);
        assertTrue(fatal.contains(HostLauncher.GAME_BINDING_UNRESOLVED), "绑定建不起来是致命档: " + fatal);
        assertTrue(fatal.contains(HostLauncher.GAME_MAIN_NOT_INVOCABLE), "主类 main 不可调用是致命档: " + fatal);
        assertTrue(fatal.contains(HostLauncher.GAME_MAIN_THREW), "主类抛出是致命档: " + fatal);
        assertTrue(fatal.contains(HostLauncher.HOST_LOADER_UNRESOLVED), "宿主加载器建不起来是致命档: " + fatal);
    }

    @Test
    void capabilityGapsAreNeverCrashCodes() throws ReflectiveOperationException {
        Set<String> fatal = fatalCodes();

        for (CapabilityGapCodes.Code gap : CapabilityGapCodes.Code.values()) {
            assertTrue(!fatal.contains(gap.code()),
                    "能力缺口（我方债、默认继续加载）不许进「加载器崩了」那一档: " + gap.code());
        }
    }

    @SuppressWarnings("unchecked")
    private static Set<String> fatalCodes() throws ReflectiveOperationException {
        Field field = UnimuteEntry.class.getDeclaredField("FATAL_CODES");
        field.setAccessible(true);
        return (Set<String>) field.get(null);
    }
}
