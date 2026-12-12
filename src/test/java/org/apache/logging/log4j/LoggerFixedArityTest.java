package org.apache.logging.log4j;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import org.junit.jupiter.api.Test;

/**
 * 定长形参族 {@code log(Level, String, Object p0 … p9)}：模组字节码真正链接的那十条。
 *
 * <h2>修的是什么</h2>
 *
 * <p>`logger.log(Level.WARN, "… {}", a, b)` 在源码里像一次 varargs 调用，编译出来却是
 * {@code invokeinterface log(Level,String,Object,Object)}——**定长那条**。垫片面只有 varargs 时，
 * 这类调用运行期直接 {@code NoSuchMethodError}，而报错看起来像模组写错了方法名。
 *
 * <h2>三条</h2>
 *
 * <ol>
 *   <li>形状：{@code Logger} 上真的有 p0…p9 十条（防止以后按语料引用面把它们裁掉）；</li>
 *   <li>语义：定长调用与 varargs 调用落到同一个写出点，{@code {}} 替换结果一致；</li>
 *   <li>反例：末位是 {@link Throwable} 时它当异常挂上，**不出现在正文的占位符里**。</li>
 * </ol>
 */
class LoggerFixedArityTest {

    private static final String NAME = "unimute.test.logger.fixed-arity";

    @Test
    void theTenFixedArityOverloadsExistOnTheInterface() throws NoSuchMethodException {
        for (int count = 1; count <= 10; count++) {
            Class<?>[] params = new Class<?>[2 + count];
            params[0] = Level.class;
            params[1] = String.class;
            for (int index = 0; index < count; index++) {
                params[2 + index] = Object.class;
            }
            Method method = Logger.class.getMethod("log", params);
            assertNotNull(method, "缺 log(Level,String,Object…) 的第 " + count + " 条定长重载");
        }
    }

    @Test
    void fixedArityKeepsTheSamePlaceholderRuleAsTheVarargsForm() {
        List<LogRecord> fixed = capture(() -> logger().log(Level.INFO, "a {} b {}", 1, 2));

        assertEquals(1, fixed.size(), "定长调用必须写出一行：" + fixed);
        assertEquals(
                "a 1 b 2",
                fixed.get(0).getMessage(),
                "定长族与 varargs 族落到同一个写出点：{} 替换规则必须逐字一致");
    }

    @Test
    void aTrailingThrowableStaysAnExceptionAndNeverEntersTheMessage() {
        IllegalStateException boom = new IllegalStateException("trailing");

        List<LogRecord> records = capture(() -> logger().log(Level.WARN, "bad {}", "value", boom));

        assertEquals(1, records.size(), "带异常的那次调用必须写出一行：" + records);
        assertEquals("bad value", records.get(0).getMessage(), "异常不许被当成 {} 的实参塞进正文");
        assertSame(boom, records.get(0).getThrown(), "末位那个异常必须挂在记录上，不许丢掉");
    }

    private static Logger logger() {
        return LogManager.getLogger(NAME);
    }

    /** 抓后端（java.util.logging）写出的记录：与产品用同一条链，不另造 logger。 */
    private static List<LogRecord> capture(Runnable action) {
        java.util.logging.Logger backend = java.util.logging.Logger.getLogger(NAME);
        java.util.logging.Level original = backend.getLevel();
        List<LogRecord> records = new ArrayList<>();
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                records.add(record);
            }

            @Override
            public void flush() {
                // 内存收集，没有缓冲要刷。
            }

            @Override
            public void close() {
                // 没有外部资源要释放。
            }
        };
        handler.setLevel(java.util.logging.Level.ALL);
        backend.setUseParentHandlers(false);
        backend.setLevel(java.util.logging.Level.ALL);
        backend.addHandler(handler);
        try {
            action.run();
        } finally {
            backend.removeHandler(handler);
            backend.setLevel(original);
        }
        assertTrue(records.size() <= 1, "一次调用最多一行，实际 " + records.size());
        return records;
    }
}
