package dev.unimute.install;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

/**
 * 「目录可写」判据的用例：判据是**真写一个临时文件再删**，不是 {@code Files.isWritable}。
 *
 * <p>反向用例（只读目录必须被拒）只在类 Unix 上跑：Windows 上把目录设成只读属性的行为不可靠，
 * 这条**未在 Windows 上验过**（见 {@code docs/known-gaps.md} 与 {@code RELEASE.md} 的同一句）。
 */
class InstallerWritabilityTest {

    @Test
    void probeLeavesNoTemporaryFileBehind(@TempDir Path temp) throws IOException {
        Path instance = TestInstance.official(temp.resolve("instance"));
        InstanceShape.detect(instance, "official", null);

        try (var entries = Files.list(instance)) {
            List<String> probes = entries.map(path -> path.getFileName().toString())
                    .filter(name -> name.startsWith(".unimute-probe-"))
                    .toList();
            assertTrue(probes.isEmpty(), "可写探针必须自己清掉：" + probes);
        }
    }

    @Test
    @EnabledOnOs({OS.LINUX, OS.MAC})
    void readOnlyDirectoryIsRefusedWithCode(@TempDir Path temp) throws IOException {
        Path instance = TestInstance.official(temp.resolve("instance"));
        Set<PosixFilePermission> original = Files.getPosixFilePermissions(instance);
        try {
            Files.setPosixFilePermissions(instance, EnumSet.of(
                    PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_EXECUTE));
            InstallRefusal refusal = assertThrows(InstallRefusal.class,
                    () -> InstanceShape.detect(instance, "official", null));
            assertTrue(refusal.code() == InstallCodes.INSTALL_DIR_NOT_WRITABLE,
                    "只读目录必须以 INSTALL_DIR_NOT_WRITABLE 拒绝，实际：" + refusal.code());
        } finally {
            Files.setPosixFilePermissions(instance, original);
        }
    }
}
