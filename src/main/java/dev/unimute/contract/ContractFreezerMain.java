package dev.unimute.contract;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

/**
 * 命令行入口：{@code ContractFreezerMain [仓库根]}，等价于 {@code ./gradlew freezeContract}。
 * 只应由主 AI 在修改契约后运行，并在决策记录中说明理由。
 */
public final class ContractFreezerMain {

    private ContractFreezerMain() {}

    public static void main(String[] args) throws IOException {
        Path repositoryRoot = args.length > 0 ? Path.of(args[0]) : ClauseRegistry.resolveRepositoryRoot();
        ContractFreezer.Outcome outcome = ContractFreezer.freeze(repositoryRoot);
        PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        out.println(ContractFreezer.describe(outcome));
    }
}
