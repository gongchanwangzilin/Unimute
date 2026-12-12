package dev.unimute.report;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 生成对外码表全文与指纹：{@code codes-contract.json} + {@code codes-contract.sha256}。
 *
 * <p>仓库不跟踪全文（内容派生、每次码表变动都要重生），只跟踪 {@code docs/codes-contract.sha256} 这一行指纹；
 * CI 在每次构建时产出全文并按 commit 上传 artifact，发布件里也带一份。IDE 从 artifact / 发布件取，
 * 用指纹核对——这样「仓库里的词表」与「我们真正生成的词表」之间不再有两份可以分叉的东西。
 */
public final class CodesContractMain {

    /** 全文文件名。 */
    public static final String FILE_NAME = "codes-contract.json";

    /** 指纹文件名。 */
    public static final String STAMP_NAME = "codes-contract.sha256";

    private CodesContractMain() {}

    public static void main(String[] args) throws IOException {
        Path directory = args.length > 0 ? Path.of(args[0]) : Path.of("dist");
        Files.createDirectories(directory);
        Path contract = directory.resolve(FILE_NAME);
        Path stamp = directory.resolve(STAMP_NAME);
        Files.write(contract, CodesContractExport.json().getBytes(StandardCharsets.UTF_8));
        Files.write(stamp, CodesContractExport.stamp().getBytes(StandardCharsets.UTF_8));
        System.out.println("CODES_CONTRACT file=" + contract + " stamp=" + stamp);
        System.out.println("CODES_CONTRACT " + CodesContractExport.stamp().trim());
    }
}
