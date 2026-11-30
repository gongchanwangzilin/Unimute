package dev.unimute.convert.classification;

import dev.unimute.convert.LoaderClaims.Format;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * 制品路径 → 「这个目录属于哪个加载器」（第一级来源）。
 *
 * <h2>顺序</h2>
 *
 * <ol>
 *   <li><b>路径里就有版本 id</b>：{@code <游戏根>/versions/<id>/mods/x.jar}。这是 PCL2 与 HMCL 打开版本隔离后的
 *       标准布局（HMCL 文档：*「开启版本隔离后，你实际的游戏目录被切换到了 {@code .minecraft/versions/游戏版本名称}」*），
 *       不需要任何启动器清单就已经确定版本 id。</li>
 *   <li><b>路径里没有</b>（{@code <游戏根>/mods/x.jar}）：问启动器「这个目录当前选的是哪个版本」——
 *       官方 {@code launcher_profiles.json} → HMCL {@code hmcl.json}。PCL2 的 {@code Setup.ini} 给不出版本 id
 *       （只有内部索引），所以它只用于定位游戏目录，之后走「目录里只有一个版本」这一条窄路。</li>
 *   <li>任一步拿不到 → {@link InstanceEvidence#unknown()}，<b>不猜</b>，由调用方降级到字节证据。</li>
 * </ol>
 *
 * <h2>读不到与读坏了是两件事</h2>
 *
 * <p>「文件不在」「这条对不上这个目录」「值是我们解析不了的变量」都是正常状态，安静降级并留一行观测；
 * 「文件在但读不了」是<b>加载器侧的读取缺陷</b>，抛出带文件路径的异常并甩给装配点，
 * 不在这里吞掉——把它们合并成同一个空值，就再也分不清「没有证据」和「我们没读到」。
 */
public final class InstanceLocator {

    /** 从制品往上找实例根的最大层数：模组目录之上通常不超过 4 层。 */
    private static final int MAX_ASCENT = 6;

    private InstanceLocator() {}

    /**
     * 一次定位的结果。
     *
     * @param evidence     可用的实例证据；没有就是 {@link InstanceEvidence#unknown()}
     * @param observations 必须出现在诊断输出里的行
     */
    public record Located(InstanceEvidence evidence, List<String> observations) {

        public Located {
            observations = List.copyOf(observations);
        }
    }

    /** 只取结论。 */
    public static InstanceEvidence evidence(Path artifact) throws java.io.IOException {
        return locate(artifact).evidence();
    }

    /**
     * 定位并带上诊断行。
     *
     * <p>「文件不在 / 对不上这个目录 / 值是变量名」都在内部安静降级并留观测行；
     * 只有「文件在但读不了」会抛出（带文件路径）。装配点应当把它记成一行降级观测并继续，
     * <b>不许因此拒绝任何模组</b>——那会把启动器的问题算到制品头上。
     */
    public static Located locate(Path artifact) throws java.io.IOException {
        Path absolute = artifact.toAbsolutePath().normalize();
        List<String> observations = new ArrayList<>();
        Optional<InstanceRef> inPath = versionInPath(absolute, observations);
        Optional<InstanceRef> instance = inPath.isPresent() ? inPath : fromLauncherManifests(absolute, observations);
        if (instance.isEmpty()) {
            return new Located(InstanceEvidence.unknown(), observations);
        }
        return installed(instance.get(), observations);
    }

    /** {@code …/versions/<id>/…} 形态：版本 id 与游戏根都能直接读出来。 */
    private static Optional<InstanceRef> versionInPath(Path artifact, List<String> observations) {
        Path current = artifact.getParent();
        for (int depth = 0; depth < MAX_ASCENT && current != null; depth++) {
            Path parent = current.getParent();
            if (parent != null && parent.getFileName() != null && parent.getFileName().toString().equals("versions")) {
                Path root = parent.getParent();
                String versionId = current.getFileName() == null ? "" : current.getFileName().toString();
                if (root != null && !versionId.isEmpty() && Files.isDirectory(root)) {
                    observations.add("INSTANCE_FROM_PATH root=" + root + " versionId=" + versionId);
                    return Optional.of(new InstanceRef(
                            root, versionId, launcherOf(root), InstanceEvidence.Source.VERSION_JSON));
                }
            }
            current = parent;
        }
        return Optional.empty();
    }

    /** {@code <游戏根>/mods/…} 形态：版本 id 只能问启动器。 */
    private static Optional<InstanceRef> fromLauncherManifests(Path artifact, List<String> observations)
            throws java.io.IOException {
        Optional<Path> root = gameRootOf(artifact, observations);
        Optional<InstanceRef> resolved = Optional.empty();
        if (root.isPresent()) {
            Path gameRoot = root.get();
            Optional<String> versionId = selectedVersion(gameRoot, observations);
            if (versionId.isPresent()) {
                resolved = Optional.of(new InstanceRef(
                        gameRoot, versionId.get(), launcherOf(gameRoot), InstanceEvidence.Source.LAUNCHER_PROFILE));
            }
        }
        return resolved;
    }

    /** 制品往上第一个看起来像游戏根目录的祖先（含 {@code mods/} 或 {@code versions/}）。 */
    private static Optional<Path> gameRootOf(Path artifact, List<String> observations) {
        Path current = artifact.getParent();
        for (int depth = 0; depth < MAX_ASCENT && current != null; depth++) {
            if (Files.isDirectory(current.resolve("mods")) || Files.isDirectory(current.resolve("versions"))) {
                observations.add("INSTANCE_ROOT root=" + current);
                return Optional.of(current);
            }
            current = current.getParent();
        }
        observations.add("INSTANCE_NONE artifact=" + artifact + "：不在任何可识别的实例目录里");
        return Optional.empty();
    }

    private static Optional<String> selectedVersion(Path gameRoot, List<String> observations)
            throws java.io.IOException {
        OfficialProfiles.Result official = OfficialProfiles.read(gameRoot);
        observations.addAll(official.observations());
        if (official.versionId().isPresent()) {
            return official.versionId();
        }
        HmclConfig.Result hmcl = HmclConfig.read(gameRoot);
        observations.addAll(hmcl.observations());
        if (hmcl.versionId().isPresent()) {
            return hmcl.versionId();
        }
        Pcl2Setup.read(gameRoot).ifPresent(setup -> observations.addAll(Pcl2Setup.observations(setup)));
        observations.add("INSTANCE_VERSION_UNRESOLVED gameRoot=" + gameRoot
                + "：PCL2 的 Setup.ini 只有内部版本索引（不是版本 id），没有别的清单能定版本");
        return singleVersionDirectory(gameRoot, observations);
    }

    /**
     * 唯一的窄路：目录里正好只有一个版本，就用它。
     *
     * <p>严格说这不是「启动器说选了这个」，而是「没有第二个可能」——所以观测行把它写成
     * {@code INSTANCE_ONLY_ONE_VERSION}，与「启动器明确指定」区分开。
     */
    private static Optional<String> singleVersionDirectory(Path gameRoot, List<String> observations) {
        Path versions = gameRoot.resolve("versions");
        if (!Files.isDirectory(versions)) {
            return Optional.empty();
        }
        try (Stream<Path> entries = Files.list(versions)) {
            List<String> versionsPresent = entries.filter(Files::isDirectory)
                    .map(path -> path.getFileName().toString())
                    .sorted()
                    .toList();
            if (versionsPresent.size() == 1) {
                observations.add("INSTANCE_ONLY_ONE_VERSION versionId=" + versionsPresent.get(0));
                return Optional.of(versionsPresent.get(0));
            }
            observations.add("INSTANCE_MANY_VERSIONS count=" + versionsPresent.size()
                    + " versions=" + versionsPresent + "：没有清单指认，不许挑一个");
            return Optional.empty();
        } catch (java.io.IOException broken) {
            throw new IllegalStateException("列不出实例的 versions 目录：" + versions, broken);
        }
    }

    /** 读版本 json 判家族。判不出来就返回 unknown（观测行带着原因）。 */
    private static Located installed(InstanceRef ref, List<String> observations) throws java.io.IOException {
        VersionJsonLoader.Result result = VersionJsonLoader.read(ref.versionDirectory(), ref.versionId());
        observations.addAll(result.observations());
        return result.install()
                .map(install -> new Located(
                        new InstanceEvidence(
                                ref.root().toString(), java.util.Optional.of(toFormat(install.family())), ref.source()),
                        withBasis(observations, install)))
                .orElseGet(() -> new Located(InstanceEvidence.unknown(), observations));
    }

    private static List<String> withBasis(List<String> observations, Install install) {
        List<String> lines = new ArrayList<>(observations);
        lines.add("INSTANCE_LOADER marker=" + install.marker() + " loader=" + install.loader());
        return lines;
    }

    private static Format toFormat(LoaderFamily family) {
        return switch (family) {
            case FABRIC -> Format.FABRIC;
            case FORGE -> Format.FORGE;
            case NEOFORGE -> Format.NEOFORGE;
        };
    }

    /** 这个实例是哪个启动器管的：只用于判定行的可读性。 */
    private static InstanceRef.Launcher launcherOf(Path gameRoot) {
        if (Pcl2Setup.setupFile(gameRoot).isPresent()) {
            return InstanceRef.Launcher.PCL2;
        }
        if (HmclConfig.configFile(gameRoot).isPresent()) {
            return InstanceRef.Launcher.HMCL;
        }
        if (Files.isRegularFile(gameRoot.resolve(OfficialProfiles.FILE_NAME))) {
            return InstanceRef.Launcher.OFFICIAL;
        }
        return InstanceRef.Launcher.UNKNOWN;
    }
}
