package dev.unimute.plan;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * 一个装载单元的**代码事实**：类条目名 → 该条目字节的 sha256。
 *
 * <p>为什么指纹的对象是「类条目」而不是「整个 jar」：计划期唯一性要回答的是「这一份类字节与那一份是不是同一份」，
 * 而一个制品里同时住着模组自己的类与随包库；按类归一才能让「12 个类同字节、1 个不同」这种真实形态被说清楚。
 * 整份 jar 的 sha256 只回答「是不是同一个文件」，回答不了这个问题。
 *
 * <p>取值必须由调用方从**真实字节**算出来（{@link #digest(byte[])}），不许从路径、时间或内容之外的任何东西推：
 * 这一层的每个判断都直接决定「加载几份代码」，凭据只能是字节本身。
 */
public record UnitCode(String unitId, Map<String, String> classDigests) {

    /** 类条目名必须带包分隔符的形态（内部名），空串或带 {@code .class} 后缀都说明调用方传错了。 */
    public UnitCode {
        requireText(unitId, "unitCode.unitId");
        Objects.requireNonNull(classDigests, "unitCode.classDigests");
        Map<String, String> copy = new TreeMap<>();
        for (Map.Entry<String, String> entry : classDigests.entrySet()) {
            requireText(entry.getKey(), "unitCode.classDigests.key");
            if (entry.getKey().endsWith(".class")) {
                throw new IllegalArgumentException(
                        "类条目名必须是内部名（不带 .class 后缀）: " + entry.getKey());
            }
            if (!entry.getValue().matches("[0-9a-f]{64}")) {
                throw new IllegalArgumentException(
                        "类条目的 sha256 必须是 64 位小写十六进制: " + entry.getKey() + " = " + entry.getValue());
            }
            copy.put(entry.getKey(), entry.getValue());
        }
        classDigests = Map.copyOf(copy);
    }

    /** 这一个单元的整份代码指纹：类名与摘要按类名排序后串起来再取一次 sha256。 */
    public String wholeCodeDigest() {
        StringBuilder canonical = new StringBuilder();
        for (Map.Entry<String, String> entry : new TreeMap<>(classDigests).entrySet()) {
            canonical.append(entry.getKey()).append('\u0000').append(entry.getValue()).append('\n');
        }
        return digest(canonical.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    /** 一个单元的代码类清单（内部名，按字典序）。 */
    public List<String> classes() {
        return List.copyOf(new TreeMap<>(classDigests).keySet());
    }

    /** 一个条目的字节摘要。{@code sha256} 取不到时抛——JVM 一定有它，取不到说明运行环境被换过了。 */
    public static String digest(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException everyJvmHasSha256) {
            throw new IllegalStateException("运行环境里取不到 SHA-256：这不是制品的问题", everyJvmHasSha256);
        }
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " 不得为空");
        }
    }
}
