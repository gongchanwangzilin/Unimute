package net.minecraftforge.fml.loading;

import dev.unimute.host.FabricModIndex;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;

/**
 * Forge 的加载期目录枚举（对标 {@code net.minecraftforge:fmlloader:1.20.1-47.4.28} 里同名类，
 * 逐成员按 {@code javap -p -c} 读真字节码写成）。
 *
 * <p>上游语义（字节码逐条对过）：枚举构造器把相对路径一次性算出来，
 * {@link #loadAbsolutePaths(Path)} 把它挂到启动目录下、目录项顺手建出来，
 * {@link #get()} 返回那个绝对路径、{@link #relative()} 返回相对路径。
 * 上游把 {@code config} 与 {@code fml.toml} 当**互相独立的两条相对路径**（{@code CONFIGDIR("config")}、
 * {@code FMLCONFIG(false, CONFIGDIR, "fml.toml")}），不是 {@code config/fml.toml} 的两段拼接——
 * 这一条容易凭印象写反，这里按字节码的 {@code static {}} 写。
 *
 * <p><b>已实现</b>：{@link #GAMEDIR}、{@link #MODSDIR}、{@link #CONFIGDIR}、{@link #FMLCONFIG}、
 * {@link #relative()}、{@link #get()}、{@link #getOrCreateGameRelativePath(Path)}、{@link #loadAbsolutePaths(Path)}。
 *
 * <p><b>未实现</b>：上游的 {@code setup(cpw.mods.modlauncher.api.IEnvironment)}。它读的是 ModLauncher
 * 的 {@code IEnvironment.Keys.GAMEDIR}，而我们的运行期没有 ModLauncher（唯一主导原则：上游加载器不进运行期）。
 * 声明一个参数类型在我们这里不存在的成员，会让同名不同描述符的调用看起来链接得上、实际仍是
 * {@code NoSuchMethodError}，所以宁可不声明；启动目录改由 {@link #loadAbsolutePaths(Path)} 由宿主喂进来。
 *
 * <p><b>与上游的形态差异（写在明面上）</b>：上游要求先 {@code setup}/{@code loadAbsolutePaths}，
 * 没跑过就 {@code get()} 到 {@code null}。我们在这个形态上**不返回 null**：第一次读且宿主还没喂过启动目录时，
 * 现问一次 {@link FabricModIndex#gameDir()}（宿主的启动目录只有这一个来源），并按同一顺序建目录。
 * 这样「模组在夹具里读 config 目录」不会拿到 null 去 NPE，而宿主真没记录启动目录时仍然是
 * {@link IllegalStateException}（{@code FabricModIndex} 抛的那句），不是静默的 {@code null}。
 */
public enum FMLPaths {

    /** 启动目录本身（上游相对路径是空串）。 */
    GAMEDIR(""),

    /** {@code <gameDir>/mods}。 */
    MODSDIR("mods"),

    /** {@code <gameDir>/config}。 */
    CONFIGDIR("config"),

    /** {@code <gameDir>/fml.toml}——**文件**，不是目录（上游这道构造器 {@code isDirectory=false}）。 */
    FMLCONFIG(false, CONFIGDIR, "fml.toml");

    private final Path relativePath;
    private final boolean isDirectory;
    private Path absolutePath;

    FMLPaths(String... path) {
        this(true, null, path);
    }

    FMLPaths(boolean isDirectory, FMLPaths parent, String... path) {
        this.relativePath = parent == null ? computePath(path) : parent.relativePath.resolve(computePath(path));
        this.isDirectory = isDirectory;
    }

    /** 上游{@code computePath}：第一个元素当父，其余当后续段（{@code Paths.get(String, String...)}）。 */
    private static Path computePath(String... path) {
        return Paths.get(path[0], Arrays.copyOfRange(path, 1, path.length));
    }

    /**
     * 把全部枚举项的绝对路径挂到 {@code rootPath} 下，并按上游顺序对目录项建目录。
     *
     * <p>上游在这里 {@code catch (IOException)} 后抛 {@code new RuntimeException(e)}，我们也一样：
     * 建不出目录是环境问题（磁盘满、权限），吞掉会让第一次写配置时才炸、现场已经没有这里的信息。
     *
     * @param rootPath 启动目录（宿主的 {@code --gameDir}）
     */
    public static void loadAbsolutePaths(Path rootPath) {
        for (FMLPaths path : values()) {
            path.absolutePath = rootPath.resolve(path.relativePath).toAbsolutePath().normalize();
            if (path.isDirectory && !Files.isDirectory(path.absolutePath)) {
                try {
                    Files.createDirectories(path.absolutePath);
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
            }
        }
    }

    /**
     * {@code <gameDir>/<path>}，目录不存在就建（上游同名同义）。
     *
     * @throws RuntimeException 目录建不出来（上游把 {@code IOException} 原样包进来）
     */
    public static Path getOrCreateGameRelativePath(Path path) {
        Path resolved = GAMEDIR.get().resolve(path);
        if (!Files.isDirectory(resolved)) {
            try {
                Files.createDirectories(resolved);
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        }
        return resolved;
    }

    /** 相对启动目录的那一段（上游 {@code relativePath} 原样）。 */
    public Path relative() {
        return relativePath;
    }

    /**
     * 绝对路径。宿主没喂过启动目录时先问 {@link FabricModIndex#gameDir()} 再算（差异见类 javadoc）。
     */
    public Path get() {
        Path resolved = absolutePath;
        if (resolved != null) {
            return resolved;
        }
        synchronized (FMLPaths.class) {
            if (absolutePath == null) {
                loadAbsolutePaths(FabricModIndex.gameDir());
            }
            return absolutePath;
        }
    }
}
