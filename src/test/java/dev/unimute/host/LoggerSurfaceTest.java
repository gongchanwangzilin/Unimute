package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.TreeMap;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * log4j {@code Logger} 垫片的定长重载面与占位符替换。
 *
 * <p><b>为什么这一条最值钱</b>：语料普查里被引用最多的 5 个缺成员全是这批定长重载
 * （{@code error(String,Object,Object)} 17 件、{@code error(String,Object)} 15、
 * {@code warn(String,Object)} 15、{@code warn(String,Object,Object)} 14、{@code info(String,Object,Object)} 12）。
 * 可变参那条的擦除描述符是 {@code (Ljava/lang/String;[Ljava/lang/Object;)V}，与定长那条**不是一个成员**——
 * 只声明可变参时，模组一句普通的 {@code LOGGER.warn("x {}", a)} 就在链接期断。
 *
 * <p>第二条判据是替代品不能只是「声明存在」：占位符必须真的被换掉。日志是我们唯一的现场，
 * 把参数吞掉等于把现场一起吞掉。
 */
class LoggerSurfaceTest {

    @Test
    void theFixedArityOverloadsExistInTheCompiledInterface() throws IOException {
        Map<String, String> methods = methods();

        for (String level : new String[] {"trace", "debug", "info", "warn", "error", "fatal"}) {
            assertTrue(
                    methods.containsKey(level + "(Ljava/lang/String;Ljava/lang/Object;)V"),
                    level + "(String,Object) 必须声明——这是语料里被引用最多的形态之一。实际：" + methods.keySet());
            assertTrue(
                    methods.containsKey(level + "(Ljava/lang/String;Ljava/lang/Object;Ljava/lang/Object;)V"),
                    level + "(String,Object,Object) 必须声明。实际：" + methods.keySet());
        }
    }

    /**
     * Marker 档只补语料真引用的那几条（`handoffs/shim-member-demand.tsv` 里带 Marker 的 7 行）。
     *
     * <p>上游 {@code Logger} 带 Marker 的成员有 177 条，但「上游有」不是补的理由——按被真实制品引用排序
     * 是本项目既定规矩。这里钉的就是那 7 条的名字+描述符，多一条也不断言。
     */
    @Test
    void onlyTheMarkerMembersTheCorpusActuallyReferencesAreDeclared() throws IOException {
        Map<String, String> methods = methods();
        String marker = "Lorg/apache/logging/log4j/Marker;";

        String[] expected = {
            "getMarker(Ljava/lang/String;)Lorg/apache/logging/log4j/Marker;",
            "debug(" + marker + "Ljava/lang/String;)V",
            "debug(" + marker + "Ljava/lang/String;Ljava/lang/Object;)V",
            "warn(" + marker + "Ljava/lang/String;Ljava/lang/Object;)V",
            "warn(" + marker + "Ljava/lang/String;Ljava/lang/Object;Ljava/lang/Object;)V",
            "error(" + marker + "Ljava/lang/String;Ljava/lang/Object;Ljava/lang/Object;)V",
            "error(" + marker + "Ljava/lang/String;Ljava/lang/Throwable;)V",
        };
        for (String descriptor : expected) {
            assertTrue(
                    methods.containsKey(descriptor),
                    "语料真引用过这一条，必须声明：" + descriptor + "；实际：" + methods.keySet());
        }
    }

    @Test
    void placeholdersAreReplacedInsteadOfSwallowed() {
        StringBuilder output = new StringBuilder();
        Handler capture = new Handler() {
            @Override
            public void publish(LogRecord record) {
                output.append(record.getMessage()).append('\n');
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        java.util.logging.Logger jul = java.util.logging.Logger.getLogger("");
        jul.addHandler(capture);
        try {
            Logger logger = LogManager.getLogger("surface-probe");
            logger.warn("first {} second {}", "A", "B");
            logger.error("only {}", "C");
        } finally {
            jul.removeHandler(capture);
        }

        assertTrue(
                output.toString().contains("first A second B"),
                "两个占位符都必须被换掉（吞掉参数等于把现场一起吞掉）：实际输出=" + output);
        assertTrue(
                output.toString().contains("only C"),
                "单参数那条同样必须替换：实际输出=" + output);
    }

    private static Map<String, String> methods() throws IOException {
        Map<String, String> found = new TreeMap<>();
        try (InputStream in = LoggerSurfaceTest.class.getClassLoader()
                .getResourceAsStream("org/apache/logging/log4j/Logger.class")) {
            if (in == null) {
                throw new IllegalStateException("读不到 Logger 的编译产物字节");
            }
            new ClassReader(in.readAllBytes()).accept(new ClassVisitor(Opcodes.ASM9) {
                @Override
                public MethodVisitor visitMethod(int access, String name, String descriptor, String signature,
                        String[] exceptions) {
                    found.put(name + descriptor, name + descriptor);
                    return null;
                }
            }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        }
        return found;
    }
}
