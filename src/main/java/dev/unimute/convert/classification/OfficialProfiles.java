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
 * 官方启动器的 {@code launcher_profiles.json}：{@code gameDir} → {@code lastVersionId}。
 *
 * <p>字段（Minecraft Wiki {@code launcher_profiles.json} 词条）：顶层 {@code profiles}（名字 → profile）、
 * {@code selectedProfile}、{@code clientToken}；profile 内 {@code lastVersionId} 指向 {@code versions/} 里的版本 id，
 * {@code gameDir} 是这个 profile 用的游戏目录。
 *
 * <p><b>「文件在」不等于「读得到版本 id」</b>：HMCL 自己写出的最小合法文件就没有 {@code lastVersionId} 与
 * {@code gameDir}（源码常量：{@code {"selectedProfile": "(Default)","profiles": {"(Default)": {"name": "(Default)"}},…}}），
 * 所以每个取不到的分支都要留观测行并降级，而不是填一个默认版本 id。
 */
public final class OfficialProfiles {

    public static final String FILE_NAME = "launcher_profiles.json";

    private static final ObjectMapper JSON = new ObjectMapper();

    private OfficialProfiles() {}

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

    /** 读 {@code <gameRoot>/launcher_profiles.json}；文件不在就返回空结果（不是失败）。 */
    public static Result read(Path gameRoot) {
        Path file = gameRoot.resolve(FILE_NAME);
        List<String> observations = new ArrayList<>();
        if (!Files.isRegularFile(file)) {
            return Result.absent(observations);
        }
        JsonNode root = requireParse(file);
        JsonNode profiles = root.path("profiles");
        Map<String, String> byGameDir = new LinkedHashMap<>();
        Map<String, String> byVersion = new LinkedHashMap<>();
        profiles.fieldNames().forEachRemaining(name -> {
            JsonNode profile = profiles.path(name);
            String versionId = profile.path("lastVersionId").asText("");
            byVersion.put(name, versionId);
            String gameDir = profile.path("gameDir").asText("");
            if (!gameDir.isEmpty() && !versionId.isEmpty()) {
                byGameDir.put(normalize(gameDir), versionId);
            }
        });
        String matched = byGameDir.get(normalize(gameRoot.toString()));
        if (matched != null) {
            observations.add("OFFICIAL_PROFILE_MATCH gameDir=" + gameRoot + " versionId=" + matched);
            return Result.found(matched, observations);
        }
        String selected = root.path("selectedProfile").asText("");
        String selectedVersion = byVersion.getOrDefault(selected, "");
        if (!selectedVersion.isEmpty()) {
            observations.add("OFFICIAL_PROFILE_SELECTED selectedProfile=" + selected + " versionId=" + selectedVersion);
            return Result.found(selectedVersion, observations);
        }
        List<String> withVersion = byVersion.values().stream().filter(id -> !id.isEmpty()).toList();
        if (withVersion.size() == 1) {
            observations.add("OFFICIAL_PROFILE_SINGLE profiles=" + byVersion.size() + " versionId=" + withVersion.get(0));
            return Result.found(withVersion.get(0), observations);
        }
        observations.add("OFFICIAL_PROFILE_NO_MATCH gameDir=" + gameRoot + " profiles=" + byVersion.size()
                + " selectedProfile=" + (selected.isEmpty() ? "-" : selected)
                + "：清单在，但没有一条能对上这个目录");
        return Result.absent(observations);
    }

    private static String normalize(String path) {
        return Path.of(path).toAbsolutePath().normalize().toString().toLowerCase(java.util.Locale.ROOT);
    }

    private static JsonNode requireParse(Path file) {
        try {
            return JSON.readTree(file.toFile());
        } catch (IOException broken) {
            throw new IllegalStateException(
                    "启动器实例清单读不了：" + file + "（" + broken.getMessage() + "）", broken);
        }
    }
}
