package dev.unimute.host;

import java.util.HashMap;
import java.util.Map;

/**
 * 游戏类的加载路径：原版 jar 的混淆字节 → 按 {@link IntermediaryNames} 改写成 intermediary → 定义。
 *
 * <p>本类只承担「读、改写、缓存」三件事，判定与报告留在 {@link HostClassLoader}：
 * <ul>
 *   <li>同一个类只改写一次（{@link #cache}），因为改写是纯函数，重复做只是浪费；</li>
 *   <li>改写结果按 intermediary 内部名索引，注入层拿到的就是这张表；</li>
 *   <li>不在对照表里的类不是游戏类（{@code libraries/} 下第三方库、JDK 类型），
 *       一律不进本路径——它们由父层提供，改名会破坏与真实依赖的二进制兼容。</li>
 * </ul>
 */
final class RemappedGameClasses {

    private final Map<String, byte[]> officialBytes;
    private final IntermediaryNames names;
    private final IntermediaryClassRewriter rewriter;
    private final Map<String, byte[]> cache = new HashMap<>();

    private RemappedGameClasses(
            Map<String, byte[]> officialBytes, IntermediaryNames names, IntermediaryClassRewriter rewriter) {
        this.officialBytes = officialBytes;
        this.names = names;
        this.rewriter = rewriter;
    }

    /** 预读原版 jar 的全部类字节（键为混淆内部名）；改写仍按需进行。 */
    static RemappedGameClasses prepare(Map<String, byte[]> officialBytes, IntermediaryNames names) {
        return new RemappedGameClasses(officialBytes, names, new IntermediaryClassRewriter(names));
    }

    /** 这个类能否由本路径给出（即：它是原版 jar 里的游戏类）。 */
    boolean covers(String intermediaryInternalName) {
        String official = names.officialName(intermediaryInternalName);
        return official != null && officialBytes.containsKey(official);
    }

    /**
     * 取 intermediary 命名的字节。
     *
     * @return 该类不是游戏类、或原版 jar 里没有它的字节时返回 {@code null}
     */
    byte[] bytes(String intermediaryInternalName) {
        if (!covers(intermediaryInternalName)) {
            return null;
        }
        return cache.computeIfAbsent(intermediaryInternalName, this::rewrite);
    }

    /** 一次性把全部游戏类改写好：注入层的输入需要整张表，而不是等被问到才改写。 */
    Map<String, byte[]> allBytes() {
        Map<String, byte[]> all = new java.util.TreeMap<>();
        for (String official : officialBytes.keySet()) {
            byte[] rewritten = bytes(names.mapClass(official));
            if (rewritten != null) {
                all.put(names.mapClass(official), rewritten);
            }
        }
        return new java.util.LinkedHashMap<>(all);
    }

    private byte[] rewrite(String intermediaryInternalName) {
        String official = names.officialName(intermediaryInternalName);
        byte[] original = official == null ? null : officialBytes.get(official);
        if (original == null) {
            throw new IllegalStateException("原版 jar 里没有这个类的字节: " + intermediaryInternalName);
        }
        byte[] rewritten = rewriter.rewrite(original);
        // 每一份游戏类字节都过这道门：多了签名不许，少了签名更不许（少了就是我们把泛型元数据抹掉了）。
        SignaturePreservation.requirePreserved(intermediaryInternalName, original, rewritten);
        return rewritten;
    }

    /** 计数口径：改写过的类数（报告用，不进可比输出）。 */
    int rewrittenCount() {
        return cache.size();
    }
}
