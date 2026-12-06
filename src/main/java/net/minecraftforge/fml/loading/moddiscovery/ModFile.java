package net.minecraftforge.fml.loading.moddiscovery;

import cpw.mods.jarhandling.SecureJar;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileSystem;
import java.nio.file.FileSystemAlreadyExistsException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import net.minecraftforge.forgespi.language.IModFileInfo;
import net.minecraftforge.forgespi.language.IModInfo;
import net.minecraftforge.forgespi.language.ModFileScanData;
import net.minecraftforge.forgespi.locating.IModFile;
import net.minecraftforge.forgespi.locating.IModProvider;

/**
 * 一个模组制品（{@code .jar}）在运行期的视图，对标 Forge 1.20.1-47.4.28 的
 * {@code net.minecraftforge.fml.loading.moddiscovery.ModFile}（上游 {@code javap -p} 原文：
 * {@code public class ModFile implements net.minecraftforge.forgespi.locating.IModFile}）。
 *
 * <h2>为什么必须存在</h2>
 *
 * <p>两条链路的返回类型都指名它：{@code LoadingModList#getModFileById(...)} 给
 * {@code ModFileInfo}，{@code ModFileInfo#getFile()} 给本类；而 {@code IModFileInfo#getFile()}
 * 又把它当 {@code IModFile} 交出去（1.20.1 语料里 9 处调用：Patchouli、PuzzlesLib、Steam_Rails）。
 * 类缺席时那条 {@code invokevirtual} 在解析返回类型时就 {@code NoClassDefFoundError}。
 *
 * <h2>答得出什么（真值来源：装载台账里的制品路径）</h2>
 *
 * <ul>
 *   <li>{@link #getFilePath()}、{@link #getFileName()}：本次加载真实打开的那个 jar 路径；</li>
 *   <li>{@link #getModInfos()}、{@link #getModFileInfo()}：这个文件里声明的模组（同一批
 *       {@link IModInfo}，与 {@code ModList#getMods()} 同源）；</li>
 *   <li>{@link #getType()}：{@code MOD}——进这张表的都是模组制品，库与语言提供者不走这里；</li>
 *   <li>{@link #findResource(String...)}：真的去 jar 里找；</li>
 *   <li>{@link #getScanResult()}：真的逐类扫（{@link ModClassScanner}）；</li>
 *   <li>{@link #getSecureJar()}：根路径与模块 URI 都是这个 jar 的真值。</li>
 * </ul>
 *
 * <h2>答不出的（抛，不返回假值）</h2>
 *
 * <ul>
 *   <li>{@link #getLoaders()}：上游返回语言加载器实例（{@code IModLanguageProvider}），我们的接口把这
 *       一栏声明成名字表，而「这个制品声明了哪种语言加载器」在运行期没有承载；</li>
 *   <li>{@link #getProvider()}：定位器（{@code IModProvider}）那一层我们没有——制品是宿主按台账打开的；</li>
 *   <li>{@link #getSubstitutionMap()}：上游用它做资源替换，我们不替换；给空表会被读成「替换过、没有替换物」；</li>
 *   <li>{@link #setSecurityStatus(SecureJar.Status)}：本宿主不校验签名，接受一个「已验证」的等级就是伪造。</li>
 * </ul>
 */
public class ModFile implements IModFile {

    private final Path path;
    private final List<IModInfo> mods;
    private ModFileInfo fileInfo;
    private ModFileScanData scanResult;
    private FileSystem jarFileSystem;
    private SecureJar secureJar;

    /**
     * 只由 {@link net.minecraftforge.fml.loading.LoadingModList} 构造：路径与模组表都来自装载台账，
     * 不接受「先建一个空的、稍后再填」——那种对象在填之前会把「没填」答成「没有」。
     */
    public ModFile(Path path, List<IModInfo> mods) {
        this.path = java.util.Objects.requireNonNull(path, "path");
        this.mods = List.copyOf(java.util.Objects.requireNonNull(mods, "mods"));
    }

    @Override
    public Path getFilePath() {
        return path;
    }

    /** 上游语义：{@code getFilePath().getFileName().toString()}（不含目录）。 */
    @Override
    public String getFileName() {
        return path.getFileName().toString();
    }

    @Override
    public Type getType() {
        return Type.MOD;
    }

    @Override
    public List<IModInfo> getModInfos() {
        return mods;
    }

    /** 这个文件的描述符视图；与 {@link ModFileInfo#getFile()} 指向同一个对象。 */
    @Override
    public ModFileInfo getModFileInfo() {
        synchronized (this) {
            if (fileInfo == null) {
                fileInfo = new ModFileInfo(mods, this);
            }
            return fileInfo;
        }
    }

    /**
     * 在制品里找一条资源。
     *
     * <p>上游语义（{@code ModFile#findResource}）：路径各段拼成 jar 内条目，找到返回可读的 {@link Path}，
     * 找不到返回 {@code null}。这是上游**唯一**用 {@code null} 表示「没有」的成员，模组正靠它分支
     * （{@code if (modFile.findResource("x") != null)}），所以照抄而不是抛。
     *
     * <p>返回的 Path 属于本对象的那个 jar 文件系统：它随进程存活（上游同样把 jar 文件系统开到进程结束），
     * 不要关它——关掉之后模组手里的 Path 会变成 {@code ClosedFileSystemException}。
     */
    @Override
    public Path findResource(String... path) {
        if (path.length == 0) {
            throw new IllegalArgumentException("findResource 至少要一段路径（制品 " + path() + "）");
        }
        FileSystem jar = jarFileSystem();
        Path entry = jar.getPath(String.join("/", path));
        return Files.exists(entry) ? entry : null;
    }

    /**
     * 这个制品的扫描结果：类表 + 类/字段/方法上的注解，由 {@link ModClassScanner} 真扫一遍。
     *
     * <p>上游同样在扫描阶段产出一份并缓存；我们按需产出、产一次，之后读的是同一份——两次调用给出两个
     * 不同对象会让模组之间的 {@code ==} 判断失效。
     */
    @Override
    public ModFileScanData getScanResult() {
        synchronized (this) {
            if (scanResult == null) {
                ModFileScanData scanned = ModClassScanner.scan(path);
                scanned.addModFileInfo(getModFileInfo());
                scanResult = scanned;
            }
            return scanResult;
        }
    }

    /**
     * 模块化视图。上游这一层是 securejarhandler 的 {@code Jar}；我们给出它能答的两项真值：
     * 根路径（这个 jar）与模块 URI（jar 文件系统的根目录 URI，与上游 {@code Jar#getURI()}
     * 取 {@code UnionFileSystem} 根目录 URI 同形）。
     */
    @Override
    public SecureJar getSecureJar() {
        synchronized (this) {
            if (secureJar == null) {
                secureJar = new JarView();
            }
            return secureJar;
        }
    }

    /**
     * @throws UnsupportedOperationException 恒抛：语言加载器实例没有承载。
     *         上游的返回类型是 {@code List<IModLanguageProvider>}，本接口声明成名字表，
     *         而「这个制品声明了哪种语言加载器」在运行期没有可作答的来源。
     */
    @Override
    public List<String> getLoaders() {
        throw new UnsupportedOperationException(
                "ModFile#getLoaders: 本宿主没有语言加载器实例（制品 " + path() + "）；"
                        + "填一个名字表会被模组当成真的加载器列表");
    }

    /**
     * @throws UnsupportedOperationException 恒抛：定位器那一层没有承载——制品由宿主按台账打开，
     *         没有「哪个 locator 找到它」的实体。返回 {@code null} 会被读成「没有定位器」。
     */
    @Override
    public IModProvider getProvider() {
        throw new UnsupportedOperationException(
                "ModFile#getProvider: 本宿主没有定位器（IModProvider）实体（制品 " + path() + "）");
    }

    /**
     * @throws UnsupportedOperationException 恒抛：资源替换表没有承载。
     *         返回 {@code () -> Map.of()} 会被读成「替换过，且没有替换项」。
     */
    @Override
    public Supplier<?> getSubstitutionMap() {
        throw new UnsupportedOperationException(
                "ModFile#getSubstitutionMap: 本宿主不做资源替换（制品 " + path() + "）");
    }

    /**
     * @throws UnsupportedOperationException 恒抛：本宿主不校验签名，接受任何等级都等于替调用方宣称
     *         「这个制品的签名状态是 X」。上游在扫描后由校验器回填，我们没有那一步。
     */
    @Override
    public void setSecurityStatus(SecureJar.Status status) {
        throw new UnsupportedOperationException(
                "ModFile#setSecurityStatus: 本宿主不校验签名，不接受等级 " + status + "（制品 " + path() + "）");
    }

    private String path() {
        return path.toString();
    }

    private FileSystem jarFileSystem() {
        synchronized (this) {
            if (jarFileSystem == null) {
                jarFileSystem = openJar(path);
            }
            return jarFileSystem;
        }
    }

    /** 打开 jar 文件系统；同一路径已被别处打开过就取那一份（关掉别人的会让别人的 Path 失效）。 */
    private static FileSystem openJar(Path jar) {
        java.net.URI uri = java.net.URI.create("jar:" + jar.toUri());
        try {
            return FileSystems.newFileSystem(uri, Map.of());
        } catch (FileSystemAlreadyExistsException alreadyOpen) {
            return reuseOpenJar(jar, uri, alreadyOpen);
        } catch (IOException unreadable) {
            throw new UncheckedIOException("打不开模组文件（制品 " + jar + "）", unreadable);
        }
    }

    /**
     * 路径上已经有一个 jar 文件系统时复用它。
     *
     * <p><b>不复用就已经关掉的那种要抛</b>：把 {@code ClosedFileSystemException} 留给模组手里的 Path，
     * 症状会出现在调用方的 {@code Files.exists} 上，而根因（有人关了我们的 jar）没人看得见。
     */
    private static FileSystem reuseOpenJar(Path jar, java.net.URI uri, RuntimeException alreadyOpen) {
        FileSystem existing;
        try {
            existing = FileSystems.getFileSystem(uri);
        } catch (java.nio.file.FileSystemNotFoundException released) {
            throw new IllegalStateException(
                    "制品的 jar 文件系统刚被关闭，无法复用（制品 " + jar + "）", released);
        }
        if (!existing.isOpen()) {
            throw new IllegalStateException(
                    "制品的 jar 文件系统存在但已关闭，不接受一个失效的根目录（制品 " + jar + "）", alreadyOpen);
        }
        return existing;
    }

    /** {@link SecureJar} 的真值视图：根路径就是 jar，模块 URI 就是 jar 文件系统的根目录 URI。 */
    private final class JarView implements SecureJar {

        @Override
        public Path getRootPath() {
            return path;
        }

        @Override
        public ModuleDataProvider moduleDataProvider() {
            return () -> jarFileSystem().getPath("/").toUri();
        }
    }
}
