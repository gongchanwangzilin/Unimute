package dev.unimute.semantic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.adapt.registry.RegistryKind;
import dev.unimute.host.HostRegistry;
import dev.unimute.ir.semantic.RegistrationIntent;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 一件能力、三族形态、一条意图：方块注册的端到端用例。
 *
 * <p>三份夹具的字节码不是"像那么回事"，而是**贴着实测描述符**造的：
 * <ul>
 *   <li>Fabric：{@code class_2378.method_10230(Registry,ResourceLocation,Object)} + 间质名 {@code class_2248}，
 *       签名取自 minecraft-1.20.1-intermediary.jar 的 javap 实测；</li>
 *   <li>Forge：{@code DeferredRegister.create(IForgeRegistry,String)} 与 {@code register(String,Supplier)}，
 *       描述符逐字取自 corpus 的 {@code touhoulittlemaid-1.5.3-forge} 的 InitBlocks；</li>
 *   <li>NeoForge：{@code createBlocks(String)} + {@code registerBlock(String,Function)}，
 *       按上游 1.21.x API 面写，**没有真实制品可核**（形状档案里也标了这一点）。</li>
 * </ul>
 *
 * <p>这套用例要证明的正是设计里那个论点：**同一件事，id 在 Fabric 侧是现成实参，在 Forge/NeoForge 侧
 * 根本不作为实参存在**——它由「载体创建点的 namespace」与「注册点的 path」跨两个调用点合成。
 * 所以断言不止比 identifier，还要比 {@code synthesizedId()} 与两条槽位绑定。
 */
class BlockRegistrationAcrossLoadersTest {

    private static final String MOD_ID = "examplemod";
    private static final String PATH = "test_block";

    // ------------------------------------------------------------ 三族 → 同一条意图

    @Test
    void fabricDirectRegisterYieldsTheIntent() {
        RegistrationIntent intent = recognized("1.20.1", "fabric", FabricBlocks.bytes());

        assertEquals("minecraft:block", intent.registryKey());
        assertEquals(MOD_ID + ":" + PATH, intent.identifier());
        assertEquals("Block", intent.valueClass());
        assertEquals("REGISTER", intent.phase());
        assertFalse(intent.synthesizedId(), "Fabric 的 id 是现成实参，不该被算成合成");
        assertEquals(MOD_ID + ":" + PATH, intent.binding(RegistrationIntent.Slot.ID).value());
    }

    @Test
    void forgeDeferredRegisterSynthesizesTheIdentifierAcrossTwoCallSites() {
        RegistrationIntent intent = recognized("1.20.1", "forge", ForgeBlocks.bytes());

        assertEquals("minecraft:block", intent.registryKey());
        assertEquals(MOD_ID + ":" + PATH, intent.identifier());
        assertEquals("Block", intent.valueClass());
        assertTrue(intent.synthesizedId(), "namespace 在创建点、path 在注册点，id 必须是合成的");
        assertEquals(MOD_ID, intent.binding(RegistrationIntent.Slot.NAMESPACE).value());
        assertEquals(PATH, intent.binding(RegistrationIntent.Slot.PATH).value());
        assertEquals(RegistrationIntent.Provenance.CONSTANT_FIELD,
                intent.binding(RegistrationIntent.Slot.REGISTRY).provenance(),
                "注册表来自 ForgeRegistries.BLOCKS 这个静态常量，不是方法调用");
    }

    @Test
    void neoForgeBlockBuilderYieldsTheSameIntent() {
        RegistrationIntent intent = recognized("1.21.1", "neoforge", NeoBlocks.bytes());

        assertEquals("minecraft:block", intent.registryKey());
        assertEquals(MOD_ID + ":" + PATH, intent.identifier());
        assertEquals("Block", intent.valueClass());
        assertTrue(intent.synthesizedId());
    }

    // ------------------------------------------------------------ 意图 → 宿主注册表

    @Test
    void theSameIntentLandsInTheHostRegistryUnderEachLoader() {
        RegistryKind block = RegistryKind.byKey().get("minecraft:block");

        for (String[] loader : new String[][] {{"1.20.1", "fabric"}, {"1.20.1", "forge"}, {"1.21.1", "neoforge"}}) {
            HostRegistry registry = new HostRegistry();
            byte[] fixture = switch (loader[1]) {
                case "fabric" -> FabricBlocks.bytes();
                case "forge" -> ForgeBlocks.bytes();
                default -> NeoBlocks.bytes();
            };
            land(registry, loader[0], loader[1], fixture);
            assertTrue(registry.find(block, MOD_ID + ":" + PATH).isPresent(),
                    loader[1] + " 的意图没落进宿主注册表");
            assertEquals(1, registry.size(), loader[1] + " 只该落一条");
        }
    }

    /** 走产品的两个方向：先识别，再交给宿主注册表。 */
    private static void land(HostRegistry registry, String version, String family, byte[] classBytes) {
        RegistrationAdapter adapter = RegistrationAdapter.forVersion(version, family).orElseThrow();
        RegistrationIntent intent = recognized(version, family, classBytes);
        RegistrationAdapter.Landing landing = adapter.register(registry, MOD_ID, intent);
        HostRegistry.Result result = assertInstanceOf(RegistrationAdapter.Landing.Landed.class, landing).result();
        assertInstanceOf(HostRegistry.Result.Registered.class, result);
    }

    @Test
    void registeringTheSameIntentTwiceIsADuplicateNotASecondEntry() {
        HostRegistry registry = new HostRegistry();
        RegistrationAdapter adapter = RegistrationAdapter.forVersion("1.20.1", "forge").orElseThrow();
        RegistrationIntent intent = recognized("1.20.1", "forge", ForgeBlocks.bytes());

        adapter.register(registry, MOD_ID, intent);
        RegistrationAdapter.Landing second = adapter.register(registry, MOD_ID, intent);

        HostRegistry.Result result = assertInstanceOf(RegistrationAdapter.Landing.Landed.class, second).result();
        assertInstanceOf(HostRegistry.Result.Duplicate.class, result);
        assertEquals(1, registry.size());
    }

    // ------------------------------------------------------------ 缺口：三种，不是一种

    @Test
    void aVersionWithoutAShapeFileIsANoAdapterGapNotAnError() {
        assertTrue(RegistrationAdapter.forVersion("1.20.1", "neoforge").isEmpty(),
                "1.20.1 上没有 Neoforge 的形状档案：这是我们的债（NO_ADAPTER），不是模组写错");
    }

    @Test
    void anIdentifierComputedAtRuntimeIsAnUnboundSlotGap() {
        List<Recognition> results = shapes("1.20.1", "fabric")
                .recognize(FabricBlocks.runtimeIdentifierBytes());

        Recognition.Unrecognized gap = assertInstanceOf(Recognition.Unrecognized.class, results.get(0));
        assertEquals(GapKind.UNBOUND_SLOT, gap.kind());
        assertTrue(gap.detail().contains("ID"), "缺口必须点名是哪一格：" + gap.detail());
    }

    @Test
    void anUnknownRegistryConstantIsAnUnboundSlotGap() {
        List<Recognition> results = shapes("1.20.1", "fabric")
                .recognize(FabricBlocks.unknownRegistryBytes());

        Recognition.Unrecognized gap = assertInstanceOf(Recognition.Unrecognized.class, results.get(0));
        assertEquals(GapKind.UNBOUND_SLOT, gap.kind());
        assertTrue(gap.detail().contains("REGISTRY"), "缺口必须点名是哪一格：" + gap.detail());
    }

    // ------------------------------------------------------------ 档案本身

    @Test
    void shapeProfileRejectsUnknownKeys() {
        String json = """
                {
                  "formatVersion": 1,
                  "family": "fabric",
                  "minecraftVersion": "1.20.1",
                  "provenance": "test",
                  "valueClasses": {"net/minecraft/class_2248": "Block"},
                  "shapesComment": "写进来的人以为它会生效",
                  "shapes": [
                    {"registryKey": "minecraft:block",
                     "entry": {"owner": "a/B", "name": "c",
                               "descriptor": "(Lx;)V", "slots": {"ID": 0}},
                     "idFrom": ["ID"], "phase": "REGISTER"}
                  ]
                }
                """;
        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> ShapeCatalog.parse(new com.fasterxml.jackson.databind.ObjectMapper().readTree(json), "test"));
        assertTrue(failure.getMessage().contains("shapesComment"), failure.getMessage());
    }

    private static RegistrationIntent recognized(String version, String family, byte[] classBytes) {
        List<Recognition> results = shapes(version, family).recognize(classBytes);
        assertEquals(1, results.size(), "夹具里应当正好认出一个注册点：" + results);
        return assertInstanceOf(Recognition.Recognized.class, results.get(0)).intent();
    }

    // ------------------------------------------------------------ 夹具（按实测描述符生成字节码）

    private static final String BLOCK = "net/minecraft/world/level/block/Block";
    private static final String PROPERTIES = "net/minecraft/world/level/block/state/BlockBehaviour$Properties";
    private static final String INTERMEDIARY_BLOCK = "net/minecraft/class_2248";
    private static final String INTERMEDIARY_ID = "net/minecraft/class_2960";
    private static final String INTERMEDIARY_PROPERTIES = "net/minecraft/class_4970$class_2251";
    private static final String INTERMEDIARY_REGISTRY = "net/minecraft/class_2378";
    private static final String INTERMEDIARY_BUILTIN = "net/minecraft/class_7923";

    /** Fabric：{@code Registry.register(BuiltInRegistries.BLOCK, new ResourceLocation(ns, path), new Block(props))}。 */
    static final class FabricBlocks {
        static byte[] bytes() {
            return build("com/example/fabric/FabricBlocks", body -> {
                body.visitFieldInsn(Opcodes.GETSTATIC, INTERMEDIARY_BUILTIN, "field_41175",
                        "Lnet/minecraft/class_7922;");
                newIdentifier(body, MOD_ID, PATH);
                newBlock(body, INTERMEDIARY_BLOCK, INTERMEDIARY_PROPERTIES);
                body.visitMethodInsn(Opcodes.INVOKESTATIC, INTERMEDIARY_REGISTRY, "method_10230",
                        "(L" + INTERMEDIARY_REGISTRY + ";L" + INTERMEDIARY_ID + ";Ljava/lang/Object;)Ljava/lang/Object;",
                        false);
                body.visitInsn(Opcodes.POP);
            });
        }

        /** id 由运行期算出来（这里的 id 来自方法参数），静态期不可证明。 */
        static byte[] runtimeIdentifierBytes() {
            return build("com/example/fabric/FabricRuntimeBlocks", body -> {
                body.visitFieldInsn(Opcodes.GETSTATIC, INTERMEDIARY_BUILTIN, "field_41175",
                        "Lnet/minecraft/class_7922;");
                body.visitTypeInsn(Opcodes.NEW, INTERMEDIARY_ID);
                body.visitInsn(Opcodes.DUP);
                body.visitVarInsn(Opcodes.ALOAD, 0);
                body.visitMethodInsn(Opcodes.INVOKESPECIAL, INTERMEDIARY_ID, "<init>",
                        "(Ljava/lang/String;)V", false);
                newBlock(body, INTERMEDIARY_BLOCK, INTERMEDIARY_PROPERTIES);
                body.visitMethodInsn(Opcodes.INVOKESTATIC, INTERMEDIARY_REGISTRY, "method_10230",
                        "(L" + INTERMEDIARY_REGISTRY + ";L" + INTERMEDIARY_ID + ";Ljava/lang/Object;)Ljava/lang/Object;",
                        false);
                body.visitInsn(Opcodes.POP);
            });
        }

        /** 注册表常量不在形状档案里：认得出调用、认不出是哪张表。 */
        static byte[] unknownRegistryBytes() {
            return build("com/example/fabric/FabricUnknownRegistry", body -> {
                body.visitFieldInsn(Opcodes.GETSTATIC, INTERMEDIARY_BUILTIN, "field_99999",
                        "Lnet/minecraft/class_7922;");
                newIdentifier(body, MOD_ID, PATH);
                newBlock(body, INTERMEDIARY_BLOCK, INTERMEDIARY_PROPERTIES);
                body.visitMethodInsn(Opcodes.INVOKESTATIC, INTERMEDIARY_REGISTRY, "method_10230",
                        "(L" + INTERMEDIARY_REGISTRY + ";L" + INTERMEDIARY_ID + ";Ljava/lang/Object;)Ljava/lang/Object;",
                        false);
                body.visitInsn(Opcodes.POP);
            });
        }
    }

    /** Forge：{@code BLOCKS = DeferredRegister.create(ForgeRegistries.BLOCKS, MODID); BLOCKS.register(path, () -> new Block(props));} */
    static final class ForgeBlocks {
        static byte[] bytes() {
            return build("com/example/forge/ForgeBlocks", body -> {
                body.visitFieldInsn(Opcodes.GETSTATIC, "net/minecraftforge/registries/ForgeRegistries", "BLOCKS",
                        "Lnet/minecraftforge/registries/IForgeRegistry;");
                body.visitLdcInsn(MOD_ID);
                body.visitMethodInsn(Opcodes.INVOKESTATIC, "net/minecraftforge/registries/DeferredRegister", "create",
                        "(Lnet/minecraftforge/registries/IForgeRegistry;Ljava/lang/String;)"
                                + "Lnet/minecraftforge/registries/DeferredRegister;",
                        false);
                body.visitFieldInsn(Opcodes.PUTSTATIC, "com/example/forge/ForgeBlocks", "BLOCKS",
                        "Lnet/minecraftforge/registries/DeferredRegister;");
                body.visitFieldInsn(Opcodes.GETSTATIC, "com/example/forge/ForgeBlocks", "BLOCKS",
                        "Lnet/minecraftforge/registries/DeferredRegister;");
                body.visitLdcInsn(PATH);
                body.visitInvokeDynamicInsn("get", "()L" + BLOCK + ";",
                        new org.objectweb.asm.Handle(Opcodes.H_INVOKESTATIC, "java/lang/invoke/LambdaMetafactory",
                                "metafactory",
                                "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;"
                                        + "Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodType;"
                                        + "Ljava/lang/invoke/MethodHandle;Ljava/lang/invoke/MethodType;)"
                                        + "Ljava/lang/invoke/CallSite;",
                                false),
                        org.objectweb.asm.Type.getType("()L" + BLOCK + ";"),
                        new org.objectweb.asm.Handle(Opcodes.H_NEWINVOKESPECIAL, BLOCK, "<init>",
                                "(L" + PROPERTIES + ";)V", false),
                        org.objectweb.asm.Type.getType("()L" + BLOCK + ";"));
                body.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "net/minecraftforge/registries/DeferredRegister",
                        "register", "(Ljava/lang/String;Ljava/util/function/Supplier;)"
                                + "Lnet/minecraftforge/registries/RegistryObject;",
                        false);
                body.visitInsn(Opcodes.POP);
            });
        }
    }

    /** NeoForge：{@code BLOCKS = DeferredRegister.createBlocks(MODID); BLOCKS.registerBlock(path, Block::new);} */
    static final class NeoBlocks {
        static byte[] bytes() {
            return build("com/example/neo/NeoBlocks", body -> {
                body.visitLdcInsn(MOD_ID);
                body.visitMethodInsn(Opcodes.INVOKESTATIC, "net/neoforged/neoforge/registries/DeferredRegister",
                        "createBlocks", "(Ljava/lang/String;)Lnet/neoforged/neoforge/registries/DeferredRegister$Blocks;",
                        false);
                body.visitFieldInsn(Opcodes.PUTSTATIC, "com/example/neo/NeoBlocks", "BLOCKS",
                        "Lnet/neoforged/neoforge/registries/DeferredRegister$Blocks;");
                body.visitFieldInsn(Opcodes.GETSTATIC, "com/example/neo/NeoBlocks", "BLOCKS",
                        "Lnet/neoforged/neoforge/registries/DeferredRegister$Blocks;");
                body.visitLdcInsn(PATH);
                body.visitInvokeDynamicInsn("apply", "(L" + PROPERTIES + ";)L" + BLOCK + ";",
                        new org.objectweb.asm.Handle(Opcodes.H_INVOKESTATIC, "java/lang/invoke/LambdaMetafactory",
                                "metafactory",
                                "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;"
                                        + "Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodType;"
                                        + "Ljava/lang/invoke/MethodHandle;Ljava/lang/invoke/MethodType;)"
                                        + "Ljava/lang/invoke/CallSite;",
                                false),
                        org.objectweb.asm.Type.getType("(L" + PROPERTIES + ";)L" + BLOCK + ";"),
                        new org.objectweb.asm.Handle(Opcodes.H_NEWINVOKESPECIAL, BLOCK, "<init>",
                                "(L" + PROPERTIES + ";)V", false),
                        org.objectweb.asm.Type.getType("(L" + PROPERTIES + ";)L" + BLOCK + ";"));
                body.visitMethodInsn(Opcodes.INVOKEVIRTUAL,
                        "net/neoforged/neoforge/registries/DeferredRegister$Blocks", "registerBlock",
                        "(Ljava/lang/String;Ljava/util/function/Function;)"
                                + "Lnet/neoforged/neoforge/registries/DeferredRegister$Blocks$BlockEntry;",
                        false);
                body.visitInsn(Opcodes.POP);
            });
        }
    }

    private static void newIdentifier(MethodVisitor body, String namespace, String path) {
        body.visitTypeInsn(Opcodes.NEW, INTERMEDIARY_ID);
        body.visitInsn(Opcodes.DUP);
        body.visitLdcInsn(namespace);
        body.visitLdcInsn(path);
        body.visitMethodInsn(Opcodes.INVOKESPECIAL, INTERMEDIARY_ID, "<init>",
                "(Ljava/lang/String;Ljava/lang/String;)V", false);
    }

    private static void newBlock(MethodVisitor body, String block, String properties) {
        body.visitTypeInsn(Opcodes.NEW, block);
        body.visitInsn(Opcodes.DUP);
        body.visitFieldInsn(Opcodes.GETSTATIC, "com/example/fixtures", "PROPERTIES", "L" + properties + ";");
        body.visitMethodInsn(Opcodes.INVOKESPECIAL, block, "<init>", "(L" + properties + ";)V", false);
    }

    /** 生成一个带静态 {@code init()} 的类；方法体由调用方填。 */
    private static byte[] build(String internalName, java.util.function.Consumer<MethodVisitor> body) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
        MethodVisitor method = writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "init", "(Ljava/lang/String;)V",
                null, null);
        method.visitCode();
        body.accept(method);
        method.visitInsn(Opcodes.RETURN);
        method.visitMaxs(0, 0);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 本用例不自己拼装配，走产品同一个入口（{@code forVersion}）——避免"测试走另一条路"。 */
    private static RegistrationRecognizer shapes(String version, String family) {
        return new RegistrationRecognizer(RegistrationAdapter.forVersion(version, family).orElseThrow().profile());
    }
}
