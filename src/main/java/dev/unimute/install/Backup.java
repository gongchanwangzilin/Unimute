package dev.unimute.install;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 备份目录：{@code unimute-backup/<yyyyMMddTHHmmssZ>/{manifest.json, manifest.sha256, files/…}}。
 *
 * <p>顺序固定：先把每个将被替换/删除的既有文件复制进 {@code files/}，再写 {@code manifest.json}，
 * 最后写 {@code manifest.sha256}。**任一步失败就抛**，调用方据此在动实例之前停手。
 */
final class Backup {

    static final String SCHEMA = "unimute-backup/1";
    static final String DIRECTORY = "unimute-backup";
    static final String MANIFEST = "manifest.json";
    static final String MANIFEST_HASH = "manifest.sha256";

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);

    private Backup() {}

    /** 一次备份的结果：目录名、进备份的既有文件（相对路径 → sha256）、本次会新建的相对路径。 */
    record Done(Path directory, Map<String, String> files, List<String> created) {}

    /**
     * 建备份。{@code existing} 是本次将**写入或替换且此刻已存在**的相对路径；{@code created} 是本次将新建的相对路径。
     */
    static Done create(Path root, String installId, String installerVersion, List<String> existing, List<String> created) {
        Path directory = root.resolve(DIRECTORY).resolve(STAMP.format(Instant.now()));
        Map<String, String> files = new LinkedHashMap<>();
        try {
            Files.createDirectories(directory.resolve("files"));
            for (String relative : existing) {
                Path source = root.resolve(relative);
                Path target = directory.resolve("files").resolve(relative);
                Files.createDirectories(target.getParent());
                Files.copy(source, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                files.put(relative, sha256(target));
            }
            ObjectNode manifest = JSON.createObjectNode();
            manifest.put("schema", SCHEMA);
            manifest.put("toolVersion", installerVersion);
            manifest.put("installId", installId);
            manifest.put("createdAt", STAMP.format(Instant.now()));
            manifest.put("instance", ".");
            ArrayNode fileArray = manifest.putArray("files");
            files.forEach((path, sha) -> {
                ObjectNode entry = fileArray.addObject();
                entry.put("path", path);
                entry.put("sha256", sha);
            });
            ArrayNode createdArray = manifest.putArray("created");
            created.forEach(createdArray::add);
            byte[] manifestBytes = (JSON.writerWithDefaultPrettyPrinter().writeValueAsString(manifest) + "\n")
                    .getBytes(StandardCharsets.UTF_8);
            writeAtomically(directory.resolve(MANIFEST), manifestBytes);
            writeAtomically(directory.resolve(MANIFEST_HASH),
                    (sha256(manifestBytes) + "\n").getBytes(StandardCharsets.UTF_8));
            return new Done(directory, Map.copyOf(files), List.copyOf(created));
        } catch (IOException failed) {
            throw new InstallRefusal(InstallCodes.INSTALL_BACKUP_FAILED,
                    "备份写不下去（" + directory + "）：" + failed);
        }
    }

    /** 读一份备份的清单，并验它自己的哈希与每个备份文件的哈希。任何一条不符都拒绝。 */
    static Done read(Path root, Path directory) {
        Path manifestPath = directory.resolve(MANIFEST);
        Path hashPath = directory.resolve(MANIFEST_HASH);
        if (!Files.isRegularFile(manifestPath) || !Files.isRegularFile(hashPath)) {
            throw new InstallRefusal(InstallCodes.ROLLBACK_BACKUP_INCOMPLETE,
                    "备份清单缺失：" + manifestPath);
        }
        try {
            String expected = Files.readString(hashPath, StandardCharsets.UTF_8).trim();
            String actual = sha256(Files.readAllBytes(manifestPath));
            if (!expected.equals(actual)) {
                throw new InstallRefusal(InstallCodes.ROLLBACK_BACKUP_INCOMPLETE,
                        "manifest.sha256 与 manifest.json 不符：" + manifestPath);
            }
            JsonNode manifest = JSON.readTree(manifestPath.toFile());
            Map<String, String> files = new LinkedHashMap<>();
            for (JsonNode entry : manifest.path("files")) {
                String relative = entry.path("path").asText("");
                String sha = entry.path("sha256").asText("");
                Path copy = directory.resolve("files").resolve(relative);
                if (relative.isEmpty() || !Files.isRegularFile(copy)) {
                    throw new InstallRefusal(InstallCodes.ROLLBACK_BACKUP_INCOMPLETE,
                            "备份里缺文件：" + relative);
                }
                if (!sha256(copy).equals(sha)) {
                    throw new InstallRefusal(InstallCodes.ROLLBACK_BACKUP_INCOMPLETE,
                            "备份文件哈希不符：" + relative);
                }
                files.put(relative, sha);
            }
            List<String> created = new ArrayList<>();
            manifest.path("created").forEach(node -> created.add(node.asText()));
            return new Done(directory, Map.copyOf(files), List.copyOf(created));
        } catch (IOException unreadable) {
            throw new InstallRefusal(InstallCodes.ROLLBACK_BACKUP_INCOMPLETE,
                    "备份清单读不出来（" + directory + "）：" + unreadable);
        }
    }

    /** 最新一份备份（回滚用；台账里也记了路径，这里只作兜底）。 */
    static Optional<Path> newest(Path root) {
        Path base = root.resolve(DIRECTORY);
        if (!Files.isDirectory(base)) {
            return Optional.empty();
        }
        try (java.util.stream.Stream<Path> entries = Files.list(base)) {
            return entries.filter(Files::isDirectory)
                    .max(java.util.Comparator.comparing(path -> path.getFileName().toString()));
        } catch (IOException unreadable) {
            throw new InstallRefusal(InstallCodes.ROLLBACK_BACKUP_INCOMPLETE,
                    "备份目录列不出来（" + base + "）：" + unreadable);
        }
    }

    static String sha256(Path file) {
        try {
            return sha256(Files.readAllBytes(file));
        } catch (IOException unreadable) {
            throw new InstallRefusal(InstallCodes.INSTALL_BACKUP_FAILED, "读不出来（" + file + "）：" + unreadable);
        }
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException absent) {
            throw new IllegalStateException("运行环境没有 SHA-256", absent);
        }
    }

    /** 先写 {@code *.unimute-tmp} 再原子替换；失败时清掉临时文件（不留残骸）。 */
    static void writeAtomically(Path target, byte[] content) throws IOException {
        Path directory = target.getParent();
        Files.createDirectories(directory);
        Path temporary = directory.resolve(target.getFileName() + ".unimute-tmp");
        try {
            Files.write(temporary, content);
            Files.move(temporary, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException failed) {
            Files.deleteIfExists(temporary);
            throw failed;
        }
    }
}
