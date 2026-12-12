package dev.unimute.install;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.unimute.boot.launcher.VersionMerge;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 一次安装的全部写入：备份 → 版本 json → 入口 jar → 官方 profile → 台账。
 *
 * <p>**先备份、后动手**：{@link Backup#create} 返回之前一个字节都不写实例；
 * 每个文件都先写 {@code *.unimute-tmp} 再原子替换，失败清理。
 *
 * <p>版本 json 只有一份产出函数（{@link #versionJsonBytes}）：{@code --print-merged-json}
 * 与真正落盘用它同一份字节，不许打印一套、落盘另一套。
 */
final class InstallTransaction {

    static final String VERSION_ID = "1.20.1-unimute";
    static final String BOOT_MAIN = "dev.unimute.boot.UnimuteEntry";
    static final String LEDGER = "unimute-install.json";
    static final String PROFILE_NAME = "1.20.1-unimute";
    static final String TOOL_VERSION = "0.1.0";

    private static final ObjectMapper JSON = new ObjectMapper();

    private InstallTransaction() {}

    static String versionJsonRelative() {
        return "versions/" + VERSION_ID + "/" + VERSION_ID + ".json";
    }

    static String bootJarRelative(String bootJarVersion) {
        return "libraries/dev/unimute/unimute-boot/" + bootJarVersion
                + "/unimute-boot-" + bootJarVersion + ".jar";
    }

    /** 合并后的版本 json 字节（唯一产出点）。 */
    static byte[] versionJsonBytes(InstanceShape shape, String bootJarVersion) {
        ObjectNode child = JSON.createObjectNode();
        child.put("id", VERSION_ID);
        child.put("mainClass", BOOT_MAIN);
        child.put("type", "release");
        ObjectNode arguments = child.putObject("arguments");
        arguments.putArray("jvm");
        arguments.putArray("game");
        ArrayNode libraries = child.putArray("libraries");
        ObjectNode ours = libraries.addObject();
        ours.put("name", "dev.unimute:unimute-boot:" + bootJarVersion);
        ObjectNode artifact = ours.putObject("downloads").putObject("artifact");
        artifact.put("path", bootJarRelative(bootJarVersion));
        JsonNode merged = VersionMerge.merge(shape.parentJson(), child);
        try {
            return (JSON.writerWithDefaultPrettyPrinter().writeValueAsString(merged) + "\n")
                    .getBytes(StandardCharsets.UTF_8);
        } catch (IOException impossible) {
            throw new IllegalStateException("合并后的版本 json 写不出来", impossible);
        }
    }

    static InstallLedger install(InstanceShape shape, Path bootJar, String bootJarVersion, boolean reinstall,
                                 Path profilesTarget, PrintStream out) {
        Path root = shape.root();
        Path versionJson = root.resolve(versionJsonRelative());
        Path jarTarget = root.resolve(bootJarRelative(bootJarVersion));
        Path ledgerPath = root.resolve(LEDGER);

        if (Files.isRegularFile(ledgerPath) && !reinstall) {
            InstallLedger existing = InstallLedger.read(ledgerPath);
            if (existing.matchesOnDisk(root)) {
                throw new InstallRefusal(InstallCodes.INSTALL_ALREADY_INSTALLED,
                        "台账 " + ledgerPath + " 与磁盘一致（installId=" + existing.installId() + "）");
            }
        }

        List<String> existing = new ArrayList<>();
        List<String> created = new ArrayList<>(List.of(versionJsonRelative(), bootJarRelative(bootJarVersion), LEDGER));
        for (String relative : created) {
            if (Files.isRegularFile(root.resolve(relative))) {
                existing.add(relative);
            }
        }
        boolean official = shape.launcher() == InstanceShape.Launcher.OFFICIAL;
        String profilesRelative = "";
        if (official && profilesTarget != null && Files.isRegularFile(profilesTarget)) {
            profilesRelative = root.relativize(profilesTarget).toString().replace('\\', '/');
            existing.add(profilesRelative);
        }

        String installId = UUID.randomUUID().toString();
        Backup.Done backup = Backup.create(root, installId, TOOL_VERSION, existing, created);

        byte[] versionBytes = versionJsonBytes(shape, bootJarVersion);
        write(versionJson, versionBytes);
        write(jarTarget, readBootJar(bootJar));
        if (!profilesRelative.isEmpty()) {
            write(profilesTarget, withProfileEntry(profilesTarget, shape.versionId()));
        }
        java.util.Map<String, String> installed = new java.util.LinkedHashMap<>();
        for (String relative : created) {
            Path written = root.resolve(relative);
            if (Files.isRegularFile(written)) {
                installed.put(relative, Backup.sha256(written));
            }
        }
        InstallLedger ledger = new InstallLedger(installId, TOOL_VERSION, bootJarVersion,
                backup.directory().getFileName().toString(), created, java.util.Map.copyOf(installed));
        write(ledgerPath, ledger.toJsonBytes());

        out.println("INSTALL_OK installId=" + installId + " version=" + VERSION_ID
                + " backup=" + backup.directory().getFileName());
        out.println("BACKUP files=" + backup.files().size() + " created=" + created.size()
                + " dir=" + backup.directory());
        return ledger;
    }

    private static byte[] readBootJar(Path bootJar) {
        try {
            return Files.readAllBytes(bootJar);
        } catch (IOException unreadable) {
            throw new InstallRefusal(InstallCodes.INSTALL_DIR_ABSENT, "入口 jar 读不出来: " + bootJar);
        }
    }

    private static void write(Path target, byte[] bytes) {
        try {
            Backup.writeAtomically(target, bytes);
        } catch (IOException failed) {
            throw new InstallRefusal(InstallCodes.INSTALL_DIR_NOT_WRITABLE,
                    "写不下去（" + target + "）：" + failed);
        }
    }

    /** 官方启动器：追加一条 profile（不改既有条目；同名已存在就不重复追加）。 */
    static byte[] withProfileEntry(Path profilesPath, String parentVersionId) {
        JsonNode root;
        try {
            root = JSON.readTree(profilesPath.toFile());
        } catch (IOException unreadable) {
            throw new InstallRefusal(InstallCodes.INSTALL_PROFILES_UNREADABLE,
                    profilesPath + " 读不出来: " + unreadable);
        }
        if (!root.isObject()) {
            throw new InstallRefusal(InstallCodes.INSTALL_PROFILES_UNREADABLE,
                    profilesPath + " 不是 JSON 对象");
        }
        ObjectNode profiles = root.path("profiles").isObject()
                ? (ObjectNode) root.path("profiles")
                : ((ObjectNode) root).putObject("profiles");
        if (!profiles.path(PROFILE_NAME).isObject()) {
            ObjectNode entry = profiles.putObject(PROFILE_NAME);
            entry.put("name", PROFILE_NAME);
            entry.put("type", "custom");
            entry.put("lastVersionId", VERSION_ID);
            entry.put("created", "1970-01-01T00:00:00.000Z");
            entry.put("lastUsed", "1970-01-01T00:00:00.000Z");
            entry.put("icon", "Grass");
        }
        try {
            return (JSON.writerWithDefaultPrettyPrinter().writeValueAsString(root) + "\n")
                    .getBytes(StandardCharsets.UTF_8);
        } catch (IOException impossible) {
            throw new IllegalStateException("profile 写不出来", impossible);
        }
    }
}
