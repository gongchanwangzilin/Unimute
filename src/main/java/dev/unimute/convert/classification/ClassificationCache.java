package dev.unimute.convert.classification;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.unimute.convert.LoaderClaims.Format;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * 社区缓存的本地一半：<b>键 = 制品 sha256（内容寻址，不用文件名）</b>，值 = 加载器 + 判定来源 + 我们看到的描述符清单。
 *
 * <h2>为什么键是内容不是名字</h2>
 *
 * <p>文件名在真实语料里已经两次误导过我们（{@code continuity-3.0.0+1.20.1.forge.jar} 实质化的是 Fabric 侧），
 * 而同一个文件被改名、被重新打包、被两个实例各放一份都是常态。内容哈希是唯一的稳定身份。
 *
 * <h2>上传规则（用户明令，写死在这里）</h2>
 *
 * <ol>
 *   <li><b>默认不上传</b>：没有用户显式同意，一个字节都不出本机；</li>
 *   <li><b>一次一问</b>，可以「本批都同意」，但必须是显式勾选；</li>
 *   <li><b>拒绝即终态</b>：不重试、不「下次再问」，拒绝写进本文件的 {@code uploadConsent}；</li>
 *   <li>上送内容<b>只含</b> sha256 与加载器分类，不含文件名、路径、jar 内容、时间戳与任何用户信息
 *       （见 {@link ClassificationExport}）。</li>
 * </ol>
 *
 * <h2>读不了与没有是两件事</h2>
 *
 * <p>{@link #read(Path)} 文件不在就返回空缓存（正常）；文件坏了会抛——缓存是我们自己写的文件，
 * 它坏了说明我们写过垃圾，那种事必须让人看见。装配点负责把它降级成「无缓存 + 一行观测」，
 * 不许因此拒绝任何模组。
 */
public final class ClassificationCache {

    public static final int SCHEMA = 1;

    /** 用户在界面上明确拒绝上传之后写入的值。 */
    public static final String CONSENT_DENIED = "denied";

    /** 用户明确勾选同意上传之后的写入值。 */
    public static final String CONSENT_GRANTED = "granted";

    /** 判定来源标签，和 {@code LoaderClaims} 写出的 {@code by} 是同一套词。 */
    public static final String BY_USER = "USER_CHOICE";

    private static final ObjectMapper JSON = new ObjectMapper();

    private final Map<String, Entry> entries = new TreeMap<>();
    private String uploadConsent = "";

    /**
     * 一条缓存记录。
     *
     * @param loader      加载器分类（{@link Format#name()}）
     * @param by          这个结论从哪来：{@code LAUNCHER} / {@code EVIDENCE} / {@code USER_CHOICE} / {@code TIE} / {@code COMMUNITY}
     * @param level       证据级（{@code E0}..{@code E3}），判不了时为空串
     * @param descriptors 我们看到的描述符条目名
     */
    public record Entry(String loader, String by, String level, List<String> descriptors) {

        public Entry {
            descriptors = List.copyOf(descriptors);
        }

        public boolean fromUser() {
            return BY_USER.equals(by);
        }
    }

    /** 空缓存。 */
    public static ClassificationCache empty() {
        return new ClassificationCache();
    }

    /** 设计指定的本地文件位置。 */
    public static Path defaultFile() {
        return Path.of(System.getProperty("user.home"), ".capy", "work", "unimute-classifications.json");
    }

    /** 读本地缓存；文件不在就是空缓存（不是失败）。 */
    public static ClassificationCache read(Path file) throws IOException {
        ClassificationCache cache = new ClassificationCache();
        if (!Files.isRegularFile(file)) {
            return cache;
        }
        JsonNode root = JSON.readTree(file.toFile());
        if (root.path("schema").asInt(0) != SCHEMA) {
            throw new IllegalStateException("分类缓存版本不对：" + file + " schema=" + root.path("schema").asText(""));
        }
        cache.uploadConsent = root.path("uploadConsent").asText("");
        JsonNode stored = root.path("entries");
        stored.fieldNames().forEachRemaining(sha -> {
            JsonNode entry = stored.path(sha);
            String loader = entry.path("loader").asText("");
            if (!loader.isEmpty()) {
                List<String> descriptors = new ArrayList<>();
                entry.path("descriptors").forEach(node -> descriptors.add(node.asText()));
                cache.entries.put(
                        sha,
                        new Entry(loader, entry.path("by").asText(""), entry.path("level").asText(""), descriptors));
            }
        });
        return cache;
    }

    /** 写回本地缓存；键按 sha 排序，输出确定性。 */
    public void write(Path file) throws IOException {
        ObjectNode root = JSON.createObjectNode();
        root.put("schema", SCHEMA);
        root.put("uploadConsent", uploadConsent);
        ObjectNode stored = root.putObject("entries");
        for (Map.Entry<String, Entry> entry : entries.entrySet()) {
            ObjectNode node = stored.putObject(entry.getKey());
            node.put("loader", entry.getValue().loader());
            node.put("by", entry.getValue().by());
            node.put("level", entry.getValue().level());
            var descriptors = node.putArray("descriptors");
            entry.getValue().descriptors().forEach(descriptors::add);
        }
        Path parent = file.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Files.writeString(file, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(root) + "\n");
    }

    /** 查一件制品。查不到 = 没有记录，不是「判不了」。 */
    public Optional<Entry> lookup(String sha256) {
        return Optional.ofNullable(entries.get(sha256));
    }

    /**
     * 记一次判定。<b>用户的选择不会被后来的自动判定覆盖</b>：玩家的答案比我们的推断权威，
     * 除非玩家自己再答一次（那一次也走这里、也是 {@code USER_CHOICE}）。
     */
    public void record(String sha256, Format loader, String by, String level, List<String> descriptors) {
        Entry existing = entries.get(sha256);
        if (existing != null && existing.fromUser() && !BY_USER.equals(by)) {
            return;
        }
        entries.put(sha256, new Entry(loader.name(), by, level, descriptors));
    }

    /** 上传是否已被用户明确同意。默认、未表态、拒绝都为假。 */
    public boolean uploadAllowed() {
        return CONSENT_GRANTED.equals(uploadConsent);
    }

    /** 用户明确拒绝：之后任何路径都不再问、不再试。 */
    public void denyUpload() {
        uploadConsent = CONSENT_DENIED;
    }

    /** 用户明确勾选同意（一次一问里的那一次勾选）。 */
    public void grantUpload() {
        uploadConsent = CONSENT_GRANTED;
    }

    public String uploadConsent() {
        return uploadConsent;
    }

    /** 导出用：sha → loader，只这两项。 */
    Map<String, String> loadersBySha() {
        Map<String, String> loaders = new LinkedHashMap<>();
        entries.forEach((sha, entry) -> loaders.put(sha, entry.loader()));
        return loaders;
    }

    public int size() {
        return entries.size();
    }
}
