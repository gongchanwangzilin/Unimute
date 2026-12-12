package dev.unimute.install;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 安装台账（{@code unimute-install.json}）：幂等判断与回滚的唯一依据。
 *
 * <p>字段分两栏版本号：{@code installerVersion}（安装程序）与 {@code bootJarVersion}（入口 jar）——
 * 两者独立升级，发行时各自给 sha256。
 */
record InstallLedger(
        String installId,
        String installerVersion,
        String bootJarVersion,
        String backupDir,
        List<String> created,
        Map<String, String> files) {

    static final String SCHEMA = "unimute-install/1";

    private static final ObjectMapper JSON = new ObjectMapper();

    InstallLedger {
        created = List.copyOf(created);
        files = Map.copyOf(files);
    }

    static InstallLedger read(Path ledger) {
        try {
            JsonNode root = JSON.readTree(ledger.toFile());
            Map<String, String> files = new LinkedHashMap<>();
            for (JsonNode entry : root.path("files")) {
                files.put(entry.path("path").asText(""), entry.path("sha256").asText(""));
            }
            List<String> created = new ArrayList<>();
            root.path("created").forEach(node -> created.add(node.asText()));
            return new InstallLedger(
                    root.path("installId").asText(""),
                    root.path("installerVersion").asText(""),
                    root.path("bootJarVersion").asText(""),
                    root.path("backupDir").asText(""),
                    created,
                    files);
        } catch (IOException unreadable) {
            throw new InstallRefusal(InstallCodes.ROLLBACK_BACKUP_INCOMPLETE,
                    "台账读不出来（" + ledger + "）：" + unreadable);
        }
    }

    byte[] toJsonBytes() {
        ObjectNode root = JSON.createObjectNode();
        root.put("schema", SCHEMA);
        root.put("installId", installId);
        root.put("installerVersion", installerVersion);
        root.put("bootJarVersion", bootJarVersion);
        root.put("backupDir", backupDir);
        ArrayNode createdArray = root.putArray("created");
        created.forEach(createdArray::add);
        ArrayNode filesArray = root.putArray("files");
        files.forEach((path, sha) -> {
            ObjectNode entry = filesArray.addObject();
            entry.put("path", path);
            entry.put("sha256", sha);
        });
        try {
            return (JSON.writerWithDefaultPrettyPrinter().writeValueAsString(root) + "\n")
                    .getBytes(StandardCharsets.UTF_8);
        } catch (IOException impossible) {
            throw new IllegalStateException("台账写不出来", impossible);
        }
    }

    /** 幂等判断：台账里的每个 created 文件都在，且 sha256 与磁盘一致。 */
    boolean matchesOnDisk(Path root) {
        for (String relative : created) {
            Path file = root.resolve(relative);
            if (!Files.isRegularFile(file)) {
                return false;
            }
            String expected = files.get(relative);
            if (expected != null && !expected.equals(Backup.sha256(file))) {
                return false;
            }
        }
        return true;
    }
}
