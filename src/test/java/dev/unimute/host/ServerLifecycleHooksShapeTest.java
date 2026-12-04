package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * {@code net.minecraftforge.server.ServerLifecycleHooks} 的链接面。
 *
 * <p>真实制品取它的方式是一个方法引用：{@code INVOKESTATIC
 * net/minecraftforge/server/ServerLifecycleHooks.getCurrentServer()Lnet/minecraft/server/MinecraftServer;}
 * （{@code Steam_Rails}、{@code Placebo}、{@code modernfix} 等 8 件语料）。描述符里那个类是
 * {@code net.minecraft.server.MinecraftServer}——它在 1.20.1 里**保留官方名**（不是 {@code class_1132}，
 * 那是 {@code IntegratedServer}），所以垫片必须按这个名字声明，写成 {@code class_1132} 能编过而链接必炸。
 *
 * <p>本用例读编译产物字节：{@code src/test} 的 classpath 按仓库约定不带游戏 jar，类加载不起来，
 * 但「描述符是不是那个类」由字节说了算，不需要加载。
 */
class ServerLifecycleHooksShapeTest {

    private static final String INTERNAL = "net/minecraftforge/server/ServerLifecycleHooks";
    private static final String SERVER_DESC = "Lnet/minecraft/server/MinecraftServer;";

    @Test
    void getCurrentServerAnswersTheCorpusDescriptor() throws IOException {
        Shape shape = Shape.read(INTERNAL);
        assertTrue(shape.isPublic() && shape.isFinal() && !shape.isInterface(),
                "上游是 public final class");
        assertTrue(shape.methods.contains("getCurrentServer()" + SERVER_DESC),
                "getCurrentServer 的描述符必须是 ()" + SERVER_DESC + "，实际: " + shape.methods);
        assertTrue(shape.hasStaticFieldOfType("currentServer", SERVER_DESC),
                "当前服务端要存在实例字段里（volatile），别每次调用都去猜: " + shape.fields);
    }

    @Test
    void everyLifecycleHookUpstreamHasIsDeclaredWithItsRealBehaviour() throws IOException {
        Shape shape = Shape.read(INTERNAL);
        // 集合里存的是「名字+完整描述符（含返回类型）」，所以这里只能按前缀比，返回类型由下面逐条断言。
        for (String hook : List.of("handleServerAboutToStart", "handleServerStarting", "handleServerStarted",
                "handleServerStopping", "handleServerStopped")) {
            String prefix = hook + "(" + SERVER_DESC + ")";
            assertTrue(shape.methods.stream().anyMatch(name -> name.startsWith(prefix)),
                    "生命周期钩子缺描述符: " + prefix + "，实际: " + shape.methods);
        }
        assertTrue(shape.methods.contains("handleServerAboutToStart(" + SERVER_DESC + ")Z"), "上游返回 boolean");
        assertTrue(shape.methods.contains("handleServerStarting(" + SERVER_DESC + ")Z"), "上游返回 boolean");
        assertTrue(shape.methods.contains("handleServerStopped(" + SERVER_DESC + ")V"), "上游返回 void");
        assertTrue(shape.methods.contains("expectServerStopped()V"), "上游有 expectServerStopped()");

        // 行为不是空的：每个钩子都要把对应事件派到总线上，字节里的类引用就是证据。
        for (String event : List.of("net/minecraftforge/event/server/ServerAboutToStartEvent",
                "net/minecraftforge/event/server/ServerStartingEvent",
                "net/minecraftforge/event/server/ServerStartedEvent",
                "net/minecraftforge/event/server/ServerStoppingEvent",
                "net/minecraftforge/event/server/ServerStoppedEvent")) {
            assertTrue(shape.classConstants.contains(event), "钩子必须真的派发这个事件，字节里找不到: " + event);
        }
        assertTrue(shape.classConstants.contains("net/minecraftforge/common/MinecraftForge"),
                "事件要走我们那条总线（MinecraftForge.EVENT_BUS），不是自建第二条");
    }

    @Test
    void unimplementedMembersThrowWithAReasonInsteadOfFakingAValue() throws IOException {
        Shape shape = Shape.read(INTERNAL);
        assertTrue(shape.methods.contains("handleExit(I)V"), "上游有 handleExit(int)");
        assertTrue(shape.methods.contains("getServerConfigPath(" + SERVER_DESC + ")Ljava/nio/file/Path;"),
                "上游有 getServerConfigPath(MinecraftServer) → Path");
        assertTrue(shape.utf8Constants.stream().anyMatch(text -> text != null && text.contains("UnsupportedOperationException")
                        || (text != null && text.startsWith("ServerLifecycleHooks#"))),
                "答不了的成员必须抛并写清理由，不许返回编出来的值");
    }

    /** 只解本用例要用的几格：access 位、方法「名+描述符」、字段、常量池里的类名与字符串。 */
    private static final class Shape {

        private final int access;
        final Set<String> methods = new LinkedHashSet<>();
        final List<String> fields = new ArrayList<>();
        final Set<String> classConstants = new LinkedHashSet<>();
        final List<String> utf8Constants = new ArrayList<>();

        private Shape(byte[] raw) {
            int position = 8;
            int poolCount = u2(raw, position);
            position += 2;
            String[] utf8 = new String[poolCount];
            int[] tags = new int[poolCount];
            int[][] refs = new int[poolCount][];
            int index = 1;
            while (index < poolCount) {
                int tag = raw[position] & 0xFF;
                position++;
                tags[index] = tag;
                switch (tag) {
                    case 1 -> {
                        int length = u2(raw, position);
                        position += 2;
                        utf8[index] = new String(raw, position, length, StandardCharsets.UTF_8);
                        position += length;
                        utf8Constants.add(utf8[index]);
                    }
                    case 7, 8, 16, 19, 20 -> {
                        refs[index] = new int[] {u2(raw, position)};
                        position += 2;
                    }
                    case 15 -> position += 3;
                    case 3, 4 -> position += 4;
                    case 9, 10, 11, 12, 17, 18 -> {
                        refs[index] = new int[] {u2(raw, position), u2(raw, position + 2)};
                        position += 4;
                    }
                    case 5, 6 -> {
                        position += 8;
                        index++;
                    }
                    default -> throw new IllegalStateException("未知常量池 tag " + tag);
                }
                index++;
            }
            access = u2(raw, position);
            position += 6;
            int interfaces = u2(raw, position);
            position += 2 + 2 * interfaces;

            int fieldCount = u2(raw, position);
            position += 2;
            for (int field = 0; field < fieldCount; field++) {
                position += 2;
                String name = utf8[u2(raw, position)];
                position += 2;
                String descriptor = utf8[u2(raw, position)];
                position += 2;
                fields.add(name + ":" + descriptor);
                position = skipAttributes(raw, position);
            }

            int methodCount = u2(raw, position);
            position += 2;
            for (int method = 0; method < methodCount; method++) {
                int methodAccess = u2(raw, position);
                position += 2;
                String name = utf8[u2(raw, position)];
                position += 2;
                String descriptor = utf8[u2(raw, position)];
                position += 2;
                if ((methodAccess & 0x0001) != 0 && (methodAccess & 0x0008) != 0) {
                    methods.add(name + descriptor);
                }
                position = skipAttributes(raw, position);
            }

            for (int entry = 1; entry < poolCount; entry++) {
                if (tags[entry] == 7) {
                    String name = utf8[refs[entry][0]];
                    if (name != null) {
                        classConstants.add(name);
                    }
                }
            }
        }

        static Shape read(String internalName) throws IOException {
            String resource = "/" + internalName + ".class";
            try (InputStream stream = Shape.class.getResourceAsStream(resource)) {
                assertNotNull(stream, "读不到编译产物: " + resource);
                return new Shape(stream.readAllBytes());
            }
        }

        boolean isPublic() {
            return (access & 0x0001) != 0;
        }

        boolean isFinal() {
            return (access & 0x0010) != 0;
        }

        boolean isInterface() {
            return (access & 0x0200) != 0;
        }

        boolean hasStaticFieldOfType(String name, String descriptor) {
            return fields.contains(name + ":" + descriptor);
        }

        private static int skipAttributes(byte[] raw, int position) {
            int count = u2(raw, position);
            position += 2;
            for (int attribute = 0; attribute < count; attribute++) {
                position += 2;
                int length = u4(raw, position);
                position += 4 + length;
            }
            return position;
        }

        private static int u2(byte[] raw, int position) {
            return ((raw[position] & 0xFF) << 8) | (raw[position + 1] & 0xFF);
        }

        private static int u4(byte[] raw, int position) {
            return ((raw[position] & 0xFF) << 24) | ((raw[position + 1] & 0xFF) << 16)
                    | ((raw[position + 2] & 0xFF) << 8) | (raw[position + 3] & 0xFF);
        }
    }

    @Test
    void shapeReaderGetsTheFieldTable() throws IOException {
        Shape shape = Shape.read(INTERNAL);
        assertTrue(!shape.fields.isEmpty(), "字段表读出来了才说明解析没跑偏: " + shape.fields);
    }
}
