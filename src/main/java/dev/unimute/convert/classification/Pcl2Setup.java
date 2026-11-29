package dev.unimute.convert.classification;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * PCL2 的 {@code PCL/Setup.ini}：<b>只用来证明「这是 PCL2 的实例」与在路径反推失败时给出游戏目录</b>。
 *
 * <h2>它<b>不</b>回答加载器身份</h2>
 *
 * <p>真实样例（用户贴出的自己的文件，原文照抄）：
 *
 * <pre>
 * Count:9
 * LastVersionCode:51
 * LaunchFolderSelect:$HuangyuRSCLIENT\.minecraft\
 * LaunchFolders:D:\Minecraft\xdms\.minecraft\
 * LaunchVersionSelect:555
 * LaunchArgumentIndie:4
 * </pre>
 *
 * <p>{@code LaunchVersionSelect} 是 PCL 内部的版本列表索引（{@code 555}），<b>不是版本 id</b>，
 * 拿它去映射版本等于猜，所以本类根本不解析它。加载器身份由 {@link VersionJsonLoader} 读
 * {@code versions/<id>/<id>.json} 得出。
 *
 * <p>{@code LaunchFolderSelect} 可能是 PCL 自己的变量（样例里就是 {@code $HuangyuRSCLIENT\...}），
 * 以 {@code $} 开头的值整条作废并留观测行——把变量名当路径去开目录，是最典型的「看着像证据」的假证据。
 */
public final class Pcl2Setup {

    /** 我们唯一使用的键。 */
    public static final String GAME_FOLDER_KEY = "LaunchFolderSelect";

    /** 只作诊断、<b>不参与判定</b>的键。 */
    private static final List<String> DIAGNOSTIC_ONLY = List.of("LaunchVersionSelect", "LaunchFolders", "LaunchArgumentIndie",
            "LaunchArgumentIndieV2", "LastMinecraftVersion");

    private Pcl2Setup() {}

    /**
     * 一次解析的结果。
     *
     * @param file         读到的 {@code Setup.ini}
     * @param entries      键 → 值（两种写法都归一成这一张表）
     * @param observations 必须出现在诊断输出里的行
     */
    public record Setup(Path file, Map<String, String> entries, List<String> observations) {

        public Setup {
            entries = Map.copyOf(entries);
            observations = List.copyOf(observations);
        }
    }

    /**
     * 在游戏根目录附近找 {@code PCL/Setup.ini}。
     *
     * <p>PCL2 把数据放在可执行文件旁边的 {@code PCL/} 里，游戏目录是同一层的 {@code .minecraft}，
     * 所以两个位置都要看：{@code <root>/PCL/Setup.ini} 与 {@code <root>/../PCL/Setup.ini}。
     */
    public static Optional<Path> setupFile(Path gameRoot) {
        Path inside = gameRoot.resolve("PCL").resolve("Setup.ini");
        if (Files.isRegularFile(inside)) {
            return Optional.of(inside);
        }
        Path parent = gameRoot.getParent();
        if (parent != null) {
            Path beside = parent.resolve("PCL").resolve("Setup.ini");
            if (Files.isRegularFile(beside)) {
                return Optional.of(beside);
            }
        }
        return Optional.empty();
    }

    /** 解析 {@code Setup.ini}；两条入口（本目录、上一层的 {@code PCL/}）都找不到时为空。 */
    public static Optional<Setup> read(Path gameRoot) throws IOException {
        return setupFile(gameRoot).map(file -> parse(file, readText(file)));
    }

    /**
     * {@code LaunchFolderSelect} 给出的游戏目录。
     *
     * <p>以 {@code $} 开头的是 PCL 变量名，不是路径：整条作废，由调用方降级。
     */
    public static Optional<Path> gameFolder(Setup setup) {
        String value = setup.entries().getOrDefault(GAME_FOLDER_KEY, "").trim();
        if (value.isEmpty()) {
            return Optional.empty();
        }
        if (value.startsWith("$")) {
            return Optional.empty();
        }
        if (value.indexOf('\u0000') >= 0
                || value.indexOf('*') >= 0
                || value.indexOf('?') >= 0
                || value.indexOf('"') >= 0
                || value.indexOf('<') >= 0
                || value.indexOf('>') >= 0
                || value.indexOf('|') >= 0) {
            return Optional.empty();
        }
        return Optional.of(Path.of(value).normalize());
    }

    /** 这条证据被作废的原因（只用于观测行）。 */
    public static List<String> observations(Setup setup) {
        List<String> lines = new ArrayList<>(setup.observations());
        String value = setup.entries().getOrDefault(GAME_FOLDER_KEY, "").trim();
        if (value.startsWith("$")) {
            lines.add("PCL2_SETUP_VARIABLE key=" + GAME_FOLDER_KEY + " value=" + value
                    + "：PCL 变量名不是路径，本条作废");
        }
        for (String key : DIAGNOSTIC_ONLY) {
            String diagnostic = setup.entries().get(key);
            if (diagnostic != null) {
                lines.add("PCL2_SETUP_DIAGNOSTIC key=" + key + " value=" + diagnostic + "（不参与判定）");
            }
        }
        return List.copyOf(lines);
    }

    private static String readText(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException broken) {
            throw new IllegalStateException("PCL2 的 Setup.ini 读不了：" + file, broken);
        }
    }

    /**
     * 两种写法都认：PCL 现版本写的是 {@code 键:值} 逐行文本（样例见类注释），历史版本出现过
     * {@code [段]} 段头 + {@code 键=值}。段头只被记进观测，不改变键名——我们只用顶层键。
     */
    public static Setup parse(Path file, String text) {
        Map<String, String> entries = new LinkedHashMap<>();
        List<String> observations = new ArrayList<>();
        String section = "";
        int lineNumber = 0;
        for (String raw : text.split("\n", -1)) {
            lineNumber++;
            String line = raw.strip();
            if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) {
                continue;
            }
            if (line.startsWith("[") && line.endsWith("]")) {
                section = line.substring(1, line.length() - 1).strip();
                continue;
            }
            int colon = line.indexOf(':');
            int equals = line.indexOf('=');
            int separator = colon >= 0 && (equals < 0 || colon < equals) ? colon : equals;
            if (separator <= 0) {
                observations.add("PCL_SETUP_UNRECOGNIZED line=" + lineNumber + " text=" + line);
                continue;
            }
            String key = line.substring(0, separator).strip();
            String value = line.substring(separator + 1);
            if (key.isEmpty()) {
                observations.add("PCL_SETUP_UNRECOGNIZED line=" + lineNumber + " text=" + line);
                continue;
            }
            entries.putIfAbsent(key, value);
            if (!section.isEmpty()) {
                observations.add("PCL_SETUP_SECTION section=" + section + " key=" + key + "（照顶层键读）");
            }
        }
        return new Setup(file, entries, observations);
    }
}
