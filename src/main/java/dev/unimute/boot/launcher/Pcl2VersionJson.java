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

    /** 别名指向的原版版本。它必须作为独立版本装在启动器里，PCL2 会检查它的 json 是否存在。 */
    public static final String BASE_VERSION = "1.20.1";

    /** 我们入口所在的库坐标；PCL2 与 {@link dev.unimute.boot.VersionManifest} 都按这个坐标推 {@code libraries/} 下的路径。 */
    public static final String ENTRY_LIBRARY = "dev.unimute:unimute-boot:0.1.0";

    /** 入口 jar 相对 {@code libraries/} 的路径，与 {@link #ENTRY_LIBRARY} 的 maven 约定一致。 */
    public static final String ENTRY_LIBRARY_PATH = "dev/unimute/unimute-boot/0.1.0/unimute-boot-0.1.0.jar";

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
        requireSafeId(id);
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

        json.set("libraries", libraries(source, base));
        ObjectNode arguments = json.putObject("arguments");
        arguments.set("jvm", deltaArguments(source.path("arguments").path("jvm"), base.path("arguments").path("jvm"),
                "arguments.jvm"));
        arguments.set("game", deltaArguments(source.path("arguments").path("game"), base.path("arguments").path("game"),
                "arguments.game"));
        ArrayNode jvm = (ArrayNode) arguments.get("jvm");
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
        Files.writeString(file, MAPPER.writer(PRINTER).writeValueAsString(json) + "\n");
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
     * 差集库：保留源 json 里父版本没有（按完整坐标比较，含版本号）且<b>有制品</b>的库，末尾追加我们的入口库。
     *
     * <p>带 {@code @lzma} 这类非 jar 扩展名且没有 {@code downloads.artifact} 的条目是安装器数据，
     * 不是运行期库：写进去只会让启动器去下载一个不存在的文件。
     */
    private static ArrayNode libraries(JsonNode source, JsonNode base) {
        Set<String> inherited = new LinkedHashSet<>();
        for (JsonNode library : base.path("libraries")) {
            inherited.add(library.path("name").asText(""));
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
            if (!library.path("downloads").path("artifact").isObject() && !"jar".equals(extension(name))) {
                continue;
            }
            libraries.add(library.deepCopy());
        }
        ObjectNode entry = libraries.addObject();
        entry.put("name", ENTRY_LIBRARY);
        entry.putObject("downloads").putObject("artifact").put("path", ENTRY_LIBRARY_PATH);
        return libraries;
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
                    "用法: Pcl2VersionJson <source.json> <base.json> [--id <id>] [--out <目录>] [--jvm-arg <参数> ...]");
        }
        String id = DEFAULT_ID;
        Path out = Path.of(".");
        List<String> extraJvmArguments = new ArrayList<>();
        for (int index = 2; index < args.length; index += 2) {
            if (index + 1 >= args.length) {
                throw BootRefusal.refuse(BootCode.USAGE, "选项 " + args[index] + " 缺值");
            }
            switch (args[index]) {
                case "--id" -> id = args[index + 1];
                case "--out" -> out = Path.of(args[index + 1]);
                case "--jvm-arg" -> extraJvmArguments.add(args[index + 1]);
                default -> throw BootRefusal.refuse(BootCode.USAGE, "不认识的选项 " + args[index]);
            }
        }
        ObjectNode json = create(JsonSchemaLite.readJson(Path.of(args[0])),
                JsonSchemaLite.readJson(Path.of(args[1])), id, extraJvmArguments);
        Path file = write(out.resolve(id), json, id);
        System.out.println("PCL2_VERSION_JSON id=" + id
                + " inheritsFrom=" + json.path("inheritsFrom").asText()
                + " mainClass=" + json.path("mainClass").asText());
        System.out.println("PCL2_VERSION_JSON file=" + file);
        System.out.println("PCL2_VERSION_JSON libraries=" + json.path("libraries").size()
                + " jvmArguments=" + json.path("arguments").path("jvm").size()
                + " gameArguments=" + json.path("arguments").path("game").size());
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
