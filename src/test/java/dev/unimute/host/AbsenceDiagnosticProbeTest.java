package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

/** 临时诊断：把「超类缺失」那条路真正抛出来的异常原文带回来。跑完即删。 */
class AbsenceDiagnosticProbeTest {

    @Test
    void whatDoesTheSupertypePathThrow(@TempDir Path directory) throws IOException {
        Path jar = directory.resolve("host.jar");
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "net/minecraft/client/Ghost", null,
                "net/minecraft/client/MissingSuper", null);
        writer.visitEnd();
        byte[] ghost = writer.toByteArray();
        try (OutputStream out = Files.newOutputStream(jar);
                ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("net/minecraft/client/Ghost.class"));
            zip.write(ghost);
            zip.closeEntry();
        }

        String observed;
        try (HostClassLoader host = HostClassLoader.open(jar, Map.of())) {
            Class<?> loaded = host.loadClass("net.minecraft.client.Ghost");
            observed = "no-throw " + loaded;
        } catch (Throwable thrown) {
            observed = thrown.getClass().getName() + ": " + thrown.getMessage() + " cause="
                    + (thrown.getCause() == null ? "null" : thrown.getCause().getClass().getName());
        }
        assertEquals("诊断", observed);
    }
}
