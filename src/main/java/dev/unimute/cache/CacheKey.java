package dev.unimute.cache;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * 一条加载缓存记录的键：<b>制品内容 sha256 + 转换器版本 + 映射版本</b> 三者的组合。
 *
 * <h2>为什么是这三个分量</h2>
 *
 * <p>缓存里放的是「这件制品在这套转换器与这套映射下的产物」。三者任何一个变了，产物都可能变：
 *
 * <ul>
 *   <li><b>制品 sha256</b>：内容身份。文件名、路径、mtime 在真实语料里已经误导过我们两次
 *       （改名、重打包、两个实例各放一份），只有内容哈希是稳定的；</li>
 *   <li><b>转换器版本</b>：我们自己的代码变了，同一份字节的产物就该不同。只按制品哈希做键，
 *       升级加载器之后会拿旧产物当新产物——那是「缓存把旧结果喂给新代码」的老路；</li>
 *   <li><b>映射版本</b>：映射表换了（哪怕只换了一个成员），投影结果也变。与转换器版本分开存，
 *       是因为两者的变更来源完全不同：一个是我们的代码，一个是我们的数据。</li>
 * </ul>
 *
 * <p><b>不用「最新版」语义</b>：不同键的记录各自独立存在（{@link #directoryName()} 不同），互不覆盖；
 * 同一个键重复写入是幂等的替换，不产生第二条记录。
 *
 * <p>键的三个分量只参与 {@link #directoryName()} 的哈希，<b>不拼进文件路径</b>：版本串里可能有
 * {@code /}、{@code :} 这类字符，拼路径等于把上层给的值当路径用。落盘用的是定长十六进制目录名
 * （键的 sha256），碰撞概率与内容哈希同阶。
 */
public record CacheKey(String artifactSha256, String converterVersion, String mappingVersion) {

    /** 缓存格式版本：能改变「键 → 目录名」或条目格式时才动它，动了之后旧目录不再被读到。 */
    public static final int FORMAT = 1;

    private static final int MAX_VERSION_LENGTH = 512;

    private static final String KEY_NAMESPACE = "unimute-load-cache/";

    public CacheKey {
        artifactSha256 = requireSha256(artifactSha256, "artifactSha256");
        converterVersion = requireVersion(converterVersion, "converterVersion");
        mappingVersion = requireVersion(mappingVersion, "mappingVersion");
    }

    /** 键的落盘目录名：三要素的 sha256（十六进制，定长）。 */
    public String directoryName() {
        return sha256Hex((KEY_NAMESPACE + FORMAT + "\n" + artifactSha256 + "\n"
                        + converterVersion + "\n" + mappingVersion)
                .getBytes(StandardCharsets.UTF_8));
    }

    /** 日志里的键形：三要素原样，用 {@code |} 分隔（只用于自述，不参与寻址）。 */
    public String describe() {
        return "artifact=" + artifactSha256 + " converter=" + converterVersion + " mappings=" + mappingVersion;
    }

    /** 制品哈希必须是 64 位小写十六进制：大写、短串、带 {@code sha256:} 前缀的一律不认，只留一种拼写。 */
    private static String requireSha256(String value, String field) {
        if (value == null || !value.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException(field + " 必须是 64 位小写十六进制 sha256，实际是「" + value + "」");
        }
        return value;
    }

    /**
     * 版本串：非空、长度受限、不含控制字符与换行。
     *
     * <p>它会被写进条目文件的一行里，所以要挡住换行；它不拼进路径，所以 {@code /} 与 {@code :} 允许。
     */
    private static String requireVersion(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " 不能为空：键缺一个分量就不是内容寻址了");
        }
        if (value.length() > MAX_VERSION_LENGTH) {
            throw new IllegalArgumentException(
                    field + " 长度 " + value.length() + " 超过上限 " + MAX_VERSION_LENGTH + "：" + value);
        }
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character < 0x20 || character == 0x7f) {
                throw new IllegalArgumentException(field + " 含控制字符 0x"
                        + Integer.toHexString(character) + "，无法写入条目文件：" + value);
            }
        }
        return value;
    }

    /** 内容寻址用的 sha256（十六进制）；宿主侧的条目名与键目录名都取它。 */
    public static String sha256Hex(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException absent) {
            throw new IllegalStateException("运行环境没有 SHA-256：无法给加载缓存做内容寻址", absent);
        }
    }
}
