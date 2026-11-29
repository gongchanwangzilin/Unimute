package dev.unimute.convert.classification;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * HMCL 的 {@code hmcl.json}：{@code configurations.<配置名>.gameDir} + {@code selectedVersion}。
 *
 * <p>真实样例（HMCL 导出格式）：
 *
 * <pre>
 * { "last": "", "backgroundType": "DEFAULT", "commonDirType": "DEFAULT", "configurations": {}, … }
 * </pre>
 *
 * <p>{@code configurations} 是「配置名 → Profile」，{@code last} 是当前选中的配置名；Profile 的序列化字段是
 * {@code name} / {@code gameDir} / {@code selectedVersion} / {@code useRelativePath}（{@code setting/Profile.java}）。
 * 每版本本地设置 {@code versions/<id>/hmclversion.cfg} 里的 {@code gameDirType} 表达同一件事
 * （{@code VERSION_FOLDER} = mods 在 {@code versions/<id>/mods}），本类只用目录判据，
 * 那个文件只在目录判据不成立时由调用方参考。
 *
 * <p>位置：启动器工作路径下的 {@code hmcl.json}，或工作路径下 {@code .hmcl/hmcl.json}（HMCL PR #3875 把配置移进 {@code .hmcl}）。
 */
public final class HmclConfig {

    public static final String FILE_NAME = "hmcl.json";

    public static final String DOT_DIR = ".hmcl";

    private static final ObjectMapper JSON = new ObjectMapper();

    private HmclConfig() {}

    /**
     * 一次读取的结果。
     *
     * @param versionId    这个游戏目录当前选的版本 id；取不到时为空
     * @param observations 必须出现在诊断输出里的行
     */
    public record Result(Optional<String> versionId, List<String> observations) {

        public Result {
            observations = List.copyOf(observations);
        }

        static Result found(String versionId, List<String> observations) {
            return new Result(Optional.of(versionId), observations);
        }

        static Result absent(List<String> observations) {
            return new Result(Optional.empty(), observations);
        }
    }

    /** 候选位置，按 HMCL 自己的查找顺序：工作目录 → {@code .hmcl/}，再看上一层。 */
    public static Optional<Path> configFile(Path gameRoot) {
        List<Path> candidates = new ArrayList<>();
        candidates.add(gameRoot.resolve(FILE_NAME));
        candidates.add(gameRoot.resolve(DOT_DIR).resolve(FILE_NAME));
        Path parent = gameRoot.getParent();
        if (parent != null) {
            candidates.add(parent.resolve(FILE_NAME));
            candidates.add(parent.resolve(DOT_DIR).resolve(FILE_NAME));
        }
        return candidates.stream().filter(Files::isRegularFile).findFirst();
    }

    public static Result read(Path gameRoot) {
        List<String> observations = new ArrayList<>();
        Optional<Path> file = configFile(gameRoot);
        if (file.isEmpty()) {
            return Result.absent(observations);
        }
        JsonNode root = requireParse(file.get());
        JsonNode configurations = root.path("configurations");
        Map<String, String> byGameDir = new LinkedHashMap<>();
        Map<String, String> byName = new LinkedHashMap<>();
        configurations.fieldNames().forEachRemaining(name -> {
            JsonNode profile = configurations.path(name);
            String versionId = profile.path("selectedVersion").asText("");
            byName.put(name, versionId);
            String gameDir = profile.path("gameDir").asText("");
            if (!gameDir.isEmpty() && !versionId.isEmpty()) {
                byGameDir.put(normalize(gameDir, file.get().getParent()), versionId);
            }
        });
        String matched = byGameDir.get(normalize(gameRoot.toString(), file.get().getParent()));
        if (matched != null) {
            observations.add("HMCL_PROFILE_MATCH file=" + file.get() + " gameDir=" + gameRoot + " versionId=" + matched);
            return Result.found(matched, observations);
        }
        String last = root.path("last").asText("");
        String lastVersion = byName.getOrDefault(last, "");
        if (!lastVersion.isEmpty()) {
            observations.add("HMCL_PROFILE_LAST file=" + file.get() + " last=" + last + " versionId=" + lastVersion);
            return Result.found(lastVersion, observations);
        }
        List<String> withVersion = byName.values().stream().filter(id -> !id.isEmpty()).toList();
        if (withVersion.size() == 1) {
            observations.add("HMCL_PROFILE_SINGLE file=" + file.get() + " profiles=" + byName.size()
                    + " versionId=" + withVersion.get(0));
            return Result.found(withVersion.get(0), observations);
        }
        observations.add("HMCL_PROFILE_NO_MATCH file=" + file.get() + " gameDir=" + gameRoot
                + " profiles=" + byName.size() + "：清单在，但没有一条能对上这个目录");
        return Result.absent(observations);
    }

    /** HMCL 的 Profile 可以存相对路径（{@code useRelativePath}），所以按配置文件所在目录解析。 */
    private static String normalize(String path, Path base) {
        Path resolved = Path.of(path);
        Path absolute = resolved.isAbsolute() ? resolved : base.resolve(resolved);
        return absolute.toAbsolutePath().normalize().toString().toLowerCase(java.util.Locale.ROOT);
    }

    private static JsonNode requireParse(Path file) {
        try {
            return JSON.readTree(file.toFile());
        } catch (IOException broken) {
            throw new IllegalStateException(
                    "HMCL 配置读不了：" + file + "（" + broken.getMessage() + "）", broken);
        }
    }
}
