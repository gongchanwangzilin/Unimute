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
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * 垫片面第二批（等价重写）的控制表：成员名与描述符逐个对齐上游字节。
 *
 * <p>与第一批同一个理由：模组的引用按 {@code 名字+描述符} 精确匹配，编译通过说明不了链接得上。
 * 期望值取自 Fabric API 0.92.2 模块 jar / log4j-api 2.19.0 的 {@code javap -p -s}。
 */
class ShimFabricSurfaceBatch2Test {

    private static final String EVENT_DESC = "Lnet/fabricmc/fabric/api/event/Event;";
    private static final String CLIENT = "net/fabricmc/fabric/api/client/event/lifecycle/v1/";

    @Test
    void hudRenderCallbackKeepsTheEventAndTheThreeArgContract() throws IOException {
        ClassNode node = read("net/fabricmc/fabric/api/client/rendering/v1/HudRenderCallback");
        assertTrue((node.access & Opcodes.ACC_INTERFACE) != 0, "HudRenderCallback 必须是接口");
        assertEquals(expect("EVENT", EVENT_DESC), declaredFields(node), "HudRenderCallback 必须只有一个 EVENT 字段");
        assertEquals(expect("onHudRender", "(Lnet/minecraft/class_332;F)V"), declaredMethods(node),
                "onHudRender(DrawContext, float) 的描述符与上游不一致");
    }

    @Test
    void commandRegistrationCallbackKeepsTheThreeArgRegister() throws IOException {
        ClassNode node = read("net/fabricmc/fabric/api/command/v2/CommandRegistrationCallback");
        assertEquals(expect("EVENT", EVENT_DESC), declaredFields(node), "CommandRegistrationCallback 必须只有一个 EVENT 字段");
        assertEquals(expect("register",
                "(Lcom/mojang/brigadier/CommandDispatcher;Lnet/minecraft/class_7157;Lnet/minecraft/class_2170$class_5364;)V"),
                declaredMethods(node),
                "register(CommandDispatcher, RegistryAccess, CommandSelection) 的形参顺序与类型必须与上游一致");
    }

    @Test
    void clientLifecycleEventsHasExactlyTwoEvents() throws IOException {
        ClassNode node = read(CLIENT + "ClientLifecycleEvents");
        assertEquals(expect(
                "CLIENT_STARTED", EVENT_DESC,
                "CLIENT_STOPPING", EVENT_DESC),
                declaredFields(node), "这个类只有 CLIENT_STARTED / CLIENT_STOPPING 两项，别按服务端那四个去补");
        assertEquals(expect("onClientStarted", "(Lnet/minecraft/class_310;)V"),
                declaredMethods(read(CLIENT + "ClientLifecycleEvents$ClientStarted")), "ClientStarted 的方法面与上游不一致");
        assertEquals(expect("onClientStopping", "(Lnet/minecraft/class_310;)V"),
                declaredMethods(read(CLIENT + "ClientLifecycleEvents$ClientStopping")), "ClientStopping 的方法面与上游不一致");
    }

    @Test
    void keyBindingHelperKeepsBothStatics() throws IOException {
        ClassNode node = read("net/fabricmc/fabric/api/client/keybinding/v1/KeyBindingHelper");
        assertEquals(expect(
                "registerKeyBinding", "(Lnet/minecraft/class_304;)Lnet/minecraft/class_304;",
                "getBoundKeyOf", "(Lnet/minecraft/class_304;)Lnet/minecraft/class_3675$class_306;"),
                declaredMethods(node), "KeyBindingHelper 的两个静态方法与上游不一致");
    }

    @Test
    void triConsumerMatchesTheErasedDescriptorModsActuallyReference() throws IOException {
        ClassNode node = read("org/apache/logging/log4j/util/TriConsumer");
        assertTrue((node.access & Opcodes.ACC_INTERFACE) != 0, "TriConsumer 必须是接口：模组用 lambda 实现它");
        assertEquals(expect("accept", "(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)V"),
                declaredMethods(node),
                "模组引用的是擦除后的三个 Object 描述符；泛型写错不会体现在这里，但擦除形态必须逐字相同");
    }

    private static TreeSet<String> expect(String... nameAndDescriptor) {
        assertEquals(0, nameAndDescriptor.length % 2, "期望表必须成对给出");
        TreeSet<String> expected = new TreeSet<>();
        for (int index = 0; index < nameAndDescriptor.length; index += 2) {
            expected.add(nameAndDescriptor[index] + "\u0000" + nameAndDescriptor[index + 1]);
        }
        return expected;
    }

    /** 只收 public 方法：模组只能引用 public 成员，私有助手不是公开面。 */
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
        try (InputStream stream = ShimFabricSurfaceBatch2Test.class.getResourceAsStream(resource)) {
            assertNotNull(stream, "读不到编译产物: " + resource);
            ClassNode node = new ClassNode();
            new ClassReader(stream.readAllBytes()).accept(node, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            return node;
        }
    }
}
