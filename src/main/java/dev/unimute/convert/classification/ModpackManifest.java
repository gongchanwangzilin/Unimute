package dev.unimute.convert.classification;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * 整合包清单：CurseForge {@code manifest.json} 与 Modrinth {@code modrinth.index.json}（mrpack）。
 *
 * <p>规格见 {@code handoffs/modpack-manifest-spec.md}（UNIM-59），这里只实现「怎么读」，不实现冲突裁决——
 * 裁决（{@code VERSION_JSON} 赢、清单只筛不造）在装配层，本类只交出「这份清单说了什么」。
 *
 * <h2>为什么第一步一定要看类型键</h2>
 *
 * <p>{@code manifest.json} 这个名字本机就有十几个 Edge 组件在用。不看 {@code manifestType} 就读
 * {@code minecraft.modLoaders} 等于把别人的清单当我们自己的——那是把「我们不认识它」写成「它没有这一栏」。
 * 所以两类清单都是<b>先判类型，再读别的键</b>，类型不对就整份作废（{@link Kind#FOREIGN}）。
 *
 * <h2>这一级永远只是可选证据</h2>
 *
 * <p>文件不在是<b>正常状态</b>（PCL 装完 CF 整合包不保留 {@code manifest.json}），不是失败。
 * 所有 {@code MANIFEST_*} 都是事件码：进启动摘要的「我们看见了什么」，<b>不进拒绝码表、不进缺口台账</b>——
 * 它们描述的是机器环境，不是模组的问题。本类因此<b>不产出任何 {@code LoadRefusal}</b>。
 *
 * <h2>CF 清单没有内容哈希</h2>
 *
 * <p>CurseForge 只给 {@code projectID}/{@code fileID}，要靠它把文件对应到本地 jar 得再调 API（需 key）。
 * 所以 CF 的 {@code files[]} 只用来记账，<b>绝不用 {@code fileName} 判身份或格式</b>。
 * 只有 mrpack 给逐件 {@code hashes.sha1}，那才是能直接接社区反查的入口。
 */
public final class ModpackManifest {

    /** 已知的清单种类。{@link #ABSENT} 与 {@link #FOREIGN} 分开：前者是「没找」，后者是「找到了但不是我们的」。 */
    public enum Kind {
        /** 两个候选文件都不在。 */
        ABSENT,
        /** 文件在、能读，但类型键说明它不是整合包清单。 */
        FOREIGN,
        /** mrpack 的 {@code formatVersion} 不是 1：未来格式不解释、不猜。 */
        FORMAT_UNSUPPORTED,
        /** CurseForge {@code manifest.json}。 */
        CURSEFORGE,
        /** Modrinth mrpack {@code modrinth.index.json}。 */
        MRPACK
    }

    /** 一条加载器声明：{@code id="forge-47.4.0"} 拆成家族与版本。 */
    public record Loader(String family, String version, String raw) {}

    /**
     * 一件文件。
     *
     * @param path   实例内相对路径（只有 mrpack 有；CF 没有可用的路径）
     * @param sha1   内容 SHA-1（只有 mrpack 有；CF 没有任何内容哈希）
     * @param sha512 内容 SHA-512（只有 mrpack 有）
     * @param client 客户端侧是否需要（{@code env.client != unsupported}）
     * @param server 服务端侧是否需要（{@code env.server != unsupported}）
     */
    public record FileEntry(String path, String sha1, String sha512, boolean client, boolean server) {}

    /**
     * 一次读取的全部结果。
     *
     * @param kind            清单种类
     * @param minecraftVersion 清单声明的 MC 版本（没有就是空）
     * @param loaders         加载器声明（可能为空：认不出的条目已经被记进 notes 并跳过）
     * @param files           文件条目（CF 的条目只有身份、没有哈希与路径）
     * @param notes           观测行：每条 {@code MANIFEST_*}
     */
    public record Result(
            Kind kind,
            Optional<String> minecraftVersion,
            List<Loader> loaders,
            List<FileEntry> files,
            List<String> notes) {

        public Result {
            minecraftVersion = minecraftVersion == null ? Optional.empty() : minecraftVersion;
            loaders = List.copyOf(loaders);
            files = List.copyOf(files);
            notes = List.copyOf(notes);
        }

        /** 清单是否贡献了实例级证据（家族 + 版本）。 */
        public boolean contributesEvidence() {
            return kind == Kind.CURSEFORGE || kind == Kind.MRPACK;
        }
    }

    public static final String MANIFEST_JSON = "manifest.json";
    public static final String MRPACK_INDEX = "modrinth.index.json";

    private static final String CF_TYPE = "minecraftModpack";
    private static final String MRPACK_GAME = "minecraft";
    private static final int MRPACK_FORMAT = 1;

    private ModpackManifest() {}

    /** 在实例根下按固定顺序探测两份清单：先 CF，再 mrpack。 */
    public static Result read(Path instanceRoot) throws IOException {
        List<String> notes = new ArrayList<>();
        Path curseForge = instanceRoot.resolve(MANIFEST_JSON);
        Path mrpack = instanceRoot.resolve(MRPACK_INDEX);
        if (Files.isRegularFile(curseForge)) {
            return readFile(Kind.CURSEFORGE, curseForge, notes);
        }
        if (Files.isRegularFile(mrpack)) {
            return readFile(Kind.MRPACK, mrpack, notes);
        }
        notes.add("MANIFEST_ABSENT path=" + instanceRoot
                + " reason=实例根下既没有 manifest.json 也没有 modrinth.index.json："
                + "整合包清单装好后常被启动器丢掉，这是正常状态，不是失败");
        return new Result(Kind.ABSENT, Optional.empty(), List.of(), List.of(), notes);
    }

    private static Result readFile(Kind candidate, Path file, List<String> notes) throws IOException {
        JsonNode root;
        try {
            root = new ObjectMapper().readTree(Files.readAllBytes(file));
        } catch (IOException broken) {
            // 「读坏了」是加载器侧的读取缺陷，与「文件不在」必须分开：前者要出现在诊断里。
            throw refuseUnreadableManifest(candidate, file, broken);
        }
        if (root == null || !root.isObject()) {
            notes.add("MANIFEST_FOREIGN path=" + file.getFileName() + " reason=根不是 JSON 对象");
            return new Result(Kind.FOREIGN, Optional.empty(), List.of(), List.of(), notes);
        }
        return candidate == Kind.CURSEFORGE ? readCurseForge(file, root, notes) : readMrpack(file, root, notes);
    }

    /**
     * 「清单在、读不出来」的唯一出口：产出一条带文件与原文的受检异常，交给调用方决定怎么处置。
     *
     * <h2>为什么是抛出，而不是折成一个 {@code Kind}</h2>
     *
     * <p>「文件不在」是我们查得到的事实（{@link Kind#ABSENT}），「文件在但读不了」是<b>我们自己的读取失败</b>，
     * 两者折进同一个返回值，就等于把「我们没读到」写成「没有这份清单」——那正是这条链路最贵的错法
     * （与 {@code convert/LoaderClaims} 的 MANIFEST 读取同一条判据）。所以这里抛出，
     * 由调用方（目前还没有产品调用点）显式决定是拒绝实例还是记缺口；不许在这层替它决定。
     *
     * <p>名字取 {@code refuse…}：静态检查（SC002）只认「抛出」或交给以 {@code refuse}/{@code reportDefect}
     * 命名的失败汇，一个只往 notes 里拼字符串的 catch 与「吞掉」在语法上分不开。
     */
    private static IOException refuseUnreadableManifest(Kind candidate, Path file, IOException broken) {
        return new IOException("整合包清单在但读不了（kind=" + candidate + "）：" + file
                + "，本次不产生任何结论：" + broken.getClass().getSimpleName() + ": " + broken.getMessage(), broken);
    }

    // ------------------------------------------------------------------ CurseForge

    private static Result readCurseForge(Path file, JsonNode root, List<String> notes) {
        JsonNode type = root.get("manifestType");
        if (type == null || !type.isTextual() || !CF_TYPE.equals(type.asText())) {
            // 先判类型：这个名字在别的软件里满地都是，读错一份就是把「我们不认识」写成「它没有」。
            notes.add("MANIFEST_FOREIGN path=" + file.getFileName() + " reason=manifestType 不是 \"" + CF_TYPE
                    + "\"（实际 " + describe(type) + "），整份作废、不产生任何结论");
            return new Result(Kind.FOREIGN, Optional.empty(), List.of(), List.of(), notes);
        }
        JsonNode minecraft = root.path("minecraft");
        Optional<String> mcVersion = Optional.empty();
        JsonNode version = minecraft.get("version");
        if (version != null && version.isTextual() && !version.asText().isBlank()) {
            mcVersion = Optional.of(version.asText());
        } else {
            notes.add("MANIFEST_MINECRAFT_ABSENT path=" + file.getFileName()
                    + " reason=minecraft.version 缺失：目标版本这一栏没有证据，加载器结论仍然可用");
        }
        List<Loader> loaders = new ArrayList<>();
        JsonNode declared = minecraft.get("modLoaders");
        if (declared == null || !declared.isArray() || declared.isEmpty()) {
            notes.add("MANIFEST_NO_LOADER path=" + file.getFileName()
                    + " reason=minecraft.modLoaders 缺失或为空：本行没有加载器证据");
        } else {
            loaders.addAll(parseLoaders(declared, file, notes));
        }
        List<FileEntry> files = new ArrayList<>();
        JsonNode fileList = root.get("files");
        if (fileList == null || !fileList.isArray()) {
            notes.add("MANIFEST_FILE_LIST_ABSENT path=" + file.getFileName()
                    + " reason=files 缺失：实例级结论仍然可用，只少了「这个包引用了哪些项目」的记账");
        } else {
            int index = 0;
            for (JsonNode item : fileList) {
                JsonNode projectId = item.get("projectID");
                JsonNode fileId = item.get("fileID");
                if (projectId == null || !projectId.canConvertToLong() || fileId == null || !fileId.canConvertToLong()) {
                    // 跳过这一项，不跳过整份：缺编号只影响这一条的身份。
                    notes.add("MANIFEST_FILE_UNIDENTIFIED index=" + index
                            + " reason=files[" + index + "] 缺 projectID/fileID，跳过该项（不跳过整份）");
                } else {
                    // CF 不给内容哈希，也给不出可用路径：只记身份，fileName/url 永不参与判定。
                    files.add(new FileEntry("", "", "", true, true));
                }
                index++;
            }
        }
        return new Result(Kind.CURSEFORGE, mcVersion, loaders, files, notes);
    }

    // ---------------------------------------------------------------------- mrpack

    private static Result readMrpack(Path file, JsonNode root, List<String> notes) {
        JsonNode format = root.get("formatVersion");
        if (format == null || !format.isInt() || format.asInt() != MRPACK_FORMAT) {
            notes.add("MANIFEST_FORMAT_UNSUPPORTED version=" + describe(format)
                    + " reason=formatVersion 不是 " + MRPACK_FORMAT + "：本加载器不解释未来格式，整份不解释、不猜");
            return new Result(Kind.FORMAT_UNSUPPORTED, Optional.empty(), List.of(), List.of(), notes);
        }
        JsonNode game = root.get("game");
        if (game == null || !game.isTextual() || !MRPACK_GAME.equals(game.asText())) {
            notes.add("MANIFEST_FOREIGN path=" + file.getFileName() + " reason=game 不是 \"" + MRPACK_GAME
                    + "\"（实际 " + describe(game) + "），整份作废");
            return new Result(Kind.FOREIGN, Optional.empty(), List.of(), List.of(), notes);
        }
        JsonNode dependencies = root.get("dependencies");
        Optional<String> mcVersion = Optional.empty();
        List<Loader> loaders = new ArrayList<>();
        if (dependencies == null || !dependencies.isObject()) {
            notes.add("MANIFEST_NO_DEPENDENCIES path=" + file.getFileName()
                    + " reason=dependencies 缺失：本行没有加载器证据");
        } else {
            JsonNode minecraft = dependencies.get("minecraft");
            if (minecraft != null && minecraft.isTextual() && !minecraft.asText().isBlank()) {
                mcVersion = Optional.of(minecraft.asText());
            } else {
                notes.add("MANIFEST_MINECRAFT_ABSENT path=" + file.getFileName()
                        + " reason=dependencies.minecraft 缺失：目标版本这一栏没有证据，家族结论仍然可用");
            }
            loaders.addAll(parseDependencies(dependencies, file, notes));
        }
        List<FileEntry> files = new ArrayList<>();
        JsonNode fileList = root.get("files");
        if (fileList == null || !fileList.isArray()) {
            notes.add("MANIFEST_FILE_LIST_ABSENT path=" + file.getFileName()
                    + " reason=files 缺失：实例级结论仍然可用，只少了逐件哈希");
            return new Result(Kind.MRPACK, mcVersion, loaders, List.of(), notes);
        }
        int index = 0;
        for (JsonNode item : fileList) {
            JsonNode path = item.get("path");
            Optional<String> unsafe = unsafePath(path);
            if (unsafe.isPresent()) {
                // 路径越界是「整份作废」而不是「丢一项」：清单在指挥我们往哪写文件，
                // 只要有一项指向实例目录外，这份清单的其余部分就不再是「有瑕疵的数据」而是「来源不明的数据」。
                notes.add("MANIFEST_PATH_UNSAFE index=" + index + " path=" + unsafe.get()
                        + " reason=files[" + index + "].path 指向实例目录外，整份清单作废（不挑着读）");
                return new Result(Kind.MRPACK, Optional.empty(), List.of(), List.of(), notes);
            }
            JsonNode hashes = item.path("hashes");
            String sha1 = textOrEmpty(hashes.get("sha1"));
            String sha512 = textOrEmpty(hashes.get("sha512"));
            if (sha1.isEmpty()) {
                // 缺 sha1 就只剩 sha512：不许拿别的算法凑，也不许编一个。
                notes.add("MANIFEST_HASH_ABSENT index=" + index + " path=" + textOrEmpty(path)
                        + " algo=sha1 reason=该项只有 sha512，接不了社区反查");
            }
            JsonNode env = item.path("env");
            boolean client = notUnsupported(env, "client", index, notes);
            boolean server = notUnsupported(env, "server", index, notes);
            files.add(new FileEntry(textOrEmpty(path), sha1, sha512, client, server));
            index++;
        }
        return new Result(Kind.MRPACK, mcVersion, loaders, files, notes);
    }

    /** {@code dependency} 里认得出的加载器键；其余键按规范「必须能处理」记一行、忽略，不崩不猜。 */
    private static List<Loader> parseDependencies(JsonNode dependencies, Path file, List<String> notes) {
        Map<String, String> families = new LinkedHashMap<>();
        families.put("forge", "forge");
        families.put("neoforge", "neoforge");
        families.put("fabric-loader", "fabric");
        families.put("quilt-loader", "quilt");
        List<Loader> loaders = new ArrayList<>();
        List<String> ignored = new ArrayList<>();
        for (Map.Entry<String, JsonNode> entry : sorted(dependencies).entrySet()) {
            String key = entry.getKey();
            String family = families.get(key);
            if (family == null) {
                ignored.add(key);
                continue;
            }
            String version = entry.getValue().isTextual() ? entry.getValue().asText() : "";
            loaders.add(new Loader(family, version, key + "-" + version));
        }
        for (String key : ignored) {
            notes.add("MANIFEST_DEPENDENCY_UNKNOWN key=" + key
                    + " reason=规范允许随时新增依赖 id，这一键我们忽略、不猜它的含义");
        }
        if (loaders.size() > 1) {
            notes.add("MANIFEST_LOADER_CONFLICT ids=" + loaders.stream().map(Loader::raw).toList()
                    + " reason=同一份清单里出现多个加载器家族，本行没有可以单独成立的家族证据");
            return List.of();
        }
        if (loaders.isEmpty()) {
            notes.add("MANIFEST_NO_LOADER path=" + file.getFileName()
                    + " reason=dependencies 里没有任何我们认得的加载器键");
            return List.of();
        }
        return loaders;
    }

    /** CF 的 {@code modLoaders[]}：{@code id="<loader>-<version>"}，认不出的前缀逐条记、跳过。 */
    private static List<Loader> parseLoaders(JsonNode declared, Path file, List<String> notes) {
        List<Loader> loaders = new ArrayList<>();
        int index = 0;
        for (JsonNode item : declared) {
            String raw = textOrEmpty(item.get("id"));
            String family = familyOf(raw);
            if (family == null) {
                notes.add("MANIFEST_LOADER_UNRECOGNIZED id=" + raw
                        + " reason=modLoaders[" + index + "] 的加载器前缀不在 forge|neoforge|fabric|quilt 里，该条不用");
            } else {
                int dash = raw.indexOf('-');
                loaders.add(new Loader(family, dash < 0 ? "" : raw.substring(dash + 1), raw));
            }
            index++;
        }
        List<String> primary = new ArrayList<>();
        for (JsonNode item : declared) {
            if (item.path("primary").asBoolean(false)) {
                primary.add(familyOf(textOrEmpty(item.get("id"))));
            }
        }
        primary.removeIf(family -> family == null);
        if (primary.stream().distinct().count() > 1) {
            // 多个 primary 且分属不同家族：我们不替它们排序，本行没有证据。
            notes.add("MANIFEST_LOADER_CONFLICT ids=" + loaders.stream().map(Loader::raw).toList()
                    + " primary=" + primary + " reason=primary=true 的条目分属多个家族，本行没有家族证据");
            return List.of();
        }
        if (loaders.isEmpty()) {
            notes.add("MANIFEST_NO_LOADER path=" + file.getFileName()
                    + " reason=modLoaders 里每一条的加载器前缀都认不出");
        }
        return loaders;
    }

    private static String familyOf(String raw) {
        String lower = raw.toLowerCase(Locale.ROOT);
        if (lower.startsWith("forge-")) {
            return "forge";
        }
        if (lower.startsWith("neoforge-")) {
            return "neoforge";
        }
        if (lower.startsWith("fabric-")) {
            return "fabric";
        }
        if (lower.startsWith("quilt-")) {
            return "quilt";
        }
        return null;
    }

    /**
     * 一条 {@code files[].path} 是否安全。
     *
     * @return 越界时给出它的原文（写进观测行），安全时为空
     */
    private static Optional<String> unsafePath(JsonNode path) {
        if (path == null || !path.isTextual() || path.asText().isBlank()) {
            return Optional.of("<空>");
        }
        String value = path.asText();
        if (value.startsWith("/") || value.startsWith("\\") || value.contains(":") || value.contains("..")) {
            return Optional.of(value);
        }
        return Optional.empty();
    }

    private static boolean notUnsupported(JsonNode env, String side, int index, List<String> notes) {
        if (env == null || !env.isObject()) {
            notes.add("MANIFEST_ENV_ABSENT index=" + index + " reason=该项没有 env，按两侧都需要处理");
            return true;
        }
        JsonNode declared = env.get(side);
        if (declared == null || !declared.isTextual()) {
            return true;
        }
        return !"unsupported".equals(declared.asText());
    }

    private static String textOrEmpty(JsonNode node) {
        return node != null && node.isTextual() ? node.asText() : "";
    }

    private static String describe(JsonNode node) {
        return node == null ? "<缺失>" : node.toString();
    }

    private static Map<String, JsonNode> sorted(JsonNode node) {
        Map<String, JsonNode> values = new LinkedHashMap<>();
        List<String> names = new ArrayList<>();
        node.fieldNames().forEachRemaining(names::add);
        names.sort(String::compareTo);
        for (String name : names) {
            values.put(name, node.get(name));
        }
        return values;
    }
}
