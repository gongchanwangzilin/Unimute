package dev.unimute.boot.launcher;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.unimute.boot.LaunchTarget;
import dev.unimute.boot.VersionManifest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 按「继承式启动器」的语义把 {@code inheritsFrom} 的父子两份版本 json 合并成一条真正的命令行。
 *
 * <p>这件事必须由我们自己做一遍，而不是「相信 PCL2 会拼对」：别名 json 是我们交付的，它是否完整
 * （库齐不齐、占位符代得进去、入口是不是我们的）只有真合并一次才能看出。实测踩到的两个坑都不是
 * json 结构问题，而是合并语义问题——父版本自己的 client jar 不在 {@code libraries} 里、
 * 我们自己的 jar 少了运行时依赖。
 *
 * <p><b>确定性</b>：classpath 顺序固定为「父版本 jar → 父 libraries → 子 libraries」，
 * 参数顺序固定为「父在前、子在后」，不做任何排序——启动器的合并就是这个顺序，改了就不是它了。
 */
public final class VersionMerge {

    /**
     * 规则求值上下文。
     *
     * <p>生产路径一律走 {@link #of(LaunchTarget)}：平台是 {@link LaunchTarget#current()} 给的那一份。
     * 从前这里是 {@code Os.windowsX64()} 写死的一行，于是别名审计在 Linux 上按 Windows 规则筛 classpath
     * ——natives-windows 进来、natives-linux 出去，而它正是我们判断「这份别名完不完整」的唯一工具。
     *
     * <p>{@link #windowsX64()} 只给用例当夹具（冻结用例里就是它），生产代码不许调。
     */
    public record Os(String name, String arch, Map<String, Boolean> features) {

        /** 按目标平台建上下文；我们不启用任何可选 feature，所以 feature 表恒为空。 */
        public static Os of(LaunchTarget target) {
            return new Os(target.osName(), target.arch(), Map.of());
        }

        /** 用例夹具：Windows x86_64 的固定上下文。生产路径用 {@link #of(LaunchTarget)}。 */
        public static Os windowsX64() {
            return new Os("windows", "x86_64", Map.of());
        }

        /** 规则求值只认平台名与架构；分隔符在这里不参与判定，取当前进程的。 */
        LaunchTarget launchTarget() {
            return new LaunchTarget(name, arch, java.io.File.pathSeparator);
        }

        /**
         * 规则求值要的是 feature 的<b>文本</b>值（json 里写的是 {@code "true"} / {@code null}），
         * 这里把开关折成文本再交出去——两份求值拼在一起的形态就是「类型对不上，编译直接红」，
         * 那正是这条整合要消掉的东西。
         */
        Map<String, String> featureValues() {
            Map<String, String> values = new LinkedHashMap<>();
            features.forEach((feature, on) -> values.put(feature, Boolean.TRUE.equals(on) ? "true" : "false"));
            return Map.copyOf(values);
        }
    }

    /**
     * 合并结果。
     *
     * @param mainClass        子版本（我们）的 mainClass
     * @param classpath        classpath 条目；父版本 jar 在最前，缺文件的库不进这里
     * @param missingLibraries 找不到文件的库坐标（顺序与声明一致）
     * @param jvmArguments     已代入占位符的 JVM 参数
     * @param gameArguments    已代入占位符的 game 参数
     * @param unresolved       仍带 {@code ${...}} 的参数，说明占位符表不全
     */
    public record Resolution(String mainClass, List<Path> classpath, List<String> missingLibraries,
                             List<String> jvmArguments, List<String> gameArguments,
                             List<String> unresolved) {

        /** 完整性判据：缺库、未代入占位符任一非空即不完整。 */
        public boolean complete() {
            return missingLibraries.isEmpty() && unresolved.isEmpty();
        }
    }

    private VersionMerge() {}

    /**
     * 合并父子版本 json。
     *
     * @param parent         父版本 json（原版 1.20.1）
     * @param alias          我们的别名 json
     * @param parentJar      父版本自己的 client jar；它不在 {@code libraries} 里，必须单独放，否则游戏看不见 {@code Main}
     * @param librariesRoots 库根目录（官方库和别名库可以不在同一处）
     * @param os             规则求值上下文
     */
    public static Resolution resolve(JsonNode parent, JsonNode alias, Path parentJar,
                                     List<Path> librariesRoots, Os os) {
        List<Path> classpath = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        if (Files.isRegularFile(parentJar)) {
            classpath.add(parentJar);
        } else {
            missing.add(parentJar.getFileName().toString());
        }

        List<JsonNode> libraries = new ArrayList<>();
        parent.path("libraries").forEach(libraries::add);
        alias.path("libraries").forEach(libraries::add);
        for (JsonNode library : libraries) {
            if (!allowed(library.path("rules"), os)) {
                continue;
            }
            if (!library.path("natives").isMissingNode()) {
                continue;
            }
            Path file = locate(library, librariesRoots);
            if (file == null) {
                missing.add(library.path("name").asText());
            } else {
                classpath.add(file);
            }
        }

        String mainClass = alias.path("mainClass").asText(parent.path("mainClass").asText(""));
        Map<String, String> placeholders = placeholders(parent, alias, classpath, librariesRoots);
        List<String> merged = new ArrayList<>(substitute(collect(parent.path("arguments").path("jvm"), os), placeholders));
        merged.addAll(substitute(collect(alias.path("arguments").path("jvm"), os), placeholders));
        List<String> game = new ArrayList<>(substitute(collect(parent.path("arguments").path("game"), os), placeholders));
        game.addAll(substitute(collect(alias.path("arguments").path("game"), os), placeholders));

        List<String> unresolved = new ArrayList<>();
        for (String argument : merged) {
            if (argument.contains("${")) {
                unresolved.add(argument);
            }
        }
        for (String argument : game) {
            if (argument.contains("${")) {
                unresolved.add(argument);
            }
        }
        return new Resolution(mainClass, classpath, missing, merged, game, unresolved);
    }

    /**
     * 文档级合并：父版本 + 子版本 → 一份**自足**的版本 json（{@code inheritsFrom} 不写）。
     *
     * <p>为什么需要它：我们自己的读取器（{@code VersionManifest} / {@code BootMain}）**不回溯父版本**
     * （见 {@code BootMain} 只读单个 json），所以安装程序不能只交付一份薄别名——那份文档到了
     * 不合并的读取器眼里就是空的。合并结果对启动器与我们自己语义相同。
     *
     * <p>规则（与 {@link #resolve} 共用"父在前、子在后"的次序判断，但**不共用去重**：
     * {@code resolve} 产的是命令行，重复参数由 JVM 后写者生效；这里产的是文档，必须自己去重）：
     *
     * <ul>
     *   <li>{@code mainClass} / {@code id} / {@code type} / {@code assets} / {@code assetIndex} / {@code javaVersion}：子优先，否则父；</li>
     *   <li>{@code libraries}：父在前、子在后，按 {@code name} 去重（同名的子在父的位置替换）；没有 {@code downloads.artifact} 的项丢弃；</li>
     *   <li>{@code arguments.jvm|game}：按"项"去重，项的键 = 选项名（见 {@link #argumentKey}）；子同键在父的位置替换；</li>
     *   <li>{@code -cp} / {@code -classpath} / {@code --class-path} 两边都丢弃：类路径由 {@code libraries} 重建。</li>
     * </ul>
     *
     * <p>确定性：不写 {@code time} / {@code releaseTime} / {@code jar}，输出只由两份输入决定。
     */
    public static ObjectNode merge(JsonNode parent, JsonNode child) {
        ObjectNode out = JsonNodeFactory.instance.objectNode();
        out.put("id", text(child, "id", parent));
        out.put("mainClass", text(child, "mainClass", parent));
        copyValue(out, "type", child, parent);
        copyValue(out, "assets", child, parent);
        copyValue(out, "assetIndex", child, parent);
        copyValue(out, "javaVersion", child, parent);
        out.set("libraries", mergedLibraries(parent, child));
        ObjectNode arguments = out.putObject("arguments");
        arguments.set("jvm", mergedArguments(parent, child, "jvm"));
        arguments.set("game", mergedArguments(parent, child, "game"));
        return out;
    }

    private static String text(JsonNode child, String field, JsonNode parent) {
        String value = child.path(field).asText("");
        return value.isEmpty() ? parent.path(field).asText("") : value;
    }

    private static void copyValue(ObjectNode target, String field, JsonNode child, JsonNode parent) {
        JsonNode value = child.path(field);
        if (value.isMissingNode() || value.isNull()) {
            value = parent.path(field);
        }
        if (!value.isMissingNode() && !value.isNull()) {
            target.set(field, value.deepCopy());
        }
    }

    /** 父在前、子在后，同名按 {@code name} 由子覆盖父；无制品路径的库（installer 数据）丢弃。 */
    static ArrayNode mergedLibraries(JsonNode parent, JsonNode child) {
        List<JsonNode> ordered = new ArrayList<>();
        Map<String, Integer> byName = new LinkedHashMap<>();
        for (JsonNode library : appendLibraries(parent, child)) {
            if (library.path("downloads").path("artifact").isMissingNode()) {
                continue;
            }
            String name = library.path("name").asText("");
            Integer existing = byName.get(name);
            if (existing == null) {
                byName.put(name, ordered.size());
                ordered.add(library.deepCopy());
            } else {
                ordered.set(existing, library.deepCopy());
            }
        }
        ArrayNode out = JsonNodeFactory.instance.arrayNode();
        ordered.forEach(out::add);
        return out;
    }

    /** 库的次序判断：父在前、子在后（{@link #resolve} 与 {@link #mergedLibraries} 共用这一处）。 */
    static List<JsonNode> appendLibraries(JsonNode parent, JsonNode child) {
        List<JsonNode> libraries = new ArrayList<>();
        parent.path("libraries").forEach(libraries::add);
        child.path("libraries").forEach(libraries::add);
        return libraries;
    }

    /**
     * 把参数数组折成「项」再合并。项 = 一个以 {@code -} 开头的 token（两段式写法带着它后面那一枚值），
     * 或一个单独的值 token。键见 {@link #argumentKey}；同键子覆盖父，位置不变。
     */
    private static ArrayNode mergedArguments(JsonNode parent, JsonNode child, String section) {
        List<List<JsonNode>> ordered = new ArrayList<>();
        Map<String, Integer> byKey = new LinkedHashMap<>();
        List<List<JsonNode>> items = new ArrayList<>(argumentItems(parent, section));
        items.addAll(argumentItems(child, section));
        for (List<JsonNode> item : items) {
            List<String> tokens = collect(arrayOf(item), Os.windowsX64());
            if (!tokens.isEmpty() && isClasspathOption(tokens.get(0))) {
                continue;
            }
            String key = tokens.isEmpty() ? "" : argumentKey(tokens.get(0));
            Integer existing = key.isEmpty() ? null : byKey.get(key);
            if (existing == null) {
                if (!key.isEmpty()) {
                    byKey.put(key, ordered.size());
                }
                ordered.add(item);
            } else {
                ordered.set(existing, item);
            }
        }
        ArrayNode out = JsonNodeFactory.instance.arrayNode();
        for (List<JsonNode> item : ordered) {
            item.forEach(element -> out.add(element.deepCopy()));
        }
        return out;
    }

    private static ArrayNode arrayOf(List<JsonNode> elements) {
        ArrayNode array = JsonNodeFactory.instance.arrayNode();
        elements.forEach(array::add);
        return array;
    }

    /**
     * 一份 json 的参数数组 → 项。两段式写法（{@code "--username"} 紧跟一枚不以 {@code -} 开头的值）
     * 折成同一项，否则值的键会与选项的键不同名，去重就失效了。
     */
    private static List<List<JsonNode>> argumentItems(JsonNode side, String section) {
        List<JsonNode> elements = new ArrayList<>();
        side.path("arguments").path(section).forEach(elements::add);
        List<List<JsonNode>> items = new ArrayList<>();
        for (int index = 0; index < elements.size(); index++) {
            JsonNode element = elements.get(index);
            List<JsonNode> item = new ArrayList<>();
            item.add(element);
            boolean optionLike = element.isTextual() && element.asText().startsWith("-");
            if (optionLike && index + 1 < elements.size()) {
                JsonNode next = elements.get(index + 1);
                if (next.isTextual() && !next.asText().startsWith("-")) {
                    item.add(next);
                    index++;
                }
            }
            items.add(item);
        }
        return items;
    }

    /** 类路径选项：两边都不许进合并文档（类路径由 {@code libraries} 重建）。 */
    static boolean isClasspathOption(String token) {
        return "-cp".equals(token) || "-classpath".equals(token) || "--class-path".equals(token);
    }

    /**
     * 参数项的键：{@code =} 之前的选项名（{@code -Xmx4G} → {@code -Xmx}、{@code -Dk=v} → {@code -Dk}、
     * {@code --add-opens=a/b=c} → {@code --add-opens}）；不含 {@code =} 的 token 自身就是键。
     */
    static String argumentKey(String token) {
        if (!token.startsWith("-")) {
            return token;
        }
        int equals = token.indexOf('=');
        if (equals >= 0) {
            return token.substring(0, equals);
        }
        java.util.regex.Matcher memory = JVM_MEMORY.matcher(token);
        if (memory.matches()) {
            return memory.group(1);
        }
        return token;
    }

    /** 单横线、值直接粘在后面的 JVM 选项：{@code -Xmx4G} / {@code -Xms512m} / {@code -Xss1m}。 */
    private static final java.util.regex.Pattern JVM_MEMORY =
            java.util.regex.Pattern.compile("^(-X(?:mx|ms|ss))[0-9].*$");

    /**
     * {@code rules} 求值：没有 rules 就是放行；有就交给 {@link VersionManifest#allows} 那一份实现。
     *
     * <p>这里<b>不再有第二份求值</b>。上一版自己判 {@code os.name}、还在 {@code arch} 等于 {@code x86}
     * 或 {@code arm64} 时直接 {@code continue}——带 arch 的规则永远不会命中，日志里一个字都不说。
     * 两份语义并存时，谁被调用谁说了算；删掉第二份才是修法。
     */
    static boolean allowed(JsonNode rules, Os os) {
        if (rules == null || rules.isMissingNode() || !rules.isArray() || rules.isEmpty()) {
            return true;
        }
        return VersionManifest.allows(VersionManifest.rulesOf(rules), os.launchTarget(), os.featureValues());
    }

    /**
     * 取一条库在磁盘上的文件。
     *
     * <p>优先用 {@code downloads.artifact.path}——那是启动器真正会下载的路径；
     * 安装器专用库（{@code ...:BINPATCH:x@lzma}）没有制品路径，按坐标推导也找不到文件，
     * 这种情况返回 {@code null} 由调用方记成缺库，而不是编一个路径出来。
     */
    static Path locate(JsonNode library, List<Path> librariesRoots) {
        String relative = library.path("downloads").path("artifact").path("path").asText("");
        if (relative.isEmpty()) {
            relative = mavenPath(library.path("name").asText());
        }
        for (Path root : librariesRoots) {
            Path candidate = root.resolve(relative);
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    /** {@code group:artifact:version[:classifier][@ext]} → Maven 相对路径。 */
    static String mavenPath(String coordinate) {
        String extension = "jar";
        String decorated = coordinate;
        int at = decorated.indexOf('@');
        if (at >= 0) {
            extension = decorated.substring(at + 1);
            decorated = decorated.substring(0, at);
        }
        String[] parts = decorated.split(":");
        if (parts.length < 3) {
            return coordinate;
        }
        String classifier = parts.length > 3 ? "-" + parts[3] : "";
        return parts[0].replace('.', '/') + "/" + parts[1] + "/" + parts[2] + "/"
                + parts[1] + "-" + parts[2] + classifier + "." + extension;
    }

    /** 展平参数数组：字符串直接用，{@code {"value":…, "rules":…}} 先过 rules。 */
    static List<String> collect(JsonNode arguments, Os os) {
        List<String> out = new ArrayList<>();
        if (!arguments.isArray()) {
            return out;
        }
        for (JsonNode argument : arguments) {
            if (argument.isTextual()) {
                out.add(argument.asText());
            } else if (allowed(argument.path("rules"), os)) {
                JsonNode value = argument.path("value");
                if (value.isArray()) {
                    value.forEach(item -> out.add(item.asText()));
                } else if (value.isTextual()) {
                    out.add(value.asText());
                }
            }
        }
        return out;
    }

    static List<String> substitute(List<String> arguments, Map<String, String> placeholders) {
        List<String> out = new ArrayList<>(arguments.size());
        for (String argument : arguments) {
            String value = argument;
            for (Map.Entry<String, String> entry : placeholders.entrySet()) {
                value = value.replace("${" + entry.getKey() + "}", entry.getValue());
            }
            out.add(value);
        }
        return out;
    }

    /**
     * 启动器的占位符表。
     *
     * <p>这里给的是<b>确定的占位值</b>，不是"随便填一个"：干跑要能重复出同一条命令行，
     * 所以身份、目录一律写死成标记（{@code <gameDir>}、{@code <natives>}），不落真实路径。
     * 表里没有的键才会被记成「没人代」——那才是缺的东西。
     */
    private static Map<String, String> placeholders(JsonNode parent, JsonNode alias,
                                                    List<Path> classpath, List<Path> librariesRoots) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("classpath", String.join(java.io.File.pathSeparator,
                classpath.stream().map(Path::toString).toList()));
        values.put("classpath_separator", java.io.File.pathSeparator);
        values.put("library_directory", librariesRoots.isEmpty() ? "" : librariesRoots.get(0).toString());
        values.put("assets_index_name", alias.path("assetIndex").path("id")
                .asText(parent.path("assetIndex").path("id").asText("")));
        values.put("version_name", alias.path("id").asText(""));
        values.put("version_type", alias.path("type").asText("release"));
        values.put("game_directory", "<gameDir>");
        values.put("assets_root", "<assets>");
        values.put("natives_directory", "<natives>");
        values.put("auth_player_name", "Player");
        values.put("auth_uuid", "0".repeat(32));
        values.put("auth_access_token", "0");
        values.put("clientid", "");
        values.put("auth_xuid", "");
        values.put("user_properties", "{}");
        values.put("user_type", "legacy");
        values.put("launcher_name", "unimute-boot");
        values.put("launcher_version", dev.unimute.boot.CommandPlanner.LAUNCHER_VERSION);
        values.put("launcher_profiles_name", "unimute");
        values.put("resolution_width", "854");
        values.put("resolution_height", "480");
        return values;
    }

    /** 只看 JVM 参数里有没有把真入口交给我们：没有它 {@link dev.unimute.boot.UnimuteEntry} 不知道该起谁。 */
    public static boolean carriesBootstrapMain(List<String> jvmArguments) {
        return jvmArguments.stream()
                .anyMatch(argument -> argument.startsWith("-D" + dev.unimute.boot.UnimuteEntry.BOOTSTRAP_MAIN_PROPERTY + "="));
    }

    /** 别名 json 里的原版版本号。 */
    public static String inheritsFrom(JsonNode alias) {
        return alias.path("inheritsFrom").asText("");
    }

    /**
     * 干跑 quickplay 那条路径用的参数拼装：只往 game 参数尾部追加，不启动任何进程。
     *
     * <p>{@code --quickPlaySingleplayer} 走的是「主菜单 → 单人 → 进档」那条真实代码路径，
     * 只是把点击换成命令行。拼写是<b>驼峰</b>：1.20.1 的 {@code Main} 里选项名就叫
     * {@code quickPlaySingleplayer}，写成连字符形式不会报错，只在日志里留一行
     * {@code Completely ignored arguments} 然后照常进主菜单——那正是"看起来启动了却没进世界"。
     * 别名 json 里已经带了任何 {@code --quickplay*} 就拒绝——
     * 启动器的合并对参数不去重，两份会同时出现在命令行里，游戏读到哪一条取决于顺序。
     */
    public static List<String> withQuickplaySingleplayer(List<String> gameArguments, String levelName) {
        if (levelName.isBlank()) {
            throw dev.unimute.boot.BootRefusal.refuse(dev.unimute.boot.BootCode.USAGE,
                    "quickplay 的存档名不能为空");
        }
        for (String argument : gameArguments) {
            if (argument.toLowerCase().startsWith("--quickplay")) {
                throw dev.unimute.boot.BootRefusal.refuse(
                        dev.unimute.boot.BootCode.LAUNCHER_ALIAS_INCOMPLETE,
                        "别名 json 已经带了 " + argument + "；再追加一条会重复，启动器的合并不去重");
            }
        }
        List<String> merged = new ArrayList<>(gameArguments);
        merged.add("--quickPlaySingleplayer");
        merged.add(levelName);
        return merged;
    }

    /** 我们的类是不是真入口。 */
    public static boolean entryIsOurs(String mainClass) {
        return mainClass.startsWith("dev.unimute.");
    }
}
