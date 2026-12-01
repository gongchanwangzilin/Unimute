package dev.unimute.boot;

import com.fasterxml.jackson.databind.JsonNode;
import dev.unimute.schema.JsonSchemaLite;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 从启动器格式的 version json 读出来的、拼命令行需要的那部分事实。
 *
 * <p>只读三个地方：{@code mainClass}、{@code arguments.jvm/game} 的参数模板、{@code libraries} 的路径与 os 规则。
 * {@code processors}、{@code data}、{@code downloads} 这些 installer 侧字段<b>不读</b>：它们描述的是
 * 「怎么把 jar 装出来」，不是「装好之后怎么启动」。装好的证据是磁盘上真有这些 jar，由
 * {@link CommandPlanner} 逐个核对。
 *
 * <p>解析不计分、不猜：缺 {@code arguments}（旧格式 {@code minecraftArguments}）或缺 {@code javaVersion}
 * 都按 {@link BootCode#VERSION_JSON_INVALID} 拒绝，而不是套一个默认模板让启动看起来成功。
 */
public record VersionManifest(
        String id,
        String mainClass,
        String assetIndexId,
        String javaComponent,
        int javaMajorVersion,
        List<Library> libraries,
        List<TemplateArgument> jvmArguments,
        List<TemplateArgument> gameArguments) {

    /** 一个库：maven 坐标、相对 {@code libraries/} 的路径（installer 专用库为空）、os 规则与是否入 classpath。 */
    public record Library(String name, String relativePath, boolean inClasspath, List<LaunchRule> rules) {

        public boolean hasArtifact() {
            return !relativePath.isBlank();
        }
    }

    /**
     * 一条参数模板：{@code rules} 为空表示无条件生效；{@code values} 是替自己展开成的零个或多个实参
     * （json 里是字符串或字符串数组两种写法，这里统一成列表）。
     */
    public record TemplateArgument(List<LaunchRule> rules, List<String> values) {}

    /**
     * 一条 os / features 规则。{@code osName} 为 {@code null} 表示该规则不限平台，
     * {@code features} 里值为 {@code null} 表示「该 feature 必须不存在/为假」。
     */
    public record LaunchRule(String action, String osName, String osArch, Map<String, String> features) {}

    /** 读文件。IO 错误照常抛给调用方（环境问题不折算成引导拒绝）。 */
    public static VersionManifest read(Path json) throws IOException {
        return parse(JsonSchemaLite.readJson(json));
    }

    /** 纯解析：不碰磁盘，规则匹配交给 {@link #allows}。 */
    public static VersionManifest parse(JsonNode root) {
        JsonNode arguments = root.path("arguments");
        if (!arguments.path("jvm").isArray() || !arguments.path("game").isArray()) {
            throw BootRefusal.refuse(BootCode.VERSION_JSON_INVALID,
                    "缺少 arguments.jvm / arguments.game 数组；旧格式 minecraftArguments 不在本引导链的支持范围内");
        }
        JsonNode javaVersion = root.path("javaVersion");
        if (!javaVersion.path("majorVersion").isIntegralNumber()) {
            throw BootRefusal.refuse(BootCode.VERSION_JSON_INVALID, "缺少 javaVersion.majorVersion");
        }
        List<Library> libraries = new ArrayList<>();
        for (JsonNode library : root.path("libraries")) {
            libraries.add(parseLibrary(library));
        }
        return new VersionManifest(
                requiredText(root, "id"),
                requiredText(root, "mainClass"),
                requiredText(root.path("assetIndex"), "id"),
                javaVersion.path("component").asText(""),
                javaVersion.path("majorVersion").asInt(),
                List.copyOf(libraries),
                parseArguments(arguments.path("jvm")),
                parseArguments(arguments.path("game")));
    }

    /**
     * 规则是否放行：按顺序套用，最后命中的规则说了算；<b>没有任何规则命中时判为不放行</b>（与启动器语义一致）。
     *
     * <p>「没命中就放行」会把 {@code --demo}、{@code -XstartOnFirstThread} 这类只在特定条件下才该出现的参数
     * 塞进每一条命令行，也会把 linux 专属的 natives 库带进 Windows 的 classpath。因此模板与库用同一口径：
     * 带规则的条目是白名单。
     *
     * @param features 本次启动启用的 feature（空 map 表示全部关闭），值必须与规则里写的完全相同
     */
    public static boolean allows(List<LaunchRule> rules, LaunchTarget target, Map<String, String> features) {
        boolean allowed = rules.isEmpty();
        for (LaunchRule rule : rules) {
            if (ruleMatches(rule, target, features)) {
                allowed = "allow".equals(rule.action());
            }
        }
        return allowed;
    }

    /** 把 json 里的 {@code rules} 数组解析成规则模型：求值只有 {@link #allows} 这一份实现，别的入口只许转调它。 */
    public static List<LaunchRule> rulesOf(JsonNode rules) {
        return parseRules(rules);
    }

    /** 把一条模板按规则展开成实参列表；不放行的模板贡献零个实参。 */
    public static List<String> valuesOf(
            List<TemplateArgument> templates, LaunchTarget target, Map<String, String> features) {
        List<String> values = new ArrayList<>();
        for (TemplateArgument template : templates) {
            if (allows(template.rules(), target, features)) {
                values.addAll(template.values());
            }
        }
        return List.copyOf(values);
    }

    private static boolean ruleMatches(LaunchRule rule, LaunchTarget target, Map<String, String> features) {
        if (rule.osName() != null && !rule.osName().equals(target.osName())) {
            return false;
        }
        if (rule.osArch() != null && !rule.osArch().equals(target.arch())) {
            return false;
        }
        for (Map.Entry<String, String> feature : rule.features().entrySet()) {
            if (!Objects.equals(features.get(feature.getKey()), feature.getValue())) {
                return false;
            }
        }
        return true;
    }

    private static List<TemplateArgument> parseArguments(JsonNode arguments) {
        List<TemplateArgument> parsed = new ArrayList<>();
        for (JsonNode argument : arguments) {
            if (argument.isTextual()) {
                parsed.add(new TemplateArgument(List.of(), List.of(argument.asText())));
                continue;
            }
            List<String> values = new ArrayList<>();
            JsonNode value = argument.path("value");
            if (value.isTextual()) {
                values.add(value.asText());
            } else if (value.isArray()) {
                value.forEach(element -> values.add(element.asText()));
            }
            parsed.add(new TemplateArgument(parseRules(argument.path("rules")), List.copyOf(values)));
        }
        return List.copyOf(parsed);
    }

    private static List<LaunchRule> parseRules(JsonNode rules) {
        List<LaunchRule> parsed = new ArrayList<>();
        for (JsonNode rule : rules) {
            JsonNode os = rule.path("os");
            Map<String, String> features = new LinkedHashMap<>();
            // 规则里写 false 与写 null 是同一个意思：「这个 feature 没有开」。`asText()` 会把 false 读成
            // 字符串 "false"，于是 feature 表里为空的运行期永远等不上它——那条规则本该命中却被跳过，
            // classpath 与参数就少一项。上游按 Boolean 比较，这里折成同一种表示。
            rule.path("features").properties().forEach(feature -> features.put(
                    feature.getKey(),
                    feature.getValue().asBoolean(false) ? "true" : null));
            parsed.add(new LaunchRule(
                    rule.path("action").asText(""),
                    os.has("name") ? os.path("name").asText() : null,
                    os.has("arch") ? os.path("arch").asText() : null,
                    java.util.Collections.unmodifiableMap(features)));
        }
        return List.copyOf(parsed);
    }

    private static Library parseLibrary(JsonNode library) {
        String name = requiredText(library, "name");
        JsonNode artifact = library.path("downloads").path("artifact");
        String relativePath = artifact.path("path").asText("");
        boolean inClasspath = !"false".equals(library.path("include_in_classpath").asText("true"));
        return new Library(name, relativePath.isBlank() ? mavenPath(name) : relativePath, inClasspath,
                parseRules(library.path("rules")));
    }

    /**
     * 由 maven 坐标推出 {@code libraries/} 下的相对路径。本仓库真实的 1.20.1-47.4.28.json 里有库只给了
     * {@code sha1/url} 没给 {@code path}（jna、LWJGL natives），启动器同样按坐标推路径，所以这不是猜。
     * 坐标形如 {@code group:artifact:version[:classifier][@extension]}。
     */
    static String mavenPath(String coordinate) {
        String extension = "jar";
        String withoutExtension = coordinate;
        int at = coordinate.indexOf('@');
        if (at >= 0) {
            extension = coordinate.substring(at + 1);
            withoutExtension = coordinate.substring(0, at);
        }
        String[] parts = withoutExtension.split(":");
        if (parts.length < 3) {
            throw BootRefusal.refuse(BootCode.VERSION_JSON_INVALID,
                    "库坐标缺少 group/artifact/version 三段: " + coordinate);
        }
        String group = parts[0].replace('.', '/');
        String artifact = parts[1];
        String version = parts[2];
        String classifier = parts.length > 3 ? "-" + parts[3] : "";
        String fileName = artifact + "-" + version + classifier + "." + extension;
        return group + "/" + artifact + "/" + version + "/" + fileName;
    }

    private static String requiredText(JsonNode node, String field) {
        String text = node.path(field).asText("");
        if (text.isBlank()) {
            throw BootRefusal.refuse(BootCode.VERSION_JSON_INVALID, "缺少字段 " + field);
        }
        return text;
    }
}
