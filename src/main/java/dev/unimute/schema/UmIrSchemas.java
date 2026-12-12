package dev.unimute.schema;

import com.fasterxml.jackson.databind.JsonNode;
import dev.unimute.failure.LedgerCodes;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 按 {@code umirVersion} 把一份 UMIR 文档送到对应版本的 schema 上。
 *
 * <p>为什么需要这一个入口：{@code docs/ir-spec-v2.md} 里写着「v1 文档必须继续被读」，
 * 而只要那句话只活在文档里，它就不是保证。分派器是这句话的执行器——**已登记集合内的版本**
 * 各自有归属，「不认识的版本」带码拒绝，而不是拿最像的那份 schema 去碰运气。
 *
 * <p>两种失败必须分开报，混起来就分不清「文档读不出来」与「版本我们不认」：
 *
 * <ul>
 *   <li><b>文档里取不到版本</b>：{@link IllegalArgumentException}——这不是运行时判决，是调用方给了坏输入；</li>
 *   <li><b>版本不在已知集合里</b>：{@link UnsupportedUmIrVersion}，带码
 *       {@link LedgerCodes#UMIR_VERSION_UNSUPPORTED}——这是我们的能力边界，必须能按码聚合。</li>
 * </ul>
 */
public final class UmIrSchemas {

    public static final String V1 = "1.0.0";
    public static final String V2 = "2.0.0";

    private static final Map<String, String> SCHEMA_FILES =
            Map.of(V1, "schema/umir-v1.schema.json", V2, "schema/umir-v2.schema.json");

    private UmIrSchemas() {}

    /** 已知版本集合；集合外一律拒绝，不给「最新版」这种语义。 */
    public static Set<String> knownVersions() {
        return SCHEMA_FILES.keySet();
    }

    /**
     * 文档里声明的版本。
     *
     * @throws IllegalArgumentException 字段缺失、不是字符串或为空——那是坏文档，不是「版本不认识」
     */
    public static String versionOf(JsonNode document) {
        if (document == null || !document.isObject()) {
            throw new IllegalArgumentException("UMIR 文档必须是 JSON 对象");
        }
        JsonNode version = document.get("umirVersion");
        if (version == null || !version.isTextual() || version.asText().isBlank()) {
            throw new IllegalArgumentException("UMIR 文档缺少可读的 umirVersion（必须是非空字符串），不猜它属于哪一版");
        }
        return version.asText();
    }

    /**
     * 这个版本归哪份 schema。
     *
     * @throws UnsupportedUmIrVersion 版本不在 {@link #knownVersions()} 里，带码拒绝
     */
    public static Path schemaFile(Path repositoryRoot, String umirVersion) {
        String file = SCHEMA_FILES.get(umirVersion);
        if (file == null) {
            throw new UnsupportedUmIrVersion(umirVersion, SCHEMA_FILES.keySet());
        }
        return repositoryRoot.resolve(file);
    }

    /**
     * 按文档自己声明的版本校验它。
     *
     * @return schema 的问题清单；空 = 通过
     */
    public static List<String> validate(Path repositoryRoot, JsonNode document) throws IOException {
        return JsonSchemaLite.validate(schemaFile(repositoryRoot, versionOf(document)), document);
    }

    /** 版本不在已知集合里：带码，按码聚合时与「文档读不出来」不会混成一个桶。 */
    public static final class UnsupportedUmIrVersion extends IllegalArgumentException {

        private final String version;

        UnsupportedUmIrVersion(String version, Set<String> known) {
            super("UMIR 版本不在已知集合里: " + version + "（认识: " + String.join(", ", new java.util.TreeSet<>(known))
                    + "）——不猜它属于哪一版，也不降级到最像的那份 schema");
            this.version = version;
        }

        /** 拒绝码；调用方按码聚合，不解析消息文本。 */
        public String code() {
            return LedgerCodes.UMIR_VERSION_UNSUPPORTED;
        }

        public String version() {
            return version;
        }
    }
}
