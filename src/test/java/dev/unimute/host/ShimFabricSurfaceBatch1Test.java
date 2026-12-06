package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * 垫片面第一批（等价重写）的<b>控制表</b>：成员名与描述符逐个对齐上游字节。
 *
 * <p>为什么必须读字节：模组对垫片的每一次引用都是 {@code GETSTATIC}/{@code invokeinterface} 加上
 * 名字与描述符的精确匹配，少一个成员或描述符差一个字符，结局都是 {@code NoSuchMethodError} /
 * {@code NoSuchFieldError}——而那发生在玩家机器上、在被重映射过的模组字节里。
 * 编译通过只能说明「我们自己写得通」，说明不了「模组的字节能连上」。
 *
 * <p>期望值不是抄源码，而是抄 {@code javap -p -s} 的成品：Fabric API 的模块 jar 发布时就是
 * intermediary 名（已用 {@code javap} 核实），所以这里每一行都是运行期真正会被匹配到的形态。
 */
class ShimFabricSurfaceBatch1Test {

    private static final String NET = "net/fabricmc/fabric/api/networking/v1/";
    private static final String RES = "net/fabricmc/fabric/api/resource/";
    private static final String CLIENT = "net/fabricmc/fabric/api/client/event/lifecycle/v1/";
    private static final String EVENT_DESC = "Lnet/fabricmc/fabric/api/event/Event;";
    private static final String IDENTIFIER = "Lnet/minecraft/class_2960;";
    private static final String BUF = "Lnet/minecraft/class_2540;";
    private static final String PACKET = "Lnet/minecraft/class_2596;";
    private static final String LISTENER = "Lio/netty/util/concurrent/GenericFutureListener;";
    private static final String CALLBACK = "Lnet/minecraft/class_7648;";

    @Test
    void packetSenderExposesExactlyTheUpstreamSurface() throws IOException {
        ClassNode node = read(NET + "PacketSender");
        assertTrue((node.access & Opcodes.ACC_INTERFACE) != 0, "PacketSender 必须是接口：模组字节里是 invokeinterface");

        TreeSet<String> expected = expect(
                "createPacket", "(" + IDENTIFIER + BUF + ")" + PACKET,
                "sendPacket", "(" + PACKET + ")V",
                "sendPacket", "(" + PACKET + LISTENER + ")V",
                "sendPacket", "(" + PACKET + CALLBACK + ")V",
                "sendPacket", "(" + IDENTIFIER + BUF + ")V",
                "sendPacket", "(" + IDENTIFIER + BUF + LISTENER + ")V",
                "sendPacket", "(" + IDENTIFIER + BUF + CALLBACK + ")V",
                "sendPacket", "(Lnet/fabricmc/fabric/api/networking/v1/FabricPacket;)V",
                "sendPacket", "(Lnet/fabricmc/fabric/api/networking/v1/FabricPacket;" + LISTENER + ")V",
                "sendPacket", "(Lnet/fabricmc/fabric/api/networking/v1/FabricPacket;" + CALLBACK + ")V");

        assertEquals(expected, declaredMethods(node),
                "PacketSender 的成员面与上游 javap 输出不一致（多一个少一个都是链接期事故）");
    }

    @Test
    void packetByteBufsExposesExactlyTheUpstreamFactories() throws IOException {
        ClassNode node = read(NET + "PacketByteBufs");
        String b = "Lio/netty/buffer/ByteBuf;";
        TreeSet<String> expected = expect(
                "empty", "()" + BUF,
                "create", "()" + BUF,
                "readBytes", "(" + b + "I)" + BUF,
                "readSlice", "(" + b + "I)" + BUF,
                "readRetainedSlice", "(" + b + "I)" + BUF,
                "copy", "(" + b + ")" + BUF,
                "copy", "(" + b + "II)" + BUF,
                "slice", "(" + b + ")" + BUF,
                "slice", "(" + b + "II)" + BUF,
                "retainedSlice", "(" + b + ")" + BUF,
                "retainedSlice", "(" + b + "II)" + BUF,
                "duplicate", "(" + b + ")" + BUF,
                "retainedDuplicate", "(" + b + ")" + BUF);
        assertEquals(expected, declaredMethods(node), "PacketByteBufs 的工厂面与上游不一致");
    }

    @Test
    void packetTypeAndFabricPacketKeepTheGenericContract() throws IOException {
        ClassNode packetType = read(NET + "PacketType");
        assertEquals(expect(
                "create", "(" + IDENTIFIER + "Ljava/util/function/Function;)L" + NET + "PacketType;",
                "getId", "()" + IDENTIFIER,
                "read", "(" + BUF + ")L" + NET + "FabricPacket;"),
                declaredMethods(packetType), "PacketType 的公开面与上游不一致");

        ClassNode fabricPacket = read(NET + "FabricPacket");
        assertEquals(expect(
                "write", "(" + BUF + ")V",
                "getType", "()L" + NET + "PacketType;"),
                declaredMethods(fabricPacket), "FabricPacket 的两个抽象方法与上游不一致");
    }

    @Test
    void identifiableResourceReloadListenerExtendsTheVanillaListener() throws IOException {
        ClassNode node = read(RES + "IdentifiableResourceReloadListener");
        assertEquals(List.of("net/minecraft/class_3302"), node.interfaces,
                "父接口必须是原版的 class_3302：宿主的重新加载流程按这个类型收监听器");
        assertEquals(expect(
                "getFabricId", "()" + IDENTIFIER,
                "getFabricDependencies", "()Ljava/util/Collection;"),
                declaredMethods(node), "IdentifiableResourceReloadListener 的成员面与上游不一致");
    }

    @Test
    void resourceManagerHelperKeepsAllFourBuiltinPackOverloads() throws IOException {
        ClassNode node = read(RES + "ResourceManagerHelper");
        String listener = "L" + RES + "IdentifiableResourceReloadListener;";
        String mod = "Lnet/fabricmc/loader/api/ModContainer;";
        String activation = "L" + RES + "ResourcePackActivationType;";
        assertEquals(expect(
                "addReloadListener", "(" + listener + ")V",
                "registerReloadListener", "(" + listener + ")V",
                "get", "(Lnet/minecraft/class_3264;)L" + RES + "ResourceManagerHelper;",
                "registerBuiltinResourcePack", "(" + IDENTIFIER + mod + activation + ")Z",
                "registerBuiltinResourcePack", "(" + IDENTIFIER + mod + "Lnet/minecraft/class_2561;" + activation + ")Z",
                "registerBuiltinResourcePack", "(" + IDENTIFIER + mod + "Ljava/lang/String;" + activation + ")Z",
                "registerBuiltinResourcePack", "(" + IDENTIFIER + "Ljava/lang/String;" + mod + "Z)Z"),
                declaredMethods(node),
                "四个内建资源包重载的参数顺序必须与上游逐字一致——那几个顺序看着像笔误，改顺了模组会 NoSuchMethodError");
    }

    @Test
    void resourceReloadListenerKeysCarryTheTenVanillaIdentities() throws IOException {
        ClassNode node = read(RES + "ResourceReloadListenerKeys");
        TreeSet<String> expected = new TreeSet<>();
        for (String name : List.of("SOUNDS", "FONTS", "MODELS", "LANGUAGES", "TEXTURES", "TAGS", "RECIPES",
                "ADVANCEMENTS", "FUNCTIONS", "LOOT_TABLES")) {
            expected.add(name + "\u0000" + IDENTIFIER);
        }
        assertEquals(expected, declaredFields(node), "ResourceReloadListenerKeys 的十个常量必须齐全且都是 class_2960");
    }

    @Test
    void clientTickEventsMatchesTheAnchorsTheHostScannerWhitelists() throws IOException {
        ClassNode node = read(CLIENT + "ClientTickEvents");
        TreeSet<String> expectedFields = new TreeSet<>();
        for (String name : List.of("START_CLIENT_TICK", "END_CLIENT_TICK", "START_WORLD_TICK", "END_WORLD_TICK")) {
            expectedFields.add(name + "\u0000" + EVENT_DESC);
        }
        assertEquals(expectedFields, declaredFields(node),
                "四个事件对象的字段名就是宿主 ClientHookScanner 认的锚点名，改名等于把模组的订阅变成未映射");

        String clientTick = "Lnet/minecraft/class_310;";
        String worldTick = "Lnet/minecraft/class_638;";
        assertEquals(expect("onStartTick", "(" + clientTick + ")V"),
                declaredMethods(read(CLIENT + "ClientTickEvents$StartTick")), "StartTick 的方法面与上游不一致");
        assertEquals(expect("onEndTick", "(" + clientTick + ")V"),
                declaredMethods(read(CLIENT + "ClientTickEvents$EndTick")), "EndTick 的方法面与上游不一致");
        assertEquals(expect("onStartTick", "(" + worldTick + ")V"),
                declaredMethods(read(CLIENT + "ClientTickEvents$StartWorldTick")),
                "StartWorldTick 的方法面与上游不一致");
        assertEquals(expect("onEndTick", "(" + worldTick + ")V"),
                declaredMethods(read(CLIENT + "ClientTickEvents$EndWorldTick")),
                "EndWorldTick 的方法面与上游不一致（四个嵌套接口靠形参类型区分，不是靠方法名）");
    }

    /**
     * 缺口必须是「收得下、排不出」，不能是「看一眼就返回常量」。
     *
     * <p>宿主的资源重新加载与内建资源包列表都还没有消费方（见 {@code ShimResourceRegistry} 的说明）。
     * 这条用例把「我们声明过的形态」钉住：四个内建资源包重载每一个都<b>真的</b>走到登记表或另一个重载，
     * 没有任何一个是直接返回 {@code true}/{@code false} 的桩；登记表上有 {@code reloadListeners} /
     * {@code builtinPacks} 两个读口，消费方出现时不必改公开面。
     */
    @Test
    void builtinPackRegistrationReachesTheRegistryInsteadOfReturningAConstant() throws IOException {
        ClassNode helper = read(RES + "ResourceManagerHelper");
        String registry = "net/fabricmc/fabric/shim/resource/ShimResourceRegistry";
        int overloads = 0;
        for (MethodNode method : helper.methods) {
            if (!"registerBuiltinResourcePack".equals(method.name)) {
                continue;
            }
            overloads++;
            boolean reachesRegistry = false;
            boolean delegates = false;
            for (AbstractInsnNode insn : method.instructions) {
                if (!(insn instanceof MethodInsnNode call)) {
                    continue;
                }
                if (registry.equals(call.owner) && "addBuiltinPack".equals(call.name)) {
                    reachesRegistry = true;
                }
                if ("registerBuiltinResourcePack".equals(call.name)) {
                    delegates = true;
                }
            }
            assertTrue(reachesRegistry || delegates,
                    method.name + method.desc + " 既没走登记表也没委托给另一个重载——那是一个假的返回值");
        }
        assertEquals(4, overloads, "内建资源包登记必须有四个重载，与上游 javap 输出一致");

        ClassNode registryNode = read("net/fabricmc/fabric/shim/resource/ShimResourceRegistry");
        TreeSet<String> declared = new TreeSet<>();
        for (MethodNode method : registryNode.methods) {
            declared.add(method.name);
        }
        assertTrue(declared.contains("reloadListeners"), "登记表缺读口 reloadListeners：缺口就会变成静默丢弃");
        assertTrue(declared.contains("builtinPacks"), "登记表缺读口 builtinPacks：缺口就会变成静默丢弃");
    }

    /** 期望表：偶数位是名字，奇数位是描述符。用集合而不是名字→描述符的映射——重载必须各自占一行。 */
    private static TreeSet<String> expect(String... nameAndDescriptor) {
        assertEquals(0, nameAndDescriptor.length % 2, "期望表必须成对给出");
        TreeSet<String> expected = new TreeSet<>();
        for (int index = 0; index < nameAndDescriptor.length; index += 2) {
            expected.add(nameAndDescriptor[index] + "\u0000" + nameAndDescriptor[index + 1]);
        }
        return expected;
    }

    /**
     * 只收 public 方法：模组只能引用 public 成员，私有助手（例如 {@code ResourceManagerHelper} 里拼包名的
     * {@code packRoot}）不是公开面，把它算进控制表会让「多一个私有方法」被误报成「公开面变了」。
     */
    private static TreeSet<String> declaredMethods(ClassNode node) {
        TreeSet<String> methods = new TreeSet<>();
        for (MethodNode method : node.methods) {
            if ((method.access & Opcodes.ACC_PUBLIC) == 0) {
                continue;
            }
            if ("<clinit>".equals(method.name) || "<init>".equals(method.name)) {
                continue;
            }
            methods.add(method.name + "\u0000" + method.desc);
        }
        return methods;
    }

    private static TreeSet<String> declaredFields(ClassNode node) {
        TreeSet<String> fields = new TreeSet<>();
        for (FieldNode field : node.fields) {
            fields.add(field.name + "\u0000" + field.desc);
        }
        return fields;
    }

    private static ClassNode read(String internalName) throws IOException {
        String resource = "/" + internalName + ".class";
        try (InputStream stream = ShimFabricSurfaceBatch1Test.class.getResourceAsStream(resource)) {
            assertNotNull(stream, "读不到编译产物: " + resource);
            ClassNode node = new ClassNode();
            new ClassReader(stream.readAllBytes()).accept(node, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            return node;
        }
    }
}
