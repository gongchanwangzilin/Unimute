package dev.unimute.boot.launcher;

import com.fasterxml.jackson.core.util.DefaultIndenter;
import com.fasterxml.jackson.core.util.DefaultPrettyPrinter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.unimute.boot.BootCode;
import dev.unimute.boot.BootRefusal;
import dev.unimute.boot.UnimuteEntry;
import dev.unimute.schema.JsonSchemaLite;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 产出「我们版本」的启动器版本 json：一个 {@code inheritsFrom 1.20.1} 的别名，{@code mainClass} 换成
 * {@link UnimuteEntry}，其余只写<b>原版 1.20.1 没有的那部分</b>——Forge 的模块路径库、{@code -p} /
 * {@code --add-modules} 这类 JVM 参数、{@code --launchTarget forgeclient} 这类 game 参数。
 *
 * <p><b>为什么只写差集</b>：PCL2 读到 {@code inheritsFrom} 后把父版本 json 与子版本 json 合并（Newtonsoft
 * {@code JObject.Merge}），数组是<b>追加</b>语义。重复写父版本已有的库，PCL2 会按库名去重（保留高版本），代价只是噪声；
 * 重复写父版本已有的参数<b>没有任何去重</b>——{@code -cp}、{@code --username} 会在命令行里各出现两次。所以差集不是
 * 洁癖，是「合并后命令行仍然正确」的前提。
 *
 * <p><b>输入为什么是两份 json 而不是 {@link dev.unimute.boot.VersionManifest}</b>：解析后的模型不保留
 * 「这个库有没有 {@code downloads.artifact}」。安装器专用库（{@code ...:BINPATCH:x@lzma}）没有制品路径，
 * 写进别名后 PCL2 会把它当成需要下载的库，最终卡在 404。差集必须看得见原始字段，因此这里直接操作 json 树。
 *
 * <p><b>不写什么</b>：不写 {@code time} / {@code releaseTime}（确定性：输出不含时间戳；PCL2 只用
 * {@code releaseTime} 判断 2013 年前的老版本），不写 {@code jar}（别名的主 jar 由继承链给出，
 * 指向 1.20.1.jar 会让同一个 jar 又进 classpath 又进模块路径）。
 *
 * <p>本类只负责「结构正确且能被 {@link dev.unimute.boot.VersionManifest} 读回」的骨架；真实启动要 PCL2
 * 自己合并父版本，这里不声称已经在 PCL2 里跑通。
 */
public final class Pcl2VersionJson {

    /** 我们版本的默认 id，同时决定 {@code versions/<id>/<id>.json} 的文件名。 */
    public static final String DEFAULT_ID = "1.20.1-unimute";

    /** 我们入口所在的库坐标；PCL2 与 {@link dev.unimute.boot.VersionManifest} 都按这个坐标推 {@code libraries/} 下的路径。 */
    public static final String ENTRY_LIBRARY = "dev.unimute:unimute-boot:0.1.0";

    /** 入口 jar 相对 {@code libraries/} 的路径，与 {@link #ENTRY_LIBRARY} 的 maven 约定一致。 */
    public static final String ENTRY_LIBRARY_PATH = "dev/unimute/unimute-boot/0.1.0/unimute-boot-0.1.0.jar";

    /**
     * 加载器内部件的坐标前缀：这些 jar 只当参考数据（读描述符、读 API 签名），
     * <b>不进运行期 classpath</b>——那类类型由我们自己的垫片作答（唯一主导原则）。
     * 带进别名就等于「让 PCL2 用 Forge 的启动器起游戏」，那是缺陷不是兼容。
     */
    private static final List<String> LOADER_INTERNAL_PREFIXES = List.of(
            "cpw.mods:", "net.minecraftforge:", "org.spongepowered:", "de.oceanlabs.mcp:", "com.axolotl.");

    /** JVM 参数里一旦出现这些串，就是在指 loader 的模块路径或 loader 自己的属性。 */
    private static final List<String> LOADER_ARGUMENT_MARKERS = List.of(
            "bootstraplauncher", "securejarhandler", "fmlloader", "fmlcore",
            "cpw.mods", "net.minecraftforge", "org.spongepowered",
            "-DignoreList=", "-DmergeModules=");

    /** ASM 一族：构件之间直接构造彼此的类型，混版本比少一个构件更难查，所以按族一起排除。 */
    private static final String ASM_GROUP = "org.ow2.asm:";

    /** 入口 jar 依赖清单里那一行「已经打进去的库坐标」（逗号分隔）。 */
    static final String BUNDLED_KEY = "bundled";

    /** 带值的模块路径开关：连值一起去掉，否则 JVM 在解析模块路径时就失败。 */
    private static final List<String> MODULE_SWITCHES = List.of(
            "-p", "--module-path", "--add-modules", "--limit-modules");

    /**
     * 所有「开关 + 紧跟一个值」的参数：删值必须连开关一起删。
     *
     * <p>实测踩过一次：只按值里的 loader 名字删，于是 {@code --add-opens java.base/java.util.jar=cpw.mods.securejarhandler}
     * 的值被删掉、开关留在原地——**留下的是一个没有参数的 {@code --add-opens}，JVM 直接拒绝启动**，
     * 报错说「requires modules to be opened」，看起来跟我们毫无关系。开关与值是同一个参数，必须成对处理。
     */
    private static final List<String> VALUE_SWITCHES = List.of(
            "-p", "--module-path", "--add-modules", "--limit-modules",
            "--add-opens", "--add-exports", "--add-reads", "--patch-module");

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** 缩进用两个空格、换行固定 {@code \n}：同一份输入在 Windows 与 Linux 上落出同一串字节。 */
    private static final DefaultPrettyPrinter PRINTER = printer();

    private Pcl2VersionJson() {}

    /** 用默认 id 生成。 */
    public static ObjectNode create(JsonNode source, JsonNode base) {
        return create(source, base, DEFAULT_ID, List.of());
    }

    /** 不带我们自己的 JVM 参数的骨架。 */
    public static ObjectNode create(JsonNode source, JsonNode base, String id) {
        return create(source, base, id, List.of());
    }

    /**
     * 生成别名 json。
     *
     * @param source 被替换的那个版本 json（真实的 Forge / NeoForge 或启动器合并体），提供库与参数
     * @param base   父版本 json（原版 1.20.1），提供「哪些条目已经由继承链给出」
     * @param id     我们版本的 id，同时是建议的文件名
     * @param extraJvmArguments 追加到 {@code arguments.jvm} 尾部的参数（例如
     *        {@code -Dunimute.bootstrap.main=<原版 mainClass>} 与内存上限）
     * @throws BootRefusal 缺 id / assetIndex / javaVersion，或 id 不是安全的单段文件名
     */
    public static ObjectNode create(JsonNode source, JsonNode base, String id, List<String> extraJvmArguments) {
        return create(source, base, id, extraJvmArguments, List.of());
    }

    /**
     * 生成别名 json，并减掉<b>我们入口 jar 已经自带</b>的库。
     *
     * <p>判据（主导者 2026-11-29 裁定）：凡是我们入口 jar 自带的库，别名里一律不再列同坐标——
     * 而且按 {@code group:artifact} 比，不按完整坐标比：别名里是 {@code asm:9.9.1}、我们自带 {@code 9.11.1}，
     * 完整坐标不同，但 {@code -cp} 上同时出现两份同一个库才是要防的事（父版本在前，旧的那份先赢，
     * 而我们自己的代码是照新版本编的；典型表现是 {@code Unsupported class file major version} 或
     * {@code ClassNode} 字段不一致，报错指向某个模组，真因是我们自己带了两份）。
     *
     * @param bundledLibraries 入口 jar 已经打进去的库坐标（{@code unimute-boot-libs.properties} 的
     *        {@value #BUNDLED_KEY} 行，或 asm 三个键还原出来的坐标）；空列表表示不减
     */
    public static ObjectNode create(JsonNode source, JsonNode base, String id, List<String> extraJvmArguments,
                                    List<String> bundledLibraries) {
        requireSafeId(id);
        // 父版本的 id 只从父 json 里取，不在本类再写一份「1.20.1」之类的字面量：别名指向哪个原版版本
        // 是那份 json 的事实，两处各写一份就会出现「引用的是 A、生成为 B」。操作前提是那个父版本必须
        // 作为独立版本装在启动器里（PCL2 会检查它的 json 是否存在），这不是我们生成的产物。
        String baseId = base.path("id").asText("");
        if (baseId.isBlank()) {
            throw BootRefusal.refuse(BootCode.VERSION_JSON_INVALID, "父版本 json 缺 id，无法确定 inheritsFrom");
        }

        ObjectNode json = MAPPER.createObjectNode();
        json.put("id", id);
        json.put("inheritsFrom", baseId);
        json.put("type", "release");
        json.put("mainClass", UnimuteEntry.class.getName());

        String assetIndexId = firstNonBlank(
                source.path("assetIndex").path("id").asText(""),
                base.path("assetIndex").path("id").asText(""));
        if (assetIndexId.isBlank()) {
            throw BootRefusal.refuse(BootCode.VERSION_JSON_INVALID,
                    "assetIndex.id 既不在 " + source.path("id").asText("?") + " 也不在 " + baseId
                            + " 里；我们的解析器不做继承合并，读不回这份 json");
        }
        json.put("assets", assetIndexId);
        json.putObject("assetIndex").put("id", assetIndexId);

        JsonNode javaVersion = javaVersionOf(source, base);
        if (!javaVersion.path("majorVersion").isIntegralNumber()) {
            throw BootRefusal.refuse(BootCode.VERSION_JSON_INVALID,
                    "javaVersion.majorVersion 既不在源 json 也不在父版本 json 里");
        }
        ObjectNode java = json.putObject("javaVersion");
        String component = javaVersion.path("component").asText("");
        if (!component.isBlank()) {
            java.put("component", component);
        }
        java.put("majorVersion", javaVersion.path("majorVersion").asInt());

        json.set("libraries", libraries(source, base, bundledLibraries));
        ObjectNode arguments = json.putObject("arguments");
        arguments.set("jvm", deltaArguments(source.path("arguments").path("jvm"), base.path("arguments").path("jvm"),
                "arguments.jvm"));
        arguments.set("game", deltaArguments(source.path("arguments").path("game"), base.path("arguments").path("game"),
                "arguments.game"));
        ArrayNode jvm = (ArrayNode) arguments.get("jvm");
        stripLoaderModulePath(jvm);
        for (String argument : extraJvmArguments) {
            jvm.add(argument);
        }
        return json;
    }

    /** 写到 {@code versionDirectory/<id>.json}（目录不存在就建），返回写入的文件。 */
    public static Path write(Path versionDirectory, ObjectNode json, String id) throws IOException {
        requireSafeId(id);
        Files.createDirectories(versionDirectory);
        Path file = versionDirectory.resolve(id + ".json");
        Files.writeString(file, MAPPER.writer(PRINTER).writeValueAsString(json) + "\n",
                StandardCharsets.UTF_8);
        return file;
    }

    private static DefaultPrettyPrinter printer() {
        DefaultIndenter indenter = new DefaultIndenter("  ", "\n");
        DefaultPrettyPrinter printer = new DefaultPrettyPrinter();
        printer.indentObjectsWith(indenter);
        printer.indentArraysWith(indenter);
        return printer;
    }

    /**
     * 差集库：保留源 json 里父版本没有（按完整坐标比较，含版本号）的库，末尾追加我们的入口库。
     *
     * <p><b>三条过滤（2026-11-29 主导者裁定）</b>：
     * <ol>
     *   <li>源 json 自己标了 {@code include_in_classpath=false} 的条目不写——那是 Forge 自己也不放上
     *       classpath 的安装器/工具链（{@code fmlcore}、{@code forge:universal}、asm 9.2/9.6、jsr305、guava…）；</li>
     *   <li>{@link #LOADER_INTERNAL_PREFIXES} 开头的坐标不写——加载器内部件按唯一主导原则不进运行期 classpath，
     *       那类类型由我们自己的垫片作答（{@code cpw.mods.*}、{@code net.minecraftforge.*}、{@code org.spongepowered.*}）；</li>
     *   <li>非 jar 扩展名（{@code @lzma}、{@code @zip}）不写——安装器数据，写进去只会让启动器去下载一个不存在的文件。</li>
     * </ol>
     *
     * <p>第四条是「我们入口 jar 自带的库不再列」：{@code --bundled <入口 jar>} 读它包内的
     * {@code unimute-boot-libs.properties}，按 {@code group:artifact} 排除；ASM 一族整族排除，因为它的构件
     * 直接构造彼此的类型，混版本（别名里 9.9.1、我们自带 9.11.1）比缺一个构件更难查。{@code -cp} 上只会有一份 ASM。
     *
     * <p>按这四条，真实 {@code 1.20.1-47.4.28.json} 的 168 条声明会落成 26 条库（25 条差集 + 我们入口）：
     * 第三方普通库（{@code antlr4-runtime}、{@code night-config}、{@code typetools}、{@code jline}、
     * {@code nashorn}、别的平台的 lwjgl natives）留下，loader 内部件、安装器件与 ASM 全族被丢掉。
     * 冻结用例 {@code Pcl2VersionJsonTest} 里「{@code securejarhandler}/{@code bootstraplauncher} 必须在别名里」
     * 两条断言是旧口径，随这次改动由 {@code 主} 更新。
     */
    private static ArrayNode libraries(JsonNode source, JsonNode base, List<String> bundledLibraries) {
        Set<String> inherited = new LinkedHashSet<>();
        for (JsonNode library : base.path("libraries")) {
            inherited.add(library.path("name").asText(""));
        }
        Set<String> bundled = new LinkedHashSet<>();
        boolean bundledAsm = false;
        for (String coordinate : bundledLibraries) {
            String artifact = artifactOf(coordinate);
            bundled.add(artifact);
            bundledAsm = bundledAsm || artifact.startsWith(ASM_GROUP);
        }
        ArrayNode libraries = MAPPER.createArrayNode();
        for (JsonNode library : source.path("libraries")) {
            String name = library.path("name").asText("");
            if (name.isBlank()) {
                throw BootRefusal.refuse(BootCode.VERSION_JSON_INVALID, "源 json 里有缺 name 的库条目");
            }
            if (inherited.contains(name)) {
                continue;
            }
            if (!inClasspath(library)) {
                continue;
            }
            if (loaderInternal(name)) {
                continue;
            }
            if (bundled.contains(artifactOf(name))) {
                continue;
            }
            if (bundledAsm && name.startsWith(ASM_GROUP)) {
                continue;
            }
            if (!"jar".equals(extension(name))) {
                continue;
            }
            libraries.add(library.deepCopy());
        }
        ObjectNode entry = libraries.addObject();
        entry.put("name", ENTRY_LIBRARY);
        entry.putObject("downloads").putObject("artifact").put("path", ENTRY_LIBRARY_PATH);
        return libraries;
    }

    /**
     * 源 json 有没有把这条库放进 classpath。
     *
     * <p>读的是原始 json 布尔，不是布尔转出来的字符串：Jackson 的 {@code asText()} 给出 {@code "false"}，
     * 而 {@code String.valueOf(Boolean.FALSE)} 给出 {@code "False"}——两种写法比一次就会把
     * 「Forge 自己也不放上 classpath」的 35 条当成运行期库（实测过：同一份 json 因此多报 2 条「缺库」）。
     */
    private static boolean inClasspath(JsonNode library) {
        JsonNode declared = library.path("include_in_classpath");
        return !declared.isBoolean() || declared.booleanValue();
    }

    /** 加载器内部件：坐标前缀在名单里就不进运行期 classpath。 */
    private static boolean loaderInternal(String coordinate) {
        for (String prefix : LOADER_INTERNAL_PREFIXES) {
            if (coordinate.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    /** 库坐标的 {@code group:artifact} 部分：版本与 classifier 不参与比较（同一个库的两个版本不许同时出现）。 */
    static String artifactOf(String coordinate) {
        String body = coordinate.split("@")[0];
        String[] parts = body.split(":");
        return parts.length >= 2 ? parts[0] + ":" + parts[1] : body;
    }

    /**
     * 入口 jar 里已经带着的库坐标：读它包内的 {@code unimute-boot-libs.properties}。
     *
     * <p>新 jar 有 {@code bundled=} 一行（{@code scripts/entry-jar.sh} 写）；老 jar 只有 asm 三个键，
     * 那就按 maven 约定还原成 {@code org.ow2.asm:asm} 这一族——**不许「清单里没有那一行」变成「一个都不排除」**，
     * 那正是两份 ASM 同时在 classpath 上的成因。
     */
    static List<String> bundledFrom(Path entryJar) {
        java.util.Properties properties = new java.util.Properties();
        try (java.util.zip.ZipFile archive = new java.util.zip.ZipFile(entryJar.toFile())) {
            java.util.zip.ZipEntry entry = archive.getEntry("unimute-boot-libs.properties");
            if (entry == null) {
                throw BootRefusal.refuse(BootCode.USAGE,
                        "这个 jar 里没有 unimute-boot-libs.properties，读不出它自带哪些库: " + entryJar);
            }
            try (java.io.InputStream in = archive.getInputStream(entry)) {
                properties.load(in);
            }
        } catch (IOException unreadable) {
            throw new java.io.UncheckedIOException("读不了入口 jar 的依赖清单: " + entryJar, unreadable);
        }
        List<String> coordinates = new ArrayList<>();
        String declared = properties.getProperty(BUNDLED_KEY, "");
        if (!declared.isBlank()) {
            for (String coordinate : declared.split(",")) {
                String trimmed = coordinate.strip();
                if (!trimmed.isEmpty()) {
                    coordinates.add(trimmed);
                }
            }
            return List.copyOf(coordinates);
        }
        for (String key : List.of("asm.core", "asm.tree", "asm.analysis")) {
            String version = properties.getProperty(key, "");
            if (!version.isBlank()) {
                coordinates.add(asmCoordinate(key, version));
            }
        }
        return List.copyOf(coordinates);
    }

    /** 老 jar 的三个 asm 键 → 对应的 maven 坐标。 */
    private static String asmCoordinate(String key, String version) {
        return switch (key) {
            case "asm.core" -> "org.ow2.asm:asm:" + version;
            case "asm.tree" -> "org.ow2.asm:asm-tree:" + version;
            default -> "org.ow2.asm:asm-analysis:" + version;
        };
    }

    /**
     * 去掉指向 loader 模块路径的 JVM 参数。
     *
     * <p>库那边已按裁定把 {@code cpw.mods} / {@code net.minecraftforge} / {@code org.spongepowered} 拿掉了，
     * 但源 json 的 jvm 参数里还留着 {@code -p ${library_directory}/cpw/mods/bootstraplauncher/…}、
     * {@code --add-modules ALL-MODULE-PATH}、{@code -DignoreList=…}、{@code -DmergeModules=…}、
     * {@code --add-opens java.base/java.util.jar=cpw.mods.securejarhandler}。留着它们，JVM 在解析模块路径时
     * 直接失败：表现是「游戏没起来」，而报错里提的是一个跟我们无关的 jar。**库与参数必须一起走。**
     */
    private static void stripLoaderModulePath(ArrayNode jvm) {
        ArrayNode kept = MAPPER.createArrayNode();
        int index = 0;
        while (index < jvm.size()) {
            JsonNode argument = jvm.get(index);
            String text = argumentText(argument);
            if (VALUE_SWITCHES.contains(text) && index + 1 < jvm.size()) {
                JsonNode value = jvm.get(index + 1);
                String valueText = argumentText(value);
                boolean drop = MODULE_SWITCHES.contains(text) || namesLoader(valueText);
                if (!drop) {
                    kept.add(argument);
                    kept.add(value);
                }
                index += 2;
                continue;
            }
            if (!namesLoader(text)) {
                kept.add(argument);
            }
            index += 1;
        }
        jvm.removeAll();
        for (JsonNode argument : kept) {
            jvm.add(argument);
        }
    }

    /** 这条参数是不是在点名某个 loader 的 jar 或 loader 自己的属性。 */
    private static boolean namesLoader(String text) {
        for (String marker : LOADER_ARGUMENT_MARKERS) {
            if (text.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    /** 参数条目贡献的文本：字符串条目就是它自己，带 rules 的条目取它的 value。 */
    private static String argumentText(JsonNode argument) {
        if (argument.isTextual()) {
            return argument.asText();
        }
        JsonNode value = argument.path("value");
        return value.isTextual() ? value.asText() : value.toString();
    }

    /** 差集参数：父版本已有的条目不再写；顺序保持源 json 的顺序（classpath 与模块路径都依赖它）。 */
    private static ArrayNode deltaArguments(JsonNode source, JsonNode base, String where) {
        if (!source.isArray()) {
            throw BootRefusal.refuse(BootCode.VERSION_JSON_INVALID, where + " 不是数组，无法做差集");
        }
        Set<String> inherited = new LinkedHashSet<>();
        for (JsonNode argument : base) {
            inherited.add(canonical(argument));
        }
        ArrayNode arguments = MAPPER.createArrayNode();
        for (JsonNode argument : source) {
            if (!inherited.contains(canonical(argument))) {
                arguments.add(argument.deepCopy());
            }
        }
        return arguments;
    }

    /**
     * 参数条目的比较键：只看它贡献的实参序列，不看 rules。
     *
     * <p>同一串实参在父版本里已经出现过，就说明继承链会给出它；再写一份会让 PCL2 合并后的命令行里出现两次
     * （{@code --demo}、{@code -cp} 都没有去重机制）。rules 故意不参与比较：源 json 常在父版本同一条参数上
     * 多带一个 {@code "is_quick_play_realms": null} 之类的条件，键里带上 rules 就认不出「其实是同一条」。
     */
    private static String canonical(JsonNode argument) {
        if (argument.isTextual()) {
            return argument.asText();
        }
        JsonNode value = argument.path("value");
        StringBuilder key = new StringBuilder();
        if (value.isArray()) {
            value.forEach(element -> key.append(element.asText()).append('\u0000'));
        } else {
            key.append(value.asText());
        }
        if (key.isEmpty()) {
            key.append('\u0001').append(argument.path("rules"));
        }
        return key.toString();
    }

    private static JsonNode javaVersionOf(JsonNode source, JsonNode base) {
        JsonNode fromSource = source.path("javaVersion");
        return fromSource.path("majorVersion").isIntegralNumber() ? fromSource : base.path("javaVersion");
    }

    private static String extension(String coordinate) {
        int at = coordinate.indexOf('@');
        return at >= 0 ? coordinate.substring(at + 1) : "jar";
    }

    private static String firstNonBlank(String first, String second) {
        return first.isBlank() ? second : first;
    }

    /** id 会成为文件名：只允许单段，避免 {@code ../} 把 json 写到版本目录之外。 */
    private static void requireSafeId(String id) {
        if (id.isBlank() || id.contains("/") || id.contains("\\") || id.contains("..")) {
            throw BootRefusal.refuse(BootCode.USAGE, "版本 id 必须是单段文件名: \"" + id + "\"");
        }
    }

    /**
     * 命令行入口，把「真实源 json + 真实父版本 json」的差集落盘并打印计数。
     *
     * <pre>
     * java -cp &lt;classpath&gt; dev.unimute.boot.launcher.Pcl2VersionJson &lt;source.json&gt; &lt;base.json&gt; [--id id] [--out dir]
     * </pre>
     */
    public static void main(String[] args) throws IOException {
        if (args.length < 2) {
            throw BootRefusal.refuse(BootCode.USAGE,
                    "用法: Pcl2VersionJson <source.json> <base.json> [--id <id>] [--out <目录>] [--jvm-arg <参数> ...] [--bundled <入口 jar>]");
        }
        String id = DEFAULT_ID;
        Path out = Path.of(".");
        List<String> extraJvmArguments = new ArrayList<>();
        List<String> bundledLibraries = List.of();
        for (int index = 2; index < args.length; index += 2) {
            if (index + 1 >= args.length) {
                throw BootRefusal.refuse(BootCode.USAGE, "选项 " + args[index] + " 缺值");
            }
            switch (args[index]) {
                case "--id" -> id = args[index + 1];
                case "--out" -> out = Path.of(args[index + 1]);
                case "--jvm-arg" -> extraJvmArguments.add(args[index + 1]);
                case "--bundled" -> bundledLibraries = bundledFrom(Path.of(args[index + 1]));
                default -> throw BootRefusal.refuse(BootCode.USAGE, "不认识的选项 " + args[index]);
            }
        }
        ObjectNode json = create(JsonSchemaLite.readJson(Path.of(args[0])),
                JsonSchemaLite.readJson(Path.of(args[1])), id, extraJvmArguments, bundledLibraries);
        Path file = write(out.resolve(id), json, id);
        System.out.println("PCL2_VERSION_JSON id=" + id
                + " inheritsFrom=" + json.path("inheritsFrom").asText()
                + " mainClass=" + json.path("mainClass").asText());
        System.out.println("PCL2_VERSION_JSON file=" + file);
        System.out.println("PCL2_VERSION_JSON libraries=" + json.path("libraries").size()
                + " jvmArguments=" + json.path("arguments").path("jvm").size()
                + " gameArguments=" + json.path("arguments").path("game").size()
                + " bundledExcluded=" + bundledLibraries.size());
        for (String coordinate : bundledLibraries) {
            System.out.println("PCL2_VERSION_JSON bundled " + coordinate + " → " + artifactOf(coordinate));
        }
        for (JsonNode library : json.path("libraries")) {
            System.out.println("PCL2_VERSION_JSON library " + library.path("name").asText());
        }
        for (JsonNode argument : json.path("arguments").path("jvm")) {
            System.out.println("PCL2_VERSION_JSON jvm " + render(argument));
        }
        for (JsonNode argument : json.path("arguments").path("game")) {
            System.out.println("PCL2_VERSION_JSON game " + render(argument));
        }
    }

    private static String render(JsonNode argument) {
        if (argument.isTextual()) {
            return argument.asText();
        }
        JsonNode value = argument.path("value");
        return value.isArray() ? value.toString() : value.asText();
    }
}
