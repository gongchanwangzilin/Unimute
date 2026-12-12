package dev.unimute.host;

import java.io.IOException;
import java.net.URI;
import java.nio.file.FileSystem;
import java.nio.file.FileSystemAlreadyExistsException;
import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 每个模组制品的 {@code jar:file:} 文件系统：装载时打开、**一直开着**，直到它自己的类加载器关闭。
 *
 * <p><b>为什么必须有它</b>（真机 r27 的栈，原样）：
 * <pre>
 * java.nio.file.FileSystemNotFoundException: null
 *   at jdk.zipfs/jdk.nio.zipfs.ZipFileSystemProvider.getFileSystem(ZipFileSystemProvider.java:153)
 *   at jdk.zipfs/jdk.nio.zipfs.ZipFileSystemProvider.getPath(ZipFileSystemProvider.java:139)
 *   at java.base/java.nio.file.Path.of(Path.java:206)
 *   at java.base/java.nio.file.Paths.get(Paths.java:95)
 *   at mod:touhou_little_maid//…util.GetJarResources.copyFolder(GetJarResources.java:59)
 * </pre>
 * 模组写的是 {@code Paths.get(<自己 jar 的 URI>)}——这条路径要求那个 {@code jar:} URI 的
 * {@code ZipFileSystem} **已经存在**（由 {@code FileSystems.newFileSystem} 建过、且没被关）。
 * 上游 Forge 在模组发现阶段就把每个 mod jar 的 FileSystem 开着（{@code SecureJar}），模组正依赖这一点：
 * 它不自己 {@code newFileSystem}。我们不打开，模组第一行读包内资源就抛——**报错指向模组，事实是我们少做了上游做过的准备**。
 *
 * <p><b>生命周期</b>：与 {@link ModClassLoader} 同生共死。**不用 try-with-resources、不在读取后关闭**——
 * 关掉之后模组下一次读同一个 URI 又是这个异常，而症状与「我们从来没打开过」完全一样。
 *
 * <p><b>复用</b>：同一个制品被两个加载器打开（同一件制品装进两个 mod 槽、或重载）时，第二份不再新建，
 * 记 {@code reused=}。复用者关闭时**不关**文件系统（它不拥有），最后一个持有者关闭时才关。
 *
 * <p><b>自证行</b>：{@code mod-fs opened uri=… n=<打开累计> reused=<复用累计>} 与
 * {@code mod-fs closed uri=… n=<仍打开数>}。一次启动至少一行（哪怕 0 个模组也要说 0），
 * 因为「没打开过」与「打开了但模组没读」在日志上长得一样。
 */
public final class ModJarFileSystems {

    /** 已打开的制品文件系统：规范化 URI → 引用计数 + 句柄。 */
    private static final Map<URI, Opened> OPEN = new ConcurrentHashMap<>();

    /** 打开/复用/关闭的累计数：自证行里的三个数，一次启动各自只增不减。 */
    private static final AtomicInteger OPENED = new AtomicInteger();

    private static final AtomicInteger REUSED = new AtomicInteger();

    private static final AtomicInteger CLOSED = new AtomicInteger();

    private ModJarFileSystems() {}

    /** 一次引用：谁打开的、还有几个持有者。 */
    private static final class Opened {

        private final FileSystem fileSystem;

        private int holders;

        private Opened(FileSystem fileSystem) {
            this.fileSystem = fileSystem;
            this.holders = 1;
        }
    }

    /**
     * 打开（或复用）一个制品的文件系统，并把持有者计数加一。
     *
     * <p>判「已经开着」只认**我们自己的账**（{@link #OPEN}）：本类是这个进程里唯一为模组制品打开文件系统的地方。
     * 若遇到不在我们账上的 {@code FileSystemAlreadyExistsException}（别人抢先建了），**不静默复用**——
     * 复用就要替别人承担「什么时候关」的账，关早了模组下一次读又是同一个异常；那种形态响亮拒绝并点名 URI。
     *
     * @return 该制品的文件系统（调用方只读，不许关闭；由 {@link #release(Path)} 归还）
     */
    static FileSystem acquire(Path jar) throws IOException {
        Objects.requireNonNull(jar, "jar");
        URI uri = jarUri(jar);
        synchronized (ModJarFileSystems.class) {
            Opened existing = OPEN.get(uri);
            if (existing != null) {
                existing.holders++;
                REUSED.incrementAndGet();
                System.out.println("mod-fs reused uri=" + uri + " holders=" + existing.holders
                        + " n=" + OPENED.get() + " reused=" + REUSED.get());
                return existing.fileSystem;
            }
            FileSystem opened;
            try {
                opened = FileSystems.newFileSystem(uri, Map.of());
            } catch (FileSystemAlreadyExistsException foreign) {
                // 有人在我们之外为同一个制品建过文件系统。那份不归我们关，复用它就要替别人承担「什么时候关」的账，
                // 而关早了模组下一次读又是 FileSystemNotFoundException。这里响亮拒绝并点名 URI，不静默复用。
                throw new IllegalStateException("制品文件系统已存在但不在我们的账上（属加载器缺陷）：" + uri, foreign);
            }
            OPEN.put(uri, new Opened(opened));
            OPENED.incrementAndGet();
            System.out.println("mod-fs opened uri=" + uri
                    + " n=" + OPENED.get() + " reused=" + REUSED.get());
            return opened;
        }
    }

    /**
     * 归还一个引用；最后一个持有者关闭文件系统。
     *
     * <p>关闭失败**不吞**：它可能意味着有模组还握着流（Windows 上表现为删不掉制品），
     * 那是要让人看见的事实，交给调用方按 {@link IOException} 处理。
     */
    static void release(Path jar) throws IOException {
        Objects.requireNonNull(jar, "jar");
        URI uri = jarUri(jar);
        synchronized (ModJarFileSystems.class) {
            Opened existing = OPEN.get(uri);
            if (existing == null) {
                // 没打开过就没有可还的。这不是错误，但要让日志回答得了「为什么没有 opened 行」。
                System.out.println("mod-fs release-without-open uri=" + uri + " n=" + OPEN.size());
                return;
            }
            existing.holders--;
            if (existing.holders > 0) {
                return;
            }
            OPEN.remove(uri);
            existing.fileSystem.close();
            CLOSED.incrementAndGet();
            System.out.println("mod-fs closed uri=" + uri + " n=" + OPEN.size() + " closed=" + CLOSED.get());
        }
    }

    /** 制品在 zipfs 眼里的 URI：{@code jar:file:/…/x.jar}（不带 {@code !/}——那是条目，不是文件系统）。 */
    static URI jarUri(Path jar) {
        return URI.create("jar:" + jar.toAbsolutePath().normalize().toUri());
    }

    /** 当前仍打开的制品文件系统数（关闭自证行与用例读它）。 */
    static int openCount() {
        return OPEN.size();
    }

    /** 累计打开数。 */
    static int openedCount() {
        return OPENED.get();
    }

    /** 累计复用数。 */
    static int reusedCount() {
        return REUSED.get();
    }

    /**
     * 一次运行的自证行：打开了几个、复用了几个、现在开着几个。
     *
     * <p>必打一行，**哪怕 0 个模组也是 0**：一次启动里「我们没打开过任何制品」与
     * 「打开了但模组没读过」在日志上长得一样，这行是两者唯一的分界。
     */
    public static String summaryLine() {
        return "mod-fs summary opened=" + OPENED.get() + " reused=" + REUSED.get()
                + " open=" + OPEN.size() + " closed=" + CLOSED.get();
    }

    /** 一次运行结束时丢掉计数（自证行按运行算，不按进程算）。 */
    static void resetEvidence() {
        OPENED.set(0);
        REUSED.set(0);
        CLOSED.set(0);
    }
}
