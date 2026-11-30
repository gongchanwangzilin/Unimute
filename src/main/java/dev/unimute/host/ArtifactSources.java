package dev.unimute.host;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * \u4e00\u4ef6\u5236\u54c1\u7684**\u53ef\u8bfb\u6e90**\uff1a\u9876\u5c42 jar\uff0c\u4ee5\u53ca\u987a {@code !/} \u4e0b\u94bb\u7684\u5d4c\u5957\u5c42\u3002
 *
 * <h2>\u4e3a\u4ec0\u4e48\u9700\u8981\u5b83</h2>
 *
 * <p>\u8f6c\u6362\u5c42\u7ed9\u5d4c\u5957\u5236\u54c1\u53d1\u7684\u662f**\u590d\u5408\u540d**\uff1a{@code create-…jar!/META-INF/jarjar/Ponder-Forge-…jar}\u3002
 * \u8fd9\u662f L2 \u6709\u610f\u7684\u8bbe\u8ba1\uff08\u8bc1\u636e\u4e0e\u62d2\u7edd\u8bb0\u5f55\u8981\u6307\u5f97\u51c6\uff09\uff0c\u800c\u5bbf\u4e3b\u4fa7\u56db\u5904\u90fd\u62ff
 * {@code Map<String, Path>} \u76f4\u63a5 {@code get(fileName)}\uff0c\u4e8e\u662f**\u6bcf\u4e00\u79cd\u5408\u6cd5\u7684 JiJ \u5d4c\u5957\u5236\u54c1\u90fd\u67e5\u4e0d\u5230\u8def\u5f84**\u2014\u2014
 * \u771f\u5b9e\u4e8b\u6545\uff1aCreate \u7684 {@code Ponder} \u8ba9\u6574\u6b21\u542f\u52a8\u88ab {@code INTERNAL_DEFECT} \u62d2\u6389\uff0c\u800c\u90a3\u4e0d\u662f\u6a21\u7ec4\u5199\u9519\u3002
 *
 * <p>\u6240\u4ee5\u8fd9\u91cc\u53ea\u505a\u4e00\u4ef6\u4e8b\uff1a**\u7ed9\u5b9a\u590d\u5408\u540d\uff0c\u80fd\u8bfb\u51fa\u5b83\u91cc\u7684\u6761\u76ee**\u3002\u5d4c\u5957\u5c42\u9012\u5f52\uff08JiJ \u91cc\u8fd8\u80fd\u518d\u5957\uff09\uff0c
 * \u5206\u9694\u5c31\u7528\u73b0\u6210\u7684 {@code !/}\uff0c\u4e0d\u53e6\u53d1\u660e\u4e00\u79cd\u3002\u8bfb\u4e0d\u51fa\u6765\u65f6\u8fd4\u56de\u7a7a\uff0c\u7531\u8c03\u7528\u65b9\u8bb0\u7f3a\u53e3\u2014\u2014
 * \u300c\u6211\u4eec\u6ca1\u5b9e\u73b0\u5d4c\u5957\u8bfb\u53d6\u300d\u4e0d\u8be5\u5347\u7ea7\u6210\u300c\u52a0\u8f7d\u5668\u81ea\u8eab\u7f3a\u9677\u300d\u5e76\u7ec8\u6b62\u5168\u90e8\u52a0\u8f7d\u3002
 */
final class ArtifactSources {

    /** L2 \u53d1\u7684\u590d\u5408\u540d\u91cc\u7684\u5d4c\u5957\u5206\u9694\u7b26\uff08\u4e0e {@code convert/SourceJar} \u540c\u4e00\u4e2a\uff09\u3002 */
    static final String NESTED_SEPARATOR = "!/";

    /** \u5d4c\u5957\u5c42\u6570\u4e0a\u9650\uff1a\u9632\u6b62\u6076\u610f\u5236\u54c1\u7528\u5d4c\u5957\u5957\u5d4c\u5957\u628a\u8bfb\u53d6\u53d8\u6210\u65e0\u9650\u5faa\u73af\u3002 */
    private static final int MAX_DEPTH = 4;

    private static final String CLASS_SUFFIX = ".class";

    private static final String JAR_SUFFIX = ".jar";

    private ArtifactSources() {}

    /** \u590d\u5408\u540d\u91cc\u7684\u9876\u5c42\u6587\u4ef6\u540d\uff1a{@code a.jar!/b.jar} \u2192 {@code a.jar}\u3002 */
    static String outerFileName(String artifactName) {
        int cut = artifactName.indexOf(NESTED_SEPARATOR);
        return cut < 0 ? artifactName : artifactName.substring(0, cut);
    }

    /** \u9876\u5c42 jar \u7684\u8def\u5f84\uff1b\u67e5\u4e0d\u5230\u8fd4\u56de\u7a7a\uff08\u7531\u8c03\u7528\u65b9\u8bb0\u7f3a\u53e3\uff0c\u4e0d\u629b\uff09\u3002 */
    static Optional<Path> outerPath(Map<String, Path> jarsByFileName, String artifactName) {
        return Optional.ofNullable(jarsByFileName.get(outerFileName(artifactName)));
    }

    /**
     * \u89e3\u6790\u4e00\u4ef6\u5236\u54c1\uff08\u542b\u5d4c\u5957\u5c42\uff09\u3002
     *
     * @param jarsByFileName \u9876\u5c42\u6587\u4ef6\u540d \u2192 \u8def\u5f84
     * @param artifactName UMIR \u58f0\u660e\u7684\u5236\u54c1\u540d\uff08\u53ef\u80fd\u662f\u590d\u5408\u540d\uff09
     * @return \u53ef\u8bfb\u6e90\uff1b\u9876\u5c42 jar \u4e0d\u5728\u3001\u6216\u5d4c\u5957\u5c42\u8bfb\u4e0d\u51fa\u6765\u65f6\u4e3a\u7a7a
     */
    /**
     * 读不出来时的唯一出口：**打一行带码的缺口再返回空**，绝不静默。
     *
     * <p>为什么不能只 {@code return Optional.empty()}：那条守卫会让
     * 「我们拿不到这件的字节」在日志里一个字都不出现，
     * 而那个形态与「这件制品里本来就没有声明」长得一模一样。
     *
     * @param artifactName UMIR 声明的制品名（可能是 {@code a.jar!/b.jar} 复合名）
     * @param detail 具体是哪一层、为什么读不出来
     */
    private static Optional<Source> requirePresent(String artifactName, String detail) {
        System.out.println(InjectionWiring.ARTIFACT_UNRESOLVED + " artifact=" + artifactName + "：" + detail);
        return Optional.empty();
    }

    static Optional<Source> resolve(Map<String, Path> jarsByFileName, String artifactName) {
        Optional<Path> outer = outerPath(jarsByFileName, artifactName);
        boolean scanned = false;
        if (outer.isEmpty()) {
            // 复合名里的外层 jar 不在表里时按条目反查：JiJ 的内层 jar 一定躺在某个外层 jar 的
            // META-INF/jars/ 或 META-INF/jarjar/ 下，这两个前缀是整个生态的两种写法，都要扫。
            outer = findOuterContaining(jarsByFileName, artifactName, artifactName);
            scanned = outer.isPresent();
        }
        if (outer.isEmpty()) {
            return requirePresent(artifactName, "顶层 jar 不在路径表里（按文件名与 META-INF/jars|jarjar 两种前缀各扫过一遍）");
        }
        byte[] jar;
        try {
            jar = Files.readAllBytes(outer.get());
        } catch (IOException unreadable) {
            return requirePresent(artifactName, "顶层 jar 读不出来: " + unreadable.getMessage());
        }
        if (scanned) {
            // 自证行：这一件的路径是**扫出来的**，不是调用方给的。没有这一行时「嵌套件能读」与
            // 「调用方偷偷补了表」在日志里分不开，而后者正是我们要消掉的形态。
            System.out.println("nested-outer-resolved artifact=" + artifactName
                    + " outer=" + outer.get().getFileName());
        }
        List<byte[]> layers = new ArrayList<>();
        layers.add(jar);
        String rest = artifactName.substring(outerFileName(artifactName).length());
        while (rest.startsWith(NESTED_SEPARATOR)) {
            rest = rest.substring(NESTED_SEPARATOR.length());
            int cut = rest.indexOf(NESTED_SEPARATOR);
            String entry = cut < 0 ? rest : rest.substring(0, cut);
            rest = cut < 0 ? "" : rest.substring(cut);
            Optional<byte[]> nested = readEntry(layers.get(layers.size() - 1), entry);
            if (nested.isEmpty() || layers.size() > MAX_DEPTH) {
                return requirePresent(artifactName, "嵌套层读不出来: "
                        + entry + " depth=" + layers.size() + " maxDepth=" + MAX_DEPTH);
            }
            layers.add(nested.get());
        }
        return Optional.of(new Source(artifactName, List.copyOf(layers)));
    }

    /**
     * \u4e00\u4ef6\u5236\u54c1\u7684\u5c42\u94fe\uff1a\u7b2c 0 \u5c42\u662f\u9876\u5c42 jar\uff0c\u4e4b\u540e\u6bcf\u4e00\u5c42\u662f\u4e0a\u4e00\u5c42\u91cc\u7684\u5d4c\u5957 jar\u3002
     */
    private static Optional<Path> findOuterContaining(Map<String, Path> jarsByFileName, String artifactName,
            String forLog) {
        int cut = artifactName.lastIndexOf(NESTED_SEPARATOR);
        if (cut < 0) {
            return Optional.empty();
        }
        String leaf = artifactName.substring(cut + NESTED_SEPARATOR.length());
        List<String> candidates = List.of("META-INF/jars/" + leaf, "META-INF/jarjar/" + leaf);
        // 「扫过但读不出来」的外层 jar 单独记账：有这种 jar 在，我们就**不能**说「哪儿都没有」。
        for (Path jar : new java.util.TreeMap<>(jarsByFileName).values()) {
            for (String entry : candidates) {
                if (containsEntry(jar, entry, forLog)) {
                    return Optional.of(jar);
                }
            }
        }
        System.out.println(InjectionWiring.ARTIFACT_UNRESOLVED + " nested-outer-scan-miss artifact=" + forLog
                + "：按 META-INF/jars|jarjar 两种前缀扫过全部 " + jarsByFileName.size() + " 个顶层 jar，都没有 " + leaf);
        return Optional.empty();
    }

    /**
     * 外层 jar 里有没有这个条目。
     *
     * <p>读不出来**不算「没有」**：把文件名记进 {@code unreadable}，由调用方在「一处都没找到」时
     * 升级成带码失败——「查不到」与「我们根本没读到」必须分开，否则我们会拿自己的读取缺陷去断言制品缺件。
     */
    /**
     * 外层 jar 里有没有这个条目。
     *
     * <p>读不出来时**抛**而不是当「没有」：把「我们没读到」折成「制品缺件」，就是拿自己的读取缺陷
     * 去给制品定罪。消息里点名 jar 与制品，调用方拿到的是带码的失败而不是一句「找不到」。
     */
    private static boolean containsEntry(Path jar, String entry, String forLog) {
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(jar.toFile())) {
            return zip.getEntry(entry) != null;
        } catch (IOException failed) {
            throw new IllegalStateException("HOST_OUTER_JAR_UNREADABLE: 反查 " + forLog + " 时 "
                    + jar.getFileName() + " 读不出来（" + failed + "）：读不了源就不能断言「哪儿都没有」", failed);
        }
    }

    record Source(String name, List<byte[]> layers) {

        Source {
            layers = List.copyOf(layers);
            if (layers.isEmpty()) {
                throw new IllegalArgumentException("\u4e00\u4ef6\u5236\u54c1\u81f3\u5c11\u8981\u6709\u4e00\u5c42: " + name);
            }
        }

        /** \u6309 \u5916\u5c42\u2192\u5185\u5c42 \u7684\u987a\u5e8f\u627e\u4e00\u4e2a\u6761\u76ee\uff1b\u4e0d\u5b58\u5728\u8fd4\u56de\u7a7a\u3002 */
        /**
         * 找一个条目：**先内层、后外层**。
         *
         * <p>顺序不能反：嵌套制品的类条目就在它自己那一层，而外层里可能有同名条目，
         * 先查外层会把字节错归给嵌套那一件。
         */
        Optional<byte[]> bytesOf(String entryPath) {
            for (int index = layers.size() - 1; index >= 0; index--) {
                Optional<byte[]> hit = readEntry(layers.get(index), entryPath);
                if (hit.isPresent()) {
                    return hit;
                }
            }
            return Optional.empty();
        }

        /**
         * \u8fd9\u4ef6\u5236\u54c1\u91cc\u5168\u90e8 {@code .class}\uff08\u5185\u90e8\u540d \u2192 \u5b57\u8282\uff09\uff1a\u6bcf\u4e00\u5c42\u90fd\u7b97\uff0c\u5d4c\u5957\u7684 jar \u91cc\u7684\u7c7b\u4e5f\u7b97\u3002
         *
         * <p>\u6ce8\u518c\u626b\u63cf\u4e0e\u58f0\u660e\u626b\u63cf\u8bfb\u7684\u5c31\u662f\u5b83\uff1a\u53ea\u628a\u8def\u5f84\u585e\u5bf9\u3001\u5b57\u8282\u8bfb\u4e0d\u51fa\u6765\uff0c\u7b49\u4e8e\u300c\u626b\u4e86\u4e00\u4e2a\u7a7a\u5236\u54c1\u300d\u3002
         */
        Map<String, byte[]> classes() {
            // 只收**这件自己**那一层及它自带的嵌套 jar：
            // 把外层的类也算进来，一件嵌套制品的扫描结果就会包含整个外层模组的站点，
            // 那是把别人的声明记到它头上。
            Map<String, byte[]> all = new LinkedHashMap<>();
            collectClasses(layers.get(layers.size() - 1), all, 0);
            return all;
        }
    }

    /** \u4ece\u4e00\u5c42 jar \u5b57\u8282\u91cc\u6536\u96c6\u7c7b\uff0c\u5e76\u9012\u5f52\u8fdb\u5b83\u81ea\u5df1\u5e26\u7684\u5d4c\u5957 jar\u3002 */
    private static void collectClasses(byte[] jarBytes, Map<String, byte[]> into, int depth) {
        try (ZipInputStream zip = new ZipInputStream(new java.io.ByteArrayInputStream(jarBytes))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (entry.isDirectory()) {
                    continue;
                }
                String name = entry.getName();
                if (name.endsWith(CLASS_SUFFIX)) {
                    into.putIfAbsent(name.substring(0, name.length() - CLASS_SUFFIX.length()), drain(zip));
                    continue;
                }
                if (name.endsWith(JAR_SUFFIX) && depth < MAX_DEPTH) {
                    collectClasses(drain(zip), into, depth + 1);
                }
            }
        } catch (IOException unreadable) {
            throw new IllegalStateException("\u4ece\u5236\u54c1\u5b57\u8282\u91cc\u8bfb\u7c7b\u5931\u8d25\uff08\u8bfb\u5230\u7b2c " + depth + " \u5c42\uff09: "
                    + unreadable, unreadable);
        }
    }

    /** \u4ece\u4e00\u5c42 jar \u5b57\u8282\u91cc\u8bfb\u4e00\u4e2a\u6761\u76ee\uff1b\u4e0d\u5b58\u5728\u8fd4\u56de\u7a7a\u3002 */
    private static Optional<byte[]> readEntry(byte[] jarBytes, String entryPath) {
        try (ZipInputStream zip = new ZipInputStream(new java.io.ByteArrayInputStream(jarBytes))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (!entry.isDirectory() && entryPath.equals(entry.getName())) {
                    return Optional.of(drain(zip));
                }
            }
            return Optional.empty();
        } catch (IOException unreadable) {
            throw new IllegalStateException("\u4ece\u5236\u54c1\u5b57\u8282\u91cc\u8bfb\u6761\u76ee\u5931\u8d25: " + entryPath + " \u2192 " + unreadable,
                    unreadable);
        }
    }

    private static byte[] drain(InputStream stream) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        for (int read = stream.read(chunk); read >= 0; read = stream.read(chunk)) {
            buffer.write(chunk, 0, read);
        }
        return buffer.toByteArray();
    }
}
