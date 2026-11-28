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
 * <p>失败一律以未捕获异常结束（进程非零退出，栈里带着原因），不做「打印一句然后继续」的把戏：
 * 与 {@code ContractFreezerMain} 同一口径，失败必须是可判定的退出码，而不是一行日志。
 * 产物不是可运行宿主 jar，只作 {@link HostClassIndex} 的输入（见 {@link HostIndexJarBuilder}）。
 */
public final class HostIndexJarMain {

    private static final int EXIT_USAGE = 2;
    private static final String MOJMAP = "mojmap";
    private static final String INTERMEDIARY = "intermediary";

    private HostIndexJarMain() {}

    public static void main(String[] args) throws IOException {
        if (args.length != 4) {
            PrintStream err = new PrintStream(System.err, true, StandardCharsets.UTF_8);
            err.println("用法: HostIndexJarMain <client.jar> <" + MOJMAP + "|" + INTERMEDIARY + "> <mapping-file> <out.jar>");
            System.exit(EXIT_USAGE);
            return;
        }
        HostNameMappings naming = switch (args[1]) {
            case MOJMAP -> HostNameMappings.fromProguardText(MOJMAP, Path.of(args[2]));
            case INTERMEDIARY -> HostNameMappings.fromTinyV2(INTERMEDIARY, Path.of(args[2]));
            default -> throw new IllegalArgumentException(
                    "命名空间只能是 " + MOJMAP + " 或 " + INTERMEDIARY + "，收到: " + args[1]);
        };
        HostIndexJarBuilder.Projection projection =
                HostIndexJarBuilder.project(Path.of(args[0]), Path.of(args[3]), naming);
        PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        out.println("namespace=" + projection.namespace());
        out.println("source.classes=" + projection.sourceClasses());
        out.println("mapped.classes=" + naming.classCount());
        out.println("mapped.methods=" + naming.methodCount());
        out.println("index.classes=" + projection.mappedClasses());
        out.println("jar=" + projection.jar());
        out.println("sha256=" + projection.sha256());
    }
}
