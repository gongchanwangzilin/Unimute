package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 注册点扫描：规则表命中、读路径不算注册、认不出的形态必须单独计数。
 *
 * <p>为什么每一项都要一条用例：这条扫描的价值全在第三项 {@code unmatched}。只测 matched 的判据
 * 从来没证明过自己会报「我认不出来」——而那正是「查不到不等于不存在」在运行期唯一能落地的地方。
 * 夹具里的调用形态抄自真实制品字节（见 {@code reports/UNIM-33.md} 的「注册形态」一节）。
 */
class RegistrySiteScannerTest {

    @Test
    void forgeDeferredRegistrationIsMatched() {
        Map<String, byte[]> classes = Map.of("mod/Items", classCalling(
                "net/minecraftforge/registries/DeferredRegister", "register",
                "(Ljava/lang/String;Ljava/util/function/Supplier;)Lnet/minecraftforge/registries/RegistryObject;"));
        RegistrySiteScanner.Scan scan = RegistrySiteScanner.scan(classes);
        assertEquals("registry scanned=1 matched=1 unmatched=0", scan.summary());
        assertEquals(1, scan.byKind().get(RegistrySiteScanner.Kind.FORGE_DEFERRED));
    }

    @Test
    void vanillaRegistryRegisterIsMatchedBecauseFabricArtifactsUseIt() {
        Map<String, byte[]> classes = Map.of("vazkii/botania/fabric/FabricCommonInitializer", classCalling(
                "net/minecraft/class_2378", "method_10230",
                "(Lnet/minecraft/class_2378;Lnet/minecraft/class_2960;Ljava/lang/Object;)Ljava/lang/Object;"));
        RegistrySiteScanner.Scan scan = RegistrySiteScanner.scan(classes);
        assertEquals("registry scanned=1 matched=1 unmatched=0", scan.summary());
        assertEquals(1, scan.byKind().get(RegistrySiteScanner.Kind.VANILLA_REGISTER));
    }

    @Test
    void readingARegistryHandleIsNotARegistrationPoint() {
        Map<String, byte[]> classes = Map.of("mod/Init", classReadingField(
                "net/minecraft/class_7923", "field_41178", "Lnet/minecraft/class_7922;"));
        RegistrySiteScanner.Scan scan = RegistrySiteScanner.scan(classes);
        assertEquals("registry scanned=1 matched=0 unmatched=0", scan.summary(),
                "取注册表句柄不是注册点，算进 matched 只是让数字好看");
    }

    @Test
    void unrecognizedRegistrationShapeIsReportedAsUnmatchedNotAsSilence() {
        Map<String, byte[]> classes = Map.of("org/embeddedt/modernfix/forge/init/ModernFixForge", classCalling(
                "net/minecraftforge/registries/RegisterEvent", "register",
                "(Lnet/minecraft/resources/ResourceKey;Ljava/util/function/Consumer;)V"));
        RegistrySiteScanner.Scan scan = RegistrySiteScanner.scan(classes);
        assertEquals("registry scanned=1 matched=0 unmatched=1", scan.summary(),
                "看起来像注册却没被规则覆盖的调用必须报出来——否则「没注册」与「我们没认出来」混成一个数");
        assertTrue(scan.unmatched().get(0).contains("RegisterEvent.register"), scan.unmatched().toString());
    }

    @Test
    void resultIsOrderIndependent() {
        Map<String, byte[]> first = new LinkedHashMap<>();
        first.put("b/Init", classCalling("net/minecraftforge/registries/DeferredRegister", "register",
                "(Ljava/lang/String;Ljava/util/function/Supplier;)Lnet/minecraftforge/registries/RegistryObject;"));
        first.put("a/Init", classCalling("net/minecraft/class_2378", "method_10230",
                "(Lnet/minecraft/class_2378;Lnet/minecraft/class_2960;Ljava/lang/Object;)Ljava/lang/Object;"));
        Map<String, byte[]> second = new LinkedHashMap<>();
        second.put("a/Init", first.get("a/Init"));
        second.put("b/Init", first.get("b/Init"));
        assertEquals(RegistrySiteScanner.scan(first).summary(), RegistrySiteScanner.scan(second).summary());
        assertEquals(RegistrySiteScanner.scan(first).matched(), RegistrySiteScanner.scan(second).matched(),
                "输出顺序必须与遍历顺序无关，否则同一堆 jar 每次跑出不同结果");
    }

    private static byte[] classCalling(String owner, String name, String descriptor) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "ModInit", null, "java/lang/Object", null);
        MethodVisitor body = writer.visitMethod(Opcodes.ACC_STATIC, "run", "()V", null, null);
        body.visitCode();
        body.visitMethodInsn(Opcodes.INVOKESTATIC, owner, name, descriptor, owner.startsWith("net/minecraft/"));
        body.visitInsn(Opcodes.RETURN);
        body.visitMaxs(0, 0);
        body.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] classReadingField(String owner, String name, String descriptor) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "ModInit", null, "java/lang/Object", null);
        MethodVisitor body = writer.visitMethod(Opcodes.ACC_STATIC, "run", "()V", null, null);
        body.visitCode();
        body.visitFieldInsn(Opcodes.GETSTATIC, owner, name, descriptor);
        body.visitInsn(Opcodes.POP);
        body.visitInsn(Opcodes.RETURN);
        body.visitMaxs(1, 0);
        body.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
