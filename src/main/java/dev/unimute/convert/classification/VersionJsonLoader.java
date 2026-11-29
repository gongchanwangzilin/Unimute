package dev.unimute.convert.classification;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 读启动器写的版本 json（{@code versions/<id>/<id>.json}），回答「这个实例是哪个加载器」。
 *
 * <h2>为什么第一级的答案在这里，不在启动器自己的设置文件里</h2>
 *
 * <p>PCL2 的 {@code PCL/Setup.ini} 里没有「这个实例是 Forge」这类话：它记的是当前选中的游戏目录
 * （{@code LaunchFolderSelect}）与一个内部版本列表索引（真实样例 {@code LaunchVersionSelect:555}，不是版本 id）。
 * 官方启动器的 {@code launcher_profiles.json} 只给到 {@code lastVersionId}。HMCL 的 {@code hmcl.json} 给到
 * {@code selectedVersion}。三者都停在「版本 id」这一步。
 *
 * <p>**加载器身份是版本 json 说的**，而这份文件是启动器安装加载器时生成的，不是我们的推断：
 * Fabric 的版本 json 带 {@code net.fabricmc:fabric-loader} 与 {@code net.fabricmc.loader.impl.launch.knot.KnotClient}；
 * 纯 Forge 1.20.1 带 {@code net.minecraftforge:fmlloader} 与 {@code --launchTarget forgeclient}；
 * 1.20.1 的 NeoForge（Forge 分叉）带 {@code net.neoforged.fancymodloader:loader}，但**仍然**用 {@code forgeclient}
 * 启动目标，所以判据里 NeoForge 必须排在 Forge 前面单独认。
 *
 * <h2>判据只用「有无」，不比「多少」</h2>
 *
 * <p>跨格式的个数不可比：Fabric 侧能数出入口点、mixin、语言适配器、accessWidener 四类实体，Forge 侧只有
 * {@code @Mod} 一类，按个数比会把「能数的东西多」当成「证据强」。所以这里的每条标记都是布尔命中。
 *
 * <p>两条以上<b>不同族</b>标记同时命中 = 被手改过或损坏的实例，返回观测行并<b>不下结论</b>，
 * 由调用方降级到字节证据；不许挑一个用。
 */
public final class VersionJsonLoader {

    /** 沿 {@code inheritsFrom} 上溯的最大层数：原版 1.20.1 是叶子，没有标记，所以只需要很浅。 */
    private static final int MAX_INHERIT_DEPTH = 4;

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String FABRIC_LOADER = "net.fabricmc:fabric-loader:";
    private static final String FABRIC_KNOT = "net.fabricmc.loader.impl.launch.";
    private static final List<String> NEOFORGE_MARKERS = List.of(
            "net.neoforged.fancymodloader:", "net.neoforged:neoforge:", "net.neoforged:forge:",
            "net.neoforged:minecraft-dependencies:");
    private static final List<String> FORGE_MARKERS = List.of(
            "net.minecraftforge:fmlloader:", "net.minecraftforge:fmlcore:", "net.minecraftforge:forge:");
    private static final String FORGE_LAUNCH_TARGET = "forgeclient";

    private VersionJsonLoader() {}

    /**
     * 一次读取的结果：判出来的安装信息，或「为什么判不了」的观测行。
     *
     * @param install      判出来的加载器；判不了时为空
     * @param observations 必须出现在诊断输出里的行（不含结论）
     */
    public record Result(Optional<Install> install, List<String> observations) {

        public Result {
            observations = List.copyOf(observations);
        }

        static Result found(Install install, List<String> observations) {
            return new Result(Optional.of(install), observations);
        }

        static Result absent(List<String> observations) {
            return new Result(Optional.empty(), observations);
        }
    }

    /**
     * 读一个版本的 json（目录里只有一个 json 时用那一个），沿 {@code inheritsFrom} 上溯找标记。
     *
     * @param versionDirectory {@code versions/<id>} 目录
     * @param versionId        版本 id（用它的 json 文件名优先）
     */
    public static Result read(Path versionDirectory, String versionId) throws IOException {
        List<String> observations = new ArrayList<>();
        Set<String> visited = new LinkedHashSet<>();
        String currentId = versionId;
        Path currentDirectory = versionDirectory;
        for (int depth = 0; depth <= MAX_INHERIT_DEPTH; depth++) {
            if (!visited.add(currentId)) {
                observations.add("VERSION_JSON_INHERIT_CYCLE versionId=" + currentId + " chain=" + visited);
                return Result.absent(observations);
            }
            Optional<Path> json = jsonOf(currentDirectory, currentId);
            Optional<JsonNode> root = json.map(VersionJsonLoader::requireParse);
            if (root.isEmpty()) {
                observations.add("VERSION_JSON_ABSENT versionId=" + currentId + " directory=" + currentDirectory);
                return Result.absent(observations);
            }
            Map<LoaderFamily, String> markers = markers(root.get());
            if (markers.size() == 1) {
                Map.Entry<LoaderFamily, String> hit = markers.entrySet().iterator().next();
                return Result.found(new Install(hit.getKey(), hit.getValue(), hit.getValue()), observations);
            }
            if (markers.size() > 1) {
                observations.add("VERSION_JSON_CONFLICT versionId=" + currentId + " markers=" + markers.values()
                        + "：两族标记同现，实例被手改或损坏，不下结论");
                return Result.absent(observations);
            }
            String parent = root.get().path("inheritsFrom").asText("");
            if (parent.isEmpty()) {
                observations.add("VERSION_JSON_NO_LOADER versionId=" + currentId
                        + "：这不是加载器版本（原版 profile），链上没有加载器标记");
                return Result.absent(observations);
            }
            observations.add("VERSION_JSON_INHERIT from=" + currentId + " to=" + parent);
            currentId = parent;
            currentDirectory = currentDirectory.getParent().resolve(parent);
        }
        observations.add("VERSION_JSON_INHERIT_TOO_DEEP chain=" + visited);
        return Result.absent(observations);
    }

    private static Optional<Path> jsonOf(Path directory, String versionId) throws IOException {
        Path named = directory.resolve(versionId + ".json");
        if (Files.isRegularFile(named)) {
            return Optional.of(named);
        }
        if (!Files.isDirectory(directory)) {
            return Optional.empty();
        }
        try (var entries = Files.list(directory)) {
            return entries.filter(path -> path.getFileName().toString().endsWith(".json"))
                    .sorted()
                    .findFirst();
        }
    }

    /**
     * 解析一个版本 json。解析失败是<b>加载器侧的读取缺陷</b>不是模组缺陷，所以抛出并让装配点带文件路径报出来，
     * 不在这一层吞掉——「读不了」与「没有」是两件事，不许共用一个空值。
     */
    private static JsonNode requireParse(Path file) {
        try {
            return JSON.readTree(file.toFile());
        } catch (IOException broken) {
            throw new IllegalStateException(
                    "启动器版本 json 读不了：" + file + "（" + broken.getMessage() + "）", broken);
        }
    }

    /** 一份版本 json 里命中的族标记（族 → 标记原文）。 */
    private static Map<LoaderFamily, String> markers(JsonNode root) {
        Map<LoaderFamily, String> hits = new LinkedHashMap<>();
        String mainClass = root.path("mainClass").asText("");
        if (mainClass.startsWith(FABRIC_KNOT)) {
            hits.put(LoaderFamily.FABRIC, "mainClass:" + mainClass);
        }
        for (JsonNode library : root.path("libraries")) {
            String name = library.path("name").asText("");
            if (name.startsWith(FABRIC_LOADER)) {
                hits.put(LoaderFamily.FABRIC, "libraries:" + name);
            }
            for (String marker : NEOFORGE_MARKERS) {
                if (name.startsWith(marker)) {
                    hits.put(LoaderFamily.NEOFORGE, "libraries:" + name);
                }
            }
            for (String marker : FORGE_MARKERS) {
                if (name.startsWith(marker)) {
                    hits.put(LoaderFamily.FORGE, "libraries:" + name);
                }
            }
        }
        for (JsonNode argument : root.path("arguments").path("game")) {
            if (argument.isTextual() && argument.asText().equals(FORGE_LAUNCH_TARGET)) {
                hits.putIfAbsent(LoaderFamily.FORGE, "arguments:--launchTarget " + FORGE_LAUNCH_TARGET);
            }
        }
        return hits;
    }
}
