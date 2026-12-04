package dev.unimute.host.logging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogBuilder;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.logging.log4j.Marker;
import org.apache.logging.log4j.message.Message;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 垫片的 {@code class} / {@code interface} 形态必须与上游一致。
 *
 * <p>真机证据（solmaid）：{@code IncompatibleClassChangeError: class org.apache.logging.log4j.internal.
 * DefaultLogBuilder can not implement org.apache.logging.log4j.LogBuilder, because it is not an interface}。
 * 成因是我们把上游的接口写成了 {@code public final class}——模组那边真库的实现一链接就炸，而那条报错
 * 挂在模组名下（`MOD_CLASS_LINK_FAILED CLS-022 subject=solmaid`）。
 *
 * <p>这一条判据用<b>类字节的 {@code ACC_INTERFACE} 位</b>判，不看源码写法；并且下面还有一条
 * 「造一个 {@code implements LogBuilder} 的类去链接」的回归，和一条<b>反例</b>（把真类写进 {@code interfaces}
 * 必须炸 {@code IncompatibleClassChangeError}），用来证明这条探针真的能抓到那个形态——只写正例的探针
 * 有可能是从来没触发过的那个方向。
 */
class LogBuilderKindTest {

    enum Kind {
        CLASS,
        INTERFACE,
        ENUM,
        ANNOTATION
    }

    /**
     * 我们发的垫片里，上游能查到的那些类型与上游形态（log4j-api/core 2.19.0、forgespi 7.0.1、securejarhandler 2.1.10）。
     *
     * <p>表里只登记<b>这棵树上真有</b>的类型：登记了却读不到字节，等于这条判据从没生效过，用例会先红在这里。
     * {@code forgespi.locating.IModFile}/{@code IModProvider} 与 {@code language.ModFileScanData} 随 #183 进了 main
     * （2026-12-04），这里补回来——判据要覆盖我们自己发的每一个 forgespi 垫片，不然「形态与上游一致」只对一半类型成立。
     */
    static final class ShimKind {
        final String fqn;
        final Kind kind;

        ShimKind(String fqn, Kind kind) {
            this.fqn = fqn;
            this.kind = kind;
        }
    }

    private static final ShimKind[] SHIMS = {
        new ShimKind("cpw.mods.jarhandling.SecureJar", Kind.INTERFACE),
        new ShimKind("cpw.mods.jarhandling.impl.Jar", Kind.CLASS),
        new ShimKind("net.minecraftforge.forgespi.language.IModFileInfo", Kind.INTERFACE),
        new ShimKind("net.minecraftforge.forgespi.language.IConfigurable", Kind.INTERFACE),
        new ShimKind("net.minecraftforge.forgespi.language.IModInfo", Kind.INTERFACE),
        new ShimKind("net.minecraftforge.forgespi.language.ModFileScanData", Kind.CLASS),
        new ShimKind("net.minecraftforge.forgespi.locating.IModFile", Kind.INTERFACE),
        new ShimKind("net.minecraftforge.forgespi.locating.IModProvider", Kind.INTERFACE),
        new ShimKind("org.apache.logging.log4j.Level", Kind.CLASS),
        new ShimKind("org.apache.maven.artifact.versioning.InvalidVersionSpecificationException", Kind.CLASS),
        new ShimKind("org.apache.maven.artifact.versioning.Restriction", Kind.CLASS),
        new ShimKind("org.apache.maven.artifact.versioning.VersionRange", Kind.CLASS),
        new ShimKind("org.apache.logging.log4j.LogBuilder", Kind.INTERFACE),
        new ShimKind("org.apache.logging.log4j.LogManager", Kind.CLASS),
        new ShimKind("org.apache.logging.log4j.Logger", Kind.INTERFACE),
        new ShimKind("org.apache.logging.log4j.Marker", Kind.INTERFACE),
        new ShimKind("org.apache.logging.log4j.message.Message", Kind.INTERFACE),
        new ShimKind("org.apache.logging.log4j.util.Supplier", Kind.INTERFACE),
    };

    @Test
    void shippedShimsKeepUpstreamClassOrInterfaceKind() throws IOException {
        List<String> offenders = new ArrayList<>();
        for (ShimKind shim : SHIMS) {
            byte[] bytes = classFileBytes(shim.fqn);
            assertNotNull(bytes, "垫片类读不到字节（表里登记的类型必须真的在 classpath 上）: " + shim.fqn);
            int access = accessFlags(bytes);
            Kind actual = kindOf(access);
            if (actual != shim.kind) {
                offenders.add(shim.fqn + " 上游=" + shim.kind + " 我们=" + actual + " access=0x" + Integer.toHexString(access));
            }
            if (shim.kind == Kind.INTERFACE) {
                assertTrue((access & Opcodes.ACC_ABSTRACT) != 0, "接口必须同时是 abstract: " + shim.fqn);
            }
        }
        assertEquals(List.of(), offenders, "垫片的 class/interface 形态与上游相反，真库实现与它相遇即 ICCE");
    }

    @Test
    void logBuilderBytesDeclareInterface() throws IOException {
        int access = accessFlags(classFileBytes(LogBuilder.class.getName()));
        assertTrue((access & Opcodes.ACC_INTERFACE) != 0, "LogBuilder 的类字节缺 ACC_INTERFACE");
        assertTrue((access & Opcodes.ACC_ABSTRACT) != 0, "LogBuilder 的类字节缺 ACC_ABSTRACT");
        assertFalse((access & Opcodes.ACC_FINAL) != 0, "LogBuilder 不许是 final");
        assertFalse((access & Opcodes.ACC_ENUM) != 0, "LogBuilder 不是枚举");
        assertTrue(LogBuilder.class.isInterface(), "LogBuilder.class.isInterface() 必须为真");
    }

    @Test
    void classImplementingLogBuilderLinks() throws Exception {
        byte[] implementor = implementingClass("probe/impl/LogBuilderImplementor", "org/apache/logging/log4j/LogBuilder");
        BytesLoader loader = new BytesLoader(LogBuilderKindTest.class.getClassLoader());
        loader.define("probe.impl.LogBuilderImplementor", implementor);
        // initialize=true 会强制链接：接口被写成类时，ICCE 就在这里抛（正是真机 solmaid 的那一行）。
        Class<?> linked = Class.forName("probe.impl.LogBuilderImplementor", true, loader);
        assertTrue(LogBuilder.class.isAssignableFrom(linked), "生成的实现类必须在 LogBuilder 的赋值链上");
    }

    @Test
    void probeDetectsConcreteClassInInterfaces() {
        byte[] broken = implementingClass("probe/impl/BrokenImplementor", "org/apache/logging/log4j/Level");
        BytesLoader loader = new BytesLoader(LogBuilderKindTest.class.getClassLoader());
        IncompatibleClassChangeError icce = assertThrows(IncompatibleClassChangeError.class, () -> {
            loader.define("probe.impl.BrokenImplementor", broken);
            Class.forName("probe.impl.BrokenImplementor", true, loader);
        });
        assertNotNull(icce.getMessage(), "ICCE 必须带理由（否则读日志的人分不清是哪一层写反了）");
    }

    @Test
    void atInfoBuilderSubstitutesParameters() {
        Captured captured = Captured.of("unimute-logbuilder-substitute");
        try {
            Logger logger = LogManager.getLogger(captured.name);
            logger.atInfo().log("probe {} {}", "a", 7);
            List<LogRecord> records = captured.records();
            assertEquals(1, records.size(), "atInfo().log(...) 必须真的写出一行");
            assertEquals("probe a 7", records.get(0).getMessage());
        } finally {
            captured.detach();
        }
    }

    @Test
    void withThrowableKeepsMessageAndAttachesCause() {
        Captured captured = Captured.of("unimute-logbuilder-throwable");
        try {
            Logger logger = LogManager.getLogger(captured.name);
            IllegalStateException boom = new IllegalStateException("boom");
            logger.atWarn().withThrowable(boom).log("boom line {}", 7);
            List<LogRecord> records = captured.records();
            assertEquals(1, records.size(), "withThrowable 的 builder 必须写出一行");
            assertEquals("boom line 7", records.get(0).getMessage(), "挂上异常不许把消息模板丢掉");
            assertSame(boom, records.get(0).getThrown(), "挂上的异常必须真的出现在记录上");
        } finally {
            captured.detach();
        }
    }

    @Test
    void logMessageUsesFormattedTextAndItsOwnThrowable() {
        Captured captured = Captured.of("unimute-logbuilder-message");
        try {
            Logger logger = LogManager.getLogger(captured.name);
            IllegalArgumentException cause = new IllegalArgumentException("cause");
            Message message = new CannedMessage("formatted text", "template {}", cause);
            logger.atError().log(message);
            List<LogRecord> records = captured.records();
            assertEquals(1, records.size(), "log(Message) 必须写出一行");
            assertEquals("formatted text", records.get(0).getMessage());
            assertSame(cause, records.get(0).getThrown(), "Message 自带的异常不许丢");
        } finally {
            captured.detach();
        }
    }

    @Test
    void markerAndLocationRaiseInsteadOfPretending() {
        Logger logger = LogManager.getLogger("unimute-logbuilder-unsupported");
        LogBuilder builder = logger.atInfo();
        assertThrows(UnsupportedOperationException.class, () -> builder.withMarker(new NoopMarker()));
        assertThrows(UnsupportedOperationException.class, builder::withLocation);
        assertThrows(UnsupportedOperationException.class, () -> builder.withLocation(new StackTraceElement("a", "b", "c", 1)));
    }

    private static byte[] implementingClass(String internalName, String implementedInterface) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(
                Opcodes.V17,
                Opcodes.ACC_PUBLIC,
                internalName,
                null,
                "java/lang/Object",
                new String[] {implementedInterface});
        MethodVisitor constructor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        constructor.visitCode();
        constructor.visitVarInsn(Opcodes.ALOAD, 0);
        constructor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        constructor.visitInsn(Opcodes.RETURN);
        constructor.visitMaxs(1, 1);
        constructor.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] classFileBytes(String fqn) throws IOException {
        String resource = "/" + fqn.replace('.', '/') + ".class";
        try (InputStream stream = LogBuilderKindTest.class.getResourceAsStream(resource)) {
            if (stream == null) {
                return null;
            }
            return stream.readAllBytes();
        }
    }

    /** 读 class 文件的 {@code access_flags}：常量池按 JVMS 的 tag 逐个跳过，跳过多少就是多少。 */
    private static int accessFlags(byte[] classFile) {
        int position = 10;
        int poolCount = ((classFile[8] & 0xFF) << 8) | (classFile[9] & 0xFF);
        for (int index = 1; index < poolCount; index++) {
            int tag = classFile[position++] & 0xFF;
            switch (tag) {
                case 1 -> position += 2 + (((classFile[position] & 0xFF) << 8) | (classFile[position + 1] & 0xFF));
                case 7, 8, 16, 19, 20 -> position += 2;
                case 15 -> position += 3;
                case 3, 4, 9, 10, 11, 12, 17, 18 -> position += 4;
                case 5, 6 -> {
                    position += 8;
                    index++;
                }
                default -> throw new IllegalStateException("未知常量池 tag " + tag + " @ " + (position - 1));
            }
        }
        return ((classFile[position] & 0xFF) << 8) | (classFile[position + 1] & 0xFF);
    }

    private static Kind kindOf(int access) {
        if ((access & Opcodes.ACC_INTERFACE) != 0) {
            return Kind.INTERFACE;
        }
        if ((access & Opcodes.ACC_ENUM) != 0) {
            return Kind.ENUM;
        }
        return Kind.CLASS;
    }

    /** 就地定义生成的类字节的加载器。 */
    private static final class BytesLoader extends ClassLoader {

        BytesLoader(ClassLoader parent) {
            super(parent);
        }

        Class<?> define(String binaryName, byte[] bytes) {
            return defineClass(binaryName, bytes, 0, bytes.length);
        }
    }

    /** 只有 {@code getFormattedMessage}/{@code getThrowable} 被读的那种 Message。 */
    private static final class CannedMessage implements Message {

        private final String formatted;
        private final String template;
        private final Throwable throwable;

        CannedMessage(String formatted, String template, Throwable throwable) {
            this.formatted = formatted;
            this.template = template;
            this.throwable = throwable;
        }

        @Override
        public String getFormattedMessage() {
            return formatted;
        }

        @Override
        public String getMessage() {
            return template;
        }

        @Override
        public Throwable getThrowable() {
            return throwable;
        }
    }

    private static final class NoopMarker implements Marker {

        @Override
        public String getName() {
            return "noop";
        }
    }

    /** 一条只用一次的日志记录捕获：挂一个自己的 handler，不碰全局配置。 */
    private static final class Captured {

        private final String name;
        private final java.util.logging.Logger backend;
        private final Handler handler;
        private final List<LogRecord> records = new ArrayList<>();

        private Captured(String name) {
            this.name = name;
            this.backend = java.util.logging.Logger.getLogger(name);
            backend.setLevel(java.util.logging.Level.ALL);
            backend.setUseParentHandlers(false);
            this.handler = new Handler() {
                @Override
                public void publish(LogRecord record) {
                    records.add(record);
                }

                @Override
                public void flush() {
                }

                @Override
                public void close() {
                }
            };
            handler.setLevel(java.util.logging.Level.ALL);
            backend.addHandler(handler);
        }

        static Captured of(String name) {
            return new Captured(name);
        }

        List<LogRecord> records() {
            return new ArrayList<>(records);
        }

        void detach() {
            backend.removeHandler(handler);
            backend.setLevel(null);
            backend.setUseParentHandlers(true);
        }
    }

    /** 表里每条都必须能在 classpath 上读到字节——登记了却读不到，等于这条判据从没生效。 */
    @Test
    void everyRegisteredShimIsReadable() throws IOException {
        Map<String, Boolean> readable = new LinkedHashMap<>();
        for (ShimKind shim : SHIMS) {
            readable.put(shim.fqn, classFileBytes(shim.fqn) != null);
        }
        assertFalse(readable.containsValue(Boolean.FALSE), "有登记项读不到字节: " + readable);
        assertEquals(SHIMS.length, readable.size(), "登记表里有重复项");
    }
}
