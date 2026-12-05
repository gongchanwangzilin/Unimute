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
 * <p>失败一律以未捕获异常结束（进程非零退出，栈里带着原因），不做「打印一句然后继续」的把戏：
 * 与 {@code ContractFreezerMain} 同一口径，失败必须是可判定的退出码，而不是一行日志。
 * 产物不是可运行宿主 jar，只作 {@link HostClassIndex} 的输入（见 {@link HostIndexJarBuilder}）。
 */
public final class HostIndexJarMain {

    private static final int EXIT_USAGE = 2;
    private static final String MOJMAP = "mojmap";
    private static final String INTERMEDIARY = "intermediary";
    private static final String ALIAS_FLAG = "--alias";
    private static final String EXTRA_FLAG = "--extra";
    private static final String SRG_FLAG = "--srg";
    private static final String MOJMAP_FLAG = "--mojmap";
    private static final String ALIAS_FLAG_TSV = "--alias-table";
    private static final String YARN_FLAG = "--yarn-alias";
    private static final String SRG_INTERMEDIARY_FLAG = "--srg-intermediary";
    private static final String SHIM_FLAG = "--shim";

    private HostIndexJarMain() {}

    public static void main(String[] args) throws IOException {
        if (args.length < 4) {
            usage();
            return;
        }
        java.util.List<Path> extras = new java.util.ArrayList<>();
        Path alias = null;
        Path srgTable = null;
        Path mojmapTable = null;
        Path aliasTable = null;
        Path yarnAlias = null;
        Path srgToIntermediaryTable = null;
        Path shimJar = null;
        for (int index = 4; index < args.length; index += 2) {
            if (index + 1 >= args.length) {
                usage();
                return;
            }
            switch (args[index]) {
                case ALIAS_FLAG -> alias = Path.of(args[index + 1]);
                case EXTRA_FLAG -> extras.add(Path.of(args[index + 1]));
                case SRG_FLAG -> srgTable = Path.of(args[index + 1]);
                case MOJMAP_FLAG -> mojmapTable = Path.of(args[index + 1]);
                case ALIAS_FLAG_TSV -> aliasTable = Path.of(args[index + 1]);
                case YARN_FLAG -> yarnAlias = Path.of(args[index + 1]);
                case SRG_INTERMEDIARY_FLAG -> srgToIntermediaryTable = Path.of(args[index + 1]);
                case SHIM_FLAG -> shimJar = Path.of(args[index + 1]);
                default -> {
                    usage();
                    return;
                }
            }
        }
        HostNameMappings naming = switch (args[1]) {
            case MOJMAP -> HostNameMappings.fromProguardText(MOJMAP, Path.of(args[2]));
            case INTERMEDIARY -> HostNameMappings.fromTinyV2(INTERMEDIARY, Path.of(args[2]));
            default -> throw new IllegalArgumentException(
                    "命名空间只能是 " + MOJMAP + " 或 " + INTERMEDIARY + "，收到: " + args[1]);
        };
        if ((srgTable == null) != (mojmapTable == null)) {
            throw new IllegalArgumentException("--srg 与 --mojmap 必须同时给：只有一边就答不出 SRG 成员的官方名");
        }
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
        PrintStream attest = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        attest.println("host-index: source.jar=" + Path.of(args[0]).getFileName()
                + " source.jar.sha256=" + HostIndexJarBuilder.sha256(Path.of(args[0]))
                + " mapping=" + args[1]
                + " mapping.file=" + Path.of(args[2]).getFileName()
                + " mapping.sha256=" + HostIndexJarBuilder.sha256(Path.of(args[2]))
                + " extras=" + extras.size()
                + " alias.table=" + (aliasTable == null ? "none" : "present")
                + " srg.table=" + (srgTable == null ? "none" : "present")
                + " yarn.alias=" + (yarnAlias == null ? "none" : "present")
                + " shim.jar=" + (shimJar == null ? "none" : "present"));
        HostIndexJarBuilder.Projection projection = java.nio.file.Files.isDirectory(output)
                ? HostIndexJarBuilder.projectAddressed(
                        Path.of(args[0]), output, naming, extras, officialNames, mojmapToIntermediary,
                        srgToIntermediary, yarnAlias, shimJar)
                : HostIndexJarBuilder.project(
                        Path.of(args[0]), output, naming, extras, officialNames, mojmapToIntermediary,
                        srgToIntermediary, yarnAlias, shimJar);
        PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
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

    private static void usage() {
        PrintStream err = new PrintStream(System.err, true, StandardCharsets.UTF_8);
        err.println("REFUSED/USAGE: 参数不足或在解析阶段被拒 —— 用法: HostIndexJarMain <client.jar> <"
                + MOJMAP + "|" + INTERMEDIARY
                + "> <mapping-file> <out.jar|目录> [--alias <固定名文件>] [--extra <运行时补进来的 jar>]…"
                + " [--srg <tsrg2> --mojmap <client.txt>] [--shim <我们的 loader-dist jar>]");
        err.println("  --extra 的类按 mojmap 原名写入；给 --srg/--mojmap 时它们的成员名一并从 SRG 换成 mojmap");
        System.exit(EXIT_USAGE);
    }
}
