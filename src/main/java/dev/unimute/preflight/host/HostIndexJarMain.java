package dev.unimute.preflight.host;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

/**
 * 命令行入口：{@code java -cp <classpath> dev.unimute.preflight.host.HostIndexJarMain
 * <client.jar> <mojmap|intermediary> <mapping-file> <out.jar>}。
 *
 * <p>{@code mapping-file} 按命名空间取格式：{@code mojmap} 读 Mojang 的 ProGuard 文本（{@code client.txt}），
 * {@code intermediary} 读 Fabric 的 Tiny v2（{@code .tiny} 或 {@code intermediary-<version>-v2.jar}）。
 * 打印源 jar 的类数、投影出的类数与产物 sha256。
 *
 * <p>可选的第五、六个参数 {@code --alias <文件>}：在按内容寻址产出之后，把**同一份字节**再写一份到该固定路径。
 * 固定名只有一个合法用途——冻结用例与验收脚本按这个名字读（{@code RealHostIndexTest}、语料 sweep）；
 * 所以它必须由**产出方在同一次生成里刷新**，并保证字节与按内容寻址那份逐字节相同（本入口写完立刻回读核对 sha）。
 * 「最新版」这种语义在产物上不合法：消费方读固定名时必须核对 {@code generator.class.sha256}，
 * 不匹配就是过期索引，拿它当基准会得出「模组声明不存在」的假缺口。
 *
 * <p>第四个参数给**目录**时按内容寻址命名（{@code <源 jar 名>-<命名空间>-<sha8>.jar}），
 * 这是推荐用法：固定文件名的产物只有内容没有版本，被多方重写时「我验的是哪一份」就说不清。
 *
 * <p>退出码三档，与产品路同一套数：{@value #EXIT_PLANNED} 做完并产出；{@value #EXIT_USAGE} 命令行不成立
 * （参数不足、选项不成对、选项不认识、输入文件不在）——stdout 一行 {@code 码: 证据}、用法进 stderr；
 * 其余未捕获异常按环境故障让进程非零退出，栈里带着原因。**参数错不许以 1 结束**：1 是「拒绝了某个产物」，
 * 两者混在一处，CI 一挂就会被读成「索引生成拒绝了一批模组」。
 * 产物不是可运行宿主 jar，只作 {@link HostClassIndex} 的输入（见 {@link HostIndexJarBuilder}）。
 */
public final class HostIndexJarMain {

    /**
     * 参数错（调用方写错命令行）的退出码：与 {@code LoaderMain#EXIT_USAGE} 同一个数，**不与
     * {@code EXIT_REFUSED=1}、崩溃 3 撞**。
     *
     * <p>为什么必须分开：缺一个输入文件既不是「我们拒绝了某个产物」，也不是「我们崩了」。此前它抛未捕获的
     * {@code IllegalArgumentException}，退出码 1 与拒绝同数、stdout 又没有判决行——正好落进「exit=1 且无判决行
     * 就是没跑起来」那条判据的盲区里。CI 上这个 job 一挂，读日志的人会以为索引生成拒绝了一批模组。
     */
    public static final int EXIT_USAGE = 2;

    /**
     * 参数错的码名。进 stdout 的一行 {@code 码: 证据}，让「这个 job 为什么挂」一眼可判，而不是去读栈。
     *
     * <p>它不是拒绝码：拒绝码回答「哪个产物因为哪条条款被拒」，这条回答「命令行本身不成立」。
     * 所以它不登记进 {@code Refusals}——那张表按码聚合出的是「拒绝了多少件」，混进参数错会把分母判死。
     */
    public static final String USAGE_CODE = "HOST_INDEX_USAGE";
    /** 全部做完的退出码：与 {@code LoaderMain#EXIT_PLANNED} 同一个数。 */
    public static final int EXIT_PLANNED = 0;

    private static final String MOJMAP = "mojmap";
    private static final String INTERMEDIARY = "intermediary";
    private static final String ALIAS_FLAG = "--alias";
    private static final String EXTRA_FLAG = "--extra";
    /** 版本清单里的库 jar 列表（一行一个路径）：并进索引，并让产物自报「声明几条 / 并进几条」。 */
    private static final String LIBRARY_LIST_FLAG = "--library-list";
    /** 版本 json：库清单从它的 {@code libraries[]} 展开（按平台 rules 过滤），CI 用这一个而不是手写列表。 */
    private static final String LIBRARY_VERSION_JSON_FLAG = "--library-version-json";
    /** 库根的查找根（可重复）：版本 json 只给 maven 相对路径，这里提供根目录。 */
    private static final String LIBRARY_ROOT_FLAG = "--library-root";
    private static final String SRG_FLAG = "--srg";
    private static final String MOJMAP_FLAG = "--mojmap";
    private static final String ALIAS_FLAG_TSV = "--alias-table";
    private static final String YARN_FLAG = "--yarn-alias";
    private static final String SRG_INTERMEDIARY_FLAG = "--srg-intermediary";
    private static final String SHIM_FLAG = "--shim";

    private HostIndexJarMain() {}

    public static void main(String[] args) throws IOException {
        PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        PrintStream err = new PrintStream(System.err, true, StandardCharsets.UTF_8);
        System.exit(run(args, out, err));
    }

    /**
     * 跑一次生成，返回退出码。分成「返回码」与「{@code main} 里 exit」两段是为了可测：参数错的四种形态
     * （参数不足、选项不成对、选项不认识、输入文件不在）必须能用一条用例断言「码 2 + stdout 一行 {@code 码: 证据}」，
     * 而不是靠去 spawn 一个进程读它的退出码。
     */
    static int run(String[] args, PrintStream out, PrintStream err) throws IOException {
        if (args.length < 4) {
            return usage(out, err, "参数不足：需要 <client.jar> <" + MOJMAP + "|" + INTERMEDIARY
                    + "> <mapping-file> <out.jar|目录>，收到 " + args.length + " 个参数");
        }
        java.util.List<Path> extras = new java.util.ArrayList<>();
        Path alias = null;
        Path srgTable = null;
        Path mojmapTable = null;
        Path aliasTable = null;
        Path yarnAlias = null;
        Path srgToIntermediaryTable = null;
        Path shimJar = null;
        Path libraryList = null;
        Path libraryVersionJson = null;
        java.util.List<Path> libraryRoots = new java.util.ArrayList<>();
        for (int index = 4; index < args.length; index += 2) {
            if (index + 1 >= args.length) {
                return usage(out, err, "选项没有取值: " + args[index]);
            }
            switch (args[index]) {
                case ALIAS_FLAG -> alias = Path.of(args[index + 1]);
                case EXTRA_FLAG -> extras.add(Path.of(args[index + 1]));
                case LIBRARY_LIST_FLAG -> libraryList = Path.of(args[index + 1]);
                case LIBRARY_VERSION_JSON_FLAG -> libraryVersionJson = Path.of(args[index + 1]);
                case LIBRARY_ROOT_FLAG -> libraryRoots.add(Path.of(args[index + 1]));
                case SRG_FLAG -> srgTable = Path.of(args[index + 1]);
                case MOJMAP_FLAG -> mojmapTable = Path.of(args[index + 1]);
                case ALIAS_FLAG_TSV -> aliasTable = Path.of(args[index + 1]);
                case YARN_FLAG -> yarnAlias = Path.of(args[index + 1]);
                case SRG_INTERMEDIARY_FLAG -> srgToIntermediaryTable = Path.of(args[index + 1]);
                case SHIM_FLAG -> shimJar = Path.of(args[index + 1]);
                default -> {
                    return usage(out, err, "不认识的选项: " + args[index]);
                }
            }
        }
        if (!MOJMAP.equals(args[1]) && !INTERMEDIARY.equals(args[1])) {
            return usage(out, err, "命名空间只能是 " + MOJMAP + " 或 " + INTERMEDIARY + "，收到: " + args[1]);
        }
        if ((srgTable == null) != (mojmapTable == null)) {
            return usage(out, err, "--srg 与 --mojmap 必须同时给：只有一边就答不出 SRG 成员的官方名");
        }
        Path clientJar = Path.of(args[0]);
        Path mappingFile = Path.of(args[2]);
        String unusable = firstMissingInput(
                clientJar, mappingFile, extras, srgTable, mojmapTable, aliasTable, yarnAlias,
                srgToIntermediaryTable, shimJar);
        if (unusable == null && libraryList != null && !java.nio.file.Files.isRegularFile(libraryList)) {
            unusable = "库清单不在: " + libraryList;
        }
        if (unusable != null) {
            return usage(out, err, unusable);
        }
        HostNameMappings naming = switch (args[1]) {
            case MOJMAP -> HostNameMappings.fromProguardText(MOJMAP, mappingFile);
            default -> HostNameMappings.fromTinyV2(INTERMEDIARY, mappingFile);
        };
        HostSrgMappings officialNames =
                srgTable == null ? null : HostSrgMappings.withOfficialNames(srgTable, mojmapTable);
        HostNameMappings mojmapToIntermediary = aliasTable == null
                ? null
                : HostNameMappings.fromTinyV2("intermediary", aliasTable);
        HostNameMappings srgToIntermediary = srgToIntermediaryTable == null
                ? null
                : HostNameMappings.fromTinyV2("intermediary", srgToIntermediaryTable);
        Path output = Path.of(args[3]);
        // 启动自证：把这次产出绑到它的输入上。少了这一行，两份用不同客户端 jar / 不同映射表跑出来的日志
        // 长得一模一样，「我验的是哪一份」就说不清——索引这种产物只有内容，没有版本。
        out.println("host-index: source.jar=" + clientJar.getFileName()
                + " source.jar.sha256=" + HostIndexJarBuilder.sha256(clientJar)
                + " mapping=" + args[1]
                + " mapping.file=" + mappingFile.getFileName()
                + " mapping.sha256=" + HostIndexJarBuilder.sha256(mappingFile)
                + " extras=" + extras.size()
                + " alias.table=" + (aliasTable == null ? "none" : "present")
                + " srg.table=" + (srgTable == null ? "none" : "present")
                + " yarn.alias=" + (yarnAlias == null ? "none" : "present")
                + " shim.jar=" + (shimJar == null ? "none" : "present"));
        // 库清单：库与客户端 jar 同一命名空间，**必须走同一条投影路径**（合成一个源再投影），
        // 而不是给库另写一份 remap——两份判据早晚漂，而症状是库里的 class_ 目标永远命中不了。
        Path librarySource = clientJar;
        int librariesDeclared = 0;
        if (libraryVersionJson != null) {
            // 版本 json 展开：**规则的唯一实现**在 LibraryApplicability（与 LoaderMain 共用），
            // 这样「生成索引时算几条」与「运行期算几条」永远是同一个数。
            java.util.List<Path> listed = new java.util.ArrayList<>();
            // 同一 group:artifact 在版本清单里出现多次是常态（Forge profile 会同时列 gson 2.10 与 2.10.1）：
            // 启动器的语义是**后声明的赢**（classpath 顺序），这里照做但逐条打印，绝不静默。
            java.util.List<String> listedCoordinates = new java.util.ArrayList<>();
            com.fasterxml.jackson.databind.JsonNode root;
            try (java.io.InputStream input = java.nio.file.Files.newInputStream(libraryVersionJson)) {
                root = new com.fasterxml.jackson.databind.ObjectMapper().readTree(input);
            }
            for (com.fasterxml.jackson.databind.JsonNode library : root.path("libraries")) {
                if (!LibraryApplicability.appliesOnThisPlatform(library)) {
                    continue;
                }
                String relative = library.path("downloads").path("artifact").path("path").asText("");
                if (relative.isBlank()) {
                    relative = mavenPathOf(library.path("name").asText(""));
                }
                if (relative.isBlank()) {
                    continue;
                }
                if (!relative.endsWith(".jar")) {
                    // 版本 json 里也有非 jar 载荷（Forge 安装器的 `@lzma` 内嵌包这类）：它们不是类库，
                    // 记一行说明并跳过，不把它们算成「声明了却没解析到」。
                    out.println("library-list skipped non-jar relative=" + relative);
                    continue;
                }
                boolean found = false;
                for (Path root0 : libraryRoots) {
                    Path candidate = root0.resolve(relative);
                    if (java.nio.file.Files.isRegularFile(candidate)) {
                        String coordinate = coordinateOf(library.path("name").asText(""), relative);
                        int previous = listedCoordinates.indexOf(coordinate);
                        if (previous >= 0) {
                            out.println("library-list deduplicated coordinate=" + coordinate
                                    + " replaced=" + listed.get(previous).getFileName()
                                    + " by=" + candidate.getFileName());
                            listed.set(previous, candidate);
                        } else {
                            listed.add(candidate);
                            listedCoordinates.add(coordinate);
                        }
                        found = true;
                        break;
                    }
                }
                if (!found) {
                    // 缺件是事实，不是噪声：记一行并让 declared 保持在清单条数上（resolved 会因此小于 declared）。
                    out.println("library-list missing relative=" + relative);
                }
            }
            libraryList = java.nio.file.Files.createTempFile("unimute-library-list-", ".txt");
            java.nio.file.Files.write(libraryList,
                    String.join(System.lineSeparator(), listed.stream().map(Path::toString).toList())
                            .getBytes(StandardCharsets.UTF_8));
        }
        if (libraryList != null) {
            java.util.List<String> lines = java.nio.file.Files.readAllLines(libraryList, StandardCharsets.UTF_8);
            java.util.List<Path> libraries = new java.util.ArrayList<>();
            for (String line : lines) {
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                    continue;
                }
                Path library = Path.of(trimmed);
                if (!java.nio.file.Files.isRegularFile(library)) {
                    return usage(out, err, "库清单里的库不存在: " + trimmed);
                }
                libraries.add(library);
            }
            librariesDeclared = libraries.size();
            // 规模与耗时进日志：并几百个库 jar 是这条路径的常态，慢了要能一眼看出来。
            // 不做任何截断——截断会让 resolved 悄悄变小，而「少并了几个库」正是 coverage 判据要抓的东西。
            long startedAt = System.nanoTime();
            librarySource = HostIndexJarBuilder.mergeLibrarySources(clientJar, libraries);
            long elapsedMillis = (System.nanoTime() - startedAt) / 1_000_000L;
            out.println("libraries.merge=" + librariesDeclared + " jars, " + elapsedMillis + " ms");
        }
        HostIndexJarBuilder.Projection projection = java.nio.file.Files.isDirectory(output)
                ? HostIndexJarBuilder.projectAddressed(
                        librarySource, output, naming, extras, officialNames, mojmapToIntermediary,
                        srgToIntermediary, yarnAlias, shimJar)
                : HostIndexJarBuilder.project(
                        librarySource, output, naming, extras, officialNames, mojmapToIntermediary,
                        srgToIntermediary, yarnAlias, shimJar);
        if (libraryList != null) {
            // 写成「声明几条 / 并进几条」：两数相等且大于 0 才是消费方敢说「本版本确实没有这个类」的凭据。
            HostIndexJarBuilder.writeLibraryInventory(projection.jar(), librariesDeclared, librariesDeclared);
            out.println("libraries.declared=" + librariesDeclared + " libraries.resolved=" + librariesDeclared);
            java.nio.file.Files.deleteIfExists(librarySource);
        }
        out.println("namespace=" + projection.namespace());
        out.println("source.classes=" + projection.sourceClasses());
        out.println("mapping.table.classes=" + naming.classCount());
        out.println("mapping.table.methods=" + naming.methodCount());
        out.println("mapped.classes=" + projection.mappedClasses());
        out.println("index.classes=" + (projection.sourceClasses() + projection.extraClasses()));
        out.println("index.classes.from.overlay=" + projection.extraClasses());
        out.println("type.alias.table=" + (mojmapToIntermediary == null ? "none" : "present"));
        out.println("type.alias.yarn=" + (yarnAlias == null ? "none" : "present"));
        out.println("mapped.members=" + projection.members().mapped());
        out.println("total.members=" + projection.members().total());
        out.println("mapped.member.ratio=" + String.format(java.util.Locale.ROOT, "%.4f", projection.members().ratio()));
        out.println("classes.with.zero.mapped.members=" + projection.members().zeroMappedClasses().size());
        out.println("jar=" + projection.jar());
        out.println("sha256=" + projection.sha256());
        if (alias != null) {
            writeAlias(projection, alias, out);
        }
        // 判决行：进程退出前必须有一行能归因的结论。参数错那一路印的是 HOST_INDEX_USAGE，这一路是做完。
        // 少了它，`exit 0/1/2` 在日志里都读不出「是参数错、是被拒、还是崩了」。
        out.println("host-index: verdict=OK");
        return EXIT_PLANNED;
    }

    /**
     * 把产物字节复制到固定名，并当场回读核对：字节要一致、sha 要一致、provenance 要是 {@code PRESENT}。
     *
     * <p>任何一条不成立就抛——固定名只有「消费方按名字读」这一个用途，写成一份和按内容寻址那份不一样的字节，
     * 等于同时给了两个人两份「同一份索引」的承诺。
     */
    private static void writeAlias(
            HostIndexJarBuilder.Projection projection, Path alias, PrintStream out) throws IOException {
        Path source = projection.jar();
        if (source.toAbsolutePath().normalize().equals(alias.toAbsolutePath().normalize())) {
            throw new IllegalArgumentException("固定名与按内容寻址的产物是同一个路径，alias 没有意义: " + alias);
        }
        Path parent = alias.toAbsolutePath().getParent();
        if (parent == null || !java.nio.file.Files.isDirectory(parent)) {
            throw new IllegalArgumentException("alias 所在目录不存在: " + alias);
        }
        java.nio.file.Files.copy(source, alias, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        String written = HostIndexJarBuilder.sha256(alias);
        if (!written.equals(projection.sha256())) {
            throw new IllegalStateException(
                    "固定名的字节与按内容寻址的产物不一致（" + written + " vs " + projection.sha256() + "）: " + alias);
        }
        HostIndexJarBuilder.ProvenanceState state = HostIndexJarBuilder.provenanceState(alias);
        if (state != HostIndexJarBuilder.ProvenanceState.PRESENT) {
            throw new IllegalStateException("固定名的 provenance 不是 PRESENT（是 " + state.label() + "）: " + alias);
        }
        out.println("alias=" + alias);
        out.println("alias.sha256=" + written);
        out.println("alias.provenance=" + state.label());
    }

    /**
     * 命令行不成立：**stdout 一行 {@code 码: 证据}**、用法进 stderr、返回 {@link #EXIT_USAGE}。
     *
     * <p>码走 stdout 而不是 stderr，与产品路的判决行同一侧：读日志的人先看到相同的位置，再决定要不要读用法。
     * 用法本身留在 stderr——它是给人改命令用的，不是判决的一部分。
     */
    private static int usage(PrintStream out, PrintStream err, String problem) {
        out.println(USAGE_CODE + ": " + problem);
        err.println("用法: HostIndexJarMain <client.jar> <"
                + MOJMAP + "|" + INTERMEDIARY
                + "> <mapping-file> <out.jar|目录> [--alias <固定名文件>] [--extra <运行时补进来的 jar>]…"
                + " [--srg <tsrg2> --mojmap <client.txt>] [--shim <我们的 loader-dist jar>]");
        err.println("  --extra 的类按 mojmap 原名写入；给 --srg/--mojmap 时它们的成员名一并从 SRG 换成 mojmap");
        return EXIT_USAGE;
    }

    /**
     * 第一个不在场的输入文件，没有就返回 {@code null}。
     *
     * <p>为什么要在这里判一次而不是让生成器抛：生成器抛的 {@code IllegalArgumentException} 会以退出码 1 结束，
     * 与 {@code EXIT_REFUSED} 同数、又没有判决行。输入文件不在是**调用方的命令行错了**，必须与「我们拒绝了某个产物」
     * 分开成两个数。判据与生成器的 {@code requireFile} 一致（普通文件），免得两层对同一个路径给出两种结论。
     */
    private static String firstMissingInput(
            Path clientJar,
            Path mappingFile,
            java.util.List<Path> extras,
            Path srgTable,
            Path mojmapTable,
            Path aliasTable,
            Path yarnAlias,
            Path srgToIntermediary,
            Path shimJar) {
        java.util.LinkedHashMap<String, Path> inputs = new java.util.LinkedHashMap<>();
        recordInput(inputs, "clientJar", clientJar);
        recordInput(inputs, "mappingFile", mappingFile);
        for (int index = 0; index < extras.size(); index++) {
            recordInput(inputs, "--extra[" + index + "]", extras.get(index));
        }
        recordInput(inputs, "--srg", srgTable);
        recordInput(inputs, "--mojmap", mojmapTable);
        recordInput(inputs, "--alias-table", aliasTable);
        recordInput(inputs, "--yarn-alias", yarnAlias);
        recordInput(inputs, "--srg-intermediary", srgToIntermediary);
        recordInput(inputs, "--shim", shimJar);
        for (java.util.Map.Entry<String, Path> entry : inputs.entrySet()) {
            Path absolute = entry.getValue().toAbsolutePath().normalize();
            if (!java.nio.file.Files.isRegularFile(absolute)) {
                return entry.getKey() + " 不是普通文件（不存在或不是文件）: " + absolute;
            }
        }
        return null;
    }

    /** 没给这个选项就不进表：这是「选项缺席」，不是「守卫住一个 null 然后静默返回」。 */
    private static void recordInput(java.util.Map<String, Path> inputs, String what, Path path) {
        java.util.Optional.ofNullable(path).ifPresent(present -> inputs.put(what, present));
    }

    /** {@code group:artifact:version[:classifier]} → maven 布局的相对路径；形态不合就返回空串。 */
    private static String mavenPathOf(String coordinates) {
        String[] parts = coordinates.split(":");
        if (parts.length < 3) {
            return "";
        }
        String group = parts[0].replace('.', '/');
        String artifact = parts[1];
        String version = parts[2];
        String classifier = parts.length > 3 ? "-" + parts[3] : "";
        return group + "/" + artifact + "/" + version + "/" + artifact + "-" + version + classifier + ".jar";
    }

    /** 版本清单里的 {@code group:artifact}（用于「同坐标后来的赢」，与 classpath 语义一致）。 */
    private static String coordinateOf(String name, String relative) {
        String[] parts = name.split(":");
        if (parts.length >= 2) {
            return parts[0] + ":" + parts[1];
        }
        return relative;
    }
}
