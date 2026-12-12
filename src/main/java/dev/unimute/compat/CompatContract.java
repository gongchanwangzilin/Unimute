package dev.unimute.compat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 版本契约（{@code contracts/compat.json}）：五项各自带一个可复算的 sha256。
 *
 * <p><b>谁读它</b>：IDE 用它判「这个 jar 太旧/太新」；启动器的 {@code --version} 也从这里读三项
 * （{@code loader} / {@code umir} / {@code cli}），字段名一旦定下就是接口。
 *
 * <p><b>怎么算</b>：一个条目的 sha256 = 对 {@code "unimute-compat/1\n"} 之后，
 * 按 {@code sources} 顺序逐条写入 {@code 相对路径 \n 字节数 \n 文件字节 \n} 再取 SHA-256。
 * 路径用 {@code /} 分隔，**不含绝对路径、不含时间戳**——同一棵树在任何机器上算出同一个值。
 *
 * <p><b>怎么用</b>：{@code verify} 从当前树重算五项并与清单比对，不一致就逐条报 drift；
 * {@code write} 就地重算（把 {@code version} 也按源码重新取一次）。改内容不 bump 版本 → verify 报 drift。
 */
public final class CompatContract {

    public static final String SCHEMA = "unimute-compat/1";
    public static final Path FILE = Path.of("contracts", "compat.json");

    /** --version 输出与 IDE 判定都只认这五个 id。 */
    public static final List<String> IDS = List.of("loader", "umir", "cli", "exitCodes", "tsvColumns");

    private static final ObjectMapper JSON = new ObjectMapper();

    private CompatContract() {}

    /** 一项版本契约。{@code sources} 是定义它的文件（相对仓库根，{@code /} 分隔）。 */
    public record Item(String id, String version, List<String> sources, String sha256) {
        public Item {
            sources = List.copyOf(sources);
        }
    }

    /** 读清单；缺文件或 schema 不认就抛（IDE 侧不可能在「没有契约」的情况下判版本）。 */
    public static List<Item> load(Path repoRoot) throws IOException {
        return parse(JSON.readTree(repoRoot.resolve(FILE).toFile()));
    }

    static List<Item> parse(JsonNode root) {
        if (!SCHEMA.equals(root.path("schema").asText(""))) {
            throw new IllegalArgumentException("contracts/compat.json 的 schema 不是 " + SCHEMA);
        }
        List<Item> items = new ArrayList<>();
        for (JsonNode node : root.path("items")) {
            List<String> sources = new ArrayList<>();
            node.path("sources").forEach(source -> sources.add(source.asText()));
            items.add(new Item(node.path("id").asText(""), node.path("version").asText(""),
                    sources, node.path("sha256").asText("")));
        }
        List<String> seen = new ArrayList<>();
        for (Item item : items) {
            seen.add(item.id());
        }
        if (!seen.equals(IDS)) {
            throw new IllegalArgumentException("compat.json 的条目必须是 " + IDS + "，读到的是 " + seen);
        }
        return List.copyOf(items);
    }

    /** 一个条目的 sha256（按 javadoc 里的规范）。 */
    public static String digest(Path repoRoot, List<String> sources) throws IOException {
        MessageDigest digest = sha256();
        digest.update((SCHEMA + "\n").getBytes(StandardCharsets.UTF_8));
        for (String source : sources) {
            byte[] bytes = Files.readAllBytes(repoRoot.resolve(source));
            digest.update(source.getBytes(StandardCharsets.UTF_8));
            digest.update("\n".getBytes(StandardCharsets.UTF_8));
            digest.update(Integer.toString(bytes.length).getBytes(StandardCharsets.UTF_8));
            digest.update("\n".getBytes(StandardCharsets.UTF_8));
            digest.update(bytes);
            digest.update("\n".getBytes(StandardCharsets.UTF_8));
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    /** 从当前树重算并比对；返回 drift 行（空 = 与清单一致）。 */
    public static List<String> verify(Path repoRoot) throws IOException {
        return verifyItems(load(repoRoot), repoRoot);
    }

    static List<String> verifyItems(List<Item> items, Path repoRoot) throws IOException {
        List<String> problems = new ArrayList<>();
        for (Item item : items) {
            String actual = digest(repoRoot, item.sources());
            if (!actual.equals(item.sha256())) {
                problems.add("drift id=" + item.id() + " version=" + item.version()
                        + " declaredSha=" + item.sha256() + " actualSha=" + actual
                        + " sources=" + item.sources());
                continue;
            }
            String derived = derivedVersion(repoRoot, item.id());
            if (!derived.isEmpty() && !derived.equals(item.version())) {
                problems.add("drift id=" + item.id() + " declaredVersion=" + item.version()
                        + " sourceVersion=" + derived);
            }
        }
        return List.copyOf(problems);
    }

    /** 能从源码取出版本的三项就取，取不到返回空串（其余两项只有手写整数）。 */
    static String derivedVersion(Path repoRoot, String id) throws IOException {
        return switch (id) {
            case "loader" -> firstMatch(repoRoot.resolve("build.gradle"), "version = '([^']+)'");
            case "umir" -> firstMatch(repoRoot.resolve("src/main/java/dev/unimute/ir/UmIr.java"),
                    "String VERSION = \"([^\"]+)\"");
            default -> "";
        };
    }

    private static String firstMatch(Path file, String regex) throws IOException {
        if (!Files.isRegularFile(file)) {
            return "";
        }
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile(regex)
                .matcher(Files.readString(file, StandardCharsets.UTF_8));
        return matcher.find() ? matcher.group(1) : "";
    }

    /** 就地重算：digest 全部重取，可推导的 version 也重取（不可推导的整数保持原值）。 */
    public static void write(Path repoRoot) throws IOException {
        List<Item> items = load(repoRoot);
        ObjectNode root = JSON.createObjectNode();
        root.put("schema", SCHEMA);
        root.put("note", JSON.readTree(repoRoot.resolve(FILE).toFile()).path("note").asText(""));
        ArrayNode array = root.putArray("items");
        for (Item item : items) {
            String derived = derivedVersion(repoRoot, item.id());
            ObjectNode node = array.addObject();
            node.put("id", item.id());
            node.put("version", derived.isEmpty() ? item.version() : derived);
            ArrayNode sources = node.putArray("sources");
            item.sources().forEach(sources::add);
            node.put("sha256", digest(repoRoot, item.sources()));
        }
        Files.writeString(repoRoot.resolve(FILE),
                JSON.writerWithDefaultPrettyPrinter().writeValueAsString(root) + "\n", StandardCharsets.UTF_8);
    }

    /** CLI：{@code --check} / {@code --write} / {@code --fields}（供启动器 --version 读）。 */
    public static void main(String[] args) throws IOException {
        Path repoRoot = Path.of("").toAbsolutePath();
        PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        String mode = args.length == 0 ? "--check" : args[0];
        switch (mode) {
            case "--check" -> {
                List<String> problems = verify(repoRoot);
                if (problems.isEmpty()) {
                    out.println("COMPAT ok items=" + IDS.size());
                    return;
                }
                out.println("COMPAT drift=" + problems.size());
                problems.forEach(out::println);
                System.exit(1);
            }
            case "--write" -> {
                write(repoRoot);
                out.println("COMPAT written " + FILE);
            }
            case "--fields" -> {
                Map<String, String> fields = new LinkedHashMap<>();
                load(repoRoot).forEach(item -> fields.put(item.id(), item.version()));
                fields.forEach((id, version) -> out.println(id + "=" + version));
            }
            default -> {
                out.println("usage: --check | --write | --fields");
                System.exit(2);
            }
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException absent) {
            throw new IllegalStateException("运行环境没有 SHA-256", absent);
        }
    }
}
