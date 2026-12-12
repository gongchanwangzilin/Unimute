package dev.unimute.convert.nativepackage;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HexFormat;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 原生包（IDE 注入产物）的自证校验。
 *
 * <h2>包里有什么</h2>
 *
 * <pre>
 * META-INF/unimute/declare.json   UMIR 1.0.0 文档 —— 权威
 * META-INF/unimute/content.json   内容清单 —— 加载器**不读**（完整性靠 lock 的摘要兜住）
 * META-INF/unimute/lock.json      自证链 —— 校验用
 * &lt;jar&gt;.sha256                    整包指纹（jar 旁、jar 外）
 * </pre>
 *
 * <h2>校验优先级（契约固定）</h2>
 *
 * <ol>
 *   <li>lock 通过 → declare 权威，包内 native 描述符（{@code fabric.mod.json} 等）不参与判定；</li>
 *   <li>lock 不符 → 拒绝 {@link NativeCodes#PACKAGE_LOCK_MISMATCH}；</li>
 *   <li>declare 与 native 描述符不一致 → 以 declare 为准，但记一行 {@link NativeCodes#DECLARATION_CONFLICT}（不静默）。</li>
 * </ol>
 *
 * <h2>摘要算法（一套算法、三种输入）</h2>
 *
 * <pre>
 * 输入 = [(name, bytes)]，name 按 UTF-8 字节序升序（不是 UTF-16 字符串序）
 * 拼接 = 每项 name 的 UTF-8 字节 + 0x00 + 8 字节大端长度 + 内容
 * digest = sha256(拼接结果)          // 逐项拼完一次性哈希，不是先各自哈希再哈希列表
 * </pre>
 *
 * <p>payload 的条目集 = zip 中心目录**全部条目减去** {@code META-INF/unimute/} 前缀，**目录条目必须参与**
 * （空内容、长度 0、名字保留结尾 {@code /}）。跳过目录会让两套实现算出不同 digest。
 */
public final class NativePackage {

    public static final String DECLARE = "META-INF/unimute/declare.json";
    public static final String CONTENT = "META-INF/unimute/content.json";
    public static final String LOCK = "META-INF/unimute/lock.json";
    public static final String EXCLUDED_PREFIX = "META-INF/unimute/";

    /** 我们认识的 UMIR 版本；其它一律拒绝，不猜。 */
    public static final String UMIR_VERSION = "1.0.0";

    private static final ObjectMapper JSON = new ObjectMapper();

    private NativePackage() {}

    /** 一次读取的结局：没这三份文件就是普通 jar；其余三种都要有据可查。 */
    public sealed interface Result {

        /** 三份文件都不在：普通 jar 路径，**不报错**，也不许在台账里出现「原生包」。 */
        record Absent() implements Result {}

        /** 校验通过：declare 是权威，payload 摘要与大小是自证值。 */
        record Verified(JsonNode declare, String payloadSha256, long payloadSizeBytes, List<String> notes)
                implements Result {
            public Verified {
                notes = List.copyOf(notes);
            }
        }

        /** 拒绝：码 + 证据。 */
        record Refused(String code, String detail) implements Result {}
    }

    /** 读一个制品；普通 jar 返回 {@link Result.Absent}。IO 问题照常抛（环境问题不折算成拒绝）。 */
    public static Result read(Path jar) throws IOException {
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            java.util.Optional<byte[]> declareBytes = entryBytes(zip, DECLARE);
            java.util.Optional<byte[]> lockBytes = entryBytes(zip, LOCK);
            if (declareBytes.isEmpty() && lockBytes.isEmpty()) {
                return new Result.Absent();
            }
            if (lockBytes.isEmpty()) {
                reportDefect(NativeCodes.PACKAGE_LOCK_MISMATCH, "lock.json 不在包里（declare.json 在）");
                return refused(NativeCodes.PACKAGE_LOCK_MISMATCH, "lock.json 不在包里（declare.json 在）");
            }
            if (declareBytes.isEmpty()) {
                reportDefect(NativeCodes.PACKAGE_LOCK_MISMATCH, "declare.json 不在包里（lock.json 在）");
                return refused(NativeCodes.PACKAGE_LOCK_MISMATCH, "declare.json 不在包里（lock.json 在）");
            }
            return verify(jar, zip, declareBytes.get(), lockBytes.get());
        }
    }

    private static Result verify(Path jar, ZipFile zip, byte[] declareBytes, byte[] lockBytes) throws IOException {
        JsonNode lock;
        JsonNode declare;
        try {
            lock = JSON.readTree(lockBytes);
            declare = JSON.readTree(declareBytes);
        } catch (IOException unreadable) {
            reportDefect(NativeCodes.PACKAGE_LOCK_MISMATCH, "lock/declare 不是合法 JSON：" + unreadable.getMessage());
            return refused(NativeCodes.PACKAGE_LOCK_MISMATCH, "lock/declare 不是合法 JSON：" + unreadable.getMessage());
        }
        if (!"1".equals(lock.path("schema").asText(""))) {
            return refused(NativeCodes.PACKAGE_LOCK_MISMATCH, "lock.schema 不是 1，读到的是「"
                    + lock.path("schema").asText("") + "」");
        }
        String umirVersion = declare.path("umirVersion").asText("");
        if (!UMIR_VERSION.equals(umirVersion)) {
            return refused(NativeCodes.DECLARE_SCHEMA_UNSUPPORTED,
                    "declare.umirVersion=「" + umirVersion + "」，本加载器只认 " + UMIR_VERSION);
        }
        if (!umirVersion.equals(lock.path("umirVersion").asText(""))) {
            return refused(NativeCodes.PACKAGE_LOCK_MISMATCH,
                    "lock.umirVersion=「" + lock.path("umirVersion").asText("") + "」与 declare 的「" + umirVersion + "」不一致");
        }

        String declareDigest = canonicalDigest(List.of(new Item(DECLARE, declareBytes)));
        String expectedDeclare = lock.path("declare").path("digest").asText("");
        if (!declareDigest.equals(expectedDeclare)) {
            return refused(NativeCodes.PACKAGE_LOCK_MISMATCH, "declare.digest 不符：记录=" + expectedDeclare
                    + " 实算=" + declareDigest);
        }
        java.util.Optional<byte[]> contentBytes = entryBytes(zip, CONTENT);
        if (contentBytes.isPresent()) {
            String contentDigest = canonicalDigest(List.of(new Item(CONTENT, contentBytes.get())));
            String expectedContent = lock.path("content").path("digest").asText("");
            if (!expectedContent.isEmpty() && !contentDigest.equals(expectedContent)) {
                return refused(NativeCodes.PACKAGE_LOCK_MISMATCH, "content.digest 不符：记录=" + expectedContent
                        + " 实算=" + contentDigest);
            }
        }

        List<Item> payload = payloadItems(zip);
        String payloadDigest = canonicalDigest(payload);
        String expectedPayload = lock.path("artifact").path("payload").path("sha256").asText("");
        if (!payloadDigest.equals(expectedPayload)) {
            return refused(NativeCodes.PACKAGE_LOCK_MISMATCH, "artifact.payload.sha256 不符：记录=" + expectedPayload
                    + " 实算=" + payloadDigest);
        }
        long payloadSize = payload.stream().mapToLong(item -> item.bytes().length).sum();
        long declaredSize = lock.path("artifact").path("payload").path("sizeBytes").asLong(-1);
        if (declaredSize >= 0 && declaredSize != payloadSize) {
            return refused(NativeCodes.PACKAGE_LOCK_MISMATCH, "artifact.payload.sizeBytes 不符：记录=" + declaredSize
                    + " 实算=" + payloadSize);
        }

        String declarePayload = declare.path("artifact").path("payload").path("sha256").asText("");
        if (!declarePayload.isEmpty() && !declarePayload.equals(payloadDigest)) {
            return refused(NativeCodes.PACKAGE_LOCK_MISMATCH, "declare 里的 payload 摘要与 lock 实算不一致：declare="
                    + declarePayload);
        }

        List<String> notes = new ArrayList<>();
        sidecar(jar, notes, payloadDigest);
        Result refusal = sidecarRefusal(notes);
        if (refusal != null) {
            return refusal;
        }
        declarationConflict(zip, declare, notes);
        return new Result.Verified(declare, payloadDigest, payloadSize, notes);
    }

    /** `.sha256` 旁路：写了就必须对；没写 = 「不知道」，按未验证处理（不是「没问题」）。 */
    private static void sidecar(Path jar, List<String> notes, String payloadDigest) throws IOException {
        Path sidecar = jar.resolveSibling(jar.getFileName() + ".sha256");
        if (!Files.isRegularFile(sidecar)) {
            notes.add(NativeCodes.PACKAGE_SIDECAR_ABSENT + " sidecar=" + sidecar.getFileName()
                    + " detail=不知道这一份是什么（sidecar 缺失不等于没问题） payload=" + payloadDigest);
            return;
        }
        String text = Files.readString(sidecar, StandardCharsets.UTF_8).trim();
        String recorded = text.isEmpty() ? "" : text.split("\\s+")[0];
        String actual = sha256(Files.readAllBytes(jar));
        if (!recorded.equals(actual)) {
            notes.add(NativeCodes.PACKAGE_LOCK_MISMATCH + " sidecar=" + sidecar.getFileName()
                    + " recorded=" + recorded + " actual=" + actual);
        }
    }

    private static Result sidecarRefusal(List<String> notes) {
        for (String note : notes) {
            if (note.startsWith(NativeCodes.PACKAGE_SIDECAR_ABSENT) || note.startsWith(NativeCodes.PACKAGE_LOCK_MISMATCH)) {
                return refused(note.split(" ", 2)[0], note.substring(note.indexOf(' ') + 1));
            }
        }
        return null;
    }

    /** declare 与包内 native 描述符不一致：以 declare 为准，但必须留痕。 */
    private static void declarationConflict(ZipFile zip, JsonNode declare, List<String> notes) throws IOException {
        java.util.Optional<byte[]> fabric = entryBytes(zip, "fabric.mod.json");
        if (fabric.isPresent()) {
            conflictAgainstFabric(fabric.get(), declare, notes);
        }
    }

    private static void conflictAgainstFabric(byte[] fabric, JsonNode declare, List<String> notes) {
        JsonNode descriptor;
        try {
            descriptor = JSON.readTree(fabric);
        } catch (IOException unreadable) {
            reportDefect(NativeCodes.DECLARATION_CONFLICT, "fabric.mod.json 读不出来：" + unreadable.getMessage());
            notes.add(NativeCodes.DECLARATION_CONFLICT + " detail=fabric.mod.json 读不出来：" + unreadable.getMessage());
            return;
        }
        String declaredId = declare.path("mod").path("id").asText("");
        String nativeId = descriptor.path("id").asText("");
        if (!declaredId.isEmpty() && !nativeId.isEmpty() && !declaredId.equals(nativeId)) {
            notes.add(NativeCodes.DECLARATION_CONFLICT + " declare.id=" + declaredId + " native.id=" + nativeId
                    + " authority=declare");
        }
    }

    private record Item(String name, byte[] bytes) {}

    /** payload 条目集：中心目录全部条目减 `META-INF/unimute/` 前缀；目录条目参与（保留结尾 `/`）。 */
    private static List<Item> payloadItems(ZipFile zip) throws IOException {
        List<Item> items = new ArrayList<>();
        Enumeration<? extends ZipEntry> entries = zip.entries();
        while (entries.hasMoreElements()) {
            ZipEntry entry = entries.nextElement();
            if (entry.getName().startsWith(EXCLUDED_PREFIX)) {
                continue;
            }
            items.add(new Item(entry.getName(), entry.isDirectory() ? new byte[0] : read(zip, entry)));
        }
        items.sort(Comparator.comparing(item -> item.name().getBytes(StandardCharsets.UTF_8), NativePackage::compareBytes));
        return items;
    }

    /** 一套算法：name 按 UTF-8 字节序升序，逐项 `name + 0x00 + 8 字节大端长度 + 内容`，最后一次 sha256。 */
    static String canonicalDigest(List<Item> items) {
        List<Item> ordered = new ArrayList<>(items);
        ordered.sort(Comparator.comparing(item -> item.name().getBytes(StandardCharsets.UTF_8), NativePackage::compareBytes));
        MessageDigest digest = sha256Digest();
        for (Item item : ordered) {
            digest.update(item.name().getBytes(StandardCharsets.UTF_8));
            digest.update((byte) 0);
            long length = item.bytes().length;
            for (int shift = 56; shift >= 0; shift -= 8) {
                digest.update((byte) (length >>> shift));
            }
            digest.update(item.bytes());
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    /** 无符号字节序比较（Java 的字节是有符号的，直接比较会把非 ASCII 名字排错）。 */
    private static int compareBytes(byte[] left, byte[] right) {
        int limit = Math.min(left.length, right.length);
        for (int index = 0; index < limit; index++) {
            int difference = (left[index] & 0xff) - (right[index] & 0xff);
            if (difference != 0) {
                return difference;
            }
        }
        return left.length - right.length;
    }

    private static java.util.Optional<byte[]> entryBytes(ZipFile zip, String name) throws IOException {
        ZipEntry entry = zip.getEntry(name);
        if (entry == null || entry.isDirectory()) {
            return java.util.Optional.empty();
        }
        return java.util.Optional.of(read(zip, entry));
    }

    private static byte[] read(ZipFile zip, ZipEntry entry) throws IOException {
        try (InputStream input = zip.getInputStream(entry)) {
            return input.readAllBytes();
        }
    }

    /** 唯一的失败汇：一行带码诊断（码 + 证据）。 */
    private static void reportDefect(String code, String detail) {
        System.out.println("native " + code + " " + detail);
    }

    private static Result refused(String code, String detail) {
        return new Result.Refused(code, detail);
    }

    private static String sha256(byte[] bytes) {
        return HexFormat.of().formatHex(sha256Digest().digest(bytes));
    }

    private static MessageDigest sha256Digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException absent) {
            throw new IllegalStateException("运行环境没有 SHA-256", absent);
        }
    }

    /** 用例与诊断用：把结论文本化（台账/摘要里那一行）。 */
    public static String describe(Result result) {
        if (result instanceof Result.Verified verified) {
            return "native=verified payload=" + verified.payloadSha256()
                    + " sizeBytes=" + verified.payloadSizeBytes()
                    + (verified.notes().isEmpty() ? "" : " notes=" + verified.notes());
        }
        if (result instanceof Result.Refused refused) {
            return "native=refused code=" + refused.code() + " detail=" + refused.detail();
        }
        return "native=absent";
    }
}
