package dev.unimute.host.packs;

import dev.unimute.failure.Refusals;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 被接受的模组 jar 的资源层索引：每个 {@code assets/**} 与 {@code data/**} 条目落在哪个制品、哪个条目上。
 *
 * <p><b>为什么需要这张表</b>：主流加载器把每个 jar 整份当资源包与数据包读入（不要求 {@code pack.mcmeta}，
 * 原版 &lt; 模组 &lt; 玩家资源包，同名按包优先级先到者胜，只有 tags/lang 等少数路径是合并语义）。
 * 我们照做，但必须能回答两个问题：这个文件来自哪一件制品、哪些路径被谁盖住了。前者是报错的证据，
 * 后者是启动摘要里「本次加载我们放弃了什么」的一节——所以索引与台账在装载期就算好，运行期只查。
 *
 * <p><b>为什么不落盘</b>：条目字节留在内存里（{@link Artifact#bytes()}），{@code PackResources} 直接在上面查。
 * 解包到临时目录会让「这个条目属于哪个 jar」这条身份丢掉，而它正是拒绝时唯一能指的证据。
 *
 * <p>这里<strong>不含任何 Minecraft 类型</strong>：几何与判据都在这一层，注入到原版类里的那层只做转发，
 * 这样判据可以在不启动游戏的用例里逐条打。
 */
public final class ModResourceIndex {

    private static final String RESOURCES_PREFIX = "assets/";

    private static final String DATA_PREFIX = "data/";

    /** 一件被接受的制品：它的 mod id、制品名、以及它自己那一层 jar 的字节。 */
    public record Artifact(String modId, String fileName, byte[] bytes) {

        public Artifact {
            if (modId == null || modId.isBlank()) {
                throw new IllegalArgumentException("artifact.modId");
            }
            if (fileName == null || fileName.isBlank()) {
                throw new IllegalArgumentException("artifact.fileName");
            }
            if (bytes == null) {
                throw new IllegalArgumentException("artifact.bytes: " + fileName);
            }
        }
    }

    /** 一个资源条目：路径（jar 内原样）、归属模组、归属制品。三者缺一，拒绝时就说不出「哪个 jar 的哪一条」。 */
    public record Entry(String path, String modId, String fileName) {}

    /**
     * 读不出来的制品：带码、带制品名、带读不出的条目。
     *
     * <p>码用 {@link Refusals#MOD_ARCHIVE_UNREADABLE}（已登记）：畸形 zip 是制品的形态，不是我们的缺口。
     * 连中央目录都读不出来时条目名写 {@code <central-directory>}，不写「未知」——「未知」会让读日志的人
     * 以为我们没查。
     */
    public static final class Rejected extends RuntimeException {

        private static final long serialVersionUID = 1L;

        private final String code;
        private final String artifact;
        private final String entry;

        Rejected(String code, String artifact, String entry, String detail, Throwable cause) {
            super(code + " artifact=" + artifact + " entry=" + entry + " detail=" + detail, cause);
            this.code = code;
            this.artifact = artifact;
            this.entry = entry;
        }

        public String code() {
            return code;
        }

        public String artifact() {
            return artifact;
        }

        public String entry() {
            return entry;
        }
    }

    private final List<Entry> resources;
    private final List<Entry> data;
    private final List<String> illegalPaths;
    private final List<String> artifacts;

    private ModResourceIndex(List<Entry> resources, List<Entry> data, List<String> illegalPaths,
            List<String> artifacts) {
        this.resources = List.copyOf(resources);
        this.data = List.copyOf(data);
        this.illegalPaths = List.copyOf(illegalPaths);
        this.artifacts = List.copyOf(artifacts);
    }

    /**
     * 扫制品条目。顺序由调用方给，同一顺序也是包优先级顺序（靠后者胜，与 MC 一致）。
     *
     * @throws Rejected 制品读不出来时（畸形 zip、条目解压中途出错）
     */
    public static ModResourceIndex scan(List<Artifact> artifacts) {
        List<Entry> resources = new ArrayList<>();
        List<Entry> data = new ArrayList<>();
        List<String> illegal = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (Artifact artifact : artifacts) {
            names.add(artifact.fileName());
            collect(artifact, resources, data, illegal);
        }
        return new ModResourceIndex(resources, data, illegal, names);
    }

    private static void collect(Artifact artifact, List<Entry> resources, List<Entry> data,
            List<String> illegal) {
        String lastName = "<central-directory>";
        // 一条 zip 至少有一个端点标记：本地文件头 PK\x03\x04、或空包的中央目录 PK\x05\x06。
        // 两者都没有 = 这堆字节根本不是 zip。**必须自己判**，因为 ZipInputStream 对垃圾字节是宽容的：
        // getNextEntry() 直接返回 null，既不抛也不报——于是畸形制品被静默当成「空资源包」放行，
        // 我们的拒绝面就在这里露出一个洞（用例外那条 `Expected Rejected to be thrown` 就是它）。
        if (!looksLikeZip(artifact.bytes())) {
            throw new Rejected(Refusals.MOD_ARCHIVE_UNREADABLE, artifact.fileName(), lastName,
                    "字节里没有 zip 端点标记（PK\\x03\\x04 / PK\\x05\\x06），不是 zip 制品", null);
        }
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(artifact.bytes()))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                lastName = entry.getName();
                if (entry.isDirectory()) {
                    continue;
                }
                if (isIllegalPath(lastName)) {
                    illegal.add(artifact.fileName() + "!/" + lastName);
                    continue;
                }
                Entry found = new Entry(lastName, artifact.modId(), artifact.fileName());
                if (lastName.startsWith(RESOURCES_PREFIX)) {
                    resources.add(found);
                } else if (lastName.startsWith(DATA_PREFIX)) {
                    data.add(found);
                }
            }
        } catch (IOException unreadable) {
            throw new Rejected(Refusals.MOD_ARCHIVE_UNREADABLE, artifact.fileName(), lastName,
                    String.valueOf(unreadable), unreadable);
        }
    }

    /**
     * 条目名是不是一个合法的包内路径。
     *
     * <p>四条都判：空段、{@code .} / {@code ..} 段、反斜杠、绝对路径（前导斜杠或盘符）。我们从不把条目写到盘上，
     * 所以这份判据不是「防逃逸写到外面」，而是「这条路径在包里没有意义」——真正致命的是下游任何一次落盘。
     */
    /**
     * 字节里有没有 zip 端点标记。
     *
     * <p>只认标记在前 4 字节的两处：本地文件头（{@code PK\x03\x04}）与空包中央目录（{@code PK\x05\x06}）。
     * 空包是合法的 zip（{@code ZipOutputStream} 收尾就会写 EOCD），所以不能要求必须有本地文件头。
     */
    private static boolean looksLikeZip(byte[] bytes) {
        if (bytes.length < 4 || bytes[0] != 'P' || bytes[1] != 'K') {
            return false;
        }
        int kind = bytes[2] & 0xff;
        int sub = bytes[3] & 0xff;
        return (kind == 0x03 && sub == 0x04) || (kind == 0x05 && sub == 0x06);
    }

    static boolean isIllegalPath(String path) {
        if (path.isEmpty() || path.indexOf('\\') >= 0 || path.startsWith("/")) {
            return true;
        }
        if (path.length() > 1 && path.charAt(1) == ':') {
            return true;
        }
        for (String segment : path.split("/", -1)) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
                return true;
            }
        }
        return false;
    }

    /** 资源侧条目（{@code assets/**}），按扫描顺序。 */
    public List<Entry> resources() {
        return resources;
    }

    /** 数据侧条目（{@code data/**}），按扫描顺序。 */
    public List<Entry> data() {
        return data;
    }

    /** 路径不合法的条目（{@code 制品!/路径} 形式）：不服务、不落盘，逐条写进台账。 */
    public List<String> illegalPaths() {
        return illegalPaths;
    }

    /** 本次登记过的制品名，按优先级顺序。 */
    public List<String> artifacts() {
        return artifacts;
    }

    /** 一个路径的全部提供者，按优先级顺序（靠后者胜）。 */
    public record Owner(List<Entry> entries) {

        public Owner {
            entries = List.copyOf(entries);
        }

        /** 最高优先级的那一条：扫描顺序里的最后一个。 */
        public Entry winner() {
            return entries.get(entries.size() - 1);
        }
    }

    /** 按路径归并之后的归属表：每个路径一条，条目按优先级顺序。 */
    public Map<String, Owner> byPath(boolean dataSide) {
        Map<String, List<Entry>> grouped = new LinkedHashMap<>();
        for (Entry entry : dataSide ? data : resources) {
            grouped.computeIfAbsent(entry.path(), key -> new ArrayList<>()).add(entry);
        }
        Map<String, Owner> owners = new LinkedHashMap<>();
        grouped.forEach((path, entries) -> owners.put(path, new Owner(entries)));
        return owners;
    }

    /**
     * 这个路径是不是合并语义。
     *
     * <p>口径来自 2026-12-02 语料实测（UNIM-40）：{@code data/<ns>/tags/**} 与 {@code assets/<ns>/lang/*.json}
     * 是 MC 自己跨包合并的两类；语料里还出现了 {@code assets/minecraft/atlases/**} 与
     * {@code data/forge/loot_modifiers/**} 的同名条目，它们由各自的内容加载器合并，同样不按覆盖处置。
     */
    static boolean isMerged(String path) {
        if (path.startsWith(DATA_PREFIX) && path.contains("/tags/")) {
            return true;
        }
        if (path.startsWith(RESOURCES_PREFIX) && path.contains("/lang/") && path.endsWith(".json")) {
            return true;
        }
        return path.startsWith("assets/minecraft/atlases/")
                || path.startsWith("data/forge/loot_modifiers/");
    }

    /** 参与过同一个路径的模组 id，按优先级顺序去重。 */
    static List<String> modIds(Owner owner) {
        Set<String> ids = new LinkedHashSet<>();
        for (Entry entry : owner.entries()) {
            ids.add(entry.modId());
        }
        return List.copyOf(ids);
    }
}
