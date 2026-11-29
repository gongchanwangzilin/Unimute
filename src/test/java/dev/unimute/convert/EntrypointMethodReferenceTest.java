package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.ir.UmIr;
import dev.unimute.testsupport.ModJarBuilder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Fabric 的「类::静态方法」入口点：规范里的合法形态，architectury 与 fabric-api 的
 * {@code fabric-containers-v0} 都在用。判据是「读得到才算」——描述符必须从目标类的字节码里读出来，
 * 读不到就说为什么，不许猜。
 */
class EntrypointMethodReferenceTest {

    @Test
    void staticMethodReferenceIsCarriedWithItsDescriptor(@TempDir Path directory) throws Exception {
        Path jar = jar(
                directory,
                "[\"com.example.Mod::init\"]",
                method("init", "()V", Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC));

        FabricConverter.Outcome.Converted converted = assertInstanceOf(
                FabricConverter.Outcome.Converted.class, new FabricConverter().convert(SourceJar.open(jar)));

        UmIr.Entrypoint entrypoint = converted.ir().entrypoints().get(0);
        assertEquals("com.example.Mod", entrypoint.className());
        assertEquals("init", entrypoint.methodName());
        assertEquals("()V", entrypoint.descriptor());
        assertEquals(
                UmIr.MethodReferenceKind.STATIC,
                entrypoint.methodReference().kind(),
                "类::方法 的入口点必须带 STATIC 方法引用，否则 L5 调用侧不知道该怎么调");
        assertEquals("()V", entrypoint.methodReference().descriptor());
    }

    @Test
    void nonStaticMethodIsRefusedBecauseTheHostCallsItStatically(@TempDir Path directory) throws Exception {
        Path jar = jar(directory, "[\"com.example.Mod::init\"]", method("init", "()V", Opcodes.ACC_PUBLIC));

        FabricConverter.Outcome.Refused refused = assertInstanceOf(
                FabricConverter.Outcome.Refused.class, new FabricConverter().convert(SourceJar.open(jar)));

        assertEquals(dev.unimute.failure.Refusals.ENTRYPOINT_METHOD_REFERENCE_UNSUPPORTED, refused.refusal().code());
        assertTrue(refused.refusal().detail().contains("静态方法"), refused.refusal().detail());
    }

    @Test
    void missingMethodIsRefusedWithTheNameWeLookedFor(@TempDir Path directory) throws Exception {
        Path jar = jar(directory, "[\"com.example.Mod::absent\"]", method("init", "()V", Opcodes.ACC_PUBLIC
                | Opcodes.ACC_STATIC));

        FabricConverter.Outcome.Refused refused = assertInstanceOf(
                FabricConverter.Outcome.Refused.class, new FabricConverter().convert(SourceJar.open(jar)));

        assertEquals(dev.unimute.failure.Refusals.ENTRYPOINT_METHOD_REFERENCE_UNSUPPORTED, refused.refusal().code());
        assertTrue(refused.refusal().detail().contains("absent"), refused.refusal().detail());
    }

    @Test
    void emptySideOfTheReferenceIsRefused(@TempDir Path directory) throws Exception {
        Path jar = jar(directory, "[\"com.example.Mod::\"]", method("init", "()V", Opcodes.ACC_PUBLIC
                | Opcodes.ACC_STATIC));

        FabricConverter.Outcome.Refused refused = assertInstanceOf(
                FabricConverter.Outcome.Refused.class, new FabricConverter().convert(SourceJar.open(jar)));

        assertEquals(dev.unimute.failure.Refusals.ENTRYPOINT_METHOD_REFERENCE_UNSUPPORTED, refused.refusal().code());
    }

    private static Path jar(Path directory, String entrypoints, byte[] modClass) throws Exception {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(
                "fabric.mod.json",
                """
                { "schemaVersion": 1, "id": "neomod", "version": "1.0.0", "entrypoints": { "main": %s } }
                """
                        .formatted(entrypoints)
                        .getBytes(StandardCharsets.UTF_8));
        entries.put("com/example/Mod.class", modClass);
        return ModJarBuilder.write(directory, "artifact.jar", entries);
    }

    private static byte[] method(String name, String descriptor, int access) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(
                Opcodes.V17,
                Opcodes.ACC_PUBLIC,
                "com/example/Mod",
                null,
                "java/lang/Object",
                new String[] {"net/fabricmc/api/ModInitializer"});
        MethodVisitor visitor = writer.visitMethod(access, name, descriptor, null, null);
        if ((access & Opcodes.ACC_STATIC) == 0) {
            visitor.visitVarInsn(Opcodes.ALOAD, 0);
            visitor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        }
        visitor.visitInsn(Opcodes.RETURN);
        visitor.visitMaxs(0, 0);
        visitor.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
