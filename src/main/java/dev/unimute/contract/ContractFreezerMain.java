package dev.unimute.contract;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

/**
 * 命令行入口：{@code ContractFreezerMain [仓库根]}，等价于
 * {@code ./gradlew freezeContract -PcontractChangeReason="..."}。
 *
 * <p>只应由主 AI 在修改契约后运行。理由缺失时**不写任何文件**并以非零码退出：
 * 本仓库无法验证执行者身份，唯一能做的是不让重算变成静默动作——理由会被写进清单的 {@code lastChange}。
 */
public final class ContractFreezerMain {

    private ContractFreezerMain() {}

    public static void main(String[] args) throws IOException {
        Path repositoryRoot = args.length > 0 ? Path.of(args[0]) : ClauseRegistry.resolveRepositoryRoot();
        String reason = System.getProperty("contract.change.reason", "");
        if (reason.isBlank()) {
            PrintStream err = new PrintStream(System.err, true, StandardCharsets.UTF_8);
            err.println("REFUSED/USAGE: 拒绝重算冻结清单：没有给出理由（空理由不允许，见下）。");
            err.println("用法: ./gradlew freezeContract -PcontractChangeReason=\"本次为什么必须重算\"");
            err.println("理由会被写进 contracts/frozen-files.json 的 lastChange，供人工复核；空理由不允许。");
            System.exit(2);
            return;
        }
        ContractFreezer.Outcome outcome = ContractFreezer.freeze(repositoryRoot, reason);
        PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        out.println(ContractFreezer.describe(outcome));
    }
}
