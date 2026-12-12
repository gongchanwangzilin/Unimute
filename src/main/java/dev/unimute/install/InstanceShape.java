package dev.unimute.install;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * 实例形态：这是哪个启动器的目录、目标版本是哪一个、父版本 json 长什么样。
 *
 * <p>判定顺序固定（设计 1 节）：目录 → {@code versions/<id>/<id>.json} → 1.20.1 目标 → 启动器标记。
 * **判不出就拒绝**：不猜启动器、也不猜版本。
 */
public record InstanceShape(Path root, Launcher launcher, String versionId, JsonNode parentJson, int modsJarCount) {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** 三种启动器。{@code HMCL} 与 {@code PCL2} 都按 {@code versions/} 发现版本，差别只在证据来源。 */
    public enum Launcher {
        OFFICIAL,
        PCL2,
        HMCL
    }

    /** 一次判定的完整结果，附带给玩家看的证据行。 */
    public record Detection(InstanceShape shape, List<String> evidence) {}

    public static Detection detect(Path root, String forcedLauncher, String forcedVersionId) {
        List<String> evidence = new ArrayList<>();
        if (root == null || !Files.isDirectory(root)) {
            throw new InstallRefusal(InstallCodes.INSTALL_DIR_ABSENT, "不是目录: " + root);
        }
        requireActuallyWritable(root);
        evidence.add("writable probe -> ok（真写一个临时文件再删，不看元数据）");

        List<String> versionIds = versionIds(root);
        evidence.add("versions/<id>/<id>.json -> " + versionIds.size() + " 个" + (versionIds.isEmpty() ? "" : "："
                + String.join(", ", versionIds)));
        if (versionIds.isEmpty()) {
            throw new InstallRefusal(InstallCodes.INSTALL_VERSION_ABSENT,
                    "在 " + root.resolve("versions") + " 下没有找到任何 <id>/<id>.json");
        }

        String versionId = chooseVersion(root, versionIds, forcedVersionId, evidence);
        JsonNode parent = readParent(root, versionId);
        requireParentComplete(parent, versionId);

        String profiles = profilesFile(root, evidence);
        Launcher launcher = launcherOf(root, forcedLauncher, profiles, evidence);
        int modsJars = countJars(root.resolve("mods"));
        evidence.add("mods/*.jar -> " + modsJars + " 个（只统计，不读内容、不改名）");
        evidence.add("launcher=" + launcher + " targetVersion=" + versionId);
        return new Detection(new InstanceShape(root, launcher, versionId, parent, modsJars), List.copyOf(evidence));
    }

    /**
     * 「能写吗」判据 = **真写一个临时文件再删掉**，不看 {@code Files.isWritable}。
     *
     * <p>为什么要做动作而不是问元数据：Windows 上 {@code Files.isWritable} 对只读目录返回值不可靠
     * （目录只读属性并不阻止在其中建文件，权限位也不总是被如实反映）。我们实际要做的事就是建文件，
     * 那么判据也应该是「建得出来吗」；建不出来才拒绝，且拒绝路径本身不留探针文件。
     */
    private static void requireActuallyWritable(Path root) {
        Path probe = null;
        try {
            probe = Files.createTempFile(root, ".unimute-probe-", ".tmp");
        } catch (IOException failed) {
            throw new InstallRefusal(InstallCodes.INSTALL_DIR_NOT_WRITABLE,
                    "在 " + root + " 里建不了临时文件: " + failed);
        }
        try {
            Files.delete(probe);
        } catch (IOException failed) {
            throw new InstallRefusal(InstallCodes.INSTALL_DIR_NOT_WRITABLE,
                    "探针文件删不掉（" + probe + "）：" + failed);
        }
    }

    private static List<String> versionIds(Path root) {
        Path versions = root.resolve("versions");
        if (!Files.isDirectory(versions)) {
            return List.of();
        }
        List<String> ids = new ArrayList<>();
        try (Stream<Path> entries = Files.list(versions)) {
            entries.filter(Files::isDirectory)
                    .map(path -> path.getFileName().toString())
                    .filter(id -> Files.isRegularFile(versions.resolve(id).resolve(id + ".json")))
                    .sorted(Comparator.naturalOrder())
                    .forEach(ids::add);
        } catch (IOException unreadable) {
            throw new InstallRefusal(InstallCodes.INSTALL_VERSION_ABSENT,
                    "versions 目录列不出来: " + unreadable);
        }
        return ids;
    }

    /**
     * 目标版本：显式 {@code --version-id} 优先；否则只要**原版** {@code 1.20.1}（{@code inheritsFrom} 为空）；
     * 找不到原版就把 1.20.1 系列的并列 id 报出来让用户选。
     */
    private static String chooseVersion(Path root, List<String> ids, String forced, List<String> evidence) {
        if (forced != null && !forced.isBlank()) {
            if (!ids.contains(forced)) {
                throw new InstallRefusal(InstallCodes.INSTALL_VERSION_AMBIGUOUS,
                        "给的 --version-id=" + forced + " 不在版本目录里；候选=" + ids);
            }
            evidence.add("target chosen by --version-id=" + forced);
            return forced;
        }
        List<String> vanilla = new ArrayList<>();
        List<String> twentyOhOne = new ArrayList<>();
        for (String id : ids) {
            JsonNode json = readParent(root, id);
            if ("1.20.1".equals(id) && json.path("inheritsFrom").asText("").isEmpty()) {
                vanilla.add(id);
            }
            if ("1.20.1".equals(id) || "1.20.1".equals(json.path("inheritsFrom").asText(""))
                    || id.startsWith("1.20.1-")) {
                twentyOhOne.add(id);
            }
        }
        if (vanilla.size() == 1) {
            return vanilla.get(0);
        }
        if (twentyOhOne.size() == 1) {
            return twentyOhOne.get(0);
        }
        if (twentyOhOne.isEmpty()) {
            throw new InstallRefusal(InstallCodes.INSTALL_TARGET_VERSION_NOT_1201,
                    "没有 1.20.1 系列版本；找到的 id=" + ids);
        }
        throw new InstallRefusal(InstallCodes.INSTALL_VERSION_AMBIGUOUS,
                "1.20.1 系列有多个候选且没有原版基线：" + twentyOhOne + "；用 --version-id= 指定");
    }

    private static JsonNode readParent(Path root, String versionId) {
        Path json = root.resolve("versions").resolve(versionId).resolve(versionId + ".json");
        try {
            return JSON.readTree(json.toFile());
        } catch (IOException unreadable) {
            throw new InstallRefusal(InstallCodes.INSTALL_PARENT_JSON_UNREADABLE,
                    json + " 读不出来: " + unreadable);
        }
    }

    private static void requireParentComplete(JsonNode parent, String versionId) {
        List<String> missing = new ArrayList<>();
        if (!parent.path("arguments").path("jvm").isArray()) {
            missing.add("arguments.jvm");
        }
        if (!parent.path("arguments").path("game").isArray()) {
            missing.add("arguments.game");
        }
        if (!parent.path("libraries").isArray()) {
            missing.add("libraries");
        }
        if (!parent.path("javaVersion").path("majorVersion").isIntegralNumber()) {
            missing.add("javaVersion.majorVersion");
        }
        if (!missing.isEmpty()) {
            throw new InstallRefusal(InstallCodes.INSTALL_PARENT_JSON_INCOMPLETE,
                    versionId + ".json 缺字段: " + missing);
        }
    }

    /** 官方启动器的 profiles 目标：两个叶子文件都在且没显式指定 → 拒绝。 */
    static String profilesFile(Path root, List<String> evidence) {
        Path microsoft = root.resolve("launcher_profiles_microsoft_store.json");
        Path legacy = root.resolve("launcher_profiles.json");
        boolean hasMicrosoft = Files.isRegularFile(microsoft);
        boolean hasLegacy = Files.isRegularFile(legacy);
        evidence.add("launcher_profiles.json -> " + (hasLegacy ? "有" : "没有")
                + "；launcher_profiles_microsoft_store.json -> " + (hasMicrosoft ? "有" : "没有"));
        if (hasMicrosoft && hasLegacy) {
            throw new InstallRefusal(InstallCodes.INSTALL_PROFILES_AMBIGUOUS,
                    "两个 profiles 文件同时存在；用 --profiles= 指定目标");
        }
        if (hasMicrosoft) {
            return microsoft.toString();
        }
        return hasLegacy ? legacy.toString() : "";
    }

    private static Launcher launcherOf(Path root, String forced, String profiles, List<String> evidence) {
        boolean pcl = Files.isRegularFile(root.resolve("PCL").resolve("Setup.ini")) || Files.isDirectory(root.resolve("PCL"));
        boolean hmcl = Files.isRegularFile(root.resolve("hmcl.json"));
        if (!hmcl && Files.isDirectory(root)) {
            try (Stream<Path> entries = Files.list(root)) {
                hmcl = entries.anyMatch(path -> path.getFileName().toString().startsWith("HMCL-")
                        && path.getFileName().toString().endsWith(".jar"));
            } catch (IOException unreadable) {
                throw new InstallRefusal(InstallCodes.INSTALL_LAUNCHER_UNRECOGNISED,
                        "根目录列不出来: " + unreadable);
            }
        }
        evidence.add("PCL/Setup.ini 或 PCL/ -> " + (pcl ? "有" : "没有")
                + "；hmcl.json 或 HMCL-*.jar -> " + (hmcl ? "有" : "没有"));
        if (forced != null && !forced.isBlank()) {
            return switch (forced.toLowerCase(java.util.Locale.ROOT)) {
                case "official" -> Launcher.OFFICIAL;
                case "pcl2" -> Launcher.PCL2;
                case "hmcl" -> Launcher.HMCL;
                default -> throw new InstallRefusal(InstallCodes.INSTALL_LAUNCHER_UNRECOGNISED,
                        "--launcher 只认 official|pcl2|hmcl，读到的是: " + forced);
            };
        }
        if (pcl && hmcl) {
            throw new InstallRefusal(InstallCodes.INSTALL_LAUNCHER_UNRECOGNISED,
                    "PCL2 与 HMCL 的证据同时存在；用 --launcher= 指定");
        }
        if (pcl) {
            return Launcher.PCL2;
        }
        if (hmcl) {
            return Launcher.HMCL;
        }
        if (!profiles.isEmpty()) {
            return Launcher.OFFICIAL;
        }
        throw new InstallRefusal(InstallCodes.INSTALL_LAUNCHER_UNRECOGNISED,
                "没有 PCL/、hmcl.json/HMCL-*.jar，也没有 launcher_profiles*.json；"
                        + "找过的键: versions/, PCL/Setup.ini, PCL/, hmcl.json, HMCL-*.jar, "
                        + "launcher_profiles.json, launcher_profiles_microsoft_store.json");
    }

    /** 只统计 jar 个数：不读内容、不改名、不动 mtime。 */
    private static int countJars(Path mods) {
        if (!Files.isDirectory(mods)) {
            return 0;
        }
        try (Stream<Path> entries = Files.list(mods)) {
            return (int) entries.filter(path -> path.getFileName().toString().endsWith(".jar")).count();
        } catch (IOException unreadable) {
            throw new InstallRefusal(InstallCodes.INSTALL_DIR_NOT_WRITABLE, "mods 目录列不出来: " + unreadable);
        }
    }

    /** 父版本的 id（合并时子继承它）。 */
    public String parentId() {
        return parentJson.path("id").asText(versionId);
    }

    public Optional<Path> parentJsonPath() {
        return Optional.of(root.resolve("versions").resolve(versionId).resolve(versionId + ".json"));
    }
}
