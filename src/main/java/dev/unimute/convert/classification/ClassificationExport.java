package dev.unimute.convert.classification;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 把本地缓存导出成<b>可以提交给公共表</b>的形状——用户自己决定要不要提。
 *
 * <h2>只导出两项</h2>
 *
 * <p>{@code sha256} 与加载器分类。不含文件名、不含路径、不含 jar 内容、不含时间戳、不含任何用户信息。
 * 时间戳也要去掉：它能反推「这台机器什么时候装了这批模组」，那是用户信息。
 *
 * <h2>不做的事</h2>
 *
 * <ul>
 *   <li>不内建任何 token、URL 或上传实现——不自动 push，也不假装有网络能力；</li>
 *   <li>没有用户显式同意时连导出都只写到用户指定的路径上，不碰任何远端；</li>
 *   <li>下载公共表只作参考：与本地字节证据冲突时以字节证据为准，并记录冲突行。</li>
 * </ul>
 */
public final class ClassificationExport {

    public static final String GENERATOR = "unimute-classification/1";

    private static final ObjectMapper JSON = new ObjectMapper();

    private ClassificationExport() {}

    /**
     * 导出内容。
     *
     * @throws IllegalStateException 用户没有明确同意上传时——不产生任何可上传的字节
     * @throws IOException 序列化失败（实际不可达：内容是纯字符串与哈希）
     */
    public static String toJson(ClassificationCache cache) throws IOException {
        if (!cache.uploadAllowed()) {
            throw new IllegalStateException(
                    "用户没有同意上传分类（当前 uploadConsent=" + cache.uploadConsent() + "），不生成可上传内容");
        }
        ObjectNode root = JSON.createObjectNode();
        root.put("schema", ClassificationCache.SCHEMA);
        root.put("generator", GENERATOR);
        ObjectNode entries = root.putObject("entries");
        cache.loadersBySha().forEach(entries::put);
        return JSON.writerWithDefaultPrettyPrinter().writeValueAsString(root) + "\n";
    }

    /** 写到用户指定的文件。调用方负责先把同意状态确认好。 */
    public static void write(ClassificationCache cache, Path target) throws IOException {
        String content = toJson(cache);
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Files.writeString(target, content);
    }
}
