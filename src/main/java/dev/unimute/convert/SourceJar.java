package dev.unimute.convert;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 只读的模组制品视图：全部条目读入内存（模组制品很小），并提供确定性摘要。
 * 缺失条目一律抛出，不返回 null——避免调用方悄悄降级。
 */
public final class SourceJar {

    private final String fileName;
    private final long sizeBytes;
    private final String sha256;
    private final Map<String, byte[]> entries;

    private SourceJar(String fileName, long sizeBytes, String sha256, Map<String, byte[]> entries) {
        this.fileName = fileName;
        this.sizeBytes = sizeBytes;
        this.sha256 = sha256;
        this.entries = entries;
    }

    public static SourceJar open(Path jarPath) throws IOException {
        byte[] raw = Files.readAllBytes(jarPath);
        Map<String, byte[]> map = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(raw), StandardCharsets.UTF_8)) {
            ZipEntry entry = zip.getNextEntry();
            while (entry != null) {
                if (!entry.isDirectory()) {
                    map.put(entry.getName(), zip.readAllBytes());
                }
                zip.closeEntry();
                entry = zip.getNextEntry();
            }
        }
        return new SourceJar(jarPath.getFileName().toString(), raw.length, sha256Hex(raw), map);
    }

    public String fileName() {
        return fileName;
    }

    public long sizeBytes() {
        return sizeBytes;
    }

    public String sha256() {
        return sha256;
    }

    public boolean has(String entry) {
        return entries.containsKey(entry);
    }

    /** 缺失即抛出：调用方必须把它转成拒绝记录，不能当成“空内容”。 */
    public byte[] requireEntry(String entry) {
        byte[] bytes = entries.get(entry);
        if (bytes == null) {
            throw new NoSuchElementException("制品 " + fileName + " 缺少条目: " + entry);
        }
        return bytes;
    }

    public Set<String> entryNames() {
        return new TreeSet<>(entries.keySet());
    }

    private static String sha256Hex(byte[] raw) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("运行环境缺少 SHA-256 实现", e);
        }
    }
}
